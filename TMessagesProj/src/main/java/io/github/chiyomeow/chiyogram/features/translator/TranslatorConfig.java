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

    /**
     * Explicit device-local privacy opt-in controlling whether ChiyoGram may automatically fall
     * back to a different translation provider (such as Google Translate) when the user's selected
     * provider fails or hits bulk/rate limits. Defaults to {@code false} (retry current provider
     * only) and uses {@link BackupPolicy#DEVICE_ONLY} so restoring an external settings backup
     * cannot silently enable cross-provider text forwarding.
     */
    public static final ConfigKey.BooleanKey ALLOW_CROSS_PROVIDER_FALLBACK = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            "AllowCrossProviderTranslationFallback",
            false,
            BackupPolicy.DEVICE_ONLY,
            ConfigScope.DEVICE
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
        ConfigRegistry.register(ALLOW_CROSS_PROVIDER_FALLBACK);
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
