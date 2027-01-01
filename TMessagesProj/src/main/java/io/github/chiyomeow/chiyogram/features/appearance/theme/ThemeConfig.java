package io.github.chiyomeow.chiyogram.features.appearance.theme;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStore;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.features.appearance.dialogs.DialogAppearanceConfig;

/**
 * Theme controls, chat decorations, dividers, tablet layout, and blur/stroke preferences
 * persisted in {@code nkmrcfg}.
 */
public final class ThemeConfig {

    public static final int CONTROL_STYLE_DEFAULT = 0;
    public static final int CONTROL_STYLE_MODERN = 1;
    public static final int CONTROL_STYLE_MD3 = 2;

    public static final int TABLET_MODE_AUTO = 0;
    public static final int TABLET_MODE_ON = 1;
    public static final int TABLET_MODE_OFF = 2;

    public static final String KEY_SWITCH_STYLE = "SwitchStyle";
    public static final String KEY_SLIDER_STYLE = "SliderStyle";
    public static final String KEY_CHAT_DECORATION = "ChatDecoration";
    public static final String KEY_HIDE_DIVIDERS = "HideDividers";
    public static final String KEY_ALWAYS_SHOW_DOWNLOAD_ICON = "AlwaysShowDownloadIcon";
    public static final String KEY_TABLET_MODE = "TabletMode";
    public static final String KEY_STROKE_ON_VIEWS = "StrokeOnViews";

    public static final String LEGACY_KEY_FORCE_SNOW_EFFECT = "ForceSnowEffect";
    public static final String LEGACY_KEY_CHAT_DECORATION_FIREWORKS_MIGRATED = "ChatDecorationFireworksMigrated";

    public static final ConfigKey.IntKey SWITCH_STYLE = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            KEY_SWITCH_STYLE,
            CONTROL_STYLE_DEFAULT,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            v -> v >= CONTROL_STYLE_DEFAULT && v <= CONTROL_STYLE_MD3
    );

    public static final ConfigKey.IntKey SLIDER_STYLE = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            KEY_SLIDER_STYLE,
            CONTROL_STYLE_DEFAULT,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            v -> v >= CONTROL_STYLE_DEFAULT && v <= CONTROL_STYLE_MD3
    );

    public static final ConfigKey.IntKey CHAT_DECORATION = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            KEY_CHAT_DECORATION,
            DialogAppearanceConfig.DECORATION_DEPENDS_ON_DATE,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            v -> v >= DialogAppearanceConfig.DECORATION_DEPENDS_ON_DATE
                    && v <= DialogAppearanceConfig.DECORATION_NONE
    );

    public static final ConfigKey.BooleanKey HIDE_DIVIDERS = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_HIDE_DIVIDERS,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey ALWAYS_SHOW_DOWNLOAD_ICON = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_ALWAYS_SHOW_DOWNLOAD_ICON,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.IntKey TABLET_MODE = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            KEY_TABLET_MODE,
            TABLET_MODE_AUTO,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            v -> v >= TABLET_MODE_AUTO && v <= TABLET_MODE_OFF
    );

    public static final ConfigKey.BooleanKey STROKE_ON_VIEWS = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_STROKE_ON_VIEWS,
            true,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    private static final ConfigKey.BooleanKey CHAT_DECORATION_FIREWORKS_MIGRATED = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            LEGACY_KEY_CHAT_DECORATION_FIREWORKS_MIGRATED,
            false,
            BackupPolicy.DEVICE_ONLY,
            ConfigScope.DEVICE
    );

    public static final List<ConfigKey<?>> ALL_KEYS = Collections.unmodifiableList(Arrays.asList(
            SWITCH_STYLE,
            SLIDER_STYLE,
            CHAT_DECORATION,
            HIDE_DIVIDERS,
            ALWAYS_SHOW_DOWNLOAD_ICON,
            TABLET_MODE,
            STROKE_ON_VIEWS
    ));

    private ThemeConfig() {
    }

    public static void registerAll() {
        for (ConfigKey<?> key : ALL_KEYS) {
            ConfigRegistry.register(key);
        }
        ConfigRegistry.register(CHAT_DECORATION_FIREWORKS_MIGRATED);
    }

    public static void migrateLegacy(boolean defaultStrokeOnViews) {
        ConfigStore store = ConfigStores.get(ConfigStores.STORE_MAIN);
        if (!store.contains(KEY_STROKE_ON_VIEWS)) {
            STROKE_ON_VIEWS.set(defaultStrokeOnViews);
        }
        if (!CHAT_DECORATION_FIREWORKS_MIGRATED.get()) {
            if (store.contains(KEY_CHAT_DECORATION)
                    && store.getInt(KEY_CHAT_DECORATION, DialogAppearanceConfig.DECORATION_DEPENDS_ON_DATE)
                    == DialogAppearanceConfig.DECORATION_FIREWORKS) {
                CHAT_DECORATION.set(DialogAppearanceConfig.DECORATION_NONE);
            }
            if (store.getBoolean(LEGACY_KEY_FORCE_SNOW_EFFECT, false)) {
                DialogAppearanceConfig.ACTION_BAR_DECORATION.set(DialogAppearanceConfig.DECORATION_SNOWFLAKES);
                CHAT_DECORATION.set(DialogAppearanceConfig.DECORATION_SNOWFLAKES);
                store.putBoolean(LEGACY_KEY_FORCE_SNOW_EFFECT, false);
            }
            CHAT_DECORATION_FIREWORKS_MIGRATED.set(true);
        }
    }

    public static int getSwitchStyle() {
        return SWITCH_STYLE.get();
    }

    public static int getSliderStyle() {
        return SLIDER_STYLE.get();
    }

    public static boolean isHideDividers() {
        return HIDE_DIVIDERS.get();
    }
}
