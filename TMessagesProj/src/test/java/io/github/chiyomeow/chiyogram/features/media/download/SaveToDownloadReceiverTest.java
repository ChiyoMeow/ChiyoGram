package io.github.chiyomeow.chiyogram.features.media.download;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Step 6B.5c & 6B.1 unit tests verifying {@link SaveToDownloadReceiver.NotificationTracker}
 * thread-safe cancellation, process-session broadcast isolation, {@link CancellableFileCopier}
 * mid-copy cancellation & target cleanup, and {@code AndroidManifest.xml} receiver invariants.
 */
public class SaveToDownloadReceiverTest {

    @Test
    public void cancelBroadcastInvokesCallbackOnceAndDropsLateProgressUpdates() {
        SaveToDownloadReceiver.NotificationTracker<String> tracker =
                new SaveToDownloadReceiver.NotificationTracker<>();
        int id = tracker.createNotificationId();
        AtomicInteger notifyCount = new AtomicInteger(0);
        AtomicInteger updateCount = new AtomicInteger(0);
        AtomicInteger lastProgress = new AtomicInteger(-1);
        AtomicInteger cancelCallbacks = new AtomicInteger(0);
        AtomicInteger dismissCount = new AtomicInteger(0);

        assertTrue(tracker.registerAndShow(id, "builder", cancelCallbacks::incrementAndGet,
                b -> notifyCount.incrementAndGet()));
        assertEquals(1, notifyCount.get());

        // Normal update + clamping
        assertTrue(tracker.updateProgress(id, 42, (b, p) -> {
            updateCount.incrementAndGet();
            lastProgress.set(p);
        }));
        assertEquals(42, lastProgress.get());
        assertTrue(tracker.updateProgress(id, 250, (b, p) -> {
            updateCount.incrementAndGet();
            lastProgress.set(p);
        }));
        assertEquals(100, lastProgress.get());

        // User cancels via broadcast; duplicate broadcast MUST NOT invoke callback twice!
        assertTrue(tracker.handleCancelBroadcast(tracker.getSessionToken(), id, dismissCount::incrementAndGet));
        assertFalse(tracker.handleCancelBroadcast(tracker.getSessionToken(), id, dismissCount::incrementAndGet));
        assertEquals("Cancel callback must fire exactly once", 1, cancelCallbacks.get());
        assertEquals(2, dismissCount.get());

        // Late progress update arriving after cancel MUST be dropped without resurrecting notification!
        int updatesBeforeLate = updateCount.get();
        assertFalse(tracker.updateProgress(id, 99, (b, p) -> updateCount.incrementAndGet()));
        assertEquals(updatesBeforeLate, updateCount.get());
    }

    @Test
    public void earlyCancelBeforeDelayedShowPreventsStaleNotificationPopup() {
        SaveToDownloadReceiver.NotificationTracker<String> tracker =
                new SaveToDownloadReceiver.NotificationTracker<>();
        int id = tracker.createNotificationId();
        AtomicInteger notifyCount = new AtomicInteger(0);
        AtomicInteger dismissCount = new AtomicInteger(0);

        // Fast download finishes and cancels BEFORE 250ms delayed showNotification runs.
        tracker.cancel(id, dismissCount::incrementAndGet);
        assertEquals(1, dismissCount.get());

        // Delayed showNotification fires afterwards -> MUST be ignored!
        assertFalse(tracker.registerAndShow(id, "stale", () -> {}, b -> notifyCount.incrementAndGet()));
        assertEquals(0, notifyCount.get());
    }

    @Test
    public void staleBroadcastBeforeFirstAllocationMustNotMuteTheNextSave() {
        var oldProcess = new SaveToDownloadReceiver.NotificationTracker<String>();
        int previousId = oldProcess.createNotificationId();
        oldProcess.registerAndShow(previousId, "previous", () -> {}, b -> {});

        var newProcess = new SaveToDownloadReceiver.NotificationTracker<String>();
        AtomicInteger staleDismissed = new AtomicInteger(0);
        assertFalse(newProcess.handleCancelBroadcast(
                oldProcess.getSessionToken(), previousId, staleDismissed::incrementAndGet));
        assertEquals("Orphan notification from dead process may be dismissed", 1, staleDismissed.get());

        int id = newProcess.createNotificationId();
        AtomicInteger shown = new AtomicInteger();
        assertTrue("Old cancel suppressed a new save",
                newProcess.registerAndShow(id, "current", () -> {}, b -> shown.incrementAndGet()));
        assertEquals(1, shown.get());
    }

    @Test
    public void staleBroadcastAfterFirstAllocationMustNotCancelDifferentSave() {
        var oldProcess = new SaveToDownloadReceiver.NotificationTracker<String>();
        int previousId = oldProcess.createNotificationId();
        oldProcess.registerAndShow(previousId, "previous", () -> {}, b -> {});

        var newProcess = new SaveToDownloadReceiver.NotificationTracker<String>();
        int id = newProcess.createNotificationId();
        AtomicInteger cancelled = new AtomicInteger();
        AtomicInteger dismissed = new AtomicInteger();
        newProcess.registerAndShow(id, "current", cancelled::incrementAndGet, b -> {});

        assertFalse(newProcess.handleCancelBroadcast(
                oldProcess.getSessionToken(), previousId, dismissed::incrementAndGet));
        assertEquals("Previous process cancelled an unrelated save", 0, cancelled.get());
        assertEquals("Stale broadcast must NOT dismiss an active new-process notification", 0, dismissed.get());

        // Null/missing session extra from legacy intent is also safely ignored.
        assertFalse(newProcess.handleCancelBroadcast(null, id, dismissed::incrementAndGet));
        assertEquals(0, cancelled.get());
        assertEquals(0, dismissed.get());

        // PendingIntent Intent.data URIs must differ across sessions even for identical notificationId=0!
        String oldUri = SaveToDownloadReceiver.buildCancelDataUriString(oldProcess.getSessionToken(), previousId);
        String newUri = SaveToDownloadReceiver.buildCancelDataUriString(newProcess.getSessionToken(), id);
        assertFalse("Intent.data URI must isolate PendingIntent identity across sessions",
                oldUri.equals(newUri));
        assertTrue(oldUri.startsWith(SaveToDownloadReceiver.CANCEL_DATA_SCHEME + "://"
                + SaveToDownloadReceiver.CANCEL_DATA_AUTHORITY + "/"));
    }

    @Test
    public void cancellableFileCopierAbortsMidCopyClosesStreamsAndDeletesPendingTarget() throws Exception {
        AtomicBoolean cancelled = new AtomicBoolean(false);
        CountDownLatch firstChunkWritten = new CountDownLatch(1);
        CountDownLatch allowSecondChunk = new CountDownLatch(1);
        AtomicBoolean inputClosed = new AtomicBoolean(false);
        AtomicBoolean outputClosed = new AtomicBoolean(false);
        AtomicInteger createdCount = new AtomicInteger(0);
        AtomicInteger committedCount = new AtomicInteger(0);
        AtomicReference<String> deletedTarget = new AtomicReference<>();

        InputStream blockingInput = new InputStream() {
            private int calls = 0;

            @Override
            public int read() {
                throw new UnsupportedOperationException();
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                calls++;
                if (calls == 1) {
                    b[off] = 1;
                    b[off + 1] = 2;
                    return 2;
                }
                if (calls == 2) {
                    firstChunkWritten.countDown();
                    try {
                        allowSecondChunk.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return -1;
                    }
                    b[off] = 3;
                    b[off + 1] = 4;
                    return 2;
                }
                return -1;
            }

            @Override
            public void close() {
                inputClosed.set(true);
            }
        };

        ByteArrayOutputStream capturedOut = new ByteArrayOutputStream() {
            @Override
            public void close() throws IOException {
                outputClosed.set(true);
                super.close();
            }
        };

        AtomicReference<String> resultRef = new AtomicReference<>("UNSET");
        AtomicReference<Throwable> errorRef = new AtomicReference<>();
        Thread worker = new Thread(() -> {
            try {
                String res = CancellableFileCopier.saveToManagedTarget(
                        cancelled::get,
                        () -> {
                            createdCount.incrementAndGet();
                            return "content://media/downloads/42";
                        },
                        target -> {
                            try (InputStream in = blockingInput; ByteArrayOutputStream out = capturedOut) {
                                return CancellableFileCopier.copyStream(in, out, 4L, cancelled::get, null);
                            }
                        },
                        target -> {
                            committedCount.incrementAndGet();
                            return true;
                        },
                        deletedTarget::set
                );
                resultRef.set(res);
            } catch (Throwable t) {
                errorRef.set(t);
            }
        });
        worker.start();

        assertTrue("Expected first chunk to finish before blocking",
                firstChunkWritten.await(5, TimeUnit.SECONDS));
        cancelled.set(true);
        allowSecondChunk.countDown();
        worker.join(5000);

        assertNull("Worker must not throw on cancellation", errorRef.get());
        assertNull("Cancelled save must return null", resultRef.get());
        assertEquals(1, createdCount.get());
        assertEquals("Cancelled save must NEVER commit target", 0, committedCount.get());
        assertEquals("Cancelled save must delete created MediaStore target",
                "content://media/downloads/42", deletedTarget.get());
        assertTrue("Input stream must be closed", inputClosed.get());
        assertTrue("Output stream must be closed", outputClosed.get());
        assertEquals("Second chunk must NOT be written after cancellation", 2, capturedOut.size());
    }

    @Test
    public void cancellableFileCopierSkipsTargetCreationWhenPreCancelledAndCommitsWhenUninterrupted() throws Exception {
        AtomicInteger preCancelCreateCount = new AtomicInteger(0);
        AtomicInteger preCancelDeleteCount = new AtomicInteger(0);
        String preCancelled = CancellableFileCopier.saveToManagedTarget(
                () -> true,
                () -> {
                    preCancelCreateCount.incrementAndGet();
                    return "content://media/downloads/99";
                },
                target -> true,
                target -> true,
                target -> preCancelDeleteCount.incrementAndGet()
        );
        assertNull(preCancelled);
        assertEquals("Pre-cancelled save must NOT insert a MediaStore row", 0, preCancelCreateCount.get());
        assertEquals(0, preCancelDeleteCount.get());

        byte[] payload = "chiyogram-download-payload".getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        AtomicLong lastReported = new AtomicLong(0);
        AtomicInteger committed = new AtomicInteger(0);
        AtomicInteger deleted = new AtomicInteger(0);
        String ok = CancellableFileCopier.saveToManagedTarget(
                () -> false,
                () -> "content://media/downloads/100",
                target -> CancellableFileCopier.copyStream(
                        new ByteArrayInputStream(payload), out, payload.length,
                        () -> false, (copied, total) -> lastReported.set(copied)),
                target -> {
                    committed.incrementAndGet();
                    return true;
                },
                target -> deleted.incrementAndGet()
        );
        assertEquals("content://media/downloads/100", ok);
        assertArrayEquals(payload, out.toByteArray());
        assertEquals(payload.length, lastReported.get());
        assertEquals(1, committed.get());
        assertEquals(0, deleted.get());
    }

    @Test
    public void cancellableWaiterDrainsMultiFileLatchOnCancelAndHandlesSingleCompletionAndPreCancel() throws Exception {
        // Case 1: Live photo missing both photo + video (needCount = 2), neither completed before cancel.
        var dualWaiter = new CancellableFileCopier.CancellableWaiter(2);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch exited = new CountDownLatch(1);
        Thread worker = new Thread(() -> {
            entered.countDown();
            try {
                dualWaiter.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                exited.countDown();
            }
        });
        worker.start();
        assertTrue(entered.await(5, TimeUnit.SECONDS));
        dualWaiter.cancelAndReleaseAll();
        assertTrue("Worker waiting on 2 live-photo files must exit promptly on cancel",
                exited.await(5, TimeUnit.SECONDS));
        assertEquals(0L, dualWaiter.getRemainingCount());
        assertTrue(dualWaiter.isCancelled());

        // Case 2: 1 of 2 files completed before cancel.
        var partialWaiter = new CancellableFileCopier.CancellableWaiter(2);
        partialWaiter.countDownOne();
        assertEquals(1L, partialWaiter.getRemainingCount());
        partialWaiter.cancelAndReleaseAll();
        assertEquals(0L, partialWaiter.getRemainingCount());
        partialWaiter.await();

        // Case 3: Cancelled BEFORE await() is entered.
        var preCancelled = new CancellableFileCopier.CancellableWaiter(2);
        preCancelled.cancelAndReleaseAll();
        assertEquals(0L, preCancelled.getRemainingCount());
        preCancelled.await();
    }

    @Test
    public void cancellableFileCopierDeletesTargetOnWriteExceptionAndZeroRowCommitFailure() throws Exception {
        AtomicInteger commitCalls = new AtomicInteger(0);
        AtomicReference<String> deletedOnWriteError = new AtomicReference<>();
        boolean threw = false;
        try {
            CancellableFileCopier.saveToManagedTarget(
                    () -> false,
                    () -> "content://media/downloads/write-err",
                    target -> {
                        throw new IOException("disk full during motion photo write");
                    },
                    target -> {
                        commitCalls.incrementAndGet();
                        return true;
                    },
                    deletedOnWriteError::set
            );
        } catch (IOException expected) {
            threw = true;
        }
        assertTrue(threw);
        assertEquals(0, commitCalls.get());
        assertEquals("Write exception must still delete newly inserted MediaStore row",
                "content://media/downloads/write-err", deletedOnWriteError.get());

        // Zero-row IS_PENDING publish (resolver.update() == 0 -> commit returns false) must delete target & return null!
        AtomicReference<String> deletedOnZeroRow = new AtomicReference<>();
        String zeroRowResult = CancellableFileCopier.saveToManagedTarget(
                () -> false,
                () -> "content://media/downloads/zero-row",
                target -> true,
                target -> false,
                deletedOnZeroRow::set
        );
        assertNull("Zero-row MediaStore publish must fail cleanly", zeroRowResult);
        assertEquals("Zero-row MediaStore publish must delete pending row",
                "content://media/downloads/zero-row", deletedOnZeroRow.get());
    }

    @Test
    public void manifestDeclaresMigratedSaveToDownloadReceiverNonExported() throws Exception {
        File manifestFile = new File("TMessagesProj/src/main/AndroidManifest.xml");
        if (!manifestFile.isFile()) {
            manifestFile = new File("../TMessagesProj/src/main/AndroidManifest.xml");
        }
        String manifest = new String(Files.readAllBytes(manifestFile.toPath()), StandardCharsets.UTF_8);
        assertTrue(manifest.contains("io.github.chiyomeow.chiyogram.features.media.download.SaveToDownloadReceiver"));
        assertTrue(manifest.contains("android:name=\"${applicationId}.CANCEL_SAVE_TO_DOWNLOAD\""));
        assertFalse(manifest.contains("tw.nekomimi.nekogram.SaveToDownloadReceiver"));
    }
}
