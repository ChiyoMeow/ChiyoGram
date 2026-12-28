package io.github.chiyomeow.chiyogram.features.llm;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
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
import java.util.Set;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.features.llm.net.LlmResponse;
import io.github.chiyomeow.chiyogram.features.llm.net.OpenAICompatClient;
import okhttp3.OkHttpClient;
import tw.nekomimi.nekogram.config.ConfigItem;
import tw.nekomimi.nekogram.config.LegacyConfigItemAdapter;
import tw.nekomimi.nekogram.helpers.LegacyConfigPolicies;
import tw.nekomimi.nekogram.helpers.SettingsBackupCodec;

public class LlmConfigMigrationTest {

    private Map<String, ConfigStores.InMemoryConfigStore> stores;

    @Before
    public void setUp() {
        stores = new HashMap<>();
        ConfigRegistry.clearForTesting();
        ConfigStores.setFactoryForTesting(name ->
                stores.computeIfAbsent(name, ConfigStores.InMemoryConfigStore::new));
        LlmConfig.registerAll();
        LegacyConfigPolicies.registerAll();
    }

    @After
    public void tearDown() {
        ConfigRegistry.clearForTesting();
        ConfigStores.resetForTesting();
    }

    @Test
    public void contextSizeIndexMapsToExactLegacyMessageCountsWithDefaultFive() {
        assertEquals(2, (int) LlmConfig.LLM_CONTEXT_SIZE.get());
        assertEquals(5, LlmConfig.getContextMessageLimit());

        int[] expected = new int[]{1, 3, 5, 7, 10};
        for (int idx = 0; idx < expected.length; idx++) {
            LlmConfig.LLM_CONTEXT_SIZE.set(idx);
            assertEquals(expected[idx], LlmConfig.getContextMessageLimit());
        }

        // Out-of-bounds value persisted in store falls back safely to default index 2 (5 messages).
        ConfigStores.main().putInt("LlmContextSize", 99);
        assertEquals(5, LlmConfig.getContextMessageLimit());
    }

    @Test
    public void presetRegistryAndBaseUrlResolutionPreserveAllElevenPresets() {
        assertTrue(LlmPresetRegistry.isValidPreset(LlmPresetRegistry.CUSTOM));
        assertTrue(LlmPresetRegistry.isValidPreset(LlmPresetRegistry.GOOGLE_AGENT_PLATFORM));
        assertFalse(LlmPresetRegistry.isValidPreset(-1));
        assertFalse(LlmPresetRegistry.isValidPreset(11));

        assertNull(LlmPresetRegistry.getPresetBaseUrl(LlmPresetRegistry.CUSTOM));
        assertEquals("https://api.openai.com/v1", LlmConfig.getEffectiveBaseUrl(LlmPresetRegistry.OPENAI, ""));
        assertEquals("https://aiplatform.googleapis.com/v1",
                LlmConfig.getEffectiveBaseUrl(LlmPresetRegistry.GOOGLE_AGENT_PLATFORM, ""));

        assertEquals("https://default.example/v1",
                LlmConfig.getEffectiveBaseUrl(LlmPresetRegistry.CUSTOM, "https://default.example/v1"));

        LlmConfig.setSavedCustomBaseUrl("my-llm.example/v1/chat/completions/");
        assertEquals("https://my-llm.example/v1", LlmConfig.LLM_API_URL.get());
        assertEquals("https://my-llm.example/v1",
                LlmConfig.getEffectiveBaseUrl(LlmPresetRegistry.CUSTOM, "https://default.example/v1"));
    }

    @Test
    public void allElevenLlmApiKeysDeclareExplicitOptInPolicyInConfigRegistry() {
        assertEquals(11, LlmConfig.ALL_API_KEYS.size());
        for (ConfigKey.StringKey key : LlmConfig.ALL_API_KEYS) {
            assertEquals(
                    "Expected EXPLICIT_OPT_IN for " + key.getKey(),
                    BackupPolicy.EXPLICIT_OPT_IN,
                    ConfigRegistry.findBackupPolicy(ConfigStores.STORE_MAIN, key.getKey())
            );
        }
    }

    @Test
    public void captureRequestConfigCreatesImmutableSnapshotIsolatedFromLaterPresetSwitch() {
        LlmApiKeyRotator rotator = new LlmApiKeyRotator();
        LlmConfig.setActivePreset(LlmPresetRegistry.OPENAI);
        LlmConfig.LLM_PROVIDER_OPENAI_KEY.set("sk-openai-1, sk-openai-2");
        LlmConfig.setSavedModelName(LlmPresetRegistry.OPENAI, "gpt-5-mini");
        LlmConfig.LLM_TEMPERATURE.set(0.4f);

        LlmProviderConfig snapshot = LlmConfig.captureRequestConfig(
                LlmPresetRegistry.OPENAI, rotator, "https://default.example/v1", "fallback-model");

        // Switch preset and clear key after snapshot is taken.
        LlmConfig.setActivePreset(LlmPresetRegistry.DEEPSEEK);
        LlmConfig.LLM_PROVIDER_OPENAI_KEY.set("");

        assertEquals(LlmPresetRegistry.OPENAI, snapshot.getPresetId());
        assertEquals("https://api.openai.com/v1", snapshot.getBaseUrl());
        assertEquals("sk-openai-1", snapshot.getApiKey());
        assertEquals("gpt-5-mini", snapshot.getModel());
        assertEquals(0.4f, snapshot.getTemperature(), 0.0001f);
        assertFalse(snapshot.isVertexPreset());
    }

    @Test
    public void urlNormalizerRejectsEmbeddedCredentialsAndSensitiveQueryParams() {
        assertTrue(LlmUrlNormalizer.isValidBaseUrl(""));
        assertTrue(LlmUrlNormalizer.isValidBaseUrl("https://api.example.com/v1"));
        assertFalse(LlmUrlNormalizer.isValidBaseUrl("https://user:pass@api.example.com/v1"));
        assertFalse(LlmUrlNormalizer.isValidBaseUrl("https://api.example.com/v1?api_key=sk-secret"));
        assertFalse(LlmUrlNormalizer.isValidBaseUrl("https://api.example.com/v1?token=abc"));
        assertFalse(LlmUrlNormalizer.isValidNormalizedBaseUrl("ftp://api.example.com/v1"));

        assertThrows(IllegalArgumentException.class,
                () -> LlmConfig.setSavedCustomBaseUrl("https://alice:pw@api.example.com/v1"));

        assertEquals(
                "https://api.example.com/v1?version=2",
                LlmUrlNormalizer.sanitizeForBackupExport(
                        "https://alice:pw@api.example.com/v1?api_key=sk-secret&version=2&token=xyz#frag")
        );
    }

    @Test
    public void backupImportClearsStaleLocalCustomKeyWhenLlmApiUrlChangesWithoutImportedKey() {
        // Device currently has its own custom endpoint and secret API key.
        Map<String, Object> existingDeviceNeko = new LinkedHashMap<>();
        existingDeviceNeko.put("LlmApiUrl", "https://my-private-host.example/v1");
        existingDeviceNeko.put("LlmApiKey", "sk-my-local-secret");

        // Incoming backup exported with default settings (no API keys) points to a different endpoint.
        Map<String, Object> backupSourceNeko = new LinkedHashMap<>();
        backupSourceNeko.put("LlmProviderPreset", LlmPresetRegistry.CUSTOM);
        backupSourceNeko.put("LlmContextSize", 2);
        backupSourceNeko.put("LlmApiUrl", "https://other-host.example/v1");
        backupSourceNeko.put("LlmApiKey", "sk-backup-secret");

        String json = SettingsBackupCodec.exportSettingsToJson(
                store -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(store)
                        ? backupSourceNeko
                        : Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                false,
                0
        );

        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        Map<String, Map<String, Object>> decoded = SettingsBackupCodec.decodeImport(
                root,
                Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                "PushServiceType"
        );
        Map<String, Set<String>> removals = SettingsBackupCodec.computeKeysToRemoveOnImport(
                decoded,
                store -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(store)
                        ? existingDeviceNeko
                        : Collections.emptyMap()
        );

        Set<String> nekoRemovals = removals.get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertNotNull(nekoRemovals);
        assertTrue(nekoRemovals.contains(LlmConfig.KEY_LLM_API_KEY));

        // Same URL (only differing in trailing slash) should NOT clear the local key.
        Map<String, Object> sameUrlDevice = new LinkedHashMap<>();
        sameUrlDevice.put("LlmApiUrl", "https://other-host.example/v1/");
        sameUrlDevice.put("LlmApiKey", "sk-my-local-secret");
        Map<String, Set<String>> noRemovals = SettingsBackupCodec.computeKeysToRemoveOnImport(
                decoded,
                store -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(store)
                        ? sameUrlDevice
                        : Collections.emptyMap()
        );
        assertTrue(noRemovals.isEmpty());
    }

    @Test
    public void legacyConfigItemAdapterMaintainsIdentityAndZeroDualCacheForLlmKeys() {
        LegacyConfigItemAdapter<String> geminiAdapter =
                LegacyConfigItemAdapter.forString(LlmConfig.LLM_PROVIDER_GEMINI_KEY);
        ConfigItem asLegacy = geminiAdapter;
        assertSame(geminiAdapter, asLegacy);

        geminiAdapter.setConfigString("AIza-test-key-1, AIza-test-key-2");
        assertEquals("AIza-test-key-1", LlmConfig.getFirstApiKey(LlmPresetRegistry.GOOGLE_AI_STUDIO));

        LlmConfig.LLM_PROVIDER_GEMINI_KEY.set("AIza-updated-key");
        assertEquals("AIza-updated-key", geminiAdapter.String());
    }

    @Test
    public void invalidPersistedCustomUrlBlocksRequestInsteadOfFallingBackToDefaultEndpoint() {
        // Simulate a legacy user whose persisted custom URL contains a sensitive query param
        // alongside their custom API key.
        ConfigStores.main().putInt("LlmProviderPreset", LlmPresetRegistry.CUSTOM);
        ConfigStores.main().putString("LlmApiUrl", "https://legacy-proxy.example/v1?api_key=old-param");
        ConfigStores.main().putString("LlmApiKey", "sk-custom-user-secret");

        String defaultGeminiUrl = "https://generativelanguage.googleapis.com/v1beta/openai";
        LlmConfig.BaseUrlResolution resolution = LlmConfig.resolveBaseUrl(LlmPresetRegistry.CUSTOM, defaultGeminiUrl);

        assertEquals(LlmConfig.BaseUrlState.INVALID_PERSISTED, resolution.state());
        assertTrue(resolution.isInvalidPersisted());
        assertFalse(resolution.isValid());
        assertEquals("", resolution.effectiveUrl());
        assertEquals(LlmConfig.INVALID_CUSTOM_BASE_URL_ERROR, resolution.errorMessage());
        assertEquals("", LlmConfig.getEffectiveBaseUrl(LlmPresetRegistry.CUSTOM, defaultGeminiUrl));

        LlmProviderConfig snapshot = LlmConfig.captureRequestConfig(
                LlmPresetRegistry.CUSTOM, new LlmApiKeyRotator(), defaultGeminiUrl, "gemini-2.5-flash");
        assertFalse(snapshot.isValid());
        assertEquals(LlmConfig.INVALID_CUSTOM_BASE_URL_ERROR, snapshot.getValidationError());
        assertEquals("", snapshot.getBaseUrl());
        assertEquals("", snapshot.getApiKey());

        java.util.concurrent.atomic.AtomicInteger networkCalls = new java.util.concurrent.atomic.AtomicInteger(0);
        OkHttpClient countingClient = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    networkCalls.incrementAndGet();
                    throw new AssertionError("No HTTP request may be sent when persisted custom URL is invalid");
                })
                .build();

        LlmResponse<String> chatRes = OpenAICompatClient.chatCompletions(
                snapshot.getBaseUrl(),
                snapshot.getApiKey(),
                snapshot.getModel(),
                Collections.singletonList(new LlmMessage("user", "PRIVATE_CHAT_CONTENT")),
                0.7f,
                countingClient
        );
        LlmResponse<java.util.List<String>> modelsRes = OpenAICompatClient.fetchModels(
                resolution.effectiveUrl(),
                LlmConfig.getFirstApiKey(LlmPresetRegistry.CUSTOM),
                countingClient
        );

        assertFalse(chatRes.isSuccess());
        assertFalse(modelsRes.isSuccess());
        assertEquals(0, networkCalls.get());

        // Contrast: unset or explicitly cleared custom URL resolves cleanly to USE_DEFAULT.
        ConfigStores.main().remove("LlmApiUrl");
        LlmConfig.BaseUrlResolution unsetRes = LlmConfig.resolveBaseUrl(LlmPresetRegistry.CUSTOM, defaultGeminiUrl);
        assertEquals(LlmConfig.BaseUrlState.USE_DEFAULT, unsetRes.state());
        assertEquals(defaultGeminiUrl, unsetRes.effectiveUrl());

        LlmConfig.setSavedCustomBaseUrl("");
        LlmConfig.BaseUrlResolution clearedRes = LlmConfig.resolveBaseUrl(LlmPresetRegistry.CUSTOM, defaultGeminiUrl);
        assertEquals(LlmConfig.BaseUrlState.USE_DEFAULT, clearedRes.state());
        assertEquals(defaultGeminiUrl, clearedRes.effectiveUrl());
    }
}
