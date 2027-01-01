package io.github.chiyomeow.chiyogram.features.translator;

import org.telegram.messenger.R;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Single authoritative ordered catalog of selectable ChiyoGram translation providers.
 *
 * <p>Shared by translation UI popups, translator settings, and article-provider pickers so
 * display order, resource titles, and article-translation eligibility never drift.
 */
public final class TranslationProviderCatalog {

    public record ProviderEntry(int providerId, int nameResId, boolean supportsArticleTranslation) {
    }

    public static final List<ProviderEntry> ALL_PROVIDERS = Collections.unmodifiableList(Arrays.asList(
            new ProviderEntry(TranslationProviderId.GOOGLE, R.string.ProviderGoogleTranslate, true),
            new ProviderEntry(TranslationProviderId.YANDEX, R.string.ProviderYandexTranslate, true),
            new ProviderEntry(TranslationProviderId.LINGO, R.string.ProviderLingocloud, true),
            new ProviderEntry(TranslationProviderId.MICROSOFT, R.string.ProviderMicrosoftTranslator, true),
            new ProviderEntry(TranslationProviderId.REAL_MICROSOFT, R.string.ProviderRealMicrosoftTranslator, true),
            new ProviderEntry(TranslationProviderId.DEEPL, R.string.ProviderDeepLTranslate, true),
            new ProviderEntry(TranslationProviderId.TELEGRAM, R.string.ProviderTelegramAPI, true),
            new ProviderEntry(TranslationProviderId.TRANSMART, R.string.ProviderTranSmartTranslate, true),
            new ProviderEntry(TranslationProviderId.LLM, R.string.ProviderLLMTranslator, false)
    ));

    public static final List<ProviderEntry> ARTICLE_PROVIDERS;

    static {
        List<ProviderEntry> articleOnly = new ArrayList<>();
        for (ProviderEntry entry : ALL_PROVIDERS) {
            if (entry.supportsArticleTranslation()) {
                articleOnly.add(entry);
            }
        }
        ARTICLE_PROVIDERS = Collections.unmodifiableList(articleOnly);
    }

    private TranslationProviderCatalog() {
    }

    public static ProviderEntry findById(int providerId) {
        for (ProviderEntry entry : ALL_PROVIDERS) {
            if (entry.providerId() == providerId) {
                return entry;
            }
        }
        return null;
    }

    public static int indexOf(List<ProviderEntry> entries, int providerId) {
        if (entries == null) {
            return -1;
        }
        for (int i = 0; i < entries.size(); i++) {
            if (entries.get(i).providerId() == providerId) {
                return i;
            }
        }
        return -1;
    }

    public static int getProviderNameResId(int providerId) {
        ProviderEntry entry = findById(providerId);
        return entry != null ? entry.nameResId() : R.string.ProviderGoogleTranslate;
    }
}
