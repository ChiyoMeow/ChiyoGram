package io.github.chiyomeow.chiyogram.features.media.transcribe;

/**
 * Immutable atomic snapshot of all configuration fields required to execute a single third-party
 * voice transcription request without mid-flight config drift or URL/credential mismatch.
 */
public final class TranscribeRequestConfig {

    private final int configuredProvider;
    private final int effectiveProvider;
    private final String cfAccountId;
    private final String cfApiToken;
    private final String geminiApiKey;
    private final String geminiModel;
    private final String geminiPrompt;
    private final String openAiApiBase;
    private final String openAiModel;
    private final String openAiApiKey;
    private final String openAiPrompt;
    private final boolean invalidCustomBaseUrl;
    private final long configEpoch;

    public TranscribeRequestConfig(
            int effectiveProvider,
            String cfAccountId,
            String cfApiToken,
            String geminiApiKey,
            String geminiModel,
            String geminiPrompt,
            String openAiApiBase,
            String openAiModel,
            String openAiApiKey,
            String openAiPrompt,
            boolean invalidCustomBaseUrl
    ) {
        this(
                effectiveProvider,
                effectiveProvider,
                cfAccountId,
                cfApiToken,
                geminiApiKey,
                geminiModel,
                geminiPrompt,
                openAiApiBase,
                openAiModel,
                openAiApiKey,
                openAiPrompt,
                invalidCustomBaseUrl,
                TranscribeConfig.getConfigEpoch()
        );
    }

    public TranscribeRequestConfig(
            int configuredProvider,
            int effectiveProvider,
            String cfAccountId,
            String cfApiToken,
            String geminiApiKey,
            String geminiModel,
            String geminiPrompt,
            String openAiApiBase,
            String openAiModel,
            String openAiApiKey,
            String openAiPrompt,
            boolean invalidCustomBaseUrl,
            long configEpoch
    ) {
        this.configuredProvider = configuredProvider;
        this.effectiveProvider = effectiveProvider;
        this.cfAccountId = nonNull(cfAccountId);
        this.cfApiToken = nonNull(cfApiToken);
        this.geminiApiKey = nonNull(geminiApiKey);
        this.geminiModel = nonNull(geminiModel);
        this.geminiPrompt = nonNull(geminiPrompt);
        this.openAiApiBase = nonNull(openAiApiBase);
        this.openAiModel = nonNull(openAiModel);
        this.openAiApiKey = nonNull(openAiApiKey);
        this.openAiPrompt = nonNull(openAiPrompt);
        this.invalidCustomBaseUrl = invalidCustomBaseUrl;
        this.configEpoch = configEpoch;
    }

    public int getConfiguredProvider() {
        return configuredProvider;
    }

    public int getEffectiveProvider() {
        return effectiveProvider;
    }

    public boolean isThirdPartyAllowed() {
        return configuredProvider != TranscribeConfig.TRANSCRIBE_PREMIUM
                && effectiveProvider != TranscribeConfig.TRANSCRIBE_PREMIUM;
    }

    public String getCfAccountId() {
        return cfAccountId;
    }

    public String getCfApiToken() {
        return cfApiToken;
    }

    public String getGeminiApiKey() {
        return geminiApiKey;
    }

    public String getGeminiModel() {
        return geminiModel;
    }

    public String getGeminiPrompt() {
        return geminiPrompt;
    }

    public String getOpenAiApiBase() {
        return openAiApiBase;
    }

    public String getOpenAiModel() {
        return openAiModel;
    }

    public String getOpenAiApiKey() {
        return openAiApiKey;
    }

    public String getOpenAiPrompt() {
        return openAiPrompt;
    }

    public boolean isInvalidCustomBaseUrl() {
        return invalidCustomBaseUrl;
    }

    public long getConfigEpoch() {
        return configEpoch;
    }

    private static String nonNull(String value) {
        return value != null ? value : "";
    }
}
