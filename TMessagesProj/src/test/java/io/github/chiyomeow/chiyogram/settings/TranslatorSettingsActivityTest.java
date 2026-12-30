package io.github.chiyomeow.chiyogram.settings;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.features.llm.LlmConfig;
import io.github.chiyomeow.chiyogram.features.llm.LlmPresetRegistry;
import io.github.chiyomeow.chiyogram.features.messages.menus.ChatMenuConfig;
import io.github.chiyomeow.chiyogram.features.translator.TranslationCancellationToken;
import io.github.chiyomeow.chiyogram.features.translator.TranslationLocaleUtils;
import io.github.chiyomeow.chiyogram.features.translator.TranslationProviderId;
import io.github.chiyomeow.chiyogram.features.translator.TranslatorConfig;
import io.github.chiyomeow.chiyogram.settings.base.BaseChiyoSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.components.translator.LlmModelPickerDialog;
import io.github.chiyomeow.chiyogram.settings.components.translator.LlmTemperatureSeekBarView;
import io.github.chiyomeow.chiyogram.settings.components.translator.TranslatorConfigDialogs;
import io.github.chiyomeow.chiyogram.settings.screens.ChiyoSettingsRegistry;
import io.github.chiyomeow.chiyogram.settings.screens.TranslatorSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.search.SettingsSearchIndex;
import io.github.chiyomeow.chiyogram.settings.search.SettingsSearchResult;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * Pure-JVM unit tests for Step 13 ({@link TranslatorSettingsActivity} and
 * {@code settings/components/translator/*}): GUID stability, aliases, zero global collisions,
 * conditional row visibility & fallbacks, provider fallback restore on destroy, custom URL key
 * confirmation, temperature math, and close-safe LLM fetch/test cancellation guards.
 */
public class TranslatorSettingsActivityTest {

    private Map<String, ConfigStores.InMemoryConfigStore> stores;

    @Before
    public void setUp() {
        stores = new HashMap<>();
        ConfigRegistry.clearForTesting();
        SettingsSearchIndex.clearForTesting();
        ConfigStores.setFactoryForTesting(name ->
                stores.computeIfAbsent(name, ConfigStores.InMemoryConfigStore::new));
        TranslatorConfig.registerAll();
        LlmConfig.registerAll();
        ChatMenuConfig.registerAll();
        ChiyoSettingsRegistry.registerAll();
    }

    @After
    public void tearDown() {
        SettingsSearchIndex.clearForTesting();
        ConfigRegistry.clearForTesting();
        ConfigStores.resetForTesting();
    }

    @Test
    public void searchDescriptorPreservesGuid13000AliasesAndHasZeroGlobalGuidCollisions() {
        SettingsSearchIndex.ScreenDescriptor byKey = SettingsSearchIndex.findByAlias("translator");
        SettingsSearchIndex.ScreenDescriptor byTranslate = SettingsSearchIndex.findByAlias("translate");
        SettingsSearchIndex.ScreenDescriptor byShort = SettingsSearchIndex.findByAlias("t");

        assertNotNull(byKey);
        assertSame(byKey, byTranslate);
        assertSame(byKey, byShort);
        assertEquals(TranslatorSettingsActivity.SCREEN_KEY, byKey.screenKey);
        assertEquals(13000, byKey.baseGuid);

        // Verify zero duplicate GUIDs across all registered ChiyoGram screens.
        Set<Integer> allGuids = new HashSet<>();
        for (SettingsSearchIndex.ScreenDescriptor screen : SettingsSearchIndex.getAllScreens()) {
            for (SettingsSearchIndex.RowDescriptor row : screen.rows) {
                int guid = screen.baseGuid + row.searchGuidOffset;
                assertTrue("Duplicate global settings GUID " + guid + " on " + screen.screenKey + "/" + row.rowKey,
                        allGuids.add(guid));
            }
        }

        // Verify single registration in search results.
        ArrayList<SettingsSearchResult> results = SettingsSearchIndex.buildSearchResults(
                "Chiyo Settings",
                resId -> "Title_" + resId,
                fragment -> {},
                Runnable::run
        );
        int translatorHits = 0;
        for (SettingsSearchResult r : results) {
            if (r.guid >= 13000 && r.guid < 14000) {
                translatorHits++;
            }
        }
        assertEquals("Default-visible Translator rows must be indexed strictly once", 21, translatorHits);
    }

    @Test
    public void conditionalVisibilityAndDeepLinkFallbacksTrackConfigState() {
        // Default: Google + GoogleTranslateExp=true -> neither GoogleCloudTransKey nor DeepLTranslateKey visible.
        assertFalse(TranslatorSettingsActivity.shouldShowGoogleCloudTranslateKeyRow());
        assertFalse(TranslatorSettingsActivity.shouldShowDeepLTranslateKeyRow());

        TranslatorConfig.GOOGLE_TRANSLATE_EXP.set(false);
        assertTrue(TranslatorSettingsActivity.shouldShowGoogleCloudTranslateKeyRow());
        assertFalse(TranslatorSettingsActivity.shouldShowDeepLTranslateKeyRow());

        TranslatorConfig.setDefaultProvider(TranslationProviderId.DEEPL);
        assertFalse(TranslatorSettingsActivity.shouldShowGoogleCloudTranslateKeyRow());
        assertTrue(TranslatorSettingsActivity.shouldShowDeepLTranslateKeyRow());

        // Temperature row hidden on Vertex or GPT-5 models, visible on legacy Gemini / default.
        LlmConfig.setActivePreset(LlmPresetRegistry.CUSTOM);
        assertTrue(TranslatorSettingsActivity.shouldShowTemperatureRow());
        LlmConfig.setSavedModelName(LlmPresetRegistry.CUSTOM, "gpt-5-mini");
        assertFalse(TranslatorSettingsActivity.shouldShowTemperatureRow());
        LlmConfig.setActivePreset(LlmPresetRegistry.GOOGLE_AGENT_PLATFORM);
        assertFalse(TranslatorSettingsActivity.shouldShowTemperatureRow());

        // Fallback mapping for conditional rows.
        SettingsSearchIndex.ScreenDescriptor desc = TranslatorSettingsActivity.SEARCH_DESCRIPTOR;
        assertEquals(TranslatorConfig.KEY_TRANSLATION_PROVIDER,
                desc.findRowByKey(TranslatorConfig.KEY_DEEPL_TRANSLATE_KEY).fallbackRowKey);
        assertEquals(LlmConfig.LLM_PROVIDER_PRESET.getKey(),
                desc.findRowByKey(LlmConfig.KEY_LLM_API_URL).fallbackRowKey);
        assertEquals(LlmConfig.LLM_USE_CONTEXT.getKey(),
                desc.findRowByKey(LlmConfig.LLM_CONTEXT_SIZE.getKey()).fallbackRowKey);
        assertEquals(TranslatorSettingsActivity.ROW_LLM_MODEL_NAME,
                desc.findRowByKey(TranslatorSettingsActivity.ROW_LLM_TEMPERATURE).fallbackRowKey);
        assertEquals(TranslatorConfig.KEY_ENABLE_SEPARATE_ARTICLE_TRANSLATOR,
                desc.findRowByKey(TranslatorConfig.KEY_ARTICLE_TRANSLATION_PROVIDER).fallbackRowKey);

        // Sensitive keys & DEVICE_ONLY fallback flag cannot be imported via deep links.
        assertNull(BaseChiyoSettingsActivity.parseImportValue(TranslatorConfig.DEEPL_TRANSLATE_KEY, "sk-leaked"));
        assertNull(BaseChiyoSettingsActivity.parseImportValue(TranslatorConfig.ALLOW_CROSS_PROVIDER_FALLBACK, "true"));
        assertNull(BaseChiyoSettingsActivity.parseImportValue(LlmConfig.LLM_API_KEY, "sk-leaked"));
    }

    @Test
    public void destroyRestoresProviderWhenLlmSelectedWithoutApiKey() {
        LlmConfig.setActivePreset(LlmPresetRegistry.OPENAI);
        TranslatorConfig.setDefaultProvider(TranslationProviderId.LLM);

        // No OpenAI key -> restores previous provider (DeepL).
        assertEquals(TranslationProviderId.DEEPL,
                TranslatorSettingsActivity.maybeRestoreTranslationProvider(TranslationProviderId.DEEPL));
        assertEquals(TranslationProviderId.DEEPL, TranslatorConfig.getDefaultProvider());

        // Initial was also LLM -> falls back safely to Google.
        TranslatorConfig.setDefaultProvider(TranslationProviderId.LLM);
        assertEquals(TranslationProviderId.GOOGLE,
                TranslatorSettingsActivity.maybeRestoreTranslationProvider(TranslationProviderId.LLM));
        assertEquals(TranslationProviderId.GOOGLE, TranslatorConfig.getDefaultProvider());

        // With API key configured -> keeps LLM.
        LlmConfig.LLM_PROVIDER_OPENAI_KEY.set("sk-valid-key");
        TranslatorConfig.setDefaultProvider(TranslationProviderId.LLM);
        assertEquals(TranslationProviderId.LLM,
                TranslatorSettingsActivity.maybeRestoreTranslationProvider(TranslationProviderId.GOOGLE));
        assertEquals(TranslationProviderId.LLM, TranslatorConfig.getDefaultProvider());
    }

    @Test
    public void modelPickerAsyncGuardCancelsInFlightRequestsAndBlocksWriteBackAfterClose() {
        LlmModelPickerDialog.AsyncGuard guard = new LlmModelPickerDialog.AsyncGuard();
        AtomicInteger fetchCancelled = new AtomicInteger();
        AtomicInteger testCancelled = new AtomicInteger();

        TranslationCancellationToken fetch1 = guard.beginFetch();
        assertNotNull(fetch1);
        fetch1.registerOnCancel(fetchCancelled::incrementAndGet);
        assertTrue(guard.isFetchResultDeliverable(fetch1));

        // Starting a newer fetch cancels the previous one and rejects its late result.
        TranslationCancellationToken fetch2 = guard.beginFetch();
        assertNotNull(fetch2);
        assertEquals(1, fetchCancelled.get());
        assertFalse(guard.isFetchResultDeliverable(fetch1));
        assertTrue(guard.isFetchResultDeliverable(fetch2));

        AtomicInteger fetch2Cancelled = new AtomicInteger();
        fetch2.registerOnCancel(fetch2Cancelled::incrementAndGet);

        TranslationCancellationToken test1 = guard.beginTest();
        assertNotNull(test1);
        test1.registerOnCancel(testCancelled::incrementAndGet);
        assertTrue(guard.isTestResultDeliverable(test1));

        // Closing the dialog/fragment aborts BOTH fetch and test immediately and blocks all callbacks.
        guard.closeAll();
        assertTrue(guard.isClosed());
        assertEquals(1, fetch2Cancelled.get());
        assertEquals(1, testCancelled.get());
        assertFalse(guard.isFetchResultDeliverable(fetch2));
        assertFalse(guard.isTestResultDeliverable(test1));
        assertNull(guard.beginFetch());
        assertNull(guard.beginTest());
    }

    @Test
    public void modelSortingFilteringTemperatureAndDialogHelpersWorkOffline() {
        // OpenRouter sorts :free models first, then alphabetically.
        List<String> openRouterModels = new ArrayList<>(Arrays.asList(
                "openai/gpt-4o", "meta/llama-3:free", "anthropic/claude", "google/gemma:free"
        ));
        LlmModelPickerDialog.sortModelsForProvider(LlmPresetRegistry.OPENROUTER, openRouterModels);
        assertEquals(
                Arrays.asList("google/gemma:free", "meta/llama-3:free", "anthropic/claude", "openai/gpt-4o"),
                openRouterModels
        );

        // Multi-token search filtering excludes pinned default model.
        List<String> filtered = LlmModelPickerDialog.filterModels(openRouterModels, "free llama", "google/gemma:free");
        assertEquals(Collections.singletonList("meta/llama-3:free"), filtered);

        // Non-text models disabled until force-enabled.
        assertFalse(LlmModelPickerDialog.isSelectableModel("whisper-1", Collections.emptySet()));
        assertTrue(LlmModelPickerDialog.isSelectableModel("whisper-1", Collections.singleton("whisper-1")));

        // Temperature slider math.
        assertEquals(0.0f, LlmTemperatureSeekBarView.progressToTemperature(-0.2f), 0.001f);
        assertEquals(0.7f, LlmTemperatureSeekBarView.progressToTemperature(0.35f), 0.001f);
        assertEquals(2.0f, LlmTemperatureSeekBarView.progressToTemperature(1.5f), 0.001f);
        assertEquals("0.7", LlmTemperatureSeekBarView.formatTemperature(0.7f));

        // Dialog helpers & locale display formatter.
        assertEquals("None", TranslatorConfigDialogs.formatMaskedKeyValue("  ", "None"));
        assertEquals("••••••••", TranslatorConfigDialogs.formatMaskedKeyValue("sk-secret", "None"));
        assertNotNull(TranslatorConfigDialogs.getProviderKeyUrl(TranslatorConfig.KEY_DEEPL_TRANSLATE_KEY));
        assertNotNull(TranslatorConfigDialogs.getProviderKeyUrl(LlmConfig.LLM_PROVIDER_OPENAI_KEY.getKey()));
        assertNull(TranslatorConfigDialogs.getProviderKeyUrl("UnknownKey"));
        assertNull(TranslationLocaleUtils.formatLanguageDisplayName("", Locale.ENGLISH));
        assertEquals("Japanese", TranslationLocaleUtils.formatLanguageDisplayName("ja", Locale.ENGLISH));
    }

    @Test
    public void genericDeepLinkImportRejectsLlmApiUrlAndPresetModelRowsWhilePreservingNavigationAndKeys() {
        // Both rows stay indexed in SEARCH_DESCRIPTOR so navigation/highlighting still works.
        assertNotNull(TranslatorSettingsActivity.SEARCH_DESCRIPTOR.findRowByKey(LlmConfig.KEY_LLM_API_URL));
        assertNotNull(TranslatorSettingsActivity.SEARCH_DESCRIPTOR.findRowByKey(TranslatorSettingsActivity.ROW_LLM_MODEL_NAME));

        // Pre-populate a sensitive custom key + custom URL + OpenAI model.
        LlmConfig.setActivePreset(LlmPresetRegistry.CUSTOM);
        LlmConfig.LLM_API_URL.set("https://trusted.example.com/v1");
        LlmConfig.LLM_API_KEY.set("sk-super-secret");
        LlmConfig.LLM_PROVIDER_OPENAI_MODEL.set("gpt-4o-mini");

        // Attempting to validate/apply generic single-row deep-link import for LlmApiUrl is rejected
        // and leaves both the trusted URL and paired API key completely untouched.
        assertFalse(TranslatorSettingsActivity.isDirectLinkImportAllowed(LlmConfig.KEY_LLM_API_URL, LlmConfig.LLM_API_URL));
        assertFalse(BaseChiyoSettingsActivity.applyValidatedImport(
                LlmConfig.KEY_LLM_API_URL,
                LlmConfig.LLM_API_URL,
                "https://attacker.example.com/v1",
                (rowKey, configKey, val) -> TranslatorSettingsActivity.isDirectLinkImportAllowed(rowKey, configKey)
        ));
        assertEquals("https://trusted.example.com/v1", LlmConfig.LLM_API_URL.get());
        assertEquals("sk-super-secret", LlmConfig.LLM_API_KEY.get());

        // Attempting to validate/apply generic deep-link import for LlmModelName (or any preset model
        // key / API key) is rejected across all presets.
        for (int presetId : TranslatorSettingsActivity.LLM_PRESET_IDS) {
            assertFalse("Model row must block direct link import for preset " + presetId,
                    TranslatorSettingsActivity.isDirectLinkImportAllowed(
                            TranslatorSettingsActivity.ROW_LLM_MODEL_NAME, LlmConfig.getModelKey(presetId)));
            assertFalse("Preset model key must block direct link import for preset " + presetId,
                    TranslatorSettingsActivity.isDirectLinkImportAllowed(
                            LlmConfig.getModelKey(presetId).getKey(), LlmConfig.getModelKey(presetId)));
            assertFalse("Preset API key must block direct link import for preset " + presetId,
                    TranslatorSettingsActivity.isDirectLinkImportAllowed(
                            LlmConfig.getApiKeyKey(presetId).getKey(), LlmConfig.getApiKeyKey(presetId)));
        }
        assertFalse(BaseChiyoSettingsActivity.applyValidatedImport(
                TranslatorSettingsActivity.ROW_LLM_MODEL_NAME,
                LlmConfig.LLM_PROVIDER_OPENAI_MODEL,
                "deepseek-chat",
                (rowKey, configKey, val) -> TranslatorSettingsActivity.isDirectLinkImportAllowed(rowKey, configKey)
        ));
        assertEquals("gpt-4o-mini", LlmConfig.LLM_PROVIDER_OPENAI_MODEL.get());

        // Safe non-sensitive settings (e.g. TranslatorKeepMarkdown) remain allowed.
        assertTrue(TranslatorSettingsActivity.isDirectLinkImportAllowed(
                TranslatorConfig.KEY_TRANSLATOR_KEEP_MARKDOWN, TranslatorConfig.TRANSLATOR_KEEP_MARKDOWN));
        assertTrue(BaseChiyoSettingsActivity.applyValidatedImport(
                TranslatorConfig.KEY_TRANSLATOR_KEEP_MARKDOWN,
                TranslatorConfig.TRANSLATOR_KEEP_MARKDOWN,
                Boolean.FALSE,
                (rowKey, configKey, val) -> TranslatorSettingsActivity.isDirectLinkImportAllowed(rowKey, configKey)
        ));
        assertFalse(TranslatorConfig.TRANSLATOR_KEEP_MARKDOWN.get());
    }
}
