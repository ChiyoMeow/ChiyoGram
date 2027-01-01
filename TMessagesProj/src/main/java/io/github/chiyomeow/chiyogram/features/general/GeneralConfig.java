package io.github.chiyomeow.chiyogram.features.general;

import androidx.annotation.Nullable;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStore;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;

/**
 * Configuration keys and legacy migration rules for General settings.
 *
 * <p>Preserves all legacy {@code nkmrcfg} keys, safe download subfolder validation, and the
 * {@code ShowIdAndDc=false -> IdDcType=0} compatibility migration.
 */
public final class GeneralConfig {

    public static final int ID_TYPE_HIDDEN = 0;
    public static final int ID_TYPE_API = 1;
    public static final int ID_TYPE_BOT_API = 2;

    public static final String DEFAULT_CUSTOM_SAVE_PATH = "ChiyoGram";
    private static final Pattern SAFE_CUSTOM_SAVE_PATH_PATTERN =
            Pattern.compile("^(?!\\.{1,2}$)[A-Za-z0-9._ -]{1,255}$");

    public static final String KEY_DISABLE_NUMBER_ROUNDING = "DisableNumberRounding";
    public static final String KEY_PREFER_COMMON_GROUPS_TAB = "PreferCommonGroupsTab";
    public static final String KEY_USE_PERSIAN_CALENDAR = "UsePersianCalendar";
    public static final String KEY_DISPLAY_PERSIAN_CALENDAR_BY_LATIN = "DisplayPersianCalendarByLatin";
    public static final String KEY_LEGACY_SHOW_ID_AND_DC = "ShowIdAndDc";
    public static final String KEY_ID_DC_TYPE = "IdDcType";
    public static final String KEY_NAME_ORDER = "NameOrder";
    public static final String KEY_SAVE_TO_CHAT_SUBFOLDER = "SaveToChatSubfolder";
    public static final String KEY_CUSTOM_SAVE_PATH = "customSavePath";
    public static final String KEY_DEFAULT_HLS_VIDEO_QUALITY = "DefaultHlsVideoQuality";
    public static final String KEY_USE_OSMDROID_MAP = "useOSMDroidMap";
    public static final String KEY_MAP_DRIFTING_FIX_FOR_GOOGLE_MAPS = "mapDriftingFixForGoogleMaps";
    public static final String KEY_MAP_PREVIEW_PROVIDER = "MapPreviewProvider";
    public static final String KEY_HIDE_PHONE = "HidePhone";
    public static final String KEY_DISABLE_SYSTEM_ACCOUNT = "DisableSystemAccount";
    public static final String KEY_DISABLE_NOTIFICATION_BUBBLES = "disableNotificationBubbles";
    public static final String KEY_DISABLE_IN_APP_BROWSER_GESTURES = "DisableInAppBrowserGestures";
    public static final String KEY_CACHE_PATH = "cache_path";

    public static final ConfigKey.BooleanKey DISABLE_NUMBER_ROUNDING = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_DISABLE_NUMBER_ROUNDING,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey PREFER_COMMON_GROUPS_TAB = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_PREFER_COMMON_GROUPS_TAB,
            true,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey USE_PERSIAN_CALENDAR = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_USE_PERSIAN_CALENDAR,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey DISPLAY_PERSIAN_CALENDAR_BY_LATIN = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_DISPLAY_PERSIAN_CALENDAR_BY_LATIN,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.IntKey ID_DC_TYPE = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            KEY_ID_DC_TYPE,
            ID_TYPE_API,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            v -> v != null && v >= ID_TYPE_HIDDEN && v <= ID_TYPE_BOT_API
    );

    public static final ConfigKey.IntKey NAME_ORDER = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            KEY_NAME_ORDER,
            1,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            v -> v != null && (v == 0 || v == 1)
    );

    public static final ConfigKey.BooleanKey SAVE_TO_CHAT_SUBFOLDER = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_SAVE_TO_CHAT_SUBFOLDER,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.StringKey CUSTOM_SAVE_PATH = ConfigKey.stringKey(
            ConfigStores.STORE_MAIN,
            KEY_CUSTOM_SAVE_PATH,
            DEFAULT_CUSTOM_SAVE_PATH,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            GeneralConfig::isSafeCustomSavePath
    );

    public static final ConfigKey.IntKey DEFAULT_HLS_VIDEO_QUALITY = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            KEY_DEFAULT_HLS_VIDEO_QUALITY,
            0,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            v -> v != null && v >= 0 && v <= 5
    );

    public static final ConfigKey.BooleanKey USE_OSMDROID_MAP = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_USE_OSMDROID_MAP,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey MAP_DRIFTING_FIX_FOR_GOOGLE_MAPS = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_MAP_DRIFTING_FIX_FOR_GOOGLE_MAPS,
            true,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.IntKey MAP_PREVIEW_PROVIDER = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            KEY_MAP_PREVIEW_PROVIDER,
            0,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            v -> v != null && v >= 0 && v <= 2
    );

    public static final ConfigKey.BooleanKey HIDE_PHONE = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_HIDE_PHONE,
            true,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey DISABLE_SYSTEM_ACCOUNT = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_DISABLE_SYSTEM_ACCOUNT,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey DISABLE_NOTIFICATION_BUBBLES = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_DISABLE_NOTIFICATION_BUBBLES,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey DISABLE_IN_APP_BROWSER_GESTURES = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_DISABLE_IN_APP_BROWSER_GESTURES,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    /**
     * Device-local legacy cache migration path read by {@code FilesMigrationService}.
     * Marked {@link BackupPolicy#DEVICE_ONLY} so cross-device backup imports never overwrite a
     * device's local filesystem path while preserving local upgrades.
     */
    public static final ConfigKey.StringKey CACHE_PATH = ConfigKey.stringKey(
            ConfigStores.STORE_MAIN,
            KEY_CACHE_PATH,
            "",
            BackupPolicy.DEVICE_ONLY,
            ConfigScope.DEVICE,
            null
    );

    public static final List<ConfigKey<?>> ALL_KEYS = Collections.unmodifiableList(Arrays.asList(
            DISABLE_NUMBER_ROUNDING,
            PREFER_COMMON_GROUPS_TAB,
            USE_PERSIAN_CALENDAR,
            DISPLAY_PERSIAN_CALENDAR_BY_LATIN,
            ID_DC_TYPE,
            NAME_ORDER,
            SAVE_TO_CHAT_SUBFOLDER,
            CUSTOM_SAVE_PATH,
            DEFAULT_HLS_VIDEO_QUALITY,
            USE_OSMDROID_MAP,
            MAP_DRIFTING_FIX_FOR_GOOGLE_MAPS,
            MAP_PREVIEW_PROVIDER,
            HIDE_PHONE,
            DISABLE_SYSTEM_ACCOUNT,
            DISABLE_NOTIFICATION_BUBBLES,
            DISABLE_IN_APP_BROWSER_GESTURES,
            CACHE_PATH
    ));

    private GeneralConfig() {
    }

    public static void registerAll() {
        PushServiceCoordinator.registerAll();
        for (ConfigKey<?> key : ALL_KEYS) {
            ConfigRegistry.register(key);
        }
    }

    /**
     * Migrates legacy {@code ShowIdAndDc=false} into {@code IdDcType=0} when {@code IdDcType} has
     * not yet been written explicitly.
     */
    public static void migrateLegacy() {
        ConfigStore store = ConfigStores.main();
        if (!store.contains(KEY_ID_DC_TYPE) && !store.getBoolean(KEY_LEGACY_SHOW_ID_AND_DC, true)) {
            ID_DC_TYPE.set(ID_TYPE_HIDDEN);
        }
    }

    /**
     * Reconciles legacy {@code ShowIdAndDc} backups during settings import when {@code IdDcType}
     * is absent from the imported payload.
     */
    public static void reconcileImportedPreferences(
            @Nullable Map<String, Object> importedNeko,
            @Nullable Map<String, ?> existingNeko
    ) {
        if (importedNeko == null) {
            return;
        }
        if (!importedNeko.containsKey(KEY_ID_DC_TYPE)
                && Boolean.FALSE.equals(importedNeko.get(KEY_LEGACY_SHOW_ID_AND_DC))) {
            importedNeko.put(KEY_ID_DC_TYPE, ID_TYPE_HIDDEN);
        }
    }

    public static boolean fixDriftingForGoogleMaps() {
        return !USE_OSMDROID_MAP.get() && MAP_DRIFTING_FIX_FOR_GOOGLE_MAPS.get();
    }

    public static boolean isSafeCustomSavePath(@Nullable String value) {
        if (value == null) {
            return false;
        }
        String normalized = value.trim();
        return normalized.isEmpty() || SAFE_CUSTOM_SAVE_PATH_PATTERN.matcher(normalized).matches();
    }

    public static String sanitizeCustomSavePath(@Nullable String input) {
        if (input == null || input.isEmpty()) {
            return "";
        }
        String normalized = input.trim();
        if (normalized.isEmpty()) {
            return "";
        }
        if (SAFE_CUSTOM_SAVE_PATH_PATTERN.matcher(normalized).matches()) {
            return normalized;
        }
        return DEFAULT_CUSTOM_SAVE_PATH;
    }

    public static boolean shouldShowCustomSavePathInputError(@Nullable String input, @Nullable String output) {
        if (input == null || input.isEmpty()) {
            return false;
        }
        String normalized = input.trim();
        if (normalized.isEmpty()) {
            return false;
        }
        return !normalized.equals(output);
    }
}
