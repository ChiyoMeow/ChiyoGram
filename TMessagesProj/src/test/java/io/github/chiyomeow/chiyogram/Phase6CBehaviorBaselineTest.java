package io.github.chiyomeow.chiyogram;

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

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.features.general.GeneralConfig;
import io.github.chiyomeow.chiyogram.features.media.MediaConfig;
import io.github.chiyomeow.chiyogram.features.privacy.passcode.PasscodeConfig;
import io.github.chiyomeow.chiyogram.features.privacy.passcode.PasscodeManager;
import io.github.chiyomeow.chiyogram.settings.backup.LegacyConfigPolicies;
import io.github.chiyomeow.chiyogram.settings.backup.RetiredBackupKeyMigrations;
import io.github.chiyomeow.chiyogram.settings.backup.SettingsBackupCodec;
import io.github.chiyomeow.chiyogram.settings.screens.AboutSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.AppearanceSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.BottomBarSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.ChatSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.ChiyoSettingsRegistry;
import io.github.chiyomeow.chiyogram.settings.screens.EmojiSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.ExperimentalSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.GeneralSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.TranslatorSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.filters.RegexFiltersSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.history.AyuSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.history.SpySettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.privacy.GhostModeSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.privacy.PasscodeSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.privacy.SaveExclusionsSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.search.SettingsSearchIndex;

/**
 * Step 6C.0 versioned compatibility baseline freezing:
 * <ul>
 *   <li>All 14 ChiyoGram settings screens, their exact 261 unique search GUIDs, public deep-link
 *       aliases, and Passcode privacy isolation.</li>
 *   <li>The 12 legacy-only {@code nkmrcfg} keys' physical names and retired-key conversions prior
 *       to removing {@code NekoConfig.getConfigTypes()} / {@code NaConfig.getConfigTypes()}.</li>
 *   <li>Backup and maintenance-store isolation invariants across reset and import/export.</li>
 * </ul>
 */
public class Phase6CBehaviorBaselineTest {

    private static final List<String> EXPECTED_SCREENS = Arrays.asList(
            GeneralSettingsActivity.SCREEN_KEY,
            ExperimentalSettingsActivity.SCREEN_KEY,
            AppearanceSettingsActivity.SCREEN_KEY,
            BottomBarSettingsActivity.SCREEN_KEY,
            ChatSettingsActivity.SCREEN_KEY,
            TranslatorSettingsActivity.SCREEN_KEY,
            AboutSettingsActivity.SCREEN_KEY,
            EmojiSettingsActivity.SCREEN_KEY,
            RegexFiltersSettingsActivity.SCREEN_KEY,
            GhostModeSettingsActivity.SCREEN_KEY,
            SaveExclusionsSettingsActivity.SCREEN_KEY,
            AyuSettingsActivity.SCREEN_KEY,
            SpySettingsActivity.SCREEN_KEY,
            PasscodeSettingsActivity.SCREEN_KEY
    );

    private ConfigStores.InMemoryConfigStore mainStore;
    private ConfigStores.InMemoryConfigStore maintenanceStore;
    private ConfigStores.InMemoryConfigStore passcodeStore;

    @Before
    public void setUp() {
        mainStore = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAIN);
        maintenanceStore = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAINTENANCE);
        passcodeStore = new ConfigStores.InMemoryConfigStore(PasscodeConfig.STORE_PASSCODE);
        ConfigStores.setFactoryForTesting(name -> {
            if (ConfigStores.STORE_MAINTENANCE.equals(name)) {
                return maintenanceStore;
            }
            if (PasscodeConfig.STORE_PASSCODE.equals(name)) {
                return passcodeStore;
            }
            if (ConfigStores.STORE_MAIN.equals(name)) {
                return mainStore;
            }
            return new ConfigStores.InMemoryConfigStore(name);
        });
        SettingsSearchIndex.clearForTesting();
        ChiyoSettingsRegistry.registerAll();
        LegacyConfigPolicies.registerAll();
    }

    @After
    public void tearDown() {
        SettingsSearchIndex.clearForTesting();
        ConfigStores.resetForTesting();
    }

    @Test
    public void settingsRegistryFreezesAll14Screens261UniqueGuidsAndPublicAliases() {
        List<SettingsSearchIndex.ScreenDescriptor> screens = SettingsSearchIndex.getAllScreens();
        assertEquals("Expected exact 14 registered settings screens", 14, screens.size());

        Set<String> registeredKeys = new HashSet<>();
        Set<Integer> uniqueGuids = new HashSet<>();
        int totalRows = 0;
        for (SettingsSearchIndex.ScreenDescriptor screen : screens) {
            assertTrue("Duplicate screenKey: " + screen.screenKey, registeredKeys.add(screen.screenKey));
            for (SettingsSearchIndex.RowDescriptor row : screen.rows) {
                totalRows++;
                int guid = screen.computeSearchGuid(row);
                assertTrue("Duplicate search GUID: " + guid + " on " + screen.screenKey + "/" + row.rowKey,
                        uniqueGuids.add(guid));
            }
        }
        assertEquals("Expected all 14 baseline screen keys", new HashSet<>(EXPECTED_SCREENS), registeredKeys);
        assertEquals("Expected exact 261 baseline rows", 261, totalRows);
        assertEquals("All 261 rows must map to 261 distinct GUIDs", 261, uniqueGuids.size());

        // Public deep-link alias stability
        assertEquals(GeneralSettingsActivity.SCREEN_KEY, SettingsSearchIndex.findByAlias("general").screenKey);
        assertEquals(GeneralSettingsActivity.SCREEN_KEY, SettingsSearchIndex.findByAlias("g").screenKey);
        assertEquals(AppearanceSettingsActivity.SCREEN_KEY, SettingsSearchIndex.findByAlias("appearance").screenKey);
        assertEquals(ChatSettingsActivity.SCREEN_KEY, SettingsSearchIndex.findByAlias("chats").screenKey);
        assertEquals(ChatSettingsActivity.SCREEN_KEY, SettingsSearchIndex.findByAlias("c").screenKey);
        assertEquals(TranslatorSettingsActivity.SCREEN_KEY, SettingsSearchIndex.findByAlias("translator").screenKey);
        assertEquals(TranslatorSettingsActivity.SCREEN_KEY, SettingsSearchIndex.findByAlias("translate").screenKey);
        assertEquals(TranslatorSettingsActivity.SCREEN_KEY, SettingsSearchIndex.findByAlias("t").screenKey);
        assertEquals(ExperimentalSettingsActivity.SCREEN_KEY, SettingsSearchIndex.findByAlias("experimental").screenKey);
        assertEquals(ExperimentalSettingsActivity.SCREEN_KEY, SettingsSearchIndex.findByAlias("e").screenKey);
        assertEquals(AyuSettingsActivity.SCREEN_KEY, SettingsSearchIndex.findByAlias("ayu").screenKey);
        assertEquals(SpySettingsActivity.SCREEN_KEY, SettingsSearchIndex.findByAlias("spy").screenKey);
        assertEquals(AboutSettingsActivity.SCREEN_KEY, SettingsSearchIndex.findByAlias("about").screenKey);
        assertNull("Passcode settings must NEVER expose a public deep-link alias",
                SettingsSearchIndex.findByAlias("passcode"));
    }

    @Test
    public void retiredBackupKeysConvertWithoutCreatingDuplicateState() {
        assertTrue(RetiredBackupKeyMigrations.isRetiredNekoKey(MediaConfig.KEY_LEGACY_REAR_VIDEO_MESSAGES));
        assertTrue(RetiredBackupKeyMigrations.isRetiredNekoKey(GeneralConfig.KEY_LEGACY_SHOW_ID_AND_DC));

        Map<String, Object> decoded = new LinkedHashMap<>();
        Map<String, Object> retired = new LinkedHashMap<>();
        retired.put(MediaConfig.KEY_LEGACY_REAR_VIDEO_MESSAGES, Boolean.TRUE);
        retired.put(GeneralConfig.KEY_LEGACY_SHOW_ID_AND_DC, Boolean.FALSE);

        RetiredBackupKeyMigrations.applyToDecodedNeko(decoded, retired);
        assertEquals(MediaConfig.CAMERA_VIDEO_REAR, decoded.get(MediaConfig.KEY_CAMERA_IN_VIDEO_MESSAGES));
        assertEquals(GeneralConfig.ID_TYPE_HIDDEN, decoded.get(GeneralConfig.KEY_ID_DC_TYPE));
        assertFalse(decoded.containsKey(MediaConfig.KEY_LEGACY_REAR_VIDEO_MESSAGES));
        assertFalse(decoded.containsKey(GeneralConfig.KEY_LEGACY_SHOW_ID_AND_DC));
    }

    @Test
    public void maintenanceAndPasscodeStoresRemainExcludedFromBackupExportAndImport() {
        Map<String, Object> maint = new LinkedHashMap<>();
        maint.put("PendingAttachmentQuarantines", "[{\"q\":\"/tmp/.q\",\"p\":\"/tmp\"}]");

        Map<String, Object> pass = new LinkedHashMap<>();
        pass.put("hideSettings", true);

        String exported = SettingsBackupCodec.exportSettingsToJson(
                store -> {
                    if (ConfigStores.STORE_MAINTENANCE.equals(store)) return maint;
                    if (PasscodeConfig.STORE_PASSCODE.equals(store)) return pass;
                    return Collections.emptyMap();
                },
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                false,
                0,
                true
        );
        JsonObject root = JsonParser.parseString(exported).getAsJsonObject();
        assertFalse(root.has(ConfigStores.STORE_MAINTENANCE));
        assertFalse(root.has(PasscodeConfig.STORE_PASSCODE));

        JsonObject injected = new JsonObject();
        JsonObject maintObj = new JsonObject();
        maintObj.addProperty("PendingAttachmentQuarantines", "evil");
        injected.add(ConfigStores.STORE_MAINTENANCE, maintObj);
        SettingsBackupCodec.ImportPlan plan = SettingsBackupCodec.planImport(
                injected,
                Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                "PushServiceType",
                store -> Collections.emptyMap()
        );
        assertFalse(plan.decodedByStore.containsKey(ConfigStores.STORE_MAINTENANCE));

        // Hidden passcode settings link lookup remains strictly read-only.
        assertFalse(PasscodeManager.matchesSettingsKey("general"));
        assertTrue(passcodeStore.getAll().isEmpty());
        assertNotNull(SettingsSearchIndex.findByKey(PasscodeSettingsActivity.SCREEN_KEY));
    }
}
