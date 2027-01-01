package io.github.chiyomeow.chiyogram.settings.backup.telegram;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.core.config.ConfigValueType;

/**
 * Explicit two-level backup/restore schema for Telegram Core's {@code SharedPreferences}
 * namespaces ({@code userconfing}, {@code mainconfig}, {@code themeconfig}).
 *
 * <p>Kept under {@code settings/backup/telegram} so Telegram's historical preference names,
 * exact value types, and security exclusions stay decoupled from {@code core/config} while
 * respecting the {@code settings -/-> integrations} layer boundary.
 */
public final class TelegramBackupSchema {

    public static final class KeySpec {
        public final ConfigValueType valueType;
        public final BackupPolicy backupPolicy;
        public final boolean localOnly;
        private final Predicate<Object> validator;

        public KeySpec(
                ConfigValueType valueType,
                BackupPolicy backupPolicy,
                boolean localOnly,
                Predicate<Object> validator
        ) {
            this.valueType = Objects.requireNonNull(valueType, "valueType");
            this.backupPolicy = Objects.requireNonNull(backupPolicy, "backupPolicy");
            this.localOnly = localOnly;
            this.validator = validator;
        }

        public boolean isValidValue(Object value) {
            if (value == null) {
                return false;
            }
            return validator == null || validator.test(value);
        }

        public boolean isRestorable() {
            return backupPolicy == BackupPolicy.NORMAL || backupPolicy == BackupPolicy.EXPLICIT_OPT_IN;
        }
    }

    private static final Map<String, KeySpec> USER_CONFIG_SCHEMA;
    private static final Map<String, KeySpec> MAIN_CONFIG_SCHEMA;
    private static final Map<String, KeySpec> THEME_CONFIG_STATIC_SCHEMA;

    private static final KeySpec THEME_ACCENTS_DATA_SPEC = normal(ConfigValueType.STRING, true, null);
    private static final KeySpec THEME_ACCENT_CURRENT_SPEC = normal(ConfigValueType.INT, true, null);
    private static final KeySpec THEME_WALLPAPER_OVERRIDE_SPEC = normal(ConfigValueType.STRING, true, null);
    private static final KeySpec THEME_REMOTE_HASH_SPEC = normal(ConfigValueType.LONG, true, null);
    private static final KeySpec THEME_LAST_LOADING_TIME_SPEC = normal(ConfigValueType.INT, true, null);

    static {
        Map<String, KeySpec> user = new LinkedHashMap<>();
        // Restorable user preferences (SharedConfig.java)
        user.put("saveIncomingPhotos", normal(ConfigValueType.BOOLEAN, false, null));
        user.put("autoLockIn", normal(ConfigValueType.INT, false, v -> ((Integer) v) >= 0));
        user.put("useFingerprint", normal(ConfigValueType.BOOLEAN, false, null));

        // Security-sensitive / device-local keys: explicitly NEVER exported or imported
        user.put("passcodeHash", blocked(ConfigValueType.STRING, BackupPolicy.NEVER));
        user.put("passcodeHash1", blocked(ConfigValueType.STRING, BackupPolicy.NEVER));
        user.put("passcodeSalt", blocked(ConfigValueType.STRING, BackupPolicy.NEVER));
        user.put("passcodeType", blocked(ConfigValueType.INT, BackupPolicy.NEVER));
        user.put("appLocked", blocked(ConfigValueType.BOOLEAN, BackupPolicy.NEVER));
        user.put("badPasscodeTries", blocked(ConfigValueType.INT, BackupPolicy.NEVER));
        user.put("passcodeRetryInMs", blocked(ConfigValueType.LONG, BackupPolicy.NEVER));
        user.put("pushString2", blocked(ConfigValueType.STRING, BackupPolicy.DEVICE_ONLY));
        user.put("pushType", blocked(ConfigValueType.INT, BackupPolicy.DEVICE_ONLY));
        user.put("pushStatSent", blocked(ConfigValueType.BOOLEAN, BackupPolicy.DEVICE_ONLY));
        user.put("pushAuthKey", blocked(ConfigValueType.STRING, BackupPolicy.NEVER));
        user.put("passportConfigJson", blocked(ConfigValueType.STRING, BackupPolicy.NEVER));
        user.put("passportConfigHash", blocked(ConfigValueType.INT, BackupPolicy.NEVER));
        USER_CONFIG_SCHEMA = Collections.unmodifiableMap(user);

        Map<String, KeySpec> main = new LinkedHashMap<>();
        // Physical preference keys verified against SharedConfig.java, Theme.java,
        // LocaleController.java, LiteMode.java, and SaveToGallerySettingsHelper.java.
        main.put("save_gallery", normal(ConfigValueType.BOOLEAN, false, null));
        main.put("autoplay_gif", normal(ConfigValueType.BOOLEAN, false, null));
        main.put("autoplay_video", normal(ConfigValueType.BOOLEAN, false, null));
        main.put("mapPreviewType", normal(ConfigValueType.INT, false, null));
        main.put("raise_to_listen", normal(ConfigValueType.BOOLEAN, false, null));
        main.put("raise_to_speak", normal(ConfigValueType.BOOLEAN, false, null));
        main.put("direct_share", normal(ConfigValueType.BOOLEAN, false, null));
        main.put("shuffleMusic", normal(ConfigValueType.BOOLEAN, false, null));
        main.put("playOrderReversed", normal(ConfigValueType.BOOLEAN, false, null));
        main.put("inappCamera", normal(ConfigValueType.BOOLEAN, false, null));
        main.put("repeatMode", normal(ConfigValueType.INT, false, null));
        main.put("fons_size", normal(ConfigValueType.INT, false, v -> ((Integer) v) >= 1 && ((Integer) v) <= 100));
        main.put("bubbleRadius", normal(ConfigValueType.INT, false, v -> ((Integer) v) >= 0 && ((Integer) v) <= 100));
        main.put("iv_font_size", normal(ConfigValueType.INT, false, v -> ((Integer) v) >= 1 && ((Integer) v) <= 100));
        main.put("allowBigEmoji", normal(ConfigValueType.BOOLEAN, false, null));
        main.put("useSystemEmoji", normal(ConfigValueType.BOOLEAN, false, null));
        main.put("useSystemBoldFont", normal(ConfigValueType.BOOLEAN, false, null));
        main.put("streamMedia", normal(ConfigValueType.BOOLEAN, false, null));
        main.put("saveStreamMedia", normal(ConfigValueType.BOOLEAN, false, null));
        main.put("smoothKeyboard2", normal(ConfigValueType.BOOLEAN, false, null));
        main.put("pauseMusicOnRecord", normal(ConfigValueType.BOOLEAN, false, null));
        main.put("streamAllVideo", normal(ConfigValueType.BOOLEAN, false, null));
        main.put("streamMkv", normal(ConfigValueType.BOOLEAN, false, null));
        main.put("suggestStickers", normal(ConfigValueType.INT, false, null));
        main.put("sortContactsByName", normal(ConfigValueType.BOOLEAN, false, null));
        main.put("sortFilesByName", normal(ConfigValueType.BOOLEAN, false, null));
        main.put("noSoundHintShowed", normal(ConfigValueType.BOOLEAN, false, null));
        main.put("directShareHash2", blocked(ConfigValueType.STRING, BackupPolicy.DEVICE_ONLY));
        main.put("useThreeLinesLayout", normal(ConfigValueType.BOOLEAN, false, null));
        main.put("archiveHidden", normal(ConfigValueType.BOOLEAN, false, null));
        main.put("distanceSystemType", normal(ConfigValueType.INT, false, null));
        main.put("loopStickers", normal(ConfigValueType.BOOLEAN, false, null));
        main.put("keep_media", normal(ConfigValueType.INT, false, null));
        main.put("lastKeepMediaCheckTime", normal(ConfigValueType.INT, false, null));
        main.put("searchMessagesAsListUsed", normal(ConfigValueType.BOOLEAN, false, null));
        main.put("stickersReorderingHintUsed", normal(ConfigValueType.BOOLEAN, false, null));
        main.put("textSelectionHintShows", normal(ConfigValueType.INT, false, null));
        main.put("scheduledOrNoSoundHintShows", normal(ConfigValueType.INT, false, null));
        main.put("lockRecordAudioVideoHint", normal(ConfigValueType.INT, false, null));
        main.put("disableVoiceAudioEffects", normal(ConfigValueType.BOOLEAN, false, null));
        main.put("ChatSwipeAction", normal(ConfigValueType.INT, false, null));
        main.put("selectedAutoNightType", normal(ConfigValueType.INT, false, null));
        main.put("autoNightScheduleByLocation", normal(ConfigValueType.BOOLEAN, false, null));
        main.put("autoNightBrighnessThreshold", normal(ConfigValueType.FLOAT, false, v -> ((Float) v) >= 0f && ((Float) v) <= 1f));
        main.put("autoNightDayStartTime", normal(ConfigValueType.INT, false, null));
        main.put("autoNightDayEndTime", normal(ConfigValueType.INT, false, null));
        main.put("autoNightSunriseTime", normal(ConfigValueType.INT, false, null));
        main.put("autoNightSunsetTime", normal(ConfigValueType.INT, false, null));
        main.put("autoNightCityName", blocked(ConfigValueType.STRING, BackupPolicy.DEVICE_ONLY));
        main.put("autoNightLocationLatitude3", blocked(ConfigValueType.LONG, BackupPolicy.DEVICE_ONLY));
        main.put("autoNightLocationLongitude3", blocked(ConfigValueType.LONG, BackupPolicy.DEVICE_ONLY));
        main.put("autoNightLastSunCheckDay", normal(ConfigValueType.INT, false, null));
        main.put("language", normal(ConfigValueType.STRING, false, null));
        main.put("photoHighQualityDefault", normal(ConfigValueType.BOOLEAN, false, null));
        main.put("theme", normal(ConfigValueType.STRING, true, null));
        main.put("nighttheme", normal(ConfigValueType.STRING, true, null));
        MAIN_CONFIG_SCHEMA = Collections.unmodifiableMap(main);

        Map<String, KeySpec> theme = new LinkedHashMap<>();
        // Static themeconfig keys verified against Theme.java and EmojiThemes.java
        theme.put("themes2", normal(ConfigValueType.STRING, true, null));
        theme.put("themes", normal(ConfigValueType.STRING, true, null));
        theme.put("remote_version", normal(ConfigValueType.INT, true, null));
        theme.put("lastLoadingCurrentThemeTime", normal(ConfigValueType.INT, true, null));
        theme.put("lastDayTheme", normal(ConfigValueType.STRING, true, null));
        theme.put("lastDarkTheme", normal(ConfigValueType.STRING, true, null));
        theme.put("lastDayCustomTheme", normal(ConfigValueType.STRING, true, null));
        theme.put("lastDayCustomThemeAccentId", normal(ConfigValueType.INT, true, null));
        theme.put("lastDarkCustomTheme", normal(ConfigValueType.STRING, true, null));
        theme.put("lastDarkCustomThemeAccentId", normal(ConfigValueType.INT, true, null));
        THEME_CONFIG_STATIC_SCHEMA = Collections.unmodifiableMap(theme);
    }

    private TelegramBackupSchema() {
    }

    private static KeySpec normal(ConfigValueType type, boolean localOnly, Predicate<Object> validator) {
        return new KeySpec(type, BackupPolicy.NORMAL, localOnly, validator);
    }

    private static KeySpec blocked(ConfigValueType type, BackupPolicy policy) {
        return new KeySpec(type, policy, false, null);
    }

    public static boolean isTelegramStore(String storeName) {
        return ConfigStores.STORE_TG_USER.equals(storeName)
                || ConfigStores.STORE_TG_MAIN.equals(storeName)
                || ConfigStores.STORE_TG_THEME.equals(storeName);
    }

    public static KeySpec findKeySpec(String storeName, String key) {
        if (storeName == null || key == null || key.isEmpty()) {
            return null;
        }
        if (ConfigStores.STORE_TG_USER.equals(storeName)) {
            return USER_CONFIG_SCHEMA.get(key);
        }
        if (ConfigStores.STORE_TG_MAIN.equals(storeName)) {
            return MAIN_CONFIG_SCHEMA.get(key);
        }
        if (ConfigStores.STORE_TG_THEME.equals(storeName)) {
            KeySpec staticSpec = THEME_CONFIG_STATIC_SCHEMA.get(key);
            if (staticSpec != null) {
                return staticSpec;
            }
            return findDynamicThemeKeySpec(key);
        }
        return null;
    }

    public static boolean isExportableKey(String storeName, String key, boolean isCloud) {
        KeySpec spec = findKeySpec(storeName, key);
        if (spec == null || !spec.isRestorable()) {
            return false;
        }
        return !isCloud || !spec.localOnly;
    }

    public static Set<String> getExportableStaticKeys(String storeName, boolean isCloud) {
        Map<String, KeySpec> map;
        if (ConfigStores.STORE_TG_USER.equals(storeName)) {
            map = USER_CONFIG_SCHEMA;
        } else if (ConfigStores.STORE_TG_MAIN.equals(storeName)) {
            map = MAIN_CONFIG_SCHEMA;
        } else if (ConfigStores.STORE_TG_THEME.equals(storeName)) {
            map = THEME_CONFIG_STATIC_SCHEMA;
        } else {
            return Collections.emptySet();
        }
        Set<String> result = new LinkedHashSet<>();
        for (Map.Entry<String, KeySpec> entry : map.entrySet()) {
            KeySpec spec = entry.getValue();
            if (spec.isRestorable() && (!isCloud || !spec.localOnly)) {
                result.add(entry.getKey());
            }
        }
        return Collections.unmodifiableSet(result);
    }

    private static KeySpec findDynamicThemeKeySpec(String key) {
        if (key.startsWith("accents_") && key.length() > "accents_".length()) {
            return THEME_ACCENTS_DATA_SPEC;
        }
        if (key.startsWith("accent_current_") && key.length() > "accent_current_".length()) {
            return THEME_ACCENT_CURRENT_SPEC;
        }
        if (key.endsWith("_owp") && key.length() > "_owp".length()) {
            return THEME_WALLPAPER_OVERRIDE_SPEC;
        }
        if (matchesIndexedPrefix(key, "2remoteThemesHash")) {
            return THEME_REMOTE_HASH_SPEC;
        }
        if (matchesIndexedPrefix(key, "lastLoadingThemesTime")) {
            return THEME_LAST_LOADING_TIME_SPEC;
        }
        return null;
    }

    private static boolean matchesIndexedPrefix(String key, String prefix) {
        if (!key.startsWith(prefix)) {
            return false;
        }
        String suffix = key.substring(prefix.length());
        if (suffix.isEmpty()) {
            return true;
        }
        for (int i = 0; i < suffix.length(); i++) {
            char c = suffix.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }
}
