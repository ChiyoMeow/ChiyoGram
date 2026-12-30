package io.github.chiyomeow.chiyogram.features.messages.copy;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Step 6C.3.6 unit tests for {@link MessageCopyPolicy} and {@link CopyMediaCacheCoordinator}:
 * album grouping, batch boundaries ({@code groupId == 0}, {@code invertMedia} transitions, mixed
 * text/media ordering), eligibility & options carrier, single-settlement caching state machine,
 * observer cleanup on every terminal branch, and identity-keyed multi-message mappings when
 * multiple messages share the same underlying file.
 */
public class MessageCopyAndCacheTest {

    @Test
    public void batchSegmentPlannerPreservesAlbumOrderGroupBoundariesInvertMediaAndTextOrder() {
        List<MessageCopyPolicy.BatchItem<String>> items = Arrays.asList(
                new MessageCopyPolicy.BatchItem<>("album1-p1", true, 100L, false),
                new MessageCopyPolicy.BatchItem<>("album1-p2", true, 100L, false),
                // Same groupId but invertMedia flips -> must start a new batch!
                new MessageCopyPolicy.BatchItem<>("album1-inv", true, 100L, true),
                // Standalone photo (groupId == 0) -> must NOT merge with neighbors!
                new MessageCopyPolicy.BatchItem<>("solo-photo-a", true, 0L, false),
                new MessageCopyPolicy.BatchItem<>("solo-photo-b", true, 0L, false),
                // Interleaved text/voice message
                new MessageCopyPolicy.BatchItem<>("text-mid", false, 0L, false),
                // Second album
                new MessageCopyPolicy.BatchItem<>("album2-v1", true, 200L, false),
                new MessageCopyPolicy.BatchItem<>("album2-p2", true, 200L, false)
        );

        List<MessageCopyPolicy.BatchSegment<String>> segments = MessageCopyPolicy.planBatchSegments(items);
        assertEquals(6, segments.size());

        assertTrue(segments.get(0).isMediaBatch);
        assertFalse(segments.get(0).invertMedia);
        assertEquals(Arrays.asList("album1-p1", "album1-p2"), segments.get(0).items);

        assertTrue(segments.get(1).isMediaBatch);
        assertTrue(segments.get(1).invertMedia);
        assertEquals(Collections.singletonList("album1-inv"), segments.get(1).items);

        assertTrue(segments.get(2).isMediaBatch);
        assertEquals(Collections.singletonList("solo-photo-a"), segments.get(2).items);

        assertTrue(segments.get(3).isMediaBatch);
        assertEquals(Collections.singletonList("solo-photo-b"), segments.get(3).items);

        assertFalse(segments.get(4).isMediaBatch);
        assertEquals(Collections.singletonList("text-mid"), segments.get(4).items);

        assertTrue(segments.get(5).isMediaBatch);
        assertEquals(Arrays.asList("album2-v1", "album2-p2"), segments.get(5).items);
    }

    @Test
    public void copyEligibilityAndOptionsCarrierPreserveAllDeliveryFields() {
        assertFalse(MessageCopyPolicy.isCopyableSingleMessage(true, true, true, true));
        assertTrue(MessageCopyPolicy.isCopyableSingleMessage(false, true, false, false));
        assertTrue(MessageCopyPolicy.isCopyableSingleMessage(false, false, true, false));
        assertTrue(MessageCopyPolicy.isCopyableSingleMessage(false, false, false, true));
        assertFalse(MessageCopyPolicy.isCopyableSingleMessage(false, false, false, false));

        MessageCopyPolicy.CopySendOptions opts = new MessageCopyPolicy.CopySendOptions(
                -100999L, null, null, null,
                false, 1700001234, 1,
                "quick-greet", 7,
                50L, 4242L, null, true
        );
        assertEquals(-100999L, opts.targetDialogId);
        assertFalse(opts.notify);
        assertEquals(1700001234, opts.scheduleDate);
        assertEquals(1, opts.mode);
        assertEquals("quick-greet", opts.quickReplyShortcut);
        assertEquals(7, opts.quickReplyShortcutId);
        assertEquals(50L, opts.payStars);
        assertEquals(4242L, opts.monoForumPeerId);
        assertTrue(opts.hideCaption);
    }

    @Test
    public void cacheSessionPreservesAllMessagesSharingOneFileAndSettlesExactlyOnce() {
        // Two distinct message instances referencing the EXACT same attachment file!
        Object msg1 = new Object();
        Object msg2 = new Object();
        Object msg3 = new Object();

        List<String> cancelledFiles = new ArrayList<>();
        AtomicInteger cleanupCount = new AtomicInteger(0);
        AtomicInteger readyCount = new AtomicInteger(0);
        AtomicInteger failedCount = new AtomicInteger(0);
        AtomicInteger cancelCount = new AtomicInteger(0);
        AtomicReference<Map<Object, String>> deliveredPaths = new AtomicReference<>();

        CopyMediaCacheCoordinator.CacheSession<Object> session = new CopyMediaCacheCoordinator.CacheSession<>(
                cancelledFiles::add,
                cleanupCount::incrementAndGet,
                null,
                new CopyMediaCacheCoordinator.CacheSession.Listener<>() {
                    @Override
                    public void onReady(Map<Object, String> resolvedPaths) {
                        readyCount.incrementAndGet();
                        deliveredPaths.set(resolvedPaths);
                    }

                    @Override
                    public void onFailed() {
                        failedCount.incrementAndGet();
                    }

                    @Override
                    public void onCancelled() {
                        cancelCount.incrementAndGet();
                    }
                }
        );

        assertTrue("First message for shared.jpg triggers load", session.enqueuePending("shared.jpg", msg1));
        assertFalse("Second message for shared.jpg shares existing load", session.enqueuePending("shared.jpg", msg2));
        assertTrue("Distinct file video.mp4 triggers load", session.enqueuePending("video.mp4", msg3));
        assertEquals(2, session.getTotalFiles());

        session.onProgress("shared.jpg", 50, 100);
        session.onFileLoaded("shared.jpg", "/cache/shared.jpg", m -> null);
        assertFalse("Must wait for video.mp4 before settling", session.isSettled());

        // Simulate video.mp4 failing load but recovering via fallback resolver
        session.onFileFailed("video.mp4", m -> m == msg3 ? "/archive/video.mp4" : null);
        assertTrue(session.isSettled());

        // Late cancel and late failure events MUST be completely ignored!
        session.cancel();
        session.onFileFailed("shared.jpg", m -> null);
        session.failImmediate();

        assertEquals(1, readyCount.get());
        assertEquals(0, failedCount.get());
        assertEquals(0, cancelCount.get());
        assertEquals("Observer cleanup must execute exactly once", 1, cleanupCount.get());
        assertTrue(cancelledFiles.isEmpty());

        Map<Object, String> paths = deliveredPaths.get();
        assertNotNull(paths);
        assertEquals("/cache/shared.jpg", paths.get(msg1));
        assertEquals("/cache/shared.jpg", paths.get(msg2));
        assertEquals("/archive/video.mp4", paths.get(msg3));
    }

    @Test
    public void cacheSessionCancelsRemainingDownloadsOnCancelOrUnrecoverableFailure() {
        // Case A: User cancel
        Object a1 = new Object();
        Object a2 = new Object();
        List<String> cancelledA = new ArrayList<>();
        AtomicInteger cleanupA = new AtomicInteger(0);
        AtomicInteger cancelCbA = new AtomicInteger(0);
        AtomicInteger readyCbA = new AtomicInteger(0);

        CopyMediaCacheCoordinator.CacheSession<Object> sessionA = new CopyMediaCacheCoordinator.CacheSession<>(
                cancelledA::add,
                cleanupA::incrementAndGet,
                null,
                new CopyMediaCacheCoordinator.CacheSession.Listener<>() {
                    @Override
                    public void onReady(Map<Object, String> resolvedPaths) {
                        readyCbA.incrementAndGet();
                    }

                    @Override
                    public void onFailed() {
                    }

                    @Override
                    public void onCancelled() {
                        cancelCbA.incrementAndGet();
                    }
                }
        );
        sessionA.enqueuePending("f1.jpg", a1);
        sessionA.enqueuePending("f2.jpg", a2);
        sessionA.cancel();
        // Late fileLoaded after cancel must NOT invoke onReady!
        sessionA.onFileLoaded("f1.jpg", "/cache/f1.jpg", m -> null);
        sessionA.onFileLoaded("f2.jpg", "/cache/f2.jpg", m -> null);

        assertEquals(2, cancelledA.size());
        assertEquals(1, cleanupA.get());
        assertEquals(1, cancelCbA.get());
        assertEquals(0, readyCbA.get());

        // Case B: Unrecoverable failure on f1 cancels f2 and settles onFailed exactly once
        Object b1 = new Object();
        Object b2 = new Object();
        List<String> cancelledB = new ArrayList<>();
        AtomicInteger cleanupB = new AtomicInteger(0);
        AtomicInteger failCbB = new AtomicInteger(0);

        CopyMediaCacheCoordinator.CacheSession<Object> sessionB = new CopyMediaCacheCoordinator.CacheSession<>(
                cancelledB::add,
                cleanupB::incrementAndGet,
                null,
                new CopyMediaCacheCoordinator.CacheSession.Listener<>() {
                    @Override
                    public void onReady(Map<Object, String> resolvedPaths) {
                    }

                    @Override
                    public void onFailed() {
                        failCbB.incrementAndGet();
                    }

                    @Override
                    public void onCancelled() {
                    }
                }
        );
        sessionB.enqueuePending("f1.jpg", b1);
        sessionB.enqueuePending("f2.jpg", b2);
        sessionB.onFileFailed("f1.jpg", m -> null);
        // Late failure on f2 must be ignored
        sessionB.onFileFailed("f2.jpg", m -> null);

        assertEquals(Collections.singletonList("f2.jpg"), cancelledB);
        assertEquals(1, cleanupB.get());
        assertEquals(1, failCbB.get());
    }
}
