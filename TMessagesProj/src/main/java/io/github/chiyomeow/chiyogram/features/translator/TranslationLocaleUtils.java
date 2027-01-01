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

    private static final int MAX_LANGUAGE_CODE_LENGTH = 32;

    /**
     * Validates a non-empty language/region tag (e.g. {@code "en"}, {@code "zh-CN"},
     * {@code "zh_TW"}, {@code "zh-Hans"}, {@code "zh-Hans-CN"}, {@code "es-419"}, or legacy
     * {@code "zh_duang"}). Rejects separator-only or missing-language tags such as {@code "-"},
     * {@code "__"}, {@code "_US"}, {@code "en-"}, and values with embedded whitespace or control
     * characters.
     */
    public static boolean isValidLanguageCode(String rawCode) {
        if (rawCode == null || rawCode.isEmpty() || rawCode.length() > MAX_LANGUAGE_CODE_LENGTH) {
            return false;
        }
        String[] parts = rawCode.replace('-', '_').split("_", -1);
        if (parts.length == 0 || parts.length > 3) {
            return false;
        }
        if (!isAsciiLetters(parts[0], 2, 3)) {
            return false;
        }
        if (parts.length == 1) {
            return true;
        }
        if (parts.length == 2) {
            String subtag = parts[1];
            // Accept 2-letter region (CN/US), 3-digit UN M.49 region (419), 4-letter ISO 15924
            // script (Hans/Hant/Cyrl/Latn), or legacy Nekogram/Nagram "duang" variant.
            return isAsciiLetters(subtag, 2, 2)
                    || isAsciiLetters(subtag, 4, 4)
                    || isAsciiDigits(subtag, 3)
                    || "duang".equalsIgnoreCase(subtag);
        }
        // 3-part BCP-47 tag: language + 4-letter script + (2-letter or 3-digit) region
        return isAsciiLetters(parts[1], 4, 4)
                && (isAsciiLetters(parts[2], 2, 2) || isAsciiDigits(parts[2], 3));
    }

    /**
     * Accepts either empty {@code ""} (meaning default/follow-app language) or a valid language
     * code per {@link #isValidLanguageCode(String)}.
     */
    public static boolean isValidOptionalLanguageCode(String rawCode) {
        return rawCode != null && (rawCode.isEmpty() || isValidLanguageCode(rawCode));
    }

    private static boolean isAsciiLetters(String s, int minLen, int maxLen) {
        if (s == null || s.length() < minLen || s.length() > maxLen) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z'))) {
                return false;
            }
        }
        return true;
    }

    private static boolean isAsciiDigits(String s, int exactLen) {
        if (s == null || s.length() != exactLen) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }

    private static Locale resolveFallbackLocale(Supplier<Locale> defaultLocaleSupplier) {
        Locale fallback = defaultLocaleSupplier != null ? defaultLocaleSupplier.get() : null;
        return fallback != null ? fallback : Locale.getDefault();
    }

    /**
     * Parses a language/region tag (e.g. {@code "zh-CN"}, {@code "en_US"}, {@code "ja"}) into a
     * {@link Locale}, falling back to {@code LocaleController.getInstance().getCurrentLocale()}
     * (or {@link Locale#getDefault()} on pure JVM) when blank or malformed.
     */
    public static Locale parseLocaleCode(String rawCode) {
        return parseLocaleCode(rawCode, TranslationLocaleUtils::resolveCurrentAppLocale);
    }

    public static Locale parseLocaleCode(String rawCode, Supplier<Locale> defaultLocaleSupplier) {
        if (rawCode == null) {
            return resolveFallbackLocale(defaultLocaleSupplier);
        }
        String trimmed = rawCode.trim();
        if (trimmed.isEmpty() || !isValidLanguageCode(trimmed)) {
            return resolveFallbackLocale(defaultLocaleSupplier);
        }
        return LOCALE_CACHE.computeIfAbsent(trimmed, code -> {
            String[] parts = code.replace('-', '_').split("_", -1);
            if (parts.length == 1) {
                return new Locale(parts[0]);
            }
            if (parts.length == 2) {
                return new Locale(parts[0], parts[1]);
            }
            try {
                Locale tagLocale = Locale.forLanguageTag(code.replace('_', '-'));
                if (!tagLocale.getLanguage().isEmpty()) {
                    return tagLocale;
                }
            } catch (Throwable ignore) {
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
        if (code == null) {
            return null;
        }
        String trimmed = code.trim();
        if (trimmed.isEmpty() || !isValidLanguageCode(trimmed)) {
            return null;
        }
        Locale locale = Locale.forLanguageTag(trimmed.replace('_', '-'));
        if (locale.getLanguage().isEmpty()) {
            return null;
        }
        Locale effectiveDisplay = displayLocale != null ? displayLocale : resolveCurrentAppLocale();
        String display = locale.getDisplayName(effectiveDisplay != null ? effectiveDisplay : Locale.getDefault());
        return (display == null || display.trim().isEmpty()) ? null : display;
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
