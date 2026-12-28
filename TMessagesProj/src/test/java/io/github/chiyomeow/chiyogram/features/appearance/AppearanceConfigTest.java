package io.github.chiyomeow.chiyogram.features.appearance;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.features.appearance.avatars.AvatarConfig;
import io.github.chiyomeow.chiyogram.features.appearance.avatars.AvatarRadiusHelper;
import io.github.chiyomeow.chiyogram.features.appearance.dialogs.DialogAppearanceConfig;
import io.github.chiyomeow.chiyogram.features.appearance.fonts.FontConfig;
import io.github.chiyomeow.chiyogram.features.appearance.icons.IconConfig;
import io.github.chiyomeow.chiyogram.features.appearance.navigation.MainTabsHelper;
import io.github.chiyomeow.chiyogram.features.appearance.navigation.NavigationConfig;
import io.github.chiyomeow.chiyogram.features.appearance.theme.ThemeConfig;
import io.github.chiyomeow.chiyogram.settings.backup.LegacyConfigPolicies;
import io.github.chiyomeow.chiyogram.settings.backup.SettingsBackupCodec;
import tw.nekomimi.nekogram.config.ConfigItem;
import tw.nekomimi.nekogram.config.LegacyConfigItemAdapter;

/**
 * Verifies all 47 domain-split appearance configuration keys, legacy compatibility
 * migrations, {@code CenterActionBarTitle}/{@code CenterActionBarTitleType} invariants,
 * {@link LegacyConfigItemAdapter} single-source-of-truth bridging, and backup round-trips.
 */
public class AppearanceConfigTest {

    private Map<String, ConfigStores.InMemoryConfigStore> stores;

    @Before
    public void setUp() {
        stores = new HashMap<>();
        ConfigRegistry.clearForTesting();
        ConfigStores.setFactoryForTesting(name ->
                stores.computeIfAbsent(name, ConfigStores.InMemoryConfigStore::new));
        AppearanceConfig.registerAll();
    }

    @After
    public void tearDown() {
        ConfigRegistry.clearForTesting();
        ConfigStores.resetForTesting();
    }

    @Test
    public void allFortySevenAppearanceKeysRegisterIdempotentlyWithUniquePhysicalNames() {
        assertEquals(47, AppearanceConfig.ALL_KEYS.size());
        assertEquals(3, AvatarConfig.ALL_KEYS.size());
        assertEquals(10, NavigationConfig.ALL_KEYS.size());
        assertEquals(23, DialogAppearanceConfig.ALL_KEYS.size());
        assertEquals(2, FontConfig.ALL_KEYS.size());
        assertEquals(2, IconConfig.ALL_KEYS.size());
        assertEquals(7, ThemeConfig.ALL_KEYS.size());

        // Second registration must remain idempotent.
        AppearanceConfig.registerAll();

        Set<String> seenKeys = new HashSet<>();
        for (ConfigKey<?> key : AppearanceConfig.ALL_KEYS) {
            assertEquals(ConfigStores.STORE_MAIN, key.getStoreName());
            assertEquals(BackupPolicy.NORMAL, key.getBackupPolicy());
            assertEquals(ConfigScope.GLOBAL, key.getScope());
            assertTrue("Duplicate physical key: " + key.getKey(), seenKeys.add(key.getKey()));
            assertSame(key, ConfigRegistry.findKey(ConfigStores.STORE_MAIN, key.getKey()));
        }

        // Migration marker must remain DEVICE_ONLY so backups never export or overwrite it.
        assertEquals(
                BackupPolicy.DEVICE_ONLY,
                ConfigRegistry.findBackupPolicy(
                        ConfigStores.STORE_MAIN,
                        ThemeConfig.LEGACY_KEY_CHAT_DECORATION_FIREWORKS_MIGRATED
                )
        );
    }

    @Test
    public void centerActionBarTitleDefaultsResolveOffWithoutMutatingPersistedKeys() {
        ConfigStores.InMemoryConfigStore store = stores.computeIfAbsent(
                ConfigStores.STORE_MAIN, ConfigStores.InMemoryConfigStore::new);

        // Fresh/legacy user defaults: CenterActionBarTitle=false, CenterActionBarTitleType=1.
        assertFalse(DialogAppearanceConfig.CENTER_ACTION_BAR_TITLE.get());
        assertEquals(1, DialogAppearanceConfig.CENTER_ACTION_BAR_TITLE_TYPE.get().intValue());

        // Effective resolution MUST return OFF (0) and MUST NOT mutate the store.
        assertEquals(DialogAppearanceConfig.CENTER_TITLE_OFF,
                DialogAppearanceConfig.getEffectiveCenterActionBarTitleType());
        assertFalse(DialogAppearanceConfig.isSettingsTitleCentered());
        assertFalse(DialogAppearanceConfig.isChatsTitleCentered());
        assertFalse("Reading effective centering must not write CenterActionBarTitleType",
                store.contains(DialogAppearanceConfig.KEY_CENTER_ACTION_BAR_TITLE_TYPE));
        assertFalse("Reading effective centering must not write CenterActionBarTitle",
                store.contains(DialogAppearanceConfig.KEY_CENTER_ACTION_BAR_TITLE));

        // Explicit user selection syncs both keys in lockstep.
        DialogAppearanceConfig.setCenterActionBarTitleType(DialogAppearanceConfig.CENTER_TITLE_SETTINGS_ONLY);
        assertTrue(DialogAppearanceConfig.CENTER_ACTION_BAR_TITLE.get());
        assertEquals(DialogAppearanceConfig.CENTER_TITLE_SETTINGS_ONLY,
                DialogAppearanceConfig.CENTER_ACTION_BAR_TITLE_TYPE.get().intValue());
        assertTrue(DialogAppearanceConfig.isSettingsTitleCentered());
        assertFalse(DialogAppearanceConfig.isChatsTitleCentered());

        DialogAppearanceConfig.setCenterActionBarTitleType(DialogAppearanceConfig.CENTER_TITLE_CHATS_ONLY);
        assertTrue(DialogAppearanceConfig.CENTER_ACTION_BAR_TITLE.get());
        assertFalse(DialogAppearanceConfig.isSettingsTitleCentered());
        assertTrue(DialogAppearanceConfig.isChatsTitleCentered());

        DialogAppearanceConfig.setCenterActionBarTitleType(DialogAppearanceConfig.CENTER_TITLE_OFF);
        assertFalse(DialogAppearanceConfig.CENTER_ACTION_BAR_TITLE.get());
        assertEquals(DialogAppearanceConfig.CENTER_TITLE_OFF,
                DialogAppearanceConfig.CENTER_ACTION_BAR_TITLE_TYPE.get().intValue());
    }

    @Test
    public void legacyMigrationsPreserveIgnoreUnreadTabsDecorationNotificationIconAndStroke() {
        ConfigStores.InMemoryConfigStore store = stores.computeIfAbsent(
                ConfigStores.STORE_MAIN, ConfigStores.InMemoryConfigStore::new);

        // 1. Legacy IgnoreFolderCount=true -> UNREAD_EXCLUDE_ALL (2)
        store.putBoolean(DialogAppearanceConfig.LEGACY_KEY_IGNORE_FOLDER_COUNT, true);
        assertEquals(DialogAppearanceConfig.UNREAD_EXCLUDE_ALL, DialogAppearanceConfig.getIgnoreUnreadCount());

        // 2. Legacy MainTabsHideContacts=true without MainTabsHidden -> "contacts,calls"
        store.putBoolean(NavigationConfig.KEY_MAIN_TABS_HIDE_CONTACTS, true);
        // 3. Legacy HideBottomNavigationBar=true without MainTabsDisplayMode -> 2
        store.putBoolean(NavigationConfig.KEY_HIDE_BOTTOM_NAVIGATION_BAR, true);
        // 4. Legacy NotificationIcon=3 (removed NekoX value) -> normalized to 1
        store.putInt(IconConfig.KEY_NOTIFICATION_ICON, 3);
        // 5. Legacy ForceSnowEffect=true with ChatDecoration=2 -> ActionBar=1, ChatDecoration=1, ForceSnowEffect=false
        store.putInt(ThemeConfig.KEY_CHAT_DECORATION, DialogAppearanceConfig.DECORATION_FIREWORKS);
        store.putBoolean(ThemeConfig.LEGACY_KEY_FORCE_SNOW_EFFECT, true);

        AppearanceConfig.migrateLegacy(false);

        assertEquals(DialogAppearanceConfig.UNREAD_EXCLUDE_ALL,
                DialogAppearanceConfig.IGNORE_UNREAD_COUNT.get().intValue());
        assertEquals("contacts,calls", NavigationConfig.MAIN_TABS_HIDDEN.get());
        assertEquals(NavigationConfig.DISPLAY_MODE_HIDE,
                NavigationConfig.MAIN_TABS_DISPLAY_MODE.get().intValue());
        assertEquals(IconConfig.NOTIFICATION_ICON_CHIYOGRAM,
                IconConfig.NOTIFICATION_ICON.get().intValue());
        assertEquals(DialogAppearanceConfig.DECORATION_SNOWFLAKES,
                DialogAppearanceConfig.ACTION_BAR_DECORATION.get().intValue());
        assertEquals(DialogAppearanceConfig.DECORATION_SNOWFLAKES,
                ThemeConfig.CHAT_DECORATION.get().intValue());
        assertFalse(store.getBoolean(ThemeConfig.LEGACY_KEY_FORCE_SNOW_EFFECT, true));
        assertTrue(store.getBoolean(ThemeConfig.LEGACY_KEY_CHAT_DECORATION_FIREWORKS_MIGRATED, false));
        assertFalse("Low-end defaultStrokeOnViews=false must persist on first init",
                ThemeConfig.STROKE_ON_VIEWS.get());

        // Re-running migration after user explicitly chooses Fireworks (2) MUST NOT clobber it!
        ThemeConfig.CHAT_DECORATION.set(DialogAppearanceConfig.DECORATION_FIREWORKS);
        AppearanceConfig.migrateLegacy(true);
        assertEquals(DialogAppearanceConfig.DECORATION_FIREWORKS,
                ThemeConfig.CHAT_DECORATION.get().intValue());
        assertFalse("Existing StrokeOnViews must not be overwritten on subsequent runs",
                ThemeConfig.STROKE_ON_VIEWS.get());
    }

    @Test
    public void ignoreUnreadCountLegacyFallsBackToNoneWhenBothLegacyFlagsFalse() {
        ConfigStores.InMemoryConfigStore store = stores.computeIfAbsent(
                ConfigStores.STORE_MAIN, ConfigStores.InMemoryConfigStore::new);
        store.putBoolean(DialogAppearanceConfig.LEGACY_KEY_IGNORE_FOLDER_COUNT, false);
        store.putBoolean(DialogAppearanceConfig.LEGACY_KEY_IGNORE_MUTED_COUNT, false);

        assertEquals(DialogAppearanceConfig.UNREAD_EXCLUDE_NONE, DialogAppearanceConfig.getIgnoreUnreadCount());
        DialogAppearanceConfig.migrateLegacy();
        assertEquals(DialogAppearanceConfig.UNREAD_EXCLUDE_NONE,
                DialogAppearanceConfig.IGNORE_UNREAD_COUNT.get().intValue());
    }

    @Test
    public void legacyConfigItemAdapterSharesSingleSourceOfTruthWithDomainKeys() {
        ConfigItem radiusAdapter = LegacyConfigItemAdapter.forInt(AvatarConfig.AVATAR_RADIUS);
        ConfigItem titleAdapter = LegacyConfigItemAdapter.forString(DialogAppearanceConfig.CUSTOM_TITLE);
        ConfigItem typefaceAdapter = LegacyConfigItemAdapter.forBoolean(FontConfig.USE_SYSTEM_TYPEFACE);

        assertEquals(28, radiusAdapter.Int());
        AvatarConfig.setAvatarRadiusDp(12);
        assertEquals(12, radiusAdapter.Int());
        radiusAdapter.setConfigInt(6);
        assertEquals(6, AvatarConfig.getAvatarRadiusDp());

        titleAdapter.setConfigString("MyChiyo");
        assertEquals("MyChiyo", DialogAppearanceConfig.getEffectiveCustomTitle());
        DialogAppearanceConfig.setCustomTitle("");
        assertEquals(DialogAppearanceConfig.DEFAULT_CUSTOM_TITLE, titleAdapter.String());

        assertFalse(typefaceAdapter.Bool());
        typefaceAdapter.toggleConfigBool();
        assertTrue(FontConfig.isUseSystemTypeface());
    }

    @Test
    public void appearanceConfigsRoundTripThroughBackupCodecAndRejectOutOfRangeValues() {
        Map<String, Object> sourceNeko = new LinkedHashMap<>();
        sourceNeko.put(AvatarConfig.KEY_AVATAR_RADIUS, 16);
        sourceNeko.put(AvatarConfig.KEY_UNIFIED_AVATAR_RADIUS, true);
        sourceNeko.put(NavigationConfig.KEY_MAIN_TABS_DISPLAY_MODE, NavigationConfig.DISPLAY_MODE_HIDE_ON_SCROLL);
        sourceNeko.put(NavigationConfig.KEY_MAIN_TABS_HIDDEN, "contacts,calls");
        sourceNeko.put(DialogAppearanceConfig.KEY_TAB_TITLE_TYPE, DialogAppearanceConfig.TAB_TITLE_MIX);
        sourceNeko.put(DialogAppearanceConfig.KEY_CUSTOM_TITLE, "ChiyoTest");
        sourceNeko.put(IconConfig.KEY_ICON_REPLACEMENTS, IconConfig.ICON_PACK_SOLAR);
        sourceNeko.put(ThemeConfig.KEY_SWITCH_STYLE, ThemeConfig.CONTROL_STYLE_MD3);
        sourceNeko.put(ThemeConfig.LEGACY_KEY_CHAT_DECORATION_FIREWORKS_MIGRATED, true);

        String exported = SettingsBackupCodec.exportSettingsToJson(
                sp -> ConfigStores.STORE_MAIN.equals(sp) ? sourceNeko : Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                false,
                0,
                false
        );

        JsonObject parsed = JsonParser.parseString(exported).getAsJsonObject();
        JsonObject exportedNeko = parsed.getAsJsonObject(ConfigStores.STORE_MAIN);
        assertNotNull(exportedNeko);
        assertFalse("DEVICE_ONLY migration marker must not be exported",
                exportedNeko.has(ThemeConfig.LEGACY_KEY_CHAT_DECORATION_FIREWORKS_MIGRATED));

        Map<String, Object> restored = SettingsBackupCodec.decodeImport(
                parsed, Collections.emptyMap(), LegacyConfigPolicies.getDeviceSpecificPushKeys(), "PushServiceType"
        ).get(ConfigStores.STORE_MAIN);

        assertEquals(Integer.valueOf(16), restored.get(AvatarConfig.KEY_AVATAR_RADIUS));
        assertEquals(Boolean.TRUE, restored.get(AvatarConfig.KEY_UNIFIED_AVATAR_RADIUS));
        assertEquals(Integer.valueOf(NavigationConfig.DISPLAY_MODE_HIDE_ON_SCROLL),
                restored.get(NavigationConfig.KEY_MAIN_TABS_DISPLAY_MODE));
        assertEquals("contacts,calls", restored.get(NavigationConfig.KEY_MAIN_TABS_HIDDEN));
        assertEquals(Integer.valueOf(DialogAppearanceConfig.TAB_TITLE_MIX),
                restored.get(DialogAppearanceConfig.KEY_TAB_TITLE_TYPE));
        assertEquals("ChiyoTest", restored.get(DialogAppearanceConfig.KEY_CUSTOM_TITLE));
        assertEquals(Integer.valueOf(IconConfig.ICON_PACK_SOLAR),
                restored.get(IconConfig.KEY_ICON_REPLACEMENTS));
        assertEquals(Integer.valueOf(ThemeConfig.CONTROL_STYLE_MD3),
                restored.get(ThemeConfig.KEY_SWITCH_STYLE));

        // Out-of-range values and wrong types are rejected by ConfigKey validators.
        JsonObject invalid = JsonParser.parseString("{\"nkmrcfg\":{"
                + "\"AvatarRadius\":99,"
                + "\"NotificationIcon\":4,"
                + "\"MainTabsDisplayMode\":9,"
                + "\"TabTitleType\":5,"
                + "\"SwitchStyle\":-1,"
                + "\"ChatDecorationFireworksMigrated\":true"
                + "}}").getAsJsonObject();
        Map<String, Object> rejected = SettingsBackupCodec.decodeImport(
                invalid, Collections.emptyMap(), LegacyConfigPolicies.getDeviceSpecificPushKeys(), "PushServiceType"
        ).get(ConfigStores.STORE_MAIN);
        assertTrue("All invalid / DEVICE_ONLY appearance values must be rejected: " + rejected,
                rejected.isEmpty());
    }

    @Test
    public void mainTabsHelperEnforcesChatsProtectionPenultimateSettingsAndLegacySync() {
        // Default visible tabs (calls hidden): chats, contacts, settings, profile.
        assertEquals(
                Arrays.asList(
                        MainTabsHelper.TAB_CHATS,
                        MainTabsHelper.TAB_CONTACTS,
                        MainTabsHelper.TAB_SETTINGS,
                        MainTabsHelper.TAB_PROFILE
                ),
                MainTabsHelper.getVisibleTabs()
        );

        // Chats tab can never be hidden.
        MainTabsHelper.setTabVisible(MainTabsHelper.TAB_CHATS, false);
        assertTrue(MainTabsHelper.isTabVisible(MainTabsHelper.TAB_CHATS));

        // Hiding contacts syncs legacy MainTabsHideContacts=true and updates visibility.
        MainTabsHelper.setTabVisible(MainTabsHelper.TAB_CONTACTS, false);
        assertTrue(NavigationConfig.MAIN_TABS_HIDE_CONTACTS.get());
        assertTrue(MainTabsHelper.isContactsTabHidden());
        assertEquals(
                Arrays.asList(
                        MainTabsHelper.TAB_CHATS,
                        MainTabsHelper.TAB_SETTINGS,
                        MainTabsHelper.TAB_PROFILE
                ),
                MainTabsHelper.getVisibleTabs()
        );

        // Reordering puts settings penultimate among visible tabs even if requested first.
        MainTabsHelper.setTabVisible(MainTabsHelper.TAB_CONTACTS, true);
        MainTabsHelper.setTabVisible(MainTabsHelper.TAB_CALLS, true);
        MainTabsHelper.setOrderedAllTabs(Arrays.asList(
                MainTabsHelper.TAB_SETTINGS,
                MainTabsHelper.TAB_PROFILE,
                MainTabsHelper.TAB_CALLS,
                MainTabsHelper.TAB_CONTACTS,
                MainTabsHelper.TAB_CHATS
        ));
        List<String> visible = MainTabsHelper.getVisibleTabs();
        assertEquals(5, visible.size());
        assertEquals(MainTabsHelper.TAB_SETTINGS, visible.get(visible.size() - 2));
        assertEquals(68 * 5 + (MainTabsHelper.MAIN_TABS_MARGIN + MainTabsHelper.TAB_PADDING) * 2,
                MainTabsHelper.getTabsViewWidth());

        // Display mode syncs HideBottomNavigationBar and updates signature.
        MainTabsHelper.setDisplayMode(MainTabsHelper.DISPLAY_MODE_HIDE);
        assertTrue(NavigationConfig.HIDE_BOTTOM_NAVIGATION_BAR.get());
        assertTrue(MainTabsHelper.isBottomBarHidden());
        assertFalse(MainTabsHelper.isHideOnScroll());
        assertTrue(MainTabsHelper.getTabsSignature().endsWith("|2|false"));

        MainTabsHelper.setDisplayMode(MainTabsHelper.DISPLAY_MODE_HIDE_ON_SCROLL);
        assertFalse(NavigationConfig.HIDE_BOTTOM_NAVIGATION_BAR.get());
        assertFalse(MainTabsHelper.isBottomBarHidden());
        assertTrue(MainTabsHelper.isHideOnScroll());
    }

    @Test
    public void avatarRadiusHelperScalesAndClampsConfiguredRadius() {
        assertEquals(28, AvatarRadiusHelper.getConfiguredRadiusDp());
        assertEquals(26, AvatarRadiusHelper.computeRadiusPx(52, 28));
        assertEquals(13, AvatarRadiusHelper.computeRadiusPx(52, 14));
        assertEquals(0, AvatarRadiusHelper.computeRadiusPx(52, 0));
        assertEquals(0, AvatarRadiusHelper.computeRadiusPx(52, -10));
        assertEquals(26, AvatarRadiusHelper.computeRadiusPx(52, 100));
    }

    @Test
    public void persistedLegacyOutOfRangeAvatarRadiusClampsInsteadOfRevertingToDefault() {
        ConfigStores.InMemoryConfigStore store = stores.computeIfAbsent(
                ConfigStores.STORE_MAIN, ConfigStores.InMemoryConfigStore::new);

        // Persisted legacy negative radius (-1) must clamp to 0 (square), NOT fall back to 28 (circle).
        store.putInt(AvatarConfig.KEY_AVATAR_RADIUS, -1);
        assertEquals(0, AvatarConfig.getAvatarRadiusDp());
        assertEquals(0, AvatarRadiusHelper.getConfiguredRadiusDp());
        assertEquals(0, AvatarRadiusHelper.computeRadiusPx(52, AvatarRadiusHelper.getConfiguredRadiusDp()));

        // Running migration clamps persisted -1 to 0 in place so raw ConfigKey.get() also reads 0.
        AppearanceConfig.migrateLegacy(true);
        assertEquals(0, store.getInt(AvatarConfig.KEY_AVATAR_RADIUS, -99));
        assertEquals(Integer.valueOf(0), AvatarConfig.AVATAR_RADIUS.get());

        // Persisted value above max (99) clamps to 28 and migrates cleanly.
        store.putInt(AvatarConfig.KEY_AVATAR_RADIUS, 99);
        assertEquals(28, AvatarConfig.getAvatarRadiusDp());
        AppearanceConfig.migrateLegacy(true);
        assertEquals(28, store.getInt(AvatarConfig.KEY_AVATAR_RADIUS, -99));

        // Corrupted non-integer value falls back safely to default 28 without throwing.
        store.putString(AvatarConfig.KEY_AVATAR_RADIUS, "corrupted");
        assertEquals(28, AvatarConfig.getAvatarRadiusDp());
        AppearanceConfig.migrateLegacy(true);
        assertEquals(28, AvatarConfig.getAvatarRadiusDp());

        // Strict backup import validation still rejects out-of-range values (-1 / 99).
        JsonObject invalid = JsonParser.parseString("{\"nkmrcfg\":{\"AvatarRadius\":-1}}").getAsJsonObject();
        Map<String, Object> rejected = SettingsBackupCodec.decodeImport(
                invalid, Collections.emptyMap(), LegacyConfigPolicies.getDeviceSpecificPushKeys(), "PushServiceType"
        ).get(ConfigStores.STORE_MAIN);
        assertTrue(rejected.isEmpty());
    }

    @Test
    public void bottomBarDisplayModeWinsOverStaleLegacyHideFlagOnRestoreAndMigration() {
        ConfigStores.InMemoryConfigStore store = stores.computeIfAbsent(
                ConfigStores.STORE_MAIN, ConfigStores.InMemoryConfigStore::new);

        // Device originally hid bottom bar completely.
        MainTabsHelper.setDisplayMode(NavigationConfig.DISPLAY_MODE_HIDE);
        assertTrue(NavigationConfig.HIDE_BOTTOM_NAVIGATION_BAR.get());
        assertTrue(MainTabsHelper.isBottomBarHidden());

        // 1. Backup carries ONLY MainTabsDisplayMode=1 (hide on scroll).
        JsonObject partialBackup = JsonParser.parseString(
                "{\"nkmrcfg\":{\"MainTabsDisplayMode\":1}}").getAsJsonObject();
        SettingsBackupCodec.ImportPlan plan = SettingsBackupCodec.planImport(
                partialBackup,
                Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                "PushServiceType",
                sp -> ConfigStores.STORE_MAIN.equals(sp) ? store.getAll() : Collections.emptyMap()
        );
        Map<String, Object> restored = plan.decodedByStore.get(ConfigStores.STORE_MAIN);
        assertEquals(Integer.valueOf(NavigationConfig.DISPLAY_MODE_HIDE_ON_SCROLL),
                restored.get(NavigationConfig.KEY_MAIN_TABS_DISPLAY_MODE));
        assertEquals(Boolean.FALSE, restored.get(NavigationConfig.KEY_HIDE_BOTTOM_NAVIGATION_BAR));

        // Apply plan to store and verify both new & legacy flags agree.
        applyDecodedToStore(store, restored);
        assertEquals(NavigationConfig.DISPLAY_MODE_HIDE_ON_SCROLL, MainTabsHelper.getDisplayMode());
        assertFalse(NavigationConfig.HIDE_BOTTOM_NAVIGATION_BAR.get());
        assertFalse(MainTabsHelper.isBottomBarHidden());
        assertTrue(MainTabsHelper.isHideOnScroll());

        // 2. Conflicting backup (MainTabsDisplayMode=1 + HideBottomNavigationBar=true): valid new mode wins.
        JsonObject conflictingBackup = JsonParser.parseString(
                "{\"nkmrcfg\":{\"MainTabsDisplayMode\":1,\"HideBottomNavigationBar\":true}}").getAsJsonObject();
        Map<String, Object> resolvedConflict = SettingsBackupCodec.planImport(
                conflictingBackup,
                Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                "PushServiceType",
                sp -> Collections.emptyMap()
        ).decodedByStore.get(ConfigStores.STORE_MAIN);
        assertEquals(Integer.valueOf(1), resolvedConflict.get(NavigationConfig.KEY_MAIN_TABS_DISPLAY_MODE));
        assertEquals(Boolean.FALSE, resolvedConflict.get(NavigationConfig.KEY_HIDE_BOTTOM_NAVIGATION_BAR));

        // 3. Legacy-only backup with HideBottomNavigationBar=true derives MainTabsDisplayMode=2.
        JsonObject legacyHideOnly = JsonParser.parseString(
                "{\"nkmrcfg\":{\"HideBottomNavigationBar\":true}}").getAsJsonObject();
        Map<String, Object> derivedHide = SettingsBackupCodec.planImport(
                legacyHideOnly,
                Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                "PushServiceType",
                sp -> Collections.emptyMap()
        ).decodedByStore.get(ConfigStores.STORE_MAIN);
        assertEquals(Integer.valueOf(NavigationConfig.DISPLAY_MODE_HIDE),
                derivedHide.get(NavigationConfig.KEY_MAIN_TABS_DISPLAY_MODE));
        assertEquals(Boolean.TRUE, derivedHide.get(NavigationConfig.KEY_HIDE_BOTTOM_NAVIGATION_BAR));

        // 4. Even if store was directly corrupted with conflicting pair before migration,
        // isBottomBarHidden() and migrateLegacy() prioritize the valid new display mode.
        store.putInt(NavigationConfig.KEY_MAIN_TABS_DISPLAY_MODE, NavigationConfig.DISPLAY_MODE_HIDE_ON_SCROLL);
        store.putBoolean(NavigationConfig.KEY_HIDE_BOTTOM_NAVIGATION_BAR, true);
        assertFalse(MainTabsHelper.isBottomBarHidden());
        assertTrue(MainTabsHelper.isHideOnScroll());
        NavigationConfig.migrateLegacy();
        assertFalse(NavigationConfig.HIDE_BOTTOM_NAVIGATION_BAR.get());
    }

    @Test
    public void hiddenTabsAndHideContactsReconcileBidirectionallyOnImport() {
        ConfigStores.InMemoryConfigStore store = stores.computeIfAbsent(
                ConfigStores.STORE_MAIN, ConfigStores.InMemoryConfigStore::new);
        MainTabsHelper.setTabVisible(MainTabsHelper.TAB_CONTACTS, false);
        assertTrue(NavigationConfig.MAIN_TABS_HIDE_CONTACTS.get());

        // Importing MainTabsHidden="calls" (contacts visible) must flip legacy MainTabsHideContacts=false.
        JsonObject showContactsBackup = JsonParser.parseString(
                "{\"nkmrcfg\":{\"MainTabsHidden\":\"calls\"}}").getAsJsonObject();
        Map<String, Object> restored = SettingsBackupCodec.planImport(
                showContactsBackup,
                Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                "PushServiceType",
                sp -> ConfigStores.STORE_MAIN.equals(sp) ? store.getAll() : Collections.emptyMap()
        ).decodedByStore.get(ConfigStores.STORE_MAIN);
        assertEquals("calls", restored.get(NavigationConfig.KEY_MAIN_TABS_HIDDEN));
        assertEquals(Boolean.FALSE, restored.get(NavigationConfig.KEY_MAIN_TABS_HIDE_CONTACTS));

        // Importing legacy MainTabsHideContacts=true without MainTabsHidden derives "contacts,calls".
        JsonObject legacyContactsOnly = JsonParser.parseString(
                "{\"nkmrcfg\":{\"MainTabsHideContacts\":true}}").getAsJsonObject();
        Map<String, Object> derived = SettingsBackupCodec.planImport(
                legacyContactsOnly,
                Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                "PushServiceType",
                sp -> Collections.singletonMap(NavigationConfig.KEY_MAIN_TABS_HIDDEN, "calls")
        ).decodedByStore.get(ConfigStores.STORE_MAIN);
        assertEquals("contacts,calls", derived.get(NavigationConfig.KEY_MAIN_TABS_HIDDEN));
        assertEquals(Boolean.TRUE, derived.get(NavigationConfig.KEY_MAIN_TABS_HIDE_CONTACTS));
    }

    @Test
    public void centerActionBarTitlePairsReconcileSafelyOnImport() {
        // Legacy backup with CenterActionBarTitle=false + CenterActionBarTitleType=1 must stay OFF (0).
        JsonObject legacyOffBackup = JsonParser.parseString(
                "{\"nkmrcfg\":{\"CenterActionBarTitle\":false,\"CenterActionBarTitleType\":1}}").getAsJsonObject();
        Map<String, Object> restoredOff = SettingsBackupCodec.planImport(
                legacyOffBackup,
                Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                "PushServiceType",
                sp -> Collections.emptyMap()
        ).decodedByStore.get(ConfigStores.STORE_MAIN);
        assertEquals(Integer.valueOf(DialogAppearanceConfig.CENTER_TITLE_OFF),
                restoredOff.get(DialogAppearanceConfig.KEY_CENTER_ACTION_BAR_TITLE_TYPE));
        assertEquals(Boolean.FALSE, restoredOff.get(DialogAppearanceConfig.KEY_CENTER_ACTION_BAR_TITLE));

        // Backup with only CenterActionBarTitleType=2 derives CenterActionBarTitle=true.
        JsonObject typeOnlyBackup = JsonParser.parseString(
                "{\"nkmrcfg\":{\"CenterActionBarTitleType\":2}}").getAsJsonObject();
        Map<String, Object> restoredSettingsOnly = SettingsBackupCodec.planImport(
                typeOnlyBackup,
                Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                "PushServiceType",
                sp -> Collections.singletonMap(DialogAppearanceConfig.KEY_CENTER_ACTION_BAR_TITLE, false)
        ).decodedByStore.get(ConfigStores.STORE_MAIN);
        assertEquals(Integer.valueOf(DialogAppearanceConfig.CENTER_TITLE_SETTINGS_ONLY),
                restoredSettingsOnly.get(DialogAppearanceConfig.KEY_CENTER_ACTION_BAR_TITLE_TYPE));
        assertEquals(Boolean.TRUE, restoredSettingsOnly.get(DialogAppearanceConfig.KEY_CENTER_ACTION_BAR_TITLE));

        // Backup with only CenterActionBarTitle=false derives CenterActionBarTitleType=0.
        JsonObject boolOffOnly = JsonParser.parseString(
                "{\"nkmrcfg\":{\"CenterActionBarTitle\":false}}").getAsJsonObject();
        Map<String, Object> derivedOff = SettingsBackupCodec.planImport(
                boolOffOnly,
                Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                "PushServiceType",
                sp -> Collections.singletonMap(DialogAppearanceConfig.KEY_CENTER_ACTION_BAR_TITLE_TYPE, 2)
        ).decodedByStore.get(ConfigStores.STORE_MAIN);
        assertEquals(Integer.valueOf(DialogAppearanceConfig.CENTER_TITLE_OFF),
                derivedOff.get(DialogAppearanceConfig.KEY_CENTER_ACTION_BAR_TITLE_TYPE));
        assertEquals(Boolean.FALSE, derivedOff.get(DialogAppearanceConfig.KEY_CENTER_ACTION_BAR_TITLE));
    }

    private static void applyDecodedToStore(
            ConfigStores.InMemoryConfigStore store,
            Map<String, Object> values
    ) {
        store.edit(editor -> {
            for (Map.Entry<String, Object> entry : values.entrySet()) {
                Object v = entry.getValue();
                if (v instanceof Boolean b) {
                    editor.putBoolean(entry.getKey(), b);
                } else if (v instanceof Integer i) {
                    editor.putInt(entry.getKey(), i);
                } else if (v instanceof Long l) {
                    editor.putLong(entry.getKey(), l);
                } else if (v instanceof Float f) {
                    editor.putFloat(entry.getKey(), f);
                } else if (v instanceof String s) {
                    editor.putString(entry.getKey(), s);
                }
            }
        });
    }
}
