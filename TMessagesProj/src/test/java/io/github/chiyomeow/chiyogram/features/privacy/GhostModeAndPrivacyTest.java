package io.github.chiyomeow.chiyogram.features.privacy;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.features.privacy.exclusions.SaveDeletedConfig;
import io.github.chiyomeow.chiyogram.features.privacy.exclusions.SaveDeletedPreferences;
import io.github.chiyomeow.chiyogram.features.privacy.ghostmode.GhostConfig;
import io.github.chiyomeow.chiyogram.features.privacy.ghostmode.GhostModePreferences;
import io.github.chiyomeow.chiyogram.settings.backup.LegacyConfigPolicies;
import io.github.chiyomeow.chiyogram.settings.backup.SettingsBackupCodec;

/**
 * Unit tests for Phase 5B privacy & Ghost Mode core:
 * atomic GhostConfig toggle & lock invariants, versioned per-account/dialog exclusions,
 * request-bound read/delete permissions, and RPC interception callback contracts.
 */
public class GhostModeAndPrivacyTest {

    private ConfigStores.InMemoryConfigStore mainStore;

    @Before
    public void setUp() {
        Map<String, ConfigStores.InMemoryConfigStore> stores = new HashMap<>();
        mainStore = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAIN);
        stores.put(ConfigStores.STORE_MAIN, mainStore);
        ConfigStores.setFactoryForTesting(name ->
                stores.computeIfAbsent(name, ConfigStores.InMemoryConfigStore::new));
        GhostConfig.registerAll();
        SaveDeletedConfig.registerAll();
        GhostModePreferences.registerDynamicRules();
        SaveDeletedPreferences.registerDynamicRules();
        GhostModePreferences.invalidateCache();
        SaveDeletedPreferences.invalidateCache();
        LegacyConfigPolicies.registerAll();
    }

    @After
    public void tearDown() {
        GhostModePreferences.invalidateCache();
        SaveDeletedPreferences.invalidateCache();
        ConfigStores.resetForTesting();
    }

    @Test
    public void ghostConfigToggleLocksAndOfflineStatusCalculationBehaveCorrectly() {
        assertFalse(GhostConfig.isGhostModeActive());
        assertEquals(0, GhostConfig.getSelectedCoreSwitchCount());

        // Lock ONLINE_PACKETS at true (non-ghost), then enable Ghost Mode.
        assertTrue(GhostConfig.trySetLocked(GhostConfig.CoreSwitch.ONLINE_PACKETS, true));
        boolean enabled = GhostConfig.toggleGhostModeState();
        assertTrue(enabled);
        assertTrue(GhostConfig.isGhostModeActive());
        assertTrue("Locked ONLINE_PACKETS must remain true", GhostConfig.SEND_ONLINE_PACKETS.get());
        assertFalse(GhostConfig.SEND_READ_MESSAGE_PACKETS.get());
        assertFalse(GhostConfig.SEND_READ_STORIES_PACKETS.get());
        assertFalse(GhostConfig.SEND_UPLOAD_PROGRESS.get());
        assertTrue(GhostConfig.SEND_OFFLINE_PACKET_AFTER_ONLINE.get());
        assertTrue("Enabling Ghost Mode must request offline=true",
                GhostConfig.shouldSendOfflineAfterToggle(true));

        // Disable Ghost Mode -> unlocked switches restore, offline=false (go online).
        boolean disabled = GhostConfig.toggleGhostModeState();
        assertFalse(disabled);
        assertFalse(GhostConfig.isGhostModeActive());
        assertFalse("Disabling Ghost Mode with online packets enabled must request offline=false",
                GhostConfig.shouldSendOfflineAfterToggle(false));

        // Lock 4 switches -> 5th lock must be rejected.
        assertTrue(GhostConfig.trySetLocked(GhostConfig.CoreSwitch.READ_MESSAGE_PACKETS, true));
        assertTrue(GhostConfig.trySetLocked(GhostConfig.CoreSwitch.READ_STORIES_PACKETS, true));
        assertTrue(GhostConfig.trySetLocked(GhostConfig.CoreSwitch.UPLOAD_PROGRESS, true));
        assertEquals(4, GhostConfig.getLockedCoreSwitchCount());
        assertFalse("5th lock must be refused",
                GhostConfig.trySetLocked(GhostConfig.CoreSwitch.OFFLINE_AFTER_ONLINE, true));
        assertFalse(GhostConfig.canModifyKey(GhostConfig.KEY_SEND_ONLINE_PACKETS, false));
        assertFalse(GhostConfig.canModifyKey(GhostConfig.KEY_SEND_OFFLINE_PACKET_AFTER_ONLINE_LOCKED, true));

        // Edge case: even if external storage forcibly sets all 5 locks=true while all toggles are OFF,
        // isGhostModeActive() must NOT blindly return true.
        mainStore.putBoolean(GhostConfig.KEY_SEND_OFFLINE_PACKET_AFTER_ONLINE_LOCKED, true);
        assertFalse("All 5 locked & OFF must report ghost inactive", GhostConfig.isGhostModeActive());
    }

    @Test
    public void silentMessageModeMigrationDynamicEvaluationAndBackupReconciliation() {
        // Legacy boolean true migrates to SILENT_SEND_ALWAYS.
        mainStore.putBoolean(GhostConfig.KEY_SILENT_MESSAGE_BY_DEFAULT, true);
        GhostConfig.migrateLegacy();
        assertEquals(GhostConfig.SILENT_SEND_ALWAYS, GhostConfig.SILENT_MESSAGE_BY_DEFAULT_MODE.get().intValue());
        assertTrue(GhostConfig.isSilentMessageByDefaultEffective());

        // Dynamic IN_GHOST_MODE tracks GhostConfig.isGhostModeActive().
        GhostConfig.setSilentMessageByDefaultMode(GhostConfig.SILENT_SEND_IN_GHOST_MODE);
        assertFalse(GhostConfig.SILENT_MESSAGE_BY_DEFAULT.get());
        assertFalse(GhostConfig.isSilentMessageByDefaultEffective());
        GhostConfig.setGhostMode(true);
        assertTrue(GhostConfig.isSilentMessageByDefaultEffective());
        GhostConfig.setGhostMode(false);
        assertFalse(GhostConfig.isSilentMessageByDefaultEffective());

        // Crafted backup trying to lock all 5 switches must be clamped to <= 4 locks.
        JsonObject crafted = JsonParser.parseString(
                "{\"nkmrcfg\":{"
                        + "\"sendReadMessagePacketsLocked\":true,"
                        + "\"sendReadStoriesPacketsLocked\":true,"
                        + "\"sendOnlinePacketsLocked\":true,"
                        + "\"sendUploadProgressLocked\":true,"
                        + "\"sendOfflinePacketAfterOnlineLocked\":true,"
                        + "\"SilentMessageByDefaultMode\":2,"
                        + "\"SilentMessageByDefault\":false"
                        + "}}"
        ).getAsJsonObject();
        SettingsBackupCodec.ImportPlan plan = SettingsBackupCodec.planImport(
                crafted,
                Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                "PushServiceType",
                store -> Collections.emptyMap()
        );
        Map<String, Object> restored = plan.decodedByStore.get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertNotNull(restored);
        assertEquals(Boolean.TRUE, restored.get(GhostConfig.KEY_SILENT_MESSAGE_BY_DEFAULT));
        int lockedInRestored = 0;
        for (GhostConfig.CoreSwitch sw : GhostConfig.CoreSwitch.values()) {
            if (Boolean.TRUE.equals(restored.get(sw.lockedKey.getKey()))) {
                lockedInRestored++;
            }
        }
        assertTrue("Backup must never leave more than 4 core switches locked",
                lockedInRestored <= GhostConfig.MAX_LOCKED_SWITCHES);
    }

    @Test
    public void ghostAndSaveExclusionsIsolateAccountsDialogTypesAndOverrideLegacyV1() {
        long accountA = 10001L;
        long accountB = 20002L;
        long userDialog = 123L;
        long groupDialog = -123L;
        long secretDialog = 0x4000000000000000L | 123L;

        // 1. User 123 vs Group -123 vs Secret Chat 123 MUST NOT collide within or across accounts.
        GhostModePreferences.setReadExcludedForUser(accountA, userDialog, true);
        assertTrue(GhostModePreferences.isReadExcludedForUser(accountA, userDialog));
        assertFalse("Group -123 must not inherit User 123 exclusion",
                GhostModePreferences.isReadExcludedForUser(accountA, groupDialog));
        assertFalse("Secret chat 123 must not inherit User 123 exclusion",
                GhostModePreferences.isReadExcludedForUser(accountA, secretDialog));
        assertFalse("Account B must not inherit Account A exclusion",
                GhostModePreferences.isReadExcludedForUser(accountB, userDialog));

        SaveDeletedPreferences.setExcludedForUser(accountA, groupDialog, true);
        assertTrue(SaveDeletedPreferences.isExcludedForUser(accountA, groupDialog));
        assertFalse(SaveDeletedPreferences.isExcludedForUser(accountA, userDialog));
        assertFalse(SaveDeletedPreferences.isExcludedForUser(accountA, secretDialog));
        assertFalse(SaveDeletedPreferences.isExcludedForUser(accountB, groupDialog));

        // 2. Legacy v1 fallback works on read, and explicit v2=false overrides v1 ONLY for that account.
        mainStore.putBoolean(GhostModePreferences.LEGACY_READ_EXCLUSION_PREFIX + "777", true);
        mainStore.putBoolean(SaveDeletedPreferences.LEGACY_EXCLUSION_PREFIX + "888", true);
        GhostModePreferences.invalidateCache();
        SaveDeletedPreferences.invalidateCache();

        assertTrue("Account A falls back to legacy v1 read exclusion",
                GhostModePreferences.isReadExcludedForUser(accountA, -777L));
        assertTrue("Account B falls back to legacy v1 read exclusion",
                GhostModePreferences.isReadExcludedForUser(accountB, -777L));
        assertTrue(SaveDeletedPreferences.isExcludedForUser(accountA, -888L));
        assertTrue(SaveDeletedPreferences.isExcludedForUser(accountB, -888L));

        // Account A explicitly disables exclusion -> v2=false overrides v1 for Account A only!
        GhostModePreferences.setReadExcludedForUser(accountA, -777L, false);
        SaveDeletedPreferences.setExcludedForUser(accountA, -888L, false);

        assertFalse("Explicit v2=false must override legacy v1=true for Account A",
                GhostModePreferences.isReadExcludedForUser(accountA, -777L));
        assertTrue("Account B must still see legacy v1=true unaffected by Account A",
                GhostModePreferences.isReadExcludedForUser(accountB, -777L));

        assertFalse("Explicit v2=false must override legacy v1=true for Account A save exclusion",
                SaveDeletedPreferences.isExcludedForUser(accountA, -888L));
        assertTrue("Account B must still see legacy v1=true save exclusion",
                SaveDeletedPreferences.isExcludedForUser(accountB, -888L));

        // 3. Backup export + import round-trips v2 keys & cache invalidation reflects restored values.
        String exported = SettingsBackupCodec.exportSettingsToJson(
                store -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(store) ? mainStore.getAll() : Collections.emptyMap(),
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
        assertEquals(Boolean.TRUE, restored.get(GhostModePreferences.v2ReadKey(accountA, userDialog)));
        assertEquals(Boolean.FALSE, restored.get(GhostModePreferences.v2ReadKey(accountA, -777L)));
        assertEquals(Boolean.TRUE, restored.get(SaveDeletedPreferences.v2Key(accountA, groupDialog)));
        assertEquals(Boolean.FALSE, restored.get(SaveDeletedPreferences.v2Key(accountA, -888L)));

        // Simulate in-place restore mutating backing store directly, then invalidating caches.
        mainStore.putBoolean(GhostModePreferences.v2ReadKey(accountB, userDialog), true);
        GhostModePreferences.invalidateCache();
        assertTrue("Cache invalidation must surface restored exclusion immediately",
                GhostModePreferences.isReadExcludedForUser(accountB, userDialog));
    }
}
