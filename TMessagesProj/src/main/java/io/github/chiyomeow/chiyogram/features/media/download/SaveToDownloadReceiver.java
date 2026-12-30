package io.github.chiyomeow.chiyogram.features.media.download;

import static org.telegram.messenger.LocaleController.getString;

import android.annotation.SuppressLint;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.BuildConfig;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationsController;
import org.telegram.messenger.R;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import io.github.chiyomeow.chiyogram.ui.theme.NotificationThemeColors;

/**
 * Non-exported {@link BroadcastReceiver} managing save-to-downloads progress notifications and
 * thread-safe cancellation callbacks.
 *
 * <p>Replaces legacy {@code tw.nekomimi.nekogram.SaveToDownloadReceiver}, guarding against null
 * intents, duplicate cancellation races, early cancellation before delayed notification display,
 * and late progress updates after cancellation.
 */
public class SaveToDownloadReceiver extends BroadcastReceiver {

    public static final String NOTIFICATION_TAG = "MediaController";
    public static final String ACTION_CANCEL_DOWNLOAD = BuildConfig.APPLICATION_ID + ".CANCEL_SAVE_TO_DOWNLOAD";
    public static final String EXTRA_ID = BuildConfig.APPLICATION_ID + ".NOTIFICATION_ID";
    public static final String EXTRA_SESSION = BuildConfig.APPLICATION_ID + ".NOTIFICATION_SESSION";
    public static final String CANCEL_DATA_SCHEME = "chiyogram-download";
    public static final String CANCEL_DATA_AUTHORITY = "cancel";

    private static final int MAX_REMEMBERED_TERMINAL_IDS = 256;

    /**
     * Pure-Java thread-safe notification lifecycle coordinator for download progress/cancellation,
     * scoped to a unique per-process {@code sessionToken} so stale cancel broadcasts delivered
     * after a process restart never pollute terminal state or cancel a newly allocated task.
     */
    public static final class NotificationTracker<T> {
        private final String sessionToken;
        private final AtomicInteger nextId = new AtomicInteger(0);
        private final ConcurrentHashMap<Integer, Entry<T>> activeEntries = new ConcurrentHashMap<>();
        private final Map<Integer, Boolean> terminalIds = Collections.synchronizedMap(
                new LinkedHashMap<Integer, Boolean>(MAX_REMEMBERED_TERMINAL_IDS, 0.75f, false) {
                    @Override
                    protected boolean removeEldestEntry(Map.Entry<Integer, Boolean> eldest) {
                        return size() > MAX_REMEMBERED_TERMINAL_IDS;
                    }
                });

        public NotificationTracker() {
            this(UUID.randomUUID().toString());
        }

        public NotificationTracker(@NonNull String sessionToken) {
            this.sessionToken = Objects.requireNonNull(sessionToken, "sessionToken");
        }

        @NonNull
        public String getSessionToken() {
            return sessionToken;
        }

        private static final class Entry<T> {
            final T payload;
            @Nullable
            final Runnable cancelCallback;

            Entry(T payload, @Nullable Runnable cancelCallback) {
                this.payload = payload;
                this.cancelCallback = cancelCallback;
            }
        }

        public int createNotificationId() {
            return nextId.getAndIncrement();
        }

        /**
         * Registers and shows a notification unless {@code notificationId} has already been
         * cancelled or completed (e.g. fast download finishing before delayed show).
         */
        public boolean registerAndShow(
                int notificationId,
                @NonNull T payload,
                @Nullable Runnable cancelCallback,
                @NonNull Consumer<T> onNotify
        ) {
            synchronized (terminalIds) {
                if (terminalIds.containsKey(notificationId)) {
                    return false;
                }
                activeEntries.put(notificationId, new Entry<>(payload, cancelCallback));
            }
            onNotify.accept(payload);
            return true;
        }

        /**
         * Updates an active notification with clamped progress {@code [0..100]}. Late progress
         * updates arriving after cancellation/completion are safely dropped without resurrecting
         * the notification.
         */
        public boolean updateProgress(
                int notificationId,
                int progress,
                @NonNull ProgressUpdater<T> onUpdate
        ) {
            int clamped = Math.max(0, Math.min(100, progress));
            Entry<T> entry;
            synchronized (terminalIds) {
                if (terminalIds.containsKey(notificationId)) {
                    return false;
                }
                entry = activeEntries.get(notificationId);
                if (entry == null) {
                    return false;
                }
            }
            onUpdate.update(entry.payload, clamped);
            return true;
        }

        /**
         * Handles an external cancel broadcast scoped to {@code incomingSessionToken}.
         *
         * <p>If {@code incomingSessionToken} does not match this tracker's session (e.g., a stale
         * PendingIntent delivered from a dead process), the broadcast is ignored without polluting
         * {@code terminalIds} or cancelling any active task; if no active task currently owns
         * {@code notificationId}, {@code onDismiss} is still invoked to clear any orphaned
         * notification card from the dead process.
         */
        public boolean handleCancelBroadcast(
                @Nullable String incomingSessionToken,
                int notificationId,
                @NonNull Runnable onDismiss
        ) {
            if (notificationId < 0) {
                return false;
            }
            if (!sessionToken.equals(incomingSessionToken)) {
                boolean hasCurrentActive;
                synchronized (terminalIds) {
                    hasCurrentActive = activeEntries.containsKey(notificationId);
                }
                if (!hasCurrentActive) {
                    onDismiss.run();
                }
                return false;
            }
            Entry<T> removed;
            synchronized (terminalIds) {
                terminalIds.put(notificationId, Boolean.TRUE);
                removed = activeEntries.remove(notificationId);
            }
            if (removed != null && removed.cancelCallback != null) {
                removed.cancelCallback.run();
            }
            onDismiss.run();
            return removed != null;
        }

        /**
         * Convenience overload for same-session cancellation broadcasts.
         */
        public boolean handleCancelBroadcast(int notificationId, @NonNull Runnable onDismiss) {
            return handleCancelBroadcast(sessionToken, notificationId, onDismiss);
        }

        /**
         * Marks {@code notificationId} terminal (even if {@link #registerAndShow} has not fired
         * yet) and dismisses any visible notification without firing the user-cancel callback.
         */
        public void cancel(int notificationId, @NonNull Runnable onDismiss) {
            if (notificationId < 0) {
                return;
            }
            synchronized (terminalIds) {
                terminalIds.put(notificationId, Boolean.TRUE);
                activeEntries.remove(notificationId);
            }
            onDismiss.run();
        }
    }

    @FunctionalInterface
    public interface ProgressUpdater<T> {
        void update(@NonNull T payload, int clampedProgress);
    }

    private static final NotificationTracker<NotificationCompat.Builder> TRACKER = new NotificationTracker<>();

    @SuppressLint("StaticFieldLeak")
    private static volatile NotificationManagerCompat notificationManager;

    private static NotificationManagerCompat getNotificationManager() {
        NotificationManagerCompat current = notificationManager;
        if (current == null) {
            synchronized (SaveToDownloadReceiver.class) {
                current = notificationManager;
                if (current == null) {
                    current = NotificationManagerCompat.from(ApplicationLoader.applicationContext);
                    notificationManager = current;
                }
            }
        }
        return current;
    }

    /**
     * Builds a unique {@code Intent.data} URI string embedding both {@code sessionToken} and
     * {@code notificationId}. Because {@link Intent#filterEquals(Intent)} includes {@code data}
     * (unlike extras), PendingIntents created across different process sessions never share or
     * overwrite one another even when {@code notificationId} restarts from {@code 0}.
     */
    @NonNull
    public static String buildCancelDataUriString(@NonNull String sessionToken, int notificationId) {
        Objects.requireNonNull(sessionToken, "sessionToken");
        return CANCEL_DATA_SCHEME + "://" + CANCEL_DATA_AUTHORITY + "/" + sessionToken + "/" + notificationId;
    }

    /**
     * Builds the explicit non-exported cancel broadcast {@link Intent} with session-scoped
     * {@link Intent#setData(Uri)} identity and matching extras.
     */
    @NonNull
    public static Intent buildCancelBroadcastIntent(
            @NonNull Context context,
            @NonNull String sessionToken,
            int notificationId
    ) {
        return new Intent(context, SaveToDownloadReceiver.class)
                .setAction(ACTION_CANCEL_DOWNLOAD)
                .setData(Uri.parse(buildCancelDataUriString(sessionToken, notificationId)))
                .putExtra(EXTRA_ID, notificationId)
                .putExtra(EXTRA_SESSION, sessionToken);
    }

    @NonNull
    public static PendingIntent createCancelPendingIntent(
            @NonNull Context context,
            @NonNull String sessionToken,
            int notificationId
    ) {
        Intent intent = buildCancelBroadcastIntent(context, sessionToken, notificationId);
        return PendingIntent.getBroadcast(
                context,
                notificationId,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
    }

    @Override
    public void onReceive(@Nullable Context context, @Nullable Intent intent) {
        if (intent == null || !ACTION_CANCEL_DOWNLOAD.equals(intent.getAction())) {
            return;
        }
        int notificationId = intent.getIntExtra(EXTRA_ID, -1);
        String sessionToken = intent.getStringExtra(EXTRA_SESSION);
        Uri data = intent.getData();
        if (data != null && CANCEL_DATA_SCHEME.equals(data.getScheme())
                && CANCEL_DATA_AUTHORITY.equals(data.getHost())) {
            java.util.List<String> segments = data.getPathSegments();
            if (segments != null && segments.size() >= 2) {
                if (sessionToken == null || sessionToken.isEmpty()) {
                    sessionToken = segments.get(0);
                }
                if (notificationId < 0) {
                    try {
                        notificationId = Integer.parseInt(segments.get(1));
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        }
        if (notificationId >= 0) {
            final int idToCancel = notificationId;
            TRACKER.handleCancelBroadcast(sessionToken, idToCancel,
                    () -> getNotificationManager().cancel(NOTIFICATION_TAG, idToCancel));
        }
    }

    public static int createNotificationId() {
        return TRACKER.createNotificationId();
    }

    public static void showNotification(
            @Nullable Context context,
            int notificationId,
            int count,
            @Nullable Runnable callback
    ) {
        if (context == null || notificationId < 0) {
            return;
        }
        NotificationsController.checkOtherNotificationsChannel();
        PendingIntent pendingIntent = createCancelPendingIntent(
                context, TRACKER.getSessionToken(), notificationId);

        NotificationCompat.Builder builder = new NotificationCompat.Builder(
                context, NotificationsController.OTHER_NOTIFICATIONS_CHANNEL)
                .setContentTitle(LocaleController.formatPluralString("SaveToDownloadCount", count))
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setProgress(100, 0, true)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setColor(NotificationThemeColors.getNotificationColor())
                .setOngoing(true)
                .addAction(R.drawable.ic_close_white, getString(R.string.Cancel), pendingIntent);

        TRACKER.registerAndShow(notificationId, builder, callback,
                b -> getNotificationManager().notify(NOTIFICATION_TAG, notificationId, b.build()));
    }

    public static void updateNotification(int notificationId, int progress) {
        if (notificationId < 0) {
            return;
        }
        TRACKER.updateProgress(notificationId, progress, (builder, clamped) -> {
            builder.setProgress(100, clamped, false);
            getNotificationManager().notify(NOTIFICATION_TAG, notificationId, builder.build());
        });
    }

    public static void cancelNotification(int notificationId) {
        if (notificationId < 0) {
            return;
        }
        TRACKER.cancel(notificationId,
                () -> getNotificationManager().cancel(NOTIFICATION_TAG, notificationId));
    }
}
