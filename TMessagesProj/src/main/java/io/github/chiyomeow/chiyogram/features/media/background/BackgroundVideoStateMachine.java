package io.github.chiyomeow.chiyogram.features.media.background;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Pure-Java asynchronous state machine governing screen-off background video playback ownership,
 * targetSdk-36-compatible two-step foreground-service confirmation, reentrancy/exception-safe
 * handoff, and at-most-once per-resource cleanup.
 *
 * <p>Core guarantees:
 * <ul>
 *   <li>Main thread never blocks waiting for {@code startForeground} confirmation: if
 *       {@link #onViewerStop} reaches the pause decision point while still {@link State#PREPARING},
 *       it cancels the unconfirmed session and returns {@code false} so the viewer runs stock
 *       {@code pauseVideoOrWeb()}.</li>
 *   <li>Duplicate confirmation for the already-active session is idempotent (never stops the live
 *       service); stale confirmation for a superseded/ended session only cleans up that stale
 *       {@code sessionId} and never revives playback.</li>
 *   <li>Safety events (app lock, logout, account slot reuse, headphones unplugged, secret/hidden
 *       denial) always take precedence over state deduplication.</li>
 *   <li>External {@link ResourceActions} invocations are guarded by a monotonic handoff epoch:
 *       reentrant termination or thrown exceptions during handoff roll back cleanly without NPE or
 *       leaked resources; each resource is released in its own isolated {@code try/catch} during
 *       teardown and failed releases remain queued for controlled retry without wedging the state
 *       machine in {@link State#STOPPING}.</li>
 *   <li>Terminating while the original player is still alive restores the video track override via
 *       {@link ResourceActions#restoreVideoTrackOnly(long)} without touching a destroyed Surface.</li>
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
        VIEWER_OWNER_CHANGED,
        PAUSED_BEFORE_HANDOFF,
        SAFETY_POLICY_VIOLATED,
        RESOURCE_ACQUISITION_FAILED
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

        /**
         * Restores video track selection and rebinds the foreground rendering surface, returning
         * {@code true} ONLY when the surface was actually bound to a live player. Returning
         * {@code false} or throwing a {@link RuntimeException} tells the state machine to retain a
         * deferred surface-rebind retry for the same player while still releasing background
         * foreground-service, wake-lock, and audio-focus resources once.
         *
         * <p>Defaults to calling {@link #restoreVideoTrackAndSurface(long)} and returning
         * {@code true} when it completes without throwing so existing test doubles stay compatible.
         */
        default boolean tryRestoreVideoTrackAndSurface(long sessionId) {
            restoreVideoTrackAndSurface(sessionId);
            return true;
        }

        /**
         * Restores the ExoPlayer video track selection WITHOUT touching any UI Surface (used when
         * terminating background takeover or handing off to PiP while the original player remains
         * alive/reusable).
         *
         * <p>Defaults to {@link #restoreVideoTrackAndSurface(long)} for test doubles that only
         * model track state; Android coordinators MUST override this separately from
         * {@link #restoreVideoTrackAndSurface(long)} so destroyed Surfaces are never bound.
         */
        default void restoreVideoTrackOnly(long sessionId) {
            restoreVideoTrackAndSurface(sessionId);
        }

        void acquireWakeLock(long sessionId);

        void releaseWakeLock(long sessionId);

        void releaseAudioFocus(long sessionId);

        void pauseNativePlayer(long sessionId);

        void resumeNativePlayer(long sessionId);

        void publishNotificationState(long sessionId, boolean playing);
    }

    private static final class ResourceLedger {
        final long sessionId;
        boolean fgsRequested;
        boolean fgsStopSent;
        boolean videoTrackDisabled;
        boolean wakeLockHeld;
        boolean audioFocusHeld;

        ResourceLedger(long sessionId) {
            this.sessionId = sessionId;
        }

        int activeCount() {
            int count = 0;
            if (fgsRequested && !fgsStopSent) count++;
            if (videoTrackDisabled) count++;
            if (wakeLockHeld) count++;
            if (audioFocusHeld) count++;
            return count;
        }
    }

    private static final class PendingSurfaceRebind {
        final long sessionId;
        final int account;
        final long accountUserId;
        final String mediaIdentity;
        final Object playerToken;

        PendingSurfaceRebind(@NonNull BackgroundVideoSession session) {
            this.sessionId = session.sessionId;
            this.account = session.account;
            this.accountUserId = session.accountUserId;
            this.mediaIdentity = session.mediaIdentity;
            this.playerToken = session.playerToken;
        }

        boolean matchesOwner(
                int account,
                long accountUserId,
                @Nullable String mediaIdentity,
                @Nullable Object playerToken
        ) {
            return this.account == account
                    && this.accountUserId == accountUserId
                    && this.mediaIdentity.equals(mediaIdentity)
                    && this.playerToken == playerToken;
        }
    }

    private final ResourceActions actions;
    private final long prepareTimeoutMs;
    private final AtomicLong sessionSequence = new AtomicLong(0L);
    private final List<ResourceLedger> pendingCleanups = new ArrayList<>();

    private State state = State.IDLE;
    @Nullable
    private BackgroundVideoSession activeSession = null;
    @Nullable
    private ResourceLedger ledger = null;
    @Nullable
    private PendingSurfaceRebind pendingSurfaceRebind = null;
    @Nullable
    private StopReason lastStopReason = null;
    private long stateEpoch = 0L;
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
        int count = ledger != null ? ledger.activeCount() : 0;
        for (ResourceLedger pending : pendingCleanups) {
            count += pending.activeCount();
        }
        return count;
    }

    public synchronized boolean isPreservingPausedState() {
        return userOrNoisyPaused;
    }

    /**
     * Returns {@code true} if a surviving native player still had its video Surface detached by a
     * prior background takeover that ended while off-screen (e.g., user closed notification or
     * playback completed) and therefore still needs {@link ResourceActions#restoreVideoTrackAndSurface}
     * once the viewer returns to an unlocked, visible foreground Surface.
     *
     * <p>Deliberately NOT counted in {@link #getActiveResourceCount()} because no foreground
     * service, wake lock, or audio focus is held while waiting for foreground return.
     */
    public synchronized boolean hasPendingSurfaceRebind() {
        return pendingSurfaceRebind != null;
    }

    /**
     * Retries releasing any resources whose previous cleanup attempt threw an exception.
     *
     * @return number of unreleased resources still remaining after this retry pass
     */
    public synchronized int retryPendingResourceCleanups() {
        return retryPendingCleanupsLocked();
    }

    /**
     * Initiates asynchronous foreground-service preparation while the viewer is still visible (or
     * during {@code onPause} when transitioning to screen-off). Deduplicated when the same owner
     * is already preparing, ready, or active.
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
        retryPendingCleanupsLocked();

        if (!BackgroundVideoPolicy.isTakeoverEligible(eligibility)) {
            if (activeSession != null && (eligibility.appLocked || eligibility.accountHidden
                    || eligibility.callActive || eligibility.secretChat
                    || eligibility.secretMedia || eligibility.ttlSeconds > 0)) {
                terminateLocked(eligibility.appLocked ? StopReason.APP_LOCKED : StopReason.SAFETY_POLICY_VIOLATED, true);
            }
            return 0L;
        }
        if (activeSession != null && activeSession.matchesOwner(
                eligibility.account, eligibility.accountUserId, eligibility.mediaIdentity, playerToken)) {
            if (state == State.PREPARING || state == State.READY
                    || state == State.ACTIVE_PLAYING || state == State.ACTIVE_PAUSED) {
                return activeSession.sessionId;
            }
        }
        if (activeSession != null) {
            terminateLocked(StopReason.SUPERSEDED, true);
        }
        if (pendingSurfaceRebind != null && pendingSurfaceRebind.playerToken != playerToken) {
            pendingSurfaceRebind = null;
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
        ResourceLedger newLedger = new ResourceLedger(id);
        newLedger.fgsRequested = true;

        long myEpoch = ++stateEpoch;
        activeSession = session;
        ledger = newLedger;
        state = State.PREPARING;
        userOrNoisyPaused = false;
        handoffDecisionTaken = false;
        lastStopReason = null;

        try {
            actions.requestStartForegroundService(id);
        } catch (RuntimeException e) {
            if (activeSession == session && stateEpoch == myEpoch) {
                newLedger.fgsRequested = false;
                terminateLocked(StopReason.FGS_START_FAILED, false);
            }
            return 0L;
        }
        if (activeSession != session || stateEpoch != myEpoch) {
            return 0L;
        }
        return id;
    }

    /**
     * Called asynchronously once {@code BackgroundVideoPlaybackService} completes
     * {@code startForeground()} and audio focus acquisition.
     *
     * <p>Duplicate confirmation for the ALREADY-ACTIVE session ({@link State#READY},
     * {@link State#ACTIVE_PLAYING}, or {@link State#ACTIVE_PAUSED}) is strictly idempotent when
     * {@code audioFocusGranted} is {@code true} and NEVER stops the live service. Confirmation for
     * a stale/superseded session cleans up ONLY that stale {@code sessionId} without reviving
     * playback.
     *
     * @return {@code true} if the session is now confirmed ready/active
     */
    public synchronized boolean onForegroundServiceConfirmed(
            long sessionId,
            boolean audioFocusGranted,
            long nowElapsedMs
    ) {
        if (activeSession != null && activeSession.sessionId == sessionId) {
            if (state == State.READY || state == State.ACTIVE_PLAYING) {
                if (!audioFocusGranted) {
                    terminateLocked(StopReason.FOCUS_DENIED, true);
                    return false;
                }
                // Idempotent duplicate confirmation for the live session: do NOT stop FGS!
                return true;
            }
            if (state == State.ACTIVE_PAUSED) {
                // Already paused (e.g., waiting out transient focus loss or user pause): duplicate
                // confirmation for the live foreground service stays idempotent without tearing
                // down the paused session.
                return true;
            }
            if (state == State.PREPARING) {
                if (nowElapsedMs - activeSession.createdAtElapsedMs >= prepareTimeoutMs) {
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
        }
        // Stale / late confirmation for an already-ended or superseded session: clean up FGS
        // without touching the current session or reviving playback.
        if (sessionId > 0L) {
            try {
                actions.stopForegroundService(sessionId);
            } catch (RuntimeException ignore) {
            }
        }
        return false;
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
     * Uses the same inclusive {@code >=} boundary as {@link #onForegroundServiceConfirmed}.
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
     * <p>Safety conditions (app lock, hidden account, active call, secret/TTL media, PiP, and
     * account-slot or owner changes) are ALWAYS evaluated BEFORE state deduplication so a live or
     * ready session can never bypass safety enforcement.
     *
     * @return {@code true} ONLY if background takeover is validly active and the viewer should
     *         skip its native {@code pauseVideoOrWeb()} call
     */
    public synchronized boolean onViewerStop(
            @NonNull BackgroundVideoPolicy.EligibilityRequest currentEligibility,
            @NonNull Object playerToken,
            long nowElapsedMs
    ) {
        Objects.requireNonNull(currentEligibility, "currentEligibility");
        Objects.requireNonNull(playerToken, "playerToken");
        retryPendingCleanupsLocked();

        if (activeSession == null) {
            return false;
        }

        // Priority 1: Safety & ownership checks ALWAYS preempt deduplication!
        if (currentEligibility.appLocked) {
            terminateLocked(StopReason.APP_LOCKED, true);
            return false;
        }
        if (currentEligibility.accountHidden
                || currentEligibility.callActive
                || currentEligibility.secretChat
                || currentEligibility.secretMedia
                || currentEligibility.ttlSeconds > 0
                || currentEligibility.castActive) {
            terminateLocked(StopReason.SAFETY_POLICY_VIOLATED, true);
            return false;
        }
        if (currentEligibility.inPictureInPicture) {
            onEnteredPictureInPicture();
            return false;
        }
        if (activeSession.account == currentEligibility.account
                && activeSession.accountUserId != currentEligibility.accountUserId) {
            terminateLocked(StopReason.ACCOUNT_MISMATCH, true);
            return false;
        }
        if (!activeSession.matchesOwner(
                currentEligibility.account,
                currentEligibility.accountUserId,
                currentEligibility.mediaIdentity,
                playerToken)) {
            if (activeSession.playerToken == playerToken
                    || state == State.PREPARING
                    || state == State.READY) {
                terminateLocked(StopReason.VIEWER_OWNER_CHANGED, true);
            }
            return false;
        }

        // Priority 2: Already actively handed off -> idempotent keep-alive (do NOT re-check
        // first-handoff-only flags like playIntent when legitimately in ACTIVE_PAUSED).
        if (state == State.ACTIVE_PLAYING || state == State.ACTIVE_PAUSED) {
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
            StopReason reason = (nowElapsedMs - activeSession.createdAtElapsedMs >= prepareTimeoutMs)
                    ? StopReason.PREPARING_TIMEOUT
                    : StopReason.UNCONFIRMED_AT_STOP;
            terminateLocked(reason, false);
            return false;
        }

        if (state != State.READY || ledger == null) {
            return false;
        }

        final BackgroundVideoSession mySession = activeSession;
        final ResourceLedger myLedger = ledger;
        final long id = mySession.sessionId;
        final long myEpoch = ++stateEpoch;
        state = State.ACTIVE_PLAYING;

        // Step 1: Disable video track (guard against both thrown exception & reentrant termination!)
        if (!myLedger.videoTrackDisabled) {
            myLedger.videoTrackDisabled = true;
            try {
                actions.disableVideoTrack(id);
            } catch (RuntimeException e) {
                myLedger.videoTrackDisabled = false;
                if (activeSession == mySession && stateEpoch == myEpoch) {
                    terminateLocked(StopReason.RESOURCE_ACQUISITION_FAILED, false);
                }
                return false;
            }
            if (activeSession != mySession || stateEpoch != myEpoch) {
                // Reentrantly terminated (e.g. onAppLocked() fired inside disableVideoTrack):
                // terminateLocked already restored track & released resources. Abort cleanly!
                return false;
            }
        }

        // Step 2: Acquire wake lock (guard against thrown exception & reentrant termination!)
        if (!myLedger.wakeLockHeld) {
            myLedger.wakeLockHeld = true;
            try {
                actions.acquireWakeLock(id);
            } catch (RuntimeException e) {
                myLedger.wakeLockHeld = false;
                if (activeSession == mySession && stateEpoch == myEpoch) {
                    terminateLocked(StopReason.RESOURCE_ACQUISITION_FAILED, false);
                }
                return false;
            }
            if (activeSession != mySession || stateEpoch != myEpoch) {
                return false;
            }
        }

        // Step 3: Publish active playing notification (guard against thrown exception & reentrancy!)
        try {
            actions.publishNotificationState(id, true);
        } catch (RuntimeException e) {
            if (activeSession == mySession && stateEpoch == myEpoch) {
                terminateLocked(StopReason.RESOURCE_ACQUISITION_FAILED, false);
            }
            return false;
        }
        return activeSession == mySession && stateEpoch == myEpoch && state == State.ACTIVE_PLAYING;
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
        retryPendingCleanupsLocked();
        if (activeSession == null) {
            if (pendingSurfaceRebind == null) {
                return false;
            }
            if (!viewerVisible || !deviceUnlocked || !surfaceReady) {
                return false;
            }
            PendingSurfaceRebind pending = pendingSurfaceRebind;
            if (!pending.matchesOwner(account, accountUserId, mediaIdentity, playerToken)) {
                pendingSurfaceRebind = null;
                return false;
            }
            long myEpoch = ++stateEpoch;
            boolean rebound = false;
            try {
                rebound = actions.tryRestoreVideoTrackAndSurface(pending.sessionId);
            } catch (RuntimeException ignore) {
                rebound = false;
            }
            if (rebound && pendingSurfaceRebind == pending && stateEpoch == myEpoch) {
                pendingSurfaceRebind = null;
            }
            return rebound;
        }
        if (!viewerVisible || !deviceUnlocked || !surfaceReady) {
            return false;
        }
        if (state == State.PREPARING || state == State.READY) {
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

        final BackgroundVideoSession returningSession = activeSession;
        final ResourceLedger detachedLedger = ledger;
        final boolean hadVideoDisabled = detachedLedger != null && detachedLedger.videoTrackDisabled;
        state = State.RESTORING;
        final long myEpoch = ++stateEpoch;
        activeSession = null;
        ledger = null;
        pendingSurfaceRebind = null;
        handoffDecisionTaken = false;

        boolean surfaceRebound = !hadVideoDisabled;
        try {
            if (detachedLedger != null) {
                releaseResourcesIndependentlyLocked(detachedLedger, true, true);
                if (hadVideoDisabled && detachedLedger.videoTrackDisabled) {
                    // Surface rebind failed (threw or returned false): FGS, wake lock, and audio
                    // focus were still released independently above; transfer surface rebind retry
                    // responsibility to pendingSurfaceRebind for the same player instead of
                    // downgrading it to track-only retry in pendingCleanups.
                    surfaceRebound = false;
                    detachedLedger.videoTrackDisabled = false;
                    if (stateEpoch == myEpoch && activeSession == null) {
                        pendingSurfaceRebind = new PendingSurfaceRebind(returningSession);
                    }
                } else {
                    surfaceRebound = true;
                }
                if (detachedLedger.activeCount() > 0) {
                    pendingCleanups.add(detachedLedger);
                }
            }
        } finally {
            // Preserve userOrNoisyPaused: if state was ACTIVE_PAUSED, NEVER auto-resume!
            state = State.IDLE;
        }
        return surfaceRebound;
    }

    /**
     * Handles pause events (notification Pause, headphones unplugged {@code BECOMING_NOISY}, or
     * transient audio focus loss).
     *
     * <p>Safety rules:
     * <ul>
     *   <li>{@code BECOMING_NOISY} or {@code USER_NOTIFICATION_PAUSE} during {@link State#PREPARING}
     *       or {@link State#READY} immediately aborts takeover, pauses the player, and latches
     *       {@code userOrNoisyPaused = true} so a subsequent {@link #onViewerStop} never starts
     *       background audio.</li>
     *   <li>{@code BECOMING_NOISY} or {@code USER_NOTIFICATION_PAUSE} while already paused for
     *       {@link PauseReason#AUDIO_FOCUS_LOSS_TRANSIENT} upgrades {@code userOrNoisyPaused = true}
     *       so later focus regain or foreground return never auto-resumes.</li>
     * </ul>
     */
    public synchronized boolean onPauseRequested(long sessionId, @NonNull PauseReason reason) {
        Objects.requireNonNull(reason, "reason");
        if (activeSession == null || activeSession.sessionId != sessionId) {
            return false;
        }
        boolean stickyUserOrNoisy = reason == PauseReason.USER_NOTIFICATION_PAUSE
                || reason == PauseReason.BECOMING_NOISY;

        if (state == State.PREPARING || state == State.READY) {
            if (stickyUserOrNoisy) {
                userOrNoisyPaused = true;
                terminateLocked(StopReason.PAUSED_BEFORE_HANDOFF, true);
                return true;
            }
            if (reason == PauseReason.AUDIO_FOCUS_LOSS_TRANSIENT) {
                // Transient focus loss before handoff MUST abort takeover and pause the player
                // so onViewerStop() never enters ACTIVE_PLAYING without active audio focus.
                terminateLocked(StopReason.PAUSED_BEFORE_HANDOFF, true);
                return true;
            }
            return false;
        }

        if (state == State.ACTIVE_PAUSED) {
            if (stickyUserOrNoisy) {
                userOrNoisyPaused = true;
                return true;
            }
            return false;
        }

        if (state != State.ACTIVE_PLAYING) {
            return false;
        }

        final BackgroundVideoSession mySession = activeSession;
        final ResourceLedger myLedger = ledger;
        final long myEpoch = ++stateEpoch;
        state = State.ACTIVE_PAUSED;
        if (stickyUserOrNoisy) {
            userOrNoisyPaused = true;
        }

        try {
            actions.pauseNativePlayer(sessionId);
        } catch (RuntimeException ignore) {
        }
        if (activeSession != mySession || stateEpoch != myEpoch) {
            return true;
        }
        if (myLedger != null && myLedger.wakeLockHeld) {
            try {
                actions.releaseWakeLock(sessionId);
                myLedger.wakeLockHeld = false;
            } catch (RuntimeException ignore) {
                // Keep wakeLockHeld=true so termination/retry will release it.
            }
        }
        if (activeSession != mySession || stateEpoch != myEpoch) {
            return true;
        }
        try {
            actions.publishNotificationState(sessionId, false);
        } catch (RuntimeException ignore) {
        }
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

        final BackgroundVideoSession mySession = activeSession;
        final ResourceLedger myLedger = ledger;
        final long myEpoch = ++stateEpoch;
        state = State.ACTIVE_PLAYING;
        userOrNoisyPaused = false;

        if (myLedger != null) {
            myLedger.audioFocusHeld = true;
            if (!myLedger.wakeLockHeld) {
                myLedger.wakeLockHeld = true;
                try {
                    actions.acquireWakeLock(sessionId);
                } catch (RuntimeException e) {
                    myLedger.wakeLockHeld = false;
                    if (activeSession == mySession && stateEpoch == myEpoch) {
                        terminateLocked(StopReason.RESOURCE_ACQUISITION_FAILED, true);
                    }
                    return false;
                }
                if (activeSession != mySession || stateEpoch != myEpoch) {
                    return false;
                }
            }
        }
        try {
            actions.resumeNativePlayer(sessionId);
        } catch (RuntimeException e) {
            if (activeSession == mySession && stateEpoch == myEpoch) {
                terminateLocked(StopReason.PLAYER_ERROR, true);
            }
            return false;
        }
        if (activeSession != mySession || stateEpoch != myEpoch) {
            return false;
        }
        try {
            actions.publishNotificationState(sessionId, true);
        } catch (RuntimeException ignore) {
        }
        return activeSession == mySession && stateEpoch == myEpoch && state == State.ACTIVE_PLAYING;
    }

    public synchronized boolean onUserCloseNotification(long sessionId) {
        retryPendingCleanupsLocked();
        if (activeSession == null || activeSession.sessionId != sessionId) {
            return false;
        }
        terminateLocked(StopReason.USER_CLOSE, true);
        return true;
    }

    public synchronized boolean onPlaybackEnded(long sessionId) {
        retryPendingCleanupsLocked();
        if (activeSession == null || activeSession.sessionId != sessionId) {
            return false;
        }
        terminateLocked(StopReason.COMPLETED, false);
        return true;
    }

    public synchronized boolean onPlayerError(long sessionId) {
        retryPendingCleanupsLocked();
        if (activeSession == null || activeSession.sessionId != sessionId) {
            return false;
        }
        terminateLocked(StopReason.PLAYER_ERROR, true);
        return true;
    }

    public synchronized void onPlayerReleased(@NonNull Object playerToken) {
        retryPendingCleanupsLocked();
        if (pendingSurfaceRebind != null && pendingSurfaceRebind.playerToken == playerToken) {
            pendingSurfaceRebind = null;
        }
        if (activeSession != null && activeSession.playerToken == playerToken) {
            terminateLocked(StopReason.PLAYER_RELEASED, false);
        }
    }

    public synchronized void onAppLocked() {
        retryPendingCleanupsLocked();
        if (activeSession != null) {
            terminateLocked(StopReason.APP_LOCKED, true);
        }
    }

    public synchronized void onAccountLoggedOut(int account) {
        retryPendingCleanupsLocked();
        if (pendingSurfaceRebind != null && pendingSurfaceRebind.account == account) {
            pendingSurfaceRebind = null;
        }
        if (activeSession != null && activeSession.account == account) {
            terminateLocked(StopReason.ACCOUNT_LOGOUT, true);
        }
    }

    public synchronized void onAccountSlotOwnerChanged(int account, long currentUserId) {
        retryPendingCleanupsLocked();
        if (pendingSurfaceRebind != null
                && pendingSurfaceRebind.account == account
                && pendingSurfaceRebind.accountUserId != currentUserId) {
            pendingSurfaceRebind = null;
        }
        if (activeSession != null
                && activeSession.account == account
                && activeSession.accountUserId != currentUserId) {
            terminateLocked(StopReason.ACCOUNT_MISMATCH, true);
        }
    }

    public synchronized void onEnteredPictureInPicture() {
        retryPendingCleanupsLocked();
        pendingSurfaceRebind = null;
        if (activeSession != null) {
            // PiP takes over the player: restore video track and stop service WITHOUT pausing player!
            terminateLocked(StopReason.ENTERED_PIP, false);
        }
    }

    public synchronized void onAudioFocusLostPermanently(long sessionId) {
        retryPendingCleanupsLocked();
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
        retryPendingCleanupsLocked();
        if (activeSession == null) {
            return false;
        }
        if (sourceSessionId > 0L && sourceSessionId == activeSession.sessionId) {
            return false;
        }
        terminateLocked(StopReason.EXTERNAL_MEDIA_PREEMPTED, true);
        return true;
    }

    private void terminateLocked(@NonNull StopReason reason, boolean pausePlayer) {
        if (activeSession == null || state == State.IDLE || state == State.STOPPING) {
            return;
        }
        final BackgroundVideoSession endingSession = activeSession;
        final long id = endingSession.sessionId;
        final ResourceLedger detachedLedger = ledger;
        final boolean needsDeferredSurfaceRebind = detachedLedger != null
                && detachedLedger.videoTrackDisabled
                && reason != StopReason.PLAYER_RELEASED
                && reason != StopReason.ENTERED_PIP
                && reason != StopReason.ACCOUNT_LOGOUT
                && reason != StopReason.ACCOUNT_MISMATCH
                && reason != StopReason.VIEWER_OWNER_CHANGED;
        state = State.STOPPING;
        stateEpoch++;
        lastStopReason = reason;
        activeSession = null;
        ledger = null;
        handoffDecisionTaken = false;
        if (needsDeferredSurfaceRebind) {
            pendingSurfaceRebind = new PendingSurfaceRebind(endingSession);
        } else if (pendingSurfaceRebind != null
                && (reason == StopReason.PLAYER_RELEASED
                || reason == StopReason.ENTERED_PIP
                || reason == StopReason.ACCOUNT_LOGOUT
                || reason == StopReason.ACCOUNT_MISMATCH
                || reason == StopReason.VIEWER_OWNER_CHANGED)
                && pendingSurfaceRebind.playerToken == endingSession.playerToken) {
            pendingSurfaceRebind = null;
        }

        try {
            if (pausePlayer) {
                try {
                    actions.pauseNativePlayer(id);
                } catch (RuntimeException ignore) {
                }
            }
            if (detachedLedger != null) {
                boolean playerStillAlive = reason != StopReason.PLAYER_RELEASED;
                releaseResourcesIndependentlyLocked(detachedLedger, playerStillAlive, false);
                if (detachedLedger.activeCount() > 0) {
                    pendingCleanups.add(detachedLedger);
                }
            }
        } finally {
            state = State.IDLE;
        }
    }

    /**
     * Releases every held resource in {@code target} inside its own isolated {@code try/catch}
     * block so an exception from one resource never blocks releasing the remaining resources.
     *
     * @param restoreTrackIfDisabled {@code true} when the underlying player is still alive/reusable;
     *                               {@code false} only when the player was already released
     * @param bindForegroundSurface  {@code true} ONLY on verified unlocked/visible foreground return;
     *                               {@code false} on termination so destroyed surfaces are never bound
     */
    private void releaseResourcesIndependentlyLocked(
            @NonNull ResourceLedger target,
            boolean restoreTrackIfDisabled,
            boolean bindForegroundSurface
    ) {
        final long id = target.sessionId;
        if (target.videoTrackDisabled) {
            if (!restoreTrackIfDisabled) {
                target.videoTrackDisabled = false;
            } else {
                try {
                    if (bindForegroundSurface) {
                        if (actions.tryRestoreVideoTrackAndSurface(id)) {
                            target.videoTrackDisabled = false;
                        }
                    } else {
                        actions.restoreVideoTrackOnly(id);
                        target.videoTrackDisabled = false;
                    }
                } catch (RuntimeException ignore) {
                    // Retain videoTrackDisabled=true for retry or deferred surface-rebind handoff.
                }
            }
        }
        if (target.wakeLockHeld) {
            try {
                actions.releaseWakeLock(id);
                target.wakeLockHeld = false;
            } catch (RuntimeException ignore) {
                // Retain wakeLockHeld=true for retry; do NOT block focus or FGS cleanup!
            }
        }
        if (target.audioFocusHeld) {
            try {
                actions.releaseAudioFocus(id);
                target.audioFocusHeld = false;
            } catch (RuntimeException ignore) {
                // Retain audioFocusHeld=true for retry; do NOT block FGS cleanup!
            }
        }
        if (target.fgsRequested && !target.fgsStopSent) {
            try {
                actions.stopForegroundService(id);
                target.fgsStopSent = true;
            } catch (RuntimeException ignore) {
                // Retain fgsStopSent=false for retry.
            }
        }
    }

    private int retryPendingCleanupsLocked() {
        int remaining = 0;
        if (pendingCleanups.isEmpty()) {
            return 0;
        }
        // Snapshot list to prevent CME if a retry callback reenters synchronously.
        List<ResourceLedger> snapshot = new ArrayList<>(pendingCleanups);
        pendingCleanups.clear();
        for (ResourceLedger pending : snapshot) {
            releaseResourcesIndependentlyLocked(pending, true, false);
            int left = pending.activeCount();
            if (left > 0) {
                pendingCleanups.add(pending);
                remaining += left;
            }
        }
        return remaining;
    }
}
