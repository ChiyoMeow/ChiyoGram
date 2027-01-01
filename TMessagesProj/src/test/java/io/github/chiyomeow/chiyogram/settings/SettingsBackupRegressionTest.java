package io.github.chiyomeow.chiyogram.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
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
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.core.config.ConfigValueType;
import io.github.chiyomeow.chiyogram.core.network.NetworkConfig;
import io.github.chiyomeow.chiyogram.features.appearance.dialogs.DialogAppearanceConfig;
import io.github.chiyomeow.chiyogram.features.experimental.ExperimentalConfig;
import io.github.chiyomeow.chiyogram.features.general.GeneralConfig;
import io.github.chiyomeow.chiyogram.features.media.MediaConfig;
import io.github.chiyomeow.chiyogram.features.privacy.exclusions.SaveDeletedPreferences;
import io.github.chiyomeow.chiyogram.features.translator.TranslatorConfig;
import io.github.chiyomeow.chiyogram.features.llm.LlmConfig;
import io.github.chiyomeow.chiyogram.settings.backup.LegacyConfigPolicies;
import io.github.chiyomeow.chiyogram.settings.backup.SettingsBackupCodec;
import io.github.chiyomeow.chiyogram.settings.backup.SettingsBackupService;

public class SettingsBackupRegressionTest {

    @Before
    public void setUpRegistry() {
        ConfigRegistry.clearForTesting();
    }

    @After
    public void tearDownRegistry() {
        ConfigRegistry.clearForTesting();
    }

    private static final String PUSH_SERVICE_TYPE_KEY = "PushServiceType";
    private static final Set<String> DEVICE_PUSH_KEYS = LegacyConfigPolicies.getDeviceSpecificPushKeys();

    private static Map<String, Integer> sampleConfigTypes() {
        Map<String, Integer> types = new HashMap<>();
        types.put("showSeconds", SettingsBackupCodec.TYPE_BOOL);
        types.put("translationProvider", SettingsBackupCodec.TYPE_INT);
        types.put("TransInputToLang", SettingsBackupCodec.TYPE_STRING);
        types.put("lastCheckTime", SettingsBackupCodec.TYPE_LONG);
        types.put("stickerSize", SettingsBackupCodec.TYPE_FLOAT);
        types.put("DeleteAll", SettingsBackupCodec.TYPE_BOOL_LINK_INT);
        types.put(PUSH_SERVICE_TYPE_KEY, SettingsBackupCodec.TYPE_INT);
        types.put("PushServiceTypeUnifiedGateway", SettingsBackupCodec.TYPE_STRING);
        // Mirror real NaConfig.getConfigTypes(): device push keys ARE present in configTypes,
        // so removing the device-specific exclusion guard causes device push tests to fail.
        for (String pushKey : DEVICE_PUSH_KEYS) {
            types.put(pushKey, SettingsBackupCodec.TYPE_STRING);
        }
        return types;
    }

    @Test
    public void exportAndImportPreserveTypedValuesAndPrefixesInFreshStore() {
        LegacyConfigPolicies.registerAll();
        Map<String, Map<String, Object>> sourceStores = new LinkedHashMap<>();
        Map<String, Object> neko = new LinkedHashMap<>();
        neko.put("showSeconds", true);
        neko.put("translationProvider", 7);
        neko.put("TransInputToLang", "en");
        neko.put("lastCheckTime", 1735200000000L);
        neko.put("stickerSize", 16.5f);
        neko.put("DeleteAll", true);
        neko.put(PUSH_SERVICE_TYPE_KEY, 2);
        neko.put("ghostModeReadExclusion_1001", true);
        neko.put("chatNameOverride_-100123456", "My Group");
        neko.put("nax_bookmarks_v2_42_-100123456", "10,20,30");
        neko.put("unknownStaticKey", "shouldBeDropped");
        sourceStores.put(SettingsBackupCodec.STORE_NEKO_CONFIG, neko);

        String exported = SettingsBackupCodec.exportSettingsToJson(
                sp -> sourceStores.getOrDefault(sp, Collections.emptyMap()),
                DEVICE_PUSH_KEYS,
                false,
                4,
                true
        );

        JsonObject parsed = JsonParser.parseString(exported).getAsJsonObject();
        Map<String, Map<String, Object>> restored = SettingsBackupCodec.decodeImport(
                parsed, sampleConfigTypes(), DEVICE_PUSH_KEYS, PUSH_SERVICE_TYPE_KEY);

        Map<String, Object> restoredNeko = restored.get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertNotNull(restoredNeko);
        assertEquals(Boolean.TRUE, restoredNeko.get("showSeconds"));
        assertEquals(Integer.valueOf(7), restoredNeko.get("translationProvider"));
        assertEquals("en", restoredNeko.get("TransInputToLang"));
        assertEquals(Long.valueOf(1735200000000L), restoredNeko.get("lastCheckTime"));
        assertEquals(16.5f, (Float) restoredNeko.get("stickerSize"), 0.0001f);
        assertEquals(Boolean.TRUE, restoredNeko.get("DeleteAll"));
        assertEquals(Integer.valueOf(2), restoredNeko.get(PUSH_SERVICE_TYPE_KEY));
        assertEquals(Boolean.TRUE, restoredNeko.get("ghostModeReadExclusion_1001"));
        assertEquals("My Group", restoredNeko.get("chatNameOverride_-100123456"));
        assertEquals("10,20,30", restoredNeko.get("nax_bookmarks_v2_42_-100123456"));
        assertFalse(restoredNeko.containsKey("unknownStaticKey"));
    }

    @Test
    public void deviceSpecificPushKeysAreExcludedFromExportAndImport() {
        Map<String, Object> neko = new LinkedHashMap<>();
        neko.put("showSeconds", true);
        neko.put("PushServiceTypeUnifiedGateway", "https://gateway.example");
        neko.put(LegacyConfigPolicies.KEY_PUSH_UNIFIED_SIMPLE, "https://push.example/endpoint");
        neko.put(LegacyConfigPolicies.KEY_PUSH_UNIFIED_PRIVATE, "priv-secret");
        neko.put(LegacyConfigPolicies.KEY_PUSH_UNIFIED_PUBLIC, "pub-secret");
        neko.put(LegacyConfigPolicies.KEY_PUSH_UNIFIED_AUTH_SECRET, "auth-secret");

        // Guard 1: explicit deviceSpecificPushKeys set blocks all 4 real keys even with empty ConfigRegistry,
        // while the allowed control key (PushServiceTypeUnifiedGateway) exports cleanly.
        String exported = SettingsBackupCodec.exportSettingsToJson(
                sp -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(sp) ? neko : Collections.emptyMap(),
                DEVICE_PUSH_KEYS,
                false,
                0,
                true
        );
        JsonObject exportedNeko = JsonParser.parseString(exported)
                .getAsJsonObject()
                .getAsJsonObject(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertTrue(exportedNeko.has("showSeconds"));
        assertEquals("https://gateway.example", exportedNeko.get("PushServiceTypeUnifiedGateway").getAsString());
        for (String pushKey : DEVICE_PUSH_KEYS) {
            assertFalse("Device push key must not be exported: " + pushKey, exportedNeko.has(pushKey));
        }

        // Crafted import includes all 4 real keys (which ARE registered in sampleConfigTypes() as TYPE_STRING)
        // plus an allowed string push control key. Removing the device-key filter would cause these to import!
        JsonObject crafted = JsonParser.parseString("{"
                + "\"nkmrcfg\":{"
                + "\"showSeconds\":true,"
                + "\"PushServiceTypeUnifiedGateway\":\"https://gateway.example\","
                + "\"PushServiceTypeUnifiedSimple\":\"https://evil.example/push\","
                + "\"PushServiceTypeUnifiedWebPushPrivateKey\":\"injected-priv\","
                + "\"PushServiceTypeUnifiedWebPushPublicKey\":\"injected-pub\","
                + "\"PushServiceTypeUnifiedWebPushAuthSecret\":\"injected-auth\""
                + "}}").getAsJsonObject();
        Map<String, Object> importedNeko = SettingsBackupCodec.decodeImport(
                crafted, sampleConfigTypes(), DEVICE_PUSH_KEYS, PUSH_SERVICE_TYPE_KEY)
                .get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertEquals(Boolean.TRUE, importedNeko.get("showSeconds"));
        assertEquals("https://gateway.example", importedNeko.get("PushServiceTypeUnifiedGateway"));
        for (String pushKey : DEVICE_PUSH_KEYS) {
            assertNull("Device push key must not be imported via legacy filter: " + pushKey, importedNeko.get(pushKey));
        }

        // Guard 2: ConfigRegistry DEVICE_ONLY policy independently blocks all 4 real keys even when
        // deviceSpecificPushKeys argument is empty.
        LegacyConfigPolicies.registerAll();
        JsonObject exportedViaPolicy = JsonParser.parseString(SettingsBackupCodec.exportSettingsToJson(
                sp -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(sp) ? neko : Collections.emptyMap(),
                Collections.emptySet(),
                false,
                0,
                true
        )).getAsJsonObject().getAsJsonObject(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertEquals("https://gateway.example", exportedViaPolicy.get("PushServiceTypeUnifiedGateway").getAsString());
        for (String pushKey : DEVICE_PUSH_KEYS) {
            assertFalse("Device push key must be blocked by ConfigRegistry DEVICE_ONLY policy: " + pushKey,
                    exportedViaPolicy.has(pushKey));
        }
        Map<String, Object> importedViaPolicy = SettingsBackupCodec.decodeImport(
                crafted, sampleConfigTypes(), Collections.emptySet(), PUSH_SERVICE_TYPE_KEY)
                .get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertEquals("https://gateway.example", importedViaPolicy.get("PushServiceTypeUnifiedGateway"));
        for (String pushKey : DEVICE_PUSH_KEYS) {
            assertNull("Device push key must be blocked on import by DEVICE_ONLY policy: " + pushKey,
                    importedViaPolicy.get(pushKey));
        }
    }

    @Test
    public void apiKeyExportFlagAndCloudModeRespectLegacyFilters() {
        Map<String, Object> neko = new LinkedHashMap<>();
        neko.put("LlmApiKey", "sk-secret");
        neko.put("TranscribeProviderCfApiToken", "cf-token");
        neko.put("TranscribeProviderCfAccountID", "acct-1");
        neko.put("DeepLTranslateKey", "deepl-secret");
        neko.put("GoogleCloudTransKey", "gcp-secret");
        neko.put("showSeconds", true);

        Map<String, Object> main = new LinkedHashMap<>();
        main.put("theme", "Blue");
        main.put("nighttheme", "Night");
        main.put("fons_size", 16);
        main.put("iv_font_size", 18);
        main.put("direct_share", true);

        Map<String, Object> theme = new LinkedHashMap<>();
        theme.put("lastDayTheme", "Blue");

        String noKeysCloud = SettingsBackupCodec.exportSettingsToJson(
                sp -> {
                    if (SettingsBackupCodec.STORE_NEKO_CONFIG.equals(sp)) return neko;
                    if (SettingsBackupCodec.STORE_MAIN_CONFIG.equals(sp)) return main;
                    if (SettingsBackupCodec.STORE_THEME_CONFIG.equals(sp)) return theme;
                    return Collections.emptyMap();
                },
                DEVICE_PUSH_KEYS,
                true,
                0,
                false
        );

        JsonObject root = JsonParser.parseString(noKeysCloud).getAsJsonObject();
        assertFalse(root.has(SettingsBackupCodec.STORE_THEME_CONFIG));
        JsonObject exportedMain = root.getAsJsonObject(SettingsBackupCodec.STORE_MAIN_CONFIG);
        assertFalse(exportedMain.has("theme"));
        assertFalse(exportedMain.has("nighttheme"));
        assertEquals(16, exportedMain.get("fons_size").getAsInt());
        assertEquals(18, exportedMain.get("iv_font_size").getAsInt());
        assertTrue(exportedMain.get("direct_share").getAsBoolean());

        JsonObject exportedNeko = root.getAsJsonObject(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertTrue(exportedNeko.has("showSeconds"));
        assertFalse(exportedNeko.has("LlmApiKey"));
        assertFalse(exportedNeko.has("TranscribeProviderCfApiToken"));
        assertFalse(exportedNeko.has("TranscribeProviderCfAccountID"));
        assertFalse(exportedNeko.has("DeepLTranslateKey"));
        assertFalse(exportedNeko.has("GoogleCloudTransKey"));
    }

    @Test
    public void pushServiceTypeRangeAndTypeMismatchesAreRejectedOnImport() {
        JsonObject invalidPayload = JsonParser.parseString("{"
                + "\"nkmrcfg\":{"
                + "\"showSeconds\":\"not-a-bool\","
                + "\"translationProvider\":true,"
                + "\"lastCheckTime\":12345,"
                + "\"PushServiceType\":99"
                + "}}").getAsJsonObject();

        Map<String, Object> restoredNeko = SettingsBackupCodec.decodeImport(
                invalidPayload, sampleConfigTypes(), DEVICE_PUSH_KEYS, PUSH_SERVICE_TYPE_KEY)
                .get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertTrue(restoredNeko.isEmpty());
    }

    @Test
    public void perChatTranslateInputLangRestoresPositiveNegativeAndMultipleChatsIntoFreshStore() {
        Map<String, Object> sourceNeko = new LinkedHashMap<>();
        sourceNeko.put("translateInputLang", "en");
        sourceNeko.put("translateInputLang_123456", "ja");
        sourceNeko.put("translateInputLang_-123456", "de");
        sourceNeko.put("translateInputLang_-1001987654321", "zh-CN");

        // Export from populated source store.
        String exported = SettingsBackupCodec.exportSettingsToJson(
                sp -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(sp) ? sourceNeko : Collections.emptyMap(),
                DEVICE_PUSH_KEYS,
                false,
                4,
                true
        );

        // Restore into a completely fresh, empty target store (simulating clean install / new device).
        Map<String, Map<String, Object>> freshTargetStores = new LinkedHashMap<>();
        JsonObject parsed = JsonParser.parseString(exported).getAsJsonObject();
        Map<String, Map<String, Object>> decoded = SettingsBackupCodec.decodeImport(
                parsed, sampleConfigTypes(), DEVICE_PUSH_KEYS, PUSH_SERVICE_TYPE_KEY);
        for (Map.Entry<String, Map<String, Object>> entry : decoded.entrySet()) {
            freshTargetStores.computeIfAbsent(entry.getKey(), k -> new LinkedHashMap<>())
                    .putAll(entry.getValue());
        }

        // Simulate app restart by reading from an immutable snapshot of the persisted target store.
        Map<String, Object> persistedAfterRestart = Collections.unmodifiableMap(
                new LinkedHashMap<>(freshTargetStores.get(SettingsBackupCodec.STORE_NEKO_CONFIG)));

        assertEquals("ja", readPerChatLang(persistedAfterRestart, 123456L, "en"));
        assertEquals("de", readPerChatLang(persistedAfterRestart, -123456L, "en"));
        assertEquals("zh-CN", readPerChatLang(persistedAfterRestart, -1001987654321L, "en"));
        // Missing chat key falls back to default language.
        assertFalse(persistedAfterRestart.containsKey("translateInputLang_999999"));
        assertEquals("en", readPerChatLang(persistedAfterRestart, 999999L, "en"));

        // Re-exporting after restart preserves identical per-chat entries.
        String reExported = SettingsBackupCodec.exportSettingsToJson(
                sp -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(sp) ? persistedAfterRestart : Collections.emptyMap(),
                DEVICE_PUSH_KEYS,
                false,
                0,
                true
        );
        JsonObject reExportedNeko = JsonParser.parseString(reExported)
                .getAsJsonObject()
                .getAsJsonObject(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertEquals("ja", reExportedNeko.get("translateInputLang_123456").getAsString());
        assertEquals("de", reExportedNeko.get("translateInputLang_-123456").getAsString());
        assertEquals("zh-CN", reExportedNeko.get("translateInputLang_-1001987654321").getAsString());
    }

    @Test
    public void perChatTranslateInputLangRejectsMalformedKeysAndWrongDataTypes() {
        assertTrue(SettingsBackupCodec.isValidPerChatTranslateLangKey("translateInputLang_123456"));
        assertTrue(SettingsBackupCodec.isValidPerChatTranslateLangKey("translateInputLang_-123456"));
        assertTrue(SettingsBackupCodec.isValidPerChatTranslateLangKey("translateInputLang_" + Long.MIN_VALUE));
        assertTrue(SettingsBackupCodec.isValidPerChatTranslateLangKey("translateInputLang_" + Long.MAX_VALUE));

        assertFalse(SettingsBackupCodec.isValidPerChatTranslateLangKey("translateInputLang_"));
        assertFalse(SettingsBackupCodec.isValidPerChatTranslateLangKey("translateInputLang_abc"));
        assertFalse(SettingsBackupCodec.isValidPerChatTranslateLangKey("translateInputLang_+123"));
        assertFalse(SettingsBackupCodec.isValidPerChatTranslateLangKey("translateInputLang_123_long"));
        assertFalse(SettingsBackupCodec.isValidPerChatTranslateLangKey("translateInputLang_123_float"));
        assertFalse(SettingsBackupCodec.isValidPerChatTranslateLangKey("translateInputLang_99999999999999999999999"));

        JsonObject crafted = JsonParser.parseString("{"
                + "\"nkmrcfg\":{"
                + "\"translateInputLang_123456\":\"ja\","
                + "\"translateInputLang_-123456\":\"fr\","
                + "\"translateInputLang_\":\"en\","
                + "\"translateInputLang_abc\":\"en\","
                + "\"translateInputLang_+123\":\"en\","
                + "\"translateInputLang_123_long\":123,"
                + "\"translateInputLang_123_float\":1.5,"
                + "\"translateInputLang_456_long\":\"en\","
                + "\"translateInputLang_456_float\":\"en\","
                + "\"translateInputLang_99999999999999999999999\":\"en\","
                + "\"translateInputLang_777\":true,"
                + "\"translateInputLang_888\":42,"
                + "\"translateInputLang_999\":[\"en\"],"
                + "\"translateInputLang_1000\":{\"lang\":\"en\"},"
                + "\"translateInputLang_1001\":null"
                + "}}").getAsJsonObject();

        Map<String, Object> restoredNeko = SettingsBackupCodec.decodeImport(
                crafted, sampleConfigTypes(), DEVICE_PUSH_KEYS, PUSH_SERVICE_TYPE_KEY)
                .get(SettingsBackupCodec.STORE_NEKO_CONFIG);

        assertEquals(2, restoredNeko.size());
        assertEquals("ja", restoredNeko.get("translateInputLang_123456"));
        assertEquals("fr", restoredNeko.get("translateInputLang_-123456"));
    }

    @Test
    public void importEnforcesStoreAllowlistAndRejectsSensitiveOrUnknownStores() {
        JsonObject crafted = JsonParser.parseString("{"
                + "\"nkmrcfg\":{\"showSeconds\":true},"
                + "\"mainconfig\":{\"fons_size\":16},"
                + "\"nekox_config\":{\"custom_app_id\":12345,\"custom_app_hash\":\"injected\"},"
                + "\"chiyo_updater\":{\"rate_limit_until_long\":9999999999},"
                + "\"evil_arbitrary_prefs\":{\"pwned\":true}"
                + "}").getAsJsonObject();

        Map<String, Map<String, Object>> decoded = SettingsBackupCodec.decodeImport(
                crafted, sampleConfigTypes(), DEVICE_PUSH_KEYS, PUSH_SERVICE_TYPE_KEY);

        assertTrue(decoded.containsKey(SettingsBackupCodec.STORE_NEKO_CONFIG));
        assertTrue(decoded.containsKey(SettingsBackupCodec.STORE_MAIN_CONFIG));
        assertEquals(Integer.valueOf(16), decoded.get(SettingsBackupCodec.STORE_MAIN_CONFIG).get("fons_size"));
        assertFalse(decoded.containsKey(ConfigStores.STORE_LEGACY_API));
        assertFalse(decoded.containsKey(ConfigStores.STORE_UPDATER));
        assertFalse(decoded.containsKey("evil_arbitrary_prefs"));
    }

    @Test
    public void registeredKeysObeyExplicitBackupPolicyAndValueValidators() {
        ConfigRegistry.register(ConfigKey.intKey(
                ConfigStores.STORE_MAIN, "AutoUpdateChannel", 0, BackupPolicy.NORMAL, ConfigScope.GLOBAL,
                v -> v >= 0 && v <= 2));
        ConfigRegistry.register(ConfigKey.stringKey(
                ConfigStores.STORE_MAIN, "normalKeyWithSuffixKey", "ok", BackupPolicy.NORMAL, ConfigScope.GLOBAL, null));
        ConfigRegistry.register(ConfigKey.stringKey(
                ConfigStores.STORE_MAIN, "customProviderSecret", "", BackupPolicy.EXPLICIT_OPT_IN, ConfigScope.GLOBAL, null));
        ConfigRegistry.register(ConfigKey.stringKey(
                ConfigStores.STORE_MAIN, "deviceRegistrationId", "", BackupPolicy.DEVICE_ONLY, ConfigScope.DEVICE, null));
        ConfigRegistry.register(ConfigKey.stringKey(
                ConfigStores.STORE_MAIN, "localPasscodeDigest", "", BackupPolicy.NEVER, ConfigScope.DEVICE, null));

        Map<String, Object> sourceNeko = new LinkedHashMap<>();
        sourceNeko.put("AutoUpdateChannel", 1);
        sourceNeko.put("normalKeyWithSuffixKey", "visible");
        sourceNeko.put("customProviderSecret", "opt-in-secret");
        sourceNeko.put("deviceRegistrationId", "device-only-val");
        sourceNeko.put("localPasscodeDigest", "never-export-val");

        // Export with includeApiKeys = false
        JsonObject exportedNoKeys = JsonParser.parseString(SettingsBackupCodec.exportSettingsToJson(
                sp -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(sp) ? sourceNeko : Collections.emptyMap(),
                DEVICE_PUSH_KEYS, false, 0, false
        )).getAsJsonObject().getAsJsonObject(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertEquals(1, exportedNoKeys.get("AutoUpdateChannel").getAsInt());
        assertEquals("visible", exportedNoKeys.get("normalKeyWithSuffixKey").getAsString());
        assertFalse(exportedNoKeys.has("customProviderSecret"));
        assertFalse(exportedNoKeys.has("deviceRegistrationId"));
        assertFalse(exportedNoKeys.has("localPasscodeDigest"));

        // Export with includeApiKeys = true includes EXPLICIT_OPT_IN, still excludes DEVICE_ONLY & NEVER
        JsonObject exportedWithKeys = JsonParser.parseString(SettingsBackupCodec.exportSettingsToJson(
                sp -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(sp) ? sourceNeko : Collections.emptyMap(),
                DEVICE_PUSH_KEYS, false, 0, true
        )).getAsJsonObject().getAsJsonObject(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertEquals("opt-in-secret", exportedWithKeys.get("customProviderSecret").getAsString());
        assertFalse(exportedWithKeys.has("deviceRegistrationId"));
        assertFalse(exportedWithKeys.has("localPasscodeDigest"));

        // Crafted import trying to inject DEVICE_ONLY / NEVER / invalid AutoUpdateChannel
        JsonObject craftedImport = JsonParser.parseString("{"
                + "\"nkmrcfg\":{"
                + "\"AutoUpdateChannel\":99,"
                + "\"normalKeyWithSuffixKey\":\"restored\","
                + "\"customProviderSecret\":\"restored-secret\","
                + "\"deviceRegistrationId\":\"injected-device\","
                + "\"localPasscodeDigest\":\"injected-pass\""
                + "}}").getAsJsonObject();

        Map<String, Object> importedNeko = SettingsBackupCodec.decodeImport(
                craftedImport, Collections.emptyMap(), DEVICE_PUSH_KEYS, PUSH_SERVICE_TYPE_KEY)
                .get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertFalse("Out-of-range AutoUpdateChannel must be rejected by validator", importedNeko.containsKey("AutoUpdateChannel"));
        assertEquals("restored", importedNeko.get("normalKeyWithSuffixKey"));
        assertEquals("restored-secret", importedNeko.get("customProviderSecret"));
        assertFalse(importedNeko.containsKey("deviceRegistrationId"));
        assertFalse(importedNeko.containsKey("localPasscodeDigest"));

        // Valid AutoUpdateChannel restores cleanly even when legacy configTypes map is empty
        JsonObject validChannelImport = JsonParser.parseString("{\"nkmrcfg\":{\"AutoUpdateChannel\":2}}").getAsJsonObject();
        Map<String, Object> restoredChannel = SettingsBackupCodec.decodeImport(
                validChannelImport, Collections.emptyMap(), DEVICE_PUSH_KEYS, PUSH_SERVICE_TYPE_KEY)
                .get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertEquals(Integer.valueOf(2), restoredChannel.get("AutoUpdateChannel"));
    }

    @Test
    public void defaultExportExcludesAllRegisteredSensitiveKeysUnlessExplicitlyOptedIn() {
        assertFalse("SettingsBackupService must default to excluding API keys",
                SettingsBackupService.DEFAULT_INCLUDE_API_KEYS);
        LlmConfig.registerAll();
        LegacyConfigPolicies.registerAll();

        java.util.List<String> allSensitiveKeys = new java.util.ArrayList<>(LegacyConfigPolicies.EXPLICIT_OPT_IN_API_KEYS);
        for (ConfigKey.StringKey llmKey : LlmConfig.ALL_API_KEYS) {
            allSensitiveKeys.add(llmKey.getKey());
        }
        for (ConfigKey.StringKey translatorKey : TranslatorConfig.ALL_API_KEYS) {
            allSensitiveKeys.add(translatorKey.getKey());
        }

        Map<String, Object> neko = new LinkedHashMap<>();
        neko.put("showSeconds", true);
        neko.put("HideKeyboardOnChatScroll", true);
        for (String sensitiveKey : allSensitiveKeys) {
            assertEquals("Expected EXPLICIT_OPT_IN policy for " + sensitiveKey,
                    BackupPolicy.EXPLICIT_OPT_IN,
                    ConfigRegistry.findBackupPolicy(ConfigStores.STORE_MAIN, sensitiveKey));
            neko.put(sensitiveKey, "secret-" + sensitiveKey);
        }
        for (String pushKey : LegacyConfigPolicies.DEVICE_SPECIFIC_PUSH_KEYS) {
            assertEquals("Expected DEVICE_ONLY policy for " + pushKey,
                    BackupPolicy.DEVICE_ONLY,
                    ConfigRegistry.findBackupPolicy(ConfigStores.STORE_MAIN, pushKey));
            neko.put(pushKey, "device-" + pushKey);
        }
        assertEquals(BackupPolicy.NEVER, ConfigRegistry.findBackupPolicy(ConfigStores.STORE_LEGACY_API, "custom_api"));
        assertEquals(BackupPolicy.NEVER, ConfigRegistry.findBackupPolicy(ConfigStores.STORE_LEGACY_API, "custom_app_id"));
        assertEquals(BackupPolicy.NEVER, ConfigRegistry.findBackupPolicy(ConfigStores.STORE_LEGACY_API, "custom_app_hash"));

        // Default export overload omits all EXPLICIT_OPT_IN and DEVICE_ONLY keys.
        JsonObject defaultExportedNeko = JsonParser.parseString(SettingsBackupCodec.exportSettingsToJson(
                sp -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(sp) ? neko : Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                false,
                0
        )).getAsJsonObject().getAsJsonObject(SettingsBackupCodec.STORE_NEKO_CONFIG);

        assertEquals(Boolean.TRUE, defaultExportedNeko.get("showSeconds").getAsBoolean());
        assertEquals(Boolean.TRUE, defaultExportedNeko.get("HideKeyboardOnChatScroll").getAsBoolean());
        for (String sensitiveKey : allSensitiveKeys) {
            assertFalse("Default export must omit sensitive key: " + sensitiveKey,
                    defaultExportedNeko.has(sensitiveKey));
        }
        for (String pushKey : LegacyConfigPolicies.DEVICE_SPECIFIC_PUSH_KEYS) {
            assertFalse("Default export must omit device push key: " + pushKey,
                    defaultExportedNeko.has(pushKey));
        }

        // Explicit opt-in exports EXPLICIT_OPT_IN keys while still omitting DEVICE_ONLY keys.
        JsonObject optedInNeko = JsonParser.parseString(SettingsBackupCodec.exportSettingsToJson(
                sp -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(sp) ? neko : Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                false,
                0,
                true
        )).getAsJsonObject().getAsJsonObject(SettingsBackupCodec.STORE_NEKO_CONFIG);

        for (String sensitiveKey : allSensitiveKeys) {
            assertEquals("secret-" + sensitiveKey, optedInNeko.get(sensitiveKey).getAsString());
        }
        for (String pushKey : LegacyConfigPolicies.DEVICE_SPECIFIC_PUSH_KEYS) {
            assertFalse("Opt-in export must still omit device push key: " + pushKey,
                    optedInNeko.has(pushKey));
        }
    }

    @Test
    public void importRejectsLossyFractionalAndOverflowNumbersForIntAndLongKeys() {
        ConfigRegistry.register(ConfigKey.intKey(
                ConfigStores.STORE_MAIN, "AutoUpdateChannel", 0, BackupPolicy.NORMAL, ConfigScope.GLOBAL,
                v -> v >= 0 && v <= 2));

        String[] badChannelValues = {"1.9", "2.5", "4294967298", "-4294967298", "1e30", "9", "-1", "\"1\"", "true"};
        for (String badVal : badChannelValues) {
            JsonObject crafted = JsonParser.parseString(
                    "{\"nkmrcfg\":{\"AutoUpdateChannel\":" + badVal + "}}").getAsJsonObject();
            Map<String, Object> restored = SettingsBackupCodec.decodeImport(
                    crafted, sampleConfigTypes(), DEVICE_PUSH_KEYS, PUSH_SERVICE_TYPE_KEY)
                    .get(SettingsBackupCodec.STORE_NEKO_CONFIG);
            assertFalse("Invalid AutoUpdateChannel must be rejected: " + badVal,
                    restored.containsKey("AutoUpdateChannel"));
        }

        // Lossy / overflow values for legacy int, PushServiceType, and long keys are also rejected.
        JsonObject badLegacyNumbers = JsonParser.parseString("{"
                + "\"nkmrcfg\":{"
                + "\"translationProvider\":3.7,"
                + "\"PushServiceType\":1.9,"
                + "\"lastCheckTime_long\":123.45"
                + "}}").getAsJsonObject();
        Map<String, Object> restoredBad = SettingsBackupCodec.decodeImport(
                badLegacyNumbers, sampleConfigTypes(), DEVICE_PUSH_KEYS, PUSH_SERVICE_TYPE_KEY)
                .get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertTrue("All lossy numbers must be rejected: " + restoredBad, restoredBad.isEmpty());

        JsonObject overflowLong = JsonParser.parseString(
                "{\"nkmrcfg\":{\"lastCheckTime_long\":99999999999999999999999}}").getAsJsonObject();
        Map<String, Object> restoredOverflow = SettingsBackupCodec.decodeImport(
                overflowLong, sampleConfigTypes(), DEVICE_PUSH_KEYS, PUSH_SERVICE_TYPE_KEY)
                .get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertFalse(restoredOverflow.containsKey("lastCheckTime"));

        // Exact values still restore properly.
        JsonObject validNumbers = JsonParser.parseString("{"
                + "\"nkmrcfg\":{"
                + "\"AutoUpdateChannel\":1,"
                + "\"translationProvider\":3,"
                + "\"PushServiceType\":2,"
                + "\"lastCheckTime_long\":1735200000000"
                + "}}").getAsJsonObject();
        Map<String, Object> restoredGood = SettingsBackupCodec.decodeImport(
                validNumbers, sampleConfigTypes(), DEVICE_PUSH_KEYS, PUSH_SERVICE_TYPE_KEY)
                .get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertEquals(Integer.valueOf(1), restoredGood.get("AutoUpdateChannel"));
        assertEquals(Integer.valueOf(3), restoredGood.get("translationProvider"));
        assertEquals(Integer.valueOf(2), restoredGood.get(PUSH_SERVICE_TYPE_KEY));
        assertEquals(Long.valueOf(1735200000000L), restoredGood.get("lastCheckTime"));
    }

    @Test
    public void telegramStoresEnforceTwoLevelKeyTypeRangeAndPasscodeProtection() {
        // Export from userconfing must never emit passcode credentials.
        Map<String, Object> userSource = new LinkedHashMap<>();
        userSource.put("saveIncomingPhotos", true);
        userSource.put("autoLockIn", 3600);
        userSource.put("useFingerprint", true);
        userSource.put("passcodeHash", "legacy-secret-hash");
        userSource.put("passcodeHash1", "v1-secret-hash");
        userSource.put("passcodeSalt", "secret-salt");
        userSource.put("passcodeType", 1);

        JsonObject exportedUser = JsonParser.parseString(SettingsBackupCodec.exportSettingsToJson(
                sp -> SettingsBackupCodec.STORE_USER_CONFIG.equals(sp) ? userSource : Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                false,
                0,
                true
        )).getAsJsonObject().getAsJsonObject(SettingsBackupCodec.STORE_USER_CONFIG);
        assertTrue(exportedUser.get("saveIncomingPhotos").getAsBoolean());
        assertEquals(3600, exportedUser.get("autoLockIn").getAsInt());
        assertTrue(exportedUser.get("useFingerprint").getAsBoolean());
        assertFalse(exportedUser.has("passcodeHash"));
        assertFalse(exportedUser.has("passcodeHash1"));
        assertFalse(exportedUser.has("passcodeSalt"));
        assertFalse(exportedUser.has("passcodeType"));

        // Crafted import across userconfing, mainconfig, themeconfig with mix of valid & malicious entries.
        JsonObject crafted = JsonParser.parseString("{"
                + "\"userconfing\":{"
                + "\"saveIncomingPhotos\":true,"
                + "\"autoLockIn\":1800,"
                + "\"useFingerprint\":false,"
                + "\"passcodeHash\":\"injected\","
                + "\"passcodeHash1\":\"injected\","
                + "\"passcodeSalt\":\"injected\","
                + "\"passcodeType\":1,"
                + "\"pushAuthKey\":\"injected\","
                + "\"unknownUserKey\":true"
                + "},"
                + "\"mainconfig\":{"
                + "\"fons_size\":18,"
                + "\"iv_font_size\":16,"
                + "\"direct_share\":true,"
                + "\"bubbleRadius\":\"not-an-int\","
                + "\"autoNightBrighnessThreshold_float\":0.25,"
                + "\"autoNightLocationLatitude3_long\":4630826316843712512,"
                + "\"autoNightLocationLongitude3_long\":4633187891898314916,"
                + "\"autoNightCityName\":\"fake-city\","
                + "\"directShareHash2\":\"device-hash\","
                + "\"injectedUnknownKey\":true"
                + "}"
                + "}").getAsJsonObject();

        Map<String, Map<String, Object>> decoded = SettingsBackupCodec.decodeImport(
                crafted, sampleConfigTypes(), DEVICE_PUSH_KEYS, PUSH_SERVICE_TYPE_KEY);

        Map<String, Object> restoredUser = decoded.get(SettingsBackupCodec.STORE_USER_CONFIG);
        assertEquals(3, restoredUser.size());
        assertEquals(Boolean.TRUE, restoredUser.get("saveIncomingPhotos"));
        assertEquals(Integer.valueOf(1800), restoredUser.get("autoLockIn"));
        assertEquals(Boolean.FALSE, restoredUser.get("useFingerprint"));

        Map<String, Object> restoredMain = decoded.get(SettingsBackupCodec.STORE_MAIN_CONFIG);
        assertEquals(Integer.valueOf(18), restoredMain.get("fons_size"));
        assertEquals(Integer.valueOf(16), restoredMain.get("iv_font_size"));
        assertEquals(Boolean.TRUE, restoredMain.get("direct_share"));
        assertEquals(0.25f, (Float) restoredMain.get("autoNightBrighnessThreshold"), 0.0001f);
        assertFalse("Device location latitude must be rejected", restoredMain.containsKey("autoNightLocationLatitude3"));
        assertFalse("Device location longitude must be rejected", restoredMain.containsKey("autoNightLocationLongitude3"));
        assertFalse("Device city name must be rejected", restoredMain.containsKey("autoNightCityName"));
        assertFalse("Device directShareHash2 must be rejected", restoredMain.containsKey("directShareHash2"));
        assertFalse("Wrong-typed bubbleRadius must be rejected", restoredMain.containsKey("bubbleRadius"));
        assertFalse("Unknown mainconfig key must be rejected", restoredMain.containsKey("injectedUnknownKey"));

        // Verify valid themeconfig keys restore while wrong-type/unknown/malformed keys are rejected.
        JsonObject validTheme = JsonParser.parseString("{"
                + "\"themeconfig\":{"
                + "\"lastDayTheme\":\"Blue\","
                + "\"lastDarkCustomThemeAccentId\":99,"
                + "\"accent_current_bluebubbles.attheme\":5,"
                + "\"accents_bluebubbles.attheme\":\"base64data\","
                + "\"Blue_5_owp\":\"{}\","
                + "\"2remoteThemesHash_long\":123456789,"
                + "\"accent_current_\":5,"
                + "\"_owp\":\"{}\","
                + "\"unknownThemeKey\":\"injected\""
                + "}}").getAsJsonObject();
        Map<String, Object> restoredTheme = SettingsBackupCodec.decodeImport(
                validTheme, sampleConfigTypes(), DEVICE_PUSH_KEYS, PUSH_SERVICE_TYPE_KEY)
                .get(SettingsBackupCodec.STORE_THEME_CONFIG);
        assertEquals(6, restoredTheme.size());
        assertEquals("Blue", restoredTheme.get("lastDayTheme"));
        assertEquals(Integer.valueOf(99), restoredTheme.get("lastDarkCustomThemeAccentId"));
        assertEquals(Integer.valueOf(5), restoredTheme.get("accent_current_bluebubbles.attheme"));
        assertEquals("base64data", restoredTheme.get("accents_bluebubbles.attheme"));
        assertEquals("{}", restoredTheme.get("Blue_5_owp"));
        assertEquals(Long.valueOf(123456789L), restoredTheme.get("2remoteThemesHash"));

        JsonObject wrongTypes = JsonParser.parseString("{"
                + "\"userconfing\":{\"saveIncomingPhotos\":1,\"autoLockIn\":-5},"
                + "\"mainconfig\":{\"bubbleRadius\":17.5,\"fons_size\":0,\"direct_share\":1},"
                + "\"themeconfig\":{\"lastDayTheme\":42,\"accent_current_bluebubbles.attheme\":\"5\"}"
                + "}").getAsJsonObject();
        Map<String, Map<String, Object>> rejected = SettingsBackupCodec.decodeImport(
                wrongTypes, sampleConfigTypes(), DEVICE_PUSH_KEYS, PUSH_SERVICE_TYPE_KEY);
        assertTrue(rejected.get(SettingsBackupCodec.STORE_USER_CONFIG).isEmpty());
        assertTrue(rejected.get(SettingsBackupCodec.STORE_MAIN_CONFIG).isEmpty());
        assertTrue(rejected.get(SettingsBackupCodec.STORE_THEME_CONFIG).isEmpty());
    }

    @Test
    public void telegramMainConfigRoundTripsRealPhysicalFontSizeAndDirectShareKeys() {
        Map<String, Object> mainSource = new LinkedHashMap<>();
        mainSource.put("fons_size", 18);
        mainSource.put("iv_font_size", 20);
        mainSource.put("direct_share", true);
        mainSource.put("raise_to_speak", true);
        mainSource.put("smoothKeyboard2", true);
        mainSource.put("directShareHash2", "hash-v2");
        mainSource.put("keep_media", 2);
        mainSource.put("ChatSwipeAction", 1);
        mainSource.put("language", "en");
        mainSource.put("bubbleRadius", 15);
        mainSource.put("theme", "Blue");
        mainSource.put("nighttheme", "Night");
        // Legacy misspelled keys that Telegram Core never actually reads must not be exported.
        mainSource.put("fontSize", 99);
        mainSource.put("ivFontSize", 99);
        mainSource.put("directShare", false);
        mainSource.put("lang_code", "xx");

        String localExport = SettingsBackupCodec.exportSettingsToJson(
                sp -> SettingsBackupCodec.STORE_MAIN_CONFIG.equals(sp) ? mainSource : Collections.emptyMap(),
                DEVICE_PUSH_KEYS,
                false,
                0
        );
        JsonObject localParsed = JsonParser.parseString(localExport).getAsJsonObject();
        JsonObject exportedMain = localParsed.getAsJsonObject(SettingsBackupCodec.STORE_MAIN_CONFIG);

        assertEquals(18, exportedMain.get("fons_size").getAsInt());
        assertEquals(20, exportedMain.get("iv_font_size").getAsInt());
        assertTrue(exportedMain.get("direct_share").getAsBoolean());
        assertTrue(exportedMain.get("raise_to_speak").getAsBoolean());
        assertTrue(exportedMain.get("smoothKeyboard2").getAsBoolean());
        assertFalse("Device-local directShareHash2 must never be exported", exportedMain.has("directShareHash2"));
        assertEquals(2, exportedMain.get("keep_media").getAsInt());
        assertEquals(1, exportedMain.get("ChatSwipeAction").getAsInt());
        assertEquals("en", exportedMain.get("language").getAsString());
        assertEquals(15, exportedMain.get("bubbleRadius").getAsInt());
        assertEquals("Blue", exportedMain.get("theme").getAsString());
        assertEquals("Night", exportedMain.get("nighttheme").getAsString());
        assertFalse(exportedMain.has("fontSize"));
        assertFalse(exportedMain.has("ivFontSize"));
        assertFalse(exportedMain.has("directShare"));
        assertFalse(exportedMain.has("lang_code"));

        Map<String, Object> restoredMain = SettingsBackupCodec.decodeImport(
                localParsed, sampleConfigTypes(), DEVICE_PUSH_KEYS, PUSH_SERVICE_TYPE_KEY)
                .get(SettingsBackupCodec.STORE_MAIN_CONFIG);
        assertEquals(11, restoredMain.size());
        assertEquals(Integer.valueOf(18), restoredMain.get("fons_size"));
        assertEquals(Integer.valueOf(20), restoredMain.get("iv_font_size"));
        assertEquals(Boolean.TRUE, restoredMain.get("direct_share"));
        assertEquals(Boolean.TRUE, restoredMain.get("raise_to_speak"));
        assertEquals(Boolean.TRUE, restoredMain.get("smoothKeyboard2"));
        assertFalse(restoredMain.containsKey("directShareHash2"));
        assertEquals(Integer.valueOf(2), restoredMain.get("keep_media"));
        assertEquals(Integer.valueOf(1), restoredMain.get("ChatSwipeAction"));
        assertEquals("en", restoredMain.get("language"));
        assertEquals(Integer.valueOf(15), restoredMain.get("bubbleRadius"));
        assertEquals("Blue", restoredMain.get("theme"));
        assertEquals("Night", restoredMain.get("nighttheme"));
    }

    @Test
    public void defaultAndOptInBackupsNeverExportOrImportPreciseLocationOrDeviceShareHash() {
        Map<String, Object> mainSource = new LinkedHashMap<>();
        // Normal preferences that SHOULD back up and restore
        mainSource.put("direct_share", true);
        mainSource.put("selectedAutoNightType", 1);
        mainSource.put("autoNightScheduleByLocation", true);
        mainSource.put("autoNightBrighnessThreshold", 0.35f);
        mainSource.put("autoNightDayStartTime", 1320);
        mainSource.put("autoNightDayEndTime", 480);
        // Device-local / precise-location privacy keys that MUST NOT export or import
        mainSource.put("autoNightCityName", "Tokyo");
        mainSource.put("autoNightLocationLatitude3", Double.doubleToRawLongBits(35.6762));
        mainSource.put("autoNightLocationLongitude3", Double.doubleToRawLongBits(139.6503));
        mainSource.put("directShareHash2", "local-device-share-hash");

        for (boolean isCloud : new boolean[]{false, true}) {
            for (boolean includeApiKeys : new boolean[]{false, true}) {
                String json = SettingsBackupCodec.exportSettingsToJson(
                        sp -> SettingsBackupCodec.STORE_MAIN_CONFIG.equals(sp) ? mainSource : Collections.emptyMap(),
                        DEVICE_PUSH_KEYS,
                        isCloud,
                        0,
                        includeApiKeys
                );
                JsonObject exportedMain = JsonParser.parseString(json)
                        .getAsJsonObject()
                        .getAsJsonObject(SettingsBackupCodec.STORE_MAIN_CONFIG);

                assertTrue(exportedMain.get("direct_share").getAsBoolean());
                assertEquals(1, exportedMain.get("selectedAutoNightType").getAsInt());
                assertTrue(exportedMain.get("autoNightScheduleByLocation").getAsBoolean());
                assertEquals(0.35f, exportedMain.get("autoNightBrighnessThreshold_float").getAsFloat(), 0.0001f);
                assertEquals(1320, exportedMain.get("autoNightDayStartTime").getAsInt());
                assertEquals(480, exportedMain.get("autoNightDayEndTime").getAsInt());

                assertFalse("autoNightCityName must never be exported", exportedMain.has("autoNightCityName"));
                assertFalse("autoNightLocationLatitude3 must never be exported",
                        exportedMain.has("autoNightLocationLatitude3_long"));
                assertFalse("autoNightLocationLongitude3 must never be exported",
                        exportedMain.has("autoNightLocationLongitude3_long"));
                assertFalse("directShareHash2 must never be exported", exportedMain.has("directShareHash2"));
            }
        }

        // Crafted import containing precise GPS bits and share hash must be dropped.
        JsonObject crafted = JsonParser.parseString("{"
                + "\"mainconfig\":{"
                + "\"direct_share\":true,"
                + "\"selectedAutoNightType\":1,"
                + "\"autoNightScheduleByLocation\":true,"
                + "\"autoNightCityName\":\"Tokyo\","
                + "\"autoNightLocationLatitude3_long\":" + Double.doubleToRawLongBits(35.6762) + ","
                + "\"autoNightLocationLongitude3_long\":" + Double.doubleToRawLongBits(139.6503) + ","
                + "\"directShareHash2\":\"injected-device-hash\""
                + "}}").getAsJsonObject();

        Map<String, Object> restoredMain = SettingsBackupCodec.decodeImport(
                crafted, sampleConfigTypes(), DEVICE_PUSH_KEYS, PUSH_SERVICE_TYPE_KEY)
                .get(SettingsBackupCodec.STORE_MAIN_CONFIG);
        assertEquals(3, restoredMain.size());
        assertEquals(Boolean.TRUE, restoredMain.get("direct_share"));
        assertEquals(Integer.valueOf(1), restoredMain.get("selectedAutoNightType"));
        assertEquals(Boolean.TRUE, restoredMain.get("autoNightScheduleByLocation"));
        assertFalse(restoredMain.containsKey("autoNightCityName"));
        assertFalse(restoredMain.containsKey("autoNightLocationLatitude3"));
        assertFalse(restoredMain.containsKey("autoNightLocationLongitude3"));
        assertFalse(restoredMain.containsKey("directShareHash2"));
    }

    @Test
    public void dynamicPreferenceKeysRequireValidFormatAndExactTypeViaConfigRegistryRules() {
        LegacyConfigPolicies.registerAll();

        JsonObject validAndInvalid = JsonParser.parseString("{"
                + "\"nkmrcfg\":{"
                + "\"ghostModeReadExclusion_43\":true,"
                + "\"ghostModeTypingExclusion_43\":false,"
                + "\"saveDeletedExclusion_43\":true,"
                + "\"customForumTabs_-100123\":true,"
                + "\"chatNameOverride_-100123\":\"Team Chat\","
                + "\"userNameOverride_999\":\"Alice\","
                + "\"useLocalQuoteColorData_999\":\"{\\\"colorId\\\":1}\","
                + "\"useLocalEmojiStatusData_999\":\"{\\\"documentId\\\":5}\","
                + "\"nax_bookmarks_v1_0_-100123\":\"1,2\","
                + "\"nax_bookmarks_v2_999_-100123\":\"3,4\","
                + "\"translateInputLang_-100123\":\"ja\","
                + "\"ghostModeReadExclusion_42\":\"not-a-bool\","
                + "\"ghostModeReadExclusion_x\":true,"
                + "\"ghostModeReadExclusion_-5\":true,"
                + "\"ghostModeReadExclusion_43_long\":1,"
                + "\"ghostModeTypingExclusion_44\":1,"
                + "\"saveDeletedExclusion_abc\":true,"
                + "\"customForumTabs_123\":\"true\","
                + "\"chatNameOverride_123\":true,"
                + "\"chatNameOverride_abc\":\"x\","
                + "\"userNameOverride_\":\"x\","
                + "\"useLocalQuoteColorData_999_long\":123,"
                + "\"useLocalQuoteColorData_888\":123,"
                + "\"useLocalEmojiStatusData_x\":\"{}\","
                + "\"nax_bookmarks_v2_999_-100\":true,"
                + "\"nax_bookmarks_v2_bad_100\":\"1\","
                + "\"nax_bookmarks_v2_999_bad\":\"1\","
                + "\"nax_bookmarks_v2_999_100_extra\":\"1\","
                + "\"nax_bookmarks_evil\":\"1\""
                + "}}").getAsJsonObject();

        Map<String, Object> restored = SettingsBackupCodec.decodeImport(
                validAndInvalid, sampleConfigTypes(), DEVICE_PUSH_KEYS, PUSH_SERVICE_TYPE_KEY)
                .get(SettingsBackupCodec.STORE_NEKO_CONFIG);

        assertEquals(10, restored.size());
        assertEquals(Boolean.TRUE, restored.get("ghostModeReadExclusion_43"));
        assertEquals(Boolean.FALSE, restored.get("ghostModeTypingExclusion_43"));
        assertEquals(Boolean.TRUE, restored.get("saveDeletedExclusion_43"));
        assertEquals(Boolean.TRUE, restored.get("customForumTabs_-100123"));
        assertEquals("Team Chat", restored.get("chatNameOverride_-100123"));
        assertEquals("Alice", restored.get("userNameOverride_999"));
        assertEquals("{\"colorId\":1}", restored.get("useLocalQuoteColorData_999"));
        assertEquals("{\"documentId\":5}", restored.get("useLocalEmojiStatusData_999"));
        assertFalse("Ambiguous slot-indexed v1 bookmark keys must be skipped on import",
                restored.containsKey("nax_bookmarks_v1_0_-100123"));
        assertEquals("3,4", restored.get("nax_bookmarks_v2_999_-100123"));
        assertEquals("ja", restored.get("translateInputLang_-100123"));

        assertFalse(restored.containsKey("ghostModeReadExclusion_42"));
        assertFalse(restored.containsKey("ghostModeReadExclusion_x"));
        assertFalse(restored.containsKey("ghostModeReadExclusion_-5"));
        assertFalse(restored.containsKey("saveDeletedExclusion_abc"));
        assertFalse(restored.containsKey("customForumTabs_123"));
        assertFalse(restored.containsKey("chatNameOverride_123"));
        assertFalse(restored.containsKey("chatNameOverride_abc"));
        assertFalse(restored.containsKey("userNameOverride_"));
        assertFalse(restored.containsKey("useLocalQuoteColorData_888"));
        assertFalse(restored.containsKey("useLocalEmojiStatusData_x"));
        assertFalse(restored.containsKey("nax_bookmarks_v2_999_-100"));
        assertFalse(restored.containsKey("nax_bookmarks_v2_bad_100"));
        assertFalse(restored.containsKey("nax_bookmarks_v2_999_bad"));
        assertFalse(restored.containsKey("nax_bookmarks_v2_999_100_extra"));
        assertFalse(restored.containsKey("nax_bookmarks_evil"));
    }

    private static String readPerChatLang(Map<String, Object> store, long chatId, String fallback) {
        Object val = store.get(SettingsBackupCodec.TRANSLATE_INPUT_LANG_PREFIX + chatId);
        return val instanceof String ? (String) val : fallback;
    }

    @Test
    public void customDohIsExcludedFromDefaultBackupsAndReconciledOnRestore() {
        NetworkConfig.registerAll();
        assertEquals(BackupPolicy.EXPLICIT_OPT_IN,
                ConfigRegistry.findBackupPolicy(ConfigStores.STORE_MAIN, NetworkConfig.KEY_CUSTOM_DOH));

        Map<String, Object> neko = new LinkedHashMap<>();
        neko.put(NetworkConfig.KEY_DNS_TYPE, NetworkConfig.DNS_TYPE_CUSTOM_DOH);
        neko.put(NetworkConfig.KEY_CUSTOM_DOH, "https://dns.nextdns.io/private-profile-marker");

        // Both local and cloud default exports (includeApiKeys=false) MUST omit CustomDoH.
        for (boolean isCloud : new boolean[]{false, true}) {
            String exported = SettingsBackupCodec.exportSettingsToJson(
                    sp -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(sp) ? neko : Collections.emptyMap(),
                    DEVICE_PUSH_KEYS,
                    isCloud,
                    0,
                    false
            );
            assertFalse("Private DoH marker leaked when isCloud=" + isCloud,
                    exported.contains("private-profile-marker"));
            JsonObject exportedNeko = JsonParser.parseString(exported)
                    .getAsJsonObject()
                    .getAsJsonObject(SettingsBackupCodec.STORE_NEKO_CONFIG);
            assertFalse(exportedNeko.has(NetworkConfig.KEY_CUSTOM_DOH));
            assertEquals(NetworkConfig.DNS_TYPE_CUSTOM_DOH,
                    exportedNeko.get(NetworkConfig.KEY_DNS_TYPE).getAsInt());

            // Restoring that default backup onto a fresh device MUST downgrade DnsType to DEFAULT
            // instead of leaving DNS_TYPE_CUSTOM_DOH active without an endpoint.
            SettingsBackupCodec.ImportPlan freshPlan = SettingsBackupCodec.planImport(
                    JsonParser.parseString(exported).getAsJsonObject(),
                    sampleConfigTypes(),
                    DEVICE_PUSH_KEYS,
                    PUSH_SERVICE_TYPE_KEY,
                    sp -> Collections.emptyMap()
            );
            assertEquals(Integer.valueOf(NetworkConfig.DNS_TYPE_DEFAULT),
                    freshPlan.decodedByStore.get(SettingsBackupCodec.STORE_NEKO_CONFIG)
                            .get(NetworkConfig.KEY_DNS_TYPE));

            // Restoring onto a device that already has an inactive leftover CustomDoH (while on SYSTEM)
            // MUST also downgrade rather than silently activating the leftover URL.
            Map<String, Object> inactiveLeftover = new LinkedHashMap<>();
            inactiveLeftover.put(NetworkConfig.KEY_DNS_TYPE, NetworkConfig.DNS_TYPE_SYSTEM);
            inactiveLeftover.put(NetworkConfig.KEY_CUSTOM_DOH, "https://old.doh.example/dns-query");
            SettingsBackupCodec.ImportPlan leftoverPlan = SettingsBackupCodec.planImport(
                    JsonParser.parseString(exported).getAsJsonObject(),
                    sampleConfigTypes(),
                    DEVICE_PUSH_KEYS,
                    PUSH_SERVICE_TYPE_KEY,
                    sp -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(sp) ? inactiveLeftover : Collections.emptyMap()
            );
            assertEquals(Integer.valueOf(NetworkConfig.DNS_TYPE_DEFAULT),
                    leftoverPlan.decodedByStore.get(SettingsBackupCodec.STORE_NEKO_CONFIG)
                            .get(NetworkConfig.KEY_DNS_TYPE));

            // Restoring onto a device ALREADY actively using a valid CustomDoH preserves DNS_TYPE_CUSTOM_DOH.
            Map<String, Object> activeLocal = new LinkedHashMap<>();
            activeLocal.put(NetworkConfig.KEY_DNS_TYPE, NetworkConfig.DNS_TYPE_CUSTOM_DOH);
            activeLocal.put(NetworkConfig.KEY_CUSTOM_DOH, "https://local.doh.example/dns-query");
            SettingsBackupCodec.ImportPlan activePlan = SettingsBackupCodec.planImport(
                    JsonParser.parseString(exported).getAsJsonObject(),
                    sampleConfigTypes(),
                    DEVICE_PUSH_KEYS,
                    PUSH_SERVICE_TYPE_KEY,
                    sp -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(sp) ? activeLocal : Collections.emptyMap()
            );
            assertEquals(Integer.valueOf(NetworkConfig.DNS_TYPE_CUSTOM_DOH),
                    activePlan.decodedByStore.get(SettingsBackupCodec.STORE_NEKO_CONFIG)
                            .get(NetworkConfig.KEY_DNS_TYPE));
        }

        // Explicit opt-in (includeApiKeys=true) exports CustomDoH and restores DNS_TYPE_CUSTOM_DOH on fresh device.
        String optInExport = SettingsBackupCodec.exportSettingsToJson(
                sp -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(sp) ? neko : Collections.emptyMap(),
                DEVICE_PUSH_KEYS,
                false,
                0,
                true
        );
        JsonObject optInRoot = JsonParser.parseString(optInExport).getAsJsonObject();
        assertEquals("https://dns.nextdns.io/private-profile-marker",
                optInRoot.getAsJsonObject(SettingsBackupCodec.STORE_NEKO_CONFIG)
                        .get(NetworkConfig.KEY_CUSTOM_DOH).getAsString());

        SettingsBackupCodec.ImportPlan optInPlan = SettingsBackupCodec.planImport(
                optInRoot,
                sampleConfigTypes(),
                DEVICE_PUSH_KEYS,
                PUSH_SERVICE_TYPE_KEY,
                sp -> Collections.emptyMap()
        );
        Map<String, Object> restoredOptIn = optInPlan.decodedByStore.get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertEquals(Integer.valueOf(NetworkConfig.DNS_TYPE_CUSTOM_DOH),
                restoredOptIn.get(NetworkConfig.KEY_DNS_TYPE));
        assertEquals("https://dns.nextdns.io/private-profile-marker",
                restoredOptIn.get(NetworkConfig.KEY_CUSTOM_DOH));
    }

    @Test
    public void retiredPreferenceKeysMigrateIntoModernTargetsDuringBackupDecodeAndPlan() {
        ExperimentalConfig.registerAll();
        GeneralConfig.registerAll();
        DialogAppearanceConfig.registerAll();
        MediaConfig.registerAll();

        // 1. Legacy SpringAnimation=true migrates to BackAnimationStyle=1 even with empty legacy configTypes,
        // and never leaves raw SpringAnimation behind.
        JsonObject legacySpring = JsonParser.parseString(
                "{\"nkmrcfg\":{\"SpringAnimation\":true,\"ArbitraryUnknownLegacyKey\":true}}"
        ).getAsJsonObject();
        Map<String, Object> decodedSpring = SettingsBackupCodec.decodeImport(
                legacySpring, Collections.emptyMap(), DEVICE_PUSH_KEYS, PUSH_SERVICE_TYPE_KEY)
                .get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertEquals(Integer.valueOf(ExperimentalConfig.BACK_ANIMATION_SPRING),
                decodedSpring.get(ExperimentalConfig.KEY_BACK_ANIMATION_STYLE));
        assertFalse("Retired SpringAnimation must not be written raw",
                decodedSpring.containsKey(ExperimentalConfig.KEY_LEGACY_SPRING_ANIMATION));
        assertFalse("Arbitrary unknown keys must still be rejected",
                decodedSpring.containsKey("ArbitraryUnknownLegacyKey"));

        // Wrong-typed retired keys are strictly rejected.
        JsonObject wrongTypedSpring = JsonParser.parseString(
                "{\"nkmrcfg\":{\"SpringAnimation\":\"true\",\"ShowIdAndDc\":0,\"IgnoreFolderCount\":1}}"
        ).getAsJsonObject();
        Map<String, Object> decodedWrong = SettingsBackupCodec.decodeImport(
                wrongTypedSpring, Collections.emptyMap(), DEVICE_PUSH_KEYS, PUSH_SERVICE_TYPE_KEY)
                .get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertTrue("Wrong-typed retired keys must decode to empty map", decodedWrong.isEmpty());

        // Explicit modern key takes precedence over retired key in the same backup.
        JsonObject springConflict = JsonParser.parseString(
                "{\"nkmrcfg\":{\"SpringAnimation\":true,\"BackAnimationStyle\":2}}"
        ).getAsJsonObject();
        Map<String, Object> decodedConflict = SettingsBackupCodec.decodeImport(
                springConflict, Collections.emptyMap(), DEVICE_PUSH_KEYS, PUSH_SERVICE_TYPE_KEY)
                .get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertEquals(Integer.valueOf(ExperimentalConfig.BACK_ANIMATION_PREDICTIVE),
                decodedConflict.get(ExperimentalConfig.KEY_BACK_ANIMATION_STYLE));
        assertFalse(decodedConflict.containsKey(ExperimentalConfig.KEY_LEGACY_SPRING_ANIMATION));

        // 2. Legacy ShowIdAndDc=false migrates to IdDcType=0 even without NekoConfig configTypes.
        JsonObject legacyShowId = JsonParser.parseString(
                "{\"nkmrcfg\":{\"ShowIdAndDc\":false}}"
        ).getAsJsonObject();
        SettingsBackupCodec.ImportPlan showIdPlan = SettingsBackupCodec.planImport(
                legacyShowId, Collections.emptyMap(), DEVICE_PUSH_KEYS, PUSH_SERVICE_TYPE_KEY,
                sp -> Collections.emptyMap());
        Map<String, Object> restoredShowId = showIdPlan.decodedByStore.get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertEquals(Integer.valueOf(GeneralConfig.ID_TYPE_HIDDEN),
                restoredShowId.get(GeneralConfig.KEY_ID_DC_TYPE));
        assertFalse(restoredShowId.containsKey(GeneralConfig.KEY_LEGACY_SHOW_ID_AND_DC));

        // 3. Legacy IgnoreFolderCount / IgnoreMutedCount migrate to IgnoreUnreadCount with exact precedence.
        JsonObject legacyUnreadAll = JsonParser.parseString(
                "{\"nkmrcfg\":{\"IgnoreFolderCount\":true,\"IgnoreMutedCount\":false}}"
        ).getAsJsonObject();
        Map<String, Object> decodedAll = SettingsBackupCodec.decodeImport(
                legacyUnreadAll, Collections.emptyMap(), DEVICE_PUSH_KEYS, PUSH_SERVICE_TYPE_KEY)
                .get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertEquals(Integer.valueOf(DialogAppearanceConfig.UNREAD_EXCLUDE_ALL),
                decodedAll.get(DialogAppearanceConfig.KEY_IGNORE_UNREAD_COUNT));
        assertFalse(decodedAll.containsKey(DialogAppearanceConfig.LEGACY_KEY_IGNORE_FOLDER_COUNT));
        assertFalse(decodedAll.containsKey(DialogAppearanceConfig.LEGACY_KEY_IGNORE_MUTED_COUNT));

        JsonObject legacyUnreadNone = JsonParser.parseString(
                "{\"nkmrcfg\":{\"IgnoreFolderCount\":false,\"IgnoreMutedCount\":false}}"
        ).getAsJsonObject();
        Map<String, Object> decodedNone = SettingsBackupCodec.decodeImport(
                legacyUnreadNone, Collections.emptyMap(), DEVICE_PUSH_KEYS, PUSH_SERVICE_TYPE_KEY)
                .get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertEquals(Integer.valueOf(DialogAppearanceConfig.UNREAD_EXCLUDE_NONE),
                decodedNone.get(DialogAppearanceConfig.KEY_IGNORE_UNREAD_COUNT));

        // Explicit modern IgnoreUnreadCount wins over retired IgnoreFolderCount.
        JsonObject modernUnreadWins = JsonParser.parseString(
                "{\"nkmrcfg\":{\"IgnoreFolderCount\":true,\"IgnoreUnreadCount\":0}}"
        ).getAsJsonObject();
        Map<String, Object> decodedModernWins = SettingsBackupCodec.decodeImport(
                modernUnreadWins, Collections.emptyMap(), DEVICE_PUSH_KEYS, PUSH_SERVICE_TYPE_KEY)
                .get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertEquals(Integer.valueOf(DialogAppearanceConfig.UNREAD_EXCLUDE_NONE),
                decodedModernWins.get(DialogAppearanceConfig.KEY_IGNORE_UNREAD_COUNT));

        // 4. Explicit opposite-value retired keys (SpringAnimation=false -> Classic 0, ShowIdAndDc=true -> API 1)
        // MUST map explicitly so restoring onto a device with non-default modern values overrides them,
        // while omitting those retired keys preserves existing target-device settings.
        JsonObject legacyOpposites = JsonParser.parseString(
                "{\"nkmrcfg\":{\"SpringAnimation\":false,\"ShowIdAndDc\":true}}"
        ).getAsJsonObject();
        Map<String, Object> decodedOpposites = SettingsBackupCodec.decodeImport(
                legacyOpposites, Collections.emptyMap(), DEVICE_PUSH_KEYS, PUSH_SERVICE_TYPE_KEY)
                .get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertEquals(Integer.valueOf(ExperimentalConfig.BACK_ANIMATION_CLASSIC),
                decodedOpposites.get(ExperimentalConfig.KEY_BACK_ANIMATION_STYLE));
        assertEquals(Integer.valueOf(GeneralConfig.ID_TYPE_API),
                decodedOpposites.get(GeneralConfig.KEY_ID_DC_TYPE));
        assertFalse(decodedOpposites.containsKey(ExperimentalConfig.KEY_LEGACY_SPRING_ANIMATION));
        assertFalse(decodedOpposites.containsKey(GeneralConfig.KEY_LEGACY_SHOW_ID_AND_DC));

        // Modern IdDcType=2 (Bot API) takes precedence over retired ShowIdAndDc=true.
        JsonObject idDcConflict = JsonParser.parseString(
                "{\"nkmrcfg\":{\"ShowIdAndDc\":true,\"IdDcType\":2}}"
        ).getAsJsonObject();
        Map<String, Object> decodedIdDcConflict = SettingsBackupCodec.decodeImport(
                idDcConflict, Collections.emptyMap(), DEVICE_PUSH_KEYS, PUSH_SERVICE_TYPE_KEY)
                .get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertEquals(Integer.valueOf(GeneralConfig.ID_TYPE_BOT_API),
                decodedIdDcConflict.get(GeneralConfig.KEY_ID_DC_TYPE));

        // Absent retired keys do NOT inject default modern entries (preserving target device settings).
        JsonObject unrelatedBackup = JsonParser.parseString(
                "{\"nkmrcfg\":{\"showSeconds\":true}}"
        ).getAsJsonObject();
        Map<String, Object> decodedUnrelated = SettingsBackupCodec.decodeImport(
                unrelatedBackup, sampleConfigTypes(), DEVICE_PUSH_KEYS, PUSH_SERVICE_TYPE_KEY)
                .get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertFalse(decodedUnrelated.containsKey(ExperimentalConfig.KEY_BACK_ANIMATION_STYLE));
        assertFalse(decodedUnrelated.containsKey(GeneralConfig.KEY_ID_DC_TYPE));
        assertFalse(decodedUnrelated.containsKey(DialogAppearanceConfig.KEY_IGNORE_UNREAD_COUNT));
        assertFalse(decodedUnrelated.containsKey(MediaConfig.KEY_CAMERA_IN_VIDEO_MESSAGES));

        // 5. Legacy RearVideoMessages migrates to CameraInVideoMessages (true -> 1 rear, false -> 0 front)
        // even when legacy configTypes still lists RearVideoMessages and target device had CameraInVideoMessages=2.
        Map<String, Integer> legacyWithRearCamera = new LinkedHashMap<>(sampleConfigTypes());
        legacyWithRearCamera.put(MediaConfig.KEY_LEGACY_REAR_VIDEO_MESSAGES,
                ConfigValueType.BOOLEAN.getLegacyTypeCode());

        JsonObject legacyRearTrue = JsonParser.parseString(
                "{\"nkmrcfg\":{\"RearVideoMessages\":true}}"
        ).getAsJsonObject();
        SettingsBackupCodec.ImportPlan rearTruePlan = SettingsBackupCodec.planImport(
                legacyRearTrue, legacyWithRearCamera, DEVICE_PUSH_KEYS, PUSH_SERVICE_TYPE_KEY,
                sp -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(sp)
                        ? Collections.singletonMap(MediaConfig.KEY_CAMERA_IN_VIDEO_MESSAGES, MediaConfig.CAMERA_VIDEO_ASK)
                        : Collections.emptyMap());
        Map<String, Object> restoredRearTrue = rearTruePlan.decodedByStore.get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertEquals(Integer.valueOf(MediaConfig.CAMERA_VIDEO_REAR),
                restoredRearTrue.get(MediaConfig.KEY_CAMERA_IN_VIDEO_MESSAGES));
        assertFalse("Retired RearVideoMessages must not be written raw",
                restoredRearTrue.containsKey(MediaConfig.KEY_LEGACY_REAR_VIDEO_MESSAGES));

        JsonObject legacyRearFalse = JsonParser.parseString(
                "{\"nkmrcfg\":{\"RearVideoMessages\":false}}"
        ).getAsJsonObject();
        Map<String, Object> decodedRearFalse = SettingsBackupCodec.decodeImport(
                legacyRearFalse, legacyWithRearCamera, DEVICE_PUSH_KEYS, PUSH_SERVICE_TYPE_KEY)
                .get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertEquals(Integer.valueOf(MediaConfig.CAMERA_VIDEO_FRONT),
                decodedRearFalse.get(MediaConfig.KEY_CAMERA_IN_VIDEO_MESSAGES));
        assertFalse(decodedRearFalse.containsKey(MediaConfig.KEY_LEGACY_REAR_VIDEO_MESSAGES));

        // Explicit modern CameraInVideoMessages=2 (ask) takes precedence over retired RearVideoMessages.
        JsonObject cameraConflict = JsonParser.parseString(
                "{\"nkmrcfg\":{\"RearVideoMessages\":true,\"CameraInVideoMessages\":2}}"
        ).getAsJsonObject();
        Map<String, Object> decodedCameraConflict = SettingsBackupCodec.decodeImport(
                cameraConflict, legacyWithRearCamera, DEVICE_PUSH_KEYS, PUSH_SERVICE_TYPE_KEY)
                .get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertEquals(Integer.valueOf(MediaConfig.CAMERA_VIDEO_ASK),
                decodedCameraConflict.get(MediaConfig.KEY_CAMERA_IN_VIDEO_MESSAGES));
        assertFalse(decodedCameraConflict.containsKey(MediaConfig.KEY_LEGACY_REAR_VIDEO_MESSAGES));

        // Wrong-typed RearVideoMessages is strictly rejected.
        JsonObject wrongCamera = JsonParser.parseString(
                "{\"nkmrcfg\":{\"RearVideoMessages\":\"true\"}}"
        ).getAsJsonObject();
        Map<String, Object> decodedWrongCamera = SettingsBackupCodec.decodeImport(
                wrongCamera, legacyWithRearCamera, DEVICE_PUSH_KEYS, PUSH_SERVICE_TYPE_KEY)
                .get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertTrue(decodedWrongCamera.isEmpty());
    }

    @Test
    public void malformedOneSidedConflictingAndChainedMigratedLinksAreRejectedOnRestoreAndRead() {
        SaveDeletedPreferences.registerDynamicRules();

        // Crafted backup containing:
        // - One-sided link: 300: -44 -> -55 (missing reverse)
        // - Chain: 300: -10 <-> -20 AND -20 <-> -30 (-20 acts as both basic and super)
        // - Conflict (fan-in > 1): 300: -60 -> -80, -61 -> -80, -80 <- -60
        // - Positive / self-link: 300: -70 -> 70 and -71 -> -71
        // - Valid bidirectional pair: 300: -100 <-> -200 (and independent exclusions for -55 & -44)
        JsonObject crafted = JsonParser.parseString("{"
                + "\"nkmrcfg\":{"
                + "\"saveDeletedExclusion_v2_300_-55\":true,"
                + "\"saveDeletedExclusion_v2_300_-44\":true,"
                + "\"saveDeletedMigratedTo_v2_300_-44_long\":-55,"
                + "\"saveDeletedMigratedTo_v2_300_-10_long\":-20,"
                + "\"saveDeletedMigratedFrom_v2_300_-20_long\":-10,"
                + "\"saveDeletedMigratedTo_v2_300_-20_long\":-30,"
                + "\"saveDeletedMigratedFrom_v2_300_-30_long\":-20,"
                + "\"saveDeletedMigratedTo_v2_300_-60_long\":-80,"
                + "\"saveDeletedMigratedTo_v2_300_-61_long\":-80,"
                + "\"saveDeletedMigratedFrom_v2_300_-80_long\":-60,"
                + "\"saveDeletedMigratedTo_v2_300_-70_long\":70,"
                + "\"saveDeletedMigratedTo_v2_300_-71_long\":-71,"
                + "\"saveDeletedMigratedTo_v2_300_-100_long\":-200,"
                + "\"saveDeletedMigratedFrom_v2_300_-200_long\":-100"
                + "}}").getAsJsonObject();

        Map<String, Object> decoded = SettingsBackupCodec.decodeImport(
                crafted, Collections.emptyMap(), DEVICE_PUSH_KEYS, PUSH_SERVICE_TYPE_KEY)
                .get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertNotNull(decoded);

        // Independent boolean exclusions survive untouched.
        assertEquals(Boolean.TRUE, decoded.get("saveDeletedExclusion_v2_300_-55"));
        assertEquals(Boolean.TRUE, decoded.get("saveDeletedExclusion_v2_300_-44"));

        // Valid bidirectional pair survives cleanly.
        assertEquals(Long.valueOf(-200L), decoded.get("saveDeletedMigratedTo_v2_300_-100"));
        assertEquals(Long.valueOf(-100L), decoded.get("saveDeletedMigratedFrom_v2_300_-200"));

        // Every malformed / one-sided / chained / conflicting link is stripped.
        assertFalse(decoded.containsKey("saveDeletedMigratedTo_v2_300_-44"));
        assertFalse(decoded.containsKey("saveDeletedMigratedTo_v2_300_-10"));
        assertFalse(decoded.containsKey("saveDeletedMigratedFrom_v2_300_-20"));
        assertFalse(decoded.containsKey("saveDeletedMigratedTo_v2_300_-20"));
        assertFalse(decoded.containsKey("saveDeletedMigratedFrom_v2_300_-30"));
        assertFalse(decoded.containsKey("saveDeletedMigratedTo_v2_300_-60"));
        assertFalse(decoded.containsKey("saveDeletedMigratedTo_v2_300_-61"));
        assertFalse(decoded.containsKey("saveDeletedMigratedFrom_v2_300_-80"));
        assertFalse(decoded.containsKey("saveDeletedMigratedTo_v2_300_-70"));
        assertFalse(decoded.containsKey("saveDeletedMigratedTo_v2_300_-71"));

        // Runtime defense-in-depth: even if a one-sided link is injected directly into storage,
        // un-excluding -44 MUST NOT clear unrelated -55!
        ConfigStores.InMemoryConfigStore directStore = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAIN);
        ConfigStores.setFactoryForTesting(name -> directStore);
        try {
            SaveDeletedPreferences.invalidateCache();
            SaveDeletedPreferences.setExcludedForUser(300L, -55L, true);
            SaveDeletedPreferences.setExcludedForUser(300L, -44L, true);
            directStore.putLong(SaveDeletedPreferences.migratedToKey(300L, -44L), -55L);
            SaveDeletedPreferences.invalidateCache();

            assertEquals("One-sided persisted link must be ignored at runtime",
                    0L, SaveDeletedPreferences.getPersistedLinkedDialogId(300L, -44L));
            SaveDeletedPreferences.setExcludedWithLinkedDialog(300L, -44L, 0L, false);
            assertFalse(SaveDeletedPreferences.isExcludedForUser(300L, -44L));
            assertTrue("Unrelated group -55 MUST remain excluded despite one-sided link from -44",
                    SaveDeletedPreferences.isExcludedForUser(300L, -55L));
        } finally {
            SaveDeletedPreferences.invalidateCache();
            ConfigStores.resetForTesting();
        }
    }

    @Test
    public void backupImportRejectsMalformedLocaleCodesForGlobalAndPerChatTranslatorKeys() {
        io.github.chiyomeow.chiyogram.features.translator.TranslatorConfig.registerAll();

        JsonObject crafted = JsonParser.parseString("{"
                + "\"nkmrcfg\":{"
                + "\"translationTarget\":\"-\","
                + "\"translateInputLang\":\"__\","
                + "\"translateInputLang_1001\":\"-\","
                + "\"translateInputLang_1002\":\"__\","
                + "\"translateInputLang_1003\":\"_US\","
                + "\"translateInputLang_1004\":\"en-\","
                + "\"translateInputLang_2001\":\"zh-CN\","
                + "\"translateInputLang_2002\":\"zh_duang\","
                + "\"translateInputLang_2003\":\"\""
                + "}}").getAsJsonObject();

        Map<String, Object> decoded = SettingsBackupCodec.decodeImport(
                crafted, sampleConfigTypes(), DEVICE_PUSH_KEYS, PUSH_SERVICE_TYPE_KEY)
                .get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertNotNull(decoded);

        assertFalse("Malformed translationTarget '-' must be rejected", decoded.containsKey("translationTarget"));
        assertFalse("Malformed translateInputLang '__' must be rejected", decoded.containsKey("translateInputLang"));
        assertFalse("Malformed per-chat '-' must be rejected", decoded.containsKey("translateInputLang_1001"));
        assertFalse("Malformed per-chat '__' must be rejected", decoded.containsKey("translateInputLang_1002"));
        assertFalse("Malformed per-chat '_US' must be rejected", decoded.containsKey("translateInputLang_1003"));
        assertFalse("Malformed per-chat 'en-' must be rejected", decoded.containsKey("translateInputLang_1004"));

        assertEquals("zh-CN", decoded.get("translateInputLang_2001"));
        assertEquals("zh_duang", decoded.get("translateInputLang_2002"));
        assertEquals("", decoded.get("translateInputLang_2003"));
    }
}
