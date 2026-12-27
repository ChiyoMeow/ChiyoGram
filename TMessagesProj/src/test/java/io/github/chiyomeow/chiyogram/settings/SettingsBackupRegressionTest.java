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
    public void legacyBehaviorCharacterizationExportsButDropsPerChatTranslateInputLang() {
        // Captures pre-fix behavior: translateInputLang_<chatId> is exported to JSON,
        // yet silently dropped when restoring into a clean store because it is missing
        // from static configTypes and dynamic import validation.
        Map<String, Object> sourceNeko = new LinkedHashMap<>();
        sourceNeko.put("translateInputLang_123456", "ja");
        sourceNeko.put("translateInputLang_-1001234567890", "zh-CN");

        String exported = SettingsBackupCodec.exportSettingsToJson(
                sp -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(sp) ? sourceNeko : Collections.emptyMap(),
                DEVICE_PUSH_KEYS,
                false,
                0,
                true
        );

        JsonObject parsed = JsonParser.parseString(exported).getAsJsonObject();
        JsonObject exportedNeko = parsed.getAsJsonObject(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertEquals("ja", exportedNeko.get("translateInputLang_123456").getAsString());
        assertEquals("zh-CN", exportedNeko.get("translateInputLang_-1001234567890").getAsString());

        Map<String, Object> restoredNeko = SettingsBackupCodec.decodeImport(
                parsed, sampleConfigTypes(), PRESERVE_PREFIXES, DEVICE_PUSH_KEYS, PUSH_SERVICE_TYPE_KEY)
                .get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertFalse(restoredNeko.containsKey("translateInputLang_123456"));
        assertFalse(restoredNeko.containsKey("translateInputLang_-1001234567890"));
    }
}
