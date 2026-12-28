package io.github.chiyomeow.chiyogram.features.llm;

/**
 * Immutable per-request snapshot of resolved LLM provider settings.
 *
 * <p>Capturing all request parameters together prevents mid-flight preset or URL changes from
 * mixing one provider's base URL with another provider's API key or model name.
 */
public final class LlmProviderConfig {

    private final int presetId;
    private final String baseUrl;
    private final String apiKey;
    private final String model;
    private final float temperature;
    private final String systemPrompt;
    private final String userPrompt;
    private final boolean useContext;
    private final int contextMessageLimit;
    private final String validationError;

    public LlmProviderConfig(
            int presetId,
            String baseUrl,
            String apiKey,
            String model,
            float temperature,
            String systemPrompt,
            String userPrompt,
            boolean useContext,
            int contextMessageLimit
    ) {
        this(presetId, baseUrl, apiKey, model, temperature, systemPrompt, userPrompt, useContext, contextMessageLimit, null);
    }

    public LlmProviderConfig(
            int presetId,
            String baseUrl,
            String apiKey,
            String model,
            float temperature,
            String systemPrompt,
            String userPrompt,
            boolean useContext,
            int contextMessageLimit,
            String validationError
    ) {
        this.presetId = presetId;
        this.baseUrl = baseUrl != null ? baseUrl : "";
        this.apiKey = apiKey != null ? apiKey : "";
        this.model = model != null ? model : "";
        this.temperature = temperature;
        this.systemPrompt = systemPrompt != null ? systemPrompt : "";
        this.userPrompt = userPrompt != null ? userPrompt : "";
        this.useContext = useContext;
        this.contextMessageLimit = contextMessageLimit;
        this.validationError = (validationError != null && !validationError.trim().isEmpty())
                ? validationError.trim()
                : null;
    }

    public int getPresetId() {
        return presetId;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public String getApiKey() {
        return apiKey;
    }

    public String getModel() {
        return model;
    }

    public float getTemperature() {
        return temperature;
    }

    public String getSystemPrompt() {
        return systemPrompt;
    }

    public String getUserPrompt() {
        return userPrompt;
    }

    public boolean isUseContext() {
        return useContext;
    }

    public int getContextMessageLimit() {
        return contextMessageLimit;
    }

    public boolean hasApiKey() {
        return !apiKey.isEmpty();
    }

    public boolean isVertexPreset() {
        return presetId == LlmPresetRegistry.GOOGLE_AGENT_PLATFORM;
    }

    public String getValidationError() {
        return validationError;
    }

    public boolean isValid() {
        return validationError == null;
    }
}
