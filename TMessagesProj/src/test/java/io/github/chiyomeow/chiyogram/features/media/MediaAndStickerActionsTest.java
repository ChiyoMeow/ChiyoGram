package io.github.chiyomeow.chiyogram.features.media;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import io.github.chiyomeow.chiyogram.features.messages.MessageMediaPathResolver;
import io.github.chiyomeow.chiyogram.features.stickers.StickerMediaActions;

/**
 * Step 6C.3.4 unit tests covering cached photo candidate selection, missing/empty/cache path
 * rejection, sticker gallery transcode & write-failure cleanup, and video frame extraction
 * fallback / write-failure / callback-count invariants.
 */
public class MediaAndStickerActionsTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    private File writeNonEmptyFile(String name) throws IOException {
        File f = tempFolder.newFile(name);
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(new byte[]{1, 2, 3, 4});
        }
        return f;
    }

    @Test
    public void photoCandidateSelectionPicksLargestValidNonEmptyNonCacheFile() throws Exception {
        File small = writeNonEmptyFile("small.jpg");
        File large = writeNonEmptyFile("large.jpg");
        File empty = tempFolder.newFile("empty.jpg");
        File cacheDirFile = new File(tempFolder.getRoot(), "cache");
        try (FileOutputStream fos = new FileOutputStream(cacheDirFile)) {
            fos.write(new byte[]{9, 9});
        }

        String picked = MessageMediaPathResolver.selectBestPhotoCandidatePath(Arrays.asList(
                new MessageMediaPathResolver.PhotoCandidate(1280, 1280, true, large),   // stripped -> ignored
                new MessageMediaPathResolver.PhotoCandidate(2000, 2000, false, empty),  // 0 bytes -> ignored
                new MessageMediaPathResolver.PhotoCandidate(3000, 3000, false, cacheDirFile), // endsWith cache -> ignored
                new MessageMediaPathResolver.PhotoCandidate(320, 240, false, small),
                new MessageMediaPathResolver.PhotoCandidate(800, 600, false, large),
                new MessageMediaPathResolver.PhotoCandidate(4000, 4000, false, new File(tempFolder.getRoot(), "missing.jpg"))
        ));
        assertEquals(large.getAbsolutePath(), picked);

        assertNull(MessageMediaPathResolver.selectBestPhotoCandidatePath(Collections.emptyList()));
        assertNull(MessageMediaPathResolver.selectBestPhotoCandidatePath(
                Collections.singletonList(new MessageMediaPathResolver.PhotoCandidate(100, 100, false, empty))));
    }

    @Test
    public void stickerSaveHandlesVideoStaticWriteFailureAndMissingFilesCleanly() throws Exception {
        // 1) Missing file -> gallerySaver never invoked
        AtomicInteger saveCalls = new AtomicInteger(0);
        StickerMediaActions.executeSaveSticker(
                new File(tempFolder.getRoot(), "missing.webp"),
                false, null, Runnable::run,
                (src, out) -> true,
                (p, t, m) -> saveCalls.incrementAndGet()
        );
        assertEquals(0, saveCalls.get());

        // 2) Video sticker -> direct save type 1 with mime type
        File webm = writeNonEmptyFile("anim.webm");
        AtomicReference<String> savedPath = new AtomicReference<>();
        AtomicInteger savedType = new AtomicInteger(-1);
        StickerMediaActions.executeSaveSticker(
                webm, true, "video/webm", Runnable::run,
                (src, out) -> {
                    throw new AssertionError("Video sticker must not transcode");
                },
                (p, t, m) -> {
                    saveCalls.incrementAndGet();
                    savedPath.set(p);
                    savedType.set(t);
                }
        );
        assertEquals(1, saveCalls.get());
        assertEquals(webm.getPath(), savedPath.get());
        assertEquals(1, savedType.get());

        // 3) Static webp write failure -> partial PNG deleted & gallerySaver NOT invoked
        File webp = writeNonEmptyFile("sticker.webp");
        File expectedPng = StickerMediaActions.resolveStaticStickerPngFile(webp);
        assertTrue(expectedPng.getName().endsWith(".png"));
        StickerMediaActions.executeSaveSticker(
                webp, false, null, Runnable::run,
                (src, out) -> {
                    try (FileOutputStream fos = new FileOutputStream(out)) {
                        fos.write(1);
                    }
                    throw new IOException("disk full");
                },
                (p, t, m) -> saveCalls.incrementAndGet()
        );
        assertEquals("Failed transcode must not invoke gallerySaver", 1, saveCalls.get());
        assertFalse("Partial PNG output must be cleaned up on write failure", expectedPng.exists());

        // 4) Static webp success -> gallerySaver invoked once with PNG type 0
        StickerMediaActions.executeSaveSticker(
                webp, false, null, Runnable::run,
                (src, out) -> {
                    try (FileOutputStream fos = new FileOutputStream(out)) {
                        fos.write(new byte[]{1, 2, 3});
                    }
                    return true;
                },
                (p, t, m) -> {
                    saveCalls.incrementAndGet();
                    savedPath.set(p);
                    savedType.set(t);
                }
        );
        assertEquals(2, saveCalls.get());
        assertEquals(expectedPng.getPath(), savedPath.get());
        assertEquals(0, savedType.get());
    }

    @Test
    public void videoFrameHelperHandlesMissingFileFallbackWriteFailureAndSingleUiCallback() throws Exception {
        // 1) Missing file -> fallback fires exactly once, extractor not called
        AtomicInteger fallbackCount = new AtomicInteger(0);
        AtomicInteger extractedCount = new AtomicInteger(0);
        VideoFrameClipboardHelper.executeCopyVideoFrame(
                new File(tempFolder.getRoot(), "absent.mp4"),
                () -> {
                    extractedCount.incrementAndGet();
                    return "frame";
                },
                Runnable::run,
                Runnable::run,
                f -> {
                    throw new AssertionError("Should not extract frame for missing file");
                },
                fallbackCount::incrementAndGet
        );
        assertEquals(0, extractedCount.get());
        assertEquals(1, fallbackCount.get());

        // 2) Existing file but null frame -> fallback fires exactly once
        File video = writeNonEmptyFile("clip.mp4");
        VideoFrameClipboardHelper.executeCopyVideoFrame(
                video,
                () -> null,
                Runnable::run,
                Runnable::run,
                f -> {
                    throw new AssertionError("Null frame must trigger fallback");
                },
                fallbackCount::incrementAndGet
        );
        assertEquals(2, fallbackCount.get());

        // 3) Save frame write failure -> recycles bitmap, deletes temp file, skips UI callback
        AtomicInteger recycled = new AtomicInteger(0);
        AtomicInteger uiSavedCount = new AtomicInteger(0);
        AtomicReference<File> attemptedFile = new AtomicReference<>();
        VideoFrameClipboardHelper.executeSaveFrame(
                tempFolder::getRoot,
                target -> {
                    attemptedFile.set(target);
                    try (FileOutputStream fos = new FileOutputStream(target)) {
                        fos.write(42);
                    }
                    return false;
                },
                recycled::incrementAndGet,
                Runnable::run,
                Runnable::run,
                f -> uiSavedCount.incrementAndGet()
        );
        assertEquals(1, recycled.get());
        assertEquals(0, uiSavedCount.get());
        assertNotNull(attemptedFile.get());
        assertFalse("Failed frame write must clean up temp file", attemptedFile.get().exists());

        // 4) Save frame success -> recycles bitmap and invokes UI callback exactly once
        AtomicReference<File> deliveredFile = new AtomicReference<>();
        VideoFrameClipboardHelper.executeSaveFrame(
                tempFolder::getRoot,
                target -> {
                    try (FileOutputStream fos = new FileOutputStream(target)) {
                        fos.write(new byte[]{7, 8, 9});
                    }
                    return true;
                },
                recycled::incrementAndGet,
                Runnable::run,
                Runnable::run,
                f -> {
                    uiSavedCount.incrementAndGet();
                    deliveredFile.set(f);
                }
        );
        assertEquals(2, recycled.get());
        assertEquals(1, uiSavedCount.get());
        assertNotNull(deliveredFile.get());
        assertTrue(deliveredFile.get().isFile());
    }
}
