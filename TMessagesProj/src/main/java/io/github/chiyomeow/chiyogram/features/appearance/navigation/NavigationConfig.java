package io.github.chiyomeow.chiyogram.features.appearance.navigation;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStore;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;

/**
 * Bottom navigation bar, news tab, and main settings menu preferences persisted in {@code nkmrcfg}.
 */
public final class NavigationConfig {

    public static final int DISPLAY_MODE_SHOW = 0;
    public static final int DISPLAY_MODE_HIDE_ON_SCROLL = 1;
    public static final int DISPLAY_MODE_HIDE = 2;

    public static final String DEFAULT_MAIN_TABS_ORDER = "chats,contacts,calls,settings,profile";
    public static final String DEFAULT_MAIN_TABS_HIDDEN = "calls";
    public static final String LEGACY_HIDDEN_WITH_CONTACTS = "contacts,calls";

    public static final String KEY_MAIN_TABS_ORDER = "MainTabsOrder";
    public static final String KEY_MAIN_TABS_HIDDEN = "MainTabsHidden";
    public static final String KEY_MAIN_TABS_HIDE_CONTACTS = "MainTabsHideContacts";
    public static final String KEY_MAIN_TABS_HIDE_TITLES = "MainTabsHideTitles";
    public static final String KEY_MAIN_TABS_DISPLAY_MODE = "MainTabsDisplayMode";
    public static final String KEY_HIDE_BOTTOM_NAVIGATION_BAR = "HideBottomNavigationBar";
    public static final String KEY_DISABLE_NEWS_FEED = "DisableNewsFeed";
    public static final String KEY_SHOW_STICKERS_ROW_TOPLEVEL = "ShowStickersRowToplevel";
    public static final String KEY_HIDE_PREMIUM_SECTION = "HidePremiumSection";
    public static final String KEY_HIDE_HELP_SECTION = "HideHelpSection";

    public static final ConfigKey.StringKey MAIN_TABS_ORDER = ConfigKey.stringKey(
            ConfigStores.STORE_MAIN,
            KEY_MAIN_TABS_ORDER,
            DEFAULT_MAIN_TABS_ORDER,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            null
    );

    public static final ConfigKey.StringKey MAIN_TABS_HIDDEN = ConfigKey.stringKey(
            ConfigStores.STORE_MAIN,
            KEY_MAIN_TABS_HIDDEN,
            DEFAULT_MAIN_TABS_HIDDEN,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            null
    );

    public static final ConfigKey.BooleanKey MAIN_TABS_HIDE_CONTACTS = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_MAIN_TABS_HIDE_CONTACTS,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey MAIN_TABS_HIDE_TITLES = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_MAIN_TABS_HIDE_TITLES,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.IntKey MAIN_TABS_DISPLAY_MODE = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            KEY_MAIN_TABS_DISPLAY_MODE,
            DISPLAY_MODE_SHOW,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            v -> v >= DISPLAY_MODE_SHOW && v <= DISPLAY_MODE_HIDE
    );

    public static final ConfigKey.BooleanKey HIDE_BOTTOM_NAVIGATION_BAR = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_HIDE_BOTTOM_NAVIGATION_BAR,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey DISABLE_NEWS_FEED = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_DISABLE_NEWS_FEED,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey SHOW_STICKERS_ROW_TOPLEVEL = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_SHOW_STICKERS_ROW_TOPLEVEL,
            true,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey HIDE_PREMIUM_SECTION = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_HIDE_PREMIUM_SECTION,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey HIDE_HELP_SECTION = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_HIDE_HELP_SECTION,
            true,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final List<ConfigKey<?>> ALL_KEYS = Collections.unmodifiableList(Arrays.asList(
            MAIN_TABS_ORDER,
            MAIN_TABS_HIDDEN,
            MAIN_TABS_HIDE_CONTACTS,
            MAIN_TABS_HIDE_TITLES,
            MAIN_TABS_DISPLAY_MODE,
            HIDE_BOTTOM_NAVIGATION_BAR,
            DISABLE_NEWS_FEED,
            SHOW_STICKERS_ROW_TOPLEVEL,
            HIDE_PREMIUM_SECTION,
            HIDE_HELP_SECTION
    ));

    private NavigationConfig() {
    }

    public static void registerAll() {
        for (ConfigKey<?> key : ALL_KEYS) {
            ConfigRegistry.register(key);
        }
    }

    public static void migrateLegacy() {
        ConfigStore store = ConfigStores.get(ConfigStores.STORE_MAIN);
        if (!store.contains(KEY_MAIN_TABS_HIDDEN) && store.getBoolean(KEY_MAIN_TABS_HIDE_CONTACTS, false)) {
            MAIN_TABS_HIDDEN.set(LEGACY_HIDDEN_WITH_CONTACTS);
        }
        if (!store.contains(KEY_MAIN_TABS_DISPLAY_MODE) && store.getBoolean(KEY_HIDE_BOTTOM_NAVIGATION_BAR, false)) {
            MAIN_TABS_DISPLAY_MODE.set(DISPLAY_MODE_HIDE);
        }
    }

    public static int getEffectiveDisplayMode() {
        ConfigStore store = ConfigStores.get(ConfigStores.STORE_MAIN);
        if (!store.contains(KEY_MAIN_TABS_DISPLAY_MODE)) {
            return HIDE_BOTTOM_NAVIGATION_BAR.get() ? DISPLAY_MODE_HIDE : DISPLAY_MODE_SHOW;
        }
        int mode = store.getInt(KEY_MAIN_TABS_DISPLAY_MODE, DISPLAY_MODE_SHOW);
        if (mode < DISPLAY_MODE_SHOW || mode > DISPLAY_MODE_HIDE) {
            return HIDE_BOTTOM_NAVIGATION_BAR.get() ? DISPLAY_MODE_HIDE : DISPLAY_MODE_SHOW;
        }
        return mode;
    }

    public static void setDisplayMode(int mode) {
        int normalized = (mode < DISPLAY_MODE_SHOW || mode > DISPLAY_MODE_HIDE) ? DISPLAY_MODE_SHOW : mode;
        MAIN_TABS_DISPLAY_MODE.set(normalized);
        HIDE_BOTTOM_NAVIGATION_BAR.set(normalized == DISPLAY_MODE_HIDE);
    }

    public static boolean isBottomBarHidden() {
        return getEffectiveDisplayMode() == DISPLAY_MODE_HIDE || HIDE_BOTTOM_NAVIGATION_BAR.get();
    }

    public static boolean isHideOnScroll() {
        return getEffectiveDisplayMode() == DISPLAY_MODE_HIDE_ON_SCROLL && !isBottomBarHidden();
    }

    public static String getEffectiveHiddenTabsRaw() {
        ConfigStore store = ConfigStores.get(ConfigStores.STORE_MAIN);
        if (!store.contains(KEY_MAIN_TABS_HIDDEN) && store.getBoolean(KEY_MAIN_TABS_HIDE_CONTACTS, false)) {
            return LEGACY_HIDDEN_WITH_CONTACTS;
        }
        return MAIN_TABS_HIDDEN.get();
    }
}
