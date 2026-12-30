package io.github.chiyomeow.chiyogram.features.privacy;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;

/**
 * Authoritative configuration keys for local last-seen tracking and local read-receipt persistence.
 */
public final class SpyPrivacyConfig {

    public static final String KEY_SAVE_LOCAL_LAST_SEEN = "SaveLocalLastSeen";
    public static final String KEY_SAVE_LOCAL_LAST_SEEN_RELATIVE = "SaveLocalLastSeenRelative";
    public static final String KEY_SAVE_READ_RECEIPTS = "SaveReadReceipts";

    public static final ConfigKey.BooleanKey SAVE_LOCAL_LAST_SEEN = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN, KEY_SAVE_LOCAL_LAST_SEEN, false, BackupPolicy.NORMAL, ConfigScope.GLOBAL);
    public static final ConfigKey.BooleanKey SAVE_LOCAL_LAST_SEEN_RELATIVE = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN, KEY_SAVE_LOCAL_LAST_SEEN_RELATIVE, false, BackupPolicy.NORMAL, ConfigScope.GLOBAL);
    public static final ConfigKey.BooleanKey SAVE_READ_RECEIPTS = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN, KEY_SAVE_READ_RECEIPTS, false, BackupPolicy.NORMAL, ConfigScope.GLOBAL);

    static {
        registerAll();
    }

    private SpyPrivacyConfig() {
    }

    public static void registerAll() {
        ConfigRegistry.register(SAVE_LOCAL_LAST_SEEN);
        ConfigRegistry.register(SAVE_LOCAL_LAST_SEEN_RELATIVE);
        ConfigRegistry.register(SAVE_READ_RECEIPTS);
    }
}
