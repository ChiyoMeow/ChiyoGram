package io.github.chiyomeow.chiyogram.features.translator.ui;

import static org.telegram.messenger.LocaleController.getString;

import android.view.View;

import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

import io.github.chiyomeow.chiyogram.features.translator.TranslationLocaleUtils;
import io.github.chiyomeow.chiyogram.features.translator.TranslationProviderCatalog;
import io.github.chiyomeow.chiyogram.features.translator.TranslatorConfig;
import io.github.chiyomeow.chiyogram.ui.dialogs.PopupBuilder;

/**
 * Pure-Java provider and target-language popup selectors replacing legacy
 * {@code Translator.showProviderSelect} and {@code Translator.showTargetLangSelect}.
 */
public final class TranslationSelectorPopups {

    private static final Locale[] AVAILABLE_LOCALE_LIST;
    private static final List<String> FIRST_LEVEL_TARGET_LANGUAGE_CODES = List.of("ja");

    static {
        Locale[] locales = Locale.getAvailableLocales();
        Arrays.sort(locales, Comparator.comparing(Locale::toString));
        AVAILABLE_LOCALE_LIST = locales;
    }

    private TranslationSelectorPopups() {
    }

    public static void showProviderSelect(View anchor, IntConsumer onSelected) {
        showProviderSelect(anchor, TranslationProviderCatalog.ALL_PROVIDERS, onSelected);
    }

    public static void showArticleProviderSelect(View anchor, IntConsumer onSelected) {
        showProviderSelect(anchor, TranslationProviderCatalog.ARTICLE_PROVIDERS, onSelected);
    }

    public static void showProviderSelect(
            View anchor,
            List<TranslationProviderCatalog.ProviderEntry> providers,
            IntConsumer onSelected
    ) {
        if (anchor == null || providers == null || providers.isEmpty()) {
            return;
        }
        PopupBuilder builder = new PopupBuilder(anchor);
        CharSequence[] itemNames = new CharSequence[providers.size()];
        for (int i = 0; i < providers.size(); i++) {
            itemNames[i] = getString(providers.get(i).nameResId());
        }
        builder.setItems(itemNames, (index, text) -> {
            if (onSelected != null && index >= 0 && index < providers.size()) {
                onSelected.accept(providers.get(index).providerId());
            }
        });
        builder.show();
    }

    public static void showTargetLangSelect(View anchor, Consumer<Locale> onSelected) {
        showTargetLangSelect(anchor, false, false, onSelected);
    }

    public static void showTargetLangSelect(View anchor, boolean input, Consumer<Locale> onSelected) {
        showTargetLangSelect(anchor, input, false, onSelected);
    }

    public static void showTargetLangSelect(
            View anchor,
            boolean input,
            boolean full,
            Consumer<Locale> onSelected
    ) {
        if (anchor == null) {
            return;
        }
        PopupBuilder builder = new PopupBuilder(anchor);

        List<Locale> locales = new ArrayList<>();
        if (full) {
            for (Locale locale : AVAILABLE_LOCALE_LIST) {
                if (locale.getVariant() == null || locale.getVariant().trim().isEmpty()) {
                    locales.add(locale);
                }
            }
        } else {
            LinkedHashSet<String> codes = new LinkedHashSet<>();
            for (LocaleController.LocaleInfo info : LocaleController.getInstance().languages) {
                if (info == null || info.pluralLangCode == null) {
                    continue;
                }
                if (!info.pluralLangCode.toLowerCase(Locale.ROOT).contains("duang")) {
                    codes.add(info.pluralLangCode);
                }
            }
            for (String code : codes) {
                locales.add(TranslationLocaleUtils.parseLocaleCode(code));
            }
        }

        Locale firstLocale = input
                ? Locale.ENGLISH
                : LocaleController.getInstance().getCurrentLocale();
        locales.remove(firstLocale);
        locales.add(0, firstLocale);

        List<Locale> preferredLocales = new ArrayList<>();
        for (String lang : TranslatorConfig.getPreferredTranslateTargetLanguages()) {
            try {
                preferredLocales.add(TranslationLocaleUtils.parseLocaleCode(lang));
            } catch (Exception e) {
                FileLog.e(e);
            }
        }
        if (!preferredLocales.isEmpty()) {
            Set<Locale> preferredSet = new HashSet<>(preferredLocales);
            locales.removeAll(preferredSet);
            locales.addAll(1, preferredLocales);
        }

        if (!full) {
            List<Locale> firstLevelLocales = new ArrayList<>();
            for (String code : FIRST_LEVEL_TARGET_LANGUAGE_CODES) {
                Locale parsed = TranslationLocaleUtils.parseLocaleCode(code);
                if (!parsed.equals(firstLocale) && !preferredLocales.contains(parsed)) {
                    firstLevelLocales.add(parsed);
                }
            }
            if (!firstLevelLocales.isEmpty()) {
                locales.removeAll(firstLevelLocales);
                locales.addAll(firstLevelLocales);
            }
        }

        Locale currentLocale = LocaleController.getInstance().getCurrentLocale();
        CharSequence[] localeNames = new CharSequence[full ? locales.size() : locales.size() + 1];
        for (int i = 0; i < locales.size(); i++) {
            String displayName = locales.get(i).getDisplayName(currentLocale);
            if (i == 0) {
                localeNames[i] = getString(R.string.Default) + " ( " + displayName + " )";
            } else if (i <= preferredLocales.size()) {
                localeNames[i] = "⭐ " + displayName;
            } else {
                localeNames[i] = displayName;
            }
        }
        if (!full) {
            localeNames[localeNames.length - 1] = getString(R.string.More);
        }

        builder.setItems(localeNames, (index, text) -> {
            if (!full && index == locales.size()) {
                showTargetLangSelect(anchor, input, true, onSelected);
            } else if (onSelected != null && index >= 0 && index < locales.size()) {
                onSelected.accept(locales.get(index));
            }
        });
        builder.show();
    }
}
