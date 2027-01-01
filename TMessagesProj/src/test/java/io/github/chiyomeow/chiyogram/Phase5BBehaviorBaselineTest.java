package io.github.chiyomeow.chiyogram;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.settings.backup.LegacyConfigPolicies;
import io.github.chiyomeow.chiyogram.settings.backup.SettingsBackupCodec;
import io.github.chiyomeow.chiyogram.utils.FileUtils;
import io.github.chiyomeow.chiyogram.utils.text.TextSpacingUtils;

/**
 * Offline JVM behavior baseline captured before Phase 5B migrations begin.
 *
 * <p>Locks down critical backup contracts, dynamic key formats, explicit opt-in protections,
 * positive chat ID local-name overrides, and pure-Java utility behaviors across Ghost Mode,
 * Bookmarks, Transcribe, Local Names, General, and Experimental domains.
 */
public class Phase5BBehaviorBaselineTest {

    @Before
    public void setUp() {
        LegacyConfigPolicies.registerAll();
    }

    @Test
    public void legacyExclusionDynamicKeysMatchNonNegativeDialogIdsAndRoundTripBackup() {
        Map<String, Object> nekoStore = new LinkedHashMap<>();
        nekoStore.put("ghostModeReadExclusion_123456", true);
        nekoStore.put("ghostModeTypingExclusion_789012", true);
        nekoStore.put("saveDeletedExclusion_555666", true);

        String exported = SettingsBackupCodec.exportSettingsToJson(
                store -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(store) ? nekoStore : Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                false,
                0,
                false
        );
        JsonObject root = JsonParser.parseString(exported).getAsJsonObject();
        Map<String, Map<String, Object>> decoded = SettingsBackupCodec.decodeImport(
                root,
                Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                "PushServiceType"
        );
        Map<String, Object> restored = decoded.get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertNotNull(restored);
        assertEquals(Boolean.TRUE, restored.get("ghostModeReadExclusion_123456"));
        assertEquals(Boolean.TRUE, restored.get("ghostModeTypingExclusion_789012"));
        assertEquals(Boolean.TRUE, restored.get("saveDeletedExclusion_555666"));
    }

    @Test
    public void localNameOverridesPreservePositiveChatIdsAndSignedUserIdsAcrossBackup() {
        // Real production Telegram Chat.id values stored by LocalNameHelper are positive longs.
        Map<String, Object> nekoStore = new LinkedHashMap<>();
        nekoStore.put("chatNameOverride_1892345678", "Custom Group Alias");
        nekoStore.put("chatNameOverride_-1001892345678", "Signed Channel Alias");
        nekoStore.put("userNameOverride_777000", "Telegram Local Alias");

        String exported = SettingsBackupCodec.exportSettingsToJson(
                store -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(store) ? nekoStore : Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                false,
                0,
                false
        );
        JsonObject root = JsonParser.parseString(exported).getAsJsonObject();
        Map<String, Map<String, Object>> decoded = SettingsBackupCodec.decodeImport(
                root,
                Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                "PushServiceType"
        );
        Map<String, Object> restored = decoded.get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertNotNull(restored);
        assertEquals("Custom Group Alias", restored.get("chatNameOverride_1892345678"));
        assertEquals("Signed Channel Alias", restored.get("chatNameOverride_-1001892345678"));
        assertEquals("Telegram Local Alias", restored.get("userNameOverride_777000"));
    }

    @Test
    public void bookmarkDynamicKeysV1AndV2RoundTripBackupAndRejectMalformedKeys() {
        Map<String, Object> nekoStore = new LinkedHashMap<>();
        nekoStore.put("nax_bookmarks_v1_0_-100123456", "10,20,30");
        nekoStore.put("nax_bookmarks_v2_987654321_-100123456", "40,50");
        nekoStore.put("nax_bookmarks_v2_bad_key", "99");

        String exported = SettingsBackupCodec.exportSettingsToJson(
                store -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(store) ? nekoStore : Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                false,
                0,
                false
        );
        JsonObject root = JsonParser.parseString(exported).getAsJsonObject();
        Map<String, Map<String, Object>> decoded = SettingsBackupCodec.decodeImport(
                root,
                Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                "PushServiceType"
        );
        Map<String, Object> restored = decoded.get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertNotNull(restored);
        assertFalse("Ambiguous slot-indexed v1 bookmark keys must not round-trip through backups",
                restored.containsKey("nax_bookmarks_v1_0_-100123456"));
        assertEquals("40,50", restored.get("nax_bookmarks_v2_987654321_-100123456"));
        assertFalse(restored.containsKey("nax_bookmarks_v2_bad_key"));
    }

    @Test
    public void transcribeCredentialsAreExplicitOptInAndOmittedFromDefaultBackup() {
        String[] sensitiveKeys = new String[]{
                "TranscribeProviderCfAccountID",
                "TranscribeProviderCfApiToken",
                "TranscribeProviderGeminiApiKey",
                "TranscribeProviderOpenAiApiKey"
        };
        Map<String, Object> nekoStore = new LinkedHashMap<>();
        for (String key : sensitiveKeys) {
            assertEquals(BackupPolicy.EXPLICIT_OPT_IN,
                    ConfigRegistry.findBackupPolicy(ConfigStores.STORE_MAIN, key));
            nekoStore.put(key, "secret-value-" + key);
        }

        String defaultExport = SettingsBackupCodec.exportSettingsToJson(
                store -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(store) ? nekoStore : Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                false,
                0,
                false
        );
        JsonObject defaultNeko = JsonParser.parseString(defaultExport)
                .getAsJsonObject()
                .getAsJsonObject(SettingsBackupCodec.STORE_NEKO_CONFIG);
        for (String key : sensitiveKeys) {
            assertFalse("Default export must omit " + key, defaultNeko.has(key));
        }

        String optInExport = SettingsBackupCodec.exportSettingsToJson(
                store -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(store) ? nekoStore : Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                false,
                0,
                true
        );
        JsonObject optInNeko = JsonParser.parseString(optInExport)
                .getAsJsonObject()
                .getAsJsonObject(SettingsBackupCodec.STORE_NEKO_CONFIG);
        for (String key : sensitiveKeys) {
            assertTrue("Opt-in export must include " + key, optInNeko.has(key));
        }
    }

    @Test
    public void pushServiceTypeValidationAcceptsZeroThroughThreeAndRejectsOutOfRange() {
        JsonObject validJson = JsonParser.parseString("{\"nkmrcfg\":{\"PushServiceType\":2}}").getAsJsonObject();
        Map<String, Integer> types = Collections.singletonMap("PushServiceType", SettingsBackupCodec.TYPE_INT);
        Map<String, Map<String, Object>> decodedValid = SettingsBackupCodec.decodeImport(
                validJson, types, LegacyConfigPolicies.getDeviceSpecificPushKeys(), "PushServiceType");
        assertEquals(2, decodedValid.get(SettingsBackupCodec.STORE_NEKO_CONFIG).get("PushServiceType"));

        JsonObject invalidJson = JsonParser.parseString("{\"nkmrcfg\":{\"PushServiceType\":9}}").getAsJsonObject();
        Map<String, Map<String, Object>> decodedInvalid = SettingsBackupCodec.decodeImport(
                invalidJson, types, LegacyConfigPolicies.getDeviceSpecificPushKeys(), "PushServiceType");
        assertFalse(decodedInvalid.get(SettingsBackupCodec.STORE_NEKO_CONFIG).containsKey("PushServiceType"));
    }

    @Test
    public void unifiedPushDeviceSecretsRemainDeviceOnlyAcrossExportAndImport() {
        Map<String, Object> nekoStore = new LinkedHashMap<>();
        for (String pushKey : LegacyConfigPolicies.getDeviceSpecificPushKeys()) {
            assertEquals(BackupPolicy.DEVICE_ONLY,
                    ConfigRegistry.findBackupPolicy(ConfigStores.STORE_MAIN, pushKey));
            nekoStore.put(pushKey, "device-only-secret");
        }
        String optInExport = SettingsBackupCodec.exportSettingsToJson(
                store -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(store) ? nekoStore : Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                false,
                0,
                true
        );
        JsonObject exportedNeko = JsonParser.parseString(optInExport)
                .getAsJsonObject()
                .getAsJsonObject(SettingsBackupCodec.STORE_NEKO_CONFIG);
        for (String pushKey : LegacyConfigPolicies.getDeviceSpecificPushKeys()) {
            assertFalse("DEVICE_ONLY key must never export: " + pushKey, exportedNeko.has(pushKey));
        }
    }

    @Test
    public void fileUtilsContentEqualsAndTextSanitizerPreserveLegacyBehavior() throws Exception {
        byte[] hello = "chiyogram-phase5b".getBytes(StandardCharsets.UTF_8);
        byte[] same = "chiyogram-phase5b".getBytes(StandardCharsets.UTF_8);
        byte[] longer = "chiyogram-phase5b!".getBytes(StandardCharsets.UTF_8);
        byte[] diff = "chiyogram-phase5a".getBytes(StandardCharsets.UTF_8);

        assertTrue(FileUtils.contentEquals(new ByteArrayInputStream(hello), new ByteArrayInputStream(same)));
        assertFalse(FileUtils.contentEquals(new ByteArrayInputStream(hello), new ByteArrayInputStream(longer)));
        assertFalse(FileUtils.contentEquals(new ByteArrayInputStream(hello), new ByteArrayInputStream(diff)));
        assertTrue(FileUtils.contentEquals(new ByteArrayInputStream(new byte[0]), new ByteArrayInputStream(new byte[0])));

        assertEquals("HelloWorld", TextSpacingUtils.sanitizeFormatControlChars("Hello\u200B\u202EWorld").toString());
    }

    @Test
    public void customSavePathValidationPatternRejectsTraversalAndAcceptsSafeSubfolders() {
        // Exact regex currently used by NekoGeneralSettingsActivity.sanitizeCustomSavePath
        Pattern safeFolder = Pattern.compile("^(?!\\.{1,2}$)[A-Za-z0-9._ -]{1,255}$");
        assertTrue(safeFolder.matcher("ChiyoGram").matches());
        assertTrue(safeFolder.matcher("My Downloads_2026").matches());
        assertFalse(safeFolder.matcher(".").matches());
        assertFalse(safeFolder.matcher("..").matches());
        assertFalse(safeFolder.matcher("../secret").matches());
        assertFalse(safeFolder.matcher("a/b").matches());
        assertFalse(safeFolder.matcher("a\\b").matches());
    }
}
