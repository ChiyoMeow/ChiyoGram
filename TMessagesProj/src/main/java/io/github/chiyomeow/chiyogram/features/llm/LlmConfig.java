package io.github.chiyomeow.chiyogram.features.llm;

import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;

/**
 * Single authoritative configuration owner for all ChiyoGram LLM settings and API credentials.
 *
 * <p>All 11 API key preferences declare {@link BackupPolicy#EXPLICIT_OPT_IN} so they are never
 * exported unless the user explicitly opts in. {@code LlmContextSize} preserves the legacy option
 * index semantics ({@code 0..4} mapped to {@code [1, 3, 5, 7, 10]}, default index {@code 2} = 5).
 */
public final class LlmConfig {

    public static final String KEY_LLM_API_URL = "LlmApiUrl";
    public static final String KEY_LLM_API_KEY = "LlmApiKey";
    public static final String INVALID_CUSTOM_BASE_URL_ERROR =
            "Saved custom LLM API URL is invalid or contains embedded credentials. "
                    + "Please reconfigure it in Translator settings.";

    public enum BaseUrlState {
        /** Custom URL was never set or was explicitly cleared to empty; default endpoint applies. */
        USE_DEFAULT,
        /** Custom URL is non-empty and passed normalization & credential hygiene validation. */
        CUSTOM_VALID,
        /** Non-custom built-in provider preset URL. */
        PRESET,
        /** Persisted custom URL is non-empty but fails validation; requests MUST be blocked. */
        INVALID_PERSISTED
    }

    public record BaseUrlResolution(BaseUrlState state, String effectiveUrl, String errorMessage) {
        public BaseUrlResolution {
            effectiveUrl = effectiveUrl != null ? effectiveUrl : "";
        }

        public boolean isInvalidPersisted() {
            return state == BaseUrlState.INVALID_PERSISTED;
        }

        public boolean isValid() {
            return state != BaseUrlState.INVALID_PERSISTED && !effectiveUrl.isEmpty();
        }
    }

    public static final int[] CONTEXT_MESSAGE_LIMIT_OPTIONS = new int[]{1, 3, 5, 7, 10};
    public static final int DEFAULT_CONTEXT_SIZE_INDEX = 2;

    public static final ConfigKey.StringKey LLM_API_URL = ConfigKey.stringKey(
            ConfigStores.STORE_MAIN,
            KEY_LLM_API_URL,
            "",
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            LlmUrlNormalizer::isValidBaseUrl
    );

    public static final ConfigKey.StringKey LLM_API_KEY = apiKey(KEY_LLM_API_KEY);
    public static final ConfigKey.StringKey LLM_MODEL_NAME = normalString("LlmModelName");
    public static final ConfigKey.StringKey LLM_SYSTEM_PROMPT = normalString("LlmSystemPrompt");
    public static final ConfigKey.StringKey LLM_USER_PROMPT = normalString("LlmUserPrompt");

    public static final ConfigKey.IntKey LLM_PROVIDER_PRESET = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            "LlmProviderPreset",
            LlmPresetRegistry.CUSTOM,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            LlmPresetRegistry::isValidPreset
    );

    public static final ConfigKey.StringKey LLM_PROVIDER_OPENAI_KEY = apiKey("LlmProviderOpenAIKey");
    public static final ConfigKey.StringKey LLM_PROVIDER_OPENAI_MODEL = normalString("LlmProviderOpenAIModel");
    public static final ConfigKey.StringKey LLM_PROVIDER_GEMINI_KEY = apiKey("LlmProviderGeminiKey");
    public static final ConfigKey.StringKey LLM_PROVIDER_GEMINI_MODEL = normalString("LlmProviderGeminiModel");
    public static final ConfigKey.StringKey LLM_PROVIDER_XAI_KEY = apiKey("LlmProviderXAIKey");
    public static final ConfigKey.StringKey LLM_PROVIDER_XAI_MODEL = normalString("LlmProviderXAIModel");
    public static final ConfigKey.StringKey LLM_PROVIDER_GROQ_KEY = apiKey("LlmProviderGroqKey");
    public static final ConfigKey.StringKey LLM_PROVIDER_GROQ_MODEL = normalString("LlmProviderGroqModel");
    public static final ConfigKey.StringKey LLM_PROVIDER_DEEPSEEK_KEY = apiKey("LlmProviderDeepSeekKey");
    public static final ConfigKey.StringKey LLM_PROVIDER_DEEPSEEK_MODEL = normalString("LlmProviderDeepSeekModel");
    public static final ConfigKey.StringKey LLM_PROVIDER_CEREBRAS_KEY = apiKey("LlmProviderCerebrasKey");
    public static final ConfigKey.StringKey LLM_PROVIDER_CEREBRAS_MODEL = normalString("LlmProviderCerebrasModel");
    public static final ConfigKey.StringKey LLM_PROVIDER_OLLAMA_CLOUD_KEY = apiKey("LlmProviderOllamaCloudKey");
    public static final ConfigKey.StringKey LLM_PROVIDER_OLLAMA_CLOUD_MODEL = normalString("LlmProviderOllamaCloudModel");
    public static final ConfigKey.StringKey LLM_PROVIDER_OPENROUTER_KEY = apiKey("LlmProviderOpenRouterKey");
    public static final ConfigKey.StringKey LLM_PROVIDER_OPENROUTER_MODEL = normalString("LlmProviderOpenRouterModel");
    public static final ConfigKey.StringKey LLM_PROVIDER_VERCEL_AI_GATEWAY_KEY = apiKey("LlmProviderVercelAIGatewayKey");
    public static final ConfigKey.StringKey LLM_PROVIDER_VERCEL_AI_GATEWAY_MODEL = normalString("LlmProviderVercelAIGatewayModel");
    public static final ConfigKey.StringKey LLM_PROVIDER_VERTEX_KEY = apiKey("LlmProviderVertexKey");
    public static final ConfigKey.StringKey LLM_PROVIDER_VERTEX_MODEL = normalString("LlmProviderVertexModel");

    public static final ConfigKey.FloatKey LLM_TEMPERATURE = ConfigKey.floatKey(
            ConfigStores.STORE_MAIN,
            "LlmTemperature",
            0.7f,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            v -> v != null && Float.isFinite(v) && v >= 0.0f && v <= 2.0f
    );

    public static final ConfigKey.BooleanKey LLM_USE_CONTEXT = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            "LlmUseContext",
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.IntKey LLM_CONTEXT_SIZE = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            "LlmContextSize",
            DEFAULT_CONTEXT_SIZE_INDEX,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            v -> v != null && v >= 0 && v < CONTEXT_MESSAGE_LIMIT_OPTIONS.length
    );

    public static final ConfigKey.BooleanKey LLM_USE_CONTEXT_IN_AUTO_TRANSLATE = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            "LlmUseContextInAutoTranslate",
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final List<ConfigKey.StringKey> ALL_API_KEYS = Collections.unmodifiableList(Arrays.asList(
            LLM_API_KEY,
            LLM_PROVIDER_OPENAI_KEY,
            LLM_PROVIDER_GEMINI_KEY,
            LLM_PROVIDER_XAI_KEY,
            LLM_PROVIDER_GROQ_KEY,
            LLM_PROVIDER_DEEPSEEK_KEY,
            LLM_PROVIDER_CEREBRAS_KEY,
            LLM_PROVIDER_OLLAMA_CLOUD_KEY,
            LLM_PROVIDER_OPENROUTER_KEY,
            LLM_PROVIDER_VERCEL_AI_GATEWAY_KEY,
            LLM_PROVIDER_VERTEX_KEY
    ));

    private static final List<ConfigKey<?>> ALL_KEYS = Collections.unmodifiableList(Arrays.asList(
            LLM_API_URL,
            LLM_API_KEY,
            LLM_MODEL_NAME,
            LLM_SYSTEM_PROMPT,
            LLM_USER_PROMPT,
            LLM_PROVIDER_PRESET,
            LLM_PROVIDER_OPENAI_KEY,
            LLM_PROVIDER_OPENAI_MODEL,
            LLM_PROVIDER_GEMINI_KEY,
            LLM_PROVIDER_GEMINI_MODEL,
            LLM_PROVIDER_XAI_KEY,
            LLM_PROVIDER_XAI_MODEL,
            LLM_PROVIDER_GROQ_KEY,
            LLM_PROVIDER_GROQ_MODEL,
            LLM_PROVIDER_DEEPSEEK_KEY,
            LLM_PROVIDER_DEEPSEEK_MODEL,
            LLM_PROVIDER_CEREBRAS_KEY,
            LLM_PROVIDER_CEREBRAS_MODEL,
            LLM_PROVIDER_OLLAMA_CLOUD_KEY,
            LLM_PROVIDER_OLLAMA_CLOUD_MODEL,
            LLM_PROVIDER_OPENROUTER_KEY,
            LLM_PROVIDER_OPENROUTER_MODEL,
            LLM_PROVIDER_VERCEL_AI_GATEWAY_KEY,
            LLM_PROVIDER_VERCEL_AI_GATEWAY_MODEL,
            LLM_PROVIDER_VERTEX_KEY,
            LLM_PROVIDER_VERTEX_MODEL,
            LLM_TEMPERATURE,
            LLM_USE_CONTEXT,
            LLM_CONTEXT_SIZE,
            LLM_USE_CONTEXT_IN_AUTO_TRANSLATE
    ));

    static {
        registerAll();
    }

    private LlmConfig() {
    }

    private static ConfigKey.StringKey apiKey(String key) {
        return ConfigKey.stringKey(
                ConfigStores.STORE_MAIN,
                key,
                "",
                BackupPolicy.EXPLICIT_OPT_IN,
                ConfigScope.GLOBAL,
                null
        );
    }

    private static ConfigKey.StringKey normalString(String key) {
        return ConfigKey.stringKey(
                ConfigStores.STORE_MAIN,
                key,
                "",
                BackupPolicy.NORMAL,
                ConfigScope.GLOBAL,
                null
        );
    }

    public static void registerAll() {
        for (ConfigKey<?> key : ALL_KEYS) {
            ConfigRegistry.register(key);
        }
    }

    public static int getActivePreset() {
        return LLM_PROVIDER_PRESET.get();
    }

    public static void setActivePreset(int preset) {
        LLM_PROVIDER_PRESET.set(preset);
    }

    public static int getContextMessageLimit() {
        int index = LLM_CONTEXT_SIZE.get();
        if (index < 0 || index >= CONTEXT_MESSAGE_LIMIT_OPTIONS.length) {
            return CONTEXT_MESSAGE_LIMIT_OPTIONS[DEFAULT_CONTEXT_SIZE_INDEX];
        }
        return CONTEXT_MESSAGE_LIMIT_OPTIONS[index];
    }

    public static String getDefaultModelName(int preset) {
        if (preset == LlmPresetRegistry.GOOGLE_AGENT_PLATFORM) {
            return LlmPresetRegistry.DEFAULT_VERTEX_MODEL;
        }
        return LocaleController.getString(LlmPresetRegistry.getDefaultModelResId(preset));
    }

    public static ConfigKey.StringKey getModelKey(int preset) {
        switch (preset) {
            case LlmPresetRegistry.OPENAI:
                return LLM_PROVIDER_OPENAI_MODEL;
            case LlmPresetRegistry.GOOGLE_AI_STUDIO:
                return LLM_PROVIDER_GEMINI_MODEL;
            case LlmPresetRegistry.GROQ:
                return LLM_PROVIDER_GROQ_MODEL;
            case LlmPresetRegistry.DEEPSEEK:
                return LLM_PROVIDER_DEEPSEEK_MODEL;
            case LlmPresetRegistry.XAI:
                return LLM_PROVIDER_XAI_MODEL;
            case LlmPresetRegistry.CEREBRAS:
                return LLM_PROVIDER_CEREBRAS_MODEL;
            case LlmPresetRegistry.OLLAMA_CLOUD:
                return LLM_PROVIDER_OLLAMA_CLOUD_MODEL;
            case LlmPresetRegistry.OPENROUTER:
                return LLM_PROVIDER_OPENROUTER_MODEL;
            case LlmPresetRegistry.VERCEL_AI_GATEWAY:
                return LLM_PROVIDER_VERCEL_AI_GATEWAY_MODEL;
            case LlmPresetRegistry.GOOGLE_AGENT_PLATFORM:
                return LLM_PROVIDER_VERTEX_MODEL;
            default:
                return LLM_MODEL_NAME;
        }
    }

    public static String getSavedModelName(int preset) {
        String value = getModelKey(preset).get();
        return value != null ? value.trim() : "";
    }

    public static void setSavedModelName(int preset, String model) {
        getModelKey(preset).set(model != null ? model.trim() : "");
    }

    public static String getEffectiveModelName(int preset) {
        String saved = getSavedModelName(preset);
        return !saved.isEmpty() ? saved : getDefaultModelName(preset);
    }

    public static String getEffectiveModelName(int preset, String defaultModelFallback) {
        String saved = getSavedModelName(preset);
        if (!saved.isEmpty()) {
            return saved;
        }
        if (preset == LlmPresetRegistry.GOOGLE_AGENT_PLATFORM) {
            return LlmPresetRegistry.DEFAULT_VERTEX_MODEL;
        }
        return defaultModelFallback != null ? defaultModelFallback : "";
    }

    public static BaseUrlResolution resolveBaseUrl(int preset) {
        return resolveBaseUrl(preset, preset == LlmPresetRegistry.CUSTOM
                ? LocaleController.getString(R.string.LlmApiUrlDefault)
                : "");
    }

    public static BaseUrlResolution resolveBaseUrl(int preset, String customDefaultUrl) {
        String rawCustomUrl = ConfigStores.main().getString(KEY_LLM_API_URL, null);
        return resolveBaseUrlFromRaw(preset, rawCustomUrl, customDefaultUrl);
    }

    public static BaseUrlResolution resolveBaseUrlFromRaw(
            int preset,
            String rawCustomUrl,
            String customDefaultUrl
    ) {
        if (preset != LlmPresetRegistry.CUSTOM) {
            String presetUrl = LlmPresetRegistry.getPresetBaseUrl(preset);
            return new BaseUrlResolution(BaseUrlState.PRESET, presetUrl != null ? presetUrl : "", null);
        }
        if (rawCustomUrl == null || rawCustomUrl.trim().isEmpty()) {
            return new BaseUrlResolution(
                    BaseUrlState.USE_DEFAULT,
                    customDefaultUrl != null ? customDefaultUrl.trim() : "",
                    null
            );
        }
        if (!LlmUrlNormalizer.isValidBaseUrl(rawCustomUrl)) {
            return new BaseUrlResolution(
                    BaseUrlState.INVALID_PERSISTED,
                    "",
                    INVALID_CUSTOM_BASE_URL_ERROR
            );
        }
        return new BaseUrlResolution(
                BaseUrlState.CUSTOM_VALID,
                LlmUrlNormalizer.normalizeBaseUrl(rawCustomUrl),
                null
        );
    }

    public static String getEffectiveBaseUrl(int preset) {
        return resolveBaseUrl(preset).effectiveUrl();
    }

    public static String getEffectiveBaseUrl(int preset, String customDefaultUrl) {
        return resolveBaseUrl(preset, customDefaultUrl).effectiveUrl();
    }

    public static void setSavedCustomBaseUrl(String baseUrl) {
        String normalized = LlmUrlNormalizer.normalizeBaseUrl(baseUrl);
        LLM_API_URL.set(normalized);
    }

    public static ConfigKey.StringKey getApiKeyKey(int preset) {
        switch (preset) {
            case LlmPresetRegistry.OPENAI:
                return LLM_PROVIDER_OPENAI_KEY;
            case LlmPresetRegistry.GOOGLE_AI_STUDIO:
                return LLM_PROVIDER_GEMINI_KEY;
            case LlmPresetRegistry.GROQ:
                return LLM_PROVIDER_GROQ_KEY;
            case LlmPresetRegistry.DEEPSEEK:
                return LLM_PROVIDER_DEEPSEEK_KEY;
            case LlmPresetRegistry.XAI:
                return LLM_PROVIDER_XAI_KEY;
            case LlmPresetRegistry.CEREBRAS:
                return LLM_PROVIDER_CEREBRAS_KEY;
            case LlmPresetRegistry.OLLAMA_CLOUD:
                return LLM_PROVIDER_OLLAMA_CLOUD_KEY;
            case LlmPresetRegistry.OPENROUTER:
                return LLM_PROVIDER_OPENROUTER_KEY;
            case LlmPresetRegistry.VERCEL_AI_GATEWAY:
                return LLM_PROVIDER_VERCEL_AI_GATEWAY_KEY;
            case LlmPresetRegistry.GOOGLE_AGENT_PLATFORM:
                return LLM_PROVIDER_VERTEX_KEY;
            default:
                return LLM_API_KEY;
        }
    }

    public static String getRawApiKeys(int preset) {
        String raw = getApiKeyKey(preset).get();
        return raw != null ? raw : "";
    }

    public static String getFirstApiKey(int preset) {
        List<String> keys = LlmApiKeyRotator.parseKeys(getRawApiKeys(preset));
        return keys.isEmpty() ? null : keys.get(0);
    }

    public static boolean isLLMTranslatorAvailable() {
        return !getRawApiKeys(getActivePreset()).isEmpty();
    }

    /**
     * Atomically snapshots all request settings for the currently selected LLM preset so mid-flight
     * UI changes cannot pair one preset's URL with another preset's API key or model.
     */
    public static LlmProviderConfig captureRequestConfig(LlmApiKeyRotator rotator) {
        int preset = getActivePreset();
        return captureRequestConfig(
                preset,
                rotator,
                preset == LlmPresetRegistry.CUSTOM ? LocaleController.getString(R.string.LlmApiUrlDefault) : "",
                getDefaultModelName(preset)
        );
    }

    public static LlmProviderConfig captureRequestConfig(
            int preset,
            LlmApiKeyRotator rotator,
            String customDefaultUrl,
            String defaultModelFallback
    ) {
        BaseUrlResolution urlResolution = resolveBaseUrl(preset, customDefaultUrl);
        if (urlResolution.isInvalidPersisted()) {
            return new LlmProviderConfig(
                    preset,
                    "",
                    "",
                    getEffectiveModelName(preset, defaultModelFallback),
                    LLM_TEMPERATURE.get(),
                    LLM_SYSTEM_PROMPT.get(),
                    LLM_USER_PROMPT.get(),
                    LLM_USE_CONTEXT.get(),
                    getContextMessageLimit(),
                    urlResolution.errorMessage()
            );
        }
        String rawKeys = getRawApiKeys(preset);
        String apiKey = rotator != null ? rotator.nextKey(preset, rawKeys) : getFirstApiKey(preset);
        return new LlmProviderConfig(
                preset,
                urlResolution.effectiveUrl(),
                apiKey != null ? apiKey : "",
                getEffectiveModelName(preset, defaultModelFallback),
                LLM_TEMPERATURE.get(),
                LLM_SYSTEM_PROMPT.get(),
                LLM_USER_PROMPT.get(),
                LLM_USE_CONTEXT.get(),
                getContextMessageLimit(),
                null
        );
    }

    /**
     * Prevents credential exfiltration during incremental backup restore: when a backup changes
     * {@code LlmApiUrl} without explicitly restoring {@code LlmApiKey}, any pre-existing local
     * custom API key must be cleared so it is never sent to a different endpoint.
     */
    public static boolean shouldClearLocalCustomApiKeyOnRestore(
            String existingLocalUrl,
            String importedUrl,
            boolean importedApiKeyPresent
    ) {
        if (importedUrl == null || importedApiKeyPresent) {
            return false;
        }
        String normalizedExisting = LlmUrlNormalizer.normalizeBaseUrl(existingLocalUrl);
        String normalizedImported = LlmUrlNormalizer.normalizeBaseUrl(importedUrl);
        return !normalizedExisting.equals(normalizedImported);
    }
}
