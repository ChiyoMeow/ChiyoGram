package io.github.chiyomeow.chiyogram.features.translator;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import tw.nekomimi.nekogram.config.ConfigItem;
import tw.nekomimi.nekogram.config.LegacyConfigItemAdapter;
import tw.nekomimi.nekogram.helpers.LegacyConfigPolicies;
import tw.nekomimi.nekogram.helpers.SettingsBackupCodec;
import tw.nekomimi.nekogram.translate.Translator;

public class TranslationRoutingTest {

    private Map<String, ConfigStores.InMemoryConfigStore> stores;

    @Before
    public void setUp() {
        stores = new HashMap<>();
        ConfigRegistry.clearForTesting();
        ConfigStores.setFactoryForTesting(name ->
                stores.computeIfAbsent(name, ConfigStores.InMemoryConfigStore::new));
        TranslatorConfig.registerAll();
    }

    @After
    public void tearDown() {
        ConfigRegistry.clearForTesting();
        ConfigStores.resetForTesting();
    }

    @Test
    public void providerIdsMatchLegacyTranslatorConstantsAndRejectDeprecatedSlot2() {
        assertEquals(Translator.providerGoogle, TranslationProviderId.GOOGLE);
        assertEquals(Translator.providerGoogleCN, TranslationProviderId.DEPRECATED_GOOGLE_CN);
        assertEquals(Translator.providerYandex, TranslationProviderId.YANDEX);
        assertEquals(Translator.providerLingo, TranslationProviderId.LINGO);
        assertEquals(Translator.providerMicrosoft, TranslationProviderId.MICROSOFT);
        assertEquals(Translator.providerRealMicrosoft, TranslationProviderId.REAL_MICROSOFT);
        assertEquals(Translator.providerDeepL, TranslationProviderId.DEEPL);
        assertEquals(Translator.providerTelegram, TranslationProviderId.TELEGRAM);
        assertEquals(Translator.providerTranSmart, TranslationProviderId.TRANSMART);
        assertEquals(Translator.providerLLMTranslator, TranslationProviderId.LLM);

        assertFalse(TranslationProviderId.isSupportedProvider(TranslationProviderId.AUTO));
        assertFalse(TranslationProviderId.isSupportedProvider(TranslationProviderId.DEPRECATED_GOOGLE_CN));
        assertFalse(TranslationProviderId.isSupportedProvider(11));
        assertTrue(TranslationProviderId.isSupportedProvider(TranslationProviderId.GOOGLE));
        assertTrue(TranslationProviderId.isSupportedProvider(TranslationProviderId.LLM));

        // Article translation forbids LLM provider.
        assertFalse(TranslationProviderId.isValidArticleProvider(TranslationProviderId.LLM));
        assertFalse(TranslationProviderId.isValidArticleProvider(TranslationProviderId.DEPRECATED_GOOGLE_CN));
        assertTrue(TranslationProviderId.isValidArticleProvider(TranslationProviderId.DEEPL));
    }

    @Test
    public void defaultProviderAndLlmDetectionReadDirectlyFromMainStore() {
        assertEquals(TranslationProviderId.GOOGLE, TranslatorConfig.getDefaultProvider());
        assertFalse(TranslatorConfig.isLlmDefaultProvider());

        TranslatorConfig.setDefaultProvider(TranslationProviderId.LLM);
        assertTrue(TranslatorConfig.isLlmDefaultProvider());
        assertEquals(TranslationProviderId.LLM, ConfigStores.main().getInt("translationProvider", -1));

        // Corrupt/deprecated value in store falls back safely to Google.
        ConfigStores.main().putInt("translationProvider", TranslationProviderId.DEPRECATED_GOOGLE_CN);
        assertEquals(TranslationProviderId.GOOGLE, TranslatorConfig.getDefaultProvider());
        assertFalse(TranslatorConfig.isLlmDefaultProvider());
    }

    @Test
    public void effectiveProviderRoutingSupportsAutoAndExplicitOverride() {
        TranslatorConfig.setDefaultProvider(TranslationProviderId.DEEPL);

        assertEquals(TranslationProviderId.DEEPL,
                TranslatorConfig.resolveEffectiveProvider(TranslationProviderId.AUTO));
        assertEquals(TranslationProviderId.LLM,
                TranslatorConfig.resolveEffectiveProvider(TranslationProviderId.LLM));
        assertEquals(TranslationProviderId.DEEPL,
                TranslatorConfig.resolveEffectiveProvider(TranslationProviderId.DEPRECATED_GOOGLE_CN));
    }

    @Test
    public void articleProviderRoutingHonorsSeparateTranslatorToggle() {
        TranslatorConfig.setDefaultProvider(TranslationProviderId.DEEPL);
        TranslatorConfig.setArticleTranslationProvider(TranslationProviderId.MICROSOFT);
        TranslatorConfig.setSeparateArticleTranslatorEnabled(false);

        assertEquals(TranslationProviderId.DEEPL, TranslatorConfig.resolveArticleProvider());

        TranslatorConfig.setSeparateArticleTranslatorEnabled(true);
        assertEquals(TranslationProviderId.MICROSOFT, TranslatorConfig.resolveArticleProvider());

        assertThrows(IllegalArgumentException.class,
                () -> TranslatorConfig.setArticleTranslationProvider(TranslationProviderId.LLM));
    }

    @Test
    public void legacyConfigItemAdapterPreservesIdentityAndSingleSourceOfTruth() {
        LegacyConfigItemAdapter<Integer> adapter =
                LegacyConfigItemAdapter.forInt(TranslatorConfig.TRANSLATION_PROVIDER);
        ConfigItem asConfigItem = adapter;

        assertSame(adapter, asConfigItem);
        assertEquals(TranslationProviderId.GOOGLE, adapter.Int());

        // Write through new TranslatorConfig -> immediately visible through legacy adapter.
        TranslatorConfig.setDefaultProvider(TranslationProviderId.LLM);
        assertEquals(TranslationProviderId.LLM, adapter.Int());

        // Write through legacy adapter -> immediately visible through TranslatorConfig.
        adapter.setConfigInt(TranslationProviderId.REAL_MICROSOFT);
        assertEquals(TranslationProviderId.REAL_MICROSOFT, TranslatorConfig.getDefaultProvider());
    }

    @Test
    public void backupRegistryAcceptsValidProvidersAndRejectsDeprecatedOrOutOfRangeValues() {
        assertTrue(TranslatorConfig.TRANSLATION_PROVIDER.isValidRawObject(TranslationProviderId.LLM));
        assertFalse(TranslatorConfig.TRANSLATION_PROVIDER.isValidRawObject(TranslationProviderId.DEPRECATED_GOOGLE_CN));
        assertFalse(TranslatorConfig.TRANSLATION_PROVIDER.isValidRawObject(0));
        assertFalse(TranslatorConfig.TRANSLATION_PROVIDER.isValidRawObject(99));

        assertTrue(TranslatorConfig.ARTICLE_TRANSLATION_PROVIDER.isValidRawObject(TranslationProviderId.REAL_MICROSOFT));
        assertFalse(TranslatorConfig.ARTICLE_TRANSLATION_PROVIDER.isValidRawObject(TranslationProviderId.LLM));
    }

    @Test
    public void crossProviderFallbackDefaultsOffAndPreventsSilentGoogleRouting() {
        assertFalse(TranslatorConfig.isCrossProviderFallbackAllowed());
        TranslatorConfig.setDefaultProvider(TranslationProviderId.DEEPL);

        // With fallback disabled (default), bulk DeepL and rich messages respect user's chosen provider.
        assertEquals(TranslationProviderId.DEEPL,
                TranslatorConfig.resolveBulkTranslateProvider(TranslationProviderId.DEEPL));
        assertEquals(TranslationProviderId.DEEPL, TranslatorConfig.resolveRichMessageProvider());

        TranslatorConfig.setDefaultProvider(TranslationProviderId.LLM);
        assertEquals(TranslationProviderId.LLM, TranslatorConfig.resolveRichMessageProvider());
    }

    @Test
    public void crossProviderFallbackOptInEnablesGoogleFallbackForBulkDeepLAndRichMessages() {
        TranslatorConfig.setDefaultProvider(TranslationProviderId.DEEPL);
        TranslatorConfig.setCrossProviderFallbackAllowed(true);

        assertTrue(TranslatorConfig.isCrossProviderFallbackAllowed());
        assertEquals(TranslationProviderId.GOOGLE,
                TranslatorConfig.resolveBulkTranslateProvider(TranslationProviderId.DEEPL));
        assertEquals(TranslationProviderId.MICROSOFT,
                TranslatorConfig.resolveBulkTranslateProvider(TranslationProviderId.MICROSOFT));
        assertEquals(TranslationProviderId.GOOGLE, TranslatorConfig.resolveRichMessageProvider());
    }

    @Test
    public void crossProviderFallbackToggleIsDeviceOnlyAndNeverOverriddenByBackups() {
        assertEquals(BackupPolicy.DEVICE_ONLY, TranslatorConfig.ALLOW_CROSS_PROVIDER_FALLBACK.getBackupPolicy());
        assertEquals(ConfigScope.DEVICE, TranslatorConfig.ALLOW_CROSS_PROVIDER_FALLBACK.getScope());
        assertEquals(
                BackupPolicy.DEVICE_ONLY,
                ConfigRegistry.findBackupPolicy(ConfigStores.STORE_MAIN, "AllowCrossProviderTranslationFallback")
        );

        // Even with includeApiKeys=true, export omits the device-only privacy toggle.
        Map<String, Object> neko = new LinkedHashMap<>();
        neko.put("AllowCrossProviderTranslationFallback", true);
        neko.put("translationProvider", TranslationProviderId.DEEPL);

        String exported = SettingsBackupCodec.exportSettingsToJson(
                store -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(store) ? neko : Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                false,
                0,
                true
        );
        JsonObject exportedNeko = JsonParser.parseString(exported).getAsJsonObject()
                .getAsJsonObject(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertFalse(exportedNeko.has("AllowCrossProviderTranslationFallback"));

        // Importing a crafted backup with AllowCrossProviderTranslationFallback=true is rejected.
        JsonObject craftedBackup = JsonParser.parseString(
                "{\"nkmrcfg\":{\"AllowCrossProviderTranslationFallback\":true,\"translationProvider\":7}}"
        ).getAsJsonObject();
        Map<String, Integer> legacyTypes = new HashMap<>();
        legacyTypes.put("AllowCrossProviderTranslationFallback", SettingsBackupCodec.TYPE_BOOL);
        legacyTypes.put("translationProvider", SettingsBackupCodec.TYPE_INT);

        Map<String, Map<String, Object>> decoded = SettingsBackupCodec.decodeImport(
                craftedBackup,
                legacyTypes,
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                "PushServiceType"
        );
        Map<String, Object> restoredNeko = decoded.get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertFalse(restoredNeko.containsKey("AllowCrossProviderTranslationFallback"));
        assertEquals(TranslationProviderId.DEEPL, restoredNeko.get("translationProvider"));
        assertFalse(TranslatorConfig.isCrossProviderFallbackAllowed());
        assertEquals(TranslationProviderId.DEEPL,
                TranslatorConfig.resolveBulkTranslateProvider(TranslationProviderId.DEEPL));
    }
}
