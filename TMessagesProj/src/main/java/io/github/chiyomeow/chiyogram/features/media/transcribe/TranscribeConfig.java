package io.github.chiyomeow.chiyogram.features.media.transcribe;

import org.telegram.messenger.UserConfig;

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
import io.github.chiyomeow.chiyogram.features.llm.GeminiCredentialSource;
import io.github.chiyomeow.chiyogram.features.llm.LlmUrlNormalizer;

/**
 * Configuration registry and credential-pairing rules for third-party voice transcription.
 *
 * <p>Preserves legacy {@code nkmrcfg} preference keys while enforcing {@link BackupPolicy#EXPLICIT_OPT_IN}
 * for all secrets, strict URL validation for OpenAI-compatible endpoints, atomic snapshot capture,
 * and strictly read-only Gemini key fallback via {@link GeminiCredentialSource}.
 */
public final class TranscribeConfig {

    public static final int TRANSCRIBE_AUTO = 0;
    public static final int TRANSCRIBE_PREMIUM = 1;
    public static final int TRANSCRIBE_WORKERSAI = 2;
    public static final int TRANSCRIBE_GEMINI = 3;
    public static final int TRANSCRIBE_OPENAI = 4;

    public static final String KEY_PROVIDER = "TranscribeProvider";
    public static final String KEY_CF_ACCOUNT_ID = "TranscribeProviderCfAccountID";
    public static final String KEY_CF_API_TOKEN = "TranscribeProviderCfApiToken";
    public static final String KEY_GEMINI_API_KEY = "TranscribeProviderGeminiApiKey";
    public static final String KEY_GEMINI_PROMPT = "TranscribeProviderGeminiPrompt";
    public static final String KEY_OPENAI_API_BASE = "TranscribeProviderOpenAiApiBase";
    public static final String KEY_OPENAI_MODEL = "TranscribeProviderOpenAiModel";
    public static final String KEY_OPENAI_API_KEY = "TranscribeProviderOpenAiApiKey";
    public static final String KEY_OPENAI_PROMPT = "TranscribeProviderOpenAiPrompt";

    public static final ConfigKey.IntKey PROVIDER = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            KEY_PROVIDER,
            TRANSCRIBE_AUTO,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            v -> v != null && v >= TRANSCRIBE_AUTO && v <= TRANSCRIBE_OPENAI
    );

    public static final ConfigKey.StringKey CF_ACCOUNT_ID = ConfigKey.stringKey(
            ConfigStores.STORE_MAIN,
            KEY_CF_ACCOUNT_ID,
            "",
            BackupPolicy.EXPLICIT_OPT_IN,
            ConfigScope.GLOBAL,
            null
    );

    public static final ConfigKey.StringKey CF_API_TOKEN = ConfigKey.stringKey(
            ConfigStores.STORE_MAIN,
            KEY_CF_API_TOKEN,
            "",
            BackupPolicy.EXPLICIT_OPT_IN,
            ConfigScope.GLOBAL,
            null
    );

    public static final ConfigKey.StringKey GEMINI_API_KEY = ConfigKey.stringKey(
            ConfigStores.STORE_MAIN,
            KEY_GEMINI_API_KEY,
            "",
            BackupPolicy.EXPLICIT_OPT_IN,
            ConfigScope.GLOBAL,
            null
    );

    public static final ConfigKey.StringKey GEMINI_PROMPT = ConfigKey.stringKey(
            ConfigStores.STORE_MAIN,
            KEY_GEMINI_PROMPT,
            "",
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            null
    );

    public static final ConfigKey.StringKey OPENAI_API_BASE = ConfigKey.stringKey(
            ConfigStores.STORE_MAIN,
            KEY_OPENAI_API_BASE,
            "",
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            LlmUrlNormalizer::isValidBaseUrl
    );

    public static final ConfigKey.StringKey OPENAI_MODEL = ConfigKey.stringKey(
            ConfigStores.STORE_MAIN,
            KEY_OPENAI_MODEL,
            "",
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            null
    );

    public static final ConfigKey.StringKey OPENAI_API_KEY = ConfigKey.stringKey(
            ConfigStores.STORE_MAIN,
            KEY_OPENAI_API_KEY,
            "",
            BackupPolicy.EXPLICIT_OPT_IN,
            ConfigScope.GLOBAL,
            null
    );

    public static final ConfigKey.StringKey OPENAI_PROMPT = ConfigKey.stringKey(
            ConfigStores.STORE_MAIN,
            KEY_OPENAI_PROMPT,
            "",
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            null
    );

    public static final List<ConfigKey<?>> ALL_KEYS = Collections.unmodifiableList(Arrays.asList(
            PROVIDER,
            CF_ACCOUNT_ID,
            CF_API_TOKEN,
            GEMINI_API_KEY,
            GEMINI_PROMPT,
            OPENAI_API_BASE,
            OPENAI_MODEL,
            OPENAI_API_KEY,
            OPENAI_PROMPT
    ));

    private static final Object CONFIG_LOCK = new Object();
    private static final AtomicLong CONFIG_EPOCH = new AtomicLong(1L);

    private TranscribeConfig() {
    }

    public static long getConfigEpoch() {
        return CONFIG_EPOCH.get();
    }

    public static long bumpConfigEpoch() {
        return CONFIG_EPOCH.incrementAndGet();
    }

    public static void registerAll() {
        for (ConfigKey<?> key : ALL_KEYS) {
            ConfigRegistry.register(key);
        }
    }

    public static boolean useTranscribeAi(int account) {
        boolean isPremium = false;
        try {
            isPremium = UserConfig.getInstance(account).isPremium();
        } catch (Throwable ignore) {
        }
        return useTranscribeAiForPremiumState(isPremium);
    }

    public static boolean useTranscribeAiForPremiumState(boolean isPremium) {
        int provider = PROVIDER.get();
        return provider == TRANSCRIBE_WORKERSAI
                || provider == TRANSCRIBE_GEMINI
                || provider == TRANSCRIBE_OPENAI
                || (!isPremium && provider == TRANSCRIBE_AUTO);
    }

    /**
     * Updates the selected transcription provider atomically, bumps {@code configEpoch},
     * and cancels any queued or in-flight third-party requests so switching to Telegram
     * ({@link #TRANSCRIBE_PREMIUM}) or another provider never dispatches stale queued audio.
     */
    public static void setProvider(int provider) {
        int clamped = (provider >= TRANSCRIBE_AUTO && provider <= TRANSCRIBE_OPENAI)
                ? provider
                : TRANSCRIBE_AUTO;
        synchronized (CONFIG_LOCK) {
            PROVIDER.set(clamped);
            CONFIG_EPOCH.incrementAndGet();
        }
        TranscribeClient.cancelAll();
    }

    public static void updateOpenAiCredentials(
            String rawBaseUrl,
            String model,
            String apiKey,
            String prompt
    ) {
        String normalizedBase = LlmUrlNormalizer.normalizeBaseUrl(rawBaseUrl);
        if (!OPENAI_API_BASE.isValidValue(normalizedBase)) {
            throw new IllegalArgumentException("Invalid OpenAI transcription base URL");
        }
        String safeModel = model != null ? model.trim() : "";
        String safeApiKey = apiKey != null ? apiKey.trim() : "";
        String safePrompt = prompt != null ? prompt : "";
        synchronized (CONFIG_LOCK) {
            ConfigStores.main().edit(editor -> {
                editor.putString(KEY_OPENAI_API_BASE, normalizedBase);
                editor.putString(KEY_OPENAI_MODEL, safeModel);
                if (safeApiKey.isEmpty()) {
                    editor.remove(KEY_OPENAI_API_KEY);
                } else {
                    editor.putString(KEY_OPENAI_API_KEY, safeApiKey);
                }
                editor.putString(KEY_OPENAI_PROMPT, safePrompt);
            });
            CONFIG_EPOCH.incrementAndGet();
        }
    }

    /**
     * Atomically snapshots transcription preferences from a single {@code ConfigStore.getAll()}
     * read so endpoint URL, model, prompt, and API credentials are always consistent for a request.
     */
    public static TranscribeRequestConfig captureRequestConfig(
            String defaultGeminiModel,
            String defaultPrompt
    ) {
        Map<String, ?> snapshot;
        String fallbackGeminiKey;
        long epoch;
        synchronized (CONFIG_LOCK) {
            epoch = CONFIG_EPOCH.get();
            snapshot = ConfigStores.main().getAll();
            fallbackGeminiKey = GeminiCredentialSource.getFallbackGeminiApiKey();
        }

        int configuredProvider = readInt(snapshot, KEY_PROVIDER, TRANSCRIBE_AUTO);
        String cfAccountId = readTrimmedString(snapshot, KEY_CF_ACCOUNT_ID);
        String cfApiToken = readTrimmedString(snapshot, KEY_CF_API_TOKEN);

        String ownGeminiKey = readTrimmedString(snapshot, KEY_GEMINI_API_KEY);
        String effectiveGeminiKey = !ownGeminiKey.isEmpty() ? ownGeminiKey : fallbackGeminiKey;
        String rawGeminiPrompt = readString(snapshot, KEY_GEMINI_PROMPT);
        String effectiveGeminiPrompt = rawGeminiPrompt.isEmpty() ? nonNull(defaultPrompt) : rawGeminiPrompt;

        Object rawBaseObj = snapshot != null ? snapshot.get(KEY_OPENAI_API_BASE) : null;
        boolean invalidOpenAiBase = false;
        String normalizedOpenAiBase = "";
        if (rawBaseObj != null) {
            if (!(rawBaseObj instanceof String)) {
                invalidOpenAiBase = true;
            } else {
                String rawBase = ((String) rawBaseObj).trim();
                if (!rawBase.isEmpty()) {
                    if (LlmUrlNormalizer.isValidBaseUrl(rawBase)) {
                        normalizedOpenAiBase = LlmUrlNormalizer.normalizeBaseUrl(rawBase);
                    } else {
                        invalidOpenAiBase = true;
                    }
                }
            }
        }

        String openAiModel = readTrimmedString(snapshot, KEY_OPENAI_MODEL);
        String openAiApiKey = readTrimmedString(snapshot, KEY_OPENAI_API_KEY);
        String rawOpenAiPrompt = readString(snapshot, KEY_OPENAI_PROMPT);
        String effectiveOpenAiPrompt = rawOpenAiPrompt.isEmpty() ? nonNull(defaultPrompt) : rawOpenAiPrompt;

        int effectiveProvider;
        switch (configuredProvider) {
            case TRANSCRIBE_PREMIUM:
                effectiveProvider = TRANSCRIBE_PREMIUM;
                break;
            case TRANSCRIBE_GEMINI:
                effectiveProvider = TRANSCRIBE_GEMINI;
                break;
            case TRANSCRIBE_OPENAI:
                effectiveProvider = TRANSCRIBE_OPENAI;
                break;
            case TRANSCRIBE_WORKERSAI:
                effectiveProvider = TRANSCRIBE_WORKERSAI;
                break;
            case TRANSCRIBE_AUTO:
            default:
                if (!effectiveGeminiKey.isEmpty()) {
                    effectiveProvider = TRANSCRIBE_GEMINI;
                } else if (!invalidOpenAiBase
                        && !normalizedOpenAiBase.isEmpty()
                        && !openAiModel.isEmpty()
                        && !openAiApiKey.isEmpty()) {
                    effectiveProvider = TRANSCRIBE_OPENAI;
                } else {
                    effectiveProvider = TRANSCRIBE_WORKERSAI;
                }
                break;
        }

        return new TranscribeRequestConfig(
                configuredProvider,
                effectiveProvider,
                cfAccountId,
                cfApiToken,
                effectiveGeminiKey,
                nonNull(defaultGeminiModel),
                effectiveGeminiPrompt,
                normalizedOpenAiBase,
                openAiModel,
                openAiApiKey,
                effectiveOpenAiPrompt,
                invalidOpenAiBase,
                epoch
        );
    }

    /**
     * Verifies that a previously captured transcription request snapshot is still valid against
     * both the current {@code configEpoch}, user-selected provider (strictly forbidding
     * {@link #TRANSCRIBE_PREMIUM}), and live credentials/endpoint for its provider so queued tasks
     * never send stale credentials or upload audio to third parties after switching to Telegram.
     */
    public static boolean isRequestConfigStillValid(
            TranscribeRequestConfig captured,
            String defaultGeminiModel,
            String defaultPrompt
    ) {
        if (captured == null || !captured.isThirdPartyAllowed()) {
            return false;
        }
        TranscribeRequestConfig live = captureRequestConfig(defaultGeminiModel, defaultPrompt);
        if (!live.isThirdPartyAllowed()) {
            return false;
        }
        if (captured.getConfigEpoch() != live.getConfigEpoch()) {
            return false;
        }
        if (captured.getConfiguredProvider() != live.getConfiguredProvider()
                || captured.getEffectiveProvider() != live.getEffectiveProvider()) {
            return false;
        }
        switch (captured.getEffectiveProvider()) {
            case TRANSCRIBE_OPENAI:
                return !live.isInvalidCustomBaseUrl()
                        && captured.getOpenAiApiBase().equals(live.getOpenAiApiBase())
                        && captured.getOpenAiModel().equals(live.getOpenAiModel())
                        && captured.getOpenAiApiKey().equals(live.getOpenAiApiKey());
            case TRANSCRIBE_GEMINI:
                return captured.getGeminiApiKey().equals(live.getGeminiApiKey());
            case TRANSCRIBE_WORKERSAI:
            default:
                return captured.getCfAccountId().equals(live.getCfAccountId())
                        && captured.getCfApiToken().equals(live.getCfApiToken());
        }
    }

    public static boolean shouldClearLocalOpenAiApiKeyOnRestore(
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

    public static boolean shouldSkipUnpairedOpenAiApiKeyOnRestore(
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
        return existingLocalUrl != null && !existingLocalUrl.trim().isEmpty();
    }

    public static boolean shouldPromptClearOpenAiKeyOnUrlChange(
            String existingRawUrl,
            String newCandidateUrl,
            String existingApiKey
    ) {
        if (existingApiKey == null || existingApiKey.trim().isEmpty()) {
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

    private static int readInt(Map<String, ?> map, String key, int defaultValue) {
        if (map == null) {
            return defaultValue;
        }
        Object value = map.get(key);
        return value instanceof Number ? ((Number) value).intValue() : defaultValue;
    }

    private static String readString(Map<String, ?> map, String key) {
        if (map == null) {
            return "";
        }
        Object value = map.get(key);
        return value instanceof String ? (String) value : "";
    }

    private static String readTrimmedString(Map<String, ?> map, String key) {
        return readString(map, key).trim();
    }

    private static String nonNull(String value) {
        return value != null ? value : "";
    }
}
