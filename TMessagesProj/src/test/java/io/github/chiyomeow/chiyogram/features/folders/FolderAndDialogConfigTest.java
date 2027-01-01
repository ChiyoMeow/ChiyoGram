package io.github.chiyomeow.chiyogram.features.folders;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonParser;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.ui.Components.FilterTabsView;

import java.util.Collections;
import java.util.Map;

import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.settings.backup.LegacyConfigPolicies;
import io.github.chiyomeow.chiyogram.settings.backup.SettingsBackupCodec;

/**
 * Pure-JVM tests for migrated {@link FolderIconHelper} and tri-state {@link DialogConfig}.
 */
public class FolderAndDialogConfigTest {

    private ConfigStores.InMemoryConfigStore mainStore;

    @Before
    public void setUp() {
        mainStore = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAIN);
        ConfigStores.setFactoryForTesting(name -> mainStore);
        ConfigRegistry.clearForTesting();
        DialogConfig.registerAll();
        LegacyConfigPolicies.registerAll();
    }

    @After
    public void tearDown() {
        ConfigStores.resetForTesting();
    }

    @Test
    public void dialogConfigPreservesTriStateSemanticsAbsentTrueFalse() {
        long forumId = -1001234567890L;

        // State 1: absent -> inherit default
        assertFalse(DialogConfig.hasCustomForumTabsConfig(forumId));
        assertNull(DialogConfig.getCustomForumTabsOverride(forumId));
        assertFalse(DialogConfig.isCustomForumTabsEnable(forumId));

        // State 2: explicitly true -> force tabs
        DialogConfig.setCustomForumTabsEnable(forumId, true);
        assertTrue(DialogConfig.hasCustomForumTabsConfig(forumId));
        assertEquals(Boolean.TRUE, DialogConfig.getCustomForumTabsOverride(forumId));
        assertTrue(DialogConfig.isCustomForumTabsEnable(forumId));

        // State 3: explicitly false -> force list (distinct from absent!)
        DialogConfig.setCustomForumTabsEnable(forumId, false);
        assertTrue(DialogConfig.hasCustomForumTabsConfig(forumId));
        assertEquals(Boolean.FALSE, DialogConfig.getCustomForumTabsOverride(forumId));
        assertFalse(DialogConfig.isCustomForumTabsEnable(forumId));

        // Back to absent -> inherit default again
        DialogConfig.removeCustomForumTabsConfig(forumId);
        assertFalse(DialogConfig.hasCustomForumTabsConfig(forumId));
        assertNull(DialogConfig.getCustomForumTabsOverride(forumId));
    }

    @Test
    public void dialogConfigKeyValidationRejectsMalformedKeys() {
        assertTrue(DialogConfig.isCustomForumTabsKey("customForumTabs_-100123"));
        assertTrue(DialogConfig.isCustomForumTabsKey("customForumTabs_42"));
        assertFalse(DialogConfig.isCustomForumTabsKey("customForumTabs_"));
        assertFalse(DialogConfig.isCustomForumTabsKey("customForumTabs_-"));
        assertFalse(DialogConfig.isCustomForumTabsKey("customForumTabs_+42"));
        assertFalse(DialogConfig.isCustomForumTabsKey("customForumTabs_abc"));
        assertFalse(DialogConfig.isCustomForumTabsKey("other_123"));
    }

    @Test
    public void dialogConfigRoundTripsThroughSettingsBackupCodecAndRejectsWrongTypes() {
        String backupJson = "{\"nkmrcfg\":{"
                + "\"customForumTabs_-100555\":false,"
                + "\"customForumTabs_-100777\":true,"
                + "\"customForumTabs_-100888\":\"true\","
                + "\"customForumTabs_bad\":true"
                + "}}";

        Map<String, Map<String, Object>> decoded = SettingsBackupCodec.decodeImport(
                JsonParser.parseString(backupJson).getAsJsonObject(),
                Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                "PushServiceType"
        );
        Map<String, Object> restored = decoded.get(ConfigStores.STORE_MAIN);
        assertEquals(Boolean.FALSE, restored.get("customForumTabs_-100555"));
        assertEquals(Boolean.TRUE, restored.get("customForumTabs_-100777"));
        assertFalse(restored.containsKey("customForumTabs_-100888"));
        assertFalse(restored.containsKey("customForumTabs_bad"));
    }

    @Test
    public void folderIconHelperResolvesIconsFlagsAndLayoutModes() {
        assertEquals(R.drawable.filter_cat, FolderIconHelper.getTabIcon("\uD83D\uDC31"));
        assertEquals(R.drawable.filter_custom, FolderIconHelper.getTabIcon("unknown-emoji"));
        assertEquals(R.drawable.filter_custom, FolderIconHelper.getTabIcon(null));

        assertEquals("\u2705", FolderIconHelper.getDefaultEmoticonForFlags(
                MessagesController.DIALOG_FILTER_FLAG_ALL_CHATS | MessagesController.DIALOG_FILTER_FLAG_EXCLUDE_READ));
        assertEquals("\uD83D\uDD14", FolderIconHelper.getDefaultEmoticonForFlags(
                MessagesController.DIALOG_FILTER_FLAG_ALL_CHATS | MessagesController.DIALOG_FILTER_FLAG_EXCLUDE_MUTED));
        assertEquals("\uD83D\uDC65", FolderIconHelper.getDefaultEmoticonForFlags(
                MessagesController.DIALOG_FILTER_FLAG_GROUPS));
        assertEquals("\uD83E\uDD16", FolderIconHelper.getDefaultEmoticonForFlags(
                MessagesController.DIALOG_FILTER_FLAG_BOTS));
        assertEquals("\uD83D\uDCE2", FolderIconHelper.getDefaultEmoticonForFlags(
                MessagesController.DIALOG_FILTER_FLAG_CHANNELS));

        assertEquals(0, FolderIconHelper.getPaddingDp(FolderIconHelper.TAB_TITLE_TEXT));
        assertEquals(0, FolderIconHelper.getPaddingDp(FolderIconHelper.TAB_TITLE_ICON));
        assertEquals(3, FolderIconHelper.getPaddingDp(FolderIconHelper.TAB_TITLE_MIX));
        assertEquals(16f, FolderIconHelper.getTabPadding(FolderIconHelper.TAB_TITLE_ICON), 0.001f);
        assertEquals(FilterTabsView.TAB_PADDING_WIDTH, FolderIconHelper.getTabPadding(FolderIconHelper.TAB_TITLE_MIX), 0.001f);
        assertEquals(FilterTabsView.TAB_INTERNAL_PADDING / 2f,
                FolderIconHelper.getTabInternalPadding(FolderIconHelper.TAB_TITLE_ICON), 0.001f);
        assertEquals(FilterTabsView.TAB_INTERNAL_PADDING,
                FolderIconHelper.getTabInternalPadding(FolderIconHelper.TAB_TITLE_TEXT), 0.001f);
    }
}
