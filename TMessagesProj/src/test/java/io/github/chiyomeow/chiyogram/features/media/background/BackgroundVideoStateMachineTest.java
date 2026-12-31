package io.github.chiyomeow.chiyogram.features.media.background;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * Phase 6D.0a offline JVM tests for {@link BackgroundVideoPolicy}, {@link BackgroundVideoSession},
 * and {@link BackgroundVideoStateMachine}: full eligibility matrix, async two-step FGS confirmation,
 * out-of-order / late / timed-out callbacks, lockscreen vs unlocked foreground return, manual and
 * noisy pause preservation, app lock, account logout / slot reuse, PiP handoff, self-preemption
 * immunity, redacted metadata, anonymous logs, and at-most-once resource release.
 */
public class BackgroundVideoStateMachineTest {

    private static BackgroundVideoPolicy.EligibilityRequest.Builder eligibleRequest() {
        return BackgroundVideoPolicy.EligibilityRequest.builder()
                .keepVideoPlayingWhenScreenOff(true)
                .autoPauseVideo(false)
                .transitionReason(BackgroundVideoPolicy.TransitionReason.SCREEN_OFF)
                .hasNativePlayer(true)
                .playIntent(true)
                .manuallyPaused(false)
                .endedOrIdle(false)
                .muted(false)
                .hasAudioTrack(true)
                .gif(false)
                .inPreview(false)
                .castActive(false)
                .secretChat(false)
                .secretMedia(false)
                .ttlSeconds(0)
                .accountHidden(false)
                .appLocked(false)
                .callActive(false)
                .account(0)
                .accountUserId(10001L)
                .mediaIdentity("msg:-100123:42");
    }

    private static final class RecordingActions implements BackgroundVideoStateMachine.ResourceActions {
        final List<String> log = new ArrayList<>();
        int fgsStartCount;
        int fgsStopCount;
        int videoTrackDisableCount;
        int videoTrackRestoreCount;
        int wakeAcquireCount;
        int wakeReleaseCount;
        int focusReleaseCount;
        int pauseCount;
        int resumeCount;
        final List<Boolean> publishedPlayingStates = new ArrayList<>();
        final List<Long> stoppedFgsSessionIds = new ArrayList<>();

        @Override public void requestStartForegroundService(long id) { fgsStartCount++; log.add("fgs_start:" + id); }
        @Override public void stopForegroundService(long id) { fgsStopCount++; stoppedFgsSessionIds.add(id); log.add("fgs_stop:" + id); }
        @Override public void disableVideoTrack(long id) { videoTrackDisableCount++; log.add("video_off:" + id); }
        @Override public void restoreVideoTrackAndSurface(long id) { videoTrackRestoreCount++; log.add("video_on:" + id); }
        @Override public void acquireWakeLock(long id) { wakeAcquireCount++; log.add("wake_acq:" + id); }
        @Override public void releaseWakeLock(long id) { wakeReleaseCount++; log.add("wake_rel:" + id); }
        @Override public void releaseAudioFocus(long id) { focusReleaseCount++; log.add("focus_rel:" + id); }
        @Override public void pauseNativePlayer(long id) { pauseCount++; log.add("pause:" + id); }
        @Override public void resumeNativePlayer(long id) { resumeCount++; log.add("resume:" + id); }
        @Override public void publishNotificationState(long id, boolean playing) { publishedPlayingStates.add(playing); log.add("notify:" + id + ":" + playing); }
    }

    @Test
    public void eligibilityMatrixEnforcesPrecedencePrivacyAndSchemeAScreenOffBoundary() {
        assertEquals(BackgroundVideoPolicy.DenialReason.ALLOWED,
                BackgroundVideoPolicy.evaluateTakeover(eligibleRequest().build()));

        // Explicit AutoPauseVideo=true ALWAYS wins even when screen-off playback is enabled!
        assertEquals(BackgroundVideoPolicy.DenialReason.AUTO_PAUSE_VIDEO_ENABLED,
                BackgroundVideoPolicy.evaluateTakeover(eligibleRequest().autoPauseVideo(true).build()));
        assertEquals(BackgroundVideoPolicy.DenialReason.FEATURE_DISABLED,
                BackgroundVideoPolicy.evaluateTakeover(eligibleRequest().keepVideoPlayingWhenScreenOff(false).build()));

        // Scheme A: normal bright-screen Home / app switch keeps stock pause behavior.
        assertEquals(BackgroundVideoPolicy.DenialReason.NOT_SCREEN_OFF,
                BackgroundVideoPolicy.evaluateTakeover(eligibleRequest()
                        .transitionReason(BackgroundVideoPolicy.TransitionReason.APP_BACKGROUND).build()));

        // PiP, multi-window, WebView, Cast, calls, muted, GIF, preview, secret/TTL, hidden/locked, unidentified.
        assertEquals(BackgroundVideoPolicy.DenialReason.IN_PICTURE_IN_PICTURE,
                BackgroundVideoPolicy.evaluateTakeover(eligibleRequest().inPictureInPicture(true).build()));
        assertEquals(BackgroundVideoPolicy.DenialReason.IN_MULTI_WINDOW,
                BackgroundVideoPolicy.evaluateTakeover(eligibleRequest().inMultiWindow(true).build()));
        assertEquals(BackgroundVideoPolicy.DenialReason.WEBVIEW_VIDEO,
                BackgroundVideoPolicy.evaluateTakeover(eligibleRequest().webViewVideo(true).build()));
        assertEquals(BackgroundVideoPolicy.DenialReason.CAST_ACTIVE,
                BackgroundVideoPolicy.evaluateTakeover(eligibleRequest().castActive(true).build()));
        assertEquals(BackgroundVideoPolicy.DenialReason.CALL_ACTIVE,
                BackgroundVideoPolicy.evaluateTakeover(eligibleRequest().callActive(true).build()));
        assertEquals(BackgroundVideoPolicy.DenialReason.MUTED_OR_NO_AUDIO_TRACK,
                BackgroundVideoPolicy.evaluateTakeover(eligibleRequest().muted(true).build()));
        assertEquals(BackgroundVideoPolicy.DenialReason.MUTED_OR_NO_AUDIO_TRACK,
                BackgroundVideoPolicy.evaluateTakeover(eligibleRequest().hasAudioTrack(false).build()));
        assertEquals(BackgroundVideoPolicy.DenialReason.GIF_OR_PREVIEW,
                BackgroundVideoPolicy.evaluateTakeover(eligibleRequest().gif(true).build()));
        assertEquals(BackgroundVideoPolicy.DenialReason.GIF_OR_PREVIEW,
                BackgroundVideoPolicy.evaluateTakeover(eligibleRequest().inPreview(true).build()));
        assertEquals(BackgroundVideoPolicy.DenialReason.SECRET_OR_EPHEMERAL_MEDIA,
                BackgroundVideoPolicy.evaluateTakeover(eligibleRequest().secretChat(true).build()));
        assertEquals(BackgroundVideoPolicy.DenialReason.SECRET_OR_EPHEMERAL_MEDIA,
                BackgroundVideoPolicy.evaluateTakeover(eligibleRequest().secretMedia(true).build()));
        assertEquals(BackgroundVideoPolicy.DenialReason.SECRET_OR_EPHEMERAL_MEDIA,
                BackgroundVideoPolicy.evaluateTakeover(eligibleRequest().ttlSeconds(10).build()));
        assertEquals(BackgroundVideoPolicy.DenialReason.HIDDEN_ACCOUNT_OR_APP_LOCKED,
                BackgroundVideoPolicy.evaluateTakeover(eligibleRequest().accountHidden(true).build()));
        assertEquals(BackgroundVideoPolicy.DenialReason.HIDDEN_ACCOUNT_OR_APP_LOCKED,
                BackgroundVideoPolicy.evaluateTakeover(eligibleRequest().appLocked(true).build()));
        assertEquals(BackgroundVideoPolicy.DenialReason.NO_ACTIVE_NATIVE_VIDEO,
                BackgroundVideoPolicy.evaluateTakeover(eligibleRequest().manuallyPaused(true).build()));
        assertEquals(BackgroundVideoPolicy.DenialReason.NO_ACTIVE_NATIVE_VIDEO,
                BackgroundVideoPolicy.evaluateTakeover(eligibleRequest().endedOrIdle(true).build()));
        assertEquals(BackgroundVideoPolicy.DenialReason.UNIDENTIFIED_SOURCE,
                BackgroundVideoPolicy.evaluateTakeover(eligibleRequest().accountUserId(0L).build()));
        assertEquals(BackgroundVideoPolicy.DenialReason.UNIDENTIFIED_SOURCE,
                BackgroundVideoPolicy.evaluateTakeover(eligibleRequest().mediaIdentity("   ").build()));

        // Metadata is ALWAYS redacted from first publication, and logs carry zero PII.
        var meta = BackgroundVideoPolicy.buildRedactedMetadata(true, null, null, null);
        assertEquals("ChiyoGram", meta.title);
        assertEquals("Playing video", meta.subtitle);
        assertFalse(meta.allowArtwork);
        assertTrue(meta.lockscreenPrivateVisibility);

        String diag = BackgroundVideoPolicy.formatAnonymousDiagnostic(1250L, 7L, "ACTIVE_PLAYING", "STOP_OK", 3);
        assertEquals("bgvid+1250ms#7 state=ACTIVE_PLAYING event=STOP_OK res=3", diag);
    }

    @Test
    public void unconfirmedServiceAtOnStopFallsBackToNativePauseAndLateConfirmationCannotRevive() {
        RecordingActions actions = new RecordingActions();
        BackgroundVideoStateMachine sm = new BackgroundVideoStateMachine(actions, 2_000L);
        Object player = new Object();
        var req = eligibleRequest().build();

        long s1 = sm.beginPreparing(req, player, 1_000L);
        assertTrue(s1 > 0L);
        assertEquals(BackgroundVideoStateMachine.State.PREPARING, sm.getState());
        // Deduplicated repeat prepare call returns same session without starting FGS twice.
        assertEquals(s1, sm.beginPreparing(req, player, 1_050L));
        assertEquals(1, actions.fgsStartCount);

        // PhotoViewer.onStop() arrives BEFORE service confirms startForeground -> MUST NOT wait,
        // MUST return false (caller runs stock pauseVideoOrWeb), and MUST abort session cleanly!
        assertFalse("Unconfirmed PREPARING session must fall back to native pause",
                sm.onViewerStop(req, player, 1_200L));
        assertEquals(BackgroundVideoStateMachine.State.IDLE, sm.getState());
        assertEquals(BackgroundVideoStateMachine.StopReason.UNCONFIRMED_AT_STOP, sm.getLastStopReason());
        assertEquals(0, sm.getActiveResourceCount());
        assertEquals(0, actions.videoTrackDisableCount);
        assertEquals(0, actions.wakeAcquireCount);
        assertEquals(1, actions.fgsStopCount);

        // Late service confirmation arrives AFTER onStop rejected -> MUST NOT revive playback!
        assertFalse(sm.onForegroundServiceConfirmed(s1, true, 1_500L));
        assertEquals(BackgroundVideoStateMachine.State.IDLE, sm.getState());
        assertEquals(0, actions.resumeCount);
        assertEquals(0, actions.videoTrackDisableCount);
        assertTrue("Stale confirmation triggers cleanup for stale sessionId",
                actions.stoppedFgsSessionIds.contains(s1));
    }

    @Test
    public void confirmedTakeoverSurvivesLockscreenLightUpAndRestoresOnlyWhenUnlockedAndSurfaceReady() {
        RecordingActions actions = new RecordingActions();
        BackgroundVideoStateMachine sm = new BackgroundVideoStateMachine(actions, 2_000L);
        Object player = new Object();
        var req = eligibleRequest().build();

        long s1 = sm.beginPreparing(req, player, 100L);
        assertTrue(sm.onForegroundServiceConfirmed(s1, true, 150L));
        assertEquals(BackgroundVideoStateMachine.State.READY, sm.getState());

        // onStop commits takeover cleanly; duplicate onStop is idempotent.
        assertTrue(sm.onViewerStop(req, player, 200L));
        assertTrue(sm.onViewerStop(req, player, 210L));
        assertEquals(BackgroundVideoStateMachine.State.ACTIVE_PLAYING, sm.getState());
        assertEquals(1, actions.videoTrackDisableCount);
        assertEquals(1, actions.wakeAcquireCount);
        assertEquals(4, sm.getActiveResourceCount()); // fgs + videoTrackDisabled + wakeLock + audioFocus

        // Screen turns on while STILL locked -> must NOT blindly restore surface!
        sm.onScreenTurnedOnWhileLocked();
        assertFalse(sm.onViewerForegroundReturn(0, 10001L, "msg:-100123:42", player, true, false, true));
        assertFalse(sm.onViewerForegroundReturn(0, 10001L, "msg:-100123:42", player, true, true, false));
        assertEquals(BackgroundVideoStateMachine.State.ACTIVE_PLAYING, sm.getState());
        assertEquals(0, actions.videoTrackRestoreCount);

        // User unlocks and visible PhotoViewer has valid surface for SAME media/player -> restore!
        assertTrue(sm.onViewerForegroundReturn(0, 10001L, "msg:-100123:42", player, true, true, true));
        assertEquals(BackgroundVideoStateMachine.State.IDLE, sm.getState());
        assertEquals(0, sm.getActiveResourceCount());
        assertEquals(1, actions.videoTrackRestoreCount);
        assertEquals(1, actions.wakeReleaseCount);
        assertEquals(1, actions.focusReleaseCount);
        assertEquals(1, actions.fgsStopCount);
        assertEquals(0, actions.pauseCount);
    }

    @Test
    public void manualAndNoisyPauseNeverAutoResumeAndRespectAccountAndAppLockOnResume() {
        RecordingActions actions = new RecordingActions();
        BackgroundVideoStateMachine sm = new BackgroundVideoStateMachine(actions, 2_000L);
        Object player = new Object();
        var req = eligibleRequest().build();

        long s1 = sm.beginPreparing(req, player, 0L);
        assertTrue(sm.onForegroundServiceConfirmed(s1, true, 50L));
        assertTrue(sm.onViewerStop(req, player, 100L));

        // Headphones unplugged -> immediate pause, wake lock released, notification updated to paused.
        assertTrue(sm.onPauseRequested(s1, BackgroundVideoStateMachine.PauseReason.BECOMING_NOISY));
        assertEquals(BackgroundVideoStateMachine.State.ACTIVE_PAUSED, sm.getState());
        assertTrue(sm.isPreservingPausedState());
        assertEquals(1, actions.pauseCount);
        assertEquals(1, actions.wakeReleaseCount);
        assertEquals(List.of(true, false), actions.publishedPlayingStates);

        // Stale sessionId cannot resume!
        assertFalse(sm.onResumeRequested(s1 + 99, true, false, true));
        assertEquals(0, actions.resumeCount);

        // Returning to foreground while paused restores surface WITHOUT auto-resuming playback!
        assertTrue(sm.onViewerForegroundReturn(0, 10001L, "msg:-100123:42", player, true, true, true));
        assertEquals(BackgroundVideoStateMachine.State.IDLE, sm.getState());
        assertEquals(0, actions.resumeCount);
        assertEquals(1, actions.videoTrackRestoreCount);
        assertEquals(1, actions.wakeReleaseCount); // NOT released a second time!
        assertEquals(1, actions.fgsStopCount);
    }

    @Test
    public void appLockLogoutSlotReuseExternalMediaAndRacingStopsReleaseEachResourceAtMostOnce() {
        // 1) App lock stops active takeover immediately and ignores racing release/ended/resume callbacks.
        RecordingActions a1 = new RecordingActions();
        BackgroundVideoStateMachine sm1 = new BackgroundVideoStateMachine(a1, 2_000L);
        Object p1 = new Object();
        var req = eligibleRequest().build();
        long s1 = sm1.beginPreparing(req, p1, 0L);
        assertTrue(sm1.onForegroundServiceConfirmed(s1, true, 20L));
        assertTrue(sm1.onViewerStop(req, p1, 40L));

        sm1.onAppLocked();
        // Racing callbacks after app lock must all be strict no-ops!
        sm1.onPlayerReleased(p1);
        sm1.onPlaybackEnded(s1);
        sm1.onUserCloseNotification(s1);
        assertFalse(sm1.onResumeRequested(s1, true, false, true));

        assertEquals(BackgroundVideoStateMachine.State.IDLE, sm1.getState());
        assertEquals(BackgroundVideoStateMachine.StopReason.APP_LOCKED, sm1.getLastStopReason());
        assertEquals(0, sm1.getActiveResourceCount());
        assertEquals(1, a1.pauseCount);
        assertEquals(1, a1.wakeReleaseCount);
        assertEquals(1, a1.focusReleaseCount);
        assertEquals(1, a1.fgsStopCount);

        // 2) Account slot reuse (same slot 0, new userId 99999) + logout stops immediately.
        RecordingActions a2 = new RecordingActions();
        BackgroundVideoStateMachine sm2 = new BackgroundVideoStateMachine(a2, 2_000L);
        Object p2 = new Object();
        long s2 = sm2.beginPreparing(req, p2, 0L);
        assertTrue(sm2.onForegroundServiceConfirmed(s2, true, 10L));
        assertTrue(sm2.onViewerStop(req, p2, 20L));
        sm2.onAccountSlotOwnerChanged(0, 99999L);
        assertEquals(BackgroundVideoStateMachine.State.IDLE, sm2.getState());
        assertEquals(BackgroundVideoStateMachine.StopReason.ACCOUNT_MISMATCH, sm2.getLastStopReason());
        assertEquals(1, a2.fgsStopCount);
        assertEquals(1, a2.pauseCount);

        // 3) Self-preemption immunity vs real external audio preemption + PiP handoff without pausing.
        RecordingActions a3 = new RecordingActions();
        BackgroundVideoStateMachine sm3 = new BackgroundVideoStateMachine(a3, 2_000L);
        Object p3 = new Object();
        long s3 = sm3.beginPreparing(req, p3, 0L);
        assertTrue(sm3.onForegroundServiceConfirmed(s3, true, 10L));
        assertTrue(sm3.onViewerStop(req, p3, 20L));

        assertFalse("Own session event must NOT self-preempt", sm3.onExternalMediaStarted(s3));
        assertEquals(BackgroundVideoStateMachine.State.ACTIVE_PLAYING, sm3.getState());
        assertTrue("External audio source MUST preempt video takeover", sm3.onExternalMediaStarted(0L));
        assertEquals(BackgroundVideoStateMachine.State.IDLE, sm3.getState());
        assertEquals(BackgroundVideoStateMachine.StopReason.EXTERNAL_MEDIA_PREEMPTED, sm3.getLastStopReason());

        // 4) Prepare timeout and focus-denied cleanup leave zero dangling notification or resources.
        RecordingActions a4 = new RecordingActions();
        BackgroundVideoStateMachine sm4 = new BackgroundVideoStateMachine(a4, 500L);
        long s4 = sm4.beginPreparing(req, new Object(), 100L);
        assertTrue(sm4.checkPrepareTimeout(700L));
        assertEquals(BackgroundVideoStateMachine.StopReason.PREPARING_TIMEOUT, sm4.getLastStopReason());
        assertEquals(1, a4.fgsStopCount);
        assertEquals(0, sm4.getActiveResourceCount());

        long s5 = sm4.beginPreparing(req, new Object(), 800L);
        assertFalse(sm4.onForegroundServiceConfirmed(s5, false, 850L));
        assertEquals(BackgroundVideoStateMachine.StopReason.FOCUS_DENIED, sm4.getLastStopReason());
        assertEquals(2, a4.fgsStopCount);
        assertTrue("Focus denied must not leave playing notification", a4.publishedPlayingStates.isEmpty());

        // 5) PiP handoff restores video track and stops service WITHOUT pausing player!
        RecordingActions a5 = new RecordingActions();
        BackgroundVideoStateMachine sm5 = new BackgroundVideoStateMachine(a5, 2_000L);
        Object p5 = new Object();
        long s6 = sm5.beginPreparing(req, p5, 0L);
        assertTrue(sm5.onForegroundServiceConfirmed(s6, true, 10L));
        assertTrue(sm5.onViewerStop(req, p5, 20L));
        sm5.onEnteredPictureInPicture();
        assertEquals(BackgroundVideoStateMachine.State.IDLE, sm5.getState());
        assertEquals(BackgroundVideoStateMachine.StopReason.ENTERED_PIP, sm5.getLastStopReason());
        assertEquals(1, a5.videoTrackRestoreCount);
        assertEquals(1, a5.fgsStopCount);
        assertEquals("PiP handoff must NOT pause player", 0, a5.pauseCount);
    }

    @Test
    public void viewerOwnerMismatchAccountLogoutCompletionAndLockedResumeCleanUpDeterministically() {
        // 1) Foreground return to a DIFFERENT video terminates old takeover instead of rebinding wrong media.
        RecordingActions a1 = new RecordingActions();
        BackgroundVideoStateMachine sm1 = new BackgroundVideoStateMachine(a1, 2_000L);
        Object oldPlayer = new Object();
        var req = eligibleRequest().build();
        long s1 = sm1.beginPreparing(req, oldPlayer, 0L);
        assertTrue(sm1.onForegroundServiceConfirmed(s1, true, 10L));
        assertTrue(sm1.onViewerStop(req, oldPlayer, 20L));
        assertFalse(sm1.onViewerForegroundReturn(0, 10001L, "msg:-100123:999", new Object(), true, true, true));
        assertEquals(BackgroundVideoStateMachine.State.IDLE, sm1.getState());
        assertEquals(BackgroundVideoStateMachine.StopReason.VIEWER_OWNER_CHANGED, sm1.getLastStopReason());
        assertEquals(1, a1.pauseCount);
        assertEquals(1, a1.fgsStopCount);
        assertEquals(0, a1.videoTrackRestoreCount);

        // 2) Playback completion releases all resources cleanly without redundant pause.
        RecordingActions a2 = new RecordingActions();
        BackgroundVideoStateMachine sm2 = new BackgroundVideoStateMachine(a2, 2_000L);
        Object p2 = new Object();
        long s2 = sm2.beginPreparing(req, p2, 0L);
        assertTrue(sm2.onForegroundServiceConfirmed(s2, true, 10L));
        assertTrue(sm2.onViewerStop(req, p2, 20L));
        assertTrue(sm2.onPlaybackEnded(s2));
        assertEquals(BackgroundVideoStateMachine.State.IDLE, sm2.getState());
        assertEquals(BackgroundVideoStateMachine.StopReason.COMPLETED, sm2.getLastStopReason());
        assertEquals(0, a2.pauseCount);
        assertEquals(1, a2.wakeReleaseCount);
        assertEquals(1, a2.focusReleaseCount);
        assertEquals(1, a2.fgsStopCount);

        // 3) Account logout stops active session; resume from notification while app locked terminates cleanly.
        RecordingActions a3 = new RecordingActions();
        BackgroundVideoStateMachine sm3 = new BackgroundVideoStateMachine(a3, 2_000L);
        Object p3 = new Object();
        long s3 = sm3.beginPreparing(req, p3, 0L);
        assertTrue(sm3.onForegroundServiceConfirmed(s3, true, 10L));
        assertTrue(sm3.onViewerStop(req, p3, 20L));
        sm3.onAccountLoggedOut(1); // different account -> untouched
        assertEquals(BackgroundVideoStateMachine.State.ACTIVE_PLAYING, sm3.getState());
        sm3.onAccountLoggedOut(0); // owning account -> stopped immediately
        assertEquals(BackgroundVideoStateMachine.State.IDLE, sm3.getState());
        assertEquals(BackgroundVideoStateMachine.StopReason.ACCOUNT_LOGOUT, sm3.getLastStopReason());

        long s4 = sm3.beginPreparing(req, p3, 100L);
        assertTrue(sm3.onForegroundServiceConfirmed(s4, true, 110L));
        assertTrue(sm3.onViewerStop(req, p3, 120L));
        assertTrue(sm3.onPauseRequested(s4, BackgroundVideoStateMachine.PauseReason.USER_NOTIFICATION_PAUSE));
        assertFalse("Notification Play while app is locked must abort instead of resuming",
                sm3.onResumeRequested(s4, true, true, true));
        assertEquals(BackgroundVideoStateMachine.State.IDLE, sm3.getState());
        assertEquals(BackgroundVideoStateMachine.StopReason.APP_LOCKED, sm3.getLastStopReason());
        assertEquals(0, a3.resumeCount);
    }
}
