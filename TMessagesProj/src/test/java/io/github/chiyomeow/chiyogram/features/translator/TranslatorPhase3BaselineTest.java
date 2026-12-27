package io.github.chiyomeow.chiyogram.features.translator;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Before;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.features.llm.LlmConfig;
import io.github.chiyomeow.chiyogram.features.llm.LlmPresetRegistry;
import io.github.chiyomeow.chiyogram.features.llm.LlmUrlNormalizer;
import tw.nekomimi.nekogram.helpers.LegacyConfigPolicies;
import tw.nekomimi.nekogram.helpers.SettingsBackupCodec;
import tw.nekomimi.nekogram.llm.utils.ModelUtil;
import tw.nekomimi.nekogram.translate.Translator;

/**
 * Phase 3.0 offline JVM behavior baseline capturing legacy provider IDs,
 * LLM preset/URL/model invariants, and pre-migration backup behaviors before
 * migrating LLM and translator implementations into {@code chiyogram.features.*}.
 */
public class TranslatorPhase3BaselineTest {

    @Before
    public void setUp() {
        ConfigRegistry.clearForTesting();
        LlmConfig.registerAll();
        LegacyConfigPolicies.registerAll();
    }

    @Test
    public void legacyTranslationProviderIdsRemainStable() {
        assertEquals(1, Translator.providerGoogle);
        assertEquals(2, Translator.providerGoogleCN); // deprecated, must never be reused
        assertEquals(3, Translator.providerYandex);
        assertEquals(4, Translator.providerLingo);
        assertEquals(5, Translator.providerMicrosoft);
        assertEquals(6, Translator.providerRealMicrosoft);
        assertEquals(7, Translator.providerDeepL);
        assertEquals(8, Translator.providerTelegram);
        assertEquals(9, Translator.providerTranSmart);
        assertEquals(10, Translator.providerLLMTranslator);
    }

    @Test
    public void legacyLlmPresetIdsAndBaseUrlsRemainStable() {
        assertEquals(0, LlmPresetRegistry.CUSTOM);
        assertEquals(1, LlmPresetRegistry.OPENAI);
        assertEquals(2, LlmPresetRegistry.GOOGLE_AI_STUDIO);
        assertEquals(3, LlmPresetRegistry.GROQ);
        assertEquals(4, LlmPresetRegistry.DEEPSEEK);
        assertEquals(5, LlmPresetRegistry.XAI);
        assertEquals(6, LlmPresetRegistry.CEREBRAS);
        assertEquals(7, LlmPresetRegistry.OLLAMA_CLOUD);
        assertEquals(8, LlmPresetRegistry.OPENROUTER);
        assertEquals(9, LlmPresetRegistry.VERCEL_AI_GATEWAY);
        assertEquals(10, LlmPresetRegistry.GOOGLE_AGENT_PLATFORM);

        assertNull(LlmPresetRegistry.getPresetBaseUrl(LlmPresetRegistry.CUSTOM));
        assertEquals("https://api.openai.com/v1", LlmPresetRegistry.getPresetBaseUrl(LlmPresetRegistry.OPENAI));
        assertEquals("https://generativelanguage.googleapis.com/v1beta/openai",
                LlmPresetRegistry.getPresetBaseUrl(LlmPresetRegistry.GOOGLE_AI_STUDIO));
        assertEquals("https://api.groq.com/openai/v1", LlmPresetRegistry.getPresetBaseUrl(LlmPresetRegistry.GROQ));
        assertEquals("https://api.deepseek.com/v1", LlmPresetRegistry.getPresetBaseUrl(LlmPresetRegistry.DEEPSEEK));
        assertEquals("https://api.x.ai/v1", LlmPresetRegistry.getPresetBaseUrl(LlmPresetRegistry.XAI));
        assertEquals("https://api.cerebras.ai/v1", LlmPresetRegistry.getPresetBaseUrl(LlmPresetRegistry.CEREBRAS));
        assertEquals("https://ollama.com/v1", LlmPresetRegistry.getPresetBaseUrl(LlmPresetRegistry.OLLAMA_CLOUD));
        assertEquals("https://openrouter.ai/api/v1", LlmPresetRegistry.getPresetBaseUrl(LlmPresetRegistry.OPENROUTER));
        assertEquals("https://ai-gateway.vercel.sh/v1", LlmPresetRegistry.getPresetBaseUrl(LlmPresetRegistry.VERCEL_AI_GATEWAY));
        assertEquals("https://aiplatform.googleapis.com/v1", LlmPresetRegistry.getPresetBaseUrl(LlmPresetRegistry.GOOGLE_AGENT_PLATFORM));
    }

    @Test
    public void legacyUrlNormalizerBehaviorBaseline() {
        assertEquals("", LlmUrlNormalizer.normalizeBaseUrl(null));
        assertEquals("", LlmUrlNormalizer.normalizeBaseUrl("   "));
        assertEquals("https://api.example.com/v1", LlmUrlNormalizer.normalizeBaseUrl("api.example.com/v1/"));
        assertEquals("https://api.example.com/v1",
                LlmUrlNormalizer.normalizeBaseUrl("https://api.example.com/v1/chat/completions/"));
        assertEquals("http://127.0.0.1:11434/v1",
                LlmUrlNormalizer.normalizeBaseUrl("http://127.0.0.1:11434/v1/chat/completions"));
        assertTrue(LlmUrlNormalizer.isValidBaseUrl(""));
        assertTrue(LlmUrlNormalizer.isValidBaseUrl("https://api.example.com/v1"));
        assertFalse(LlmUrlNormalizer.isValidNormalizedBaseUrl("ftp://api.example.com/v1"));
    }

    @Test
    public void legacyModelUtilBehaviorBaseline() {
        assertEquals("gpt-5.2", ModelUtil.getBaseModelName("openai/GPT-5.2 "));
        assertTrue(ModelUtil.isTextGenerationModel("gpt-5-mini"));
        assertFalse(ModelUtil.isTextGenerationModel("text-embedding-3-large"));
        assertFalse(ModelUtil.isTextGenerationModel("whisper-1"));

        assertTrue(ModelUtil.isGeminiLegacy("google/gemini-2.5-flash"));
        assertTrue(ModelUtil.isGeminiLegacy("gemini-3.1-flash-lite"));
        assertFalse(ModelUtil.isGeminiLegacy("gemini-3.5-flash"));

        assertTrue(ModelUtil.isDeepSeekV4("deepseek/deepseek-v4-chat"));
        assertFalse(ModelUtil.isDeepSeekV4("deepseek/deepseek-chat"));

        assertEquals("low", ModelUtil.getReasoningEffort("gpt-oss-120b"));
        assertEquals("none", ModelUtil.getReasoningEffort("gpt-5.1"));
        assertEquals("minimal", ModelUtil.getReasoningEffort("gpt-5"));
        assertEquals("low", ModelUtil.getReasoningEffort("gemini-3.5-pro"));
        assertEquals("minimal", ModelUtil.getReasoningEffort("gemini-3.5-flash-lite"));
        assertEquals("low", ModelUtil.getReasoningEffort("gemini-3.5-flash"));
        assertEquals("minimal", ModelUtil.getReasoningEffort("gemma-4-27b"));
        assertEquals("low", ModelUtil.getReasoningEffort("grok-4-fast"));

        assertFalse(ModelUtil.supportsTemperature("gpt-5-mini"));
        assertTrue(ModelUtil.supportsTemperature("gemini-2.5-flash"));
        assertFalse(ModelUtil.supportsTemperature("gemini-3.5-flash"));

        List<String> stripped = ModelUtil.stripModelsPrefix(
                Arrays.asList("models/gemini-2.5-flash", "gemini-2.5-flash", "  models/gemini-2.5-pro ", null, ""));
        assertEquals(Arrays.asList("gemini-2.5-flash", "gemini-2.5-pro"), stripped);

        assertTrue(ModelUtil.isOpenRouterFreeModel("google/gemma-3-27b-it:free"));
        assertFalse(ModelUtil.isOpenRouterFreeModel("openai/gpt-5-mini"));
    }

    @Test
    public void legacyBackupMergeLeavesLocalLlmKeyPairedWithChangedCustomUrlBaseline() {
        // Captures the pre-Phase-3.4b backup merge hazard:
        // Exporting without API keys includes LlmApiUrl while excluding LlmApiKey,
        // so merging into a device with an existing local LlmApiKey changes the URL
        // without clearing the local key. Step 3.4b replaces this with explicit clearing.
        Map<String, Object> exportedNeko = new LinkedHashMap<>();
        exportedNeko.put("LlmProviderPreset", 0);
        exportedNeko.put("LlmContextSize", 2);
        exportedNeko.put("LlmApiUrl", "https://backup-endpoint.example/v1");
        exportedNeko.put("LlmApiKey", "sk-backup-secret");

        String json = SettingsBackupCodec.exportSettingsToJson(
                store -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(store)
                        ? exportedNeko
                        : Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                false,
                0
        );

        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        JsonObject nekoJson = root.getAsJsonObject(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertTrue(nekoJson.has("LlmApiUrl"));
        assertFalse(nekoJson.has("LlmApiKey"));

        Map<String, Integer> types = new HashMap<>();
        types.put("LlmProviderPreset", SettingsBackupCodec.TYPE_INT);
        types.put("LlmContextSize", SettingsBackupCodec.TYPE_INT);
        types.put("LlmApiUrl", SettingsBackupCodec.TYPE_STRING);
        types.put("LlmApiKey", SettingsBackupCodec.TYPE_STRING);

        Map<String, Map<String, Object>> decoded = SettingsBackupCodec.decodeImport(
                root, types, LegacyConfigPolicies.getDeviceSpecificPushKeys(), "PushServiceType");
        Map<String, Object> restoredNeko = decoded.get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertEquals("https://backup-endpoint.example/v1", restoredNeko.get("LlmApiUrl"));
        assertFalse(restoredNeko.containsKey("LlmApiKey"));

        // Phase 3.4b guard marks local LlmApiKey for removal when LlmApiUrl changes without a key.
        Map<String, Object> existingDevice = new LinkedHashMap<>();
        existingDevice.put("LlmApiUrl", "https://local-endpoint.example/v1");
        existingDevice.put("LlmApiKey", "sk-local-secret");
        assertTrue(SettingsBackupCodec.computeKeysToRemoveOnImport(
                decoded,
                store -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(store) ? existingDevice : Collections.emptyMap()
        ).get(SettingsBackupCodec.STORE_NEKO_CONFIG).contains("LlmApiKey"));
    }
}
