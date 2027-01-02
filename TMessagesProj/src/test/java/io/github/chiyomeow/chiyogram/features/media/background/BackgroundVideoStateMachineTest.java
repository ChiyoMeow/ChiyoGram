package io.github.chiyomeow.chiyogram.features.media.background;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import javax.xml.parsers.DocumentBuilderFactory;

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
        int videoTrackOnlyRestoreCount;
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
        @Override public void restoreVideoTrackOnly(long id) { videoTrackOnlyRestoreCount++; log.add("track_only_on:" + id); }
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

        String diag = BackgroundVideoPolicy.formatAnonymousDiagnostic(
                1250L,
                7L,
                BackgroundVideoStateMachine.State.ACTIVE_PLAYING,
                BackgroundVideoPolicy.DiagnosticEvent.TAKEOVER_COMMITTED,
                3
        );
        assertEquals("bgvid+1250ms#7 state=ACTIVE_PLAYING event=TAKEOVER_COMMITTED res=3", diag);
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
        assertEquals(1, a5.videoTrackOnlyRestoreCount);
        assertEquals(0, a5.videoTrackRestoreCount);
        assertEquals(1, a5.fgsStopCount);
        assertEquals("PiP handoff must NOT pause player", 0, a5.pauseCount);
    }

    @Test
    public void viewerOwnerMismatchAccountLogoutCompletionAndLockedResumeCleanUpDeterministically() {
        // 1) Foreground return to a DIFFERENT video terminates old takeover, restores video track on
        //    the surviving old player, and MUST NOT rebind the new viewer's surface!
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
        assertEquals(1, a1.videoTrackOnlyRestoreCount);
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

    @Test
    public void reentrantAppLockAndResourceExceptionsRollBackCleanlyWithoutNpeOrWedging() {
        // 1) R1a: Synchronous reentrant onAppLocked() inside disableVideoTrack MUST NOT NPE or publish notify:true!
        final BackgroundVideoStateMachine[] smHolder = new BackgroundVideoStateMachine[1];
        final List<String> reentrantLog = new ArrayList<>();
        final boolean[] trackDisabled = {false};
        BackgroundVideoStateMachine smReentrant = new BackgroundVideoStateMachine(new BackgroundVideoStateMachine.ResourceActions() {
            @Override public void requestStartForegroundService(long id) { reentrantLog.add("start"); }
            @Override public void stopForegroundService(long id) { reentrantLog.add("stop"); }
            @Override public void disableVideoTrack(long id) {
                trackDisabled[0] = true;
                reentrantLog.add("disable");
                smHolder[0].onAppLocked();
            }
            @Override public void restoreVideoTrackAndSurface(long id) { trackDisabled[0] = false; reentrantLog.add("restore"); }
            @Override public void acquireWakeLock(long id) { reentrantLog.add("wake"); }
            @Override public void releaseWakeLock(long id) { reentrantLog.add("sleep"); }
            @Override public void releaseAudioFocus(long id) { reentrantLog.add("unfocus"); }
            @Override public void pauseNativePlayer(long id) { reentrantLog.add("pause"); }
            @Override public void resumeNativePlayer(long id) { reentrantLog.add("play"); }
            @Override public void publishNotificationState(long id, boolean playing) { reentrantLog.add("notify:" + playing); }
        });
        smHolder[0] = smReentrant;
        Object p1 = new Object();
        long s1 = smReentrant.beginPreparing(eligibleRequest().build(), p1, 0L);
        assertTrue(smReentrant.onForegroundServiceConfirmed(s1, true, 10L));
        boolean taken = smReentrant.onViewerStop(eligibleRequest().build(), p1, 30L);
        assertFalse(taken);
        assertEquals(BackgroundVideoStateMachine.State.IDLE, smReentrant.getState());
        assertFalse("Reentrant lock must not publish playing notification", reentrantLog.contains("notify:true"));
        assertFalse("Track must be restored after reentrant lock", trackDisabled[0]);
        assertEquals(0, smReentrant.getActiveResourceCount());

        // 2) R1b: Exception during acquireWakeLock rolls back track, focus, and FGS cleanly to IDLE!
        final List<String> wakeFailLog = new ArrayList<>();
        final boolean[] wakeFailDisabled = {false};
        BackgroundVideoStateMachine smWakeFail = new BackgroundVideoStateMachine(new BackgroundVideoStateMachine.ResourceActions() {
            @Override public void requestStartForegroundService(long id) { wakeFailLog.add("start"); }
            @Override public void stopForegroundService(long id) { wakeFailLog.add("stop"); }
            @Override public void disableVideoTrack(long id) { wakeFailDisabled[0] = true; wakeFailLog.add("disable"); }
            @Override public void restoreVideoTrackAndSurface(long id) { wakeFailDisabled[0] = false; wakeFailLog.add("restore"); }
            @Override public void acquireWakeLock(long id) { throw new IllegalStateException("wake failed"); }
            @Override public void releaseWakeLock(long id) { wakeFailLog.add("sleep"); }
            @Override public void releaseAudioFocus(long id) { wakeFailLog.add("unfocus"); }
            @Override public void pauseNativePlayer(long id) { wakeFailLog.add("pause"); }
            @Override public void resumeNativePlayer(long id) { wakeFailLog.add("play"); }
            @Override public void publishNotificationState(long id, boolean playing) { wakeFailLog.add("notify:" + playing); }
        });
        Object p2 = new Object();
        long s2 = smWakeFail.beginPreparing(eligibleRequest().build(), p2, 0L);
        assertTrue(smWakeFail.onForegroundServiceConfirmed(s2, true, 10L));
        assertFalse(smWakeFail.onViewerStop(eligibleRequest().build(), p2, 30L));
        assertEquals(BackgroundVideoStateMachine.State.IDLE, smWakeFail.getState());
        assertEquals(BackgroundVideoStateMachine.StopReason.RESOURCE_ACQUISITION_FAILED, smWakeFail.getLastStopReason());
        assertTrue(wakeFailLog.contains("stop"));
        assertTrue(wakeFailLog.contains("unfocus"));
        assertFalse("Disabled track must be rolled back when wake acquisition fails", wakeFailDisabled[0]);
        assertEquals(0, smWakeFail.getActiveResourceCount());

        // 3) R1c: Exception during releaseWakeLock MUST NOT block stop/unfocus OR wedge in STOPPING;
        //    subsequent retry releases the remaining wake lock cleanly!
        final List<String> relFailLog = new ArrayList<>();
        final boolean[] failWakeRelease = {true};
        BackgroundVideoStateMachine smRelFail = new BackgroundVideoStateMachine(new BackgroundVideoStateMachine.ResourceActions() {
            @Override public void requestStartForegroundService(long id) { relFailLog.add("start"); }
            @Override public void stopForegroundService(long id) { relFailLog.add("stop"); }
            @Override public void disableVideoTrack(long id) { relFailLog.add("disable"); }
            @Override public void restoreVideoTrackAndSurface(long id) { relFailLog.add("restore"); }
            @Override public void acquireWakeLock(long id) { relFailLog.add("wake"); }
            @Override public void releaseWakeLock(long id) {
                if (failWakeRelease[0]) {
                    throw new IllegalStateException("release failed");
                }
                relFailLog.add("sleep");
            }
            @Override public void releaseAudioFocus(long id) { relFailLog.add("unfocus"); }
            @Override public void pauseNativePlayer(long id) { relFailLog.add("pause"); }
            @Override public void resumeNativePlayer(long id) { relFailLog.add("play"); }
            @Override public void publishNotificationState(long id, boolean playing) { relFailLog.add("notify:" + playing); }
        });
        Object p3 = new Object();
        long s3 = smRelFail.beginPreparing(eligibleRequest().build(), p3, 0L);
        assertTrue(smRelFail.onForegroundServiceConfirmed(s3, true, 10L));
        assertTrue(smRelFail.onViewerStop(eligibleRequest().build(), p3, 30L));

        smRelFail.onAppLocked();
        assertEquals("Must transition to IDLE even when releaseWakeLock throws",
                BackgroundVideoStateMachine.State.IDLE, smRelFail.getState());
        assertTrue("stopForegroundService must still run after releaseWakeLock throws", relFailLog.contains("stop"));
        assertTrue("releaseAudioFocus must still run after releaseWakeLock throws", relFailLog.contains("unfocus"));
        assertEquals("Only the failed wake lock remains pending retry", 1, smRelFail.getActiveResourceCount());

        failWakeRelease[0] = false;
        smRelFail.onAppLocked();
        assertTrue(relFailLog.contains("sleep"));
        assertEquals(0, smRelFail.getActiveResourceCount());
    }

    @Test
    public void safetyEventsAndOwnerChangesPreemptStateDeduplication() {
        // 1) R2a: Headphones unplugged in READY aborts takeover before onViewerStop!
        RecordingActions a1 = new RecordingActions();
        BackgroundVideoStateMachine sm1 = new BackgroundVideoStateMachine(a1, 2_000L);
        Object p1 = new Object();
        long s1 = sm1.beginPreparing(eligibleRequest().build(), p1, 0L);
        assertTrue(sm1.onForegroundServiceConfirmed(s1, true, 10L));
        assertTrue(sm1.onPauseRequested(s1, BackgroundVideoStateMachine.PauseReason.BECOMING_NOISY));
        assertFalse(sm1.onViewerStop(eligibleRequest().build(), p1, 30L));
        assertEquals(BackgroundVideoStateMachine.State.IDLE, sm1.getState());
        assertTrue(a1.pauseCount >= 1);
        assertFalse(a1.publishedPlayingStates.contains(true));

        // 2) R2b: Headphones unplugged during transient focus loss upgrades isPreservingPausedState=true!
        RecordingActions a2 = new RecordingActions();
        BackgroundVideoStateMachine sm2 = new BackgroundVideoStateMachine(a2, 2_000L);
        Object p2 = new Object();
        long s2 = sm2.beginPreparing(eligibleRequest().build(), p2, 0L);
        assertTrue(sm2.onForegroundServiceConfirmed(s2, true, 10L));
        assertTrue(sm2.onViewerStop(eligibleRequest().build(), p2, 30L));
        assertTrue(sm2.onPauseRequested(s2, BackgroundVideoStateMachine.PauseReason.AUDIO_FOCUS_LOSS_TRANSIENT));
        assertFalse(sm2.isPreservingPausedState());
        assertTrue(sm2.onPauseRequested(s2, BackgroundVideoStateMachine.PauseReason.BECOMING_NOISY));
        assertTrue("Unplugging during transient focus loss must latch preserving paused state",
                sm2.isPreservingPausedState());

        // 3) R2c: Account slot owner changes while READY -> onViewerStop immediately terminates and releases all resources!
        RecordingActions a3 = new RecordingActions();
        BackgroundVideoStateMachine sm3 = new BackgroundVideoStateMachine(a3, 2_000L);
        Object p3 = new Object();
        long s3 = sm3.beginPreparing(eligibleRequest().build(), p3, 0L);
        assertTrue(sm3.onForegroundServiceConfirmed(s3, true, 10L));
        assertFalse(sm3.onViewerStop(eligibleRequest().accountUserId(99999L).build(), p3, 30L));
        assertEquals(BackgroundVideoStateMachine.State.IDLE, sm3.getState());
        assertEquals(BackgroundVideoStateMachine.StopReason.ACCOUNT_MISMATCH, sm3.getLastStopReason());
        assertEquals(0, sm3.getActiveResourceCount());

        // 4) R2d: Repeat onViewerStop carrying appLocked=true terminates ACTIVE_PLAYING immediately!
        RecordingActions a4 = new RecordingActions();
        BackgroundVideoStateMachine sm4 = new BackgroundVideoStateMachine(a4, 2_000L);
        Object p4 = new Object();
        long s4 = sm4.beginPreparing(eligibleRequest().build(), p4, 0L);
        assertTrue(sm4.onForegroundServiceConfirmed(s4, true, 10L));
        assertTrue(sm4.onViewerStop(eligibleRequest().build(), p4, 30L));
        assertFalse(sm4.onViewerStop(eligibleRequest().appLocked(true).build(), p4, 60L));
        assertEquals(BackgroundVideoStateMachine.State.IDLE, sm4.getState());
        assertEquals(BackgroundVideoStateMachine.StopReason.APP_LOCKED, sm4.getLastStopReason());
        assertEquals(0, sm4.getActiveResourceCount());
    }

    @Test
    public void duplicateConfirmationForActiveSessionIsIdempotentAndTimeoutBoundaryIsConsistent() {
        // R3a: Duplicate confirmation for same active session MUST NOT stop FGS!
        RecordingActions a1 = new RecordingActions();
        BackgroundVideoStateMachine sm1 = new BackgroundVideoStateMachine(a1, 2_000L);
        Object p1 = new Object();
        long s1 = sm1.beginPreparing(eligibleRequest().build(), p1, 0L);
        assertTrue(sm1.onForegroundServiceConfirmed(s1, true, 10L));
        assertTrue(sm1.onViewerStop(eligibleRequest().build(), p1, 30L));
        assertTrue(sm1.onForegroundServiceConfirmed(s1, true, 40L));
        assertEquals(BackgroundVideoStateMachine.State.ACTIVE_PLAYING, sm1.getState());
        assertEquals("Duplicate confirmation for live session must NOT call stopForegroundService",
                0, a1.fgsStopCount);

        // R3b: Timeout boundary is consistent (>= prepareTimeoutMs) in both confirm and check!
        RecordingActions a2 = new RecordingActions();
        BackgroundVideoStateMachine sm2 = new BackgroundVideoStateMachine(a2, 500L);
        long s2 = sm2.beginPreparing(eligibleRequest().build(), new Object(), 100L);
        assertFalse("Exact timeout boundary (elapsed == 500ms) must time out consistently",
                sm2.onForegroundServiceConfirmed(s2, true, 600L));
        assertEquals(BackgroundVideoStateMachine.StopReason.PREPARING_TIMEOUT, sm2.getLastStopReason());
        assertEquals(0, sm2.getActiveResourceCount());
    }

    @Test
    public void closingNotificationRestoresTrackWithoutTouchingSurfaceOnReusablePlayer() {
        // R4: Closing notification restores video track via restoreVideoTrackOnly WITHOUT touching Surface!
        final boolean[] trackDisabled = {false};
        final int[] trackOnlyRestores = {0};
        final int[] trackAndSurfaceRestores = {0};
        BackgroundVideoStateMachine sm = new BackgroundVideoStateMachine(new BackgroundVideoStateMachine.ResourceActions() {
            @Override public void requestStartForegroundService(long id) {}
            @Override public void stopForegroundService(long id) {}
            @Override public void disableVideoTrack(long id) { trackDisabled[0] = true; }
            @Override public void restoreVideoTrackAndSurface(long id) { trackDisabled[0] = false; trackAndSurfaceRestores[0]++; }
            @Override public void restoreVideoTrackOnly(long id) { trackDisabled[0] = false; trackOnlyRestores[0]++; }
            @Override public void acquireWakeLock(long id) {}
            @Override public void releaseWakeLock(long id) {}
            @Override public void releaseAudioFocus(long id) {}
            @Override public void pauseNativePlayer(long id) {}
            @Override public void resumeNativePlayer(long id) {}
            @Override public void publishNotificationState(long id, boolean playing) {}
        });
        Object player = new Object();
        long s1 = sm.beginPreparing(eligibleRequest().build(), player, 0L);
        assertTrue(sm.onForegroundServiceConfirmed(s1, true, 10L));
        assertTrue(sm.onViewerStop(eligibleRequest().build(), player, 30L));
        assertTrue(trackDisabled[0]);

        assertTrue(sm.onUserCloseNotification(s1));
        assertEquals(BackgroundVideoStateMachine.State.IDLE, sm.getState());
        assertEquals(0, sm.getActiveResourceCount());
        assertFalse("Track override must be undone on surviving reusable player", trackDisabled[0]);
        assertEquals(1, trackOnlyRestores[0]);
        assertEquals("Termination must NOT blindly rebind destroyed surface", 0, trackAndSurfaceRestores[0]);

        // Contrast with PLAYER_RELEASED: dead player must NOT have restoreVideoTrackOnly invoked!
        long s2 = sm.beginPreparing(eligibleRequest().build(), player, 100L);
        assertTrue(sm.onForegroundServiceConfirmed(s2, true, 110L));
        assertTrue(sm.onViewerStop(eligibleRequest().build(), player, 130L));
        sm.onPlayerReleased(player);
        assertEquals("Dead released player must NOT have restoreVideoTrackOnly called", 1, trackOnlyRestores[0]);
        assertEquals(0, sm.getActiveResourceCount());
        assertFalse("Released player must clear pending surface rebind", sm.hasPendingSurfaceRebind());
    }

    @Test
    public void closingNotificationOrCompletingVideoRebindsSurfaceOnUnlockedForegroundReturnWithoutAutoResuming() {
        // 1) Notification close: terminates to IDLE (res=0) with track-only restore, then rebinds
        //    Surface cleanly once the unlocked foreground viewer has a valid Surface.
        RecordingActions a1 = new RecordingActions();
        BackgroundVideoStateMachine sm1 = new BackgroundVideoStateMachine(a1, 2_000L);
        Object p1 = new Object();
        var req = eligibleRequest().build();
        long s1 = sm1.beginPreparing(req, p1, 0L);
        assertTrue(sm1.onForegroundServiceConfirmed(s1, true, 10L));
        assertTrue(sm1.onViewerStop(req, p1, 20L));
        assertTrue(sm1.onUserCloseNotification(s1));
        assertEquals(BackgroundVideoStateMachine.State.IDLE, sm1.getState());
        assertEquals(0, sm1.getActiveResourceCount());
        assertTrue("Surviving player after USER_CLOSE needs deferred surface rebind", sm1.hasPendingSurfaceRebind());
        assertEquals(1, a1.videoTrackOnlyRestoreCount);
        assertEquals(0, a1.videoTrackRestoreCount);

        // Lockscreen or unready surface must keep pending rebind without touching Surface.
        assertFalse(sm1.onViewerForegroundReturn(0, 10001L, "msg:-100123:42", p1, true, false, true));
        assertFalse(sm1.onViewerForegroundReturn(0, 10001L, "msg:-100123:42", p1, true, true, false));
        assertTrue(sm1.hasPendingSurfaceRebind());
        assertEquals(0, a1.videoTrackRestoreCount);

        // Unlocked visible foreground return with valid Surface rebinds Surface WITHOUT auto-resuming or starting FGS!
        assertTrue(sm1.onViewerForegroundReturn(0, 10001L, "msg:-100123:42", p1, true, true, true));
        assertFalse(sm1.hasPendingSurfaceRebind());
        assertEquals(BackgroundVideoStateMachine.State.IDLE, sm1.getState());
        assertEquals(0, sm1.getActiveResourceCount());
        assertEquals(1, a1.videoTrackRestoreCount);
        assertEquals(0, a1.resumeCount);
        assertEquals(1, a1.fgsStartCount);
        assertEquals(1, a1.fgsStopCount);

        // Repeat foreground return is a strict no-op.
        assertFalse(sm1.onViewerForegroundReturn(0, 10001L, "msg:-100123:42", p1, true, true, true));
        assertEquals(1, a1.videoTrackRestoreCount);

        // 2) Playback completion: terminates to IDLE (res=0) and rebinds Surface on wake.
        RecordingActions a2 = new RecordingActions();
        BackgroundVideoStateMachine sm2 = new BackgroundVideoStateMachine(a2, 2_000L);
        Object p2 = new Object();
        long s2 = sm2.beginPreparing(req, p2, 0L);
        assertTrue(sm2.onForegroundServiceConfirmed(s2, true, 10L));
        assertTrue(sm2.onViewerStop(req, p2, 20L));
        assertTrue(sm2.onPlaybackEnded(s2));
        assertEquals(BackgroundVideoStateMachine.State.IDLE, sm2.getState());
        assertEquals(0, sm2.getActiveResourceCount());
        assertTrue(sm2.hasPendingSurfaceRebind());
        assertTrue(sm2.onViewerForegroundReturn(0, 10001L, "msg:-100123:42", p2, true, true, true));
        assertFalse(sm2.hasPendingSurfaceRebind());
        assertEquals(1, a2.videoTrackRestoreCount);
        assertEquals(0, a2.resumeCount);

        // 3) Owner mismatch, logout, and PiP clear pending surface rebind without binding wrong Surface!
        RecordingActions a3 = new RecordingActions();
        BackgroundVideoStateMachine sm3 = new BackgroundVideoStateMachine(a3, 2_000L);
        Object p3 = new Object();
        long s3 = sm3.beginPreparing(req, p3, 0L);
        assertTrue(sm3.onForegroundServiceConfirmed(s3, true, 10L));
        assertTrue(sm3.onViewerStop(req, p3, 20L));
        assertTrue(sm3.onPlaybackEnded(s3));
        assertFalse("Owner mismatch must clear pending rebind without touching new player's Surface",
                sm3.onViewerForegroundReturn(0, 10001L, "msg:-100123:999", new Object(), true, true, true));
        assertFalse(sm3.hasPendingSurfaceRebind());
        assertEquals(0, a3.videoTrackRestoreCount);

        long s4 = sm3.beginPreparing(req, p3, 100L);
        assertTrue(sm3.onForegroundServiceConfirmed(s4, true, 110L));
        assertTrue(sm3.onViewerStop(req, p3, 120L));
        assertTrue(sm3.onUserCloseNotification(s4));
        assertTrue(sm3.hasPendingSurfaceRebind());
        sm3.onAccountLoggedOut(0);
        assertFalse("Account logout must clear pending surface rebind", sm3.hasPendingSurfaceRebind());
    }

    @Test
    public void transientAudioFocusLossWhilePreparingOrReadyAbortsTakeoverAndPausesPlayer() {
        // 1) R4a: AUDIO_FOCUS_LOSS_TRANSIENT during READY aborts takeover and pauses native player.
        RecordingActions a1 = new RecordingActions();
        BackgroundVideoStateMachine sm1 = new BackgroundVideoStateMachine(a1, 2_000L);
        Object p1 = new Object();
        var req = eligibleRequest().build();
        long s1 = sm1.beginPreparing(req, p1, 0L);
        assertTrue(sm1.onForegroundServiceConfirmed(s1, true, 10L));
        assertEquals(BackgroundVideoStateMachine.State.READY, sm1.getState());

        assertTrue("Transient focus loss in READY must be handled",
                sm1.onPauseRequested(s1, BackgroundVideoStateMachine.PauseReason.AUDIO_FOCUS_LOSS_TRANSIENT));
        assertEquals(BackgroundVideoStateMachine.State.IDLE, sm1.getState());
        assertEquals(BackgroundVideoStateMachine.StopReason.PAUSED_BEFORE_HANDOFF, sm1.getLastStopReason());
        assertEquals(0, sm1.getActiveResourceCount());
        assertEquals(1, a1.pauseCount);
        assertEquals(1, a1.focusReleaseCount);
        assertEquals(1, a1.fgsStopCount);

        assertFalse("onViewerStop after transient focus loss must NOT enter ACTIVE_PLAYING",
                sm1.onViewerStop(req, p1, 40L));
        assertEquals(BackgroundVideoStateMachine.State.IDLE, sm1.getState());
        assertEquals(0, a1.videoTrackDisableCount);
        assertEquals(0, a1.wakeAcquireCount);

        // 2) R4b: AUDIO_FOCUS_LOSS_TRANSIENT during PREPARING also aborts cleanly.
        RecordingActions a2 = new RecordingActions();
        BackgroundVideoStateMachine sm2 = new BackgroundVideoStateMachine(a2, 2_000L);
        Object p2 = new Object();
        long s2 = sm2.beginPreparing(req, p2, 0L);
        assertTrue(sm2.onPauseRequested(s2, BackgroundVideoStateMachine.PauseReason.AUDIO_FOCUS_LOSS_TRANSIENT));
        assertEquals(BackgroundVideoStateMachine.State.IDLE, sm2.getState());
        assertEquals(1, a2.pauseCount);
        assertFalse(sm2.onViewerStop(req, p2, 30L));

        // 3) Duplicate confirmation arriving while ACTIVE_PAUSED due to transient focus loss does NOT kill session!
        RecordingActions a3 = new RecordingActions();
        BackgroundVideoStateMachine sm3 = new BackgroundVideoStateMachine(a3, 2_000L);
        Object p3 = new Object();
        long s3 = sm3.beginPreparing(req, p3, 0L);
        assertTrue(sm3.onForegroundServiceConfirmed(s3, true, 10L));
        assertTrue(sm3.onViewerStop(req, p3, 20L));
        assertTrue(sm3.onPauseRequested(s3, BackgroundVideoStateMachine.PauseReason.AUDIO_FOCUS_LOSS_TRANSIENT));
        assertEquals(BackgroundVideoStateMachine.State.ACTIVE_PAUSED, sm3.getState());
        assertTrue("Duplicate FGS confirmation while transiently paused stays idempotent",
                sm3.onForegroundServiceConfirmed(s3, false, 30L));
        assertEquals(BackgroundVideoStateMachine.State.ACTIVE_PAUSED, sm3.getState());
        assertEquals(0, a3.fgsStopCount);
    }

    @Test
    public void delayedStaleStartCommandForSessionAPreservesLiveForegroundSessionB() {
        // R5: Rapid screen-off A -> screen-on -> screen-off B -> delayed ACTION_START_SESSION(A).
        RecordingActions actions = new RecordingActions();
        BackgroundVideoStateMachine sm = new BackgroundVideoStateMachine(actions, 2_000L);
        Object player = new Object();
        var req = eligibleRequest().build();

        // Session A starts, commits, then user quickly unlocks -> A terminates cleanly.
        long sessionA = sm.beginPreparing(req, player, 0L);
        assertTrue(sm.onForegroundServiceConfirmed(sessionA, true, 10L));
        assertTrue(sm.onViewerStop(req, player, 20L));
        assertTrue(sm.onViewerForegroundReturn(0, 10001L, "msg:-100123:42", player, true, true, true));
        assertEquals(BackgroundVideoStateMachine.State.IDLE, sm.getState());

        // User immediately turns screen off again -> Session B promotes synchronously via warm bind.
        long sessionB = sm.beginPreparing(req, player, 50L);
        assertTrue(sessionB > sessionA);
        assertTrue(sm.onForegroundServiceConfirmed(sessionB, true, 60L));
        assertTrue(sm.onViewerStop(req, player, 70L));
        assertEquals(BackgroundVideoStateMachine.State.ACTIVE_PLAYING, sm.getState());

        boolean aLive = sm.getActiveSession() != null && sm.getActiveSession().sessionId == sessionA;
        boolean bLive = sm.getActiveSession() != null && sm.getActiveSession().sessionId == sessionB;
        assertFalse(aLive);
        assertTrue(bLive);

        // Delayed ACTION_START_SESSION(A) arrives while service is ALREADY foreground for live B:
        // MUST keep and refresh B (NEVER call satisfyStartForegroundThenStop / teardownSession)!
        assertEquals(
                BackgroundVideoPlaybackService.StartCommandAction.KEEP_AND_REFRESH_ACTIVE_SESSION,
                BackgroundVideoPlaybackService.decideStartSessionAction(sessionA, aLive, true, sessionB, bLive)
        );
        // Even a malformed 0L start intent while live B is foreground must preserve B!
        assertEquals(
                BackgroundVideoPlaybackService.StartCommandAction.KEEP_AND_REFRESH_ACTIVE_SESSION,
                BackgroundVideoPlaybackService.decideStartSessionAction(0L, false, true, sessionB, bLive)
        );
        // Delayed ACTION_START_SESSION(B) for the SAME live B refreshes B idempotently.
        assertEquals(
                BackgroundVideoPlaybackService.StartCommandAction.REFRESH_SAME_SESSION,
                BackgroundVideoPlaybackService.decideStartSessionAction(sessionB, bLive, true, sessionB, bLive)
        );
        // Pause action on B still works cleanly because B was never torn down!
        assertTrue(sm.onPauseRequested(sessionB, BackgroundVideoStateMachine.PauseReason.USER_NOTIFICATION_PAUSE));
        assertEquals(BackgroundVideoStateMachine.State.ACTIVE_PAUSED, sm.getState());

        // Contrast: when NO live foreground session exists, stale A must still satisfy FGS contract and stop!
        assertEquals(
                BackgroundVideoPlaybackService.StartCommandAction.SATISFY_STUB_AND_STOP,
                BackgroundVideoPlaybackService.decideStartSessionAction(sessionA, false, false, 0L, false)
        );
        assertEquals(
                BackgroundVideoPlaybackService.StartCommandAction.SATISFY_STUB_AND_STOP,
                BackgroundVideoPlaybackService.decideStartSessionAction(sessionA, false, true, sessionA, false)
        );
        // Live incoming session C when service is not yet foreground for C promotes C!
        assertEquals(
                BackgroundVideoPlaybackService.StartCommandAction.PROMOTE_INCOMING_SESSION,
                BackgroundVideoPlaybackService.decideStartSessionAction(sessionB + 1, true, false, 0L, false)
        );
        assertEquals(
                BackgroundVideoPlaybackService.StartCommandAction.PROMOTE_INCOMING_SESSION,
                BackgroundVideoPlaybackService.decideStartSessionAction(sessionB + 1, true, true, sessionA, false)
        );
    }

    @Test
    public void failedSurfaceRebindReleasesResourcesOnceRetainsRetryAndNeverAutoResumes() {
        // 6D.4c (P2-3): Both normal foreground return and post-close/completion return must return
        // false and keep pendingSurfaceRebind when the first rebind either throws OR returns false,
        // while releasing FGS/wake/focus exactly once, succeeding on the second attempt, and never
        // auto-resuming playback.
        for (boolean closedFirst : new boolean[]{false, true}) {
            for (boolean throwFault : new boolean[]{true, false}) {
                final int[] rebindCalls = {0};
                final boolean[] bound = {true};
                final boolean[] trackDisabled = {false};
                final int[] fgsStop = {0};
                final int[] wakeRel = {0};
                final int[] focusRel = {0};
                final int[] resume = {0};

                BackgroundVideoStateMachine sm = new BackgroundVideoStateMachine(new BackgroundVideoStateMachine.ResourceActions() {
                    @Override public void requestStartForegroundService(long id) {}
                    @Override public void stopForegroundService(long id) { fgsStop[0]++; }
                    @Override public void disableVideoTrack(long id) { trackDisabled[0] = true; bound[0] = false; }
                    @Override public void restoreVideoTrackOnly(long id) { trackDisabled[0] = false; }
                    @Override public void restoreVideoTrackAndSurface(long id) {
                        rebindCalls[0]++;
                        if (rebindCalls[0] == 1 && throwFault) {
                            throw new IllegalStateException("transient surface loss");
                        }
                        trackDisabled[0] = false;
                        bound[0] = true;
                    }
                    @Override public boolean tryRestoreVideoTrackAndSurface(long id) {
                        if (!throwFault && rebindCalls[0] == 0) {
                            rebindCalls[0]++;
                            return false; // Simulate unavailable target surface without throwing
                        }
                        restoreVideoTrackAndSurface(id);
                        return true;
                    }
                    @Override public void acquireWakeLock(long id) {}
                    @Override public void releaseWakeLock(long id) { wakeRel[0]++; }
                    @Override public void releaseAudioFocus(long id) { focusRel[0]++; }
                    @Override public void pauseNativePlayer(long id) {}
                    @Override public void resumeNativePlayer(long id) { resume[0]++; }
                    @Override public void publishNotificationState(long id, boolean playing) {}
                }, 2_000L);

                Object player = new Object();
                var req = eligibleRequest().build();
                long sid = sm.beginPreparing(req, player, 0L);
                assertTrue(sm.onForegroundServiceConfirmed(sid, true, 10L));
                assertTrue(sm.onViewerStop(req, player, 20L));
                if (closedFirst) {
                    assertTrue(sm.onUserCloseNotification(sid));
                }

                // Attempt 1 fails -> must return false, keep pendingSurfaceRebind, release all bg resources once!
                assertFalse("First failed rebind must return false (closed=" + closedFirst + " throw=" + throwFault + ")",
                        sm.onViewerForegroundReturn(0, 10001L, "msg:-100123:42", player, true, true, true));
                assertEquals(BackgroundVideoStateMachine.State.IDLE, sm.getState());
                assertTrue("Pending rebind must be retained for retry", sm.hasPendingSurfaceRebind());
                assertEquals(0, sm.getActiveResourceCount());
                assertFalse(bound[0]);
                assertEquals(1, fgsStop[0]);
                assertEquals(1, wakeRel[0]);
                assertEquals(1, focusRel[0]);
                assertEquals(0, resume[0]);

                // Attempt 2 succeeds -> binds surface, clears pendingSurfaceRebind, releases nothing twice!
                assertTrue("Second rebind attempt must succeed",
                        sm.onViewerForegroundReturn(0, 10001L, "msg:-100123:42", player, true, true, true));
                assertFalse(sm.hasPendingSurfaceRebind());
                assertTrue(bound[0]);
                assertFalse(trackDisabled[0]);
                assertEquals(2, rebindCalls[0]);
                assertEquals(1, fgsStop[0]);
                assertEquals(1, wakeRel[0]);
                assertEquals(1, focusRel[0]);
                assertEquals(0, resume[0]);

                // Attempt 3 is a strict no-op.
                assertFalse(sm.onViewerForegroundReturn(0, 10001L, "msg:-100123:42", player, true, true, true));
                assertEquals(2, rebindCalls[0]);
            }
        }

        // Retained pending rebind after a failed attempt is discarded on player release, PiP, or owner change.
        BackgroundVideoStateMachine smDiscard = new BackgroundVideoStateMachine(new BackgroundVideoStateMachine.ResourceActions() {
            @Override public void requestStartForegroundService(long id) {}
            @Override public void stopForegroundService(long id) {}
            @Override public void disableVideoTrack(long id) {}
            @Override public void restoreVideoTrackOnly(long id) {}
            @Override public void restoreVideoTrackAndSurface(long id) {}
            @Override public boolean tryRestoreVideoTrackAndSurface(long id) { return false; }
            @Override public void acquireWakeLock(long id) {}
            @Override public void releaseWakeLock(long id) {}
            @Override public void releaseAudioFocus(long id) {}
            @Override public void pauseNativePlayer(long id) {}
            @Override public void resumeNativePlayer(long id) {}
            @Override public void publishNotificationState(long id, boolean playing) {}
        }, 2_000L);
        Object player = new Object();
        var req = eligibleRequest().build();
        long s1 = smDiscard.beginPreparing(req, player, 0L);
        assertTrue(smDiscard.onForegroundServiceConfirmed(s1, true, 10L));
        assertTrue(smDiscard.onViewerStop(req, player, 20L));
        assertFalse(smDiscard.onViewerForegroundReturn(0, 10001L, "msg:-100123:42", player, true, true, true));
        assertTrue(smDiscard.hasPendingSurfaceRebind());
        smDiscard.onPlayerReleased(player);
        assertFalse("Player release must discard retained pending rebind", smDiscard.hasPendingSurfaceRebind());

        long s2 = smDiscard.beginPreparing(req, player, 100L);
        assertTrue(smDiscard.onForegroundServiceConfirmed(s2, true, 110L));
        assertTrue(smDiscard.onViewerStop(req, player, 120L));
        assertFalse(smDiscard.onViewerForegroundReturn(0, 10001L, "msg:-100123:42", player, true, true, true));
        assertTrue(smDiscard.hasPendingSurfaceRebind());
        smDiscard.onEnteredPictureInPicture();
        assertFalse("Entering PiP must discard retained pending rebind", smDiscard.hasPendingSurfaceRebind());
    }

    @Test
    public void anonymousHeartbeatFormattingIsStrictNumericAndClosedEnums() {
        String hb = BackgroundVideoPolicy.formatAnonymousHeartbeat(
                90_000L,
                2L,
                BackgroundVideoStateMachine.State.ACTIVE_PLAYING,
                4,
                91_234L,
                115_000L,
                3_600_000L,
                true,
                3,
                BackgroundVideoPolicy.TransportKind.RUST_MTPROTO
        );
        assertEquals(
                "bgvid+90000ms#2 state=ACTIVE_PLAYING event=HEARTBEAT res=4 "
                        + "pos=91234ms buf=115000ms dur=3600000ms pwr=true exo=3 transport=RUST_MTPROTO",
                hb
        );
    }

    @Test
    public void warmBindPreEligibilityEnforcesPrivacySafetyAndMuteGatesWhileAllowingPreReadyLoading() {
        // Before ExoPlayer finishes probing local/stream container tracks, hasAudioTrack is still
        // false and state may still be IDLE; pre-eligibility must allow silent warm-binding while
        // full evaluateTakeover() continues to strictly deny until tracks and readiness arrive.
        var loadingReq = eligibleRequest()
                .hasAudioTrack(false)
                .endedOrIdle(true)
                .build();
        assertTrue(BackgroundVideoPolicy.isWarmBindPreEligible(loadingReq));
        assertEquals(BackgroundVideoPolicy.DenialReason.NO_ACTIVE_NATIVE_VIDEO,
                BackgroundVideoPolicy.evaluateTakeover(loadingReq));

        var readyWithoutAudio = eligibleRequest()
                .hasAudioTrack(false)
                .endedOrIdle(false)
                .build();
        assertTrue(BackgroundVideoPolicy.isWarmBindPreEligible(readyWithoutAudio));
        assertEquals(BackgroundVideoPolicy.DenialReason.MUTED_OR_NO_AUDIO_TRACK,
                BackgroundVideoPolicy.evaluateTakeover(readyWithoutAudio));

        // Every feature, precedence, privacy, safety, mute, and ownership gate MUST still block
        // warm-binding even during initial prepare so restricted media never even binds the service.
        assertFalse(BackgroundVideoPolicy.isWarmBindPreEligible(eligibleRequest().keepVideoPlayingWhenScreenOff(false).build()));
        assertFalse(BackgroundVideoPolicy.isWarmBindPreEligible(eligibleRequest().autoPauseVideo(true).build()));
        assertFalse(BackgroundVideoPolicy.isWarmBindPreEligible(eligibleRequest()
                .transitionReason(BackgroundVideoPolicy.TransitionReason.APP_BACKGROUND).build()));
        assertFalse(BackgroundVideoPolicy.isWarmBindPreEligible(eligibleRequest().inPictureInPicture(true).build()));
        assertFalse(BackgroundVideoPolicy.isWarmBindPreEligible(eligibleRequest().inMultiWindow(true).build()));
        assertFalse(BackgroundVideoPolicy.isWarmBindPreEligible(eligibleRequest().webViewVideo(true).build()));
        assertFalse(BackgroundVideoPolicy.isWarmBindPreEligible(eligibleRequest().castActive(true).build()));
        assertFalse(BackgroundVideoPolicy.isWarmBindPreEligible(eligibleRequest().callActive(true).build()));
        assertFalse(BackgroundVideoPolicy.isWarmBindPreEligible(eligibleRequest().appLocked(true).build()));
        assertFalse(BackgroundVideoPolicy.isWarmBindPreEligible(eligibleRequest().accountHidden(true).build()));
        assertFalse(BackgroundVideoPolicy.isWarmBindPreEligible(eligibleRequest().secretChat(true).build()));
        assertFalse(BackgroundVideoPolicy.isWarmBindPreEligible(eligibleRequest().secretMedia(true).build()));
        assertFalse(BackgroundVideoPolicy.isWarmBindPreEligible(eligibleRequest().ttlSeconds(5).build()));
        assertFalse(BackgroundVideoPolicy.isWarmBindPreEligible(eligibleRequest().gif(true).build()));
        assertFalse(BackgroundVideoPolicy.isWarmBindPreEligible(eligibleRequest().inPreview(true).build()));
        assertFalse(BackgroundVideoPolicy.isWarmBindPreEligible(eligibleRequest().hasNativePlayer(false).build()));
        assertFalse(BackgroundVideoPolicy.isWarmBindPreEligible(eligibleRequest().playIntent(false).build()));
        assertFalse(BackgroundVideoPolicy.isWarmBindPreEligible(eligibleRequest().manuallyPaused(true).build()));
        assertFalse(BackgroundVideoPolicy.isWarmBindPreEligible(eligibleRequest().muted(true).build()));
        assertFalse(BackgroundVideoPolicy.isWarmBindPreEligible(eligibleRequest().account(-1).build()));
        assertFalse(BackgroundVideoPolicy.isWarmBindPreEligible(eligibleRequest().accountUserId(0L).build()));
        assertFalse(BackgroundVideoPolicy.isWarmBindPreEligible(eligibleRequest().mediaIdentity(" ").build()));
    }

    @Test
    public void repeatedScreenOffCyclesOnSameAndReenteredPlayerLeaveZeroLeakedResources() {
        RecordingActions actions = new RecordingActions();
        BackgroundVideoStateMachine sm = new BackgroundVideoStateMachine(actions, 2_000L);
        var req = eligibleRequest().build();

        // Two consecutive screen-off -> screen-on cycles on player 1, then release and re-enter
        // with player 2 on the same media identity.
        Object player1 = new Object();
        for (int cycle = 1; cycle <= 2; cycle++) {
            long base = cycle * 10_000L;
            long sid = sm.beginPreparing(req, player1, base);
            assertTrue(sid > 0L);
            assertTrue(sm.onForegroundServiceConfirmed(sid, true, base + 10L));
            assertTrue(sm.onViewerStop(req, player1, base + 20L));
            assertEquals(BackgroundVideoStateMachine.State.ACTIVE_PLAYING, sm.getState());
            assertEquals(4, sm.getActiveResourceCount());
            assertTrue(sm.onViewerForegroundReturn(0, 10001L, "msg:-100123:42", player1, true, true, true));
            assertEquals(BackgroundVideoStateMachine.State.IDLE, sm.getState());
            assertEquals(0, sm.getActiveResourceCount());
        }

        sm.onPlayerReleased(player1);

        Object player2 = new Object();
        long sid3 = sm.beginPreparing(req, player2, 30_000L);
        assertTrue(sid3 > 0L);
        assertTrue(sm.onForegroundServiceConfirmed(sid3, true, 30_010L));
        assertTrue(sm.onViewerStop(req, player2, 30_020L));
        assertEquals(BackgroundVideoStateMachine.State.ACTIVE_PLAYING, sm.getState());
        assertEquals(4, sm.getActiveResourceCount());
        assertTrue(sm.onViewerForegroundReturn(0, 10001L, "msg:-100123:42", player2, true, true, true));
        assertEquals(BackgroundVideoStateMachine.State.IDLE, sm.getState());
        assertEquals(0, sm.getActiveResourceCount());
        assertEquals(3, actions.fgsStartCount);
        assertEquals(3, actions.fgsStopCount);
        assertEquals(3, actions.wakeAcquireCount);
        assertEquals(3, actions.wakeReleaseCount);
        assertEquals(3, actions.videoTrackDisableCount);
        assertEquals(3, actions.videoTrackRestoreCount);
    }

    @Test
    public void manifestDeclaresPrivateMediaPlaybackBackgroundVideoServiceAndRejectsMutations() throws Exception {
        String ns = "http://schemas.android.com/apk/res/android";
        String serviceName = "io.github.chiyomeow.chiyogram.features.media.background.BackgroundVideoPlaybackService";

        File manifestFile = locateProjectFile("TMessagesProj/src/main/AndroidManifest.xml");
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        Document xml = factory.newDocumentBuilder().parse(manifestFile);

        // 1. Live manifest must declare private exported=false + foregroundServiceType=mediaPlayback.
        verifyBackgroundVideoServiceManifest(xml, serviceName, ns);

        // 2. Mutation self-test A: flipping exported="true" MUST be rejected.
        Document exportedMutation = factory.newDocumentBuilder().parse(manifestFile);
        Element exportedNode = findUniqueService(exportedMutation, serviceName, ns);
        exportedNode.setAttributeNS(ns, "android:exported", "true");
        boolean rejectedExported = false;
        try {
            verifyBackgroundVideoServiceManifest(exportedMutation, serviceName, ns);
        } catch (AssertionError expected) {
            rejectedExported = true;
        }
        assertTrue("Manifest guard MUST reject exported=true on BackgroundVideoPlaybackService", rejectedExported);

        // 3. Mutation self-test B: removing foregroundServiceType="mediaPlayback" MUST be rejected.
        Document typeMutation = factory.newDocumentBuilder().parse(manifestFile);
        Element typeNode = findUniqueService(typeMutation, serviceName, ns);
        typeNode.setAttributeNS(ns, "android:foregroundServiceType", "dataSync");
        boolean rejectedType = false;
        try {
            verifyBackgroundVideoServiceManifest(typeMutation, serviceName, ns);
        } catch (AssertionError expected) {
            rejectedType = true;
        }
        assertTrue("Manifest guard MUST reject wrong foregroundServiceType", rejectedType);
    }

    private static void verifyBackgroundVideoServiceManifest(Document xml, String serviceName, String ns) {
        Element node = findUniqueService(xml, serviceName, ns);
        assertEquals("BackgroundVideoPlaybackService must be exported=false",
                "false", node.getAttributeNS(ns, "exported"));
        assertEquals("BackgroundVideoPlaybackService must declare mediaPlayback FGS type",
                "mediaPlayback", node.getAttributeNS(ns, "foregroundServiceType"));
    }

    private static Element findUniqueService(Document xml, String serviceName, String ns) {
        Element app = (Element) xml.getElementsByTagName("application").item(0);
        assertNotNull("Missing <application> element in AndroidManifest.xml", app);
        NodeList services = app.getElementsByTagName("service");
        Element found = null;
        for (int i = 0; i < services.getLength(); i++) {
            Element node = (Element) services.item(i);
            if (serviceName.equals(node.getAttributeNS(ns, "name"))) {
                assertNull("Duplicate <service> declaration for " + serviceName, found);
                found = node;
            }
        }
        assertNotNull("Missing <service> declaration for " + serviceName, found);
        return found;
    }

    private static File locateProjectFile(String relativePath) {
        File direct = new File(relativePath);
        if (direct.isFile()) {
            return direct;
        }
        File fromModule = new File("..", relativePath);
        if (fromModule.isFile()) {
            return fromModule;
        }
        throw new AssertionError("Could not locate project file: " + relativePath);
    }
}
