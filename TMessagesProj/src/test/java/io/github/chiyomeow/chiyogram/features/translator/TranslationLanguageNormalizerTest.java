package io.github.chiyomeow.chiyogram.features.translator;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.Locale;

import io.github.chiyomeow.chiyogram.features.translator.formatting.TranslationDisplayPolicy;
import tw.nekomimi.nekogram.helpers.MessageHelper;

public class TranslationLanguageNormalizerTest {

    @Test
    public void layerOneNormalizesLegacyCodesLocalesAndChineseScripts() {
        assertEquals("auto", TranslationLanguageNormalizer.toCanonical((String) null));
        assertEquals("auto", TranslationLanguageNormalizer.toCanonical("  "));
        assertEquals("auto", TranslationLanguageNormalizer.toCanonical("auto-detect"));
        assertEquals("id", TranslationLanguageNormalizer.toCanonical("in"));
        assertEquals("zh-CN", TranslationLanguageNormalizer.toCanonical(new Locale("zh", "duang")));
        assertEquals("zh-CN", TranslationLanguageNormalizer.toCanonical("zh_Hans"));
        assertEquals("zh-TW", TranslationLanguageNormalizer.toCanonical("zh-Hant"));
        assertEquals("pt-BR", TranslationLanguageNormalizer.toCanonical("pt_br"));
    }

    @Test
    public void keepsMicrosoftBingAndRealMicrosoftCognitiveProtocolsDistinct() {
        // Provider 5 (Microsoft Bing): auto -> "auto-detect", zh-CN -> "zh-Hans", zh-TW -> "zh-Hant".
        assertEquals("auto-detect", TranslationLanguageNormalizer.toMicrosoftBingSource("auto"));
        assertEquals("zh-Hans", TranslationLanguageNormalizer.toMicrosoftBingTarget("zh"));
        assertEquals("zh-Hans", TranslationLanguageNormalizer.toMicrosoftBingTarget("zh-CN"));
        assertEquals("zh-Hant", TranslationLanguageNormalizer.toMicrosoftBingTarget("zh-TW"));
        assertEquals("zh-Hant", TranslationLanguageNormalizer.toMicrosoftBingTarget("zh-HK"));
        assertEquals("pt-PT", TranslationLanguageNormalizer.toMicrosoftBingTarget("pt-PT"));

        // Provider 6 (Real Microsoft Cognitive): auto -> null, zh-CN -> "zh-CN", zh-TW -> "zh-TW".
        assertNull(TranslationLanguageNormalizer.toMicrosoftCognitiveSource("auto"));
        assertEquals("zh-CN", TranslationLanguageNormalizer.toMicrosoftCognitiveTarget("zh"));
        assertEquals("zh-CN", TranslationLanguageNormalizer.toMicrosoftCognitiveTarget("zh-Hans"));
        assertEquals("zh-TW", TranslationLanguageNormalizer.toMicrosoftCognitiveTarget("zh-Hant"));
        assertEquals("zh-TW", TranslationLanguageNormalizer.toMicrosoftCognitiveTarget("zh-HK"));
        assertEquals("pt-PT", TranslationLanguageNormalizer.toMicrosoftCognitiveTarget("pt-PT"));
    }

    @Test
    public void mapsDeepLFreeAndOfficialApiTargetsSeparately() {
        assertEquals("zh-CN", TranslationLanguageNormalizer.toDeepLFreeTarget("zh-Hans"));
        assertEquals("zh-TW", TranslationLanguageNormalizer.toDeepLFreeTarget("zh-HK"));
        assertEquals("en-GB", TranslationLanguageNormalizer.toDeepLFreeTarget("en_gb"));
        assertEquals("pt-BR", TranslationLanguageNormalizer.toDeepLFreeTarget("pt_br"));

        assertEquals("ZH-HANS", TranslationLanguageNormalizer.toDeepLApiTarget("zh-CN"));
        assertEquals("ZH-HANT", TranslationLanguageNormalizer.toDeepLApiTarget("zh-TW"));
        assertEquals("EN-US", TranslationLanguageNormalizer.toDeepLApiTarget("en-US"));
    }

    @Test
    public void mapsGoogleAndYandexTargetsAccurately() {
        assertEquals("zh-CN", TranslationLanguageNormalizer.toGoogleTarget("zh"));
        assertEquals("zh-TW", TranslationLanguageNormalizer.toGoogleTarget("zh-HK"));
        assertEquals("en", TranslationLanguageNormalizer.toGoogleTarget("en-US"));
        assertEquals("auto", TranslationLanguageNormalizer.toGoogleSource(""));

        assertEquals("pt-BR", TranslationLanguageNormalizer.toYandexTarget("pt-BR"));
        assertEquals("pt", TranslationLanguageNormalizer.toYandexTarget("pt-PT"));
    }

    @Test
    public void displayPolicyAndLocaleUtilitiesMatchLegacyCharacterForCharacter() {
        assertEquals("\n\n--------\n\n", TranslationDisplayPolicy.TRANSLATION_SEPARATOR);
        assertFalse(TranslationDisplayPolicy.shouldKeepOriginalForManualTranslation(0));
        assertTrue(TranslationDisplayPolicy.shouldKeepOriginalForManualTranslation(1));
        assertTrue(TranslationDisplayPolicy.shouldKeepOriginalForManualTranslation(2));
        assertFalse(TranslationDisplayPolicy.shouldKeepOriginalForDisplay(1, false, true));
        assertTrue(TranslationDisplayPolicy.shouldKeepOriginalForDisplay(2, false, true));

        assertEquals("Original\n\n--------\n\nTranslated",
                TranslationDisplayPolicy.buildTranslatedDisplayText("Original", "Translated", true));
        assertEquals("Original\n\n--------\n\nTranslated",
                MessageHelper.buildTranslatedDisplayText("Original", "Translated", true));
        assertEquals("Translated",
                TranslationDisplayPolicy.buildTranslatedDisplayText("Original", "Translated", false));
        assertEquals("Original",
                TranslationDisplayPolicy.buildTranslatedDisplayText("Original", "", true));
        assertEquals("Translated",
                TranslationDisplayPolicy.buildTranslatedDisplayText("", "Translated", true));

        // Locale parsing & formatting.
        Locale fallback = Locale.JAPANESE;
        assertEquals(fallback, TranslationLocaleUtils.parseLocaleCode("", () -> fallback));
        assertEquals(fallback, TranslationLocaleUtils.parseLocaleCode("   ", () -> fallback));
        assertEquals(new Locale("zh", "CN"), TranslationLocaleUtils.parseLocaleCode("zh-CN", () -> fallback));
        assertEquals(new Locale("zh", "TW"), TranslationLocaleUtils.parseLocaleCode("zh_TW", () -> fallback));
        assertEquals("zh-CN", TranslationLocaleUtils.formatLocaleCode(new Locale("zh", "CN")));
        assertEquals("ja", TranslationLocaleUtils.formatLocaleCode(Locale.JAPANESE));

        // Preferred target languages list.
        assertEquals(Arrays.asList("ja", "zh_cn", "en_us"),
                TranslationLocaleUtils.parsePreferredTargetLanguages(" ja , zh-CN , en_US "));
        assertEquals(Collections.emptyList(),
                TranslationLocaleUtils.parsePreferredTargetLanguages("   "));

        // Telegram target language conversion & resolveProviderTargetCode across all providers.
        assertEquals("zh-CN", TranslationLocaleUtils.toTelegramLanguageCode("zh", "CN"));
        assertEquals("zh-TW", TranslationLocaleUtils.toTelegramLanguageCode("zh", "TW"));
        assertEquals("zh-CN", TranslationLocaleUtils.toTelegramLanguageCode("zh", "DG"));
        assertEquals("zh", TranslationLocaleUtils.toTelegramLanguageCode("zh", "SG"));
        assertEquals("en", TranslationLocaleUtils.toTelegramLanguageCode("en", "US"));

        assertEquals("id", TranslationLocaleUtils.resolveProviderTargetCode(TranslationProviderId.GOOGLE, new Locale("in")));
        assertEquals("zh-CN", TranslationLocaleUtils.resolveProviderTargetCode(TranslationProviderId.GOOGLE, new Locale("zh", "duang")));
        assertEquals("zh-TW", TranslationLocaleUtils.resolveProviderTargetCode(TranslationProviderId.GOOGLE, new Locale("zh", "HK")));
        assertEquals("zh-Hans", TranslationLocaleUtils.resolveProviderTargetCode(TranslationProviderId.MICROSOFT, new Locale("zh", "CN")));
        assertEquals("zh-Hant", TranslationLocaleUtils.resolveProviderTargetCode(TranslationProviderId.REAL_MICROSOFT, new Locale("zh", "HK")));
        assertEquals("pt-PT", TranslationLocaleUtils.resolveProviderTargetCode(TranslationProviderId.MICROSOFT, new Locale("pt", "PT")));
        assertEquals("en-GB", TranslationLocaleUtils.resolveProviderTargetCode(TranslationProviderId.DEEPL, new Locale("en", "GB")));
        assertEquals("pt-BR", TranslationLocaleUtils.resolveProviderTargetCode(TranslationProviderId.YANDEX, new Locale("pt", "BR")));
        assertEquals("zh-CN", TranslationLocaleUtils.resolveProviderTargetCode(TranslationProviderId.TELEGRAM, new Locale("zh", "CN")));
    }

    @Test
    public void malformedLocaleCodesFallbackSafelyWithoutCrashingOrReturningBlankLanguage() {
        Locale fallback = Locale.GERMAN;
        String[] malformed = {
                "-", "--", "_", "__", "-_", "_US", "-CN", "en-", "en_", "en__US",
                "zh--CN", "123", "a", "too_long_language", "en/US", "en\nUS", "en US"
        };
        for (String bad : malformed) {
            assertFalse("Malformed code must fail isValidLanguageCode: " + bad,
                    TranslationLocaleUtils.isValidLanguageCode(bad));
            assertFalse("Malformed code must fail isValidOptionalLanguageCode: " + bad,
                    TranslationLocaleUtils.isValidOptionalLanguageCode(bad));
            assertEquals("Malformed code must safely fall back without throwing: " + bad,
                    fallback, TranslationLocaleUtils.parseLocaleCode(bad, () -> fallback));
            assertNull("Malformed code must return null display name: " + bad,
                    TranslationLocaleUtils.formatLanguageDisplayName(bad, Locale.ENGLISH));
        }

        // Valid tags including 2-letter, 3-letter, script, region, UN M.49, and legacy zh_duang
        String[] valid = {"en", "ja", "in", "iw", "ceb", "zh-CN", "zh_TW", "zh-Hans", "zh-Hans-CN", "es-419", "zh_duang"};
        for (String good : valid) {
            assertTrue("Valid code must pass isValidLanguageCode: " + good,
                    TranslationLocaleUtils.isValidLanguageCode(good));
            assertTrue("Valid code must pass isValidOptionalLanguageCode: " + good,
                    TranslationLocaleUtils.isValidOptionalLanguageCode(good));
            Locale parsed = TranslationLocaleUtils.parseLocaleCode(good, () -> fallback);
            assertFalse("Parsed locale must have non-empty language for: " + good, parsed.getLanguage().isEmpty());
        }
        assertTrue(TranslationLocaleUtils.isValidOptionalLanguageCode(""));
        assertFalse(TranslationLocaleUtils.isValidLanguageCode(""));
        assertEquals(new Locale("zh", "duang"), TranslationLocaleUtils.parseLocaleCode("zh_duang", () -> fallback));
    }
}
