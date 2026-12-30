package io.github.chiyomeow.chiyogram.features.llm;

import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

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
            LlmUrlNormalizer::isValidBaseUrl,
            LlmConfig::bumpConfigEpoch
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
            LlmPresetRegistry::isValidPreset,
            LlmConfig::bumpConfigEpoch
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
            v -> v != null && Float.isFinite(v) && v >= 0.0f && v <= 2.0f,
            LlmConfig::bumpConfigEpoch
    );

    public static final ConfigKey.BooleanKey LLM_USE_CONTEXT = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            "LlmUseContext",
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            LlmConfig::bumpConfigEpoch
    );

    public static final ConfigKey.IntKey LLM_CONTEXT_SIZE = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            "LlmContextSize",
            DEFAULT_CONTEXT_SIZE_INDEX,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            v -> v != null && v >= 0 && v < CONTEXT_MESSAGE_LIMIT_OPTIONS.length,
            LlmConfig::bumpConfigEpoch
    );

    public static final ConfigKey.BooleanKey LLM_USE_CONTEXT_IN_AUTO_TRANSLATE = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            "LlmUseContextInAutoTranslate",
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            LlmConfig::bumpConfigEpoch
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

    private static final Object CONFIG_LOCK = new Object();
    private static final AtomicLong CONFIG_EPOCH = new AtomicLong(1L);

    static {
        registerAll();
    }

    private LlmConfig() {
    }

    public static long getConfigEpoch() {
        return CONFIG_EPOCH.get();
    }

    public static long bumpConfigEpoch() {
        return CONFIG_EPOCH.incrementAndGet();
    }

    private static ConfigKey.StringKey apiKey(String key) {
        return ConfigKey.stringKey(
                ConfigStores.STORE_MAIN,
                key,
                "",
                BackupPolicy.EXPLICIT_OPT_IN,
                ConfigScope.GLOBAL,
                null,
                LlmConfig::bumpConfigEpoch
        );
    }

    private static ConfigKey.StringKey normalString(String key) {
        return ConfigKey.stringKey(
                ConfigStores.STORE_MAIN,
                key,
                "",
                BackupPolicy.NORMAL,
                ConfigScope.GLOBAL,
                null,
                LlmConfig::bumpConfigEpoch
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
        synchronized (CONFIG_LOCK) {
            LLM_PROVIDER_PRESET.set(preset);
            bumpConfigEpoch();
        }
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
        Map<String, ?> snapshot = ConfigStores.main().getAll();
        Object rawCustomUrl = snapshot != null ? snapshot.get(KEY_LLM_API_URL) : null;
        return resolveBaseUrlFromRawObject(preset, rawCustomUrl, customDefaultUrl);
    }

    /**
     * Resolves a custom base URL directly from a raw store value, distinguishing all four
     * persisted states: absent ({@code null} -> default), explicitly empty string (default),
     * valid custom URL, and invalid or type-corrupted value ({@link BaseUrlState#INVALID_PERSISTED}).
     */
    public static BaseUrlResolution resolveBaseUrlFromRawObject(
            int preset,
            Object rawCustomUrlObj,
            String customDefaultUrl
    ) {
        if (preset != LlmPresetRegistry.CUSTOM) {
            String presetUrl = LlmPresetRegistry.getPresetBaseUrl(preset);
            return new BaseUrlResolution(BaseUrlState.PRESET, presetUrl != null ? presetUrl : "", null);
        }
        if (rawCustomUrlObj == null) {
            return new BaseUrlResolution(
                    BaseUrlState.USE_DEFAULT,
                    customDefaultUrl != null ? customDefaultUrl.trim() : "",
                    null
            );
        }
        if (!(rawCustomUrlObj instanceof String)) {
            return new BaseUrlResolution(
                    BaseUrlState.INVALID_PERSISTED,
                    "",
                    INVALID_CUSTOM_BASE_URL_ERROR
            );
        }
        return resolveBaseUrlFromRaw(preset, (String) rawCustomUrlObj, customDefaultUrl);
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
        updateCustomBaseUrl(baseUrl, false);
    }

    /**
     * Atomically updates {@code LlmApiUrl} and optionally clears {@code LlmApiKey} in a single
     * {@link io.github.chiyomeow.chiyogram.core.config.ConfigStore#edit} batch while bumping
     * {@link #getConfigEpoch()} to invalidate stale in-flight retries.
     */
    public static void updateCustomBaseUrl(String baseUrl, boolean clearExistingCustomApiKey) {
        String normalized = LlmUrlNormalizer.normalizeBaseUrl(baseUrl);
        if (!LLM_API_URL.isValidValue(normalized)) {
            throw new IllegalArgumentException("Invalid custom LLM base URL");
        }
        synchronized (CONFIG_LOCK) {
            ConfigStores.main().edit(editor -> {
                editor.putString(KEY_LLM_API_URL, normalized);
                if (clearExistingCustomApiKey) {
                    editor.remove(KEY_LLM_API_KEY);
                }
            });
            bumpConfigEpoch();
        }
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
     * Atomically snapshots all request settings from a single {@code ConfigStore.getAll()} map
     * so concurrent URL/key updates or backup restores can never produce a mixed (new URL + old key)
     * request configuration.
     */
    public static LlmProviderConfig captureRequestConfig(LlmApiKeyRotator rotator) {
        return captureRequestConfig(
                null,
                rotator,
                resolveLocalizedCustomDefaultUrlSafe(),
                null
        );
    }

    public static LlmProviderConfig captureRequestConfig(
            int preset,
            LlmApiKeyRotator rotator,
            String customDefaultUrl,
            String defaultModelFallback
    ) {
        return captureRequestConfig(Integer.valueOf(preset), rotator, customDefaultUrl, defaultModelFallback);
    }

    public static LlmProviderConfig captureRequestConfig(
            Integer presetOverride,
            LlmApiKeyRotator rotator,
            String customDefaultUrl,
            String defaultModelFallback
    ) {
        final long epoch;
        final Map<String, ?> storeSnapshot;
        synchronized (CONFIG_LOCK) {
            epoch = CONFIG_EPOCH.get();
            storeSnapshot = ConfigStores.main().getAll();
        }

        int preset = presetOverride != null
                ? presetOverride
                : readValidInt(storeSnapshot, LLM_PROVIDER_PRESET);
        String resolvedDefaultModel = defaultModelFallback != null
                ? defaultModelFallback
                : (preset == LlmPresetRegistry.GOOGLE_AGENT_PLATFORM
                        ? LlmPresetRegistry.DEFAULT_VERTEX_MODEL
                        : resolveLocalizedDefaultModelSafe(preset));

        Object rawCustomUrlObj = storeSnapshot != null ? storeSnapshot.get(KEY_LLM_API_URL) : null;
        BaseUrlResolution urlResolution = resolveBaseUrlFromRawObject(
                preset,
                rawCustomUrlObj,
                preset == LlmPresetRegistry.CUSTOM ? customDefaultUrl : ""
        );
        String model = readEffectiveModel(storeSnapshot, preset, resolvedDefaultModel);
        float temperature = readValidFloat(storeSnapshot, LLM_TEMPERATURE);
        String systemPrompt = readStringOrEmpty(storeSnapshot, LLM_SYSTEM_PROMPT.getKey());
        String userPrompt = readStringOrEmpty(storeSnapshot, LLM_USER_PROMPT.getKey());
        boolean useContext = readBoolean(storeSnapshot, LLM_USE_CONTEXT);
        int contextLimit = resolveContextLimit(readValidInt(storeSnapshot, LLM_CONTEXT_SIZE));

        if (urlResolution.isInvalidPersisted()) {
            return new LlmProviderConfig(
                    preset,
                    "",
                    "",
                    Collections.emptyList(),
                    0,
                    model,
                    temperature,
                    systemPrompt,
                    userPrompt,
                    useContext,
                    contextLimit,
                    epoch,
                    urlResolution.errorMessage()
            );
        }

        String rawKeys = readStringOrEmpty(storeSnapshot, getApiKeyKey(preset).getKey());
        List<String> keyPool = LlmApiKeyRotator.parseKeys(rawKeys);
        String selectedKey = rotator != null
                ? rotator.nextKey(preset, rawKeys)
                : (keyPool.isEmpty() ? null : keyPool.get(0));
        int initialIndex = (selectedKey != null && !keyPool.isEmpty())
                ? Math.max(0, keyPool.indexOf(selectedKey))
                : 0;

        return new LlmProviderConfig(
                preset,
                urlResolution.effectiveUrl(),
                selectedKey != null ? selectedKey : "",
                keyPool,
                initialIndex,
                model,
                temperature,
                systemPrompt,
                userPrompt,
                useContext,
                contextLimit,
                epoch,
                null
        );
    }

    /**
     * Verifies before each attempt or retry that the pinned {@link LlmProviderConfig} is still
     * valid against both {@link #getConfigEpoch()} and the live store snapshot: same active
     * preset, same valid base URL, unchanged key pool, and the specific key selected for
     * {@code attemptOffset} still present.
     */
    public static boolean isSnapshotStillValid(LlmProviderConfig session) {
        return isSnapshotStillValid(session, 0);
    }

    public static boolean isSnapshotStillValid(LlmProviderConfig session, int attemptOffset) {
        if (session == null) {
            return false;
        }
        String customDefault = session.getPresetId() == LlmPresetRegistry.CUSTOM
                ? resolveLocalizedCustomDefaultUrlSafe()
                : "";
        return isSnapshotStillValid(session, attemptOffset, customDefault);
    }

    public static boolean isSnapshotStillValid(LlmProviderConfig session, String customDefaultUrl) {
        return isSnapshotStillValid(session, 0, customDefaultUrl);
    }

    public static boolean isSnapshotStillValid(
            LlmProviderConfig session,
            int attemptOffset,
            String customDefaultUrl
    ) {
        if (session == null || !session.isValid() || !session.hasApiKey()) {
            return false;
        }
        String candidateKey = session.getApiKeyForAttempt(attemptOffset);
        if (candidateKey == null || candidateKey.isEmpty()) {
            return false;
        }
        final long currentEpoch;
        final Map<String, ?> storeSnapshot;
        synchronized (CONFIG_LOCK) {
            currentEpoch = CONFIG_EPOCH.get();
            storeSnapshot = ConfigStores.main().getAll();
        }
        if (currentEpoch != session.getConfigEpoch()) {
            return false;
        }
        int currentPreset = readValidInt(storeSnapshot, LLM_PROVIDER_PRESET);
        if (currentPreset != session.getPresetId()) {
            return false;
        }
        Object rawCustomUrlObj = storeSnapshot != null ? storeSnapshot.get(KEY_LLM_API_URL) : null;
        BaseUrlResolution currentUrl = resolveBaseUrlFromRawObject(
                currentPreset,
                rawCustomUrlObj,
                currentPreset == LlmPresetRegistry.CUSTOM ? customDefaultUrl : ""
        );
        if (!currentUrl.isValid() || !session.getBaseUrl().equals(currentUrl.effectiveUrl())) {
            return false;
        }
        List<String> currentKeys = LlmApiKeyRotator.parseKeys(
                readStringOrEmpty(storeSnapshot, getApiKeyKey(currentPreset).getKey()));
        return !currentKeys.isEmpty()
                && currentKeys.equals(session.getApiKeyPool())
                && currentKeys.contains(candidateKey);
    }

    private static int readValidInt(Map<String, ?> snapshot, ConfigKey.IntKey key) {
        Object raw = snapshot != null ? snapshot.get(key.getKey()) : null;
        if (raw instanceof Integer) {
            Integer v = (Integer) raw;
            if (key.isValidValue(v)) {
                return v;
            }
        }
        return key.getDefaultValue();
    }

    private static float readValidFloat(Map<String, ?> snapshot, ConfigKey.FloatKey key) {
        Object raw = snapshot != null ? snapshot.get(key.getKey()) : null;
        if (raw instanceof Float) {
            Float v = (Float) raw;
            if (key.isValidValue(v)) {
                return v;
            }
        }
        return key.getDefaultValue();
    }

    private static boolean readBoolean(Map<String, ?> snapshot, ConfigKey.BooleanKey key) {
        Object raw = snapshot != null ? snapshot.get(key.getKey()) : null;
        return raw instanceof Boolean ? (Boolean) raw : key.getDefaultValue();
    }

    private static String readRawString(Map<String, ?> snapshot, String key) {
        Object raw = snapshot != null ? snapshot.get(key) : null;
        return raw instanceof String ? (String) raw : null;
    }

    private static String readStringOrEmpty(Map<String, ?> snapshot, String key) {
        String raw = readRawString(snapshot, key);
        return raw != null ? raw : "";
    }

    private static String readEffectiveModel(Map<String, ?> snapshot, int preset, String defaultModelFallback) {
        String saved = readStringOrEmpty(snapshot, getModelKey(preset).getKey()).trim();
        if (!saved.isEmpty()) {
            return saved;
        }
        if (preset == LlmPresetRegistry.GOOGLE_AGENT_PLATFORM) {
            return LlmPresetRegistry.DEFAULT_VERTEX_MODEL;
        }
        return defaultModelFallback != null ? defaultModelFallback : "";
    }

    private static int resolveContextLimit(int index) {
        if (index < 0 || index >= CONTEXT_MESSAGE_LIMIT_OPTIONS.length) {
            return CONTEXT_MESSAGE_LIMIT_OPTIONS[DEFAULT_CONTEXT_SIZE_INDEX];
        }
        return CONTEXT_MESSAGE_LIMIT_OPTIONS[index];
    }

    private static String resolveLocalizedDefaultModelSafe(int preset) {
        try {
            String value = getDefaultModelName(preset);
            return value != null ? value : "";
        } catch (Throwable ignore) {
            return "";
        }
    }

    private static String resolveLocalizedCustomDefaultUrlSafe() {
        try {
            String value = LocaleController.getString(R.string.LlmApiUrlDefault);
            return value != null ? value : "";
        } catch (Throwable ignore) {
            return "";
        }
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

    /**
     * Returns {@code true} when an incoming backup contains {@code LlmApiKey} without a paired
     * {@code LlmApiUrl} (or with an invalid/rejected {@code LlmApiUrl}) and restoring that key
     * would silently pair it with a different local endpoint.
     */
    public static boolean shouldSkipUnpairedCustomApiKeyOnRestore(
            String existingLocalUrl,
            boolean backupHasValidUrl,
            boolean backupHadInvalidUrl
    ) {
        if (backupHadInvalidUrl) {
            return true;
        }
        if (backupHasValidUrl) {
            return false;
        }
        // Legacy backup had LlmApiKey with no LlmApiUrl at all: only safe if target device also
        // uses the default (empty) URL. If target device has any custom URL configured, skip key.
        return existingLocalUrl != null && !existingLocalUrl.trim().isEmpty();
    }

    /**
     * Returns {@code true} when manually changing {@code LlmApiUrl} in settings would pair an
     * existing saved custom {@code LlmApiKey} with a different endpoint.
     */
    public static boolean shouldPromptClearCustomKeyOnUrlChange(
            String existingRawUrl,
            String newCandidateUrl,
            String existingCustomApiKey
    ) {
        if (existingCustomApiKey == null || existingCustomApiKey.trim().isEmpty()) {
            return false;
        }
        if (existingRawUrl != null && !existingRawUrl.trim().isEmpty()
                && !LlmUrlNormalizer.isValidBaseUrl(existingRawUrl)) {
            return true;
        }
        String normalizedExisting = LlmUrlNormalizer.normalizeBaseUrl(existingRawUrl);
        String normalizedCandidate = LlmUrlNormalizer.normalizeBaseUrl(newCandidateUrl);
        return !normalizedExisting.equals(normalizedCandidate);
    }
}
