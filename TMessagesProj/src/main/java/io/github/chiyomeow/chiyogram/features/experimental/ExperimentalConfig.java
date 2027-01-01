package io.github.chiyomeow.chiyogram.features.experimental;

import androidx.annotation.Nullable;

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
 * Configuration keys and legacy migrations for Experimental settings.
 *
 * <p>Preserves all legacy {@code nkmrcfg} keys, bitrate/decoder/performance validations, the
 * {@code SpringAnimation=true -> BackAnimationStyle=1} migration, and the release-build
 * {@code ShowRPCError} log guard.
 */
public final class ExperimentalConfig {

    public static final int BACK_ANIMATION_CLASSIC = 0;
    public static final int BACK_ANIMATION_SPRING = 1;
    public static final int BACK_ANIMATION_PREDICTIVE = 2;

    public static final int[] AUDIO_BITRATE_OPTIONS = new int[]{32, 64, 128, 192, 256, 320};

    public static final String KEY_LEGACY_SPRING_ANIMATION = "SpringAnimation";
    public static final String KEY_BACK_ANIMATION_STYLE = "BackAnimationStyle";
    public static final String KEY_SPRING_ANIMATION_CROSSFADE = "SpringAnimationCrossfade";
    public static final String KEY_UNLIMITED_PINNED_DIALOGS = "UnlimitedPinnedDialogs";
    public static final String KEY_UNLIMITED_FAVORED_STICKERS = "UnlimitedFavoredStickers";
    public static final String KEY_UPLOAD_BOOST = "uploadBoost";
    public static final String KEY_ENHANCED_FILE_LOADER = "enhancedFileLoader";
    public static final String KEY_SEND_MP4_DOCUMENT_AS_VIDEO = "SendMp4DocumentAsVideo";
    public static final String KEY_ENHANCED_VIDEO_BITRATE = "EnhancedVideoBitrate";
    public static final String KEY_CUSTOM_AUDIO_BITRATE = "customAudioBitrate";
    public static final String KEY_VIDEO_PLAYER_DECODER = "VideoPlayerDecoder";
    public static final String KEY_SHOW_RPC_ERROR = "ShowRPCError";
    public static final String KEY_DISABLE_CHOOSING_STICKER = "disableChoosingSticker";
    public static final String KEY_PERFORMANCE_CLASS = "PerformanceClass";
    public static final String KEY_DISABLE_STORIES = "DisableStories";
    public static final String KEY_HIDE_STORIES_FROM_HEADER = "HideStoriesFromHeader";
    public static final String KEY_ENABLE_PANGU_ON_SENDING = "EnablePanguOnSending";

    public static final ConfigKey.IntKey BACK_ANIMATION_STYLE = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            KEY_BACK_ANIMATION_STYLE,
            BACK_ANIMATION_CLASSIC,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            v -> v != null && v >= BACK_ANIMATION_CLASSIC && v <= BACK_ANIMATION_PREDICTIVE
    );

    public static final ConfigKey.BooleanKey SPRING_ANIMATION_CROSSFADE = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_SPRING_ANIMATION_CROSSFADE,
            true,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey UNLIMITED_PINNED_DIALOGS = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_UNLIMITED_PINNED_DIALOGS,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey UNLIMITED_FAVORED_STICKERS = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_UNLIMITED_FAVORED_STICKERS,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey UPLOAD_BOOST = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_UPLOAD_BOOST,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey ENHANCED_FILE_LOADER = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_ENHANCED_FILE_LOADER,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey SEND_MP4_DOCUMENT_AS_VIDEO = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_SEND_MP4_DOCUMENT_AS_VIDEO,
            true,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey ENHANCED_VIDEO_BITRATE = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_ENHANCED_VIDEO_BITRATE,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.IntKey CUSTOM_AUDIO_BITRATE = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            KEY_CUSTOM_AUDIO_BITRATE,
            32,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            ExperimentalConfig::isValidAudioBitrate
    );

    public static final ConfigKey.IntKey VIDEO_PLAYER_DECODER = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            KEY_VIDEO_PLAYER_DECODER,
            1,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            v -> v != null && v >= 0 && v <= 2
    );

    public static final ConfigKey.BooleanKey SHOW_RPC_ERROR = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_SHOW_RPC_ERROR,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey DISABLE_CHOOSING_STICKER = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_DISABLE_CHOOSING_STICKER,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.IntKey PERFORMANCE_CLASS = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            KEY_PERFORMANCE_CLASS,
            0,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            v -> v != null && v >= 0 && v <= 3
    );

    public static final ConfigKey.BooleanKey DISABLE_STORIES = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_DISABLE_STORIES,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey HIDE_STORIES_FROM_HEADER = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_HIDE_STORIES_FROM_HEADER,
            true,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey ENABLE_PANGU_ON_SENDING = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_ENABLE_PANGU_ON_SENDING,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final List<ConfigKey<?>> ALL_KEYS = Collections.unmodifiableList(Arrays.asList(
            BACK_ANIMATION_STYLE,
            SPRING_ANIMATION_CROSSFADE,
            UNLIMITED_PINNED_DIALOGS,
            UNLIMITED_FAVORED_STICKERS,
            UPLOAD_BOOST,
            ENHANCED_FILE_LOADER,
            SEND_MP4_DOCUMENT_AS_VIDEO,
            ENHANCED_VIDEO_BITRATE,
            CUSTOM_AUDIO_BITRATE,
            VIDEO_PLAYER_DECODER,
            SHOW_RPC_ERROR,
            DISABLE_CHOOSING_STICKER,
            PERFORMANCE_CLASS,
            DISABLE_STORIES,
            HIDE_STORIES_FROM_HEADER,
            ENABLE_PANGU_ON_SENDING
    ));

    private ExperimentalConfig() {
    }

    public static void registerAll() {
        for (ConfigKey<?> key : ALL_KEYS) {
            ConfigRegistry.register(key);
        }
    }

    /**
     * Migrates legacy {@code SpringAnimation=true} into {@code BackAnimationStyle=1} and cleans
     * up the retired boolean key atomically.
     */
    public static void migrateLegacy() {
        ConfigStore store = ConfigStores.main();
        if (!store.contains(KEY_BACK_ANIMATION_STYLE) && store.contains(KEY_LEGACY_SPRING_ANIMATION)) {
            boolean legacySpring = store.getBoolean(KEY_LEGACY_SPRING_ANIMATION, false);
            store.edit(editor -> {
                if (legacySpring) {
                    editor.putInt(KEY_BACK_ANIMATION_STYLE, BACK_ANIMATION_SPRING);
                }
                editor.remove(KEY_LEGACY_SPRING_ANIMATION);
            });
        }
    }

    public static void enforceLogsEnabledGuard(boolean logsEnabled) {
        if (!logsEnabled) {
            SHOW_RPC_ERROR.set(false);
        }
    }

    public static void reconcileImportedPreferences(
            @Nullable Map<String, Object> importedNeko,
            @Nullable Map<String, ?> existingNeko
    ) {
        if (importedNeko == null) {
            return;
        }
        if (!importedNeko.containsKey(KEY_BACK_ANIMATION_STYLE)
                && Boolean.TRUE.equals(importedNeko.get(KEY_LEGACY_SPRING_ANIMATION))) {
            importedNeko.put(KEY_BACK_ANIMATION_STYLE, BACK_ANIMATION_SPRING);
        }
    }

    public static boolean isValidAudioBitrate(@Nullable Integer bitrate) {
        if (bitrate == null) {
            return false;
        }
        for (int allowed : AUDIO_BITRATE_OPTIONS) {
            if (allowed == bitrate) {
                return true;
            }
        }
        return false;
    }
}
