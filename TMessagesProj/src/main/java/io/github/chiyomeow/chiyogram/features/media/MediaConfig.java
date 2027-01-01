package io.github.chiyomeow.chiyogram.features.media;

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
 * Media, camera, GIF, video, and voice playback configuration persisted in {@code nkmrcfg}.
 */
public final class MediaConfig {

    public static final int CAMERA_VIDEO_FRONT = 0;
    public static final int CAMERA_VIDEO_REAR = 1;
    public static final int CAMERA_VIDEO_ASK = 2;

    public static final String KEY_NOISE_SUPPRESS_AND_VOICE_ENHANCE = "NoiseSuppressAndVoiceEnhance";
    public static final String KEY_DISABLE_INSTANT_CAMERA = "DisableInstantCamera";
    public static final String KEY_LEGACY_REAR_VIDEO_MESSAGES = "RearVideoMessages";
    public static final String KEY_CAMERA_IN_VIDEO_MESSAGES = "CameraInVideoMessages";
    public static final String KEY_SHOW_SMALL_GIF = "ShowSmallGIF";
    public static final String KEY_TAKE_GIF_AS_VIDEO = "TakeGIFasVideo";
    public static final String KEY_AUTO_PAUSE_VIDEO = "AutoPauseVideo";
    public static final String KEY_KEEP_VIDEO_PLAYING_WHEN_SCREEN_OFF = "KeepVideoPlayingWhenScreenOff";
    public static final String KEY_DISABLE_PREVIEW_VIDEO_SOUND_SHORTCUT = "DisablePreviewVideoSoundShortcut";
    public static final String KEY_DONT_AUTO_PLAY_NEXT_VOICE = "DontAutoPlayNextVoice";
    public static final String KEY_SHOW_SPOILERS_DIRECTLY = "showSpoilersDirectly";

    public static final ConfigKey.BooleanKey NOISE_SUPPRESS_AND_VOICE_ENHANCE = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_NOISE_SUPPRESS_AND_VOICE_ENHANCE,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey DISABLE_INSTANT_CAMERA = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_DISABLE_INSTANT_CAMERA,
            true,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    /**
     * Declared default is {@link #CAMERA_VIDEO_REAR} ({@code 1}) matching legacy {@code NaConfig};
     * on first launch when the key is absent, {@link #migrateLegacy()} derives {@code 1} if legacy
     * {@code RearVideoMessages} is {@code true}, or {@code 0} ({@link #CAMERA_VIDEO_FRONT}) otherwise.
     */
    public static final ConfigKey.IntKey CAMERA_IN_VIDEO_MESSAGES = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            KEY_CAMERA_IN_VIDEO_MESSAGES,
            CAMERA_VIDEO_REAR,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            v -> v != null && v >= CAMERA_VIDEO_FRONT && v <= CAMERA_VIDEO_ASK
    );

    public static final ConfigKey.BooleanKey SHOW_SMALL_GIF = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_SHOW_SMALL_GIF,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey TAKE_GIF_AS_VIDEO = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_TAKE_GIF_AS_VIDEO,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey AUTO_PAUSE_VIDEO = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_AUTO_PAUSE_VIDEO,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey KEEP_VIDEO_PLAYING_WHEN_SCREEN_OFF = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_KEEP_VIDEO_PLAYING_WHEN_SCREEN_OFF,
            true,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey DISABLE_PREVIEW_VIDEO_SOUND_SHORTCUT = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_DISABLE_PREVIEW_VIDEO_SOUND_SHORTCUT,
            true,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey DONT_AUTO_PLAY_NEXT_VOICE = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_DONT_AUTO_PLAY_NEXT_VOICE,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey SHOW_SPOILERS_DIRECTLY = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_SHOW_SPOILERS_DIRECTLY,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final List<ConfigKey<?>> ALL_KEYS = Collections.unmodifiableList(Arrays.asList(
            NOISE_SUPPRESS_AND_VOICE_ENHANCE,
            DISABLE_INSTANT_CAMERA,
            CAMERA_IN_VIDEO_MESSAGES,
            SHOW_SMALL_GIF,
            TAKE_GIF_AS_VIDEO,
            AUTO_PAUSE_VIDEO,
            KEEP_VIDEO_PLAYING_WHEN_SCREEN_OFF,
            DISABLE_PREVIEW_VIDEO_SOUND_SHORTCUT,
            DONT_AUTO_PLAY_NEXT_VOICE,
            SHOW_SPOILERS_DIRECTLY
    ));

    static {
        registerAll();
    }

    private MediaConfig() {
    }

    public static void registerAll() {
        for (ConfigKey<?> key : ALL_KEYS) {
            ConfigRegistry.register(key);
        }
    }

    /**
     * Migrates legacy {@code RearVideoMessages} boolean into {@code CameraInVideoMessages} when
     * the modern key is absent, preserving any already-stored value including {@code 2} (ask).
     */
    public static void migrateLegacy() {
        ConfigStore store = ConfigStores.main();
        if (!store.contains(KEY_CAMERA_IN_VIDEO_MESSAGES)) {
            boolean legacyRear = store.getBoolean(KEY_LEGACY_REAR_VIDEO_MESSAGES, false);
            CAMERA_IN_VIDEO_MESSAGES.set(legacyRear ? CAMERA_VIDEO_REAR : CAMERA_VIDEO_FRONT);
        }
    }
}
