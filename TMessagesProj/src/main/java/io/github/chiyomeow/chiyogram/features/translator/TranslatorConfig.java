package io.github.chiyomeow.chiyogram.features.translator;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStore;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.core.config.ConfigValueType;
import io.github.chiyomeow.chiyogram.features.translator.formatting.TranslationDisplayPolicy;

/**
 * Single authoritative configuration owner for ChiyoGram translation preferences, provider routing,
 * API keys, per-chat input translation languages, and one-time legacy mode migration.
 *
 * <p>Owning default-provider inspection here keeps {@code features.translator -> features.llm}
 * strictly unidirectional.
 */
public final class TranslatorConfig {

    public static final String KEY_TRANSLATION_PROVIDER = "translationProvider";
    public static final String KEY_ENABLE_SEPARATE_ARTICLE_TRANSLATOR = "EnableSeparateArticleTranslator";
    public static final String KEY_ARTICLE_TRANSLATION_PROVIDER = "ArticleTranslationProvider";
    public static final String KEY_ALLOW_CROSS_PROVIDER_FALLBACK = "AllowCrossProviderTranslationFallback";

    public static final String KEY_TRANSLATE_TO_LANG = "TransToLang";
    public static final String KEY_TRANSLATE_INPUT_LANG = "TransInputToLang";
    public static final String KEY_GOOGLE_CLOUD_TRANSLATE_KEY = "GoogleCloudTransKey";
    public static final String KEY_DEEPL_TRANSLATE_KEY = "DeepLTranslateKey";
    public static final String KEY_PREFERRED_TRANSLATE_TARGET_LANG = "PreferredTranslateTargetLang";
    public static final String KEY_TELEGRAM_UI_AUTO_TRANSLATE = "TelegramUIAutoTranslate";
    public static final String KEY_TRANSLATOR_MODE = "TranslatorMode";
    public static final String KEY_TRANSLATOR_MODE_WITH_ORIGINAL_MIGRATED = "TranslatorModeWithOriginalMigrated";
    public static final String KEY_TRANSLATOR_KEEP_MARKDOWN = "TranslatorKeepMarkdown";
    public static final String KEY_ENABLE_LANGUAGE_DETECTION = "EnableLanguageDetection";
    public static final String KEY_GOOGLE_TRANSLATE_EXP = "GoogleTranslateExp";
    public static final String KEY_KEEP_TRANSLATOR_PREFERENCES = "KeepTranslatorPreferences";

    public static final String PREFIX_TRANSLATE_INPUT_LANG = "translateInputLang_";

    private static final AtomicLong CONFIG_EPOCH = new AtomicLong(1L);

    public static long getConfigEpoch() {
        return CONFIG_EPOCH.get();
    }

    public static long bumpConfigEpoch() {
        return CONFIG_EPOCH.incrementAndGet();
    }

    public static final ConfigKey.IntKey TRANSLATION_PROVIDER = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            KEY_TRANSLATION_PROVIDER,
            TranslationProviderId.GOOGLE,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            TranslationProviderId::isSupportedProvider,
            TranslatorConfig::bumpConfigEpoch
    );

    public static final ConfigKey.BooleanKey ENABLE_SEPARATE_ARTICLE_TRANSLATOR = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_ENABLE_SEPARATE_ARTICLE_TRANSLATOR,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            TranslatorConfig::bumpConfigEpoch
    );

    public static final ConfigKey.IntKey ARTICLE_TRANSLATION_PROVIDER = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            KEY_ARTICLE_TRANSLATION_PROVIDER,
            TranslationProviderId.GOOGLE,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            TranslationProviderId::isValidArticleProvider,
            TranslatorConfig::bumpConfigEpoch
    );

    /**
     * Explicit device-local privacy opt-in controlling whether ChiyoGram may automatically fall
     * back to a different translation provider (such as Google Translate) when the user's selected
     * provider fails or hits bulk/rate limits. Defaults to {@code false} and uses
     * {@link BackupPolicy#DEVICE_ONLY} so restoring an external settings backup cannot silently
     * enable cross-provider text forwarding.
     */
    public static final ConfigKey.BooleanKey ALLOW_CROSS_PROVIDER_FALLBACK = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_ALLOW_CROSS_PROVIDER_FALLBACK,
            false,
            BackupPolicy.DEVICE_ONLY,
            ConfigScope.DEVICE,
            TranslatorConfig::bumpConfigEpoch
    );

    public static final ConfigKey.StringKey TRANSLATE_TO_LANG = ConfigKey.stringKey(
            ConfigStores.STORE_MAIN,
            KEY_TRANSLATE_TO_LANG,
            "",
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            TranslationLocaleUtils::isValidOptionalLanguageCode,
            TranslatorConfig::bumpConfigEpoch
    );

    public static final ConfigKey.StringKey TRANSLATE_INPUT_LANG = ConfigKey.stringKey(
            ConfigStores.STORE_MAIN,
            KEY_TRANSLATE_INPUT_LANG,
            "en",
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            TranslationLocaleUtils::isValidOptionalLanguageCode,
            TranslatorConfig::bumpConfigEpoch
    );

    public static final ConfigKey.StringKey GOOGLE_CLOUD_TRANSLATE_KEY = ConfigKey.stringKey(
            ConfigStores.STORE_MAIN,
            KEY_GOOGLE_CLOUD_TRANSLATE_KEY,
            "",
            BackupPolicy.EXPLICIT_OPT_IN,
            ConfigScope.GLOBAL,
            null,
            TranslatorConfig::bumpConfigEpoch
    );

    public static final ConfigKey.StringKey DEEPL_TRANSLATE_KEY = ConfigKey.stringKey(
            ConfigStores.STORE_MAIN,
            KEY_DEEPL_TRANSLATE_KEY,
            "",
            BackupPolicy.EXPLICIT_OPT_IN,
            ConfigScope.GLOBAL,
            null,
            TranslatorConfig::bumpConfigEpoch
    );

    public static final ConfigKey.StringKey PREFERRED_TRANSLATE_TARGET_LANG = ConfigKey.stringKey(
            ConfigStores.STORE_MAIN,
            KEY_PREFERRED_TRANSLATE_TARGET_LANG,
            "",
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            null
    );

    public static final ConfigKey.BooleanKey TELEGRAM_UI_AUTO_TRANSLATE = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_TELEGRAM_UI_AUTO_TRANSLATE,
            true,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.IntKey TRANSLATOR_MODE = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            KEY_TRANSLATOR_MODE,
            TranslationDisplayPolicy.MODE_WITH_ORIGINAL_OFF,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            v -> v != null
                    && v >= TranslationDisplayPolicy.MODE_WITH_ORIGINAL_OFF
                    && v <= TranslationDisplayPolicy.MODE_WITH_ORIGINAL_ALL
    );

    public static final ConfigKey.BooleanKey TRANSLATOR_MODE_WITH_ORIGINAL_MIGRATED = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_TRANSLATOR_MODE_WITH_ORIGINAL_MIGRATED,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey TRANSLATOR_KEEP_MARKDOWN = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_TRANSLATOR_KEEP_MARKDOWN,
            true,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            TranslatorConfig::bumpConfigEpoch
    );

    public static final ConfigKey.BooleanKey ENABLE_LANGUAGE_DETECTION = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_ENABLE_LANGUAGE_DETECTION,
            true,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey GOOGLE_TRANSLATE_EXP = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_GOOGLE_TRANSLATE_EXP,
            true,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            TranslatorConfig::bumpConfigEpoch
    );

    public static final ConfigKey.BooleanKey KEEP_TRANSLATOR_PREFERENCES = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_KEEP_TRANSLATOR_PREFERENCES,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final List<ConfigKey<?>> ALL_KEYS = Collections.unmodifiableList(Arrays.asList(
            TRANSLATION_PROVIDER,
            ENABLE_SEPARATE_ARTICLE_TRANSLATOR,
            ARTICLE_TRANSLATION_PROVIDER,
            ALLOW_CROSS_PROVIDER_FALLBACK,
            TRANSLATE_TO_LANG,
            TRANSLATE_INPUT_LANG,
            GOOGLE_CLOUD_TRANSLATE_KEY,
            DEEPL_TRANSLATE_KEY,
            PREFERRED_TRANSLATE_TARGET_LANG,
            TELEGRAM_UI_AUTO_TRANSLATE,
            TRANSLATOR_MODE,
            TRANSLATOR_MODE_WITH_ORIGINAL_MIGRATED,
            TRANSLATOR_KEEP_MARKDOWN,
            ENABLE_LANGUAGE_DETECTION,
            GOOGLE_TRANSLATE_EXP,
            KEEP_TRANSLATOR_PREFERENCES
    ));

    public static final List<ConfigKey.StringKey> ALL_API_KEYS = Collections.unmodifiableList(Arrays.asList(
            DEEPL_TRANSLATE_KEY,
            GOOGLE_CLOUD_TRANSLATE_KEY
    ));

    private static final ConfigRegistry.DynamicKeyRule RULE_PER_CHAT_INPUT_LANG =
            new ConfigRegistry.DynamicKeyRule(
                    ConfigStores.STORE_MAIN,
                    "perChatTranslateInputLang",
                    TranslatorConfig::isPerChatInputLangKey,
                    ConfigValueType.STRING,
                    BackupPolicy.NORMAL,
                    ConfigScope.USER_DIALOG,
                    value -> value instanceof String && TranslationLocaleUtils.isValidOptionalLanguageCode((String) value)
            );

    static {
        registerAll();
    }

    private TranslatorConfig() {
    }

    public static void registerAll() {
        for (ConfigKey<?> key : ALL_KEYS) {
            ConfigRegistry.register(key);
        }
        ConfigRegistry.registerDynamicRule(RULE_PER_CHAT_INPUT_LANG);
    }

    /**
     * One-time legacy migration matching {@code NaConfig.fixConfig()}:
     * when {@code TranslatorModeWithOriginalMigrated} is {@code false} and a legacy
     * {@code TranslatorMode} entry already existed, remaps {@code 0 -> 1}, {@code 1 -> 0},
     * {@code else -> 0}, then sets the migration flag to {@code true}. Out-of-range values
     * outside {@code 0..2} are reset to {@code 0}.
     */
    public static void migrateLegacy() {
        ConfigStore store = ConfigStores.main();
        if (!TRANSLATOR_MODE_WITH_ORIGINAL_MIGRATED.get()) {
            if (store.contains(KEY_TRANSLATOR_MODE)) {
                int oldMode = store.getInt(KEY_TRANSLATOR_MODE, TranslationDisplayPolicy.MODE_WITH_ORIGINAL_OFF);
                int migrated;
                if (oldMode == 0) {
                    migrated = TranslationDisplayPolicy.MODE_WITH_ORIGINAL_MANUAL_ONLY;
                } else {
                    migrated = TranslationDisplayPolicy.MODE_WITH_ORIGINAL_OFF;
                }
                store.edit(editor -> {
                    editor.putInt(KEY_TRANSLATOR_MODE, migrated);
                    editor.putBoolean(KEY_TRANSLATOR_MODE_WITH_ORIGINAL_MIGRATED, true);
                });
            } else {
                TRANSLATOR_MODE_WITH_ORIGINAL_MIGRATED.set(true);
            }
        }
        if (store.contains(KEY_TRANSLATOR_MODE)) {
            int current = store.getInt(KEY_TRANSLATOR_MODE, TranslationDisplayPolicy.MODE_WITH_ORIGINAL_OFF);
            if (current < TranslationDisplayPolicy.MODE_WITH_ORIGINAL_OFF
                    || current > TranslationDisplayPolicy.MODE_WITH_ORIGINAL_ALL) {
                TRANSLATOR_MODE.set(TranslationDisplayPolicy.MODE_WITH_ORIGINAL_OFF);
            }
        }
    }

    public static boolean isPerChatInputLangKey(String key) {
        if (key == null || !key.startsWith(PREFIX_TRANSLATE_INPUT_LANG)) {
            return false;
        }
        String suffix = key.substring(PREFIX_TRANSLATE_INPUT_LANG.length());
        if (suffix.isEmpty()) {
            return false;
        }
        int start = 0;
        char first = suffix.charAt(0);
        if (first == '-') {
            if (suffix.length() == 1) {
                return false;
            }
            start = 1;
        } else if (first == '+') {
            return false;
        }
        for (int i = start; i < suffix.length(); i++) {
            char c = suffix.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        try {
            Long.parseLong(suffix);
            return true;
        } catch (NumberFormatException ignore) {
            return false;
        }
    }

    public static String perChatInputLangKey(long chatId) {
        return PREFIX_TRANSLATE_INPUT_LANG + chatId;
    }

    public static String getInputTranslateLangForChat(long chatId) {
        ConfigStore store = ConfigStores.main();
        String key = perChatInputLangKey(chatId);
        if (store.contains(key)) {
            String value = store.getString(key, null);
            if (value != null && TranslationLocaleUtils.isValidOptionalLanguageCode(value)) {
                return value;
            }
        }
        return TRANSLATE_INPUT_LANG.get();
    }

    public static void setInputTranslateLangForChat(long chatId, String langCode) {
        String candidate = langCode != null ? langCode.trim() : "";
        if (!TranslationLocaleUtils.isValidOptionalLanguageCode(candidate)) {
            return;
        }
        ConfigStores.main().putString(perChatInputLangKey(chatId), candidate);
        bumpConfigEpoch();
    }

    public static Locale getInputTranslateLangLocaleForChat(long chatId) {
        return TranslationLocaleUtils.parseLocaleCode(getInputTranslateLangForChat(chatId));
    }

    public static Locale getTargetTranslateLocale() {
        return TranslationLocaleUtils.parseLocaleCode(TRANSLATE_TO_LANG.get());
    }

    public static List<String> getPreferredTranslateTargetLanguages() {
        return TranslationLocaleUtils.parsePreferredTargetLanguages(PREFERRED_TRANSLATE_TARGET_LANG.get());
    }

    public static int getDefaultProvider() {
        return TRANSLATION_PROVIDER.get();
    }

    public static void setDefaultProvider(int providerId) {
        TRANSLATION_PROVIDER.set(providerId);
    }

    public static boolean isLlmDefaultProvider() {
        return getDefaultProvider() == TranslationProviderId.LLM;
    }

    public static boolean isSeparateArticleTranslatorEnabled() {
        return ENABLE_SEPARATE_ARTICLE_TRANSLATOR.get();
    }

    public static void setSeparateArticleTranslatorEnabled(boolean enabled) {
        ENABLE_SEPARATE_ARTICLE_TRANSLATOR.set(enabled);
    }

    public static int getArticleTranslationProvider() {
        return ARTICLE_TRANSLATION_PROVIDER.get();
    }

    public static void setArticleTranslationProvider(int providerId) {
        ARTICLE_TRANSLATION_PROVIDER.set(providerId);
    }

    public static int resolveEffectiveProvider(int requestedProvider) {
        return TranslationProviderId.resolveEffectiveProvider(requestedProvider, getDefaultProvider());
    }

    public static int resolveArticleProvider() {
        if (isSeparateArticleTranslatorEnabled()) {
            return getArticleTranslationProvider();
        }
        return getDefaultProvider();
    }

    public static boolean isCrossProviderFallbackAllowed() {
        return ALLOW_CROSS_PROVIDER_FALLBACK.get();
    }

    public static void setCrossProviderFallbackAllowed(boolean allowed) {
        ALLOW_CROSS_PROVIDER_FALLBACK.set(allowed);
    }

    public static int resolveBulkTranslateProvider(int configuredProvider) {
        int effective = resolveEffectiveProvider(configuredProvider);
        if (effective == TranslationProviderId.DEEPL && isCrossProviderFallbackAllowed()) {
            return TranslationProviderId.GOOGLE;
        }
        return effective;
    }

    /**
     * Resolves the effective translation provider for rich message segments.
     *
     * <p>An explicit user-selected provider (e.g., manual LLM translation) is always honored and
     * never overridden by cross-provider fallback. Only when {@code requestedProvider} is
     * {@link TranslationProviderId#AUTO} (or unsupported) does the global default apply, and only
     * when {@link #isCrossProviderFallbackAllowed()} is explicitly enabled may it route to Google.
     */
    public static int resolveRichMessageProvider(int requestedProvider) {
        if (requestedProvider != TranslationProviderId.AUTO
                && TranslationProviderId.isSupportedProvider(requestedProvider)) {
            return requestedProvider;
        }
        if (isCrossProviderFallbackAllowed()) {
            return TranslationProviderId.GOOGLE;
        }
        return getDefaultProvider();
    }

    public static int resolveRichMessageProvider() {
        return resolveRichMessageProvider(TranslationProviderId.AUTO);
    }
}
