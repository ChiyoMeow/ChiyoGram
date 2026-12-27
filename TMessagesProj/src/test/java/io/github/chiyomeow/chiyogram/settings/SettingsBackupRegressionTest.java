package io.github.chiyomeow.chiyogram.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import tw.nekomimi.nekogram.helpers.SettingsBackupCodec;

public class SettingsBackupRegressionTest {

    private static final String PUSH_SERVICE_TYPE_KEY = "pushServiceType";
    private static final Set<String> DEVICE_PUSH_KEYS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "pushServiceTypeUnifiedSimple",
            "pushServiceTypeUnifiedWebPushPrivateKey",
            "pushServiceTypeUnifiedWebPushPublicKey",
            "pushServiceTypeUnifiedWebPushAuthSecret"
    )));
    private static final String[] PRESERVE_PREFIXES = {
            "ghost_read_exclusion_",
            "chat_name_override_",
            "nax_bookmarks_v2_"
    };

    private static Map<String, Integer> sampleConfigTypes() {
        Map<String, Integer> types = new HashMap<>();
        types.put("showSeconds", SettingsBackupCodec.TYPE_BOOL);
        types.put("translationProvider", SettingsBackupCodec.TYPE_INT);
        types.put("translateInputLang", SettingsBackupCodec.TYPE_STRING);
        types.put("lastCheckTime", SettingsBackupCodec.TYPE_LONG);
        types.put("avatarRadius", SettingsBackupCodec.TYPE_FLOAT);
        types.put("linkBoolInt", SettingsBackupCodec.TYPE_BOOL_LINK_INT);
        types.put(PUSH_SERVICE_TYPE_KEY, SettingsBackupCodec.TYPE_INT);
        return types;
    }

    @Test
    public void exportAndImportPreserveTypedValuesAndPrefixesInFreshStore() {
        Map<String, Map<String, Object>> sourceStores = new LinkedHashMap<>();
        Map<String, Object> neko = new LinkedHashMap<>();
        neko.put("showSeconds", true);
        neko.put("translationProvider", 7);
        neko.put("translateInputLang", "en");
        neko.put("lastCheckTime", 1735200000000L);
        neko.put("avatarRadius", 16.5f);
        neko.put("linkBoolInt", true);
        neko.put(PUSH_SERVICE_TYPE_KEY, 2);
        neko.put("ghost_read_exclusion_1001", true);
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
                parsed, sampleConfigTypes(), PRESERVE_PREFIXES, DEVICE_PUSH_KEYS, PUSH_SERVICE_TYPE_KEY);

        Map<String, Object> restoredNeko = restored.get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertNotNull(restoredNeko);
        assertEquals(Boolean.TRUE, restoredNeko.get("showSeconds"));
        assertEquals(Integer.valueOf(7), restoredNeko.get("translationProvider"));
        assertEquals("en", restoredNeko.get("translateInputLang"));
        assertEquals(Long.valueOf(1735200000000L), restoredNeko.get("lastCheckTime"));
        assertEquals(16.5f, (Float) restoredNeko.get("avatarRadius"), 0.0001f);
        assertEquals(Boolean.TRUE, restoredNeko.get("linkBoolInt"));
        assertEquals(Integer.valueOf(2), restoredNeko.get(PUSH_SERVICE_TYPE_KEY));
        assertEquals(Boolean.TRUE, restoredNeko.get("ghost_read_exclusion_1001"));
        assertFalse(restoredNeko.containsKey("unknownStaticKey"));
    }

    @Test
    public void deviceSpecificPushKeysAreExcludedFromExportAndImport() {
        Map<String, Object> neko = new LinkedHashMap<>();
        neko.put("showSeconds", true);
        neko.put("pushServiceTypeUnifiedSimple", "https://push.example/endpoint");
        neko.put("pushServiceTypeUnifiedWebPushPrivateKey", "priv-secret");
        neko.put("pushServiceTypeUnifiedWebPushPublicKey", "pub-secret");
        neko.put("pushServiceTypeUnifiedWebPushAuthSecret", "auth-secret");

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
        for (String pushKey : DEVICE_PUSH_KEYS) {
            assertFalse("Device push key must not be exported: " + pushKey, exportedNeko.has(pushKey));
        }

        // Even if a crafted backup file contains device push keys, import must reject them.
        JsonObject crafted = JsonParser.parseString("{"
                + "\"nkmrcfg\":{"
                + "\"showSeconds\":true,"
                + "\"pushServiceTypeUnifiedSimple\":\"https://evil.example/push\","
                + "\"pushServiceTypeUnifiedWebPushPrivateKey\":\"injected\""
                + "}}").getAsJsonObject();
        Map<String, Object> importedNeko = SettingsBackupCodec.decodeImport(
                crafted, sampleConfigTypes(), PRESERVE_PREFIXES, DEVICE_PUSH_KEYS, PUSH_SERVICE_TYPE_KEY)
                .get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertEquals(Boolean.TRUE, importedNeko.get("showSeconds"));
        assertNull(importedNeko.get("pushServiceTypeUnifiedSimple"));
        assertNull(importedNeko.get("pushServiceTypeUnifiedWebPushPrivateKey"));
    }

    @Test
    public void apiKeyExportFlagAndCloudModeRespectLegacyFilters() {
        Map<String, Object> neko = new LinkedHashMap<>();
        neko.put("llmApiKey", "sk-secret");
        neko.put("botToken", "123:abc");
        neko.put("cloudflareAccountID", "acct-1");
        neko.put("showSeconds", true);

        Map<String, Object> main = new LinkedHashMap<>();
        main.put("theme", "dark");
        main.put("fontSize", 16);

        Map<String, Object> theme = new LinkedHashMap<>();
        theme.put("accent", "pink");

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
        assertFalse(root.getAsJsonObject(SettingsBackupCodec.STORE_MAIN_CONFIG).has("theme"));
        assertTrue(root.getAsJsonObject(SettingsBackupCodec.STORE_MAIN_CONFIG).has("fontSize"));

        JsonObject exportedNeko = root.getAsJsonObject(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertTrue(exportedNeko.has("showSeconds"));
        assertFalse(exportedNeko.has("llmApiKey"));
        assertFalse(exportedNeko.has("botToken"));
        assertFalse(exportedNeko.has("cloudflareAccountID"));
    }

    @Test
    public void pushServiceTypeRangeAndTypeMismatchesAreRejectedOnImport() {
        JsonObject invalidPayload = JsonParser.parseString("{"
                + "\"nkmrcfg\":{"
                + "\"showSeconds\":\"not-a-bool\","
                + "\"translationProvider\":true,"
                + "\"lastCheckTime\":12345,"
                + "\"pushServiceType\":99"
                + "}}").getAsJsonObject();

        Map<String, Object> restoredNeko = SettingsBackupCodec.decodeImport(
                invalidPayload, sampleConfigTypes(), PRESERVE_PREFIXES, DEVICE_PUSH_KEYS, PUSH_SERVICE_TYPE_KEY)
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
                parsed, sampleConfigTypes(), PRESERVE_PREFIXES, DEVICE_PUSH_KEYS, PUSH_SERVICE_TYPE_KEY);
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
                crafted, sampleConfigTypes(), PRESERVE_PREFIXES, DEVICE_PUSH_KEYS, PUSH_SERVICE_TYPE_KEY)
                .get(SettingsBackupCodec.STORE_NEKO_CONFIG);

        assertEquals(2, restoredNeko.size());
        assertEquals("ja", restoredNeko.get("translateInputLang_123456"));
        assertEquals("fr", restoredNeko.get("translateInputLang_-123456"));
    }

    private static String readPerChatLang(Map<String, Object> store, long chatId, String fallback) {
        Object val = store.get(SettingsBackupCodec.TRANSLATE_INPUT_LANG_PREFIX + chatId);
        return val instanceof String ? (String) val : fallback;
    }
}
