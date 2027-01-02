package io.github.chiyomeow.chiyogram.features.media.background;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Binder;
import android.os.Build;
import android.os.IBinder;
import android.os.SystemClock;
import android.support.v4.media.MediaMetadataCompat;
import android.support.v4.media.session.MediaSessionCompat;
import android.support.v4.media.session.PlaybackStateCompat;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;

import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.LaunchActivity;

/**
 * Private {@code foregroundServiceType="mediaPlayback"} service hosting a single redacted
 * {@link MediaSessionCompat}, silent transport notification, audio focus lifecycle, and
 * {@link AudioManager#ACTION_AUDIO_BECOMING_NOISY} handling for Phase 6D screen-off video playback.
 *
 * <p>Privacy & {@code targetSdk=36} guarantees:
 * <ul>
 *   <li>Notification and MediaSession metadata ALWAYS use generic redacted text from first
 *       publication ({@link BackgroundVideoPolicy#buildRedactedMetadata}) with
 *       {@link NotificationCompat#VISIBILITY_PRIVATE} and zero artwork, titles, or file paths.</li>
 *   <li>Every {@link #ACTION_START_SESSION} foreground-service start satisfies
 *       {@link ServiceCompat#startForeground} immediately before checking whether the session is
 *       stale so Android never raises {@code ForegroundServiceDidNotStartInTimeException}.</li>
 *   <li>Supports in-process local binding while the viewer is visible (zero notification while on
 *       bright screen) so screen-off promotion can complete before {@code PhotoViewer.onStop()}.</li>
 * </ul>
 */
public final class BackgroundVideoPlaybackService extends Service {

    public static final String ACTION_START_SESSION =
            "io.github.chiyomeow.chiyogram.bgvideo.START_SESSION";
    public static final String ACTION_STOP_SESSION =
            "io.github.chiyomeow.chiyogram.bgvideo.STOP_SESSION";
    public static final String ACTION_PLAY =
            "io.github.chiyomeow.chiyogram.bgvideo.PLAY";
    public static final String ACTION_PAUSE =
            "io.github.chiyomeow.chiyogram.bgvideo.PAUSE";
    public static final String ACTION_CLOSE =
            "io.github.chiyomeow.chiyogram.bgvideo.CLOSE";
    public static final String EXTRA_SESSION_ID = "session_id";

    private static final String CHANNEL_ID = "chiyogram_bg_video_playback";
    private static final int NOTIFICATION_ID = 0x43485650;

    /**
     * Pure-Java decision outcome for {@link #ACTION_START_SESSION} in {@link #onStartCommand} so
     * delayed stale start intents from an ended session A can never tear down a newer live
     * foreground session B (e.g., rapid screen-off -> screen-on -> screen-off).
     */
    public enum StartCommandAction {
        /**
         * Incoming session is invalid/stale while THIS service is already foreground for a
         * different live session B: refresh B's foreground notification (satisfying any pending
         * {@code startForegroundService()} contract) and drop stale A without calling teardown.
         */
        KEEP_AND_REFRESH_ACTIVE_SESSION,
        /**
         * Incoming session matches the currently foregrounded active session (e.g., delayed
         * {@code startForegroundService()} delivery after synchronous warm-bind promotion).
         */
        REFRESH_SAME_SESSION,
        /**
         * Incoming session is live and not yet foregrounded as the active session: promote it.
         */
        PROMOTE_INCOMING_SESSION,
        /**
         * Incoming session is invalid/stale AND no other live foreground session exists: satisfy
         * the {@code startForeground()} contract with a redacted stub and immediately stop cleanly.
         */
        SATISFY_STUB_AND_STOP
    }

    /**
     * Pure-Java decision helper for {@link #ACTION_START_SESSION} testable off-device on JVM.
     */
    @NonNull
    public static StartCommandAction decideStartSessionAction(
            long incomingSessionId,
            boolean incomingSessionLive,
            boolean foregroundStarted,
            long currentActiveSessionId,
            boolean currentActiveSessionLive
    ) {
        if (incomingSessionId <= 0L || !incomingSessionLive) {
            if (foregroundStarted && currentActiveSessionId > 0L && currentActiveSessionLive) {
                return StartCommandAction.KEEP_AND_REFRESH_ACTIVE_SESSION;
            }
            return StartCommandAction.SATISFY_STUB_AND_STOP;
        }
        if (foregroundStarted && currentActiveSessionId == incomingSessionId) {
            return StartCommandAction.REFRESH_SAME_SESSION;
        }
        return StartCommandAction.PROMOTE_INCOMING_SESSION;
    }

    public final class LocalBinder extends Binder {
        @NonNull
        public BackgroundVideoPlaybackService getService() {
            return BackgroundVideoPlaybackService.this;
        }
    }

    private final IBinder localBinder = new LocalBinder();

    @Nullable
    private AudioManager audioManager;
    @Nullable
    private AudioFocusRequest audioFocusRequest;
    @Nullable
    private MediaSessionCompat mediaSession;

    private long activeSessionId = 0L;
    private boolean foregroundStarted = false;
    /** Whether an AudioFocusRequest is currently registered with AudioManager and must be abandoned. */
    private boolean audioFocusRegistered = false;
    /** Whether this service currently holds active playback focus permission (false during transient loss). */
    private boolean audioFocusCurrentlyGranted = false;
    private boolean noisyReceiverRegistered = false;
    private boolean lastPublishedPlaying = true;
    private boolean destroyed = false;

    private final AudioManager.OnAudioFocusChangeListener focusChangeListener = focusChange -> {
        final long sessionId = activeSessionId;
        if (sessionId <= 0L) {
            return;
        }
        BackgroundVideoCoordinator coordinator = BackgroundVideoCoordinator.getInstance();
        switch (focusChange) {
            case AudioManager.AUDIOFOCUS_LOSS:
                audioFocusRegistered = false;
                audioFocusCurrentlyGranted = false;
                coordinator.onAudioFocusLostPermanently(sessionId);
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
                audioFocusCurrentlyGranted = false;
                coordinator.onPauseRequested(
                        sessionId,
                        BackgroundVideoStateMachine.PauseReason.AUDIO_FOCUS_LOSS_TRANSIENT);
                break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK:
                coordinator.onAudioDuckChanged(sessionId, true);
                break;
            case AudioManager.AUDIOFOCUS_GAIN:
                audioFocusCurrentlyGranted = true;
                coordinator.onAudioDuckChanged(sessionId, false);
                coordinator.onAudioFocusRegained(sessionId);
                break;
            default:
                break;
        }
    };

    private final BroadcastReceiver becomingNoisyReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent != null && AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction())) {
                final long sessionId = activeSessionId;
                if (sessionId > 0L) {
                    BackgroundVideoCoordinator.getInstance().onPauseRequested(
                            sessionId,
                            BackgroundVideoStateMachine.PauseReason.BECOMING_NOISY);
                }
            }
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        destroyed = false;
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        ensureNotificationChannel();
        ensureMediaSession();
        BackgroundVideoCoordinator.getInstance().attachLiveService(this);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return localBinder;
    }

    @Override
    public int onStartCommand(@Nullable Intent intent, int flags, int startId) {
        if (intent == null || intent.getAction() == null) {
            if (!foregroundStarted) {
                stopSelf(startId);
            }
            return START_NOT_STICKY;
        }
        final String action = intent.getAction();
        final long sessionId = intent.getLongExtra(EXTRA_SESSION_ID, 0L);
        final BackgroundVideoCoordinator coordinator = BackgroundVideoCoordinator.getInstance();

        if (ACTION_START_SESSION.equals(action)) {
            boolean incomingLive = sessionId > 0L && coordinator.isSessionActiveOrPreparing(sessionId);
            boolean currentLive = activeSessionId > 0L && coordinator.isSessionActiveOrPreparing(activeSessionId);
            StartCommandAction decision = decideStartSessionAction(
                    sessionId,
                    incomingLive,
                    foregroundStarted,
                    activeSessionId,
                    currentLive
            );
            switch (decision) {
                case KEEP_AND_REFRESH_ACTIVE_SESSION:
                    // Delayed/stale start for session A arrived while live session B is already
                    // foreground: satisfy Android's startForegroundService() contract by
                    // refreshing B's notification without touching B's audio focus, noisy
                    // receiver, MediaSession, or activeSessionId!
                    try {
                        promoteForegroundNotification(activeSessionId, lastPublishedPlaying);
                    } catch (RuntimeException ignore) {
                    }
                    return START_NOT_STICKY;
                case SATISFY_STUB_AND_STOP:
                    // No other live foreground session exists: satisfy startForegroundService()
                    // contract first, then tear down immediately.
                    satisfyStartForegroundThenStop(startId);
                    if (sessionId > 0L) {
                        coordinator.onServiceConfirmed(sessionId, false, SystemClock.elapsedRealtime());
                    }
                    return START_NOT_STICKY;
                case REFRESH_SAME_SESSION:
                    // Already promoted synchronously via bound fast path: refresh FGS contract
                    // cleanly and let the state machine's idempotent duplicate-confirmation path
                    // handle it.
                    try {
                        promoteForegroundNotification(sessionId, lastPublishedPlaying);
                        coordinator.onServiceConfirmed(sessionId, audioFocusCurrentlyGranted, SystemClock.elapsedRealtime());
                    } catch (RuntimeException e) {
                        coordinator.onServiceStartFailed(sessionId);
                        teardownSession(sessionId, startId);
                    }
                    return START_NOT_STICKY;
                case PROMOTE_INCOMING_SESSION:
                default:
                    if (!promoteSessionInternal(sessionId)) {
                        teardownSession(sessionId, startId);
                    }
                    return START_NOT_STICKY;
            }
        }

        if (ACTION_STOP_SESSION.equals(action)) {
            if ((sessionId <= 0L && activeSessionId <= 0L) || (sessionId > 0L && sessionId == activeSessionId)) {
                teardownSession(sessionId, startId);
            } else if (!foregroundStarted) {
                stopSelf(startId);
            }
            return START_NOT_STICKY;
        }

        if (ACTION_PAUSE.equals(action)) {
            if (sessionId > 0L) {
                coordinator.onPauseRequested(
                        sessionId,
                        BackgroundVideoStateMachine.PauseReason.USER_NOTIFICATION_PAUSE);
            } else if (!foregroundStarted) {
                stopSelf(startId);
            }
            return START_NOT_STICKY;
        }

        if (ACTION_PLAY.equals(action)) {
            if (sessionId > 0L) {
                coordinator.onUserPlayFromNotification(sessionId);
            } else if (!foregroundStarted) {
                stopSelf(startId);
            }
            return START_NOT_STICKY;
        }

        if (ACTION_CLOSE.equals(action)) {
            if (sessionId > 0L) {
                coordinator.onUserCloseNotification(sessionId);
            } else if (!foregroundStarted) {
                teardownSession(0L, startId);
            }
            return START_NOT_STICKY;
        }

        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        destroyed = true;
        BackgroundVideoCoordinator.getInstance().detachLiveService(this);
        unregisterNoisyReceiver();
        releaseAudioFocusInternal();
        if (mediaSession != null) {
            try {
                mediaSession.setActive(false);
                mediaSession.release();
            } catch (RuntimeException ignore) {
            }
            mediaSession = null;
        }
        foregroundStarted = false;
        activeSessionId = 0L;
        super.onDestroy();
    }

    boolean isAlive() {
        return !destroyed;
    }

    /**
     * In-process fast path invoked on the main thread when the service is already warm-bound so
     * {@code startForeground} + audio focus confirmation can complete before {@code onStop()}.
     */
    boolean tryPromoteSynchronously(long sessionId) {
        if (destroyed || sessionId <= 0L) {
            return false;
        }
        return promoteSessionInternal(sessionId);
    }

    void updatePublishedState(long sessionId, boolean playing) {
        if (sessionId <= 0L || sessionId != activeSessionId || !foregroundStarted) {
            return;
        }
        lastPublishedPlaying = playing;
        Notification notification = buildRedactedNotification(sessionId, playing);
        updateMediaSessionState(playing);
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            try {
                nm.notify(NOTIFICATION_ID, notification);
            } catch (RuntimeException ignore) {
            }
        }
    }

    void releaseAudioFocusForSession(long sessionId) {
        if (sessionId <= 0L || sessionId == activeSessionId) {
            releaseAudioFocusInternal();
        }
    }

    boolean requestAudioFocusForResume(long sessionId) {
        if (sessionId <= 0L || sessionId != activeSessionId) {
            return false;
        }
        return requestAudioFocusInternal();
    }

    void stopForSession(long sessionId) {
        if (sessionId <= 0L || sessionId == activeSessionId) {
            teardownSession(sessionId, -1);
        }
    }

    private boolean promoteSessionInternal(long sessionId) {
        activeSessionId = sessionId;
        lastPublishedPlaying = true;
        try {
            promoteForegroundNotification(sessionId, true);
        } catch (RuntimeException e) {
            BackgroundVideoCoordinator.getInstance().onServiceStartFailed(sessionId);
            return false;
        }
        registerNoisyReceiver();
        boolean focusGranted = requestAudioFocusInternal();
        BackgroundVideoCoordinator.getInstance().onServiceConfirmed(
                sessionId, focusGranted, SystemClock.elapsedRealtime());
        return focusGranted;
    }

    private void promoteForegroundNotification(long sessionId, boolean playing) {
        ensureNotificationChannel();
        ensureMediaSession();
        updateMediaSessionState(playing);
        Notification notification = buildRedactedNotification(sessionId, playing);
        int fgsType = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                : 0;
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType);
        foregroundStarted = true;
    }

    private void satisfyStartForegroundThenStop(int startId) {
        try {
            ensureNotificationChannel();
            Notification stub = buildRedactedNotification(0L, false);
            int fgsType = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                    ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                    : 0;
            ServiceCompat.startForeground(this, NOTIFICATION_ID, stub, fgsType);
            foregroundStarted = true;
        } catch (RuntimeException ignore) {
        }
        teardownSession(0L, startId);
    }

    private void teardownSession(long sessionId, int startId) {
        unregisterNoisyReceiver();
        releaseAudioFocusInternal();
        if (mediaSession != null) {
            try {
                mediaSession.setPlaybackState(new PlaybackStateCompat.Builder()
                        .setState(PlaybackStateCompat.STATE_STOPPED, 0L, 0f)
                        .setActions(0L)
                        .build());
                mediaSession.setActive(false);
            } catch (RuntimeException ignore) {
            }
        }
        if (foregroundStarted) {
            try {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE);
            } catch (RuntimeException ignore) {
            }
            foregroundStarted = false;
        }
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            try {
                nm.cancel(NOTIFICATION_ID);
            } catch (RuntimeException ignore) {
            }
        }
        if (sessionId <= 0L || sessionId == activeSessionId) {
            activeSessionId = 0L;
        }
        if (startId > 0) {
            stopSelf(startId);
        } else {
            stopSelf();
        }
    }

    private void ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null || nm.getNotificationChannel(CHANNEL_ID) != null) {
            return;
        }
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                BackgroundVideoPolicy.DEFAULT_REDACTED_TITLE,
                NotificationManager.IMPORTANCE_LOW
        );
        channel.setSound(null, null);
        channel.enableVibration(false);
        channel.setShowBadge(false);
        channel.setLockscreenVisibility(Notification.VISIBILITY_PRIVATE);
        nm.createNotificationChannel(channel);
    }

    private void ensureMediaSession() {
        if (mediaSession != null) {
            return;
        }
        mediaSession = new MediaSessionCompat(getApplicationContext(), "ChiyoBackgroundVideo");
        mediaSession.setCallback(new MediaSessionCompat.Callback() {
            @Override
            public void onPlay() {
                final long sid = activeSessionId;
                if (sid > 0L) {
                    BackgroundVideoCoordinator.getInstance().onUserPlayFromNotification(sid);
                }
            }

            @Override
            public void onPause() {
                final long sid = activeSessionId;
                if (sid > 0L) {
                    BackgroundVideoCoordinator.getInstance().onPauseRequested(
                            sid,
                            BackgroundVideoStateMachine.PauseReason.USER_NOTIFICATION_PAUSE);
                }
            }

            @Override
            public void onStop() {
                final long sid = activeSessionId;
                if (sid > 0L) {
                    BackgroundVideoCoordinator.getInstance().onUserCloseNotification(sid);
                }
            }
        });
    }

    private void updateMediaSessionState(boolean playing) {
        if (mediaSession == null) {
            return;
        }
        BackgroundVideoPolicy.RedactedMetadata meta = buildLocalizedRedactedMetadata(playing);
        MediaMetadataCompat.Builder metaBuilder = new MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, meta.title)
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, meta.subtitle);
        mediaSession.setMetadata(metaBuilder.build());

        long actions = PlaybackStateCompat.ACTION_PLAY_PAUSE
                | PlaybackStateCompat.ACTION_PLAY
                | PlaybackStateCompat.ACTION_PAUSE
                | PlaybackStateCompat.ACTION_STOP;
        int state = playing ? PlaybackStateCompat.STATE_PLAYING : PlaybackStateCompat.STATE_PAUSED;
        mediaSession.setPlaybackState(new PlaybackStateCompat.Builder()
                .setState(state, PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN, playing ? 1.0f : 0.0f)
                .setActions(actions)
                .build());
        mediaSession.setActive(true);
    }

    @NonNull
    private BackgroundVideoPolicy.RedactedMetadata buildLocalizedRedactedMetadata(boolean playing) {
        String appName = LocaleController.getString(R.string.NagramX);
        String playingSub = LocaleController.getString(R.string.BackgroundVideoPlaying);
        String pausedSub = LocaleController.getString(R.string.BackgroundVideoPaused);
        return BackgroundVideoPolicy.buildRedactedMetadata(playing, appName, playingSub, pausedSub);
    }

    @NonNull
    private Notification buildRedactedNotification(long sessionId, boolean playing) {
        BackgroundVideoPolicy.RedactedMetadata meta = buildLocalizedRedactedMetadata(playing);

        Intent openIntent = new Intent(getApplicationContext(), LaunchActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent contentIntent = PendingIntent.getActivity(
                getApplicationContext(),
                0,
                openIntent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
        );

        PendingIntent playPauseIntent = buildControlIntent(
                playing ? ACTION_PAUSE : ACTION_PLAY, sessionId);
        PendingIntent closeIntent = buildControlIntent(ACTION_CLOSE, sessionId);

        String playPauseLabel = playing
                ? LocaleController.getString(R.string.AccActionPause)
                : LocaleController.getString(R.string.AccActionPlay);
        String closeLabel = LocaleController.getString(R.string.Close);

        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        builder.setSmallIcon(R.drawable.player)
                .setContentTitle(meta.title)
                .setContentText(meta.subtitle)
                .setContentIntent(contentIntent)
                .setDeleteIntent(closeIntent)
                .setOngoing(playing)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_TRANSPORT)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .addAction(new Notification.Action.Builder(
                        playing ? R.drawable.ic_action_pause : R.drawable.ic_action_play,
                        playPauseLabel,
                        playPauseIntent
                ).build())
                .addAction(new Notification.Action.Builder(
                        R.drawable.ic_close_white,
                        closeLabel,
                        closeIntent
                ).build());

        if (mediaSession != null && mediaSession.getSessionToken() != null) {
            Object rawToken = mediaSession.getSessionToken().getToken();
            if (rawToken instanceof android.media.session.MediaSession.Token frameworkToken) {
                builder.setStyle(new Notification.MediaStyle()
                        .setMediaSession(frameworkToken)
                        .setShowActionsInCompactView(0, 1));
            }
        }
        return builder.build();
    }

    @NonNull
    private PendingIntent buildControlIntent(@NonNull String action, long sessionId) {
        Intent intent = new Intent(getApplicationContext(), BackgroundVideoPlaybackService.class);
        intent.setAction(action);
        intent.setData(Uri.parse("chiyogram-bgvideo://control/" + action + "/" + sessionId));
        intent.putExtra(EXTRA_SESSION_ID, sessionId);
        return PendingIntent.getService(
                getApplicationContext(),
                0,
                intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT
        );
    }

    private boolean requestAudioFocusInternal() {
        if (audioFocusCurrentlyGranted) {
            return true;
        }
        if (audioManager == null) {
            return false;
        }
        try {
            int result;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (audioFocusRequest == null) {
                    AudioAttributes attrs = new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                            .build();
                    audioFocusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                            .setAudioAttributes(attrs)
                            .setAcceptsDelayedFocusGain(false)
                            .setOnAudioFocusChangeListener(focusChangeListener)
                            .build();
                }
                result = audioManager.requestAudioFocus(audioFocusRequest);
            } else {
                //noinspection deprecation
                result = audioManager.requestAudioFocus(
                        focusChangeListener,
                        AudioManager.STREAM_MUSIC,
                        AudioManager.AUDIOFOCUS_GAIN);
            }
            boolean granted = (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED);
            if (granted) {
                audioFocusRegistered = true;
            }
            audioFocusCurrentlyGranted = granted;
            return granted;
        } catch (RuntimeException e) {
            audioFocusCurrentlyGranted = false;
            return false;
        }
    }

    private void releaseAudioFocusInternal() {
        if (!audioFocusRegistered || audioManager == null) {
            audioFocusRegistered = false;
            audioFocusCurrentlyGranted = false;
            return;
        }
        audioFocusRegistered = false;
        audioFocusCurrentlyGranted = false;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && audioFocusRequest != null) {
                audioManager.abandonAudioFocusRequest(audioFocusRequest);
            } else {
                //noinspection deprecation
                audioManager.abandonAudioFocus(focusChangeListener);
            }
        } catch (RuntimeException ignore) {
        }
    }

    private void registerNoisyReceiver() {
        if (noisyReceiverRegistered) {
            return;
        }
        try {
            ContextCompat.registerReceiver(
                    this,
                    becomingNoisyReceiver,
                    new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                    ContextCompat.RECEIVER_NOT_EXPORTED
            );
            noisyReceiverRegistered = true;
        } catch (RuntimeException ignore) {
        }
    }

    private void unregisterNoisyReceiver() {
        if (!noisyReceiverRegistered) {
            return;
        }
        noisyReceiverRegistered = false;
        try {
            unregisterReceiver(becomingNoisyReceiver);
        } catch (RuntimeException ignore) {
        }
    }
}
