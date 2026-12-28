package io.github.chiyomeow.chiyogram.features.media;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;

/**
 * Media and audio enhancement configuration persisted in {@code nkmrcfg}.
 */
public final class MediaConfig {

    public static final String KEY_NOISE_SUPPRESS_AND_VOICE_ENHANCE = "NoiseSuppressAndVoiceEnhance";

    public static final ConfigKey.BooleanKey NOISE_SUPPRESS_AND_VOICE_ENHANCE = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_NOISE_SUPPRESS_AND_VOICE_ENHANCE,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    static {
        registerAll();
    }

    private MediaConfig() {
    }

    public static void registerAll() {
        ConfigRegistry.register(NOISE_SUPPRESS_AND_VOICE_ENHANCE);
    }
}
