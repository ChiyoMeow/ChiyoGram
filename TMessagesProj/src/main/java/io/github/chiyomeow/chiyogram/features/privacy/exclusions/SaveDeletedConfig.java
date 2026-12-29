package io.github.chiyomeow.chiyogram.features.privacy.exclusions;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;

/**
 * Authoritative configuration keys for deleted-message saving policy toggles shared
 * across privacy exclusions, history capture, and settings.
 */
public final class SaveDeletedConfig {

    public static final String KEY_ENABLE_SAVE_DELETED_MESSAGES = "EnableSaveDeletedMessages";
    public static final String KEY_SAVE_DELETED_MESSAGE_FOR_BOT = "SaveDeletedMessageForBot";
    public static final String KEY_SAVE_DELETED_MESSAGE_FOR_BOT_USER = "SaveDeletedMessageForBotUser";

    public static final ConfigKey.BooleanKey ENABLE_SAVE_DELETED_MESSAGES = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN, KEY_ENABLE_SAVE_DELETED_MESSAGES, false, BackupPolicy.NORMAL, ConfigScope.GLOBAL);
    public static final ConfigKey.BooleanKey SAVE_DELETED_MESSAGE_FOR_BOT = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN, KEY_SAVE_DELETED_MESSAGE_FOR_BOT, false, BackupPolicy.NORMAL, ConfigScope.GLOBAL);
    public static final ConfigKey.BooleanKey SAVE_DELETED_MESSAGE_FOR_BOT_USER = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN, KEY_SAVE_DELETED_MESSAGE_FOR_BOT_USER, false, BackupPolicy.NORMAL, ConfigScope.GLOBAL);

    static {
        registerAll();
    }

    private SaveDeletedConfig() {
    }

    public static void registerAll() {
        ConfigRegistry.register(ENABLE_SAVE_DELETED_MESSAGES);
        ConfigRegistry.register(SAVE_DELETED_MESSAGE_FOR_BOT);
        ConfigRegistry.register(SAVE_DELETED_MESSAGE_FOR_BOT_USER);
    }
}
