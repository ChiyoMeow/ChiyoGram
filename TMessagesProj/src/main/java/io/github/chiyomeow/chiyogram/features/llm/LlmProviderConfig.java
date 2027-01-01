package io.github.chiyomeow.chiyogram.features.llm;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Immutable per-request snapshot of resolved LLM provider settings captured atomically from a
 * single {@code ConfigStore} snapshot.
 *
 * <p>Pins the active preset, base URL, model, parameters, config epoch, and the preset's parsed
 * key pool across all retry attempts of one logical translation request so mid-flight preset
 * switches, URL changes, or backup restores can never mix credentials or silently redirect
 * chat content to another provider.
 */
public final class LlmProviderConfig {

    private final int presetId;
    private final String baseUrl;
    private final String apiKey;
    private final List<String> apiKeyPool;
    private final int initialKeyIndex;
    private final String model;
    private final float temperature;
    private final String systemPrompt;
    private final String userPrompt;
    private final boolean useContext;
    private final int contextMessageLimit;
    private final long configEpoch;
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
        this(
                presetId,
                baseUrl,
                apiKey,
                apiKey != null && !apiKey.isEmpty() ? Collections.singletonList(apiKey) : Collections.emptyList(),
                0,
                model,
                temperature,
                systemPrompt,
                userPrompt,
                useContext,
                contextMessageLimit,
                0L,
                null
        );
    }

    public LlmProviderConfig(
            int presetId,
            String baseUrl,
            String apiKey,
            List<String> apiKeyPool,
            int initialKeyIndex,
            String model,
            float temperature,
            String systemPrompt,
            String userPrompt,
            boolean useContext,
            int contextMessageLimit,
            long configEpoch,
            String validationError
    ) {
        this.presetId = presetId;
        this.baseUrl = baseUrl != null ? baseUrl : "";
        this.apiKey = apiKey != null ? apiKey : "";
        this.apiKeyPool = apiKeyPool != null && !apiKeyPool.isEmpty()
                ? Collections.unmodifiableList(new ArrayList<>(apiKeyPool))
                : Collections.emptyList();
        this.initialKeyIndex = Math.max(0, initialKeyIndex);
        this.model = model != null ? model : "";
        this.temperature = temperature;
        this.systemPrompt = systemPrompt != null ? systemPrompt : "";
        this.userPrompt = userPrompt != null ? userPrompt : "";
        this.useContext = useContext;
        this.contextMessageLimit = contextMessageLimit;
        this.configEpoch = configEpoch;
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

    public List<String> getApiKeyPool() {
        return apiKeyPool;
    }

    /**
     * Selects a key strictly from this pinned request's own preset key pool for the given
     * zero-based attempt offset ({@code 0} = initial attempt, {@code 1+} = retries).
     */
    public String getApiKeyForAttempt(int attemptOffset) {
        if (apiKeyPool.isEmpty()) {
            return apiKey;
        }
        int safeOffset = Math.max(0, attemptOffset);
        return apiKeyPool.get((initialKeyIndex + safeOffset) % apiKeyPool.size());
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

    public long getConfigEpoch() {
        return configEpoch;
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
