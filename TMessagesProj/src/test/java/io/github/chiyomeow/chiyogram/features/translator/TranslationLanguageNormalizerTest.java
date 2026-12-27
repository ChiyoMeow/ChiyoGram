package io.github.chiyomeow.chiyogram.features.translator;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.util.Locale;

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
}
