package io.github.chiyomeow.chiyogram.features.appearance.dialogs;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStore;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;

/**
 * Dialog list, action bar, folder tabs, FAB, and message menu appearance preferences
 * persisted in {@code nkmrcfg}.
 */
public final class DialogAppearanceConfig {

    public static final int DECORATION_DEPENDS_ON_DATE = 0;
    public static final int DECORATION_SNOWFLAKES = 1;
    public static final int DECORATION_FIREWORKS = 2;
    public static final int DECORATION_NONE = 3;

    public static final int CENTER_TITLE_OFF = 0;
    public static final int CENTER_TITLE_ALWAYS = 1;
    public static final int CENTER_TITLE_SETTINGS_ONLY = 2;
    public static final int CENTER_TITLE_CHATS_ONLY = 3;

    public static final int TAB_TITLE_TEXT = 0;
    public static final int TAB_TITLE_ICON = 1;
    public static final int TAB_TITLE_MIX = 2;

    public static final int UNREAD_EXCLUDE_NONE = 0;
    public static final int UNREAD_EXCLUDE_MUTED = 1;
    public static final int UNREAD_EXCLUDE_ALL = 2;

    public static final String DEFAULT_CUSTOM_TITLE = "ChiyoGram";

    public static final String KEY_ACTION_BAR_DECORATION = "ActionBarDecoration";
    public static final String KEY_CUSTOM_TITLE = "CustomTitle";
    public static final String KEY_CUSTOM_TITLE_USER_NAME = "CustomTitleUserName";
    public static final String KEY_FOLDER_NAME_AS_TITLE = "FolderNameAsTitle";
    public static final String KEY_CENTER_ACTION_BAR_TITLE = "CenterActionBarTitle";
    public static final String KEY_CENTER_ACTION_BAR_TITLE_TYPE = "CenterActionBarTitleType";
    public static final String KEY_ADAPTIVE_TITLE_GLASS_WIDTH = "AdaptiveTitleGlassWidth";
    public static final String KEY_SORT_BY_UNREAD = "SortByUnread";
    public static final String KEY_HIDE_DIALOGS_SEARCH_FIELD = "HideDialogsSearchField";
    public static final String KEY_MEDIA_PREVIEW = "MediaPreview";
    public static final String KEY_SHOW_AVATAR_IN_MESSAGE_PREVIEW = "ShowAvatarInMessagePreview";
    public static final String KEY_DISABLE_BOT_OPEN_BUTTON = "DisableBotOpenButton";
    public static final String KEY_HIDE_ALL_TAB = "HideAllTab";
    public static final String KEY_TAB_TITLE_TYPE = "TabTitleType";
    public static final String KEY_FOLDER_TABS_AT_BOTTOM = "FolderTabsAtBottom";
    public static final String KEY_FOLDER_TAB_INDICATOR_STROKE = "FolderTabIndicatorStroke";
    public static final String KEY_IGNORE_UNREAD_COUNT = "IgnoreUnreadCount";
    public static final String KEY_HIDE_ARCHIVE = "HideArchive";
    public static final String KEY_OPEN_ARCHIVE_ON_PULL = "OpenArchiveOnPull";
    public static final String KEY_DO_NOT_UNARCHIVE_BY_SWIPE = "DoNotUnarchiveBySwipe";
    public static final String KEY_FAB_STYLE_SQUARE = "FabStyleSquare";
    public static final String KEY_DISABLE_DIALOGS_FLOATING_BUTTON = "DisableDialogsFloatingButton";
    public static final String KEY_GROUPED_MESSAGE_MENU = "GroupedMessageMenu";

    public static final String LEGACY_KEY_IGNORE_FOLDER_COUNT = "IgnoreFolderCount";
    public static final String LEGACY_KEY_IGNORE_MUTED_COUNT = "IgnoreMutedCount";

    public static final ConfigKey.IntKey ACTION_BAR_DECORATION = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            KEY_ACTION_BAR_DECORATION,
            DECORATION_DEPENDS_ON_DATE,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            v -> v >= DECORATION_DEPENDS_ON_DATE && v <= DECORATION_NONE
    );

    public static final ConfigKey.StringKey CUSTOM_TITLE = ConfigKey.stringKey(
            ConfigStores.STORE_MAIN,
            KEY_CUSTOM_TITLE,
            DEFAULT_CUSTOM_TITLE,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            null
    );

    public static final ConfigKey.BooleanKey CUSTOM_TITLE_USER_NAME = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_CUSTOM_TITLE_USER_NAME,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey FOLDER_NAME_AS_TITLE = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_FOLDER_NAME_AS_TITLE,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey CENTER_ACTION_BAR_TITLE = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_CENTER_ACTION_BAR_TITLE,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.IntKey CENTER_ACTION_BAR_TITLE_TYPE = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            KEY_CENTER_ACTION_BAR_TITLE_TYPE,
            CENTER_TITLE_ALWAYS,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            v -> v >= CENTER_TITLE_OFF && v <= CENTER_TITLE_CHATS_ONLY
    );

    public static final ConfigKey.BooleanKey ADAPTIVE_TITLE_GLASS_WIDTH = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_ADAPTIVE_TITLE_GLASS_WIDTH,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey SORT_BY_UNREAD = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_SORT_BY_UNREAD,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey HIDE_DIALOGS_SEARCH_FIELD = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_HIDE_DIALOGS_SEARCH_FIELD,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey MEDIA_PREVIEW = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_MEDIA_PREVIEW,
            true,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey SHOW_AVATAR_IN_MESSAGE_PREVIEW = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_SHOW_AVATAR_IN_MESSAGE_PREVIEW,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey DISABLE_BOT_OPEN_BUTTON = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_DISABLE_BOT_OPEN_BUTTON,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey HIDE_ALL_TAB = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_HIDE_ALL_TAB,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.IntKey TAB_TITLE_TYPE = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            KEY_TAB_TITLE_TYPE,
            TAB_TITLE_TEXT,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            v -> v >= TAB_TITLE_TEXT && v <= TAB_TITLE_MIX
    );

    public static final ConfigKey.BooleanKey FOLDER_TABS_AT_BOTTOM = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_FOLDER_TABS_AT_BOTTOM,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey FOLDER_TAB_INDICATOR_STROKE = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_FOLDER_TAB_INDICATOR_STROKE,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.IntKey IGNORE_UNREAD_COUNT = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            KEY_IGNORE_UNREAD_COUNT,
            UNREAD_EXCLUDE_MUTED,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            v -> v >= UNREAD_EXCLUDE_NONE && v <= UNREAD_EXCLUDE_ALL
    );

    public static final ConfigKey.BooleanKey HIDE_ARCHIVE = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_HIDE_ARCHIVE,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey OPEN_ARCHIVE_ON_PULL = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_OPEN_ARCHIVE_ON_PULL,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey DO_NOT_UNARCHIVE_BY_SWIPE = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_DO_NOT_UNARCHIVE_BY_SWIPE,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey FAB_STYLE_SQUARE = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_FAB_STYLE_SQUARE,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey DISABLE_DIALOGS_FLOATING_BUTTON = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_DISABLE_DIALOGS_FLOATING_BUTTON,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey GROUPED_MESSAGE_MENU = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_GROUPED_MESSAGE_MENU,
            true,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final List<ConfigKey<?>> ALL_KEYS = Collections.unmodifiableList(Arrays.asList(
            ACTION_BAR_DECORATION,
            CUSTOM_TITLE,
            CUSTOM_TITLE_USER_NAME,
            FOLDER_NAME_AS_TITLE,
            CENTER_ACTION_BAR_TITLE,
            CENTER_ACTION_BAR_TITLE_TYPE,
            ADAPTIVE_TITLE_GLASS_WIDTH,
            SORT_BY_UNREAD,
            HIDE_DIALOGS_SEARCH_FIELD,
            MEDIA_PREVIEW,
            SHOW_AVATAR_IN_MESSAGE_PREVIEW,
            DISABLE_BOT_OPEN_BUTTON,
            HIDE_ALL_TAB,
            TAB_TITLE_TYPE,
            FOLDER_TABS_AT_BOTTOM,
            FOLDER_TAB_INDICATOR_STROKE,
            IGNORE_UNREAD_COUNT,
            HIDE_ARCHIVE,
            OPEN_ARCHIVE_ON_PULL,
            DO_NOT_UNARCHIVE_BY_SWIPE,
            FAB_STYLE_SQUARE,
            DISABLE_DIALOGS_FLOATING_BUTTON,
            GROUPED_MESSAGE_MENU
    ));

    private DialogAppearanceConfig() {
    }

    public static void registerAll() {
        for (ConfigKey<?> key : ALL_KEYS) {
            ConfigRegistry.register(key);
        }
    }

    public static void migrateLegacy() {
        ConfigStore store = ConfigStores.get(ConfigStores.STORE_MAIN);
        if (!store.contains(KEY_IGNORE_UNREAD_COUNT)) {
            int legacyDefault = resolveLegacyIgnoreUnreadCountDefault(store);
            if (legacyDefault != UNREAD_EXCLUDE_MUTED) {
                IGNORE_UNREAD_COUNT.set(legacyDefault);
            }
        }
    }

    public static int resolveLegacyIgnoreUnreadCountDefault(ConfigStore store) {
        if (store.getBoolean(LEGACY_KEY_IGNORE_FOLDER_COUNT, false)) {
            return UNREAD_EXCLUDE_ALL;
        }
        if (store.getBoolean(LEGACY_KEY_IGNORE_MUTED_COUNT, true)) {
            return UNREAD_EXCLUDE_MUTED;
        }
        return UNREAD_EXCLUDE_NONE;
    }

    public static int getIgnoreUnreadCount() {
        ConfigStore store = ConfigStores.get(ConfigStores.STORE_MAIN);
        if (!store.contains(KEY_IGNORE_UNREAD_COUNT)) {
            return resolveLegacyIgnoreUnreadCountDefault(store);
        }
        return IGNORE_UNREAD_COUNT.get();
    }

    public static String getEffectiveCustomTitle() {
        String value = CUSTOM_TITLE.get();
        return (value == null || value.isEmpty()) ? DEFAULT_CUSTOM_TITLE : value;
    }

    public static void setCustomTitle(String input) {
        String sanitized = (input == null || input.isEmpty()) ? DEFAULT_CUSTOM_TITLE : input;
        CUSTOM_TITLE.set(sanitized);
    }

    /**
     * Computes the effective ActionBar title centering mode without mutating persisted keys.
     *
     * <p>Because legacy {@code CenterActionBarTitle} defaults to {@code false} while
     * {@code CenterActionBarTitleType} defaults to {@code 1}, a {@code false} legacy boolean
     * MUST always resolve to {@link #CENTER_TITLE_OFF} ({@code 0}).
     */
    public static int getEffectiveCenterActionBarTitleType() {
        if (!CENTER_ACTION_BAR_TITLE.get()) {
            return CENTER_TITLE_OFF;
        }
        int type = CENTER_ACTION_BAR_TITLE_TYPE.get();
        if (type < CENTER_TITLE_OFF || type > CENTER_TITLE_CHATS_ONLY) {
            return CENTER_TITLE_ALWAYS;
        }
        return type;
    }

    /**
     * Persists an explicit user selection for ActionBar title centering, syncing both the
     * enum key and legacy boolean flag atomically in a single store batch edit.
     */
    public static void setCenterActionBarTitleType(int type) {
        int clamped = isValidCenterTitleType(type) ? type : CENTER_TITLE_OFF;
        ConfigStores.get(ConfigStores.STORE_MAIN).edit(editor -> {
            editor.putInt(KEY_CENTER_ACTION_BAR_TITLE_TYPE, clamped);
            editor.putBoolean(KEY_CENTER_ACTION_BAR_TITLE, clamped != CENTER_TITLE_OFF);
        });
    }

    public static boolean isValidCenterTitleType(int type) {
        return type >= CENTER_TITLE_OFF && type <= CENTER_TITLE_CHATS_ONLY;
    }

    /**
     * Reconciles {@code CenterActionBarTitleType} and legacy {@code CenterActionBarTitle}
     * during backup restore while preserving the legacy invariant that {@code false + 1} means OFF.
     */
    public static void reconcileImportedPreferences(
            Map<String, Object> imported,
            Map<String, ?> existing
    ) {
        if (imported == null) {
            return;
        }
        Object importedTypeObj = imported.get(KEY_CENTER_ACTION_BAR_TITLE_TYPE);
        Object importedBoolObj = imported.get(KEY_CENTER_ACTION_BAR_TITLE);
        boolean hasValidType = importedTypeObj instanceof Integer t && isValidCenterTitleType(t);
        boolean hasBool = importedBoolObj instanceof Boolean;

        if (hasValidType && hasBool) {
            int type = (Integer) importedTypeObj;
            boolean enabled = (Boolean) importedBoolObj;
            if (!enabled || type == CENTER_TITLE_OFF) {
                imported.put(KEY_CENTER_ACTION_BAR_TITLE_TYPE, CENTER_TITLE_OFF);
                imported.put(KEY_CENTER_ACTION_BAR_TITLE, false);
            }
        } else if (hasValidType) {
            int type = (Integer) importedTypeObj;
            imported.put(KEY_CENTER_ACTION_BAR_TITLE, type != CENTER_TITLE_OFF);
        } else if (hasBool) {
            boolean enabled = (Boolean) importedBoolObj;
            if (!enabled) {
                imported.put(KEY_CENTER_ACTION_BAR_TITLE_TYPE, CENTER_TITLE_OFF);
            } else {
                int derivedType = CENTER_TITLE_ALWAYS;
                if (existing != null
                        && existing.get(KEY_CENTER_ACTION_BAR_TITLE_TYPE) instanceof Integer existingType
                        && existingType >= CENTER_TITLE_ALWAYS
                        && existingType <= CENTER_TITLE_CHATS_ONLY) {
                    derivedType = existingType;
                }
                imported.put(KEY_CENTER_ACTION_BAR_TITLE_TYPE, derivedType);
            }
        }
    }

    public static boolean isSettingsTitleCentered() {
        int effective = getEffectiveCenterActionBarTitleType();
        return effective == CENTER_TITLE_ALWAYS || effective == CENTER_TITLE_SETTINGS_ONLY;
    }

    public static boolean isChatsTitleCentered() {
        int effective = getEffectiveCenterActionBarTitleType();
        return effective == CENTER_TITLE_ALWAYS || effective == CENTER_TITLE_CHATS_ONLY;
    }
}
