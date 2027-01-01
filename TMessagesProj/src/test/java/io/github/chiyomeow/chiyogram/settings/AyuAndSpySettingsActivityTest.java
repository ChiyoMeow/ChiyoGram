package io.github.chiyomeow.chiyogram.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.features.appearance.peer.LocalPeerAppearanceConfig;
import io.github.chiyomeow.chiyogram.features.history.HistoryConfig;
import io.github.chiyomeow.chiyogram.features.privacy.SpyPrivacyConfig;
import io.github.chiyomeow.chiyogram.features.privacy.exclusions.SaveDeletedConfig;
import io.github.chiyomeow.chiyogram.features.privacy.ghostmode.GhostConfig;
import io.github.chiyomeow.chiyogram.settings.screens.ChiyoSettingsRegistry;
import io.github.chiyomeow.chiyogram.settings.screens.history.AyuSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.history.SpySettingsActivity;
import io.github.chiyomeow.chiyogram.settings.search.SettingsSearchIndex;
import io.github.chiyomeow.chiyogram.settings.search.SettingsSearchResult;

/**
 * Step 6A.7 regression tests verifying AyuMoments ({@code 17000}) and Spy ({@code 18000})
 * settings search metadata, deep-link alias routing, GUID uniqueness, conditional visibility,
 * and HistoryConfig attachment validation invariants.
 */
public class AyuAndSpySettingsActivityTest {

    private ConfigStores.InMemoryConfigStore mainStore;

    @Before
    public void setUp() {
        mainStore = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAIN);
        ConfigStores.setFactoryForTesting(name -> mainStore);
        SettingsSearchIndex.clearForTesting();
        ChiyoSettingsRegistry.registerAll();
    }

    @After
    public void tearDown() {
        SettingsSearchIndex.clearForTesting();
        ConfigStores.resetForTesting();
    }

    @Test
    public void ayuDescriptorPreservesGuid17000AliasesAndRowKeys() {
        SettingsSearchIndex.ScreenDescriptor ayu = SettingsSearchIndex.findByAlias("ayu");
        SettingsSearchIndex.ScreenDescriptor ayuAlias = SettingsSearchIndex.findByAlias("ayumoments");
        assertNotNull(ayu);
        assertSame(ayu, ayuAlias);
        assertEquals(AyuSettingsActivity.BASE_GUID, ayu.baseGuid);
        assertEquals(17000, ayu.baseGuid);
        assertEquals("AyuMoments", ayu.resolveTitle(id -> "res_" + id));

        assertEquals(17001, ayu.computeSearchGuid(ayu.findRowByKey(AyuSettingsActivity.ROW_GHOST_MODE)));
        assertEquals(17002, ayu.computeSearchGuid(ayu.findRowByKey(AyuSettingsActivity.ROW_REGEX_FILTERS)));
        assertEquals(17003, ayu.computeSearchGuid(ayu.findRowByKey(AyuSettingsActivity.ROW_SPY_SETTINGS)));
        assertEquals(17007, ayu.computeSearchGuid(ayu.findRowByKey(HistoryConfig.KEY_TRANSLUCENT_DELETED_MESSAGES)));
        assertEquals(17008, ayu.computeSearchGuid(ayu.findRowByKey(AyuSettingsActivity.ROW_DELETED_MARK)));
        assertEquals(17009, ayu.computeSearchGuid(ayu.findRowByKey(AyuSettingsActivity.ROW_DELETED_MARK_COLOR)));
        assertEquals(17011, ayu.computeSearchGuid(ayu.findRowByKey(LocalPeerAppearanceConfig.KEY_LOCAL_PREMIUM)));
        assertEquals(17012, ayu.computeSearchGuid(ayu.findRowByKey(HistoryConfig.KEY_DISABLE_ADS)));
        assertEquals(17013, ayu.computeSearchGuid(ayu.findRowByKey(GhostConfig.KEY_SHOW_GHOST_MODE_STATUS)));
    }

    @Test
    public void spyDescriptorPreservesGuid18000AliasRowsAndConditionalVisibility() {
        SettingsSearchIndex.ScreenDescriptor spy = SettingsSearchIndex.findByAlias("spy");
        assertNotNull(spy);
        assertEquals(SpySettingsActivity.BASE_GUID, spy.baseGuid);
        assertEquals(18000, spy.baseGuid);

        assertEquals(18001, spy.computeSearchGuid(spy.findRowByKey(SpyPrivacyConfig.KEY_SAVE_LOCAL_LAST_SEEN)));
        assertEquals(18004, spy.computeSearchGuid(spy.findRowByKey(SpyPrivacyConfig.KEY_SAVE_READ_RECEIPTS)));
        assertEquals(18006, spy.computeSearchGuid(spy.findRowByKey(SaveDeletedConfig.KEY_ENABLE_SAVE_DELETED_MESSAGES)));
        assertEquals(18007, spy.computeSearchGuid(spy.findRowByKey(HistoryConfig.KEY_ENABLE_SAVE_EDITS_HISTORY)));
        assertEquals(18008, spy.computeSearchGuid(spy.findRowByKey(SpySettingsActivity.ROW_SAVE_EXCLUSIONS)));
        assertEquals(18012, spy.computeSearchGuid(spy.findRowByKey(HistoryConfig.KEY_MESSAGE_SAVING_SAVE_MEDIA)));
        assertEquals(18013, spy.computeSearchGuid(spy.findRowByKey(HistoryConfig.KEY_AYU_ATTACHMENTS_SUBFOLDER)));
        assertEquals(18015, spy.computeSearchGuid(spy.findRowByKey(HistoryConfig.KEY_AYU_ATTACHMENTS_MAX_SIZE_MB)));
        assertEquals(18017, spy.computeSearchGuid(spy.findRowByKey(SpySettingsActivity.ROW_EXPORT_DB)));
        assertEquals(18018, spy.computeSearchGuid(spy.findRowByKey(SpySettingsActivity.ROW_IMPORT_DB)));
        assertEquals(18024, spy.computeSearchGuid(spy.findRowByKey(SpySettingsActivity.ROW_CLEAR_DB)));

        SettingsSearchIndex.RowDescriptor botChatRow = spy.findRowByKey(SaveDeletedConfig.KEY_SAVE_DELETED_MESSAGE_FOR_BOT);
        assertNotNull(botChatRow);
        assertEquals(SaveDeletedConfig.KEY_SAVE_DELETED_MESSAGE_FOR_BOT_USER, botChatRow.fallbackRowKey);

        SaveDeletedConfig.SAVE_DELETED_MESSAGE_FOR_BOT_USER.set(false);
        assertFalse(botChatRow.isVisible());

        SaveDeletedConfig.SAVE_DELETED_MESSAGE_FOR_BOT_USER.set(true);
        assertTrue(botChatRow.isVisible());
    }

    @Test
    public void allRegisteredSettingsSearchResultsHaveUniqueGuidsAndIncludeAyuAndSpy() {
        SaveDeletedConfig.SAVE_DELETED_MESSAGE_FOR_BOT_USER.set(true);
        ArrayList<SettingsSearchResult> results = SettingsSearchIndex.buildSearchResults(
                "ChiyoSettings",
                id -> "str_" + id,
                fragment -> {
                },
                Runnable::run
        );
        Set<Integer> seenGuids = new HashSet<>();
        boolean foundAyu = false;
        boolean foundSpy = false;
        for (SettingsSearchResult result : results) {
            assertTrue("Duplicate search GUID: " + result.guid, seenGuids.add(result.guid));
            if (result.guid == 17007) {
                foundAyu = true;
                assertEquals("AyuMoments", result.path2);
            }
            if (result.guid == 18024) {
                foundSpy = true;
            }
        }
        assertTrue("Expected AyuMoments search entry 17007", foundAyu);
        assertTrue("Expected Spy search entry 18024", foundSpy);
    }

    @Test
    public void historyAttachmentsConfigRejectsTraversalAndNegativeLimits() {
        assertFalse(HistoryConfig.isValidAttachmentsSubfolder(""));
        assertFalse(HistoryConfig.isValidAttachmentsSubfolder("   "));
        assertFalse(HistoryConfig.isValidAttachmentsSubfolder("."));
        assertFalse(HistoryConfig.isValidAttachmentsSubfolder(".."));
        assertFalse(HistoryConfig.isValidAttachmentsSubfolder("sub/dir"));
        assertFalse(HistoryConfig.isValidAttachmentsSubfolder("sub\\dir"));
        assertTrue(HistoryConfig.isValidAttachmentsSubfolder("Saved Attachments"));
        assertEquals(HistoryConfig.DEFAULT_ATTACHMENTS_SUBFOLDER, HistoryConfig.sanitizeAttachmentsSubfolder("../escape"));

        assertFalse(HistoryConfig.AYU_ATTACHMENTS_MAX_SIZE_MB.isValidValue(-1));
        assertTrue(HistoryConfig.AYU_ATTACHMENTS_MAX_SIZE_MB.isValidValue(0));
        assertTrue(HistoryConfig.AYU_ATTACHMENTS_MAX_SIZE_MB.isValidValue(5120));
    }
}
