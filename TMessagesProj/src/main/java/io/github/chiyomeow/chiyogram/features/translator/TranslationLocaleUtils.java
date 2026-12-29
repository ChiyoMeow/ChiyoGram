package io.github.chiyomeow.chiyogram.features.translator;

import org.telegram.messenger.LocaleController;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Pure-Java locale parsing, formatting, preferred-language parsing, and per-provider target code
 * resolution replacing legacy Kotlin extension properties in {@code Translator.kt} and
 * {@code TelegramAPITranslator.convertLanguageCode}.
 */
public final class TranslationLocaleUtils {

    private static final ConcurrentHashMap<String, Locale> LOCALE_CACHE = new ConcurrentHashMap<>();

    private static final Set<String> TELEGRAM_TARGET_LANGUAGES = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "sq", "ar", "am", "az", "ga", "et", "eu", "be", "bg", "is", "pl", "bs", "fa",
            "af", "da", "de", "ru", "fr", "tl", "fi", "fy", "km", "ka", "gu", "kk", "ht",
            "ko", "ha", "nl", "ky", "gl", "ca", "cs", "kn", "co", "hr", "ku", "la", "lv",
            "lo", "lt", "lb", "ro", "mg", "mt", "mr", "ml", "ms", "mk", "mi", "mn", "bn",
            "my", "hmn", "xh", "zu", "ne", "no", "pa", "pt", "ps", "ny", "ja", "sv", "sm",
            "sr", "st", "si", "eo", "sk", "sl", "sw", "gd", "ceb", "so", "tg", "te", "ta",
            "th", "tr", "cy", "ur", "uk", "uz", "es", "iw", "el", "haw", "sd", "hu", "sn",
            "hy", "ig", "it", "yi", "hi", "su", "id", "jw", "en", "yo", "vi", "zh-TW", "zh-CN", "zh"
    )));

    private TranslationLocaleUtils() {
    }

    /**
     * Parses a language/region tag (e.g. {@code "zh-CN"}, {@code "en_US"}, {@code "ja"}) into a
     * {@link Locale}, falling back to {@code LocaleController.getInstance().getCurrentLocale()}
     * (or {@link Locale#getDefault()} on pure JVM) when blank.
     */
    public static Locale parseLocaleCode(String rawCode) {
        return parseLocaleCode(rawCode, TranslationLocaleUtils::resolveCurrentAppLocale);
    }

    public static Locale parseLocaleCode(String rawCode, Supplier<Locale> defaultLocaleSupplier) {
        if (rawCode == null || rawCode.trim().isEmpty()) {
            Locale fallback = defaultLocaleSupplier != null ? defaultLocaleSupplier.get() : null;
            return fallback != null ? fallback : Locale.getDefault();
        }
        return LOCALE_CACHE.computeIfAbsent(rawCode, code -> {
            String[] parts = code.replace('-', '_').split("_");
            if (parts.length == 1) {
                return new Locale(parts[0]);
            }
            return new Locale(parts[0], parts[1]);
        });
    }

    /**
     * Formats a {@link Locale} into legacy {@code locale2code} representation: {@code language} when
     * country is empty, otherwise {@code language-country}.
     */
    public static String formatLocaleCode(Locale locale) {
        if (locale == null) {
            return "";
        }
        String language = locale.getLanguage();
        String country = locale.getCountry();
        if (country == null || country.isEmpty()) {
            return language != null ? language : "";
        }
        return language + "-" + country;
    }

    /**
     * Parses comma-separated preferred target languages (matching legacy
     * {@code NaConfig.updatePreferredTranslateTargetLangList()}).
     */
    public static List<String> parsePreferredTargetLanguages(String rawPreferred) {
        if (rawPreferred == null) {
            return Collections.emptyList();
        }
        String trimmed = rawPreferred.trim();
        if (trimmed.isEmpty()) {
            return Collections.emptyList();
        }
        String[] parts = trimmed.replace('-', '_').split(",");
        if (parts.length == 0 || parts[0].trim().isEmpty()) {
            return Collections.emptyList();
        }
        List<String> out = new ArrayList<>(parts.length);
        for (String part : parts) {
            String normalized = part.trim().toLowerCase(Locale.ROOT);
            if (!normalized.isEmpty()) {
                out.add(normalized);
            }
        }
        return Collections.unmodifiableList(out);
    }

    /**
     * Pure-Java equivalent of {@code TelegramAPITranslator.convertLanguageCode(language, country)}.
     */
    public static String toTelegramLanguageCode(String language, String country) {
        String langLower = language == null ? "" : language.toLowerCase(Locale.ROOT);
        if (country != null && !country.isEmpty()) {
            String countryUpper = country.toUpperCase(Locale.ROOT);
            String combined = langLower + "-" + countryUpper;
            if (TELEGRAM_TARGET_LANGUAGES.contains(combined)) {
                return combined;
            }
            if ("zh".equals(langLower)) {
                if ("DG".equals(countryUpper)) {
                    return "zh-CN";
                }
                if ("ZH-TW".equals(countryUpper) || "HK".equals(countryUpper)) {
                    // Legacy exact match: only "zh-TW" case-insensitively or listed zh-TW/zh-CN above
                    return "ZH-TW".equals(countryUpper) ? "zh-TW" : langLower;
                }
                return langLower;
            }
            return langLower;
        }
        return langLower;
    }

    /**
     * Resolves the wire target language code expected by each provider from a target {@link Locale},
     * matching legacy {@code Translator.translateBase} character-for-character.
     */
    public static String resolveProviderTargetCode(int providerId, Locale targetLocale) {
        Locale effective = targetLocale != null ? targetLocale : Locale.ENGLISH;
        String language = effective.getLanguage();
        String country = effective.getCountry();

        if ("in".equals(language)) {
            language = "id";
        }
        if ("duang".equalsIgnoreCase(country)) {
            country = "CN";
        }
        String countryUpper = country == null ? "" : country.toUpperCase(Locale.ROOT);

        switch (providerId) {
            case TranslationProviderId.DEEPL:
                if ("en".equals(language) && ("GB".equals(countryUpper) || "US".equals(countryUpper))) {
                    return "en-" + countryUpper;
                }
                if ("pt".equals(language) && ("BR".equals(countryUpper) || "PT".equals(countryUpper))) {
                    return "pt-" + countryUpper;
                }
                if ("zh".equals(language) && "CN".equals(countryUpper)) {
                    return "zh-CN";
                }
                if ("zh".equals(language) && ("TW".equals(countryUpper) || "HK".equals(countryUpper))) {
                    return "zh-TW";
                }
                return language;
            case TranslationProviderId.YANDEX:
                if ("pt".equals(language) && "BR".equals(countryUpper)) {
                    return "pt-BR";
                }
                return language;
            case TranslationProviderId.MICROSOFT:
            case TranslationProviderId.REAL_MICROSOFT:
                if ("zh".equals(language)) {
                    if ("CN".equals(countryUpper)) {
                        return "zh-Hans";
                    }
                    if ("TW".equals(countryUpper) || "HK".equals(countryUpper)) {
                        return "zh-Hant";
                    }
                } else if ("pt".equals(language) && "PT".equals(countryUpper)) {
                    return "pt-PT";
                }
                return language;
            case TranslationProviderId.GOOGLE:
                if ("zh".equals(language)) {
                    if ("CN".equals(countryUpper)) {
                        return "zh-CN";
                    }
                    if ("TW".equals(countryUpper) || "HK".equals(countryUpper)) {
                        return "zh-TW";
                    }
                }
                return language;
            case TranslationProviderId.TELEGRAM:
                return toTelegramLanguageCode(language, country);
            default:
                return language;
        }
    }

    /**
     * Formats a saved language tag (e.g. {@code "zh-CN"}, {@code "en_US"}, {@code "ja"}) into a
     * localized human-readable display name, returning {@code null} when the tag is blank.
     * Replaces legacy {@code NekoXConfig.formatLang(String)}.
     */
    public static String formatLanguageDisplayName(String code, Locale displayLocale) {
        if (code == null || code.trim().isEmpty()) {
            return null;
        }
        Locale locale = Locale.forLanguageTag(code.trim().replace('_', '-'));
        Locale effectiveDisplay = displayLocale != null ? displayLocale : resolveCurrentAppLocale();
        return locale.getDisplayName(effectiveDisplay != null ? effectiveDisplay : Locale.getDefault());
    }

    public static Locale resolveCurrentAppLocale() {
        try {
            LocaleController controller = LocaleController.getInstance();
            if (controller != null && controller.getCurrentLocale() != null) {
                return controller.getCurrentLocale();
            }
        } catch (Throwable ignore) {
        }
        return Locale.getDefault();
    }
}
