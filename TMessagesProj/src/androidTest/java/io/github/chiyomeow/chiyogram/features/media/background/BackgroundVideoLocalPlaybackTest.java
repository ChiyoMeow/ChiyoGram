package io.github.chiyomeow.chiyogram.features.media.background;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import androidx.media3.common.Player;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.telegram.messenger.FileLoader;
import org.telegram.ui.Components.VideoPlayer;

import java.io.File;
import java.nio.ByteBuffer;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * On-device Media3 {@link VideoPlayer} + {@link BackgroundVideoCoordinator} +
 * {@link BackgroundVideoPlaybackService} instrumentation suite verifying screen-off playback for
 * already-downloaded local MP4 files across repeated screen-off cycles and viewer exit/re-entry.
 */
@RunWith(AndroidJUnit4.class)
public class BackgroundVideoLocalPlaybackTest {

    private static final String TAG = "ChiyoBgVideoTest";
    private static final int TEST_ACCOUNT = 0;
    private static final long TEST_USER_ID = 123456789L;
    private static final String TEST_MEDIA_ID = "msg:1001:42";

    private static final class PlayerBridge implements BackgroundVideoCoordinator.ViewerBridge {
        final VideoPlayer player;

        PlayerBridge(VideoPlayer player) {
            this.player = player;
        }

        @Override
        public void disableVideoTrackForBackground() {
            player.disableVideoTrackForBackground();
        }

        @Override
        public void restoreVideoTrackOnly() {
            player.restoreVideoTrackOnly();
        }

        @Override
        public boolean restoreVideoTrackAndRebindSurface() {
            player.restoreVideoTrackOnly();
            return true;
        }

        @Override
        public void pauseNativePlayer() {
            player.pause();
        }

        @Override
        public void resumeNativePlayer() {
            player.play();
        }

        @Override
        public void setDuckVolume(float volume) {
            player.setVolume(volume);
        }

        @Override
        public long getPlaybackPositionMs() {
            return player.getCurrentPosition();
        }

        @Override
        public long getBufferedPositionMs() {
            return player.getBufferedPosition();
        }

        @Override
        public long getDurationMs() {
            return player.getDuration();
        }

        @Override
        public boolean isPlayWhenReady() {
            return player.getPlayWhenReady();
        }

        @Override
        public int getExoPlaybackState() {
            return player.getPlaybackState();
        }

        @Override
        public void requestForegroundRestoreIfUnlocked() {
        }
    }

    @Test
    public void localDownloadedMp4SurvivesRepeatedScreenOffAndViewerReentry() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        File mp4 = new File(context.getCacheDir(), "bgvid_local_test.mp4");
        if (mp4.exists()) {
            //noinspection ResultOfMethodCallIgnored
            mp4.delete();
        }
        generateAudioVideoMp4(mp4, 6);
        assertTrue("Generated local test MP4 must exist and be non-empty", mp4.exists() && mp4.length() > 1024);

        Handler main = new Handler(Looper.getMainLooper());
        BackgroundVideoCoordinator coordinator = BackgroundVideoCoordinator.getInstance();
        AtomicReference<VideoPlayer> player1Ref = new AtomicReference<>();
        AtomicReference<VideoPlayer> player2Ref = new AtomicReference<>();

        try {
            // --- Session 1: Open local downloaded MP4 ---
            CountDownLatch ready1 = new CountDownLatch(1);
            AtomicBoolean hasAudioAtReady1 = new AtomicBoolean(false);
            AtomicBoolean isPlayingAtReady1 = new AtomicBoolean(false);
            AtomicBoolean isMutedAtReady1 = new AtomicBoolean(true);

            runOnMainSync(main, () -> {
                VideoPlayer p1 = new VideoPlayer(false, false);
                player1Ref.set(p1);
                p1.setDelegate(new VideoPlayer.VideoPlayerDelegate() {
                    @Override
                    public void onStateChanged(boolean playWhenReady, int playbackState) {
                        if (playWhenReady && playbackState == Player.STATE_READY) {
                            hasAudioAtReady1.set(p1.hasAudioTrack());
                            isPlayingAtReady1.set(p1.isPlaying());
                            isMutedAtReady1.set(p1.isMuted());
                            coordinator.warmBindIfEligible(buildReq(p1, BackgroundVideoPolicy.TransitionReason.SCREEN_OFF));
                            ready1.countDown();
                        }
                    }

                    @Override
                    public void onError(VideoPlayer player, Exception e) {
                        Log.e(TAG, "player1 error", e);
                    }

                    @Override
                    public void onVideoSizeChanged(int width, int height, int unappliedRotationDegrees, float pixelWidthHeightRatio) {
                    }

                    @Override
                    public void onRenderedFirstFrame() {
                    }
                });
                p1.preparePlayer(Uri.fromFile(mp4), "other", FileLoader.PRIORITY_HIGH, 0);
                p1.setPlayWhenReady(true);
                coordinator.warmBindWhilePreparingIfEligible(
                        buildReq(p1, BackgroundVideoPolicy.TransitionReason.SCREEN_OFF));
            });

            assertTrue("Session 1 local MP4 did not reach STATE_READY", ready1.await(10, TimeUnit.SECONDS));
            assertTrue("Local MP4 must report audio track at STATE_READY", hasAudioAtReady1.get());
            assertTrue("Local MP4 must report isPlaying at STATE_READY", isPlayingAtReady1.get());
            assertTrue("Local MP4 must not be muted at STATE_READY", !isMutedAtReady1.get());

            // Wait briefly for warm bind service connection to attach.
            Thread.sleep(400);

            // Screen-off #1
            PlayerBridge bridge1 = new PlayerBridge(player1Ref.get());
            AtomicBoolean keep1 = new AtomicBoolean(false);
            runOnMainSync(main, () -> {
                VideoPlayer p1 = player1Ref.get();
                BackgroundVideoPolicy.EligibilityRequest req = buildReq(p1, BackgroundVideoPolicy.TransitionReason.SCREEN_OFF);
                coordinator.onViewerPause(req, p1, bridge1);
                keep1.set(coordinator.onViewerStop(req, p1, bridge1));
            });
            assertTrue("Session 1 screen-off must keep playing (state=" + coordinator.getState() + ")", keep1.get());
            assertEquals(BackgroundVideoStateMachine.State.ACTIVE_PLAYING, coordinator.getState());

            long posBefore = getPosSync(main, player1Ref.get());
            Thread.sleep(1000);
            long posAfter = getPosSync(main, player1Ref.get());
            Log.i(TAG, "Session 1 local MP4 bg advance: before=" + posBefore + " after=" + posAfter);
            assertTrue("Local MP4 audio must keep advancing while video track disabled: before="
                    + posBefore + " after=" + posAfter, posAfter > posBefore + 200);

            // Screen-on #1 (foreground return while viewer remains open)
            AtomicBoolean restored1 = new AtomicBoolean(false);
            runOnMainSync(main, () -> {
                VideoPlayer p1 = player1Ref.get();
                restored1.set(coordinator.onViewerForegroundReturn(
                        TEST_ACCOUNT, TEST_USER_ID, TEST_MEDIA_ID, p1, true, true, true, bridge1));
            });
            assertTrue("Session 1 foreground return must succeed", restored1.get());

            // Give Android time to process stopSelf() from foreground return; warm bind must stay alive.
            Thread.sleep(500);

            // Screen-off #2 on SAME open viewer without exiting!
            AtomicBoolean keep1SecondOff = new AtomicBoolean(false);
            runOnMainSync(main, () -> {
                VideoPlayer p1 = player1Ref.get();
                BackgroundVideoPolicy.EligibilityRequest req = buildReq(p1, BackgroundVideoPolicy.TransitionReason.SCREEN_OFF);
                coordinator.onViewerPause(req, p1, bridge1);
                keep1SecondOff.set(coordinator.onViewerStop(req, p1, bridge1));
            });
            Log.i(TAG, "Session 1 second screen-off without exit: keep=" + keep1SecondOff.get()
                    + " state=" + coordinator.getState());
            assertTrue("Repeated screen-off after screen-on must keep playing!", keep1SecondOff.get());
            long posBefore2 = getPosSync(main, player1Ref.get());
            Thread.sleep(800);
            long posAfter2 = getPosSync(main, player1Ref.get());
            assertTrue("Repeated screen-off must keep advancing local MP4 audio: before="
                    + posBefore2 + " after=" + posAfter2, posAfter2 > posBefore2 + 150);

            // Exit viewer: release player1
            runOnMainSync(main, () -> {
                VideoPlayer p1 = player1Ref.get();
                if (p1 != null) {
                    coordinator.onPlayerReleased(p1);
                    p1.releasePlayer(true);
                    player1Ref.set(null);
                }
            });
            Thread.sleep(500);

            // --- Session 2: Re-enter same downloaded local MP4 (with saved-position seek!) ---
            CountDownLatch ready2 = new CountDownLatch(1);
            AtomicBoolean soughtOnce = new AtomicBoolean(false);
            runOnMainSync(main, () -> {
                VideoPlayer p2 = new VideoPlayer(false, false);
                player2Ref.set(p2);
                p2.setDelegate(new VideoPlayer.VideoPlayerDelegate() {
                    @Override
                    public void onStateChanged(boolean playWhenReady, int playbackState) {
                        if (playWhenReady && playbackState == Player.STATE_READY) {
                            if (soughtOnce.compareAndSet(false, true)) {
                                p2.seekTo(1500);
                            }
                            coordinator.warmBindIfEligible(buildReq(p2, BackgroundVideoPolicy.TransitionReason.SCREEN_OFF));
                            ready2.countDown();
                        }
                    }

                    @Override
                    public void onError(VideoPlayer player, Exception e) {
                        Log.e(TAG, "player2 error", e);
                    }

                    @Override
                    public void onVideoSizeChanged(int width, int height, int unappliedRotationDegrees, float pixelWidthHeightRatio) {
                    }

                    @Override
                    public void onRenderedFirstFrame() {
                    }

                    @Override
                    public void onTracksChanged() {
                        if (p2.isPlaying() && p2.getPlaybackState() == Player.STATE_READY) {
                            coordinator.warmBindIfEligible(buildReq(p2, BackgroundVideoPolicy.TransitionReason.SCREEN_OFF));
                        }
                    }
                });
                p2.preparePlayer(Uri.fromFile(mp4), "other", FileLoader.PRIORITY_HIGH, 0);
                p2.setPlayWhenReady(true);
                coordinator.warmBindWhilePreparingIfEligible(
                        buildReq(p2, BackgroundVideoPolicy.TransitionReason.SCREEN_OFF));
            });

            assertTrue("Session 2 local MP4 did not reach STATE_READY", ready2.await(10, TimeUnit.SECONDS));
            Thread.sleep(400);

            // Simulate Android 14-16 device where onPause() still sees interactive=true (APP_BACKGROUND)
            // and onStop() sees interactive=false (SCREEN_OFF): warm service MUST survive onPause()!
            PlayerBridge bridge2 = new PlayerBridge(player2Ref.get());
            AtomicBoolean keep2InteractivePause = new AtomicBoolean(false);
            runOnMainSync(main, () -> {
                VideoPlayer p2 = player2Ref.get();
                BackgroundVideoPolicy.EligibilityRequest pauseReq =
                        buildReq(p2, BackgroundVideoPolicy.TransitionReason.APP_BACKGROUND);
                coordinator.onViewerPause(pauseReq, p2, bridge2);
            });
            Thread.sleep(100);
            runOnMainSync(main, () -> {
                VideoPlayer p2 = player2Ref.get();
                BackgroundVideoPolicy.EligibilityRequest stopReq =
                        buildReq(p2, BackgroundVideoPolicy.TransitionReason.SCREEN_OFF);
                keep2InteractivePause.set(coordinator.onViewerStop(stopReq, p2, bridge2));
            });
            Log.i(TAG, "Session 2 interactive-at-onPause -> screenOff-at-onStop: keep="
                    + keep2InteractivePause.get() + " state=" + coordinator.getState());
            assertTrue("Re-entered downloaded MP4 must survive interactive-at-onPause -> screenOff-at-onStop!",
                    keep2InteractivePause.get());
            long posBefore3 = getPosSync(main, player2Ref.get());
            Thread.sleep(800);
            long posAfter3 = getPosSync(main, player2Ref.get());
            assertTrue("Re-entered downloaded MP4 audio must keep advancing in background: before="
                    + posBefore3 + " after=" + posAfter3, posAfter3 > posBefore3 + 150);

            // Return to foreground, then simulate real APP_BACKGROUND (Home press on bright screen):
            // Scheme A must pause (keep=false) and cleanly release/unbind.
            AtomicBoolean restored2 = new AtomicBoolean(false);
            AtomicBoolean keepHome = new AtomicBoolean(true);
            runOnMainSync(main, () -> {
                VideoPlayer p2 = player2Ref.get();
                restored2.set(coordinator.onViewerForegroundReturn(
                        TEST_ACCOUNT, TEST_USER_ID, TEST_MEDIA_ID, p2, true, true, true, bridge2));
                BackgroundVideoPolicy.EligibilityRequest bgReq =
                        buildReq(p2, BackgroundVideoPolicy.TransitionReason.APP_BACKGROUND);
                coordinator.onViewerPause(bgReq, p2, bridge2);
                keepHome.set(coordinator.onViewerStop(bgReq, p2, bridge2));
            });
            assertTrue("Session 2 foreground return must succeed", restored2.get());
            assertTrue("Scheme A bright-screen Home/APP_BACKGROUND must NOT keep playing", !keepHome.get());
            assertEquals(BackgroundVideoStateMachine.State.IDLE, coordinator.getState());
            assertEquals(0, coordinator.getActiveResourceCount());
        } finally {
            runOnMainSync(main, () -> {
                VideoPlayer p1 = player1Ref.get();
                if (p1 != null) {
                    coordinator.onPlayerReleased(p1);
                    p1.releasePlayer(true);
                }
                VideoPlayer p2 = player2Ref.get();
                if (p2 != null) {
                    coordinator.onPlayerReleased(p2);
                    p2.releasePlayer(true);
                }
                coordinator.unbindWarmServiceIfIdle();
            });
            if (mp4.exists()) {
                //noinspection ResultOfMethodCallIgnored
                mp4.delete();
            }
        }
    }

    private static BackgroundVideoPolicy.EligibilityRequest buildReq(
            VideoPlayer player,
            BackgroundVideoPolicy.TransitionReason reason
    ) {
        return BackgroundVideoPolicy.EligibilityRequest.builder()
                .keepVideoPlayingWhenScreenOff(true)
                .autoPauseVideo(false)
                .transitionReason(reason)
                .inPictureInPicture(false)
                .inMultiWindow(false)
                .webViewVideo(false)
                .hasNativePlayer(player != null)
                .playIntent(player != null && player.isPlaying())
                .manuallyPaused(false)
                .endedOrIdle(player == null || player.isPlaybackEndedOrIdle())
                .muted(player != null && player.isMuted())
                .hasAudioTrack(player != null && player.hasAudioTrack())
                .gif(false)
                .inPreview(false)
                .castActive(false)
                .secretChat(false)
                .secretMedia(false)
                .ttlSeconds(0)
                .accountHidden(false)
                .appLocked(false)
                .callActive(false)
                .account(TEST_ACCOUNT)
                .accountUserId(TEST_USER_ID)
                .mediaIdentity(TEST_MEDIA_ID)
                .build();
    }

    private static long getPosSync(Handler main, VideoPlayer player) throws Exception {
        AtomicReference<Long> ref = new AtomicReference<>(0L);
        runOnMainSync(main, () -> ref.set(player.getCurrentPosition()));
        return ref.get();
    }

    private static void runOnMainSync(Handler main, Runnable r) throws Exception {
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<Throwable> err = new AtomicReference<>();
        main.post(() -> {
            try {
                r.run();
            } catch (Throwable t) {
                err.set(t);
            } finally {
                latch.countDown();
            }
        });
        assertTrue("Main-thread action timed out", latch.await(10, TimeUnit.SECONDS));
        if (err.get() != null) {
            throw new AssertionError("Main-thread action failed", err.get());
        }
    }

    /**
     * Generates a minimal valid MP4 containing an AAC audio track using Android's MediaCodec +
     * MediaMuxer so Media3 ExoPlayer exercises real local progressive file playback.
     */
    private static void generateAudioVideoMp4(File outFile, int durationSeconds) throws Exception {
        final int sampleRate = 44100;
        final int channelCount = 1;
        final int bitRate = 64000;

        MediaFormat audioFormat = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channelCount);
        audioFormat.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        audioFormat.setInteger(MediaFormat.KEY_BIT_RATE, bitRate);
        audioFormat.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);

        MediaCodec encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
        MediaMuxer muxer = new MediaMuxer(outFile.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        boolean muxerStarted = false;
        try {
            encoder.configure(audioFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            encoder.start();

            int trackIndex = -1;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            int totalSamples = sampleRate * durationSeconds;
            int samplesWritten = 0;
            final int samplesPerFrame = 1024;
            byte[] pcm = new byte[samplesPerFrame * 2];
            boolean inputDone = false;
            boolean outputDone = false;

            while (!outputDone) {
                if (!inputDone) {
                    int inIdx = encoder.dequeueInputBuffer(10_000);
                    if (inIdx >= 0) {
                        ByteBuffer inBuf = encoder.getInputBuffer(inIdx);
                        assertNotNull(inBuf);
                        inBuf.clear();
                        if (samplesWritten >= totalSamples) {
                            encoder.queueInputBuffer(inIdx, 0, 0,
                                    (samplesWritten * 1_000_000L) / sampleRate,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            for (int i = 0; i < samplesPerFrame; i++) {
                                double t = (samplesWritten + i) / (double) sampleRate;
                                short s = (short) (Math.sin(2.0 * Math.PI * 440.0 * t) * 4000.0);
                                pcm[i * 2] = (byte) (s & 0xff);
                                pcm[i * 2 + 1] = (byte) ((s >> 8) & 0xff);
                            }
                            inBuf.put(pcm);
                            long ptsUs = (samplesWritten * 1_000_000L) / sampleRate;
                            encoder.queueInputBuffer(inIdx, 0, pcm.length, ptsUs, 0);
                            samplesWritten += samplesPerFrame;
                        }
                    }
                }

                int outIdx = encoder.dequeueOutputBuffer(info, 10_000);
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    trackIndex = muxer.addTrack(encoder.getOutputFormat());
                    muxer.start();
                    muxerStarted = true;
                } else if (outIdx >= 0) {
                    ByteBuffer outBuf = encoder.getOutputBuffer(outIdx);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                        info.size = 0;
                    }
                    if (info.size > 0 && muxerStarted) {
                        assertNotNull(outBuf);
                        outBuf.position(info.offset);
                        outBuf.limit(info.offset + info.size);
                        muxer.writeSampleData(trackIndex, outBuf, info);
                    }
                    encoder.releaseOutputBuffer(outIdx, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputDone = true;
                    }
                }
            }
        } finally {
            try {
                encoder.stop();
            } catch (Throwable ignore) {
            }
            try {
                encoder.release();
            } catch (Throwable ignore) {
            }
            if (muxerStarted) {
                try {
                    muxer.stop();
                } catch (Throwable ignore) {
                }
            }
            try {
                muxer.release();
            } catch (Throwable ignore) {
            }
        }
    }
}
