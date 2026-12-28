package io.github.chiyomeow.chiyogram.features.appearance.avatars;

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
 * Avatar appearance preferences persisted in {@code nkmrcfg}.
 */
public final class AvatarConfig {

    public static final int MIN_RADIUS_DP = 0;
    public static final int MAX_RADIUS_DP = 28;
    public static final int DEFAULT_RADIUS_DP = MAX_RADIUS_DP;

    public static final String KEY_AVATAR_RADIUS = "AvatarRadius";
    public static final String KEY_UNIFIED_AVATAR_RADIUS = "UnifiedAvatarRadius";
    public static final String KEY_DISABLE_AVATAR_BLUR = "DisableAvatarBlur";

    public static final ConfigKey.IntKey AVATAR_RADIUS = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            KEY_AVATAR_RADIUS,
            DEFAULT_RADIUS_DP,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            v -> v >= MIN_RADIUS_DP && v <= MAX_RADIUS_DP
    );

    public static final ConfigKey.BooleanKey UNIFIED_AVATAR_RADIUS = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_UNIFIED_AVATAR_RADIUS,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey DISABLE_AVATAR_BLUR = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_DISABLE_AVATAR_BLUR,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final List<ConfigKey<?>> ALL_KEYS = Collections.unmodifiableList(Arrays.asList(
            AVATAR_RADIUS,
            UNIFIED_AVATAR_RADIUS,
            DISABLE_AVATAR_BLUR
    ));

    private AvatarConfig() {
    }

    public static void registerAll() {
        for (ConfigKey<?> key : ALL_KEYS) {
            ConfigRegistry.register(key);
        }
    }

    /**
     * Clamps any legacy out-of-range persisted integer (e.g. {@code -1 -> 0}, {@code 99 -> 28})
     * in place so existing devices preserve legacy {@code Math.max(0, Math.min(28, raw))}
     * behavior instead of reverting negative values to full-round default ({@code 28}).
     */
    public static void migrateLegacy() {
        ConfigStore store = ConfigStores.get(ConfigStores.STORE_MAIN);
        if (!store.contains(KEY_AVATAR_RADIUS)) {
            return;
        }
        try {
            int raw = store.getInt(KEY_AVATAR_RADIUS, DEFAULT_RADIUS_DP);
            int clamped = clampRadiusDp(raw);
            if (clamped != raw) {
                AVATAR_RADIUS.set(clamped);
            }
        } catch (ClassCastException ignore) {
            // Corrupted non-integer value falls back safely to DEFAULT_RADIUS_DP on read.
        }
    }

    public static int getAvatarRadiusDp() {
        ConfigStore store = ConfigStores.get(ConfigStores.STORE_MAIN);
        if (!store.contains(KEY_AVATAR_RADIUS)) {
            return DEFAULT_RADIUS_DP;
        }
        try {
            return clampRadiusDp(store.getInt(KEY_AVATAR_RADIUS, DEFAULT_RADIUS_DP));
        } catch (ClassCastException ignore) {
            return DEFAULT_RADIUS_DP;
        }
    }

    public static void setAvatarRadiusDp(int radiusDp) {
        AVATAR_RADIUS.set(clampRadiusDp(radiusDp));
    }

    public static int clampRadiusDp(int value) {
        if (value < MIN_RADIUS_DP) {
            return MIN_RADIUS_DP;
        }
        if (value > MAX_RADIUS_DP) {
            return MAX_RADIUS_DP;
        }
        return value;
    }

    public static boolean isUnifiedAvatarRadius() {
        return UNIFIED_AVATAR_RADIUS.get();
    }

    public static boolean isDisableAvatarBlur() {
        return DISABLE_AVATAR_BLUR.get();
    }
}
