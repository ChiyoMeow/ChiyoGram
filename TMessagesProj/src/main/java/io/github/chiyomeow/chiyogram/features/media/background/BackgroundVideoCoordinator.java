package io.github.chiyomeow.chiyogram.features.media.background;

import android.app.KeyguardManager;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.media.AudioManager;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import org.telegram.messenger.AppGlobalConfig;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.voip.VoIPService;

import java.lang.ref.WeakReference;
import java.util.function.IntPredicate;

/**
 * Single process-wide Android coordinator connecting {@link BackgroundVideoStateMachine},
 * {@link BackgroundVideoPlaybackService}, wake/Wi-Fi locks, screen/unlock transitions, and
 * {@code PhotoViewer} without modifying native {@code ConnectionsManager} network policies.
 *
 * <p>Architecture & privacy notes:
 * <ul>
 *   <li>Hidden-account lookup is injected from {@code integrations/telegram/ChiyoFeatureWiring}
 *       so {@code features/media} has zero forbidden dependency on {@code features/privacy}.</li>
 *   <li>All diagnostic logs emit strictly anonymous closed-enum events and numeric playback
 *       counters via {@link BackgroundVideoPolicy#formatAnonymousDiagnostic} and
 *       {@link BackgroundVideoPolicy#formatAnonymousHeartbeat} — zero account IDs, chat names,
 *       captions, URLs, or file paths.</li>
 * </ul>
 */
public final class BackgroundVideoCoordinator implements BackgroundVideoStateMachine.ResourceActions {

    private static final String LOG_TAG = "ChiyoBgVideo";
    private static final long HEARTBEAT_INTERVAL_MS = 30_000L;
    private static final long WAKE_LOCK_TIMEOUT_MS = 3 * 60 * 60 * 1000L; // 3h safety cap

    /**
     * Minimal callback interface implemented by {@code PhotoViewer} for the currently bound
     * native video player.
     */
    public interface ViewerBridge {
        void disableVideoTrackForBackground();

        void restoreVideoTrackOnly();

        boolean restoreVideoTrackAndRebindSurface();

        void pauseNativePlayer();

        void resumeNativePlayer();

        void setDuckVolume(float volume);

        long getPlaybackPositionMs();

        long getBufferedPositionMs();

        long getDurationMs();

        boolean isPlayWhenReady();

        int getExoPlaybackState();

        void requestForegroundRestoreIfUnlocked();
    }

    private static final BackgroundVideoCoordinator INSTANCE = new BackgroundVideoCoordinator();
    private static volatile IntPredicate accountHiddenChecker = account -> false;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final BackgroundVideoStateMachine stateMachine =
            new BackgroundVideoStateMachine(this, BackgroundVideoStateMachine.DEFAULT_PREPARE_TIMEOUT_MS);

    @Nullable
    private BackgroundVideoPlaybackService liveService;
    private boolean warmServiceBound = false;
    private boolean screenUnlockReceiverRegistered = false;

    @Nullable
    private PowerManager.WakeLock wakeLock;
    @Nullable
    private WifiManager.WifiLock wifiLock;

    @Nullable
    private WeakReference<ViewerBridge> activeBridgeRef;
    private long sessionOriginElapsedMs = 0L;

    private final Runnable prepareTimeoutRunnable = () -> {
        if (stateMachine.checkPrepareTimeout(SystemClock.elapsedRealtime())) {
            logAnonymous(0L, BackgroundVideoPolicy.DiagnosticEvent.PREPARE_TIMEOUT);
        }
    };

    private final Runnable heartbeatRunnable = new Runnable() {
        @Override
        public void run() {
            BackgroundVideoSession session = stateMachine.getActiveSession();
            BackgroundVideoStateMachine.State st = stateMachine.getState();
            if (session == null || (st != BackgroundVideoStateMachine.State.ACTIVE_PLAYING
                    && st != BackgroundVideoStateMachine.State.ACTIVE_PAUSED)) {
                return;
            }
            ViewerBridge bridge = getActiveBridge();
            long posMs = bridge != null ? bridge.getPlaybackPositionMs() : 0L;
            long bufMs = bridge != null ? bridge.getBufferedPositionMs() : 0L;
            long durMs = bridge != null ? bridge.getDurationMs() : -1L;
            boolean pwr = bridge != null && bridge.isPlayWhenReady();
            int exo = bridge != null ? bridge.getExoPlaybackState() : 0;
            BackgroundVideoPolicy.TransportKind transport = resolveTransportKind(session.account);
            long relMs = sessionOriginElapsedMs > 0L
                    ? Math.max(0L, SystemClock.elapsedRealtime() - sessionOriginElapsedMs)
                    : 0L;
            Log.i(LOG_TAG, BackgroundVideoPolicy.formatAnonymousHeartbeat(
                    relMs,
                    session.sessionId,
                    st,
                    stateMachine.getActiveResourceCount(),
                    posMs,
                    bufMs,
                    durMs,
                    pwr,
                    exo,
                    transport
            ));
            mainHandler.postDelayed(this, HEARTBEAT_INTERVAL_MS);
        }
    };

    private final ServiceConnection warmConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            if (service instanceof BackgroundVideoPlaybackService.LocalBinder binder) {
                BackgroundVideoPlaybackService svc = binder.getService();
                if (svc.isAlive()) {
                    liveService = svc;
                }
            }
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            liveService = null;
            warmServiceBound = false;
        }

        @Override
        public void onBindingDied(ComponentName name) {
            liveService = null;
            warmServiceBound = false;
        }

        @Override
        public void onNullBinding(ComponentName name) {
            liveService = null;
            warmServiceBound = false;
        }
    };

    private final BroadcastReceiver screenUnlockReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null || intent.getAction() == null) {
                return;
            }
            if (Intent.ACTION_SCREEN_ON.equals(intent.getAction())) {
                if (isDeviceLocked(context)) {
                    stateMachine.onScreenTurnedOnWhileLocked();
                } else {
                    ViewerBridge bridge = getActiveBridge();
                    if (bridge != null) {
                        bridge.requestForegroundRestoreIfUnlocked();
                    }
                }
            } else if (Intent.ACTION_USER_PRESENT.equals(intent.getAction())) {
                ViewerBridge bridge = getActiveBridge();
                if (bridge != null) {
                    bridge.requestForegroundRestoreIfUnlocked();
                }
            }
        }
    };

    private BackgroundVideoCoordinator() {
    }

    @NonNull
    public static BackgroundVideoCoordinator getInstance() {
        return INSTANCE;
    }

    public static void setAccountHiddenChecker(@Nullable IntPredicate checker) {
        accountHiddenChecker = checker != null ? checker : account -> false;
    }

    public static boolean isAccountHidden(int account) {
        try {
            return accountHiddenChecker.test(account);
        } catch (RuntimeException ignore) {
            return false;
        }
    }

    public static boolean isDeviceInteractive(@Nullable Context context) {
        Context app = context != null ? context.getApplicationContext() : ApplicationLoader.applicationContext;
        if (app == null) {
            return true;
        }
        try {
            PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
            return pm == null || pm.isInteractive();
        } catch (RuntimeException ignore) {
            return true;
        }
    }

    public static boolean isDeviceLocked(@Nullable Context context) {
        Context app = context != null ? context.getApplicationContext() : ApplicationLoader.applicationContext;
        if (app == null) {
            return false;
        }
        try {
            KeyguardManager km = (KeyguardManager) app.getSystemService(Context.KEYGUARD_SERVICE);
            return km != null && km.isKeyguardLocked();
        } catch (RuntimeException ignore) {
            return false;
        }
    }

    public static boolean isAnyCallActive(@Nullable Context context) {
        try {
            if (VoIPService.getSharedInstance() != null) {
                return true;
            }
        } catch (Throwable ignore) {
        }
        Context app = context != null ? context.getApplicationContext() : ApplicationLoader.applicationContext;
        if (app != null) {
            try {
                AudioManager am = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
                if (am != null) {
                    int mode = am.getMode();
                    if (mode == AudioManager.MODE_IN_CALL
                            || mode == AudioManager.MODE_IN_COMMUNICATION
                            || mode == AudioManager.MODE_RINGTONE) {
                        return true;
                    }
                }
            } catch (RuntimeException ignore) {
            }
        }
        return false;
    }

    @NonNull
    public BackgroundVideoStateMachine.State getState() {
        return stateMachine.getState();
    }

    public int getActiveResourceCount() {
        return stateMachine.getActiveResourceCount();
    }

    public boolean isSessionActiveOrPreparing(long sessionId) {
        BackgroundVideoSession active = stateMachine.getActiveSession();
        return active != null && active.sessionId == sessionId;
    }

    public boolean isBackgroundTakeoverActive() {
        BackgroundVideoStateMachine.State st = stateMachine.getState();
        return st == BackgroundVideoStateMachine.State.ACTIVE_PLAYING
                || st == BackgroundVideoStateMachine.State.ACTIVE_PAUSED;
    }

    public boolean isPreservingPausedState() {
        return stateMachine.isPreservingPausedState();
    }

    public boolean hasPendingSurfaceRebind() {
        return stateMachine.hasPendingSurfaceRebind();
    }

    /**
     * Returns {@code true} if the foreground viewer still needs to hand back an active background
     * session OR rebind the Surface of a surviving player whose video track was detached before
     * background playback ended/closed.
     */
    public boolean needsForegroundRestore() {
        return stateMachine.getState() != BackgroundVideoStateMachine.State.IDLE
                || stateMachine.hasPendingSurfaceRebind();
    }

    void attachLiveService(@NonNull BackgroundVideoPlaybackService service) {
        this.liveService = service;
    }

    void detachLiveService(@NonNull BackgroundVideoPlaybackService service) {
        if (this.liveService == service) {
            this.liveService = null;
        }
    }

    /**
     * Starts silent local warm-binding (zero notification, zero wake lock, zero audio focus) while
     * an eligible unmuted native video is preparing, before ExoPlayer finishes track extraction.
     * Once {@code STATE_READY} / tracks arrive, {@link #warmBindIfEligible} enforces full audio
     * track readiness and unbinds if the video is silent.
     */
    public void warmBindWhilePreparingIfEligible(@NonNull BackgroundVideoPolicy.EligibilityRequest brightScreenProbe) {
        if (stateMachine.getState() != BackgroundVideoStateMachine.State.IDLE) {
            return;
        }
        if (BackgroundVideoPolicy.isWarmBindPreEligible(brightScreenProbe)) {
            bindWarmService();
        } else {
            unbindWarmServiceIfIdle();
        }
    }

    /**
     * Warm-binds {@link BackgroundVideoPlaybackService} (zero notification, zero wake lock, zero
     * audio focus) while an eligible unmuted native video is actively playing on bright screen so
     * subsequent screen-off takeover can promote to foreground before {@code onStop()}.
     */
    public void warmBindIfEligible(@NonNull BackgroundVideoPolicy.EligibilityRequest brightScreenProbe) {
        if (stateMachine.getState() != BackgroundVideoStateMachine.State.IDLE) {
            return;
        }
        if (BackgroundVideoPolicy.isTakeoverEligible(brightScreenProbe)) {
            bindWarmService();
        } else {
            unbindWarmServiceIfIdle();
        }
    }

    public void unbindWarmServiceIfIdle() {
        if (stateMachine.getState() != BackgroundVideoStateMachine.State.IDLE || !warmServiceBound) {
            return;
        }
        Context app = ApplicationLoader.applicationContext;
        if (app == null) {
            warmServiceBound = false;
            return;
        }
        warmServiceBound = false;
        try {
            app.unbindService(warmConnection);
        } catch (RuntimeException ignore) {
        }
    }

    /**
     * Called from {@code PhotoViewer.onPause()} to start asynchronous foreground-service
     * preparation when the screen is turning off.
     */
    public void onViewerPause(
            @NonNull BackgroundVideoPolicy.EligibilityRequest eligibility,
            @NonNull Object playerToken,
            @NonNull ViewerBridge bridge
    ) {
        if (eligibility.transitionReason != BackgroundVideoPolicy.TransitionReason.SCREEN_OFF) {
            // Do NOT tear down the warm local binding on onPause() while still interactive: on
            // Android 14-16 devices where PowerManager.isInteractive() flips between onPause() and
            // onStop(), keeping the warm binding intact lets onViewerStop() promote synchronously.
            // True APP_BACKGROUND switches still unbind cleanly in onViewerStop().
            return;
        }
        BackgroundVideoPolicy.DenialReason denial = BackgroundVideoPolicy.evaluateTakeover(eligibility);
        if (denial != BackgroundVideoPolicy.DenialReason.ALLOWED) {
            if (stateMachine.getState() == BackgroundVideoStateMachine.State.IDLE) {
                logAnonymous(0L, BackgroundVideoPolicy.DiagnosticEvent.PREPARE_DENIED);
                unbindWarmServiceIfIdle();
            }
            return;
        }
        activeBridgeRef = new WeakReference<>(bridge);
        long now = SystemClock.elapsedRealtime();
        if (stateMachine.getState() == BackgroundVideoStateMachine.State.IDLE) {
            sessionOriginElapsedMs = now;
        }
        long sessionId = stateMachine.beginPreparing(eligibility, playerToken, now);
        if (sessionId > 0L) {
            logAnonymous(sessionId, BackgroundVideoPolicy.DiagnosticEvent.PREPARE_STARTED);
            mainHandler.removeCallbacks(prepareTimeoutRunnable);
            mainHandler.postDelayed(prepareTimeoutRunnable, BackgroundVideoStateMachine.DEFAULT_PREPARE_TIMEOUT_MS);
        }
    }

    /**
     * Called from {@code PhotoViewer.onStop()}. Returns {@code true} ONLY if background takeover
     * is validly committed and the caller should skip stock {@code pauseVideoOrWeb()}.
     */
    public boolean onViewerStop(
            @NonNull BackgroundVideoPolicy.EligibilityRequest eligibility,
            @NonNull Object playerToken,
            @NonNull ViewerBridge bridge
    ) {
        long now = SystemClock.elapsedRealtime();
        // Handle devices where PowerManager.isInteractive() flipped between onPause() and onStop()
        // while the service was already warm-bound.
        BackgroundVideoPlaybackService warmService = liveService;
        if (stateMachine.getState() == BackgroundVideoStateMachine.State.IDLE
                && eligibility.transitionReason == BackgroundVideoPolicy.TransitionReason.SCREEN_OFF
                && warmService != null
                && warmService.isAlive()
                && BackgroundVideoPolicy.isTakeoverEligible(eligibility)) {
            activeBridgeRef = new WeakReference<>(bridge);
            sessionOriginElapsedMs = now;
            long sessionId = stateMachine.beginPreparing(eligibility, playerToken, now);
            if (sessionId > 0L) {
                logAnonymous(sessionId, BackgroundVideoPolicy.DiagnosticEvent.PREPARE_STARTED);
            }
        } else if (stateMachine.getActiveSession() != null
                && stateMachine.getActiveSession().playerToken == playerToken) {
            activeBridgeRef = new WeakReference<>(bridge);
        }

        boolean keepPlaying = stateMachine.onViewerStop(eligibility, playerToken, now);
        BackgroundVideoSession active = stateMachine.getActiveSession();
        if (keepPlaying && active != null) {
            mainHandler.removeCallbacks(prepareTimeoutRunnable);
            registerScreenUnlockReceiver();
            startHeartbeat();
            logAnonymous(active.sessionId, BackgroundVideoPolicy.DiagnosticEvent.TAKEOVER_COMMITTED);
        } else {
            mainHandler.removeCallbacks(prepareTimeoutRunnable);
            stopHeartbeat();
            unregisterScreenUnlockReceiver();
            logAnonymous(0L, BackgroundVideoPolicy.DiagnosticEvent.TAKEOVER_ABORTED_AT_STOP);
            unbindWarmServiceIfIdle();
        }
        return keepPlaying;
    }

    /**
     * Attempts to hand playback back to the visible, unlocked foreground viewer once a valid
     * Surface is ready.
     */
    public boolean onViewerForegroundReturn(
            int account,
            long accountUserId,
            @Nullable String mediaIdentity,
            @Nullable Object playerToken,
            boolean viewerVisible,
            boolean deviceUnlocked,
            boolean surfaceReady,
            @Nullable ViewerBridge bridge
    ) {
        if (bridge != null && ((stateMachine.getActiveSession() != null
                && stateMachine.getActiveSession().playerToken == playerToken)
                || stateMachine.hasPendingSurfaceRebind())) {
            activeBridgeRef = new WeakReference<>(bridge);
        }
        BackgroundVideoSession before = stateMachine.getActiveSession();
        long prevId = before != null ? before.sessionId : 0L;
        boolean restored = stateMachine.onViewerForegroundReturn(
                account,
                accountUserId,
                mediaIdentity,
                playerToken,
                viewerVisible,
                deviceUnlocked,
                surfaceReady
        );
        if (restored) {
            mainHandler.removeCallbacks(prepareTimeoutRunnable);
            stopHeartbeat();
            unregisterScreenUnlockReceiver();
            if (!viewerVisible || stateMachine.isPreservingPausedState()) {
                unbindWarmServiceIfIdle();
            } else {
                bindWarmService();
            }
            logAnonymous(prevId, BackgroundVideoPolicy.DiagnosticEvent.FOREGROUND_RESTORED);
        } else if (stateMachine.getState() == BackgroundVideoStateMachine.State.IDLE) {
            mainHandler.removeCallbacks(prepareTimeoutRunnable);
            stopHeartbeat();
            if (!stateMachine.hasPendingSurfaceRebind()) {
                unregisterScreenUnlockReceiver();
            }
            unbindWarmServiceIfIdle();
        }
        return restored;
    }

    public void onPlayerCompleted(@NonNull Object playerToken) {
        BackgroundVideoSession active = stateMachine.getActiveSession();
        if (active != null && active.playerToken == playerToken) {
            long id = active.sessionId;
            if (stateMachine.onPlaybackEnded(id)) {
                onSessionEndedCleanup(id);
            }
        }
    }

    public void onPlayerError(@NonNull Object playerToken) {
        BackgroundVideoSession active = stateMachine.getActiveSession();
        if (active != null && active.playerToken == playerToken) {
            long id = active.sessionId;
            if (stateMachine.onPlayerError(id)) {
                onSessionEndedCleanup(id);
            }
        }
    }

    public void onPlayerReleased(@NonNull Object playerToken) {
        BackgroundVideoSession active = stateMachine.getActiveSession();
        long id = active != null ? active.sessionId : 0L;
        stateMachine.onPlayerReleased(playerToken);
        if (stateMachine.getState() == BackgroundVideoStateMachine.State.IDLE
                && !stateMachine.hasPendingSurfaceRebind()) {
            activeBridgeRef = null;
            onSessionEndedCleanup(id);
            unbindWarmServiceIfIdle();
        }
    }

    public void onAppLocked() {
        BackgroundVideoSession active = stateMachine.getActiveSession();
        long id = active != null ? active.sessionId : 0L;
        stateMachine.onAppLocked();
        onSessionEndedCleanup(id);
        unbindWarmServiceIfIdle();
    }

    public void onAccountLoggedOut(int account) {
        BackgroundVideoSession active = stateMachine.getActiveSession();
        long id = active != null ? active.sessionId : 0L;
        stateMachine.onAccountLoggedOut(account);
        if (stateMachine.getState() == BackgroundVideoStateMachine.State.IDLE) {
            onSessionEndedCleanup(id);
            unbindWarmServiceIfIdle();
        }
    }

    public void onAccountSlotOwnerChanged(int account, long currentUserId) {
        BackgroundVideoSession active = stateMachine.getActiveSession();
        long id = active != null ? active.sessionId : 0L;
        stateMachine.onAccountSlotOwnerChanged(account, currentUserId);
        if (stateMachine.getState() == BackgroundVideoStateMachine.State.IDLE) {
            onSessionEndedCleanup(id);
            unbindWarmServiceIfIdle();
        }
    }

    public void onEnteredPictureInPicture() {
        BackgroundVideoSession active = stateMachine.getActiveSession();
        long id = active != null ? active.sessionId : 0L;
        stateMachine.onEnteredPictureInPicture();
        if (stateMachine.getState() == BackgroundVideoStateMachine.State.IDLE) {
            onSessionEndedCleanup(id);
            unbindWarmServiceIfIdle();
        }
    }

    public void onExternalMediaStarted(long sourceSessionId) {
        BackgroundVideoSession active = stateMachine.getActiveSession();
        long id = active != null ? active.sessionId : 0L;
        if (stateMachine.onExternalMediaStarted(sourceSessionId)) {
            onSessionEndedCleanup(id);
            unbindWarmServiceIfIdle();
        }
    }

    void onServiceConfirmed(long sessionId, boolean audioFocusGranted, long nowElapsedMs) {
        BackgroundVideoStateMachine.State before = stateMachine.getState();
        boolean ok = stateMachine.onForegroundServiceConfirmed(sessionId, audioFocusGranted, nowElapsedMs);
        if (ok) {
            BackgroundVideoPolicy.DiagnosticEvent ev =
                    (before == BackgroundVideoStateMachine.State.PREPARING)
                            ? BackgroundVideoPolicy.DiagnosticEvent.FGS_CONFIRMED
                            : BackgroundVideoPolicy.DiagnosticEvent.FGS_DUPLICATE_CONFIRM;
            logAnonymous(sessionId, ev);
        } else {
            logAnonymous(sessionId, BackgroundVideoPolicy.DiagnosticEvent.FGS_STALE_CONFIRM);
        }
    }

    void onServiceStartFailed(long sessionId) {
        stateMachine.onForegroundServiceFailed(sessionId);
        onSessionEndedCleanup(sessionId);
        logAnonymous(sessionId, BackgroundVideoPolicy.DiagnosticEvent.FGS_FAILED);
    }

    void onPauseRequested(long sessionId, @NonNull BackgroundVideoStateMachine.PauseReason reason) {
        if (stateMachine.onPauseRequested(sessionId, reason)) {
            logAnonymous(sessionId, BackgroundVideoPolicy.DiagnosticEvent.PAUSE_REQUESTED);
            if (stateMachine.getState() == BackgroundVideoStateMachine.State.IDLE) {
                onSessionEndedCleanup(sessionId);
            }
        }
    }

    void onUserPlayFromNotification(long sessionId) {
        BackgroundVideoSession active = stateMachine.getActiveSession();
        if (active == null || active.sessionId != sessionId) {
            return;
        }
        boolean ownerStillValid = isAccountOwnerStillValid(active.account, active.accountUserId);
        boolean appLocked = SharedConfig.appLocked || SharedConfig.isWaitingForPasscodeEnter;
        boolean focusGranted = !appLocked && ownerStillValid
                && liveService != null
                && liveService.requestAudioFocusForResume(sessionId);
        if (stateMachine.onResumeRequested(sessionId, ownerStillValid, appLocked, focusGranted)) {
            logAnonymous(sessionId, BackgroundVideoPolicy.DiagnosticEvent.RESUME_REQUESTED);
        } else if (stateMachine.getState() == BackgroundVideoStateMachine.State.IDLE) {
            onSessionEndedCleanup(sessionId);
        }
    }

    void onAudioFocusRegained(long sessionId) {
        if (stateMachine.getState() != BackgroundVideoStateMachine.State.ACTIVE_PAUSED
                || stateMachine.isPreservingPausedState()) {
            return;
        }
        onUserPlayFromNotification(sessionId);
    }

    void onAudioDuckChanged(long sessionId, boolean duck) {
        BackgroundVideoSession active = stateMachine.getActiveSession();
        if (active == null || active.sessionId != sessionId) {
            return;
        }
        ViewerBridge bridge = getActiveBridge();
        if (bridge != null) {
            bridge.setDuckVolume(duck ? 0.25f : 1.0f);
        }
    }

    void onAudioFocusLostPermanently(long sessionId) {
        stateMachine.onAudioFocusLostPermanently(sessionId);
        if (stateMachine.getState() == BackgroundVideoStateMachine.State.IDLE) {
            onSessionEndedCleanup(sessionId);
        }
    }

    void onUserCloseNotification(long sessionId) {
        if (stateMachine.onUserCloseNotification(sessionId)) {
            onSessionEndedCleanup(sessionId);
        }
    }

    // ---- ResourceActions implementation (single-owner sink driven exclusively by stateMachine) ----

    @Override
    public void requestStartForegroundService(long sessionId) {
        Context app = ApplicationLoader.applicationContext;
        if (app == null) {
            throw new IllegalStateException("ApplicationContext unavailable");
        }
        Intent startIntent = new Intent(app, BackgroundVideoPlaybackService.class);
        startIntent.setAction(BackgroundVideoPlaybackService.ACTION_START_SESSION);
        startIntent.putExtra(BackgroundVideoPlaybackService.EXTRA_SESSION_ID, sessionId);
        ContextCompat.startForegroundService(app, startIntent);

        // If already warm-bound in-process, promote synchronously on the main thread so READY is
        // reached before PhotoViewer.onStop() executes (with zero main-thread blocking).
        BackgroundVideoPlaybackService service = liveService;
        if (service != null && service.isAlive()) {
            service.tryPromoteSynchronously(sessionId);
        }
    }

    @Override
    public void stopForegroundService(long sessionId) {
        BackgroundVideoPlaybackService service = liveService;
        if (service != null) {
            service.stopForSession(sessionId);
            return;
        }
        Context app = ApplicationLoader.applicationContext;
        if (app != null) {
            try {
                Intent stopIntent = new Intent(app, BackgroundVideoPlaybackService.class);
                stopIntent.setAction(BackgroundVideoPlaybackService.ACTION_STOP_SESSION);
                stopIntent.putExtra(BackgroundVideoPlaybackService.EXTRA_SESSION_ID, sessionId);
                app.startService(stopIntent);
            } catch (RuntimeException ignore) {
                try {
                    app.stopService(new Intent(app, BackgroundVideoPlaybackService.class));
                } catch (RuntimeException ignored) {
                }
            }
        }
    }

    @Override
    public void disableVideoTrack(long sessionId) {
        ViewerBridge bridge = getActiveBridge();
        if (bridge != null) {
            bridge.disableVideoTrackForBackground();
        }
    }

    @Override
    public void restoreVideoTrackOnly(long sessionId) {
        ViewerBridge bridge = getActiveBridge();
        if (bridge != null) {
            bridge.restoreVideoTrackOnly();
        }
    }

    @Override
    public void restoreVideoTrackAndSurface(long sessionId) {
        tryRestoreVideoTrackAndSurface(sessionId);
    }

    @Override
    public boolean tryRestoreVideoTrackAndSurface(long sessionId) {
        ViewerBridge bridge = getActiveBridge();
        return bridge != null && bridge.restoreVideoTrackAndRebindSurface();
    }

    @Override
    public void acquireWakeLock(long sessionId) {
        Context app = ApplicationLoader.applicationContext;
        if (app == null) {
            throw new IllegalStateException("ApplicationContext unavailable");
        }
        if (wakeLock == null) {
            PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ChiyoGram:BackgroundVideo");
                wakeLock.setReferenceCounted(false);
            }
        }
        if (wakeLock != null && !wakeLock.isHeld()) {
            wakeLock.acquire(WAKE_LOCK_TIMEOUT_MS);
        }
        if (wifiLock == null) {
            try {
                WifiManager wm = (WifiManager) app.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                if (wm != null) {
                    int mode = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                            ? WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                            : WifiManager.WIFI_MODE_FULL_HIGH_PERF;
                    wifiLock = wm.createWifiLock(mode, "ChiyoGram:BackgroundVideoWifi");
                    wifiLock.setReferenceCounted(false);
                }
            } catch (RuntimeException ignore) {
            }
        }
        if (wifiLock != null && !wifiLock.isHeld()) {
            try {
                wifiLock.acquire();
            } catch (RuntimeException ignore) {
            }
        }
    }

    @Override
    public void releaseWakeLock(long sessionId) {
        if (wifiLock != null && wifiLock.isHeld()) {
            try {
                wifiLock.release();
            } catch (RuntimeException ignore) {
            }
        }
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
    }

    @Override
    public void releaseAudioFocus(long sessionId) {
        BackgroundVideoPlaybackService service = liveService;
        if (service != null) {
            service.releaseAudioFocusForSession(sessionId);
        }
    }

    @Override
    public void pauseNativePlayer(long sessionId) {
        ViewerBridge bridge = getActiveBridge();
        if (bridge != null) {
            bridge.pauseNativePlayer();
        }
    }

    @Override
    public void resumeNativePlayer(long sessionId) {
        ViewerBridge bridge = getActiveBridge();
        if (bridge != null) {
            bridge.setDuckVolume(1.0f);
            bridge.resumeNativePlayer();
        }
    }

    @Override
    public void publishNotificationState(long sessionId, boolean playing) {
        BackgroundVideoPlaybackService service = liveService;
        if (service != null) {
            service.updatePublishedState(sessionId, playing);
        }
    }

    // ---- Internal helpers ----

    @Nullable
    private ViewerBridge getActiveBridge() {
        return activeBridgeRef != null ? activeBridgeRef.get() : null;
    }

    private void bindWarmService() {
        BackgroundVideoPlaybackService current = liveService;
        if (current != null && !current.isAlive()) {
            liveService = null;
            warmServiceBound = false;
        }
        if (warmServiceBound) {
            return;
        }
        Context app = ApplicationLoader.applicationContext;
        if (app == null) {
            return;
        }
        try {
            Intent intent = new Intent(app, BackgroundVideoPlaybackService.class);
            if (app.bindService(intent, warmConnection, Context.BIND_AUTO_CREATE)) {
                warmServiceBound = true;
            }
        } catch (RuntimeException ignore) {
            warmServiceBound = false;
        }
    }

    private void registerScreenUnlockReceiver() {
        if (screenUnlockReceiverRegistered) {
            return;
        }
        Context app = ApplicationLoader.applicationContext;
        if (app == null) {
            return;
        }
        try {
            IntentFilter filter = new IntentFilter();
            filter.addAction(Intent.ACTION_SCREEN_ON);
            filter.addAction(Intent.ACTION_USER_PRESENT);
            ContextCompat.registerReceiver(app, screenUnlockReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED);
            screenUnlockReceiverRegistered = true;
        } catch (RuntimeException ignore) {
        }
    }

    private void unregisterScreenUnlockReceiver() {
        if (!screenUnlockReceiverRegistered) {
            return;
        }
        screenUnlockReceiverRegistered = false;
        Context app = ApplicationLoader.applicationContext;
        if (app != null) {
            try {
                app.unregisterReceiver(screenUnlockReceiver);
            } catch (RuntimeException ignore) {
            }
        }
    }

    private void startHeartbeat() {
        mainHandler.removeCallbacks(heartbeatRunnable);
        mainHandler.postDelayed(heartbeatRunnable, HEARTBEAT_INTERVAL_MS);
    }

    private void stopHeartbeat() {
        mainHandler.removeCallbacks(heartbeatRunnable);
    }

    private void onSessionEndedCleanup(long sessionId) {
        mainHandler.removeCallbacks(prepareTimeoutRunnable);
        stopHeartbeat();
        if (!stateMachine.hasPendingSurfaceRebind()) {
            unregisterScreenUnlockReceiver();
        }
        unbindWarmServiceIfIdle();
        logAnonymous(sessionId, BackgroundVideoPolicy.DiagnosticEvent.TERMINATED);
    }

    private void logAnonymous(long sessionId, @NonNull BackgroundVideoPolicy.DiagnosticEvent event) {
        long relMs = sessionOriginElapsedMs > 0L
                ? Math.max(0L, SystemClock.elapsedRealtime() - sessionOriginElapsedMs)
                : 0L;
        Log.i(LOG_TAG, BackgroundVideoPolicy.formatAnonymousDiagnostic(
                relMs,
                sessionId,
                stateMachine.getState(),
                event,
                stateMachine.getActiveResourceCount()
        ));
    }

    private static boolean isAccountOwnerStillValid(int account, long expectedUserId) {
        if (account < 0 || account >= UserConfig.MAX_ACCOUNT_COUNT || expectedUserId <= 0L) {
            return false;
        }
        try {
            UserConfig uc = UserConfig.getInstance(account);
            if (!uc.isClientActivated()) {
                return false;
            }
            long currentUserId = uc.getClientUserId();
            return currentUserId == expectedUserId && !isAccountHidden(account);
        } catch (RuntimeException ignore) {
            return false;
        }
    }

    @NonNull
    private static BackgroundVideoPolicy.TransportKind resolveTransportKind(int account) {
        if (account >= 0 && account < UserConfig.MAX_ACCOUNT_COUNT) {
            return BackgroundVideoPolicy.TransportKind.RUST_MTPROTO;
        }
        return BackgroundVideoPolicy.TransportKind.TGNET;
    }
}
