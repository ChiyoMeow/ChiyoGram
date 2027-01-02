package io.github.chiyomeow.chiyogram.updater;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStore;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;

/**
 * Authoritative configuration for ChiyoGram's update channel.
 *
 * <p>Backed directly by the legacy key {@code AutoUpdateChannel} in {@code nkmrcfg}
 * so existing user preferences and backups remain 100% compatible.
 * Auto-update checks default to {@link #CHANNEL_OFF} (privacy-first default).
 */
public final class UpdateConfig {

    public static final int CHANNEL_OFF = 0;
    public static final int CHANNEL_RELEASE = 1;
    public static final int CHANNEL_BETA = 2;

    public static final String KEY_AUTO_UPDATE_CHANNEL = "AutoUpdateChannel";
    public static final String KEY_UPDATE_CHANNEL_PROMPT_HANDLED = "update_channel_prompt_handled";

    public static final ConfigKey.IntKey AUTO_UPDATE_CHANNEL = ConfigRegistry.register(
            ConfigKey.intKey(
                    ConfigStores.STORE_MAIN,
                    KEY_AUTO_UPDATE_CHANNEL,
                    CHANNEL_OFF,
                    BackupPolicy.NORMAL,
                    ConfigScope.GLOBAL,
                    UpdateConfig::isValidChannel
            )
    );

    public static final ConfigKey.BooleanKey UPDATE_CHANNEL_PROMPT_HANDLED = ConfigRegistry.register(
            ConfigKey.booleanKey(
                    ConfigStores.STORE_UPDATER,
                    KEY_UPDATE_CHANNEL_PROMPT_HANDLED,
                    false,
                    BackupPolicy.DEVICE_ONLY,
                    ConfigScope.DEVICE
            )
    );

    private UpdateConfig() {
    }

    /**
     * Ensures updater configuration keys are registered in {@link ConfigRegistry},
     * including after {@link ConfigRegistry#clearForTesting()} or during early backup restore.
     */
    public static void register() {
        ConfigRegistry.register(AUTO_UPDATE_CHANNEL);
        ConfigRegistry.register(UPDATE_CHANNEL_PROMPT_HANDLED);
    }

    public static boolean isValidChannel(int channel) {
        return channel == CHANNEL_OFF || channel == CHANNEL_RELEASE || channel == CHANNEL_BETA;
    }

    public static int getChannel() {
        int raw = AUTO_UPDATE_CHANNEL.get();
        return isValidChannel(raw) ? raw : CHANNEL_OFF;
    }

    public static void setChannel(int channel) {
        if (!isValidChannel(channel)) {
            throw new IllegalArgumentException("Unsupported update channel: " + channel);
        }
        AUTO_UPDATE_CHANNEL.set(channel);
    }

    /**
     * Synchronously persists {@code channel} into {@code nkmrcfg} and returns whether the commit
     * succeeded.
     */
    public static boolean setChannelCommit(int channel) {
        return setChannelCommit(ConfigStores.main(), channel);
    }

    public static boolean setChannelCommit(ConfigStore mainStore, int channel) {
        if (!isValidChannel(channel)) {
            throw new IllegalArgumentException("Unsupported update channel: " + channel);
        }
        if (mainStore == null) {
            return false;
        }
        try {
            return mainStore.editCommit(editor -> editor.putInt(KEY_AUTO_UPDATE_CHANNEL, channel));
        } catch (RuntimeException e) {
            return false;
        }
    }

    public static boolean isPromptHandled() {
        return isPromptHandled(ConfigStores.updater());
    }

    public static boolean isPromptHandled(ConfigStore updaterStore) {
        if (updaterStore == null) {
            return false;
        }
        try {
            return updaterStore.getBoolean(KEY_UPDATE_CHANNEL_PROMPT_HANDLED, false);
        } catch (RuntimeException e) {
            return false;
        }
    }

    public static boolean markPromptHandledCommit() {
        return markPromptHandledCommit(ConfigStores.updater());
    }

    public static boolean markPromptHandledCommit(ConfigStore updaterStore) {
        if (updaterStore == null) {
            return false;
        }
        try {
            return updaterStore.editCommit(editor -> editor.putBoolean(KEY_UPDATE_CHANNEL_PROMPT_HANDLED, true));
        } catch (RuntimeException e) {
            return false;
        }
    }

    public static boolean isAutoCheckEnabled() {
        return getChannel() != CHANNEL_OFF;
    }

    public static boolean includesPrerelease() {
        return getChannel() == CHANNEL_BETA;
    }

    public static boolean isReleaseAllowedForCurrentChannel(UpdateReleaseInfo release) {
        if (release == null) {
            return false;
        }
        return includesPrerelease() || !release.prerelease;
    }
}
