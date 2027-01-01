package io.github.chiyomeow.chiyogram.features.messages.menus;

import static org.junit.Assert.assertArrayEquals;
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
import io.github.chiyomeow.chiyogram.settings.backup.LegacyConfigPolicies;
import io.github.chiyomeow.chiyogram.settings.backup.SettingsBackupCodec;

/**
 * Exhaustive unit tests for {@link DeleteMenuDefaults} (Step 02 of Phase 5C.1).
 */
public class DeleteMenuDefaultsTest {

    private ConfigStores.InMemoryConfigStore mainStore;

    @Before
    public void setUp() {
        Map<String, ConfigStores.InMemoryConfigStore> stores = new HashMap<>();
        mainStore = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAIN);
        stores.put(ConfigStores.STORE_MAIN, mainStore);
        ConfigStores.setFactoryForTesting(name ->
                stores.computeIfAbsent(name, ConfigStores.InMemoryConfigStore::new));
        DeleteMenuDefaults.registerAll();
        LegacyConfigPolicies.registerAll();
    }

    @After
    public void tearDown() {
        ConfigStores.resetForTesting();
    }

    @Test
    public void allSixteenBitmaskCombinationsMapToExactFourDeleteMenuChecks() {
        assertEquals(0, DeleteMenuDefaults.getBitmask());
        assertArrayEquals(new boolean[]{false, false, false, false}, DeleteMenuDefaults.getDeleteMenuChecks());

        for (int mask = 0; mask < 16; mask++) {
            boolean expectBan = (mask & 8) != 0;
            boolean expectReport = (mask & 4) != 0;
            boolean expectDeleteAll = (mask & 2) != 0;
            boolean expectCommonGroups = (mask & 1) != 0;

            DeleteMenuDefaults.setBitmask(mask);
            assertEquals(expectBan, DeleteMenuDefaults.isBanUsersEnabled());
            assertEquals(expectReport, DeleteMenuDefaults.isReportSpamEnabled());
            assertEquals(expectDeleteAll, DeleteMenuDefaults.isDeleteAllEnabled());
            assertEquals(expectCommonGroups, DeleteMenuDefaults.isDoActionsInCommonGroupsEnabled());
            assertArrayEquals(
                    new boolean[]{expectBan, expectReport, expectDeleteAll, expectCommonGroups},
                    DeleteMenuDefaults.getDeleteMenuChecks()
            );

            // Reconstruct bit-by-bit from clean 0 using individual setters.
            DeleteMenuDefaults.setBitmask(0);
            DeleteMenuDefaults.setBanUsersEnabled(expectBan);
            DeleteMenuDefaults.setReportSpamEnabled(expectReport);
            DeleteMenuDefaults.setDeleteAllEnabled(expectDeleteAll);
            DeleteMenuDefaults.setDoActionsInCommonGroupsEnabled(expectCommonGroups);
            assertEquals(mask, DeleteMenuDefaults.getBitmask());
            assertEquals(Integer.valueOf(mask), mainStore.getAll().get("DefaultDeleteMenu"));
            assertEquals("Only DefaultDeleteMenu must be persisted, never 4 separate keys",
                    1, mainStore.getAll().size());
        }
    }

    @Test
    public void bitUpdatesAndTogglesPreserveUnknownHighBits() {
        int[] highBitPatterns = new int[]{0x50, 0x12340, 0x80000000, -16};
        for (int highBits : highBitPatterns) {
            DeleteMenuDefaults.setBitmask(highBits);
            assertArrayEquals(new boolean[]{false, false, false, false}, DeleteMenuDefaults.getDeleteMenuChecks());

            assertTrue(DeleteMenuDefaults.toggleFlag(DeleteMenuDefaults.MASK_BAN_USERS));
            assertEquals(highBits | 8, DeleteMenuDefaults.getBitmask());

            assertTrue(DeleteMenuDefaults.toggleFlag(DeleteMenuDefaults.MASK_DO_ACTIONS_IN_COMMON_GROUPS));
            assertEquals(highBits | 9, DeleteMenuDefaults.getBitmask());

            DeleteMenuDefaults.setReportSpamEnabled(true);
            DeleteMenuDefaults.setDeleteAllEnabled(true);
            assertEquals(highBits | 0x0F, DeleteMenuDefaults.getBitmask());

            assertFalse(DeleteMenuDefaults.toggleFlag(DeleteMenuDefaults.MASK_BAN_USERS));
            DeleteMenuDefaults.setReportSpamEnabled(false);
            DeleteMenuDefaults.setDeleteAllEnabled(false);
            DeleteMenuDefaults.setDoActionsInCommonGroupsEnabled(false);
            assertEquals("Unknown high bits must survive toggling all 4 known flags",
                    highBits, DeleteMenuDefaults.getBitmask());
        }
    }

    @Test
    public void backupRoundTripUsesOnlyDefaultDeleteMenuAndRejectsPseudoBitViewKeys() {
        DeleteMenuDefaults.setBitmask(0x50 | 0b1010);

        String exported = SettingsBackupCodec.exportSettingsToJson(
                store -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(store) ? mainStore.getAll() : Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                false,
                0,
                false
        );
        JsonObject root = JsonParser.parseString(exported).getAsJsonObject();
        JsonObject neko = root.getAsJsonObject(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertEquals(0x50 | 0b1010, neko.get("DefaultDeleteMenu").getAsInt());

        // Inject pseudo bit-view keys to verify ConfigRegistry-only decode ignores them.
        neko.addProperty("DeleteBanUsers", true);
        neko.addProperty("DeleteReportSpam", true);
        neko.addProperty("DeleteAll", true);
        neko.addProperty("DoActionsInCommonGroups", true);

        Map<String, Object> decoded = SettingsBackupCodec.decodeImport(
                root,
                Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                "PushServiceType"
        ).get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertNotNull(decoded);
        assertEquals(1, decoded.size());
        assertEquals(Integer.valueOf(0x50 | 0b1010), decoded.get("DefaultDeleteMenu"));
    }
}
