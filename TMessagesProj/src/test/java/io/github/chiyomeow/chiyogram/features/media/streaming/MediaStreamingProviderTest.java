package io.github.chiyomeow.chiyogram.features.media.streaming;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import androidx.annotation.NonNull;

import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Step 6B.5b unit tests verifying {@link MediaStreamingProvider} query parsing, missing-MIME
 * fallback, EOF clamping, guaranteed {@code close()} on I/O failures and early player release,
 * and {@code AndroidManifest.xml} authority/export invariants.
 */
public class MediaStreamingProviderTest {

    @Test
    public void parseSizeAndMimeHelpersHandleMissingAndMalformedValuesSafely() {
        assertNull(MediaStreamingProvider.parseSizeParam(null));
        assertNull(MediaStreamingProvider.parseSizeParam(""));
        assertNull(MediaStreamingProvider.parseSizeParam("   "));
        assertNull(MediaStreamingProvider.parseSizeParam("not-a-number"));
        assertNull(MediaStreamingProvider.parseSizeParam("-1"));
        assertEquals(Long.valueOf(0L), MediaStreamingProvider.parseSizeParam("0"));
        assertEquals(Long.valueOf(1048576L), MediaStreamingProvider.parseSizeParam(" 1048576 "));

        assertEquals("video/mp4", MediaStreamingProvider.resolveMimeType(null));
        assertEquals("video/mp4", MediaStreamingProvider.resolveMimeType("  "));
        assertEquals("video/x-matroska", MediaStreamingProvider.resolveMimeType(" video/x-matroska "));

        assertArrayEquals(new String[]{"video/webm"},
                MediaStreamingProvider.resolveStreamTypes("video/webm", "video/*"));
        assertArrayEquals(new String[]{"video/mp4"},
                MediaStreamingProvider.resolveStreamTypes(null, "*/*"));
        assertNull(MediaStreamingProvider.resolveStreamTypes("video/mp4", "image/*"));
        assertNull(MediaStreamingProvider.resolveStreamTypes("video/mp4", null));
    }

    @Test
    public void streamingQueryNormalizationHandlesMissingAndBlankMimeWithoutThrowing() {
        // Missing mime param -> appends video/mp4 while preserving all other query fields.
        String missing = MediaStreamingProvider.normalizeQueryMime("account=0&id=123&size=4096");
        assertEquals("account=0&id=123&size=4096&mime=video%2Fmp4", missing);

        // Blank/whitespace mime param -> replaces with video/mp4.
        String blank = MediaStreamingProvider.normalizeQueryMime("account=0&mime=%20%20&id=5");
        assertEquals("account=0&mime=video%2Fmp4&id=5", blank);

        // Empty query -> produces valid default mime query.
        assertEquals("mime=video%2Fmp4", MediaStreamingProvider.normalizeQueryMime(""));
        assertEquals("mime=video%2Fmp4", MediaStreamingProvider.normalizeQueryMime(null));

        // Valid custom mime -> preserved verbatim.
        String valid = MediaStreamingProvider.normalizeQueryMime("account=1&mime=video%2Fx-matroska&size=10");
        assertEquals("account=1&mime=video%2Fx-matroska&size=10", valid);

        // Uncached TLRPC.Document with null mime_type and null file_reference encodes safely without NPE.
        org.telegram.tgnet.TLRPC.TL_document uncachedDoc = new org.telegram.tgnet.TLRPC.TL_document();
        uncachedDoc.id = 777L;
        uncachedDoc.access_hash = 888L;
        uncachedDoc.dc_id = 2;
        uncachedDoc.size = 2048L;
        uncachedDoc.mime_type = null;
        uncachedDoc.file_reference = null;

        String query = MediaStreamingProvider.buildEncodedStreamQuery(0, uncachedDoc, 11, null);
        assertTrue("Encoded query must contain fallback video/mp4 MIME",
                query.contains("&mime=video%2Fmp4&"));
        assertTrue(query.contains("&id=777&"));
        assertTrue(query.contains("&reference="));
        assertNull("Caller's document mime_type must not be mutated", uncachedDoc.mime_type);
    }

    @Test
    public void readSessionHandlesEofReadFailureCleanupAndEarlyRelease() throws Exception {
        byte[] content = "0123456789".getBytes(StandardCharsets.UTF_8);
        AtomicInteger openCount = new AtomicInteger(0);
        AtomicInteger closeCount = new AtomicInteger(0);
        AtomicBoolean failRead = new AtomicBoolean(false);
        AtomicBoolean returnNegativeEof = new AtomicBoolean(false);

        MediaStreamingProvider.StreamSource source = new MediaStreamingProvider.StreamSource() {
            private long pos;

            @Override
            public long open(long offset, long length) {
                openCount.incrementAndGet();
                this.pos = offset;
                return content.length;
            }

            @Override
            public int read(@NonNull byte[] buffer, int offset, int length) throws IOException {
                if (failRead.get()) {
                    throw new IOException("simulated read failure");
                }
                if (returnNegativeEof.get() || pos >= content.length) {
                    return -1;
                }
                int count = (int) Math.min(length, content.length - pos);
                System.arraycopy(content, (int) pos, buffer, offset, count);
                pos += count;
                return count;
            }

            @Override
            public void close() {
                closeCount.incrementAndGet();
            }
        };

        MediaStreamingProvider.StreamingReadSession session =
                new MediaStreamingProvider.StreamingReadSession(source, null);
        assertEquals(10L, session.getSize());
        assertEquals("Probe open must be matched by close", openCount.get(), closeCount.get());

        // Normal partial read & clamped tail read
        byte[] buf = new byte[4];
        assertEquals(4, session.read(2, 4, buf));
        assertArrayEquals("2345".getBytes(StandardCharsets.UTF_8), buf);
        assertEquals(openCount.get(), closeCount.get());

        // Clean EOF at offset == size -> returns 0 without opening source
        int opensBeforeEof = openCount.get();
        assertEquals(0, session.read(10, 4, buf));
        assertEquals(opensBeforeEof, openCount.get());

        // Underlying DataSource returning -1 (C.RESULT_END_OF_INPUT) maps to 0 and still closes!
        returnNegativeEof.set(true);
        assertEquals(0, session.read(0, 4, buf));
        assertEquals(openCount.get(), closeCount.get());
        returnNegativeEof.set(false);

        // Read failure MUST still close dataSource in finally!
        failRead.set(true);
        try {
            session.read(0, 4, buf);
            fail("Expected IOException on read failure");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("simulated read failure"));
        }
        assertEquals("Failed read must still close source", openCount.get(), closeCount.get());
        failRead.set(false);

        // Early player release closes cleanly, is idempotent, and rejects subsequent reads
        int closesBeforeRelease = closeCount.get();
        session.release();
        session.release();
        assertTrue(session.isReleased());
        assertEquals(closesBeforeRelease + 1, closeCount.get());
        try {
            session.read(0, 4, buf);
            fail("Expected IOException after release");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("released"));
        }
    }

    @Test
    public void manifestDeclaresMigratedStreamingProviderWithAuthorityAndNonExported() throws Exception {
        File manifestFile = new File("TMessagesProj/src/main/AndroidManifest.xml");
        if (!manifestFile.isFile()) {
            manifestFile = new File("../TMessagesProj/src/main/AndroidManifest.xml");
        }
        String manifest = new String(Files.readAllBytes(manifestFile.toPath()), StandardCharsets.UTF_8);
        assertTrue(manifest.contains("io.github.chiyomeow.chiyogram.features.media.streaming.MediaStreamingProvider"));
        assertTrue(manifest.contains("android:authorities=\"${applicationId}.streaming\""));
        assertTrue(manifest.contains("android:grantUriPermissions=\"true\""));
        assertFalse(manifest.contains("tw.nekomimi.nekogram.streaming.MediaStreamingProvider"));
    }
}
