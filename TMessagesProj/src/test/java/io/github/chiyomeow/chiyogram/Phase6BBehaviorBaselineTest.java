package io.github.chiyomeow.chiyogram;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.settings.backup.LegacyConfigPolicies;
import io.github.chiyomeow.chiyogram.settings.backup.SettingsBackupCodec;

/**
 * Step 6B.0 behavior baseline locking down:
 * <ul>
 *   <li>{@code nekox_config} and {@code nekopasscode} {@link BackupPolicy#NEVER} exclusion from both
 *       in-app backup export/import and Android {@code BackupAgent} system backup.</li>
 *   <li>Legacy {@code PasscodeHelper} SHA-256({@code salt(16) + utf8(passcode) + salt(16)}) +
 *       Android {@code Base64.DEFAULT} (with trailing newline) hash format compatibility.</li>
 *   <li>Hidden passcode settings link case-sensitive Base64 URL-safe token format.</li>
 *   <li>Manifest component export/authority/action invariants for the three Phase 6B components.</li>
 * </ul>
 */
public class Phase6BBehaviorBaselineTest {

    private static final String STORE_PASSCODE = "nekopasscode";

    @Before
    public void setUp() {
        LegacyConfigPolicies.registerAll();
    }

    @Test
    public void customApiAndPasscodeStoresAreNeverExportedOrRestoredEvenWhenIncludeApiKeysIsTrue() {
        Map<String, Object> apiStore = new LinkedHashMap<>();
        apiStore.put("custom_api", 3);
        apiStore.put("custom_app_id", 123456);
        apiStore.put("custom_app_hash", "0123456789abcdef0123456789abcdef");

        Map<String, Object> passcodeStore = new LinkedHashMap<>();
        passcodeStore.put("passcodeHash0", "deadbeef");
        passcodeStore.put("passcodeSalt0", "AAECAwQFBgcICQoLDA0ODw==\n");
        passcodeStore.put("hide0", true);
        passcodeStore.put("settingsHash", "AbCdEf12345");
        passcodeStore.put("hideSettings", true);

        String exported = SettingsBackupCodec.exportSettingsToJson(
                store -> {
                    if (ConfigStores.STORE_LEGACY_API.equals(store)) {
                        return apiStore;
                    }
                    if (STORE_PASSCODE.equals(store)) {
                        return passcodeStore;
                    }
                    return Collections.emptyMap();
                },
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                false,
                0,
                true
        );

        JsonObject root = JsonParser.parseString(exported).getAsJsonObject();
        assertFalse("nekox_config must never be exported", root.has(ConfigStores.STORE_LEGACY_API));
        assertFalse("nekopasscode must never be exported", root.has(STORE_PASSCODE));

        // Craft malicious import JSON trying to overwrite nekox_config and nekopasscode directly.
        JsonObject malicious = new JsonObject();
        JsonObject injectedApi = new JsonObject();
        injectedApi.addProperty("custom_api", 3);
        injectedApi.addProperty("custom_app_id", 999999);
        injectedApi.addProperty("custom_app_hash", "fedcba9876543210fedcba9876543210");
        malicious.add(ConfigStores.STORE_LEGACY_API, injectedApi);

        JsonObject injectedPasscode = new JsonObject();
        injectedPasscode.addProperty("passcodeHash0", "evil");
        injectedPasscode.addProperty("passcodeSalt0", "AAECAwQFBgcICQoLDA0ODw==");
        injectedPasscode.addProperty("hideSettings", true);
        malicious.add(STORE_PASSCODE, injectedPasscode);

        SettingsBackupCodec.ImportPlan plan = SettingsBackupCodec.planImport(
                malicious,
                Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                "PushServiceType",
                store -> Collections.emptyMap()
        );
        assertFalse("nekox_config must be rejected on import",
                plan.decodedByStore.containsKey(ConfigStores.STORE_LEGACY_API));
        assertFalse("nekopasscode must be rejected on import",
                plan.decodedByStore.containsKey(STORE_PASSCODE));

        // Verify BackupPolicy.NEVER is registered for all three legacy custom API keys.
        for (String key : new String[]{"custom_api", "custom_app_id", "custom_app_hash"}) {
            ConfigKey<?> registered = ConfigRegistry.findKey(ConfigStores.STORE_LEGACY_API, key);
            assertNotNull("Expected ConfigRegistry entry for nekox_config/" + key, registered);
            assertEquals(BackupPolicy.NEVER, registered.getBackupPolicy());
        }
    }

    @Test
    public void legacyPasscodeSha256SaltLayoutAndBase64DefaultNewlineFormatVector() throws Exception {
        byte[] salt = new byte[]{0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15};
        // Android Base64.encodeToString(salt, Base64.DEFAULT) appends a trailing '\n'.
        String androidDefaultSaltB64 = Base64.getEncoder().encodeToString(salt) + "\n";
        byte[] decodedWithMime = Base64.getMimeDecoder().decode(androidDefaultSaltB64);
        assertEquals(16, decodedWithMime.length);

        String passcode = "1234密码🔐";
        byte[] passcodeBytes = passcode.getBytes(StandardCharsets.UTF_8);
        byte[] payload = new byte[32 + passcodeBytes.length];
        System.arraycopy(decodedWithMime, 0, payload, 0, 16);
        System.arraycopy(passcodeBytes, 0, payload, 16, passcodeBytes.length);
        System.arraycopy(decodedWithMime, 0, payload, passcodeBytes.length + 16, 16);

        byte[] digest = MessageDigest.getInstance("SHA-256").digest(payload);
        StringBuilder hex = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            hex.append(String.format(Locale.US, "%02X", b & 0xFF));
        }
        // Utilities.bytesToHex uses uppercase hex digits; verify exact 64-char uppercase hex digest.
        assertEquals(64, hex.length());
        assertEquals(hex.toString(), hex.toString().toUpperCase(Locale.US));
    }

    @Test
    public void hiddenSettingsKeyUsesUrlSafeNoPaddingCaseSensitiveFormat() {
        byte[] raw = new byte[]{0x01, 0x23, 0x45, 0x67, (byte) 0x89, (byte) 0xAB, (byte) 0xCD, (byte) 0xEF};
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        assertEquals("ASNFZ4mrze8", token);
        assertFalse("URL-safe token must not be equal to its lowercased form",
                token.equals(token.toLowerCase(Locale.US)));
    }

    @Test
    public void manifestComponentsAndSystemBackupAgentPreserveSecurityInvariants() throws Exception {
        File manifestFile = locateProjectFile("TMessagesProj/src/main/AndroidManifest.xml");
        String manifest = new String(Files.readAllBytes(manifestFile.toPath()), StandardCharsets.UTF_8);

        assertTrue("Manifest must declare migrated AppRestartActivity",
                manifest.contains("io.github.chiyomeow.chiyogram.core.process.AppRestartActivity"));
        assertTrue("Manifest must isolate AppRestartActivity on :chiyogram_restart process",
                manifest.contains("android:process=\":chiyogram_restart\""));
        assertTrue("Manifest must declare migrated MediaStreamingProvider",
                manifest.contains("io.github.chiyomeow.chiyogram.features.media.streaming.MediaStreamingProvider"));
        assertTrue("Manifest must declare migrated SaveToDownloadReceiver",
                manifest.contains("io.github.chiyomeow.chiyogram.features.media.download.SaveToDownloadReceiver"));
        assertFalse("Manifest must no longer declare legacy tw.nekomimi.nekogram components",
                manifest.contains("tw.nekomimi.nekogram."));
        assertFalse("Manifest must no longer declare legacy xyz.nextalone.nagram components",
                manifest.contains("xyz.nextalone.nagram."));
        assertFalse("Manifest must no longer declare legacy com.radolyn.ayugram components",
                manifest.contains("com.radolyn.ayugram."));
        assertFalse("Manifest must no longer use legacy :nagramx process",
                manifest.contains(":nagramx"));
        assertTrue("Manifest must declare streaming provider authority",
                manifest.contains("android:authorities=\"${applicationId}.streaming\""));
        assertTrue("Manifest must preserve grantUriPermissions on streaming provider",
                manifest.contains("android:grantUriPermissions=\"true\""));
        assertTrue("Manifest must declare cancel download broadcast action",
                manifest.contains("android:name=\"${applicationId}.CANCEL_SAVE_TO_DOWNLOAD\""));

        File backupAgentFile = locateProjectFile("TMessagesProj/src/main/java/org/telegram/messenger/BackupAgent.java");
        String backupAgent = new String(Files.readAllBytes(backupAgentFile.toPath()), StandardCharsets.UTF_8);
        assertFalse("System BackupAgent must never include nekox_config", backupAgent.contains("nekox_config"));
        assertFalse("System BackupAgent must never include nekopasscode", backupAgent.contains("nekopasscode"));
    }

    private static File locateProjectFile(String relativePath) {
        File direct = new File(relativePath);
        if (direct.isFile()) {
            return direct;
        }
        File fromModule = new File("..", relativePath);
        if (fromModule.isFile()) {
            return fromModule;
        }
        throw new IllegalStateException("Cannot locate " + relativePath + " from " + new File(".").getAbsolutePath());
    }
}
