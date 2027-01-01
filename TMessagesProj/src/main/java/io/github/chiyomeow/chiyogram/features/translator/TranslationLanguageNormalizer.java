package io.github.chiyomeow.chiyogram.features.translator;

import java.util.Locale;

/**
 * Two-layer language code normalization for ChiyoGram translation providers.
 *
 * <p>Layer 1 normalizes arbitrary {@link Locale} / string inputs into an internal canonical code
 * (e.g. {@code "zh-CN"}, {@code "zh-TW"}, {@code "pt-BR"}, {@code "id"}, {@code "auto"}).
 *
 * <p>Layer 2 maps canonical codes to provider-specific wire protocols while explicitly preserving
 * protocol differences between Microsoft Bing (#5: {@code "auto-detect"}, {@code "zh-Hans"}/{@code "zh-Hant"})
 * and Real Microsoft Cognitive (#6: {@code null}, {@code "zh-CN"}/{@code "zh-TW"}).
 */
public final class TranslationLanguageNormalizer {

    public static final String AUTO = "auto";

    private TranslationLanguageNormalizer() {
    }

    /**
     * Layer 1: converts a {@link Locale} into ChiyoGram's canonical language tag.
     */
    public static String toCanonical(Locale locale) {
        if (locale == null) {
            return AUTO;
        }
        String language = locale.getLanguage();
        String country = locale.getCountry();
        if (language == null || language.trim().isEmpty()) {
            return AUTO;
        }
        language = normalizeBaseLanguage(language);
        country = normalizeRegion(country);
        if (country.isEmpty()) {
            return language;
        }
        return language + "-" + country;
    }

    /**
     * Layer 1: normalizes a raw language tag string (e.g. {@code "zh_cn"}, {@code "in"}, {@code "zh-Hant"}).
     */
    public static String toCanonical(String rawCode) {
        if (rawCode == null) {
            return AUTO;
        }
        String trimmed = rawCode.trim();
        if (trimmed.isEmpty() || AUTO.equalsIgnoreCase(trimmed) || "auto-detect".equalsIgnoreCase(trimmed)) {
            return AUTO;
        }
        String normalized = trimmed.replace('_', '-');
        String[] parts = normalized.split("-", 2);
        String lang = normalizeBaseLanguage(parts[0]);
        if (parts.length == 1 || parts[1].trim().isEmpty()) {
            return lang;
        }
        String regionOrScript = parts[1].trim();
        if ("hans".equalsIgnoreCase(regionOrScript)) {
            return "zh".equals(lang) ? "zh-CN" : lang + "-Hans";
        }
        if ("hant".equalsIgnoreCase(regionOrScript)) {
            return "zh".equals(lang) ? "zh-TW" : lang + "-Hant";
        }
        String region = normalizeRegion(regionOrScript);
        return region.isEmpty() ? lang : (lang + "-" + region);
    }

    // ---- Layer 2: Provider-specific wire protocol adapters ----

    public static String toGoogleTarget(String rawTarget) {
        String canonical = toCanonical(rawTarget);
        if (canonical.equalsIgnoreCase("zh") || canonical.equalsIgnoreCase("zh-CN")) {
            return "zh-CN";
        }
        if (canonical.equalsIgnoreCase("zh-TW") || canonical.equalsIgnoreCase("zh-HK")) {
            return "zh-TW";
        }
        return baseLanguageOf(canonical);
    }

    public static String toGoogleSource(String rawSource) {
        String canonical = toCanonical(rawSource);
        return AUTO.equals(canonical) ? AUTO : toGoogleTarget(canonical);
    }

    public static String toDeepLFreeTarget(String rawTarget) {
        String canonical = toCanonical(rawTarget);
        String lower = canonical.toLowerCase(Locale.ROOT);
        switch (lower) {
            case "zh":
            case "zh-cn":
                return "zh-CN";
            case "zh-tw":
            case "zh-hk":
                return "zh-TW";
            case "en-gb":
                return "en-GB";
            case "en-us":
                return "en-US";
            case "pt-br":
                return "pt-BR";
            case "pt-pt":
                return "pt-PT";
            default:
                return baseLanguageOf(canonical);
        }
    }

    public static String toDeepLApiTarget(String rawTarget) {
        String canonical = toCanonical(rawTarget);
        String lower = canonical.toLowerCase(Locale.ROOT);
        switch (lower) {
            case "zh-cn":
                return "ZH-HANS";
            case "zh-tw":
            case "zh-hk":
                return "ZH-HANT";
            default:
                return canonical.toUpperCase(Locale.ROOT);
        }
    }

    /**
     * Microsoft Bing (#5) source wire code: uses {@code "auto-detect"} for auto-detection.
     */
    public static String toMicrosoftBingSource(String rawSource) {
        String canonical = toCanonical(rawSource);
        return AUTO.equals(canonical) ? "auto-detect" : toMicrosoftBingTarget(canonical);
    }

    /**
     * Microsoft Bing (#5) target wire code: uses {@code "zh-Hans"} / {@code "zh-Hant"} and preserves {@code "pt-PT"}.
     */
    public static String toMicrosoftBingTarget(String rawTarget) {
        String canonical = toCanonical(rawTarget);
        String lower = canonical.toLowerCase(Locale.ROOT);
        if ("zh".equals(lower) || "zh-cn".equals(lower)) {
            return "zh-Hans";
        }
        if ("zh-tw".equals(lower) || "zh-hk".equals(lower)) {
            return "zh-Hant";
        }
        if ("pt-pt".equals(lower)) {
            return "pt-PT";
        }
        if ("sr-cyrl".equals(lower)) {
            return "sr-Cyrl";
        }
        if ("sr-latn".equals(lower)) {
            return "sr-Latn";
        }
        return baseLanguageOf(canonical);
    }

    /**
     * Real Microsoft Cognitive (#6) source wire code: uses {@code null} for auto-detection.
     */
    public static String toMicrosoftCognitiveSource(String rawSource) {
        String canonical = toCanonical(rawSource);
        return AUTO.equals(canonical) ? null : toMicrosoftCognitiveTarget(canonical);
    }

    /**
     * Real Microsoft Cognitive (#6) target wire code: uses {@code "zh-CN"} / {@code "zh-TW"}
     * (mapped to {@code zh-Hans} / {@code zh-Hant} on the Cognitive wire API inside the provider)
     * and preserves {@code "pt-PT"}.
     */
    public static String toMicrosoftCognitiveTarget(String rawTarget) {
        String canonical = toCanonical(rawTarget);
        String lower = canonical.toLowerCase(Locale.ROOT);
        if ("zh".equals(lower) || "zh-cn".equals(lower)) {
            return "zh-CN";
        }
        if ("zh-tw".equals(lower) || "zh-hk".equals(lower)) {
            return "zh-TW";
        }
        if ("pt-pt".equals(lower)) {
            return "pt-PT";
        }
        if ("sr-cyrl".equals(lower)) {
            return "sr-Cyrl";
        }
        if ("sr-latn".equals(lower)) {
            return "sr-Latn";
        }
        return baseLanguageOf(canonical);
    }

    public static String toYandexTarget(String rawTarget) {
        String canonical = toCanonical(rawTarget);
        if ("pt-br".equalsIgnoreCase(canonical)) {
            return "pt-BR";
        }
        return baseLanguageOf(canonical);
    }

    private static String normalizeBaseLanguage(String language) {
        String lower = language.trim().toLowerCase(Locale.ROOT);
        if ("in".equals(lower)) {
            return "id";
        }
        return lower;
    }

    private static String normalizeRegion(String region) {
        if (region == null || region.trim().isEmpty()) {
            return "";
        }
        String trimmed = region.trim();
        if ("duang".equalsIgnoreCase(trimmed)) {
            return "CN";
        }
        if (trimmed.length() == 2) {
            return trimmed.toUpperCase(Locale.ROOT);
        }
        if (trimmed.length() == 4) {
            return Character.toUpperCase(trimmed.charAt(0)) + trimmed.substring(1).toLowerCase(Locale.ROOT);
        }
        return trimmed;
    }

    private static String baseLanguageOf(String canonical) {
        int dash = canonical.indexOf('-');
        return dash > 0 ? canonical.substring(0, dash) : canonical;
    }
}
