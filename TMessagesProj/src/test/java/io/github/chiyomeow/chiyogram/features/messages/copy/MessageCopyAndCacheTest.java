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
        sessionA.markFileLoadStarted("f1.jpg");
        sessionA.markFileLoadStarted("f2.jpg");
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
        sessionB.markFileLoadStarted("f1.jpg");
        sessionB.markFileLoadStarted("f2.jpg");
        sessionB.onFileFailed("f1.jpg", m -> null);
        // Late failure on f2 must be ignored
        sessionB.onFileFailed("f2.jpg", m -> null);

        assertEquals(Collections.singletonList("f2.jpg"), cancelledB);
        assertEquals(1, cleanupB.get());
        assertEquals(1, failCbB.get());
    }

    @Test
    public void rejectedSelectionMustNotCancelAnUnstartedFile() {
        List<String> cancelled = new ArrayList<>();
        AtomicInteger failures = new AtomicInteger();
        var session = new CopyMediaCacheCoordinator.CacheSession<Object>(
                cancelled::add, () -> {
        }, null,
                new CopyMediaCacheCoordinator.CacheSession.Listener<Object>() {
                    @Override
                    public void onReady(Map<Object, String> paths) {
                        throw new AssertionError();
                    }

                    @Override
                    public void onFailed() {
                        failures.incrementAndGet();
                    }

                    @Override
                    public void onCancelled() {
                        throw new AssertionError();
                    }
                });
        session.enqueuePending("already-in-another-download.jpg", new Object());
        // The second message fails validation before startLoads runs.
        session.failImmediate();
        assertEquals(1, failures.get());
        assertTrue("cancel request for a file this operation never started: " + cancelled,
                cancelled.isEmpty());
    }

    @Test
    public void concurrentSessionsSharingFilePreserveActiveDownloadAndRespectExternalLoads() {
        var registry = new CopyMediaCacheCoordinator.SharedFileLoadRegistry();
        List<String> fileLoaderCancels = new ArrayList<>();

        // Case 1: Session 1 and Session 2 both wait on shared.jpg; Session 1 cancels ->
        // FileLoader MUST NOT be cancelled, and Session 2 still receives the file cleanly!
        Object msg1 = new Object();
        Object msg2 = new Object();
        AtomicInteger s1Cancelled = new AtomicInteger();
        AtomicInteger s1Cleaned = new AtomicInteger();
        AtomicReference<Map<Object, String>> s2Paths = new AtomicReference<>();
        AtomicInteger s2Cleaned = new AtomicInteger();

        var session1 = CopyMediaCacheCoordinator.createRegistryBackedSession(
                0, registry, fileLoaderCancels::add, s1Cleaned::incrementAndGet, null,
                new CopyMediaCacheCoordinator.CacheSession.Listener<Object>() {
                    @Override public void onReady(Map<Object, String> p) { throw new AssertionError(); }
                    @Override public void onFailed() { throw new AssertionError(); }
                    @Override public void onCancelled() { s1Cancelled.incrementAndGet(); }
                });
        var session2 = CopyMediaCacheCoordinator.createRegistryBackedSession(
                0, registry, fileLoaderCancels::add, s2Cleaned::incrementAndGet, null,
                new CopyMediaCacheCoordinator.CacheSession.Listener<Object>() {
                    @Override public void onReady(Map<Object, String> p) { s2Paths.set(p); }
                    @Override public void onFailed() { throw new AssertionError(); }
                    @Override public void onCancelled() { throw new AssertionError(); }
                });

        session1.enqueuePending("shared.jpg", msg1);
        assertTrue("First session dispatches download", registry.acquire(0, "shared.jpg", false));
        session1.markFileLoadStarted("shared.jpg");

        session2.enqueuePending("shared.jpg", msg2);
        assertFalse("Second session attaches to existing download", registry.acquire(0, "shared.jpg", true));
        session2.markFileLoadStarted("shared.jpg");
        assertEquals(2, registry.getActiveWaiterCount(0, "shared.jpg"));

        // Cancel Session 1 -> only detaches Session 1's observer; 0 cancels sent to FileLoader!
        session1.cancel();
        assertEquals(1, s1Cancelled.get());
        assertEquals(1, s1Cleaned.get());
        assertTrue("Cancelling shared download must NOT cancel FileLoader while Session 2 waits",
                fileLoaderCancels.isEmpty());
        assertEquals(1, registry.getActiveWaiterCount(0, "shared.jpg"));

        // Shared download finishes -> Session 2 resolves cleanly and releases the final waiter!
        session2.onFileLoaded("shared.jpg", "/cache/shared.jpg", m -> null);
        assertNotNull(s2Paths.get());
        assertEquals("/cache/shared.jpg", s2Paths.get().get(msg2));
        assertEquals(1, s2Cleaned.get());
        assertEquals(0, registry.getActiveWaiterCount(0, "shared.jpg"));

        // Case 2: Both sessions sharing a coordinator-owned file cancel -> FileLoader cancelled ONLY on final cancel!
        var session3 = CopyMediaCacheCoordinator.createRegistryBackedSession(
                0, registry, fileLoaderCancels::add, () -> {}, null,
                new CopyMediaCacheCoordinator.CacheSession.Listener<Object>() {
                    @Override public void onReady(Map<Object, String> p) { throw new AssertionError(); }
                    @Override public void onFailed() { throw new AssertionError(); }
                    @Override public void onCancelled() {}
                });
        var session4 = CopyMediaCacheCoordinator.createRegistryBackedSession(
                0, registry, fileLoaderCancels::add, () -> {}, null,
                new CopyMediaCacheCoordinator.CacheSession.Listener<Object>() {
                    @Override public void onReady(Map<Object, String> p) { throw new AssertionError(); }
                    @Override public void onFailed() { throw new AssertionError(); }
                    @Override public void onCancelled() {}
                });
        session3.enqueuePending("both.mp4", new Object());
        assertTrue(registry.acquire(0, "both.mp4", false));
        session3.markFileLoadStarted("both.mp4");
        session4.enqueuePending("both.mp4", new Object());
        assertFalse(registry.acquire(0, "both.mp4", true));
        session4.markFileLoadStarted("both.mp4");

        session3.cancel();
        assertTrue(fileLoaderCancels.isEmpty());
        session4.cancel();
        assertEquals(Collections.singletonList("both.mp4"), fileLoaderCancels);
        assertEquals(0, registry.getActiveWaiterCount(0, "both.mp4"));

        // Case 3: Pre-existing external FileLoader download -> cancelling the sole copy session
        // must NEVER cancel the external download!
        fileLoaderCancels.clear();
        var session5 = CopyMediaCacheCoordinator.createRegistryBackedSession(
                0, registry, fileLoaderCancels::add, () -> {}, null,
                new CopyMediaCacheCoordinator.CacheSession.Listener<Object>() {
                    @Override public void onReady(Map<Object, String> p) { throw new AssertionError(); }
                    @Override public void onFailed() { throw new AssertionError(); }
                    @Override public void onCancelled() {}
                });
        session5.enqueuePending("external-chat-download.mp4", new Object());
        assertFalse("Pre-existing external load must not be re-dispatched as coordinator-owned",
                registry.acquire(0, "external-chat-download.mp4", true));
        session5.markFileLoadStarted("external-chat-download.mp4");
        session5.cancel();
        assertTrue("Cancelling waiter on external download must NOT call FileLoader.cancelLoadFile",
                fileLoaderCancels.isEmpty());
        assertEquals(0, registry.getActiveWaiterCount(0, "external-chat-download.mp4"));
    }

    @Test
    public void sharedDownloadOwnershipProtectsBothStartOrdersAndRepeatedStreams() {
        SharedDownloadOwnershipLedger ledger = new SharedDownloadOwnershipLedger();

        // Order 1: Video streaming starts FIRST -> Copy joins same FileLoadOperation -> Copy cancels.
        Object streamOp = new Object();
        Object copy1 = new Object();
        Object ui1 = new Object();
        ledger.recordExternalLoad("video_stream_first.mp4", streamOp);
        ledger.recordCopyLoad("video_stream_first.mp4", streamOp, copy1, ui1, true);
        SharedDownloadOwnershipLedger.CancelDecision d1 =
                ledger.releaseCopyConsumerAndCheckExclusiveCancel("video_stream_first.mp4", streamOp, copy1, true);
        assertFalse("Copy cancel MUST NOT cancel pre-existing video stream", d1.shouldCancelOperation);
        assertTrue(ledger.hasExternalConsumer("video_stream_first.mp4"));
        assertEquals(0, ledger.getCopyConsumerCount("video_stream_first.mp4"));

        // Order 2: Copy starts FIRST -> Video streaming joins SECOND (with repeated loadStreamFile seeks) -> Copy cancels.
        Object copyFirstOp = new Object();
        Object copy2 = new Object();
        Object ui2 = new Object();
        ledger.recordCopyLoad("copy_first_stream_later.mp4", copyFirstOp, copy2, ui2, false);
        for (int i = 0; i < 10; i++) {
            ledger.recordExternalLoad("copy_first_stream_later.mp4", copyFirstOp);
        }
        SharedDownloadOwnershipLedger.CancelDecision d2 =
                ledger.releaseCopyConsumerAndCheckExclusiveCancel("copy_first_stream_later.mp4", copyFirstOp, copy2, false);
        assertFalse("Copy cancel MUST NOT cancel stream that joined AFTER copy started", d2.shouldCancelOperation);
        assertTrue(ledger.hasExternalConsumer("copy_first_stream_later.mp4"));

        // Order 3: Copy starts FIRST -> Regular UI download joins SECOND -> Copy cancels -> NOT cancelled!
        Object copyFirstRegularOp = new Object();
        Object copy3 = new Object();
        ledger.recordCopyLoad("copy_first_regular_later.jpg", copyFirstRegularOp, copy3, new Object(), false);
        ledger.recordExternalLoad("copy_first_regular_later.jpg", copyFirstRegularOp);
        SharedDownloadOwnershipLedger.CancelDecision d3 =
                ledger.releaseCopyConsumerAndCheckExclusiveCancel("copy_first_regular_later.jpg", copyFirstRegularOp, copy3, false);
        assertFalse("Copy cancel MUST NOT cancel regular download that joined AFTER copy started", d3.shouldCancelOperation);

        // Order 4: Two copy sessions share an exclusively copy-started download -> ONLY final cancel cancels!
        Object copyOnlyOp = new Object();
        Object cA = new Object();
        Object cB = new Object();
        Object uiA = new Object();
        Object uiB = new Object();
        ledger.recordCopyLoad("copy_only.mp4", copyOnlyOp, cA, uiA, false);
        ledger.recordCopyLoad("copy_only.mp4", copyOnlyOp, cB, uiB, false);
        SharedDownloadOwnershipLedger.CancelDecision dA =
                ledger.releaseCopyConsumerAndCheckExclusiveCancel("copy_only.mp4", copyOnlyOp, cA, false);
        assertFalse("First of two copy sessions must NOT cancel shared operation", dA.shouldCancelOperation);
        SharedDownloadOwnershipLedger.CancelDecision dB =
                ledger.releaseCopyConsumerAndCheckExclusiveCancel("copy_only.mp4", copyOnlyOp, cB, false);
        assertTrue("Final exclusive copy consumer may cancel unused operation", dB.shouldCancelOperation);
        assertTrue("Final cancel must return BOTH copy UI tokens so putIfAbsent entry from cA is cleaned",
                dB.copyUiTokensToRemove.contains(uiA) && dB.copyUiTokensToRemove.contains(uiB));
        assertEquals(0, ledger.getCopyConsumerCount("copy_only.mp4"));
    }

    @Test
    public void sharedDownloadOwnershipEnforcesOperationInstanceIdentityAndCleanup() {
        SharedDownloadOwnershipLedger ledger = new SharedDownloadOwnershipLedger();
        Object op1 = new Object();
        Object op2 = new Object();
        Object copy1 = new Object();
        Object copy2 = new Object();

        // Copy1 starts op1; op1 completes and is replaced by op2 (external stream).
        ledger.recordCopyLoad("replaced.mp4", op1, copy1, new Object(), false);
        ledger.onOperationRemoved("replaced.mp4", op1);
        ledger.recordExternalLoad("replaced.mp4", op2);

        // Late cancel from copy1 MUST NOT cancel op2!
        SharedDownloadOwnershipLedger.CancelDecision staleDecision =
                ledger.releaseCopyConsumerAndCheckExclusiveCancel("replaced.mp4", op2, copy1, false);
        assertFalse("Stale cancel from previous operation must NEVER cancel replacement operation",
                staleDecision.shouldCancelOperation);

        // Stale onOperationRemoved for op1 MUST NOT remove op2's ledger entry!
        ledger.onOperationRemoved("replaced.mp4", op1);
        assertTrue("Stale removal callback for op1 must preserve op2 ownership",
                ledger.hasExternalConsumer("replaced.mp4"));

        // Completing without cancel removes copy consumer cleanly and frees entry when sole owner.
        ledger.recordCopyLoad("completed.jpg", op2, copy2, new Object(), false);
        ledger.releaseCopyConsumerWithoutCancel("completed.jpg", copy2);
        assertEquals(0, ledger.getCopyConsumerCount("completed.jpg"));
        ledger.onOperationRemoved("replaced.mp4", op2);
        assertEquals(0, ledger.getTrackedFileCount());
    }

    @Test
    public void lateCancelFailureFromOperationACannotSettleNewSessionBWhileRealBFailureStillSettles() {
        // R6: Cancel session A (opA) -> immediately start session B (opB) for the same fileName ->
        // delayed didFailedLoadingFile(opA) MUST NOT settle B, while real opB completion or failure
        // MUST settle B cleanly!
        SharedDownloadOwnershipLedger ledger = new SharedDownloadOwnershipLedger();
        String fileName = "item.mp4";
        Object consumerA = new Object();
        Object consumerB = new Object();
        Object opA = new Object();
        Object opB = new Object();

        AtomicInteger listenerAFailures = new AtomicInteger(0);
        SharedDownloadOwnershipLedger.CopyLoadListener listenerA = new SharedDownloadOwnershipLedger.CopyLoadListener() {
            @Override public void onOperationLoaded(String fn, Object op, String path) { throw new AssertionError(); }
            @Override public void onOperationFailed(String fn, Object op, int reason) { listenerAFailures.incrementAndGet(); }
        };

        // 1) Session A starts opA, then cancels exclusively.
        ledger.recordCopyLoad(fileName, opA, consumerA, new Object(), false, listenerA);
        SharedDownloadOwnershipLedger.CancelDecision cancelA =
                ledger.releaseCopyConsumerAndCheckExclusiveCancel(fileName, opA, consumerA, false);
        assertTrue("Sole copy consumer A cancels opA", cancelA.shouldCancelOperation);

        // 2) Session B immediately starts opB for the exact same fileName.
        AtomicInteger bReady = new AtomicInteger(0);
        AtomicInteger bFailed = new AtomicInteger(0);
        AtomicReference<Map<Object, String>> bPaths = new AtomicReference<>();
        Object msgB = new Object();

        CopyMediaCacheCoordinator.CacheSession<Object> sessionB = new CopyMediaCacheCoordinator.CacheSession<>(
                name -> {},
                name -> ledger.releaseCopyConsumerWithoutCancel(name, consumerB),
                () -> {},
                null,
                new CopyMediaCacheCoordinator.CacheSession.Listener<>() {
                    @Override public void onReady(Map<Object, String> resolvedPaths) { bReady.incrementAndGet(); bPaths.set(resolvedPaths); }
                    @Override public void onFailed() { bFailed.incrementAndGet(); }
                    @Override public void onCancelled() { throw new AssertionError(); }
                }
        );
        SharedDownloadOwnershipLedger.CopyLoadListener listenerB = new SharedDownloadOwnershipLedger.CopyLoadListener() {
            @Override public void onOperationBound(String fn, Object op) { sessionB.bindFileOperation(fn, op); }
            @Override public void onOperationLoaded(String fn, Object op, String path) { sessionB.onFileLoaded(fn, op, path, m -> null); }
            @Override public void onOperationFailed(String fn, Object op, int reason) { sessionB.onFileFailed(fn, op, m -> null); }
        };

        sessionB.enqueuePending(fileName, msgB);
        sessionB.markFileLoadStarted(fileName, true);
        ledger.recordCopyLoad(fileName, opB, consumerB, new Object(), false, listenerB);
        listenerB.onOperationBound(fileName, opB);

        // 3) Delayed didFailedLoadingFile(opA) fires AFTER opB is registered!
        List<SharedDownloadOwnershipLedger.CopyLoadListener> staleListeners =
                ledger.takeCopyListenersForTerminalOperation(fileName, opA);
        assertTrue("Late failure for cancelled opA must return zero listeners", staleListeners.isEmpty());
        ledger.onOperationRemoved(fileName, opA);
        assertEquals("opB consumer must remain intact", 1, ledger.getCopyConsumerCount(fileName));

        // Even if an unattributed filename-only or wrong-operation failure reaches bound sessionB,
        // sessionB MUST strictly ignore it!
        sessionB.onFileFailed(fileName, m -> null);
        sessionB.onFileFailed(fileName, opA, m -> null);
        assertFalse("Bound sessionB must NOT be settled by stale opA or unattributed filename failure",
                sessionB.isSettled());
        assertEquals(0, bFailed.get());
        assertEquals(0, listenerAFailures.get());

        // 4) Real opB completion delivers to listenerB and settles sessionB onReady cleanly!
        List<SharedDownloadOwnershipLedger.CopyLoadListener> liveListeners =
                ledger.takeCopyListenersForTerminalOperation(fileName, opB);
        assertEquals(1, liveListeners.size());
        liveListeners.get(0).onOperationLoaded(fileName, opB, "/cache/item.mp4");
        assertTrue(sessionB.isSettled());
        assertEquals(1, bReady.get());
        assertEquals(0, bFailed.get());
        assertEquals("/cache/item.mp4", bPaths.get().get(msgB));

        // 5) Genuine failure of opC (and external cancelLoadFile via takeCopyListenersAndRemoveOperation)
        //    MUST still settle waiting session C onFailed (never swallow real failures or hang)!
        Object opC = new Object();
        Object consumerC = new Object();
        AtomicInteger cFailed = new AtomicInteger(0);
        CopyMediaCacheCoordinator.CacheSession<Object> sessionC = new CopyMediaCacheCoordinator.CacheSession<>(
                name -> {},
                name -> ledger.releaseCopyConsumerWithoutCancel(name, consumerC),
                () -> {},
                null,
                new CopyMediaCacheCoordinator.CacheSession.Listener<>() {
                    @Override public void onReady(Map<Object, String> p) { throw new AssertionError(); }
                    @Override public void onFailed() { cFailed.incrementAndGet(); }
                    @Override public void onCancelled() { throw new AssertionError(); }
                }
        );
        SharedDownloadOwnershipLedger.CopyLoadListener listenerC = new SharedDownloadOwnershipLedger.CopyLoadListener() {
            @Override public void onOperationBound(String fn, Object op) { sessionC.bindFileOperation(fn, op); }
            @Override public void onOperationLoaded(String fn, Object op, String path) { sessionC.onFileLoaded(fn, op, path, m -> null); }
            @Override public void onOperationFailed(String fn, Object op, int reason) { sessionC.onFileFailed(fn, op, m -> null); }
        };
        sessionC.enqueuePending("fail.mp4", new Object());
        sessionC.markFileLoadStarted("fail.mp4", true);
        ledger.recordCopyLoad("fail.mp4", opC, consumerC, new Object(), false, listenerC);
        listenerC.onOperationBound("fail.mp4", opC);

        List<SharedDownloadOwnershipLedger.CopyLoadListener> extCancelListeners =
                ledger.takeCopyListenersAndRemoveOperation("fail.mp4", opC);
        assertEquals(1, extCancelListeners.size());
        extCancelListeners.get(0).onOperationFailed("fail.mp4", opC, 1);
        assertTrue(sessionC.isSettled());
        assertEquals("Genuine failure / external cancel MUST settle sessionC onFailed", 1, cFailed.get());
    }

    @Test
    public void bulkCancelNotifiesAllSharedCopySessionsOnceWithoutAffectingSubsequentReplacementOperation() {
        // 6D.4a (P2-1): Two copy sessions share one active download -> bulk cancel extracts &
        // notifies BOTH listeners once -> delayed old failure delivers 0 callbacks -> replacement
        // operation for the same fileName completes cleanly -> single-copy cancel still protects shared ops.
        SharedDownloadOwnershipLedger ledger = new SharedDownloadOwnershipLedger();
        String fileName = "shared_bulk.mp4";
        Object oldOp = new Object();
        Object consumer1 = new Object();
        Object consumer2 = new Object();

        AtomicInteger failed1 = new AtomicInteger(0);
        AtomicInteger failed2 = new AtomicInteger(0);
        CopyMediaCacheCoordinator.CacheSession<Object> session1 = new CopyMediaCacheCoordinator.CacheSession<>(
                name -> {}, name -> ledger.releaseCopyConsumerWithoutCancel(name, consumer1), () -> {}, null,
                new CopyMediaCacheCoordinator.CacheSession.Listener<>() {
                    @Override public void onReady(Map<Object, String> p) { throw new AssertionError(); }
                    @Override public void onFailed() { failed1.incrementAndGet(); }
                    @Override public void onCancelled() { throw new AssertionError(); }
                });
        CopyMediaCacheCoordinator.CacheSession<Object> session2 = new CopyMediaCacheCoordinator.CacheSession<>(
                name -> {}, name -> ledger.releaseCopyConsumerWithoutCancel(name, consumer2), () -> {}, null,
                new CopyMediaCacheCoordinator.CacheSession.Listener<>() {
                    @Override public void onReady(Map<Object, String> p) { throw new AssertionError(); }
                    @Override public void onFailed() { failed2.incrementAndGet(); }
                    @Override public void onCancelled() { throw new AssertionError(); }
                });
        SharedDownloadOwnershipLedger.CopyLoadListener listener1 = new SharedDownloadOwnershipLedger.CopyLoadListener() {
            @Override public void onOperationBound(String fn, Object op) { session1.bindFileOperation(fn, op); }
            @Override public void onOperationLoaded(String fn, Object op, String path) { session1.onFileLoaded(fn, op, path, m -> null); }
            @Override public void onOperationFailed(String fn, Object op, int reason) { session1.onFileFailed(fn, op, m -> null); }
        };
        SharedDownloadOwnershipLedger.CopyLoadListener listener2 = new SharedDownloadOwnershipLedger.CopyLoadListener() {
            @Override public void onOperationBound(String fn, Object op) { session2.bindFileOperation(fn, op); }
            @Override public void onOperationLoaded(String fn, Object op, String path) { session2.onFileLoaded(fn, op, path, m -> null); }
            @Override public void onOperationFailed(String fn, Object op, int reason) { session2.onFileFailed(fn, op, m -> null); }
        };

        session1.enqueuePending(fileName, new Object());
        session1.markFileLoadStarted(fileName, true);
        session2.enqueuePending(fileName, new Object());
        session2.markFileLoadStarted(fileName, true);
        ledger.recordCopyLoad(fileName, oldOp, consumer1, new Object(), false, listener1);
        listener1.onOperationBound(fileName, oldOp);
        ledger.recordCopyLoad(fileName, oldOp, consumer2, new Object(), false, listener2);
        listener2.onOperationBound(fileName, oldOp);
        assertEquals(2, ledger.getCopyConsumerCount(fileName));

        // Bulk cancel via unified cancelActiveOperationOnQueue path:
        List<SharedDownloadOwnershipLedger.CopyLoadListener> bulkListeners =
                ledger.takeCopyListenersAndRemoveOperation(fileName, oldOp);
        assertEquals(2, bulkListeners.size());
        for (SharedDownloadOwnershipLedger.CopyLoadListener l : bulkListeners) {
            l.onOperationFailed(fileName, oldOp, 1);
        }
        assertTrue(session1.isSettled());
        assertTrue(session2.isSettled());
        assertEquals(1, failed1.get());
        assertEquals(1, failed2.get());
        assertEquals(0, ledger.getCopyConsumerCount(fileName));

        // Replacement operation starts for same fileName before oldOp's async failure arrives.
        Object newOp = new Object();
        Object consumer3 = new Object();
        AtomicInteger ready3 = new AtomicInteger(0);
        AtomicInteger failed3 = new AtomicInteger(0);
        CopyMediaCacheCoordinator.CacheSession<Object> session3 = new CopyMediaCacheCoordinator.CacheSession<>(
                name -> {}, name -> ledger.releaseCopyConsumerWithoutCancel(name, consumer3), () -> {}, null,
                new CopyMediaCacheCoordinator.CacheSession.Listener<>() {
                    @Override public void onReady(Map<Object, String> p) { ready3.incrementAndGet(); }
                    @Override public void onFailed() { failed3.incrementAndGet(); }
                    @Override public void onCancelled() { throw new AssertionError(); }
                });
        SharedDownloadOwnershipLedger.CopyLoadListener listener3 = new SharedDownloadOwnershipLedger.CopyLoadListener() {
            @Override public void onOperationBound(String fn, Object op) { session3.bindFileOperation(fn, op); }
            @Override public void onOperationLoaded(String fn, Object op, String path) { session3.onFileLoaded(fn, op, path, m -> null); }
            @Override public void onOperationFailed(String fn, Object op, int reason) { session3.onFileFailed(fn, op, m -> null); }
        };
        session3.enqueuePending(fileName, new Object());
        session3.markFileLoadStarted(fileName, true);
        ledger.recordCopyLoad(fileName, newOp, consumer3, new Object(), false, listener3);
        listener3.onOperationBound(fileName, newOp);

        // Delayed async didFailedLoadingFile(oldOp) delivers 0 listeners and leaves newOp untouched!
        assertTrue(ledger.takeCopyListenersForTerminalOperation(fileName, oldOp).isEmpty());
        assertFalse(session3.isSettled());
        assertEquals(1, ledger.getCopyConsumerCount(fileName));

        // newOp succeeds cleanly.
        List<SharedDownloadOwnershipLedger.CopyLoadListener> newListeners =
                ledger.takeCopyListenersForTerminalOperation(fileName, newOp);
        assertEquals(1, newListeners.size());
        newListeners.get(0).onOperationLoaded(fileName, newOp, "/cache/shared_bulk.mp4");
        assertTrue(session3.isSettled());
        assertEquals(1, ready3.get());
        assertEquals(0, failed3.get());
    }

    @Test
    public void serializedTerminalDeliveryAndLatchedOutcomesPreventLateJoinCopyHangs() {
        // 6D.4b (P2-2): Verify BOTH (A) serialized single-queue FIFO ordering matching FileLoader's
        // finishOperationOnQueue + loadFileInternal, AND (B) cross-queue ledger terminal latching
        // if a late join reaches the ledger before removal — for BOTH success and failure!
        String fileName = "race_terminal.mp4";

        // Part A: Controlled FIFO queue simulating fileLoaderQueue (both orders x both outcomes).
        for (boolean joinBeforeTerminal : new boolean[]{true, false}) {
            for (boolean success : new boolean[]{true, false}) {
                SharedDownloadOwnershipLedger ledger = new SharedDownloadOwnershipLedger();
                java.util.Map<String, Object> activeOps = new java.util.HashMap<>();
                java.util.ArrayDeque<Runnable> fileLoaderQueue = new java.util.ArrayDeque<>();

                Object op1 = new Object();
                activeOps.put(fileName, op1);
                ledger.recordExternalLoad(fileName, op1);

                Object consumer = new Object();
                AtomicInteger ready = new AtomicInteger(0);
                AtomicInteger failed = new AtomicInteger(0);
                AtomicInteger replacementStarted = new AtomicInteger(0);
                CopyMediaCacheCoordinator.CacheSession<Object> session = new CopyMediaCacheCoordinator.CacheSession<>(
                        name -> {}, name -> ledger.releaseCopyConsumerWithoutCancel(name, consumer), () -> {}, null,
                        new CopyMediaCacheCoordinator.CacheSession.Listener<>() {
                            @Override public void onReady(Map<Object, String> p) { ready.incrementAndGet(); }
                            @Override public void onFailed() { failed.incrementAndGet(); }
                            @Override public void onCancelled() { throw new AssertionError(); }
                        });
                SharedDownloadOwnershipLedger.CopyLoadListener listener = new SharedDownloadOwnershipLedger.CopyLoadListener() {
                    @Override public void onOperationBound(String fn, Object op) { session.bindFileOperation(fn, op); }
                    @Override public void onOperationLoaded(String fn, Object op, String path) { session.onFileLoaded(fn, op, path, m -> null); }
                    @Override public void onOperationFailed(String fn, Object op, int reason) { session.onFileFailed(fn, op, m -> null); }
                };
                session.enqueuePending(fileName, new Object());
                session.markFileLoadStarted(fileName, true);

                Runnable queuedCopyJoin = () -> {
                    Object existing = activeOps.get(fileName);
                    if (existing != null) {
                        SharedDownloadOwnershipLedger.TerminalOutcome latched =
                                ledger.recordCopyLoadOrGetTerminalOutcome(fileName, existing, consumer, null, false, listener);
                        listener.onOperationBound(fileName, existing);
                        if (latched != null) {
                            if (latched.loaded) {
                                listener.onOperationLoaded(fileName, existing, latched.loadedFilePath);
                            } else {
                                listener.onOperationFailed(fileName, existing, latched.failReason);
                            }
                        }
                    } else {
                        // Active op1 was already removed -> clean handoff to fresh op2!
                        Object op2 = new Object();
                        replacementStarted.incrementAndGet();
                        activeOps.put(fileName, op2);
                        ledger.recordCopyLoad(fileName, op2, consumer, null, false, listener);
                        listener.onOperationBound(fileName, op2);
                        List<SharedDownloadOwnershipLedger.CopyLoadListener> op2Listeners =
                                ledger.finishOperationAndRemove(fileName, op2, success, success ? "/cache/op2.mp4" : null, 0);
                        activeOps.remove(fileName, op2);
                        for (SharedDownloadOwnershipLedger.CopyLoadListener l : op2Listeners) {
                            if (success) l.onOperationLoaded(fileName, op2, "/cache/op2.mp4");
                            else l.onOperationFailed(fileName, op2, 0);
                        }
                    }
                };
                Runnable queuedTerminal = () -> {
                    activeOps.remove(fileName, op1);
                    List<SharedDownloadOwnershipLedger.CopyLoadListener> listeners =
                            ledger.finishOperationAndRemove(fileName, op1, success, success ? "/cache/op1.mp4" : null, 0);
                    for (SharedDownloadOwnershipLedger.CopyLoadListener l : listeners) {
                        if (success) l.onOperationLoaded(fileName, op1, "/cache/op1.mp4");
                        else l.onOperationFailed(fileName, op1, 0);
                    }
                };

                if (joinBeforeTerminal) {
                    fileLoaderQueue.add(queuedCopyJoin);
                    fileLoaderQueue.add(queuedTerminal);
                } else {
                    fileLoaderQueue.add(queuedTerminal);
                    fileLoaderQueue.add(queuedCopyJoin);
                }
                while (!fileLoaderQueue.isEmpty()) {
                    fileLoaderQueue.poll().run();
                }

                assertTrue("Must settle in FIFO order joinBeforeTerminal=" + joinBeforeTerminal + " success=" + success,
                        session.isSettled());
                assertEquals(success ? 1 : 0, ready.get());
                assertEquals(success ? 0 : 1, failed.get());
                assertEquals(joinBeforeTerminal ? 0 : 1, replacementStarted.get());
                assertEquals(0, ledger.getCopyConsumerCount(fileName));
                assertEquals(0, ledger.getTrackedFileCount());
            }
        }

        // Part B: Cross-queue ledger terminal latching (complete/fail snapshot before onOperationRemoved).
        for (boolean success : new boolean[]{true, false}) {
            SharedDownloadOwnershipLedger ledger = new SharedDownloadOwnershipLedger();
            Object op = new Object();
            ledger.recordExternalLoad(fileName, op);

            if (success) {
                assertTrue(ledger.completeOperationAndTakeListeners(fileName, op, "/cache/latched.mp4").isEmpty());
            } else {
                assertTrue(ledger.failOperationAndTakeListeners(fileName, op, 0).isEmpty());
            }

            Object lateConsumer = new Object();
            AtomicInteger lateReady = new AtomicInteger(0);
            AtomicInteger lateFailed = new AtomicInteger(0);
            AtomicReference<Map<Object, String>> delivered = new AtomicReference<>();
            Object msg = new Object();
            CopyMediaCacheCoordinator.CacheSession<Object> lateSession = new CopyMediaCacheCoordinator.CacheSession<>(
                    name -> {}, name -> ledger.releaseCopyConsumerWithoutCancel(name, lateConsumer), () -> {}, null,
                    new CopyMediaCacheCoordinator.CacheSession.Listener<>() {
                        @Override public void onReady(Map<Object, String> p) { lateReady.incrementAndGet(); delivered.set(p); }
                        @Override public void onFailed() { lateFailed.incrementAndGet(); }
                        @Override public void onCancelled() { throw new AssertionError(); }
                    });
            SharedDownloadOwnershipLedger.CopyLoadListener lateListener = new SharedDownloadOwnershipLedger.CopyLoadListener() {
                @Override public void onOperationBound(String fn, Object o) { lateSession.bindFileOperation(fn, o); }
                @Override public void onOperationLoaded(String fn, Object o, String path) { lateSession.onFileLoaded(fn, o, path, m -> null); }
                @Override public void onOperationFailed(String fn, Object o, int reason) { lateSession.onFileFailed(fn, o, m -> null); }
            };
            lateSession.enqueuePending(fileName, msg);
            lateSession.markFileLoadStarted(fileName, true);

            // Late join hits the ALREADY-terminal ledger entry before onOperationRemoved -> settles immediately!
            ledger.recordCopyLoad(fileName, op, lateConsumer, null, false, lateListener);
            ledger.onOperationRemoved(fileName, op);

            assertTrue("Latched terminal outcome must settle late join immediately (success=" + success + ")",
                    lateSession.isSettled());
            assertEquals(success ? 1 : 0, lateReady.get());
            assertEquals(success ? 0 : 1, lateFailed.get());
            if (success) {
                assertEquals("/cache/latched.mp4", delivered.get().get(msg));
            }
            assertEquals(0, ledger.getCopyConsumerCount(fileName));
            assertEquals(0, ledger.getTrackedFileCount());
        }
    }
}
