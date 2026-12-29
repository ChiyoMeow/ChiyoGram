package io.github.chiyomeow.chiyogram.features.llm;

/**
 * Narrow, strictly read-only credential facade allowing {@code features.media.transcribe} to
 * reuse the user's configured Google AI Studio (Gemini) API key as a fallback when no dedicated
 * transcription Gemini key is set, without ever permitting reverse writes into {@link LlmConfig}.
 */
public final class GeminiCredentialSource {

    private GeminiCredentialSource() {
    }

    /**
     * Returns the first configured Google AI Studio API key from {@link LlmConfig}, or an empty
     * string if none is configured.
     */
    public static String getFallbackGeminiApiKey() {
        String key = LlmConfig.getFirstApiKey(LlmPresetRegistry.GOOGLE_AI_STUDIO);
        return key != null ? key.trim() : "";
    }
}
