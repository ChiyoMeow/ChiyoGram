package io.github.chiyomeow.chiyogram.settings.backup;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigValueType;
import io.github.chiyomeow.chiyogram.features.appearance.dialogs.DialogAppearanceConfig;
import io.github.chiyomeow.chiyogram.features.experimental.ExperimentalConfig;
import io.github.chiyomeow.chiyogram.features.general.GeneralConfig;
import io.github.chiyomeow.chiyogram.features.media.MediaConfig;

/**
 * Explicit allowlist and value-conversion rules for retired {@code nkmrcfg} preference keys
 * encountered in older settings backups.
 *
 * <p>Retired keys are strictly type-checked on decode, translated into their modern replacement
 * keys (validated through the modern {@link ConfigKey}), and NEVER persisted raw into the target
 * store. Explicit valid modern keys present in the same backup always take precedence.
 */
public final class RetiredBackupKeyMigrations {

    private static final Map<String, ConfigValueType> RETIRED_NEKO_KEY_TYPES;

    static {
        Map<String, ConfigValueType> map = new LinkedHashMap<>();
        map.put(ExperimentalConfig.KEY_LEGACY_SPRING_ANIMATION, ConfigValueType.BOOLEAN);
        map.put(GeneralConfig.KEY_LEGACY_SHOW_ID_AND_DC, ConfigValueType.BOOLEAN);
        map.put(DialogAppearanceConfig.LEGACY_KEY_IGNORE_FOLDER_COUNT, ConfigValueType.BOOLEAN);
        map.put(DialogAppearanceConfig.LEGACY_KEY_IGNORE_MUTED_COUNT, ConfigValueType.BOOLEAN);
        map.put(MediaConfig.KEY_LEGACY_REAR_VIDEO_MESSAGES, ConfigValueType.BOOLEAN);
        RETIRED_NEKO_KEY_TYPES = Collections.unmodifiableMap(map);
    }

    private RetiredBackupKeyMigrations() {
    }

    public static ConfigValueType findRetiredNekoKeyType(String key) {
        if (key == null) {
            return null;
        }
        return RETIRED_NEKO_KEY_TYPES.get(key);
    }

    public static boolean isRetiredNekoKey(String key) {
        return key != null && RETIRED_NEKO_KEY_TYPES.containsKey(key);
    }

    /**
     * Converts validated retired legacy keys from {@code retiredValues} into their modern
     * target entries inside {@code decodedNeko} whenever the modern key is not already present.
     */
    public static void applyToDecodedNeko(
            Map<String, Object> decodedNeko,
            Map<String, Object> retiredValues
    ) {
        if (decodedNeko == null || retiredValues == null || retiredValues.isEmpty()) {
            return;
        }

        // 1. Experimental: SpringAnimation -> BackAnimationStyle (true -> 1 spring, false -> 0 classic)
        if (!decodedNeko.containsKey(ExperimentalConfig.KEY_BACK_ANIMATION_STYLE)
                && retiredValues.containsKey(ExperimentalConfig.KEY_LEGACY_SPRING_ANIMATION)) {
            Object rawSpring = retiredValues.get(ExperimentalConfig.KEY_LEGACY_SPRING_ANIMATION);
            if (rawSpring instanceof Boolean springEnabled) {
                putIfValid(decodedNeko, ExperimentalConfig.BACK_ANIMATION_STYLE,
                        springEnabled
                                ? ExperimentalConfig.BACK_ANIMATION_SPRING
                                : ExperimentalConfig.BACK_ANIMATION_CLASSIC);
            }
        }

        // 2. General: ShowIdAndDc -> IdDcType (false -> 0 hidden, true -> 1 API)
        if (!decodedNeko.containsKey(GeneralConfig.KEY_ID_DC_TYPE)
                && retiredValues.containsKey(GeneralConfig.KEY_LEGACY_SHOW_ID_AND_DC)) {
            Object rawShowId = retiredValues.get(GeneralConfig.KEY_LEGACY_SHOW_ID_AND_DC);
            if (rawShowId instanceof Boolean showIdAndDc) {
                putIfValid(decodedNeko, GeneralConfig.ID_DC_TYPE,
                        showIdAndDc ? GeneralConfig.ID_TYPE_API : GeneralConfig.ID_TYPE_HIDDEN);
            }
        }

        // 3. Appearance: IgnoreFolderCount / IgnoreMutedCount -> IgnoreUnreadCount
        if (!decodedNeko.containsKey(DialogAppearanceConfig.KEY_IGNORE_UNREAD_COUNT)
                && (retiredValues.containsKey(DialogAppearanceConfig.LEGACY_KEY_IGNORE_FOLDER_COUNT)
                || retiredValues.containsKey(DialogAppearanceConfig.LEGACY_KEY_IGNORE_MUTED_COUNT))) {
            int derivedUnreadMode;
            if (Boolean.TRUE.equals(retiredValues.get(DialogAppearanceConfig.LEGACY_KEY_IGNORE_FOLDER_COUNT))) {
                derivedUnreadMode = DialogAppearanceConfig.UNREAD_EXCLUDE_ALL;
            } else if (Boolean.FALSE.equals(retiredValues.get(DialogAppearanceConfig.LEGACY_KEY_IGNORE_MUTED_COUNT))) {
                derivedUnreadMode = DialogAppearanceConfig.UNREAD_EXCLUDE_NONE;
            } else {
                derivedUnreadMode = DialogAppearanceConfig.UNREAD_EXCLUDE_MUTED;
            }
            putIfValid(decodedNeko, DialogAppearanceConfig.IGNORE_UNREAD_COUNT, derivedUnreadMode);
        }

        // 4. Media: RearVideoMessages -> CameraInVideoMessages (true -> 1 rear, false -> 0 front)
        if (!decodedNeko.containsKey(MediaConfig.KEY_CAMERA_IN_VIDEO_MESSAGES)
                && retiredValues.containsKey(MediaConfig.KEY_LEGACY_REAR_VIDEO_MESSAGES)) {
            Object rawRear = retiredValues.get(MediaConfig.KEY_LEGACY_REAR_VIDEO_MESSAGES);
            if (rawRear instanceof Boolean rearEnabled) {
                putIfValid(decodedNeko, MediaConfig.CAMERA_IN_VIDEO_MESSAGES,
                        rearEnabled ? MediaConfig.CAMERA_VIDEO_REAR : MediaConfig.CAMERA_VIDEO_FRONT);
            }
        }

        // Never leave retired keys themselves inside the decoded target map.
        for (String retiredKey : RETIRED_NEKO_KEY_TYPES.keySet()) {
            decodedNeko.remove(retiredKey);
        }
    }

    private static void putIfValid(Map<String, Object> target, ConfigKey<?> key, Object candidateValue) {
        if (key.isValidRawObject(candidateValue)) {
            target.put(key.getKey(), candidateValue);
        }
    }
}
