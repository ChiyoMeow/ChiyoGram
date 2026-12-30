package io.github.chiyomeow.chiyogram.features.translator;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.settings.backup.LegacyConfigPolicies;

/**
 * Unit tests for Phase 5C.2 Step 03: full {@link TranslatorConfig} physical key migration,
 * single-source registration with {@link LegacyConfigPolicies}, one-time {@code TranslatorMode}
 * legacy migration, per-chat input language storage, preferred target language refresh, and
 * {@link TranslationProviderCatalog}.
 */
public class TranslatorConfigAndCatalogTest {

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
    public void allSixteenTranslatorKeysAndDynamicInputRuleRegisterCleanlyWithExactDefaults() {
        assertEquals(16, TranslatorConfig.ALL_KEYS.size());
        for (ConfigKey<?> key : TranslatorConfig.ALL_KEYS) {
            assertNotNull("Key must be registered: " + key.getKey(),
                    ConfigRegistry.findKey(ConfigStores.STORE_MAIN, key.getKey()));
        }

        // Exact declared defaults.
        assertEquals(Integer.valueOf(1), TranslatorConfig.TRANSLATION_PROVIDER.get());
        assertEquals(Boolean.FALSE, TranslatorConfig.ENABLE_SEPARATE_ARTICLE_TRANSLATOR.get());
        assertEquals(Integer.valueOf(1), TranslatorConfig.ARTICLE_TRANSLATION_PROVIDER.get());
        assertEquals(Boolean.FALSE, TranslatorConfig.ALLOW_CROSS_PROVIDER_FALLBACK.get());
        assertEquals("", TranslatorConfig.TRANSLATE_TO_LANG.get());
        assertEquals("en", TranslatorConfig.TRANSLATE_INPUT_LANG.get());
        assertEquals("", TranslatorConfig.GOOGLE_CLOUD_TRANSLATE_KEY.get());
        assertEquals("", TranslatorConfig.DEEPL_TRANSLATE_KEY.get());
        assertEquals("", TranslatorConfig.PREFERRED_TRANSLATE_TARGET_LANG.get());
        assertEquals(Boolean.TRUE, TranslatorConfig.TELEGRAM_UI_AUTO_TRANSLATE.get());
        assertEquals(Integer.valueOf(0), TranslatorConfig.TRANSLATOR_MODE.get());
        assertEquals(Boolean.FALSE, TranslatorConfig.TRANSLATOR_MODE_WITH_ORIGINAL_MIGRATED.get());
        assertEquals(Boolean.TRUE, TranslatorConfig.TRANSLATOR_KEEP_MARKDOWN.get());
        assertEquals(Boolean.TRUE, TranslatorConfig.ENABLE_LANGUAGE_DETECTION.get());
        assertEquals(Boolean.TRUE, TranslatorConfig.GOOGLE_TRANSLATE_EXP.get());
        assertEquals(Boolean.FALSE, TranslatorConfig.KEEP_TRANSLATOR_PREFERENCES.get());

        // Backup policies.
        assertEquals(BackupPolicy.EXPLICIT_OPT_IN, TranslatorConfig.DEEPL_TRANSLATE_KEY.getBackupPolicy());
        assertEquals(BackupPolicy.EXPLICIT_OPT_IN, TranslatorConfig.GOOGLE_CLOUD_TRANSLATE_KEY.getBackupPolicy());
        assertEquals(BackupPolicy.DEVICE_ONLY, TranslatorConfig.ALLOW_CROSS_PROVIDER_FALLBACK.getBackupPolicy());

        // Per-chat signed long input language keys.
        assertTrue(TranslatorConfig.isPerChatInputLangKey("translateInputLang_-100123456"));
        assertTrue(TranslatorConfig.isPerChatInputLangKey("translateInputLang_42"));
        assertFalse(TranslatorConfig.isPerChatInputLangKey("translateInputLang_+42"));
        assertFalse(TranslatorConfig.isPerChatInputLangKey("translateInputLang_abc"));

        assertEquals("en", TranslatorConfig.getInputTranslateLangForChat(-100123L));
        TranslatorConfig.TRANSLATE_INPUT_LANG.set("ja");
        assertEquals("ja", TranslatorConfig.getInputTranslateLangForChat(-100123L));
        TranslatorConfig.setInputTranslateLangForChat(-100123L, "zh-TW");
        assertEquals("zh-TW", TranslatorConfig.getInputTranslateLangForChat(-100123L));
        assertEquals("ja", TranslatorConfig.getInputTranslateLangForChat(999L));

        // Preferred target languages reflect updates immediately without delay.
        assertEquals(Collections.emptyList(), TranslatorConfig.getPreferredTranslateTargetLanguages());
        TranslatorConfig.PREFERRED_TRANSLATE_TARGET_LANG.set("ja, zh-CN, en_US");
        assertEquals(Arrays.asList("ja", "zh_cn", "en_us"),
                TranslatorConfig.getPreferredTranslateTargetLanguages());
    }

    @Test
    public void legacyTranslatorModeMigratesOnceAcrossFreshUpgradeRepeatedLaunchAndOutOfRange() {
        // 1. Fresh install (no TranslatorMode key): stays 0, sets migration flag true.
        TranslatorConfig.migrateLegacy();
        assertEquals(Integer.valueOf(0), TranslatorConfig.TRANSLATOR_MODE.get());
        assertTrue(TranslatorConfig.TRANSLATOR_MODE_WITH_ORIGINAL_MIGRATED.get());

        // 2. Old install with TranslatorMode=0 & migrated=false -> flips to 1 (manual only) ONCE.
        mainStore.remove(TranslatorConfig.KEY_TRANSLATOR_MODE_WITH_ORIGINAL_MIGRATED);
        mainStore.putInt(TranslatorConfig.KEY_TRANSLATOR_MODE, 0);
        TranslatorConfig.migrateLegacy();
        assertEquals(Integer.valueOf(1), TranslatorConfig.TRANSLATOR_MODE.get());
        assertTrue(TranslatorConfig.TRANSLATOR_MODE_WITH_ORIGINAL_MIGRATED.get());

        // Repeated launch MUST NOT flip 1 back to 0.
        TranslatorConfig.migrateLegacy();
        assertEquals(Integer.valueOf(1), TranslatorConfig.TRANSLATOR_MODE.get());

        // 3. Old install with TranslatorMode=1 & migrated=false -> flips to 0 (off) ONCE.
        mainStore.putBoolean(TranslatorConfig.KEY_TRANSLATOR_MODE_WITH_ORIGINAL_MIGRATED, false);
        mainStore.putInt(TranslatorConfig.KEY_TRANSLATOR_MODE, 1);
        TranslatorConfig.migrateLegacy();
        assertEquals(Integer.valueOf(0), TranslatorConfig.TRANSLATOR_MODE.get());
        assertTrue(TranslatorConfig.TRANSLATOR_MODE_WITH_ORIGINAL_MIGRATED.get());

        // 4. Out-of-range value (e.g. 99) is clamped/reset to 0.
        mainStore.putInt(TranslatorConfig.KEY_TRANSLATOR_MODE, 99);
        TranslatorConfig.migrateLegacy();
        assertEquals(Integer.valueOf(0), TranslatorConfig.TRANSLATOR_MODE.get());
    }

    @Test
    public void providerCatalogOrderAndArticleFilteringMatchContract() {
        List<TranslationProviderCatalog.ProviderEntry> all = TranslationProviderCatalog.ALL_PROVIDERS;
        int[] expectedAll = new int[]{1, 3, 4, 5, 6, 7, 8, 9, 10};
        int[] actualAll = all.stream().mapToInt(TranslationProviderCatalog.ProviderEntry::providerId).toArray();
        assertArrayEquals(expectedAll, actualAll);

        List<TranslationProviderCatalog.ProviderEntry> article = TranslationProviderCatalog.ARTICLE_PROVIDERS;
        int[] expectedArticle = new int[]{1, 3, 4, 5, 6, 7, 8, 9};
        int[] actualArticle = article.stream().mapToInt(TranslationProviderCatalog.ProviderEntry::providerId).toArray();
        assertArrayEquals(expectedArticle, actualArticle);

        assertEquals(0, TranslationProviderCatalog.indexOf(all, TranslationProviderId.GOOGLE));
        assertEquals(8, TranslationProviderCatalog.indexOf(all, TranslationProviderId.LLM));
        assertEquals(-1, TranslationProviderCatalog.indexOf(article, TranslationProviderId.LLM));
    }

    @Test
    public void configKeysAndPerChatInputLangRejectMalformedLocaleCodes() {
        // Valid values accepted
        TranslatorConfig.TRANSLATE_TO_LANG.set("zh-CN");
        assertEquals("zh-CN", TranslatorConfig.TRANSLATE_TO_LANG.get());
        TranslatorConfig.TRANSLATE_TO_LANG.set("");
        assertEquals("", TranslatorConfig.TRANSLATE_TO_LANG.get());

        // Malformed values rejected on write and fallback safely if pre-corrupted in storage
        String[] badCodes = {"-", "__", "_US", "en-", "123", "bad/lang"};
        for (String bad : badCodes) {
            assertFalse(TranslatorConfig.TRANSLATE_TO_LANG.isValidValue(bad));
            assertFalse(TranslatorConfig.TRANSLATE_INPUT_LANG.isValidValue(bad));

            mainStore.putString(TranslatorConfig.KEY_TRANSLATE_TO_LANG, bad);
            assertEquals("Pre-corrupted target lang must fall back to default empty: " + bad,
                    "", TranslatorConfig.TRANSLATE_TO_LANG.get());

            mainStore.putString(TranslatorConfig.KEY_TRANSLATE_INPUT_LANG, bad);
            assertEquals("Pre-corrupted input lang must fall back to default en: " + bad,
                    "en", TranslatorConfig.TRANSLATE_INPUT_LANG.get());

            TranslatorConfig.setInputTranslateLangForChat(-100555L, "fr");
            TranslatorConfig.setInputTranslateLangForChat(-100555L, bad);
            assertEquals("Malformed per-chat write must be ignored: " + bad,
                    "fr", TranslatorConfig.getInputTranslateLangForChat(-100555L));

            mainStore.putString(TranslatorConfig.perChatInputLangKey(-100555L), bad);
            assertEquals("Pre-corrupted per-chat entry must fall back to global input lang: " + bad,
                    "en", TranslatorConfig.getInputTranslateLangForChat(-100555L));
        }
    }
}
