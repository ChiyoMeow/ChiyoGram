package io.github.chiyomeow.chiyogram;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.chiyomeow.chiyogram.core.ChiyoUiBridge;
import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.core.config.ConfigValueType;
import io.github.chiyomeow.chiyogram.core.network.NetworkConfig;
import io.github.chiyomeow.chiyogram.features.appearance.dialogs.DialogAppearanceConfig;
import io.github.chiyomeow.chiyogram.features.appearance.theme.ThemeConfig;
import io.github.chiyomeow.chiyogram.features.general.GeneralConfig;
import io.github.chiyomeow.chiyogram.features.general.PushServiceCoordinator;
import io.github.chiyomeow.chiyogram.features.messages.ChatBehaviorConfig;
import io.github.chiyomeow.chiyogram.features.messages.ChatInteractionConfig;
import io.github.chiyomeow.chiyogram.features.privacy.ghostmode.GhostConfig;
import io.github.chiyomeow.chiyogram.settings.backup.BackupConfigRegistry;
import io.github.chiyomeow.chiyogram.settings.backup.SettingsBackupCodec;

/**
 * Step 7.0a behavior baseline freezing configuration semantics, backup policies, silent-send
 * privacy behavior, bridge defaults, and constant parity prior to retiring the final 4 legacy
 * config shim files ({@code NekoConfig}, {@code NaConfig}, {@code ConfigItem},
 * {@code LegacyConfigItemAdapter}).
 */
public class Phase7ConfigRetirementBaselineTest {

    private static final List<String> PUSH_DEVICE_KEYS = Arrays.asList(
            "PushServiceTypeUnifiedSimple",
            "PushServiceTypeUnifiedWebPushPrivateKey",
            "PushServiceTypeUnifiedWebPushPublicKey",
            "PushServiceTypeUnifiedWebPushAuthSecret"
    );

    private ConfigStores.InMemoryConfigStore mainStore;

    @Before
    public void setUp() {
        mainStore = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAIN);
        ConfigStores.setFactoryForTesting(name ->
                ConfigStores.STORE_MAIN.equals(name)
                        ? mainStore
                        : new ConfigStores.InMemoryConfigStore(name));
        ConfigRegistry.clearForTesting();
        ChiyoUiBridge.setVibrationDisabledSupplier(null);
    }

    @After
    public void tearDown() {
        ChiyoUiBridge.setVibrationDisabledSupplier(null);
        ConfigRegistry.clearForTesting();
        ConfigStores.resetForTesting();
    }

    @Test
    public void mainConfigRegistryFreezesPushDevicePoliciesAndFiveHistoricalBooleans() {
        BackupConfigRegistry.registerAll();
        // Idempotent second registration must never throw duplicate-registration IllegalStateException.
        BackupConfigRegistry.registerAll();

        Map<String, ConfigKey<?>> staticKeys = ConfigRegistry.getKeysForStore(ConfigStores.STORE_MAIN);
        Map<String, Integer> restorableTypes = BackupConfigRegistry.getRestorableMainConfigTypes();
        Set<String> blockedPush = BackupConfigRegistry.getDeviceSpecificPushKeys();

        assertEquals("Baseline registered nkmrcfg static keys", 346, staticKeys.size());
        assertEquals("Baseline restorable nkmrcfg key types", 337, restorableTypes.size());

        ConfigKey<?> simDiagKey = staticKeys.get(
                io.github.chiyomeow.chiyogram.features.privacy.simbind.SimBindPrivacyPolicy.KEY_SIM_BIND_DIAGNOSTICS_ENABLED);
        assertNotNull("Missing SimBindDiagnosticsEnabled key", simDiagKey);
        assertEquals(BackupPolicy.DEVICE_ONLY, simDiagKey.getBackupPolicy());
        assertEquals(ConfigScope.DEVICE, simDiagKey.getScope());
        assertFalse("DEVICE_ONLY SIM diagnostics opt-in must not be restorable from backups",
                restorableTypes.containsKey(simDiagKey.getKey()));

        // 1) All 4 device-specific UnifiedPush/WebPush keys must be DEVICE_ONLY + DEVICE + "" default.
        for (String keyName : PUSH_DEVICE_KEYS) {
            ConfigKey<?> key = staticKeys.get(keyName);
            assertNotNull("Missing registered push key: " + keyName, key);
            assertEquals(ConfigValueType.STRING, key.getValueType());
            assertEquals("", key.getDefaultValue());
            assertEquals(BackupPolicy.DEVICE_ONLY, key.getBackupPolicy());
            assertEquals(ConfigScope.DEVICE, key.getScope());
            assertTrue("Blocked set must contain " + keyName, blockedPush.contains(keyName));
            assertFalse("DEVICE_ONLY push key must not appear in restorable types: " + keyName,
                    restorableTypes.containsKey(keyName));
        }

        // 2) Historical 5 unused boolean keys remain registered with exact defaults & NORMAL round-trip.
        Map<String, Boolean> legacyBools = new LinkedHashMap<>();
        legacyBools.put("useCustomEmoji", false);
        legacyBools.put("sort_by_unread", false);
        legacyBools.put("sort_by_unmuted", true);
        legacyBools.put("sort_by_user", true);
        legacyBools.put("sort_by_contacts", true);

        Map<String, Object> storeSnapshot = new HashMap<>();
        for (Map.Entry<String, Boolean> entry : legacyBools.entrySet()) {
            ConfigKey<?> key = staticKeys.get(entry.getKey());
            assertNotNull("Missing legacy boolean key: " + entry.getKey(), key);
            assertEquals(ConfigValueType.BOOLEAN, key.getValueType());
            assertEquals(entry.getValue(), key.getDefaultValue());
            assertEquals(BackupPolicy.NORMAL, key.getBackupPolicy());
            assertTrue(restorableTypes.containsKey(entry.getKey()));
            storeSnapshot.put(entry.getKey(), !entry.getValue());
        }
        for (String pushKey : PUSH_DEVICE_KEYS) {
            storeSnapshot.put(pushKey, "device-secret-token");
        }

        for (boolean isCloud : new boolean[]{false, true}) {
            String exported = SettingsBackupCodec.exportSettingsToJson(
                    store -> ConfigStores.STORE_MAIN.equals(store) ? storeSnapshot : Collections.emptyMap(),
                    blockedPush,
                    isCloud,
                    0,
                    true // Even when includeApiKeys=true, DEVICE_ONLY push keys MUST stay excluded!
            );
            JsonObject root = JsonParser.parseString(exported).getAsJsonObject();
            JsonObject mainObj = root.getAsJsonObject(ConfigStores.STORE_MAIN);
            for (String pushKey : PUSH_DEVICE_KEYS) {
                assertFalse("Export must exclude " + pushKey + " (cloud=" + isCloud + ")",
                        mainObj.has(pushKey));
                mainObj.addProperty(pushKey, "injected-device-secret");
            }
            Map<String, Object> importedMain = SettingsBackupCodec
                    .decodeImport(root, restorableTypes, blockedPush, PushServiceCoordinator.KEY_PUSH_SERVICE_TYPE)
                    .get(ConfigStores.STORE_MAIN);
            for (String pushKey : PUSH_DEVICE_KEYS) {
                assertFalse("Import must exclude " + pushKey + " (cloud=" + isCloud + ")",
                        importedMain.containsKey(pushKey));
            }
            for (Map.Entry<String, Boolean> entry : legacyBools.entrySet()) {
                assertEquals("Legacy bool round-trip failed for " + entry.getKey(),
                        !entry.getValue(), importedMain.get(entry.getKey()));
            }
        }
    }

    @Test
    public void silentMessageEffectiveMatrixDistinguishesGhostOnlyModeFromRawBoolean() {
        // All 6 combinations of (SILENT_SEND_NEVER/IN_GHOST_MODE/ALWAYS) x (ghost OFF/ON).
        int[] modes = {
                GhostConfig.SILENT_SEND_NEVER,
                GhostConfig.SILENT_SEND_IN_GHOST_MODE,
                GhostConfig.SILENT_SEND_ALWAYS
        };
        for (int mode : modes) {
            GhostConfig.setSilentMessageByDefaultMode(mode);
            for (boolean ghostOn : new boolean[]{false, true}) {
                GhostConfig.setGhostMode(ghostOn);
                boolean raw = GhostConfig.SILENT_MESSAGE_BY_DEFAULT.get();
                boolean effective = GhostConfig.isSilentMessageByDefaultEffective();

                boolean expectedRaw = (mode == GhostConfig.SILENT_SEND_ALWAYS);
                boolean expectedEffective = (mode == GhostConfig.SILENT_SEND_ALWAYS)
                        || (mode == GhostConfig.SILENT_SEND_IN_GHOST_MODE && ghostOn);

                assertEquals("Raw bool mismatch for mode=" + mode + " ghost=" + ghostOn,
                        expectedRaw, raw);
                assertEquals("Effective silent-send mismatch for mode=" + mode + " ghost=" + ghostOn,
                        expectedEffective, effective);
                // Critical privacy regression guard: IN_GHOST_MODE + ghostOn MUST differ from raw!
                if (mode == GhostConfig.SILENT_SEND_IN_GHOST_MODE && ghostOn) {
                    assertFalse("Raw boolean is false in IN_GHOST_MODE", raw);
                    assertTrue("Effective silent send MUST be true when ghost mode is active", effective);
                }
            }
        }
    }

    @Test
    public void vibrationBridgeDefaultsFalseBeforeWiringAndReflectsConfigAfterWiring() {
        assertFalse("Before ChiyoFeatureWiring, vibration disabled must default to false",
                ChiyoUiBridge.isVibrationDisabled());

        ChiyoUiBridge.setVibrationDisabledSupplier(ChatInteractionConfig.DISABLE_VIBRATION::get);
        assertFalse(ChiyoUiBridge.isVibrationDisabled());

        ChatInteractionConfig.DISABLE_VIBRATION.set(true);
        assertTrue(ChiyoUiBridge.isVibrationDisabled());

        ChatInteractionConfig.DISABLE_VIBRATION.set(false);
        assertFalse(ChiyoUiBridge.isVibrationDisabled());
    }

    @Test
    public void domainConstantsPreserveLegacyNumericParity() {
        assertEquals(0, ThemeConfig.TABLET_MODE_AUTO);
        assertEquals(1, ThemeConfig.TABLET_MODE_ON);

        assertEquals(0, DialogAppearanceConfig.UNREAD_EXCLUDE_NONE);
        assertEquals(1, DialogAppearanceConfig.UNREAD_EXCLUDE_MUTED);
        assertEquals(2, DialogAppearanceConfig.UNREAD_EXCLUDE_ALL);

        assertEquals(0, ChatBehaviorConfig.MARKDOWN_PARSER_TELEGRAM);
        assertEquals(1, ChatBehaviorConfig.MARKDOWN_PARSER_NEKO);

        assertEquals(0, NetworkConfig.DNS_TYPE_DEFAULT);
        assertEquals(1, NetworkConfig.DNS_TYPE_NAX);
        assertEquals(2, NetworkConfig.DNS_TYPE_SYSTEM);
        assertEquals(3, NetworkConfig.DNS_TYPE_CUSTOM_DOH);

        assertEquals(0, GeneralConfig.ID_TYPE_HIDDEN);
        assertEquals(1, GeneralConfig.ID_TYPE_API);
        assertEquals(2, GeneralConfig.ID_TYPE_BOT_API);
    }

    @Test
    public void pushKeysSupportAllRegistrationOrdersTokenLifecycleAndDuplicateRejection() {
        // Order 1: Cold-start ChiyoConfigBootstrap first, then BackupConfigRegistry.
        ConfigRegistry.clearForTesting();
        io.github.chiyomeow.chiyogram.integrations.telegram.ChiyoConfigBootstrap.registerDomainConfigs();
        BackupConfigRegistry.registerAll();
        assertEquals(346, ConfigRegistry.getKeysForStore(ConfigStores.STORE_MAIN).size());

        // Order 2: Backup/LegacyConfigPolicies first, then GeneralConfig & PushServiceCoordinator.
        ConfigRegistry.clearForTesting();
        io.github.chiyomeow.chiyogram.settings.backup.LegacyConfigPolicies.registerAll();
        GeneralConfig.registerAll();
        PushServiceCoordinator.registerAll();
        BackupConfigRegistry.registerAll();
        assertEquals(346, ConfigRegistry.getKeysForStore(ConfigStores.STORE_MAIN).size());

        // Order 3: Repeated registration stays idempotent, while a DIFFERENT instance with the same
        // key name is still strictly rejected by ConfigRegistry.
        PushServiceCoordinator.registerAll();
        boolean duplicateRejected = false;
        try {
            ConfigRegistry.register(ConfigKey.stringKey(
                    ConfigStores.STORE_MAIN,
                    PushServiceCoordinator.KEY_PUSH_UNIFIED_SIMPLE,
                    "",
                    BackupPolicy.DEVICE_ONLY,
                    ConfigScope.DEVICE,
                    null
            ));
        } catch (IllegalStateException expected) {
            duplicateRejected = true;
        }
        assertTrue("Duplicate ConfigKey instance for same push key must be rejected", duplicateRejected);

        // Token write / read / clear lifecycle on PushServiceCoordinator keys.
        assertEquals("", PushServiceCoordinator.PUSH_SERVICE_TYPE_UNIFIED_SIMPLE.get());
        PushServiceCoordinator.PUSH_SERVICE_TYPE_UNIFIED_SIMPLE.set("https://ntfy.example/topic");
        assertEquals("https://ntfy.example/topic", PushServiceCoordinator.PUSH_SERVICE_TYPE_UNIFIED_SIMPLE.get());
        PushServiceCoordinator.PUSH_SERVICE_TYPE_UNIFIED_SIMPLE.set("");
        assertEquals("", PushServiceCoordinator.PUSH_SERVICE_TYPE_UNIFIED_SIMPLE.get());

        PushServiceCoordinator.PUSH_SERVICE_TYPE_UNIFIED_WEB_PUSH_PRIVATE_KEY.set("priv-b64");
        PushServiceCoordinator.PUSH_SERVICE_TYPE_UNIFIED_WEB_PUSH_PUBLIC_KEY.set("pub-b64");
        PushServiceCoordinator.PUSH_SERVICE_TYPE_UNIFIED_WEB_PUSH_AUTH_SECRET.set("auth-b64");
        assertEquals("priv-b64", PushServiceCoordinator.PUSH_SERVICE_TYPE_UNIFIED_WEB_PUSH_PRIVATE_KEY.get());
        assertEquals("pub-b64", PushServiceCoordinator.PUSH_SERVICE_TYPE_UNIFIED_WEB_PUSH_PUBLIC_KEY.get());
        assertEquals("auth-b64", PushServiceCoordinator.PUSH_SERVICE_TYPE_UNIFIED_WEB_PUSH_AUTH_SECRET.get());
    }

    @Test
    public void backendPushRoutingFailsClosedOnUnknownOrCorruptTypesAndRedactsFcmLogs() throws Exception {
        // 1. Key absent -> legacy default PUSH_FCM (Google push enabled, UnifiedPush disabled).
        ConfigStores.main().remove(PushServiceCoordinator.KEY_PUSH_SERVICE_TYPE);
        assertEquals(PushServiceCoordinator.PUSH_FCM, PushServiceCoordinator.getEffectiveBackendPushServiceType());
        assertTrue(PushServiceCoordinator.isGooglePushEnabled());
        assertFalse(PushServiceCoordinator.isUnifiedPushEnabled());

        // 2. Valid persisted values 0..3.
        ConfigStores.main().putInt(PushServiceCoordinator.KEY_PUSH_SERVICE_TYPE, PushServiceCoordinator.PUSH_IN_APP);
        assertEquals(PushServiceCoordinator.PUSH_IN_APP, PushServiceCoordinator.getEffectiveBackendPushServiceType());
        assertFalse(PushServiceCoordinator.isGooglePushEnabled());
        assertFalse(PushServiceCoordinator.isUnifiedPushEnabled());

        ConfigStores.main().putInt(PushServiceCoordinator.KEY_PUSH_SERVICE_TYPE, PushServiceCoordinator.PUSH_FCM);
        assertEquals(PushServiceCoordinator.PUSH_FCM, PushServiceCoordinator.getEffectiveBackendPushServiceType());
        assertTrue(PushServiceCoordinator.isGooglePushEnabled());
        assertFalse(PushServiceCoordinator.isUnifiedPushEnabled());

        ConfigStores.main().putInt(PushServiceCoordinator.KEY_PUSH_SERVICE_TYPE, PushServiceCoordinator.PUSH_UNIFIED);
        assertEquals(PushServiceCoordinator.PUSH_UNIFIED, PushServiceCoordinator.getEffectiveBackendPushServiceType());
        assertFalse(PushServiceCoordinator.isGooglePushEnabled());
        assertTrue(PushServiceCoordinator.isUnifiedPushEnabled());

        ConfigStores.main().putInt(PushServiceCoordinator.KEY_PUSH_SERVICE_TYPE, PushServiceCoordinator.PUSH_MICROG);
        assertEquals(PushServiceCoordinator.PUSH_MICROG, PushServiceCoordinator.getEffectiveBackendPushServiceType());
        assertTrue(PushServiceCoordinator.isGooglePushEnabled());
        assertFalse(PushServiceCoordinator.isUnifiedPushEnabled());

        // 3. Out-of-range persisted ints (-1, 4, 99) MUST fail closed (never silently enable FCM or UnifiedPush)
        //    while UI selector default PUSH_SERVICE_TYPE.get() stays safe at PUSH_FCM.
        for (int unknown : new int[]{-1, 4, 99}) {
            ConfigStores.main().putInt(PushServiceCoordinator.KEY_PUSH_SERVICE_TYPE, unknown);
            assertEquals("Unknown value " + unknown + " must map to PUSH_UNKNOWN",
                    PushServiceCoordinator.PUSH_UNKNOWN,
                    PushServiceCoordinator.getEffectiveBackendPushServiceType());
            assertFalse("Unknown value " + unknown + " must disable Google push",
                    PushServiceCoordinator.isGooglePushEnabled());
            assertFalse("Unknown value " + unknown + " must disable UnifiedPush",
                    PushServiceCoordinator.isUnifiedPushEnabled());
            assertEquals(PushServiceCoordinator.PUSH_FCM,
                    PushServiceCoordinator.PUSH_SERVICE_TYPE.get().intValue());
        }

        // 4. Corrupted non-integer persisted values MUST also fail closed.
        ConfigStores.main().putString(PushServiceCoordinator.KEY_PUSH_SERVICE_TYPE, "1");
        assertEquals(PushServiceCoordinator.PUSH_UNKNOWN, PushServiceCoordinator.getEffectiveBackendPushServiceType());
        assertFalse(PushServiceCoordinator.isGooglePushEnabled());
        assertFalse(PushServiceCoordinator.isUnifiedPushEnabled());

        ConfigStores.main().putBoolean(PushServiceCoordinator.KEY_PUSH_SERVICE_TYPE, true);
        assertEquals(PushServiceCoordinator.PUSH_UNKNOWN, PushServiceCoordinator.getEffectiveBackendPushServiceType());
        assertFalse(PushServiceCoordinator.isGooglePushEnabled());
        assertFalse(PushServiceCoordinator.isUnifiedPushEnabled());

        // 5. Verify GcmPushListenerService does not log raw payload data or raw FCM token.
        String gcmSource = java.nio.file.Files.readString(
                locateTelegramSourceRoot().resolve("messenger/GcmPushListenerService.java"));
        assertFalse("GcmPushListenerService must not log raw FCM data payload",
                gcmSource.contains("\"FCM received data: \""));
        assertFalse("GcmPushListenerService must not log raw FCM token",
                gcmSource.contains("\"Refreshed FCM token: \""));
    }

    @Test
    public void sendingCallSitesNeverReadRawSilentMessageBooleanDirectly() throws Exception {
        java.nio.file.Path telegramRoot = locateTelegramSourceRoot();
        java.util.List<String> rawViolations = new java.util.ArrayList<>();
        java.util.List<String> legacyViolations = new java.util.ArrayList<>();
        try (java.util.stream.Stream<java.nio.file.Path> walk = java.nio.file.Files.walk(telegramRoot)) {
            for (java.nio.file.Path path : walk.filter(p -> p.toString().endsWith(".java")).toList()) {
                String content = java.nio.file.Files.readString(path);
                if (content.contains("SILENT_MESSAGE_BY_DEFAULT.get()")) {
                    rawViolations.add(telegramRoot.relativize(path).toString());
                }
                if (content.contains("getSilentMessageByDefault")) {
                    legacyViolations.add(telegramRoot.relativize(path).toString());
                }
            }
        }
        assertTrue("Telegram sending paths must use GhostConfig.isSilentMessageByDefaultEffective(), never raw SILENT_MESSAGE_BY_DEFAULT.get(): " + rawViolations,
                rawViolations.isEmpty());
        assertTrue("No legacy getSilentMessageByDefault references may remain in org.telegram: " + legacyViolations,
                legacyViolations.isEmpty());
    }

    @Test
    public void textAlbumAndForwardSilentSendParametersHonorEffectivePolicyAndPreserveNegation() throws Exception {
        // 1. Behavioral parameter matrix for text send (notify), album send (notify), and forward/share (notify + sendWithoutSound).
        int[][] cases = new int[][]{
                // {mode, ghostActive (0/1), expectedSilent (0/1), expectedNotify (0/1)}
                {GhostConfig.SILENT_SEND_NEVER, 0, 0, 1},
                {GhostConfig.SILENT_SEND_NEVER, 1, 0, 1},
                {GhostConfig.SILENT_SEND_IN_GHOST_MODE, 0, 0, 1},
                {GhostConfig.SILENT_SEND_IN_GHOST_MODE, 1, 1, 0},
                {GhostConfig.SILENT_SEND_ALWAYS, 0, 1, 0},
                {GhostConfig.SILENT_SEND_ALWAYS, 1, 1, 0},
        };
        for (int[] c : cases) {
            GhostConfig.setSilentMessageByDefaultMode(c[0]);
            GhostConfig.setGhostMode(c[1] == 1);

            boolean textNotify = !GhostConfig.isSilentMessageByDefaultEffective();
            boolean albumNotify = !GhostConfig.isSilentMessageByDefaultEffective();
            boolean forwardNotify = !GhostConfig.isSilentMessageByDefaultEffective();
            boolean sendWithoutSound = GhostConfig.isSilentMessageByDefaultEffective();

            String label = "mode=" + c[0] + ",ghost=" + (c[1] == 1);
            assertEquals("text notify " + label, c[3] == 1, textNotify);
            assertEquals("album notify " + label, c[3] == 1, albumNotify);
            assertEquals("forward notify " + label, c[3] == 1, forwardNotify);
            assertEquals("sendWithoutSound " + label, c[2] == 1, sendWithoutSound);
        }

        // 2. Verify representative text, album, and forward production call sites preserve exact call + negation polarity.
        java.nio.file.Path uiRoot = locateTelegramSourceRoot().resolve("ui");
        String enterView = java.nio.file.Files.readString(uiRoot.resolve("Components/ChatActivityEnterView.java"));
        String attachAlert = java.nio.file.Files.readString(uiRoot.resolve("Components/ChatAttachAlert.java"));
        String chatActivity = java.nio.file.Files.readString(uiRoot.resolve("ChatActivity.java"));
        String shareAlert = java.nio.file.Files.readString(uiRoot.resolve("Components/ShareAlert.java"));

        assertTrue("Text send must pass !GhostConfig.isSilentMessageByDefaultEffective() as notify",
                enterView.contains("sendMessageInternal(!GhostConfig.isSilentMessageByDefaultEffective(),"));
        assertTrue("Album send must pass !GhostConfig.isSilentMessageByDefaultEffective() as notify",
                attachAlert.contains("sendSelectedItems(!GhostConfig.isSilentMessageByDefaultEffective(),"));
        assertTrue("Forward send in ChatActivity must pass !GhostConfig.isSilentMessageByDefaultEffective() as notify",
                chatActivity.contains("sendMessage(finalArrayList, did, false, false, !GhostConfig.isSilentMessageByDefaultEffective(),"));
        assertTrue("ShareAlert forward path must compute sendWithoutSoundNax from GhostConfig.isSilentMessageByDefaultEffective()",
                shareAlert.contains("boolean sendWithoutSoundNax = GhostConfig.isSilentMessageByDefaultEffective();"));
    }

    @Test
    public void pushDiagnosticsSanitizerNeverLeaksKeysPayloadsEndpointsOrExceptionMessages() throws Exception {
        String sentinelKey = "DEADBEEF_SENTINEL_AUTH_KEY_998877";
        String sentinelPayload = "{\"loc_key\":\"MESSAGE_TEXT\",\"body\":\"SENTINEL_SECRET_CHAT_BODY\"}";
        String sentinelEndpoint = "https://ntfy.example/SENTINEL_SECRET_TOPIC_12345";
        String sentinelFcmToken = "fcm_SENTINEL_SECRET_DEVICE_TOKEN_67890";

        String decryptLog = PushServiceCoordinator.formatDecryptFailureDiagnostic(
                "FCM", "DECRYPT_ERROR_2_AUTH_KEY_ID_MISMATCH");
        assertTrue(decryptLog.contains("FCM"));
        assertTrue(decryptLog.contains("DECRYPT_ERROR_2_AUTH_KEY_ID_MISMATCH"));
        assertFalse(decryptLog.contains(sentinelKey));

        Throwable jsonLikeError = new IllegalStateException("Malformed JSON near " + sentinelPayload);
        String procLog = PushServiceCoordinator.formatProcessingFailureDiagnostic(
                "WP", "MESSAGE_TEXT", jsonLikeError);
        assertTrue(procLog.contains("WP"));
        assertTrue(procLog.contains("loc_key=MESSAGE_TEXT"));
        assertTrue(procLog.contains("error=IllegalStateException"));
        assertFalse("Processing diagnostic must never echo exception message / payload",
                procLog.contains("SENTINEL_SECRET_CHAT_BODY"));
        assertFalse(procLog.contains("Malformed JSON"));

        // Crafted loc_key containing payload characters must be redacted.
        String craftedLocLog = PushServiceCoordinator.formatProcessingFailureDiagnostic(
                "FCM", "bad {\"secret\":1}", jsonLikeError);
        assertTrue(craftedLocLog.contains("loc_key=redacted"));
        assertFalse(craftedLocLog.contains("secret"));

        String upEndpointLog = PushServiceCoordinator.formatEndpointPresenceDiagnostic(
                "UnifiedPush", sentinelEndpoint);
        assertTrue(upEndpointLog.contains("UnifiedPush token present (len=" + sentinelEndpoint.length() + ")"));
        assertFalse(upEndpointLog.contains("SENTINEL_SECRET_TOPIC_12345"));
        assertFalse(upEndpointLog.contains("https://"));

        String fcmTokenLog = PushServiceCoordinator.formatEndpointPresenceDiagnostic(
                "FCM", sentinelFcmToken);
        assertTrue(fcmTokenLog.contains("FCM token present (len=" + sentinelFcmToken.length() + ")"));
        assertFalse(fcmTokenLog.contains("SENTINEL_SECRET_DEVICE_TOKEN_67890"));

        assertEquals("FCM token absent", PushServiceCoordinator.formatEndpointPresenceDiagnostic("FCM", ""));
        assertEquals("UnifiedPush token absent",
                PushServiceCoordinator.formatEndpointPresenceDiagnostic("UnifiedPush", null));

        // Verify all 5 push classes use sanitized diagnostics and retain zero sensitive log templates.
        java.nio.file.Path messengerRoot = locateTelegramSourceRoot().resolve("messenger");
        String plc = java.nio.file.Files.readString(messengerRoot.resolve("PushListenerController.java"));
        String upProvider = java.nio.file.Files.readString(
                messengerRoot.resolve("UnifiedPushListenerServiceProvider.java"));
        String gcmProvider = java.nio.file.Files.readString(
                messengerRoot.resolve("GooglePushListenerServiceProvider.java"));
        String upService = java.nio.file.Files.readString(messengerRoot.resolve("UnifiedPushService.java"));
        String gcmService = java.nio.file.Files.readString(messengerRoot.resolve("GcmPushListenerService.java"));

        assertFalse("PushListenerController must never log SharedConfig.pushAuthKey",
                plc.contains("Utilities.bytesToHex(SharedConfig.pushAuthKey)"));
        assertFalse("PushListenerController must never log decrypted jsonString",
                plc.contains("\" json \" + jsonString"));
        assertTrue(plc.contains("PushServiceCoordinator.formatDecryptFailureDiagnostic("));
        assertTrue(plc.contains("PushServiceCoordinator.formatProcessingFailureDiagnostic("));

        assertFalse("UnifiedPushListenerServiceProvider must never log raw endpoint",
                upProvider.contains("\"UnifiedPush endpoint = \""));
        assertTrue(upProvider.contains("PushServiceCoordinator.formatEndpointPresenceDiagnostic("));

        assertFalse("GooglePushListenerServiceProvider must never log raw FCM regId",
                gcmProvider.contains("\"FCM regId = \""));
        assertTrue(gcmProvider.contains("PushServiceCoordinator.formatEndpointPresenceDiagnostic("));

        assertFalse("UnifiedPushService must never append raw exception message on decrypt fallback",
                upService.contains("\"WP DECRYPT ERROR, falling back to wake-up: \" + e.getMessage()"));
        assertTrue(upService.contains("PushServiceCoordinator.formatProcessingFailureDiagnostic("));

        assertTrue(gcmService.contains("PushServiceCoordinator.formatEndpointPresenceDiagnostic("));
    }

    private static java.nio.file.Path locateTelegramSourceRoot() {
        java.nio.file.Path direct = java.nio.file.Paths.get("TMessagesProj/src/main/java/org/telegram");
        if (java.nio.file.Files.isDirectory(direct)) {
            return direct;
        }
        java.nio.file.Path fromModule = java.nio.file.Paths.get("src/main/java/org/telegram");
        if (java.nio.file.Files.isDirectory(fromModule)) {
            return fromModule;
        }
        throw new AssertionError("Cannot locate org/telegram source root");
    }
}
