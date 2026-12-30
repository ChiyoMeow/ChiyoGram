package io.github.chiyomeow.chiyogram.features.stickers;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;

/**
 * Sticker sizing, timestamp display, greeting/group sticker behavior, and recent sticker cap
 * preferences persisted in {@code nkmrcfg}.
 */
public final class StickerDisplayConfig {

    public static final float MIN_STICKER_SIZE = 2.0f;
    public static final float MAX_STICKER_SIZE = 20.0f;
    public static final float DEFAULT_STICKER_SIZE = 14.0f;

    public static final int DEFAULT_MAX_RECENT_STICKER_COUNT = 20;
    public static final int MAX_ALLOWED_RECENT_STICKER_COUNT = 200;
    public static final int[] RECENT_STICKER_COUNT_OPTIONS =
            new int[]{20, 30, 40, 50, 80, 100, 120, 150, 180, 200};

    public static final String KEY_HIDE_TIME_FOR_STICKER = "HideTimeForSticker";
    public static final String KEY_STICKER_SIZE = "stickerSize";
    public static final String KEY_DONT_SEND_GREETING_STICKER = "DontSendGreetingSticker";
    public static final String KEY_HIDE_GROUP_STICKER = "hideGroupSticker";
    public static final String KEY_MAX_RECENT_STICKER_COUNT = "maxRecentStickerCount";
    public static final String KEY_MINIMIZED_STICKER_CREATOR = "minimizedStickerCreator";

    public static final ConfigKey.BooleanKey HIDE_TIME_FOR_STICKER = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_HIDE_TIME_FOR_STICKER,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.FloatKey STICKER_SIZE = ConfigKey.floatKey(
            ConfigStores.STORE_MAIN,
            KEY_STICKER_SIZE,
            DEFAULT_STICKER_SIZE,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            v -> v != null && Float.isFinite(v) && v >= MIN_STICKER_SIZE && v <= MAX_STICKER_SIZE
    );

    public static final ConfigKey.BooleanKey DONT_SEND_GREETING_STICKER = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_DONT_SEND_GREETING_STICKER,
            true,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey HIDE_GROUP_STICKER = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_HIDE_GROUP_STICKER,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.IntKey MAX_RECENT_STICKER_COUNT = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            KEY_MAX_RECENT_STICKER_COUNT,
            DEFAULT_MAX_RECENT_STICKER_COUNT,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            v -> v != null && v > 0 && v <= MAX_ALLOWED_RECENT_STICKER_COUNT
    );

    public static final ConfigKey.BooleanKey MINIMIZED_STICKER_CREATOR = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_MINIMIZED_STICKER_CREATOR,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final List<ConfigKey<?>> ALL_KEYS = Collections.unmodifiableList(Arrays.asList(
            HIDE_TIME_FOR_STICKER,
            STICKER_SIZE,
            DONT_SEND_GREETING_STICKER,
            HIDE_GROUP_STICKER,
            MAX_RECENT_STICKER_COUNT,
            MINIMIZED_STICKER_CREATOR
    ));

    static {
        registerAll();
    }

    private StickerDisplayConfig() {
    }

    public static void registerAll() {
        for (ConfigKey<?> key : ALL_KEYS) {
            ConfigRegistry.register(key);
        }
    }

    public static float clampStickerSize(float rawSize) {
        if (!Float.isFinite(rawSize)) {
            return DEFAULT_STICKER_SIZE;
        }
        return Math.max(MIN_STICKER_SIZE, Math.min(MAX_STICKER_SIZE, rawSize));
    }

    public static void setClampedStickerSize(float rawSize) {
        STICKER_SIZE.set(clampStickerSize(rawSize));
    }

    public static void resetStickerSize() {
        STICKER_SIZE.set(DEFAULT_STICKER_SIZE);
    }

    public static boolean isDefaultStickerSize() {
        return Float.compare(STICKER_SIZE.get(), DEFAULT_STICKER_SIZE) == 0;
    }

    public static List<Integer> getAvailableRecentStickerCounts(int serverMaxRecentStickersCount) {
        List<Integer> options = new ArrayList<>();
        for (int option : RECENT_STICKER_COUNT_OPTIONS) {
            if (option <= serverMaxRecentStickersCount) {
                options.add(option);
            }
        }
        return options;
    }
}
