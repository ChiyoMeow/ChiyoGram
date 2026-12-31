package io.github.chiyomeow.chiyogram.features.media.background;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Pure-Java asynchronous state machine governing screen-off background video playback ownership,
 * targetSdk-36-compatible two-step foreground-service confirmation, and at-most-once resource
 * cleanup.
 *
 * <p>Core guarantees:
 * <ul>
 *   <li>Main thread never blocks waiting for {@code startForeground} confirmation: if
 *       {@link #onViewerStop} reaches the pause decision point while still {@link State#PREPARING},
 *       it cancels the unconfirmed session and returns {@code false} so the viewer runs stock
 *       {@code pauseVideoOrWeb()}.</li>
 *   <li>Stale or late confirmation / timeout / notification callbacks for superseded or ended
 *       sessions can never revive playback; a late confirmation for an already-abandoned session
 *       only triggers service cleanup for that stale {@code sessionId}.</li>
 *   <li>{@code onPause} / {@code onStop} handoff preparation is deduplicated per active session.</li>
 *   <li>Screen-on while still on lockscreen does not restore or rebind the video surface; surface
 *       restoration runs ONLY when unlocked, viewer visible, valid surface ready, and owner
 *       (account, userId, media, playerToken) matches.</li>
 *   <li>Manual pause or {@code BECOMING_NOISY} pause is preserved across foreground return (never
 *       auto-resumed).</li>
 *   <li>Every held resource (foreground service, wake lock, audio focus, disabled video track) is
 *       released at most once even under racing stop/error/logout/app-lock triggers.</li>
 * </ul>
 */
public final class BackgroundVideoStateMachine {

    public static final long DEFAULT_PREPARE_TIMEOUT_MS = 2_000L;

    public enum State {
        IDLE,
        PREPARING,
        READY,
        ACTIVE_PLAYING,
        ACTIVE_PAUSED,
        RESTORING,
        STOPPING
    }

    public enum PauseReason {
        USER_NOTIFICATION_PAUSE,
        BECOMING_NOISY,
        AUDIO_FOCUS_LOSS_TRANSIENT
    }

    public enum StopReason {
        COMPLETED,
        USER_CLOSE,
        APP_LOCKED,
        ACCOUNT_LOGOUT,
        ACCOUNT_MISMATCH,
        AUDIO_FOCUS_LOSS_PERMANENT,
        EXTERNAL_MEDIA_PREEMPTED,
        PREPARING_TIMEOUT,
        FGS_START_FAILED,
        FOCUS_DENIED,
        PLAYER_ERROR,
        PLAYER_RELEASED,
        ENTERED_PIP,
        SUPERSEDED,
        UNCONFIRMED_AT_STOP,
        VIEWER_OWNER_CHANGED
    }

    /**
     * Single-owner side-effect sink injected by the Android coordinator in Phase 6D.1 and mocked
     * directly in offline JVM tests.
     */
    public interface ResourceActions {
        void requestStartForegroundService(long sessionId);

        void stopForegroundService(long sessionId);

        void disableVideoTrack(long sessionId);

        void restoreVideoTrackAndSurface(long sessionId);

        void acquireWakeLock(long sessionId);

        void releaseWakeLock(long sessionId);

        void releaseAudioFocus(long sessionId);

        void pauseNativePlayer(long sessionId);

        void resumeNativePlayer(long sessionId);

        void publishNotificationState(long sessionId, boolean playing);
    }

    private static final class ResourceLedger {
        boolean fgsRequested;
        boolean fgsStopSent;
        boolean videoTrackDisabled;
        boolean wakeLockHeld;
        boolean audioFocusHeld;

        int activeCount() {
            int count = 0;
            if (fgsRequested && !fgsStopSent) count++;
            if (videoTrackDisabled) count++;
            if (wakeLockHeld) count++;
            if (audioFocusHeld) count++;
            return count;
        }
    }

    private final ResourceActions actions;
    private final long prepareTimeoutMs;
    private final AtomicLong sessionSequence = new AtomicLong(0L);

    private State state = State.IDLE;
    @Nullable
    private BackgroundVideoSession activeSession = null;
    @Nullable
    private ResourceLedger ledger = null;
    @Nullable
    private StopReason lastStopReason = null;
    private boolean userOrNoisyPaused = false;
    private boolean handoffDecisionTaken = false;

    public BackgroundVideoStateMachine(@NonNull ResourceActions actions) {
        this(actions, DEFAULT_PREPARE_TIMEOUT_MS);
    }

    public BackgroundVideoStateMachine(@NonNull ResourceActions actions, long prepareTimeoutMs) {
        this.actions = Objects.requireNonNull(actions, "actions");
        if (prepareTimeoutMs <= 0L) {
            throw new IllegalArgumentException("prepareTimeoutMs must be positive");
        }
        this.prepareTimeoutMs = prepareTimeoutMs;
    }

    @NonNull
    public synchronized State getState() {
        return state;
    }

    @Nullable
    public synchronized BackgroundVideoSession getActiveSession() {
        return activeSession;
    }

    @Nullable
    public synchronized StopReason getLastStopReason() {
        return lastStopReason;
    }

    public synchronized int getActiveResourceCount() {
        return ledger != null ? ledger.activeCount() : 0;
    }

    public synchronized boolean isPreservingPausedState() {
        return userOrNoisyPaused;
    }

    /**
     * Initiates asynchronous foreground-service preparation while the viewer is still visible (or
     * during {@code onPause} when transitioning to screen-off). Deduplicated when the same owner
     * is already preparing or ready.
     *
     * @return the active session ID if preparation was started or already active for this owner,
     *         or {@code 0} if denied by {@link BackgroundVideoPolicy}
     */
    public synchronized long beginPreparing(
            @NonNull BackgroundVideoPolicy.EligibilityRequest eligibility,
            @NonNull Object playerToken,
            long nowElapsedMs
    ) {
        Objects.requireNonNull(eligibility, "eligibility");
        Objects.requireNonNull(playerToken, "playerToken");
        if (!BackgroundVideoPolicy.isTakeoverEligible(eligibility)) {
            return 0L;
        }
        if (activeSession != null && activeSession.matchesOwner(
                eligibility.account, eligibility.accountUserId, eligibility.mediaIdentity, playerToken)) {
            if (state == State.PREPARING || state == State.READY) {
                // Deduplicate repeated prepare calls across visible / onPause hooks.
                return activeSession.sessionId;
            }
            if (state == State.ACTIVE_PLAYING || state == State.ACTIVE_PAUSED) {
                return activeSession.sessionId;
            }
        }
        if (activeSession != null) {
            terminateLocked(StopReason.SUPERSEDED, true);
        }

        long id = sessionSequence.incrementAndGet();
        BackgroundVideoSession session = new BackgroundVideoSession(
                id,
                eligibility.account,
                eligibility.accountUserId,
                Objects.requireNonNull(eligibility.mediaIdentity),
                playerToken,
                nowElapsedMs
        );
        ResourceLedger newLedger = new ResourceLedger();
        newLedger.fgsRequested = true;

        activeSession = session;
        ledger = newLedger;
        state = State.PREPARING;
        userOrNoisyPaused = false;
        handoffDecisionTaken = false;
        lastStopReason = null;

        actions.requestStartForegroundService(id);
        return id;
    }

    /**
     * Called asynchronously once {@code BackgroundVideoPlaybackService} completes
     * {@code startForeground()} and audio focus acquisition.
     *
     * <p>If the session has already been abandoned, timed out, superseded, or failed at
     * {@link #onViewerStop}, this callback does NOT revive playback and instead issues a cleanup
     * {@link ResourceActions#stopForegroundService(long)} for the stale {@code sessionId}.
     *
     * @return {@code true} if the session transitioned to {@link State#READY}
     */
    public synchronized boolean onForegroundServiceConfirmed(
            long sessionId,
            boolean audioFocusGranted,
            long nowElapsedMs
    ) {
        if (activeSession == null || activeSession.sessionId != sessionId || state != State.PREPARING) {
            // Stale / late confirmation for an already-ended or superseded session: clean up FGS
            // and never revive or alter current playback!
            if (sessionId > 0L) {
                actions.stopForegroundService(sessionId);
            }
            return false;
        }
        if (nowElapsedMs - activeSession.createdAtElapsedMs > prepareTimeoutMs) {
            if (audioFocusGranted && ledger != null) {
                ledger.audioFocusHeld = true;
            }
            terminateLocked(StopReason.PREPARING_TIMEOUT, true);
            return false;
        }
        if (!audioFocusGranted) {
            terminateLocked(StopReason.FOCUS_DENIED, true);
            return false;
        }
        if (ledger != null) {
            ledger.audioFocusHeld = true;
        }
        state = State.READY;
        return true;
    }

    /**
     * Called if requesting or promoting the foreground service failed (e.g., Android 12+
     * {@code ForegroundServiceStartNotAllowedException}).
     */
    public synchronized void onForegroundServiceFailed(long sessionId) {
        if (activeSession == null || activeSession.sessionId != sessionId) {
            return;
        }
        terminateLocked(StopReason.FGS_START_FAILED, true);
    }

    /**
     * Checks and enforces preparation timeout without blocking the main thread.
     *
     * @return {@code true} if an expired {@link State#PREPARING} session was terminated
     */
    public synchronized boolean checkPrepareTimeout(long nowElapsedMs) {
        if (state != State.PREPARING || activeSession == null) {
            return false;
        }
        if (nowElapsedMs - activeSession.createdAtElapsedMs >= prepareTimeoutMs) {
            terminateLocked(StopReason.PREPARING_TIMEOUT, true);
            return true;
        }
        return false;
    }

    /**
     * Decision point invoked from {@code PhotoViewer.onStop()}. Never blocks waiting for an
     * unconfirmed foreground service.
     *
     * <p>Commits takeover ONLY when eligibility still holds AND the service already confirmed
     * {@link State#READY}. If still {@link State#PREPARING} (unconfirmed), cancels the session and
     * returns {@code false} so {@code PhotoViewer.onStop()} executes stock {@code pauseVideoOrWeb()}.
     *
     * @return {@code true} ONLY if background takeover succeeded and the viewer should skip its
     *         native {@code pauseVideoOrWeb()} call
     */
    public synchronized boolean onViewerStop(
            @NonNull BackgroundVideoPolicy.EligibilityRequest currentEligibility,
            @NonNull Object playerToken,
            long nowElapsedMs
    ) {
        Objects.requireNonNull(currentEligibility, "currentEligibility");
        Objects.requireNonNull(playerToken, "playerToken");

        if (activeSession == null || !activeSession.matchesOwner(
                currentEligibility.account,
                currentEligibility.accountUserId,
                currentEligibility.mediaIdentity,
                playerToken)) {
            return false;
        }

        if (state == State.ACTIVE_PLAYING || state == State.ACTIVE_PAUSED) {
            // Duplicate onStop while already handed off: keep active takeover without re-triggering.
            return true;
        }

        if (handoffDecisionTaken) {
            return false;
        }
        handoffDecisionTaken = true;

        if (!BackgroundVideoPolicy.isTakeoverEligible(currentEligibility)) {
            terminateLocked(StopReason.UNCONFIRMED_AT_STOP, false);
            return false;
        }

        if (state == State.PREPARING) {
            // Service did not confirm startForeground + audio focus in time: do NOT wait on main
            // thread and do NOT commit takeover! Caller will run stock pauseVideoOrWeb().
            StopReason reason = (nowElapsedMs - activeSession.createdAtElapsedMs >= prepareTimeoutMs)
                    ? StopReason.PREPARING_TIMEOUT
                    : StopReason.UNCONFIRMED_AT_STOP;
            terminateLocked(reason, false);
            return false;
        }

        if (state != State.READY || ledger == null) {
            return false;
        }

        long id = activeSession.sessionId;
        state = State.ACTIVE_PLAYING;
        if (!ledger.videoTrackDisabled) {
            ledger.videoTrackDisabled = true;
            actions.disableVideoTrack(id);
        }
        if (!ledger.wakeLockHeld) {
            ledger.wakeLockHeld = true;
            actions.acquireWakeLock(id);
        }
        actions.publishNotificationState(id, true);
        return true;
    }

    /**
     * Explicit notification that the screen lit up while still on the device lockscreen.
     * Deliberately keeps background audio active without touching the viewer surface.
     */
    public synchronized void onScreenTurnedOnWhileLocked() {
        // Intentional no-op: keep ACTIVE_PLAYING / ACTIVE_PAUSED untouched until unlocked & visible.
    }

    /**
     * Attempts to hand playback back to the visible foreground viewer.
     *
     * <p>Only restores when the device is unlocked, viewer is visible, and a valid surface is
     * ready. If the viewer returned to a DIFFERENT account/user/media/player, terminates the stale
     * background session instead of rebinding the wrong media.
     *
     * @return {@code true} if the matching active background session was restored to the foreground
     */
    public synchronized boolean onViewerForegroundReturn(
            int account,
            long accountUserId,
            @Nullable String mediaIdentity,
            @Nullable Object playerToken,
            boolean viewerVisible,
            boolean deviceUnlocked,
            boolean surfaceReady
    ) {
        if (activeSession == null) {
            return false;
        }
        if (!viewerVisible || !deviceUnlocked || !surfaceReady) {
            // Still on lockscreen or surface not yet available: do not blindly restore.
            return false;
        }
        if (state == State.PREPARING || state == State.READY) {
            // User returned before viewer ever stopped: cleanly abort pre-prepared FGS without
            // pausing the already-playing foreground video.
            terminateLocked(StopReason.SUPERSEDED, false);
            return false;
        }
        if (state != State.ACTIVE_PLAYING && state != State.ACTIVE_PAUSED) {
            return false;
        }
        if (!activeSession.matchesOwner(account, accountUserId, mediaIdentity, playerToken)) {
            terminateLocked(StopReason.VIEWER_OWNER_CHANGED, true);
            return false;
        }

        long id = activeSession.sessionId;
        state = State.RESTORING;
        if (ledger != null) {
            if (ledger.videoTrackDisabled) {
                ledger.videoTrackDisabled = false;
                actions.restoreVideoTrackAndSurface(id);
            }
            if (ledger.wakeLockHeld) {
                ledger.wakeLockHeld = false;
                actions.releaseWakeLock(id);
            }
            if (ledger.audioFocusHeld) {
                ledger.audioFocusHeld = false;
                actions.releaseAudioFocus(id);
            }
            if (ledger.fgsRequested && !ledger.fgsStopSent) {
                ledger.fgsStopSent = true;
                actions.stopForegroundService(id);
            }
        }
        // Notice: if userOrNoisyPaused was true (ACTIVE_PAUSED), we NEVER call resumeNativePlayer!
        activeSession = null;
        ledger = null;
        handoffDecisionTaken = false;
        state = State.IDLE;
        return true;
    }

    /**
     * Pauses an actively playing background session (notification Pause, headphones unplugged, or
     * transient audio focus loss).
     */
    public synchronized boolean onPauseRequested(long sessionId, @NonNull PauseReason reason) {
        Objects.requireNonNull(reason, "reason");
        if (activeSession == null || activeSession.sessionId != sessionId || state != State.ACTIVE_PLAYING) {
            return false;
        }
        state = State.ACTIVE_PAUSED;
        if (reason == PauseReason.USER_NOTIFICATION_PAUSE || reason == PauseReason.BECOMING_NOISY) {
            userOrNoisyPaused = true;
        }
        actions.pauseNativePlayer(sessionId);
        if (ledger != null && ledger.wakeLockHeld) {
            ledger.wakeLockHeld = false;
            actions.releaseWakeLock(sessionId);
        }
        actions.publishNotificationState(sessionId, false);
        return true;
    }

    /**
     * Resumes a paused background session (e.g., user tapped Play in notification) only if the
     * session ID matches, the owning account/user is still active, app is not locked, and audio
     * focus is granted.
     */
    public synchronized boolean onResumeRequested(
            long sessionId,
            boolean accountOwnerStillValid,
            boolean appLocked,
            boolean audioFocusGranted
    ) {
        if (activeSession == null || activeSession.sessionId != sessionId || state != State.ACTIVE_PAUSED) {
            return false;
        }
        if (appLocked) {
            terminateLocked(StopReason.APP_LOCKED, true);
            return false;
        }
        if (!accountOwnerStillValid) {
            terminateLocked(StopReason.ACCOUNT_MISMATCH, true);
            return false;
        }
        if (!audioFocusGranted) {
            return false;
        }
        state = State.ACTIVE_PLAYING;
        userOrNoisyPaused = false;
        if (ledger != null) {
            ledger.audioFocusHeld = true;
            if (!ledger.wakeLockHeld) {
                ledger.wakeLockHeld = true;
                actions.acquireWakeLock(sessionId);
            }
        }
        actions.resumeNativePlayer(sessionId);
        actions.publishNotificationState(sessionId, true);
        return true;
    }

    public synchronized boolean onUserCloseNotification(long sessionId) {
        if (activeSession == null || activeSession.sessionId != sessionId) {
            return false;
        }
        terminateLocked(StopReason.USER_CLOSE, true);
        return true;
    }

    public synchronized boolean onPlaybackEnded(long sessionId) {
        if (activeSession == null || activeSession.sessionId != sessionId) {
            return false;
        }
        terminateLocked(StopReason.COMPLETED, false);
        return true;
    }

    public synchronized boolean onPlayerError(long sessionId) {
        if (activeSession == null || activeSession.sessionId != sessionId) {
            return false;
        }
        terminateLocked(StopReason.PLAYER_ERROR, true);
        return true;
    }

    public synchronized void onPlayerReleased(@NonNull Object playerToken) {
        if (activeSession != null && activeSession.playerToken == playerToken) {
            terminateLocked(StopReason.PLAYER_RELEASED, false);
        }
    }

    public synchronized void onAppLocked() {
        if (activeSession != null) {
            terminateLocked(StopReason.APP_LOCKED, true);
        }
    }

    public synchronized void onAccountLoggedOut(int account) {
        if (activeSession != null && activeSession.account == account) {
            terminateLocked(StopReason.ACCOUNT_LOGOUT, true);
        }
    }

    public synchronized void onAccountSlotOwnerChanged(int account, long currentUserId) {
        if (activeSession != null
                && activeSession.account == account
                && activeSession.accountUserId != currentUserId) {
            terminateLocked(StopReason.ACCOUNT_MISMATCH, true);
        }
    }

    public synchronized void onEnteredPictureInPicture() {
        if (activeSession != null) {
            // PiP takes over the player: release background service/wake lock/video-track override
            // WITHOUT pausing the player!
            long id = activeSession.sessionId;
            if (ledger != null && ledger.videoTrackDisabled) {
                ledger.videoTrackDisabled = false;
                actions.restoreVideoTrackAndSurface(id);
            }
            terminateLocked(StopReason.ENTERED_PIP, false);
        }
    }

    public synchronized void onAudioFocusLostPermanently(long sessionId) {
        if (activeSession != null && activeSession.sessionId == sessionId) {
            terminateLocked(StopReason.AUDIO_FOCUS_LOSS_PERMANENT, true);
        }
    }

    /**
     * Handles preemption when an external audio source (music, voice message, call) begins
     * playing. Ignores events originating from our own {@code activeSession.sessionId} so
     * takeover handoff never self-cancels.
     */
    public synchronized boolean onExternalMediaStarted(long sourceSessionId) {
        if (activeSession == null) {
            return false;
        }
        if (sourceSessionId > 0L && sourceSessionId == activeSession.sessionId) {
            // Own session event: never self-preempt!
            return false;
        }
        terminateLocked(StopReason.EXTERNAL_MEDIA_PREEMPTED, true);
        return true;
    }

    private void terminateLocked(@NonNull StopReason reason, boolean pausePlayer) {
        if (activeSession == null || state == State.IDLE || state == State.STOPPING) {
            return;
        }
        long id = activeSession.sessionId;
        state = State.STOPPING;
        lastStopReason = reason;

        if (pausePlayer) {
            actions.pauseNativePlayer(id);
        }
        if (ledger != null) {
            // Clear track disable flag without blindly rebinding surface if viewer closed/locked.
            ledger.videoTrackDisabled = false;
            if (ledger.wakeLockHeld) {
                ledger.wakeLockHeld = false;
                actions.releaseWakeLock(id);
            }
            if (ledger.audioFocusHeld) {
                ledger.audioFocusHeld = false;
                actions.releaseAudioFocus(id);
            }
            if (ledger.fgsRequested && !ledger.fgsStopSent) {
                ledger.fgsStopSent = true;
                actions.stopForegroundService(id);
            }
        }
        activeSession = null;
        ledger = null;
        handoffDecisionTaken = false;
        state = State.IDLE;
    }
}
