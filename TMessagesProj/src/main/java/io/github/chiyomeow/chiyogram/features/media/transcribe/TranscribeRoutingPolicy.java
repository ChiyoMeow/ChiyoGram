package io.github.chiyomeow.chiyogram.features.media.transcribe;

/**
 * Unified privacy-first routing policy for voice/round-video transcription (initial & retry paths).
 *
 * <p>Guarantees:
 * <ol>
 *     <li>On-device transcription stays strictly on-device: when local transcription is selected
 *         and the local model requires manual download, it NEVER auto-falls back to third-party AI
 *         or Telegram cloud.</li>
 *     <li>Secret chat messages NEVER upload audio to third-party AI providers or Telegram cloud;
 *         if on-device transcription is unavailable, transcription fails locally.</li>
 *     <li>Third-party AI is only used for non-secret, non-local requests when enabled for the
 *         message's own account.</li>
 * </ol>
 */
public final class TranscribeRoutingPolicy {

    public enum Route {
        LOCAL_RUN,
        LOCAL_NEEDS_MODEL,
        SECRET_BLOCKED,
        THIRD_PARTY_AI,
        TELEGRAM_CLOUD
    }

    private TranscribeRoutingPolicy() {
    }

    public static Route resolveRoute(
            boolean isSecretChat,
            boolean useLocal,
            boolean localNeedsManualDownload,
            boolean useThirdPartyAi
    ) {
        if (useLocal) {
            return localNeedsManualDownload ? Route.LOCAL_NEEDS_MODEL : Route.LOCAL_RUN;
        }
        if (isSecretChat) {
            return Route.SECRET_BLOCKED;
        }
        if (useThirdPartyAi) {
            return Route.THIRD_PARTY_AI;
        }
        return Route.TELEGRAM_CLOUD;
    }

    public static boolean shouldOfferAiRetry(
            boolean isSecretChat,
            boolean useLocal,
            boolean useThirdPartyAi
    ) {
        return !isSecretChat && !useLocal && useThirdPartyAi;
    }

    public static boolean canShowThirdPartyTranscribeButton(
            boolean isSecretChat,
            boolean useThirdPartyAi
    ) {
        return !isSecretChat && useThirdPartyAi;
    }
}
