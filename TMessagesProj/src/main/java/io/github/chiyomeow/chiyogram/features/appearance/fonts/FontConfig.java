package io.github.chiyomeow.chiyogram.features.appearance.fonts;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;

/**
 * Typeface and font-weight preferences persisted in {@code nkmrcfg}.
 */
public final class FontConfig {

    public static final String KEY_TYPEFACE_USE_DEFAULT = "TypefaceUseDefault";
    public static final String KEY_FORCE_FONT_WEIGHT_FALLBACK = "forceFontWeightFallback";

    public static final ConfigKey.BooleanKey USE_SYSTEM_TYPEFACE = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_TYPEFACE_USE_DEFAULT,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey FORCE_FONT_WEIGHT_FALLBACK = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_FORCE_FONT_WEIGHT_FALLBACK,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final List<ConfigKey<?>> ALL_KEYS = Collections.unmodifiableList(Arrays.asList(
            USE_SYSTEM_TYPEFACE,
            FORCE_FONT_WEIGHT_FALLBACK
    ));

    private FontConfig() {
    }

    public static void registerAll() {
        for (ConfigKey<?> key : ALL_KEYS) {
            ConfigRegistry.register(key);
        }
    }

    public static boolean isUseSystemTypeface() {
        return USE_SYSTEM_TYPEFACE.get();
    }

    public static boolean isForceFontWeightFallback() {
        return FORCE_FONT_WEIGHT_FALLBACK.get();
    }
}
