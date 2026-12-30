package io.github.chiyomeow.chiyogram.features.media.download;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Step 6B.2.3 Android instrumentation test verifying that {@link SaveToDownloadReceiver}'s
 * {@link PendingIntent} identity is isolated per process session via {@link Intent#getData()}
 * so reusing {@code notificationId = 0} after restart never mutates or aliases an older handle.
 */
@RunWith(AndroidJUnit4.class)
public class SaveToDownloadPendingIntentTest {

    @Test
    public void sameNotificationIdAcrossDifferentSessionsProducesDistinctPendingIntents() {
        Context context = ApplicationProvider.getApplicationContext();
        String sessionOld = "session-old-process-001";
        String sessionNew = "session-new-process-002";

        Intent oldIntent = SaveToDownloadReceiver.buildCancelBroadcastIntent(context, sessionOld, 0);
        Intent newIntent = SaveToDownloadReceiver.buildCancelBroadcastIntent(context, sessionNew, 0);

        assertFalse("Intents for distinct sessions must NOT be filterEquals",
                oldIntent.filterEquals(newIntent));
        assertNotEquals(oldIntent.getData(), newIntent.getData());

        PendingIntent oldPi = SaveToDownloadReceiver.createCancelPendingIntent(context, sessionOld, 0);
        PendingIntent newPi = SaveToDownloadReceiver.createCancelPendingIntent(context, sessionNew, 0);
        try {
            assertNotEquals("Creating new session PendingIntent must NOT alias old session handle",
                    oldPi, newPi);

            // Re-acquiring with the same session & id must still match itself.
            PendingIntent newPiAgain = SaveToDownloadReceiver.createCancelPendingIntent(context, sessionNew, 0);
            assertEquals(newPi, newPiAgain);
        } finally {
            oldPi.cancel();
            newPi.cancel();
        }
    }
}
