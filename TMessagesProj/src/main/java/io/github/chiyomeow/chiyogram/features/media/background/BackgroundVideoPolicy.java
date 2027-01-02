package io.github.chiyomeow.chiyogram.features.media.background;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Objects;

/**
 * Pure-Java eligibility, precedence, privacy-redaction, and anonymous diagnostic logging policy
 * for Phase 6D screen-off video playback.
 *
 * <p>Enforces the agreed v1 product rules:
 * <ul>
 *   <li>Explicit {@code AutoPauseVideo=true} always takes precedence over screen-off playback.</li>
 *   <li>Screen-off only (Scheme A): normal foreground-to-background app switches preserve stock
 *       Telegram pause behavior while PiP and multi-window keep their native handling.</li>
 *   <li>Strictly blocks muted/silent videos, GIFs, editor previews, WebView embeds, Cast sessions,
 *       active calls, secret chats, view-once/TTL media, hidden accounts, app-locked state, and
 *       unidentified sources.</li>
 *   <li>Media notifications and sessions always use generic redacted text from first publication
 *       with no chat title, caption, file path, or thumbnail exposure.</li>
 * </ul>
 */
public final class BackgroundVideoPolicy {

    public static final String DEFAULT_REDACTED_TITLE = "ChiyoGram";
    public static final String DEFAULT_REDACTED_PLAYING_SUBTITLE = "Playing video";
    public static final String DEFAULT_REDACTED_PAUSED_SUBTITLE = "Video paused";

    public enum TransitionReason {
        SCREEN_OFF,
        APP_BACKGROUND
    }

    public enum DenialReason {
        ALLOWED,
        FEATURE_DISABLED,
        AUTO_PAUSE_VIDEO_ENABLED,
        NOT_SCREEN_OFF,
        IN_PICTURE_IN_PICTURE,
        IN_MULTI_WINDOW,
        WEBVIEW_VIDEO,
        NO_ACTIVE_NATIVE_VIDEO,
        MUTED_OR_NO_AUDIO_TRACK,
        GIF_OR_PREVIEW,
        CAST_ACTIVE,
        SECRET_OR_EPHEMERAL_MEDIA,
        HIDDEN_ACCOUNT_OR_APP_LOCKED,
        CALL_ACTIVE,
        UNIDENTIFIED_SOURCE
    }

    public static final class EligibilityRequest {
        public final boolean keepVideoPlayingWhenScreenOff;
        public final boolean autoPauseVideo;
        @NonNull
        public final TransitionReason transitionReason;
        public final boolean inPictureInPicture;
        public final boolean inMultiWindow;
        public final boolean webViewVideo;
        public final boolean hasNativePlayer;
        public final boolean playIntent;
        public final boolean manuallyPaused;
        public final boolean endedOrIdle;
        public final boolean muted;
        public final boolean hasAudioTrack;
        public final boolean gif;
        public final boolean inPreview;
        public final boolean castActive;
        public final boolean secretChat;
        public final boolean secretMedia;
        public final int ttlSeconds;
        public final boolean accountHidden;
        public final boolean appLocked;
        public final boolean callActive;
        public final int account;
        public final long accountUserId;
        @Nullable
        public final String mediaIdentity;

        private EligibilityRequest(Builder b) {
            this.keepVideoPlayingWhenScreenOff = b.keepVideoPlayingWhenScreenOff;
            this.autoPauseVideo = b.autoPauseVideo;
            this.transitionReason = Objects.requireNonNull(b.transitionReason, "transitionReason");
            this.inPictureInPicture = b.inPictureInPicture;
            this.inMultiWindow = b.inMultiWindow;
            this.webViewVideo = b.webViewVideo;
            this.hasNativePlayer = b.hasNativePlayer;
            this.playIntent = b.playIntent;
            this.manuallyPaused = b.manuallyPaused;
            this.endedOrIdle = b.endedOrIdle;
            this.muted = b.muted;
            this.hasAudioTrack = b.hasAudioTrack;
            this.gif = b.gif;
            this.inPreview = b.inPreview;
            this.castActive = b.castActive;
            this.secretChat = b.secretChat;
            this.secretMedia = b.secretMedia;
            this.ttlSeconds = b.ttlSeconds;
            this.accountHidden = b.accountHidden;
            this.appLocked = b.appLocked;
            this.callActive = b.callActive;
            this.account = b.account;
            this.accountUserId = b.accountUserId;
            this.mediaIdentity = b.mediaIdentity;
        }

        @NonNull
        public static Builder builder() {
            return new Builder();
        }

        public static final class Builder {
            private boolean keepVideoPlayingWhenScreenOff = true;
            private boolean autoPauseVideo = false;
            private TransitionReason transitionReason = TransitionReason.SCREEN_OFF;
            private boolean inPictureInPicture = false;
            private boolean inMultiWindow = false;
            private boolean webViewVideo = false;
            private boolean hasNativePlayer = false;
            private boolean playIntent = false;
            private boolean manuallyPaused = false;
            private boolean endedOrIdle = false;
            private boolean muted = false;
            private boolean hasAudioTrack = false;
            private boolean gif = false;
            private boolean inPreview = false;
            private boolean castActive = false;
            private boolean secretChat = false;
            private boolean secretMedia = false;
            private int ttlSeconds = 0;
            private boolean accountHidden = false;
            private boolean appLocked = false;
            private boolean callActive = false;
            private int account = -1;
            private long accountUserId = 0L;
            @Nullable
            private String mediaIdentity = null;

            public Builder keepVideoPlayingWhenScreenOff(boolean v) { this.keepVideoPlayingWhenScreenOff = v; return this; }
            public Builder autoPauseVideo(boolean v) { this.autoPauseVideo = v; return this; }
            public Builder transitionReason(@NonNull TransitionReason v) { this.transitionReason = v; return this; }
            public Builder inPictureInPicture(boolean v) { this.inPictureInPicture = v; return this; }
            public Builder inMultiWindow(boolean v) { this.inMultiWindow = v; return this; }
            public Builder webViewVideo(boolean v) { this.webViewVideo = v; return this; }
            public Builder hasNativePlayer(boolean v) { this.hasNativePlayer = v; return this; }
            public Builder playIntent(boolean v) { this.playIntent = v; return this; }
            public Builder manuallyPaused(boolean v) { this.manuallyPaused = v; return this; }
            public Builder endedOrIdle(boolean v) { this.endedOrIdle = v; return this; }
            public Builder muted(boolean v) { this.muted = v; return this; }
            public Builder hasAudioTrack(boolean v) { this.hasAudioTrack = v; return this; }
            public Builder gif(boolean v) { this.gif = v; return this; }
            public Builder inPreview(boolean v) { this.inPreview = v; return this; }
            public Builder castActive(boolean v) { this.castActive = v; return this; }
            public Builder secretChat(boolean v) { this.secretChat = v; return this; }
            public Builder secretMedia(boolean v) { this.secretMedia = v; return this; }
            public Builder ttlSeconds(int v) { this.ttlSeconds = v; return this; }
            public Builder accountHidden(boolean v) { this.accountHidden = v; return this; }
            public Builder appLocked(boolean v) { this.appLocked = v; return this; }
            public Builder callActive(boolean v) { this.callActive = v; return this; }
            public Builder account(int v) { this.account = v; return this; }
            public Builder accountUserId(long v) { this.accountUserId = v; return this; }
            public Builder mediaIdentity(@Nullable String v) { this.mediaIdentity = v; return this; }

            @NonNull
            public EligibilityRequest build() {
                return new EligibilityRequest(this);
            }
        }
    }

    /**
     * Always-redacted notification and MediaSession metadata produced from the very first
     * publication so lockscreen cards never expose chat names, captions, file paths, or thumbnails.
     */
    public static final class RedactedMetadata {
        @NonNull
        public final String title;
        @NonNull
        public final String subtitle;
        public final boolean allowArtwork;
        public final boolean lockscreenPrivateVisibility;

        private RedactedMetadata(@NonNull String title, @NonNull String subtitle) {
            this.title = title;
            this.subtitle = subtitle;
            this.allowArtwork = false;
            this.lockscreenPrivateVisibility = true;
        }
    }

    private BackgroundVideoPolicy() {
    }

    @NonNull
    public static DenialReason evaluateTakeover(@NonNull EligibilityRequest req) {
        Objects.requireNonNull(req, "req");
        if (req.inPictureInPicture) {
            return DenialReason.IN_PICTURE_IN_PICTURE;
        }
        if (req.inMultiWindow) {
            return DenialReason.IN_MULTI_WINDOW;
        }
        if (req.autoPauseVideo) {
            return DenialReason.AUTO_PAUSE_VIDEO_ENABLED;
        }
        if (!req.keepVideoPlayingWhenScreenOff) {
            return DenialReason.FEATURE_DISABLED;
        }
        if (req.transitionReason != TransitionReason.SCREEN_OFF) {
            return DenialReason.NOT_SCREEN_OFF;
        }
        if (req.webViewVideo) {
            return DenialReason.WEBVIEW_VIDEO;
        }
        if (req.castActive) {
            return DenialReason.CAST_ACTIVE;
        }
        if (req.callActive) {
            return DenialReason.CALL_ACTIVE;
        }
        if (req.appLocked || req.accountHidden) {
            return DenialReason.HIDDEN_ACCOUNT_OR_APP_LOCKED;
        }
        if (req.secretChat || req.secretMedia || req.ttlSeconds > 0) {
            return DenialReason.SECRET_OR_EPHEMERAL_MEDIA;
        }
        if (req.gif || req.inPreview) {
            return DenialReason.GIF_OR_PREVIEW;
        }
        if (!req.hasNativePlayer || !req.playIntent || req.manuallyPaused || req.endedOrIdle) {
            return DenialReason.NO_ACTIVE_NATIVE_VIDEO;
        }
        if (req.muted || !req.hasAudioTrack) {
            return DenialReason.MUTED_OR_NO_AUDIO_TRACK;
        }
        if (req.account < 0 || req.accountUserId <= 0L
                || req.mediaIdentity == null || req.mediaIdentity.trim().isEmpty()) {
            return DenialReason.UNIDENTIFIED_SOURCE;
        }
        return DenialReason.ALLOWED;
    }

    public static boolean isTakeoverEligible(@NonNull EligibilityRequest req) {
        return evaluateTakeover(req) == DenialReason.ALLOWED;
    }

    /**
     * Pre-readiness gate used to start silent local service warm-binding while an eligible native
     * video is still preparing (before ExoPlayer finishes probing container tracks). Enforces every
     * feature, precedence, privacy, safety, mute, and ownership gate — relaxing ONLY
     * {@code endedOrIdle} and {@code hasAudioTrack} until tracks/readiness arrive. Actual takeover
     * in {@link #evaluateTakeover} always requires full readiness and a detected audio track.
     */
    public static boolean isWarmBindPreEligible(@NonNull EligibilityRequest req) {
        Objects.requireNonNull(req, "req");
        if (req.inPictureInPicture
                || req.inMultiWindow
                || req.autoPauseVideo
                || !req.keepVideoPlayingWhenScreenOff
                || req.transitionReason != TransitionReason.SCREEN_OFF
                || req.webViewVideo
                || req.castActive
                || req.callActive
                || req.appLocked
                || req.accountHidden
                || req.secretChat
                || req.secretMedia
                || req.ttlSeconds > 0
                || req.gif
                || req.inPreview) {
            return false;
        }
        if (!req.hasNativePlayer || !req.playIntent || req.manuallyPaused || req.muted) {
            return false;
        }
        return req.account >= 0
                && req.accountUserId > 0L
                && req.mediaIdentity != null
                && !req.mediaIdentity.trim().isEmpty();
    }

    @NonNull
    public static RedactedMetadata buildRedactedMetadata(
            boolean playing,
            @Nullable String localizedAppName,
            @Nullable String localizedPlayingSubtitle,
            @Nullable String localizedPausedSubtitle
    ) {
        String title = (localizedAppName != null && !localizedAppName.trim().isEmpty())
                ? localizedAppName.trim()
                : DEFAULT_REDACTED_TITLE;
        String fallbackSub = playing ? DEFAULT_REDACTED_PLAYING_SUBTITLE : DEFAULT_REDACTED_PAUSED_SUBTITLE;
        String candidateSub = playing ? localizedPlayingSubtitle : localizedPausedSubtitle;
        String subtitle = (candidateSub != null && !candidateSub.trim().isEmpty())
                ? candidateSub.trim()
                : fallbackSub;
        return new RedactedMetadata(title, subtitle);
    }

    /**
     * Closed network transport label for anonymous 6D.0b streaming telemetry.
     */
    public enum TransportKind {
        TGNET,
        RUST_MTPROTO
    }

    /**
     * Closed set of diagnostic event names permitted in anonymous playback telemetry logs so raw
     * exception text, URLs, dialog titles, or file paths can never enter log lines.
     */
    public enum DiagnosticEvent {
        PREPARE_STARTED,
        PREPARE_DENIED,
        FGS_CONFIRMED,
        FGS_DUPLICATE_CONFIRM,
        FGS_STALE_CONFIRM,
        FGS_FAILED,
        PREPARE_TIMEOUT,
        TAKEOVER_COMMITTED,
        TAKEOVER_ABORTED_AT_STOP,
        PAUSE_REQUESTED,
        RESUME_REQUESTED,
        FOREGROUND_RESTORED,
        TERMINATED,
        CLEANUP_RETRIED,
        HEARTBEAT
    }

    /**
     * Formats an anonymous diagnostic log line containing ONLY relative timestamp, anonymous
     * session sequence number, closed state enum, closed event enum, and active resource count —
     * never account IDs, user IDs, dialog IDs, media URLs, titles, or file paths.
     */
    @NonNull
    public static String formatAnonymousDiagnostic(
            long relativeElapsedMs,
            long sessionId,
            @NonNull BackgroundVideoStateMachine.State state,
            @NonNull DiagnosticEvent event,
            int activeResourceCount
    ) {
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(event, "event");
        long clampedMs = Math.max(0L, relativeElapsedMs);
        long clampedSession = Math.max(0L, sessionId);
        int clampedRes = Math.max(0, activeResourceCount);
        return "bgvid+" + clampedMs + "ms#" + clampedSession
                + " state=" + state.name()
                + " event=" + event.name()
                + " res=" + clampedRes;
    }

    /**
     * Formats an anonymous periodic streaming heartbeat with strictly numeric playback metrics and
     * closed enums — zero account IDs, chat names, titles, captions, or paths.
     */
    @NonNull
    public static String formatAnonymousHeartbeat(
            long relativeElapsedMs,
            long sessionId,
            @NonNull BackgroundVideoStateMachine.State state,
            int activeResourceCount,
            long positionMs,
            long bufferedPositionMs,
            long durationMs,
            boolean playWhenReady,
            int exoPlaybackState,
            @NonNull TransportKind transport
    ) {
        Objects.requireNonNull(transport, "transport");
        return formatAnonymousDiagnostic(
                relativeElapsedMs, sessionId, state, DiagnosticEvent.HEARTBEAT, activeResourceCount)
                + " pos=" + Math.max(0L, positionMs) + "ms"
                + " buf=" + Math.max(0L, bufferedPositionMs) + "ms"
                + " dur=" + durationMs + "ms"
                + " pwr=" + playWhenReady
                + " exo=" + exoPlaybackState
                + " transport=" + transport.name();
    }
}
