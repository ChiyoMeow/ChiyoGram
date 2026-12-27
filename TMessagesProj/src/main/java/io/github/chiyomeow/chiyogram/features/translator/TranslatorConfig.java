package io.github.chiyomeow.chiyogram.features.translator;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;

/**
 * Configuration owner for ChiyoGram translation routing and provider selection.
 *
 * <p>Owning default-provider inspection here breaks the legacy circular dependency
 * between {@code llm} and {@code translator}: {@code features.translator -> features.llm}
 * remains strictly unidirectional.
 */
public final class TranslatorConfig {

    public static final ConfigKey.IntKey TRANSLATION_PROVIDER = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            "translationProvider",
            TranslationProviderId.GOOGLE,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            TranslationProviderId::isSupportedProvider
    );

    public static final ConfigKey.BooleanKey ENABLE_SEPARATE_ARTICLE_TRANSLATOR = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            "EnableSeparateArticleTranslator",
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.IntKey ARTICLE_TRANSLATION_PROVIDER = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            "ArticleTranslationProvider",
            TranslationProviderId.GOOGLE,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            TranslationProviderId::isValidArticleProvider
    );

    static {
        registerAll();
    }

    private TranslatorConfig() {
    }

    public static void registerAll() {
        ConfigRegistry.register(TRANSLATION_PROVIDER);
        ConfigRegistry.register(ENABLE_SEPARATE_ARTICLE_TRANSLATOR);
        ConfigRegistry.register(ARTICLE_TRANSLATION_PROVIDER);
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
}
