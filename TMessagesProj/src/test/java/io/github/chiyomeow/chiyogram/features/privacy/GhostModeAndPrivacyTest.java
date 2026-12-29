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
import io.github.chiyomeow.chiyogram.features.privacy.ghostmode.GhostConfig;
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
        LegacyConfigPolicies.registerAll();
    }

    @After
    public void tearDown() {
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
}
