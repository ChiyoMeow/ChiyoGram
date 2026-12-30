package io.github.chiyomeow.chiyogram.features.privacy.passcode;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;

/**
 * Passcode feature preferences and isolated credential storage constants.
 *
 * <p>Credential hashes, salts, hidden-account flags, panic codes, and the hidden settings link
 * token live in the isolated {@link #STORE_PASSCODE} ({@code "nekopasscode"}) namespace, which is
 * excluded from {@link ConfigRegistry#ALLOWED_BACKUP_IMPORT_STORES} ({@link BackupPolicy#NEVER})
 * and excluded from Android {@code BackupAgent}.
 */
public final class PasscodeConfig {

    /**
     * Isolated SharedPreferences namespace for per-account passcodes and panic codes.
     * Preserves exact physical name for upgrade compatibility and is never backed up.
     */
    public static final String STORE_PASSCODE = "nekopasscode";

    public static final String KEY_SHOW_NOTIFICATION_PREVIEW_WHEN_LOCKED = "ShowNotificationPreviewWhenLocked";

    public static final ConfigKey.BooleanKey SHOW_NOTIFICATION_PREVIEW_WHEN_LOCKED = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_SHOW_NOTIFICATION_PREVIEW_WHEN_LOCKED,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            null
    );

    static {
        registerAll();
    }

    private PasscodeConfig() {
    }

    public static void registerAll() {
        ConfigRegistry.register(SHOW_NOTIFICATION_PREVIEW_WHEN_LOCKED);
    }

    public static boolean isShowNotificationPreviewWhenLocked() {
        return SHOW_NOTIFICATION_PREVIEW_WHEN_LOCKED.get();
    }

    public static boolean toggleShowNotificationPreviewWhenLocked() {
        boolean next = !SHOW_NOTIFICATION_PREVIEW_WHEN_LOCKED.get();
        SHOW_NOTIFICATION_PREVIEW_WHEN_LOCKED.set(next);
        return next;
    }
}
