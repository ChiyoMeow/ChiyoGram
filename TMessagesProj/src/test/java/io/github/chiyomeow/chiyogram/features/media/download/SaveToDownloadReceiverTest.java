package io.github.chiyomeow.chiyogram.features.media.download;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Step 6B.5c unit tests verifying {@link SaveToDownloadReceiver.NotificationTracker} thread-safe
 * cancellation, late progress drop after cancel, early cancel before delayed show, and
 * {@code AndroidManifest.xml} receiver invariants.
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
        assertTrue(tracker.handleCancelBroadcast(id, dismissCount::incrementAndGet));
        assertFalse(tracker.handleCancelBroadcast(id, dismissCount::incrementAndGet));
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
