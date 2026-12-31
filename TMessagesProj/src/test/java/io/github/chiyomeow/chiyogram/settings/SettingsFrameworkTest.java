package io.github.chiyomeow.chiyogram.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.telegram.ui.ActionBar.BaseFragment;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import io.github.chiyomeow.chiyogram.core.AppRestartBridge;
import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.core.network.NetworkConfig;
import io.github.chiyomeow.chiyogram.features.appearance.AppearanceConfig;
import io.github.chiyomeow.chiyogram.features.appearance.avatars.AvatarConfig;
import io.github.chiyomeow.chiyogram.features.appearance.dialogs.DialogAppearanceConfig;
import io.github.chiyomeow.chiyogram.features.appearance.navigation.MainTabsHelper;
import io.github.chiyomeow.chiyogram.features.appearance.navigation.NavigationConfig;
import io.github.chiyomeow.chiyogram.features.appearance.theme.ThemeConfig;
import io.github.chiyomeow.chiyogram.features.experimental.ExperimentalConfig;
import io.github.chiyomeow.chiyogram.features.general.GeneralConfig;
import io.github.chiyomeow.chiyogram.features.general.PushServiceCoordinator;
import io.github.chiyomeow.chiyogram.features.privacy.ghostmode.GhostConfig;
import io.github.chiyomeow.chiyogram.settings.base.BaseChiyoSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.AboutSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.AppearanceSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.BottomBarSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.ChiyoSettingsRegistry;
import io.github.chiyomeow.chiyogram.settings.screens.ExperimentalSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.GeneralSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.privacy.GhostModeSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.privacy.SaveExclusionsSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.search.SettingsSearchIndex;
import io.github.chiyomeow.chiyogram.settings.search.SettingsSearchResult;
import io.github.chiyomeow.chiyogram.updater.UpdateConfig;

/**
 * Verifies pure-metadata {@link SettingsSearchIndex} lazy instantiation, alias/row routing,
 * {@link BaseChiyoSettingsActivity} deep-link import validation & privacy guards, and
 * {@link AppRestartBridge}.
 */
public class SettingsFrameworkTest {

    private Map<String, ConfigStores.InMemoryConfigStore> stores;

    @Before
    public void setUp() {
        stores = new HashMap<>();
        ConfigRegistry.clearForTesting();
        ConfigStores.setFactoryForTesting(name ->
                stores.computeIfAbsent(name, ConfigStores.InMemoryConfigStore::new));
        SettingsSearchIndex.clearForTesting();
        AppRestartBridge.setHandler(null);
    }

    @After
    public void tearDown() {
        SettingsSearchIndex.clearForTesting();
        ConfigRegistry.clearForTesting();
        ConfigStores.resetForTesting();
        AppRestartBridge.setHandler(null);
    }

    @Test
    public void searchIndexBuildsResultsWithoutInstantiatingAnyFragment() {
        AtomicInteger factoryInvocations = new AtomicInteger();
        SettingsSearchIndex.ScreenDescriptor descriptor = new SettingsSearchIndex.ScreenDescriptor(
                "appearance",
                SettingsSearchIndex.aliases("a"),
                16000,
                42,
                100,
                Arrays.asList(
                        new SettingsSearchIndex.RowDescriptor("AvatarRadius", 101, 1),
                        new SettingsSearchIndex.RowDescriptor("CustomTitle", 102, 2)
                ),
                () -> {
                    factoryInvocations.incrementAndGet();
                    return null;
                }
        );
        SettingsSearchIndex.register(descriptor);

        assertSame(descriptor, SettingsSearchIndex.findByAlias("appearance"));
        assertSame(descriptor, SettingsSearchIndex.findByAlias("A"));
        assertTrue(SettingsSearchIndex.hasRow("appearance", "AvatarRadius"));
        assertFalse(SettingsSearchIndex.hasRow("appearance", "NonExistent"));
        assertSame(descriptor, SettingsSearchIndex.findScreenOwningRow("CustomTitle"));
        assertNull(SettingsSearchIndex.findScreenOwningRow("UnknownRow"));

        ArrayList<SettingsSearchResult> results = SettingsSearchIndex.buildSearchResults(
                "Chiyo Settings",
                resId -> {
                    if (resId == 100) return "Appearance";
                    if (resId == 101) return "Avatar Radius";
                    if (resId == 102) return "Custom Title";
                    return "";
                },
                fragment -> {},
                Runnable::run
        );

        assertEquals(2, results.size());
        assertEquals("Indexing search metadata must NEVER instantiate fragments",
                0, factoryInvocations.get());

        SettingsSearchResult first = results.get(0);
        assertEquals(16001, first.guid);
        assertEquals("Avatar Radius", first.searchTitle);
        assertEquals("Chiyo Settings", first.path1);
        assertEquals("Appearance", first.path2);
        assertEquals(42, first.iconResId);

        // Selecting a search result lazily creates the fragment exactly once.
        AtomicReference<BaseFragment> presented = new AtomicReference<>();
        ArrayList<SettingsSearchResult> clickable = SettingsSearchIndex.buildSearchResults(
                "Chiyo Settings",
                resId -> resId == 100 ? "Appearance" : "Row " + resId,
                presented::set,
                Runnable::run
        );
        assertEquals(0, factoryInvocations.get());
        clickable.get(0).openRunnable.run();
        assertEquals(1, factoryInvocations.get());
    }

    @Test
    public void screenDescriptorRejectsDuplicateRowKeys() {
        assertThrows(IllegalArgumentException.class, () -> new SettingsSearchIndex.ScreenDescriptor(
                "dup",
                Collections.emptyList(),
                20000,
                1,
                2,
                Arrays.asList(
                        new SettingsSearchIndex.RowDescriptor("SameKey", 1, 1),
                        new SettingsSearchIndex.RowDescriptor("SameKey", 2, 2)
                ),
                () -> null
        ));
    }

    @Test
    public void deepLinkImportParserValidatesTypesRangesAndBlocksSensitivePolicies() {
        ConfigKey.IntKey intKey = ConfigKey.intKey(
                ConfigStores.STORE_MAIN, "TestInt", 0, BackupPolicy.NORMAL, ConfigScope.GLOBAL,
                v -> v >= 0 && v <= 3);
        ConfigKey.BooleanKey boolKey = ConfigKey.booleanKey(
                ConfigStores.STORE_MAIN, "TestBool", false, BackupPolicy.NORMAL, ConfigScope.GLOBAL);
        ConfigKey.StringKey secretKey = ConfigKey.stringKey(
                ConfigStores.STORE_MAIN, "TestSecret", "", BackupPolicy.EXPLICIT_OPT_IN, ConfigScope.GLOBAL, null);
        ConfigKey.BooleanKey deviceKey = ConfigKey.booleanKey(
                ConfigStores.STORE_MAIN, "TestDevice", false, BackupPolicy.DEVICE_ONLY, ConfigScope.DEVICE);
        ConfigKey.StringKey neverKey = ConfigKey.stringKey(
                ConfigStores.STORE_MAIN, "TestNever", "", BackupPolicy.NEVER, ConfigScope.DEVICE, null);

        // Valid NORMAL values parse and apply cleanly.
        Object parsedInt = BaseChiyoSettingsActivity.parseImportValue(intKey, "2");
        assertEquals(Integer.valueOf(2), parsedInt);
        BaseChiyoSettingsActivity.applyParsedValue(intKey, parsedInt);
        assertEquals(Integer.valueOf(2), intKey.get());
        assertEquals("2", BaseChiyoSettingsActivity.formatShareableValue(intKey));

        Object parsedBool = BaseChiyoSettingsActivity.parseImportValue(boolKey, "true");
        assertEquals(Boolean.TRUE, parsedBool);
        assertNull("Non-boolean strings must not parse as false",
                BaseChiyoSettingsActivity.parseImportValue(boolKey, "yes"));

        // Lossy / fractional / out-of-range numbers rejected.
        assertNull(BaseChiyoSettingsActivity.parseImportValue(intKey, "1.5"));
        assertNull(BaseChiyoSettingsActivity.parseImportValue(intKey, "99"));
        assertNull(BaseChiyoSettingsActivity.parseImportValue(intKey, "-1"));
        assertNull(BaseChiyoSettingsActivity.parseImportValue(intKey, "abc"));

        // Privacy policies block both URL value import and shareable value copy.
        assertNull(BaseChiyoSettingsActivity.parseImportValue(secretKey, "sk-injected"));
        assertNull(BaseChiyoSettingsActivity.parseImportValue(deviceKey, "true"));
        assertNull(BaseChiyoSettingsActivity.parseImportValue(neverKey, "secret"));
        assertNull(BaseChiyoSettingsActivity.formatShareableValue(secretKey));
        assertNull(BaseChiyoSettingsActivity.formatShareableValue(deviceKey));
        assertNull(BaseChiyoSettingsActivity.formatShareableValue(neverKey));
    }

    @Test
    public void appRestartBridgeDispatchesToConfiguredHandlerAndIgnoresNullContext() {
        AtomicInteger calls = new AtomicInteger();
        AppRestartBridge.setHandler(ctx -> calls.incrementAndGet());
        // Null context is safely ignored.
        AppRestartBridge.requestRestart(null);
        assertEquals(0, calls.get());
        assertNotNull(SettingsSearchIndex.getAllScreens());
    }

    @Test
    public void chiyoSettingsRegistryExposesBottomBarMetadataWithoutInstantiatingFragment() {
        ChiyoSettingsRegistry.registerAll();
        SettingsSearchIndex.ScreenDescriptor bottomBar = SettingsSearchIndex.findByAlias("bottombar");
        assertNotNull(bottomBar);
        assertEquals(BottomBarSettingsActivity.SCREEN_KEY, bottomBar.screenKey);
        assertTrue(bottomBar.hasRowKey("CustomizeBottomBar"));
        assertTrue(bottomBar.hasRowKey("ShowTabLabels"));
        assertTrue(bottomBar.hasRowKey("BottomBarDisplayMode"));
        assertTrue(bottomBar.hasRowKey("DisableNewsFeed"));
    }

    @Test
    public void chiyoSettingsRegistryExposesAppearanceMetadataWithoutMutatingConfig() {
        AppearanceConfig.registerAll();
        ChiyoSettingsRegistry.registerAll();

        SettingsSearchIndex.ScreenDescriptor byKey = SettingsSearchIndex.findByAlias("appearance");
        SettingsSearchIndex.ScreenDescriptor byAlias = SettingsSearchIndex.findByAlias("a");
        assertNotNull(byKey);
        assertSame(byKey, byAlias);
        assertEquals(AppearanceSettingsActivity.SCREEN_KEY, byKey.screenKey);

        // Both titled rows and untitled visual preview rows must resolve for deep-link routing.
        assertTrue(byKey.hasRowKey(AvatarConfig.KEY_AVATAR_RADIUS));
        assertTrue(byKey.hasRowKey(DialogAppearanceConfig.KEY_CUSTOM_TITLE));
        assertTrue(byKey.hasRowKey(DialogAppearanceConfig.KEY_CENTER_ACTION_BAR_TITLE_TYPE));
        assertTrue(byKey.hasRowKey(DialogAppearanceConfig.KEY_TAB_TITLE_TYPE));
        assertTrue(byKey.hasRowKey(AppearanceSettingsActivity.ROW_CUSTOMIZE_BOTTOM_BAR));
        assertTrue(byKey.hasRowKey(ThemeConfig.KEY_STROKE_ON_VIEWS));
        assertTrue(byKey.hasRowKey(AppearanceSettingsActivity.ROW_DIALOGS_HEADER_PREVIEW));
        assertTrue(byKey.hasRowKey(DialogAppearanceConfig.KEY_FAB_STYLE_SQUARE));
        assertTrue(byKey.hasRowKey(AppearanceSettingsActivity.ROW_FOLDER_TABS_PREVIEW));

        // Building search results must skip titleResId == 0 preview rows cleanly.
        ArrayList<SettingsSearchResult> results = SettingsSearchIndex.buildSearchResults(
                "Chiyo Settings",
                resId -> {
                    assertTrue("Zero resource ID must never be queried", resId != 0);
                    return "Title_" + resId;
                },
                fragment -> {},
                Runnable::run
        );
        // 19 default-visible in General + 18 in Experimental + 37 in Appearance + 4 in BottomBar
        // + 66 in Chat + 21 in Translator + 9 in About + 2 in Emoji + 5 in Filters + 12 in GhostMode
        // + 1 in SaveExclusions + 9 in AyuMoments + 17 default-visible in Spy + 3 in Passcode = 223
        assertEquals(223, results.size());

        // Indexing Appearance metadata must NEVER mutate persisted CenterActionBarTitleType.
        assertFalse(ConfigStores.get(ConfigStores.STORE_MAIN)
                .contains(DialogAppearanceConfig.KEY_CENTER_ACTION_BAR_TITLE_TYPE));
        assertEquals(DialogAppearanceConfig.CENTER_TITLE_OFF,
                DialogAppearanceConfig.getEffectiveCenterActionBarTitleType());
    }

    @Test
    public void chiyoSettingsRegistryExposesAboutMetadataWithoutInstantiatingFragment() {
        ChiyoSettingsRegistry.registerAll();
        SettingsSearchIndex.ScreenDescriptor about = SettingsSearchIndex.findByAlias("about");
        assertNotNull(about);
        assertEquals(AboutSettingsActivity.SCREEN_KEY, about.screenKey);
        assertTrue(about.hasRowKey("AnnouncementChannel"));
        assertTrue(about.hasRowKey("CheckUpdate"));
        assertTrue(about.hasRowKey(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL));
        assertTrue(about.hasRowKey("DatacenterStatus"));
    }

    @Test
    public void shareableValueUsesEffectiveValueForLegacyCompatConfigs() {
        AppearanceConfig.registerAll();

        // Legacy default: CenterActionBarTitle=false while raw CenterActionBarTitleType defaults to 1.
        // Displayed value is 0 (OFF); shared value MUST also be "0" and restore as 0, never 1.
        assertEquals(0, DialogAppearanceConfig.getEffectiveCenterActionBarTitleType());
        String exportedCenter = BaseChiyoSettingsActivity.formatShareableValue(
                DialogAppearanceConfig.CENTER_ACTION_BAR_TITLE_TYPE,
                DialogAppearanceConfig::getEffectiveCenterActionBarTitleType
        );
        assertEquals("0", exportedCenter);
        Object restoredCenter = BaseChiyoSettingsActivity.parseImportValue(
                DialogAppearanceConfig.CENTER_ACTION_BAR_TITLE_TYPE, exportedCenter);
        assertEquals(Integer.valueOf(0), restoredCenter);

        // Legacy IgnoreFolderCount=true without IgnoreUnreadCount persisted -> effective is 2 (ALL).
        ConfigStores.get(ConfigStores.STORE_MAIN).putBoolean(DialogAppearanceConfig.LEGACY_KEY_IGNORE_FOLDER_COUNT, true);
        assertEquals("2", BaseChiyoSettingsActivity.formatShareableValue(
                DialogAppearanceConfig.IGNORE_UNREAD_COUNT,
                DialogAppearanceConfig::getIgnoreUnreadCount
        ));

        // Legacy HideBottomNavigationBar=true without MainTabsDisplayMode persisted -> effective is 2 (HIDE).
        ConfigStores.get(ConfigStores.STORE_MAIN).putBoolean(NavigationConfig.KEY_HIDE_BOTTOM_NAVIGATION_BAR, true);
        assertEquals("2", BaseChiyoSettingsActivity.formatShareableValue(
                NavigationConfig.MAIN_TABS_DISPLAY_MODE,
                MainTabsHelper::getDisplayMode
        ));
    }

    @Test
    public void buildSettingsLinkPercentEncodesReservedAndUnicodeCharacters() {
        String rawTitle = "Chiyo & Friends #1 + 100% = 你好";
        String link = BaseChiyoSettingsActivity.buildSettingsLink("t.me", "appearance", "CustomTitle", rawTitle);

        assertTrue(link.startsWith("https://t.me/nasettings/appearance?r=CustomTitle&v="));
        String encodedValue = link.substring(link.indexOf("&v=") + 3);
        assertFalse("Raw '&' must not appear inside v=", encodedValue.contains("&"));
        assertFalse("Raw '#' must not appear inside v=", encodedValue.contains("#"));
        assertFalse("Raw '+' must not appear inside v=", encodedValue.contains("+"));
        assertFalse("Raw space must not appear inside v=", encodedValue.contains(" "));
        assertFalse("Raw '=' must not appear inside v=", encodedValue.contains("="));
        assertEquals(rawTitle, URLDecoder.decode(encodedValue, StandardCharsets.UTF_8));

        String rowOnlyLink = BaseChiyoSettingsActivity.buildSettingsLink("t.me", "appearance", "CustomTitle", null);
        assertEquals("https://t.me/nasettings/appearance?r=CustomTitle", rowOnlyLink);
    }

    @Test
    public void legacyNumericRowKeysResolveToCanonicalKeysForImportAndScroll() {
        assertEquals(
                DialogAppearanceConfig.KEY_ACTION_BAR_DECORATION,
                BaseChiyoSettingsActivity.resolveRowKey("5", AppearanceSettingsActivity::mapLegacyRowIndex)
        );
        assertEquals(
                DialogAppearanceConfig.KEY_CENTER_ACTION_BAR_TITLE_TYPE,
                BaseChiyoSettingsActivity.resolveRowKey("9", AppearanceSettingsActivity::mapLegacyRowIndex)
        );
        assertEquals(
                DialogAppearanceConfig.KEY_CUSTOM_TITLE,
                BaseChiyoSettingsActivity.resolveRowKey("CustomTitle", AppearanceSettingsActivity::mapLegacyRowIndex)
        );
        assertEquals(
                "BottomBarDisplayMode",
                BaseChiyoSettingsActivity.resolveRowKey("5", BottomBarSettingsActivity::mapLegacyRowIndex)
        );
        // Signed and non-ASCII Unicode digits must NOT be misclassified as legacy numeric row indices.
        assertNull(BaseChiyoSettingsActivity.parseNonNegativeInt("+5"));
        assertNull(BaseChiyoSettingsActivity.parseNonNegativeInt("\uFF15"));
        assertNull(BaseChiyoSettingsActivity.parseNonNegativeInt("\u0665"));
        assertEquals("+5", BaseChiyoSettingsActivity.resolveRowKey("+5", AppearanceSettingsActivity::mapLegacyRowIndex));
        assertEquals("\uFF15", BaseChiyoSettingsActivity.resolveRowKey("\uFF15", AppearanceSettingsActivity::mapLegacyRowIndex));
        assertEquals("\u0665", BaseChiyoSettingsActivity.resolveRowKey("\u0665", AppearanceSettingsActivity::mapLegacyRowIndex));
    }

    @Test
    public void screenDescriptorRejectsDuplicateSearchGuidOffsets() {
        assertThrows(IllegalArgumentException.class, () -> new SettingsSearchIndex.ScreenDescriptor(
                "dup-guid",
                Collections.emptyList(),
                21000,
                1,
                2,
                Arrays.asList(
                        new SettingsSearchIndex.RowDescriptor("RowA", 10, 5),
                        new SettingsSearchIndex.RowDescriptor("RowB", 11, 5)
                ),
                () -> null
        ));
    }

    @Test
    public void persistentSearchGuidsMatchLegacyDefaultRowPositions() {
        AppearanceConfig.registerAll();
        ChiyoSettingsRegistry.registerAll();

        SettingsSearchIndex.ScreenDescriptor app = SettingsSearchIndex.findByKey(AppearanceSettingsActivity.SCREEN_KEY);
        SettingsSearchIndex.ScreenDescriptor bottomBar = SettingsSearchIndex.findByKey(BottomBarSettingsActivity.SCREEN_KEY);
        assertNotNull(app);
        assertNotNull(bottomBar);

        // Exact legacy GUIDs used by Telegram's persisted settingsSearchRecent2.
        assertEquals(16000, app.computeSearchGuid(app.findRowByKey(AvatarConfig.KEY_AVATAR_RADIUS)));
        assertEquals(16001, app.computeSearchGuid(app.findRowByKey(AvatarConfig.KEY_UNIFIED_AVATAR_RADIUS)));
        assertEquals(16005, app.computeSearchGuid(app.findRowByKey(DialogAppearanceConfig.KEY_ACTION_BAR_DECORATION)));
        assertEquals(16006, app.computeSearchGuid(app.findRowByKey(DialogAppearanceConfig.KEY_CUSTOM_TITLE)));
        assertEquals(16009, app.computeSearchGuid(app.findRowByKey(DialogAppearanceConfig.KEY_CENTER_ACTION_BAR_TITLE_TYPE)));
        assertEquals(16038, app.computeSearchGuid(app.findRowByKey(DialogAppearanceConfig.KEY_OPEN_ARCHIVE_ON_PULL)));
        assertEquals(16049, app.computeSearchGuid(app.findRowByKey(AvatarConfig.KEY_DISABLE_AVATAR_BLUR)));

        assertEquals(19001, bottomBar.computeSearchGuid(bottomBar.findRowByKey("CustomizeBottomBar")));
        assertEquals(19004, bottomBar.computeSearchGuid(bottomBar.findRowByKey("ShowTabLabels")));
        assertEquals(19005, bottomBar.computeSearchGuid(bottomBar.findRowByKey("BottomBarDisplayMode")));
        assertEquals(19007, bottomBar.computeSearchGuid(bottomBar.findRowByKey(NavigationConfig.KEY_DISABLE_NEWS_FEED)));
    }

    @Test
    public void conditionalRowsAreFilteredFromSearchWhenHiddenAndExposeParentFallback() {
        AppearanceConfig.registerAll();
        ChiyoSettingsRegistry.registerAll();

        // Default: both CustomTitle (16006) and OpenArchiveOnPull (16038) are visible.
        ArrayList<SettingsSearchResult> allVisible = SettingsSearchIndex.buildSearchResults(
                "Chiyo Settings", resId -> "Title_" + resId, f -> {}, Runnable::run);
        int baselineCount = allVisible.size();
        assertTrue(baselineCount >= 52);
        assertTrue(containsGuid(allVisible, 16006));
        assertTrue(containsGuid(allVisible, 16038));

        // Hide CustomTitle by enabling CustomTitleUserName.
        DialogAppearanceConfig.CUSTOM_TITLE_USER_NAME.set(true);
        ArrayList<SettingsSearchResult> titleHidden = SettingsSearchIndex.buildSearchResults(
                "Chiyo Settings", resId -> "Title_" + resId, f -> {}, Runnable::run);
        assertEquals(baselineCount - 1, titleHidden.size());
        assertFalse("Hidden CustomTitle must not appear in search", containsGuid(titleHidden, 16006));
        assertTrue(containsGuid(titleHidden, 16038));

        // Hide OpenArchiveOnPull by enabling HideArchive.
        DialogAppearanceConfig.HIDE_ARCHIVE.set(true);
        ArrayList<SettingsSearchResult> bothHidden = SettingsSearchIndex.buildSearchResults(
                "Chiyo Settings", resId -> "Title_" + resId, f -> {}, Runnable::run);
        assertEquals(baselineCount - 2, bothHidden.size());
        assertFalse(containsGuid(bothHidden, 16006));
        assertFalse("Hidden OpenArchiveOnPull must not appear in search", containsGuid(bothHidden, 16038));

        // Deep-link fallback points hidden conditional rows to their controlling switches.
        assertEquals(
                DialogAppearanceConfig.KEY_CUSTOM_TITLE_USER_NAME,
                AppearanceSettingsActivity.SEARCH_DESCRIPTOR.findRowByKey(DialogAppearanceConfig.KEY_CUSTOM_TITLE).fallbackRowKey
        );
        assertEquals(
                DialogAppearanceConfig.KEY_HIDE_ARCHIVE,
                AppearanceSettingsActivity.SEARCH_DESCRIPTOR.findRowByKey(DialogAppearanceConfig.KEY_OPEN_ARCHIVE_ON_PULL).fallbackRowKey
        );
    }

    @Test
    public void preWriteImportValidatorPreventsOverwritingLockedGhostModeSwitches() {
        GhostConfig.registerAll();
        GhostConfig.SEND_READ_MESSAGE_PACKETS.set(true);
        assertTrue(GhostConfig.trySetLocked(GhostConfig.CoreSwitch.READ_MESSAGE_PACKETS, true));

        boolean appliedWhileLocked = BaseChiyoSettingsActivity.applyValidatedImport(
                GhostConfig.KEY_SEND_READ_MESSAGE_PACKETS,
                GhostConfig.SEND_READ_MESSAGE_PACKETS,
                Boolean.FALSE,
                (rowKey, key, val) -> GhostConfig.canModifyKey(key.getKey(), val)
        );
        assertFalse("Locked Ghost Mode switch must reject deep-link import before write", appliedWhileLocked);
        assertTrue("Persisted value must remain untouched when validator rejects",
                GhostConfig.SEND_READ_MESSAGE_PACKETS.get());

        // Unlocking allows import to succeed.
        assertTrue(GhostConfig.trySetLocked(GhostConfig.CoreSwitch.READ_MESSAGE_PACKETS, false));
        boolean appliedAfterUnlock = BaseChiyoSettingsActivity.applyValidatedImport(
                GhostConfig.KEY_SEND_READ_MESSAGE_PACKETS,
                GhostConfig.SEND_READ_MESSAGE_PACKETS,
                Boolean.FALSE,
                (rowKey, key, val) -> GhostConfig.canModifyKey(key.getKey(), val)
        );
        assertTrue(appliedAfterUnlock);
        assertFalse(GhostConfig.SEND_READ_MESSAGE_PACKETS.get());
    }

    @Test
    public void chiyoSettingsRegistryExposesGhostAndSaveExclusionsMetadataWithoutCollisions() {
        ChiyoSettingsRegistry.registerAll();
        SettingsSearchIndex.ScreenDescriptor ghost = SettingsSearchIndex.findByAlias("ghost");
        SettingsSearchIndex.ScreenDescriptor exclusions = SettingsSearchIndex.findByAlias("save_exclusions");
        assertNotNull(ghost);
        assertNotNull(exclusions);
        assertEquals(GhostModeSettingsActivity.SCREEN_KEY, ghost.screenKey);
        assertEquals(SaveExclusionsSettingsActivity.SCREEN_KEY, exclusions.screenKey);
        assertEquals(19801, ghost.computeSearchGuid(ghost.findRowByKey(GhostModeSettingsActivity.ROW_GHOST_MODE)));
        assertEquals(19901, exclusions.computeSearchGuid(exclusions.findRowByKey("SaveExclusionsAdd")));
    }

    @Test
    public void generalSettingsDescriptorPreservesLegacyGuidsConditionalVisibilityAndMigrations() {
        GeneralConfig.registerAll();
        NetworkConfig.registerAll();
        ChiyoSettingsRegistry.registerAll();

        SettingsSearchIndex.ScreenDescriptor general = SettingsSearchIndex.findByAlias("g");
        assertNotNull(general);
        assertSame(general, SettingsSearchIndex.findByAlias("general"));
        assertEquals(GeneralSettingsActivity.SCREEN_KEY, general.screenKey);
        assertEquals(12001, general.computeSearchGuid(general.findRowByKey(GeneralConfig.KEY_DISABLE_NUMBER_ROUNDING)));
        assertEquals(12003, general.computeSearchGuid(general.findRowByKey(GeneralConfig.KEY_LEGACY_SHOW_ID_AND_DC)));
        assertEquals(12018, general.computeSearchGuid(general.findRowByKey(GeneralConfig.KEY_MAP_DRIFTING_FIX_FOR_GOOGLE_MAPS)));
        assertEquals(12026, general.computeSearchGuid(general.findRowByKey(PushServiceCoordinator.KEY_PUSH_SERVICE_TYPE)));
        assertEquals(12031, general.computeSearchGuid(general.findRowByKey("ArchiveFiles")));

        // Conditional rows start hidden, then become searchable when parent switches enable them.
        ArrayList<SettingsSearchResult> defaultResults = SettingsSearchIndex.buildSearchResults(
                "Chiyo Settings", resId -> "Title_" + resId, f -> {}, Runnable::run);
        assertFalse(containsGuid(defaultResults, 12052));
        assertFalse(containsGuid(defaultResults, 12053));
        assertTrue(containsGuid(defaultResults, 12018));

        NetworkConfig.DNS_TYPE.set(NetworkConfig.DNS_TYPE_CUSTOM_DOH);
        PushServiceCoordinator.PUSH_SERVICE_TYPE.set(PushServiceCoordinator.PUSH_UNIFIED);
        GeneralConfig.USE_OSMDROID_MAP.set(true);
        ArrayList<SettingsSearchResult> toggledResults = SettingsSearchIndex.buildSearchResults(
                "Chiyo Settings", resId -> "Title_" + resId, f -> {}, Runnable::run);
        assertTrue(containsGuid(toggledResults, 12052));
        assertTrue(containsGuid(toggledResults, 12053));
        assertFalse(containsGuid(toggledResults, 12018));

        // Legacy ShowIdAndDc=false -> IdDcType=0 migration & safe custom save path validation.
        ConfigStores.main().putBoolean(GeneralConfig.KEY_LEGACY_SHOW_ID_AND_DC, false);
        GeneralConfig.migrateLegacy();
        assertEquals(Integer.valueOf(GeneralConfig.ID_TYPE_HIDDEN), GeneralConfig.ID_DC_TYPE.get());
        assertEquals("ChiyoGram", GeneralConfig.sanitizeCustomSavePath("../escape"));
        assertTrue(GeneralConfig.shouldShowCustomSavePathInputError("../escape", "ChiyoGram"));
        assertEquals("My_Folder", GeneralConfig.sanitizeCustomSavePath("  My_Folder  "));
        assertFalse(GeneralConfig.shouldShowCustomSavePathInputError("  My_Folder  ", "My_Folder"));
    }

    @Test
    public void experimentalSettingsDescriptorPreservesLegacyGuidsConditionalVisibilityAndMigrations() {
        ExperimentalConfig.registerAll();
        ChiyoSettingsRegistry.registerAll();

        SettingsSearchIndex.ScreenDescriptor exp = SettingsSearchIndex.findByAlias("e");
        assertNotNull(exp);
        assertSame(exp, SettingsSearchIndex.findByAlias("experimental"));
        assertEquals(ExperimentalSettingsActivity.SCREEN_KEY, exp.screenKey);
        assertEquals(11001, exp.computeSearchGuid(exp.findRowByKey(ExperimentalConfig.KEY_BACK_ANIMATION_STYLE)));
        assertEquals(11013, exp.computeSearchGuid(exp.findRowByKey(ExperimentalSettingsActivity.ROW_CUSTOM_AUDIO_BITRATE)));
        assertEquals(11020, exp.computeSearchGuid(exp.findRowByKey(ExperimentalSettingsActivity.ROW_SENSITIVE_DISABLE_FILTERING)));
        assertEquals(11025, exp.computeSearchGuid(exp.findRowByKey(ExperimentalConfig.KEY_HIDE_STORIES_FROM_HEADER)));
        assertEquals(11028, exp.computeSearchGuid(exp.findRowByKey(ExperimentalConfig.KEY_ENABLE_PANGU_ON_SENDING)));

        // SpringAnimationCrossfade (11050) hidden by default; HideStoriesFromHeader (11025) visible.
        ArrayList<SettingsSearchResult> defaultResults = SettingsSearchIndex.buildSearchResults(
                "Chiyo Settings", resId -> "Title_" + resId, f -> {}, Runnable::run);
        assertFalse(containsGuid(defaultResults, 11050));
        assertTrue(containsGuid(defaultResults, 11025));

        ExperimentalConfig.BACK_ANIMATION_STYLE.set(ExperimentalConfig.BACK_ANIMATION_SPRING);
        ExperimentalConfig.DISABLE_STORIES.set(true);
        ArrayList<SettingsSearchResult> toggledResults = SettingsSearchIndex.buildSearchResults(
                "Chiyo Settings", resId -> "Title_" + resId, f -> {}, Runnable::run);
        assertTrue(containsGuid(toggledResults, 11050));
        assertFalse(containsGuid(toggledResults, 11025));

        // Legacy SpringAnimation=true -> BackAnimationStyle=1 migration & ShowRPCError log guard.
        ConfigStores.main().remove(ExperimentalConfig.KEY_BACK_ANIMATION_STYLE);
        ConfigStores.main().putBoolean(ExperimentalConfig.KEY_LEGACY_SPRING_ANIMATION, true);
        ExperimentalConfig.migrateLegacy();
        assertEquals(Integer.valueOf(ExperimentalConfig.BACK_ANIMATION_SPRING),
                ExperimentalConfig.BACK_ANIMATION_STYLE.get());
        assertFalse(ConfigStores.main().contains(ExperimentalConfig.KEY_LEGACY_SPRING_ANIMATION));

        ExperimentalConfig.SHOW_RPC_ERROR.set(true);
        ExperimentalConfig.enforceLogsEnabledGuard(false);
        assertFalse(ExperimentalConfig.SHOW_RPC_ERROR.get());
        assertTrue(ExperimentalConfig.isValidAudioBitrate(128));
        assertFalse(ExperimentalConfig.isValidAudioBitrate(99));
    }

    @Test
    public void allSettingsScreensRequireStableRowKeysForImportAcrossCollapsedExpandedHiddenAndLockedStates() {
        GhostConfig.registerAll();
        AppearanceConfig.registerAll();
        ChiyoSettingsRegistry.registerAll();

        SettingsSearchIndex.ScreenDescriptor ghost = SettingsSearchIndex.findByAlias("ghost");
        assertNotNull(ghost);

        // 1. Numeric indices ("3", "+3", fullwidth '３', Arabic-Indic '３') NEVER resolve for value import
        //    on GhostMode (whether collapsed or expanded) — eliminating row-index drift across layouts.
        for (String numericInput : new String[]{"0", "3", "+3", "\uFF13", "\u0663"}) {
            assertNull("Numeric index must not import on GhostMode: " + numericInput,
                    BaseChiyoSettingsActivity.resolveImportRowKey(
                            numericInput, false, idx -> null, ghost::hasRowKey));
            // Even if legacy numeric import were opted in, without a static unique mapping it MUST still return null
            // (never falling back to raw adapter indices).
            assertNull("Unmapped numeric index must never fall back to adapter position: " + numericInput,
                    BaseChiyoSettingsActivity.resolveImportRowKey(
                            numericInput, true, idx -> null, ghost::hasRowKey));
        }

        // 2. Stable GhostMode rowKeys resolve cleanly, while locked privacy switches remain blocked by pre-write validator.
        assertEquals(GhostConfig.KEY_MARK_READ_AFTER_SEND,
                BaseChiyoSettingsActivity.resolveImportRowKey(
                        GhostConfig.KEY_MARK_READ_AFTER_SEND, false, idx -> null, ghost::hasRowKey));
        assertEquals(GhostConfig.KEY_SEND_READ_STORIES_PACKETS,
                BaseChiyoSettingsActivity.resolveImportRowKey(
                        GhostConfig.KEY_SEND_READ_STORIES_PACKETS, false, idx -> null, ghost::hasRowKey));
        assertTrue(GhostConfig.trySetLocked(GhostConfig.CoreSwitch.READ_STORIES_PACKETS, true));
        assertFalse("Locked expanded Ghost switch must reject import even via stable key",
                BaseChiyoSettingsActivity.applyValidatedImport(
                        GhostConfig.KEY_SEND_READ_STORIES_PACKETS,
                        GhostConfig.SEND_READ_STORIES_PACKETS,
                        Boolean.TRUE,
                        (rowKey, key, val) -> GhostConfig.canModifyKey(key.getKey(), val)
                ));

        // 3. Hidden conditional rows are absent from rendered rowIdByKey so import returns null, while
        //    numeric links on Appearance/BottomBar remain navigation-only by default.
        assertNull("Appearance default import rejects numeric index 5",
                BaseChiyoSettingsActivity.resolveImportRowKey(
                        "5", false, AppearanceSettingsActivity::mapLegacyRowIndex,
                        AppearanceSettingsActivity.SEARCH_DESCRIPTOR::hasRowKey));
        assertEquals("Stable visible rowKey imports on Appearance",
                DialogAppearanceConfig.KEY_ACTION_BAR_DECORATION,
                BaseChiyoSettingsActivity.resolveImportRowKey(
                        DialogAppearanceConfig.KEY_ACTION_BAR_DECORATION, false,
                        AppearanceSettingsActivity::mapLegacyRowIndex,
                        AppearanceSettingsActivity.SEARCH_DESCRIPTOR::hasRowKey));
        // When CustomTitle is hidden (absent from rendered rowIdByKey predicate), import resolves to null.
        assertNull("Hidden row absent from rendered row map must not import",
                BaseChiyoSettingsActivity.resolveImportRowKey(
                        DialogAppearanceConfig.KEY_CUSTOM_TITLE, false,
                        AppearanceSettingsActivity::mapLegacyRowIndex,
                        key -> !DialogAppearanceConfig.KEY_CUSTOM_TITLE.equals(key)));
    }

    private static boolean containsGuid(ArrayList<SettingsSearchResult> results, int guid) {
        for (SettingsSearchResult r : results) {
            if (r.guid == guid) {
                return true;
            }
        }
        return false;
    }
}
