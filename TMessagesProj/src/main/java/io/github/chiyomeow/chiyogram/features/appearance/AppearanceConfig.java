package io.github.chiyomeow.chiyogram.features.appearance;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.features.appearance.avatars.AvatarConfig;
import io.github.chiyomeow.chiyogram.features.appearance.dialogs.DialogAppearanceConfig;
import io.github.chiyomeow.chiyogram.features.appearance.fonts.FontConfig;
import io.github.chiyomeow.chiyogram.features.appearance.icons.IconConfig;
import io.github.chiyomeow.chiyogram.features.appearance.navigation.NavigationConfig;
import io.github.chiyomeow.chiyogram.features.appearance.theme.ThemeConfig;

/**
 * Unified registration and legacy-migration entry point for all 47 domain-split
 * appearance preferences across {@code avatars}, {@code navigation}, {@code dialogs},
 * {@code fonts}, {@code icons}, and {@code theme}.
 */
public final class AppearanceConfig {

    public static final List<ConfigKey<?>> ALL_KEYS;

    static {
        List<ConfigKey<?>> keys = new ArrayList<>();
        keys.addAll(AvatarConfig.ALL_KEYS);
        keys.addAll(NavigationConfig.ALL_KEYS);
        keys.addAll(DialogAppearanceConfig.ALL_KEYS);
        keys.addAll(FontConfig.ALL_KEYS);
        keys.addAll(IconConfig.ALL_KEYS);
        keys.addAll(ThemeConfig.ALL_KEYS);
        ALL_KEYS = Collections.unmodifiableList(keys);
    }

    private AppearanceConfig() {
    }

    /**
     * Idempotently registers all appearance preference keys and policies with {@code ConfigRegistry}.
     */
    public static void registerAll() {
        AvatarConfig.registerAll();
        NavigationConfig.registerAll();
        DialogAppearanceConfig.registerAll();
        FontConfig.registerAll();
        IconConfig.registerAll();
        ThemeConfig.registerAll();
    }

    /**
     * Runs one-time / idempotent legacy compatibility migrations for appearance preferences
     * in {@code nkmrcfg}.
     */
    public static void migrateLegacy(boolean defaultStrokeOnViews) {
        AvatarConfig.migrateLegacy();
        IconConfig.migrateLegacy();
        NavigationConfig.migrateLegacy();
        DialogAppearanceConfig.migrateLegacy();
        ThemeConfig.migrateLegacy(defaultStrokeOnViews);
    }

    /**
     * Reconciles linked appearance preference pairs in a decoded {@code nkmrcfg} backup map
     * prior to committing restored values to disk.
     */
    public static void reconcileImportedPreferences(
            Map<String, Object> importedNeko,
            Map<String, ?> existingNeko
    ) {
        NavigationConfig.reconcileImportedPreferences(importedNeko, existingNeko);
        DialogAppearanceConfig.reconcileImportedPreferences(importedNeko, existingNeko);
    }
}
