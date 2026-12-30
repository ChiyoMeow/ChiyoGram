package io.github.chiyomeow.chiyogram.features.translator;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.features.translator.formatting.TranslationDisplayPolicy;
import io.github.chiyomeow.chiyogram.settings.backup.LegacyConfigPolicies;
import io.github.chiyomeow.chiyogram.settings.backup.SettingsBackupCodec;

/**
 * Phase 5C.2 Step 01 offline JVM behavior baseline freezing translator provider catalog,
 * physical keys, backup policies, display separator/mode semantics, language conversions,
 * routing decisions, and one-time {@code TranslatorMode} migration contracts before replacing
 * the legacy Kotlin coroutine translation pipeline.
 */
public class Phase5C2BehaviorBaselineTest {

    private ConfigStores.InMemoryConfigStore mainStore;

    @Before
    public void setUp() {
        mainStore = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAIN);
        ConfigStores.setFactoryForTesting(name -> mainStore);
        ConfigRegistry.clearForTesting();
        TranslatorConfig.registerAll();
        LegacyConfigPolicies.registerAll();
    }

    @After
    public void tearDown() {
        ConfigRegistry.clearForTesting();
        ConfigStores.resetForTesting();
    }

    @Test
    public void providerCatalogOrderAndArticleEligibilityRemainFrozen() {
        int[] expectedIds = new int[]{
                TranslationProviderId.GOOGLE,
                TranslationProviderId.YANDEX,
                TranslationProviderId.LINGO,
                TranslationProviderId.MICROSOFT,
                TranslationProviderId.REAL_MICROSOFT,
                TranslationProviderId.DEEPL,
                TranslationProviderId.TELEGRAM,
                TranslationProviderId.TRANSMART,
                TranslationProviderId.LLM
        };
        java.util.List<TranslationProviderCatalog.ProviderEntry> catalogProviders = TranslationProviderCatalog.ALL_PROVIDERS;
        assertEquals(expectedIds.length, catalogProviders.size());
        int[] actualIds = new int[catalogProviders.size()];
        for (int i = 0; i < catalogProviders.size(); i++) {
            actualIds[i] = catalogProviders.get(i).providerId();
            assertTrue(TranslationProviderId.isSupportedProvider(actualIds[i]));
        }
        assertArrayEquals(expectedIds, actualIds);

        // Deprecated provider 2 must remain unsupported; article translator excludes LLM (#10).
        assertFalse(TranslationProviderId.isSupportedProvider(2));
        assertFalse(TranslationProviderId.isValidArticleProvider(TranslationProviderId.LLM));
        assertTrue(TranslationProviderId.isValidArticleProvider(TranslationProviderId.GOOGLE));
        assertTrue(TranslationProviderId.isValidArticleProvider(TranslationProviderId.DEEPL));
        assertTrue(TranslationProviderId.isValidArticleProvider(TranslationProviderId.TELEGRAM));
    }

    @Test
    public void translationDisplayModeAndSeparatorContractsAreFrozen() {
        assertEquals(1, TranslationDisplayPolicy.MODE_WITH_ORIGINAL_MANUAL_ONLY);
        assertEquals(2, TranslationDisplayPolicy.MODE_WITH_ORIGINAL_ALL);
        assertEquals("\n\n--------\n\n", TranslationDisplayPolicy.TRANSLATION_SEPARATOR);

        // Mode 0 (off): never keep original.
        assertFalse(TranslationDisplayPolicy.shouldKeepOriginalForManualTranslation(0));
        assertFalse(TranslationDisplayPolicy.shouldKeepOriginalForDisplay(0, true, false));
        assertFalse(TranslationDisplayPolicy.shouldKeepOriginalForDisplay(0, false, true));

        // Mode 1 (manual only): keep original for manual translations only.
        assertTrue(TranslationDisplayPolicy.shouldKeepOriginalForManualTranslation(1));
        assertTrue(TranslationDisplayPolicy.shouldKeepOriginalForDisplay(1, true, false));
        assertFalse(TranslationDisplayPolicy.shouldKeepOriginalForDisplay(1, false, true));

        // Mode 2 (all): keep original for both manual and auto translations.
        assertTrue(TranslationDisplayPolicy.shouldKeepOriginalForManualTranslation(2));
        assertTrue(TranslationDisplayPolicy.shouldKeepOriginalForDisplay(2, true, false));
        assertTrue(TranslationDisplayPolicy.shouldKeepOriginalForDisplay(2, false, true));
        assertFalse(TranslationDisplayPolicy.shouldKeepOriginalForDisplay(2, false, false));
    }

    @Test
    public void languageNormalizationAndTelegramLanguageCodesRemainFrozen() {
        // Canonical normalization (in -> id, duang -> CN, script tags).
        assertEquals("id", TranslationLanguageNormalizer.toCanonical(new Locale("in")));
        assertEquals("zh-CN", TranslationLanguageNormalizer.toCanonical("zh_CN"));
        assertEquals("zh-CN", TranslationLanguageNormalizer.toCanonical("zh-Hans"));
        assertEquals("zh-TW", TranslationLanguageNormalizer.toCanonical("zh-Hant"));
        assertEquals("zh-TW", TranslationLanguageNormalizer.toGoogleTarget("zh-HK"));

        // Provider-specific wire protocol codes.
        assertEquals("en-GB", TranslationLanguageNormalizer.toDeepLFreeTarget("en-GB"));
        assertEquals("en-US", TranslationLanguageNormalizer.toDeepLFreeTarget("en-US"));
        assertEquals("pt-BR", TranslationLanguageNormalizer.toDeepLFreeTarget("pt-BR"));
        assertEquals("pt-PT", TranslationLanguageNormalizer.toDeepLFreeTarget("pt-PT"));
        assertEquals("ZH-HANS", TranslationLanguageNormalizer.toDeepLApiTarget("zh-CN"));
        assertEquals("ZH-HANT", TranslationLanguageNormalizer.toDeepLApiTarget("zh-TW"));
        assertEquals("pt-BR", TranslationLanguageNormalizer.toYandexTarget("pt-BR"));
        assertEquals("auto-detect", TranslationLanguageNormalizer.toMicrosoftBingSource("auto"));
        assertEquals("zh-Hans", TranslationLanguageNormalizer.toMicrosoftBingTarget("zh-CN"));
        assertEquals("zh-Hant", TranslationLanguageNormalizer.toMicrosoftBingTarget("zh-HK"));
        assertEquals("pt-PT", TranslationLanguageNormalizer.toMicrosoftBingTarget("pt-PT"));
        assertEquals(null, TranslationLanguageNormalizer.toMicrosoftCognitiveSource("auto"));
        assertEquals("zh-CN", TranslationLanguageNormalizer.toMicrosoftCognitiveTarget("zh-CN"));
        assertEquals("zh-TW", TranslationLanguageNormalizer.toMicrosoftCognitiveTarget("zh-TW"));
    }

    @Test
    public void routingContractsAcrossAutoManualArticlePollAndRichMessagesRemainFrozen() {
        // Defaults: provider=Google(1), separateArticle=false, articleProvider=Google(1), fallback=false.
        assertEquals(TranslationProviderId.GOOGLE, TranslatorConfig.getDefaultProvider());
        assertFalse(TranslatorConfig.isSeparateArticleTranslatorEnabled());
        assertEquals(TranslationProviderId.GOOGLE, TranslatorConfig.resolveArticleProvider());
        assertFalse(TranslatorConfig.isCrossProviderFallbackAllowed());

        // Separate article translator overrides default when enabled.
        TranslatorConfig.setDefaultProvider(TranslationProviderId.LLM);
        assertEquals(TranslationProviderId.LLM, TranslatorConfig.resolveArticleProvider());
        TranslatorConfig.setSeparateArticleTranslatorEnabled(true);
        TranslatorConfig.setArticleTranslationProvider(TranslationProviderId.DEEPL);
        assertEquals(TranslationProviderId.DEEPL, TranslatorConfig.resolveArticleProvider());

        // Bulk/poll/article DeepL stays DeepL when cross-provider fallback is OFF, switches to Google when ON.
        assertEquals(TranslationProviderId.DEEPL,
                TranslatorConfig.resolveBulkTranslateProvider(TranslationProviderId.DEEPL));
        TranslatorConfig.setCrossProviderFallbackAllowed(true);
        assertEquals(TranslationProviderId.GOOGLE,
                TranslatorConfig.resolveBulkTranslateProvider(TranslationProviderId.DEEPL));

        // Explicit manual provider ALWAYS overrides default and cross-provider fallback for rich messages.
        assertEquals(TranslationProviderId.LLM,
                TranslatorConfig.resolveRichMessageProvider(TranslationProviderId.LLM));
        assertEquals(TranslationProviderId.GOOGLE,
                TranslatorConfig.resolveRichMessageProvider(TranslationProviderId.AUTO));
        TranslatorConfig.setCrossProviderFallbackAllowed(false);
        assertEquals(TranslationProviderId.LLM,
                TranslatorConfig.resolveRichMessageProvider(TranslationProviderId.AUTO));
    }

    @Test
    public void translatorSecretsAndPerChatInputLangBackupPoliciesRemainProtected() {
        assertEquals(BackupPolicy.DEVICE_ONLY,
                ConfigRegistry.findBackupPolicy(ConfigStores.STORE_MAIN, "AllowCrossProviderTranslationFallback"));
        assertEquals(BackupPolicy.EXPLICIT_OPT_IN,
                ConfigRegistry.findBackupPolicy(ConfigStores.STORE_MAIN, "DeepLTranslateKey"));
        assertEquals(BackupPolicy.EXPLICIT_OPT_IN,
                ConfigRegistry.findBackupPolicy(ConfigStores.STORE_MAIN, "GoogleCloudTransKey"));
        assertEquals(BackupPolicy.NORMAL,
                ConfigRegistry.findBackupPolicy(ConfigStores.STORE_MAIN, "translateInputLang_-100123456"));
        assertEquals(BackupPolicy.NORMAL,
                ConfigRegistry.findBackupPolicy(ConfigStores.STORE_MAIN, "translateInputLang_98765"));

        // Default backup export (includeApiKeys=false) MUST strip secrets and DEVICE_ONLY fallback flag,
        // while preserving per-chat signed long input language preferences.
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("translationProvider", TranslationProviderId.DEEPL);
        source.put("DeepLTranslateKey", "deepl-secret-key:fx");
        source.put("GoogleCloudTransKey", "google-cloud-secret");
        source.put("AllowCrossProviderTranslationFallback", true);
        source.put("translateInputLang_-100123456", "ja");
        source.put("translateInputLang_42", "zh-CN");

        String exported = SettingsBackupCodec.exportSettingsToJson(
                store -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(store) ? source : Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                false,
                0,
                false
        );
        JsonObject root = JsonParser.parseString(exported).getAsJsonObject();
        JsonObject neko = root.getAsJsonObject(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertNotNull(neko);
        assertFalse(neko.has("DeepLTranslateKey"));
        assertFalse(neko.has("GoogleCloudTransKey"));
        assertFalse(neko.has("AllowCrossProviderTranslationFallback"));
        assertEquals("ja", neko.get("translateInputLang_-100123456").getAsString());
        assertEquals("zh-CN", neko.get("translateInputLang_42").getAsString());

        // Import rejects DEVICE_ONLY fallback flag while restoring per-chat input language keys.
        JsonObject crafted = JsonParser.parseString("{"
                + "\"nkmrcfg\":{"
                + "\"AllowCrossProviderTranslationFallback\":true,"
                + "\"translateInputLang_-100123456\":\"ja\","
                + "\"translateInputLang_42\":\"zh-CN\""
                + "}}").getAsJsonObject();
        Map<String, Object> restored = SettingsBackupCodec.decodeImport(
                crafted, new HashMap<>(), LegacyConfigPolicies.getDeviceSpecificPushKeys(), "PushServiceType")
                .get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertFalse(restored.containsKey("AllowCrossProviderTranslationFallback"));
        assertEquals("ja", restored.get("translateInputLang_-100123456"));
        assertEquals("zh-CN", restored.get("translateInputLang_42"));
    }
}
