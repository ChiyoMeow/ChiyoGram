package io.github.chiyomeow.chiyogram.features.history;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;

/**
 * Authoritative configuration keys for message edit/delete history, attachment saving,
 * deleted-message display styling, and ad-hiding extras.
 */
public final class HistoryConfig {

    public static final String KEY_ENABLE_SAVE_EDITS_HISTORY = "EnableSaveEditsHistory";
    public static final String KEY_MESSAGE_SAVING_SAVE_MEDIA = "MessageSavingSaveMedia";
    public static final String KEY_SAVE_MEDIA_IN_PRIVATE_CHATS = "SaveMediaInPrivateChats";
    public static final String KEY_SAVE_MEDIA_IN_PUBLIC_CHANNELS = "SaveMediaInPublicChannels";
    public static final String KEY_SAVE_MEDIA_IN_PRIVATE_CHANNELS = "SaveMediaInPrivateChannels";
    public static final String KEY_SAVE_MEDIA_IN_PUBLIC_GROUPS = "SaveMediaInPublicGroups";
    public static final String KEY_SAVE_MEDIA_IN_PRIVATE_GROUPS = "SaveMediaInPrivateGroups";
    public static final String KEY_AYU_ATTACHMENTS_SUBFOLDER = "AyuAttachmentsSubfolder";
    public static final String KEY_AYU_ATTACHMENTS_MAX_SIZE_MB = "AyuAttachmentsMaxSizeMb";
    public static final String KEY_AYU_SAVE_MEDIA_MAX_FILE_MB = "AyuSaveMediaMaxFileMb";
    public static final String KEY_TRANSLUCENT_DELETED_MESSAGES = "TranslucentDeletedMessages";
    public static final String KEY_DISABLE_ADS = "DisableAds";
    public static final String KEY_PENDING_ATTACHMENT_QUARANTINES = "PendingAttachmentQuarantines";

    public static final String DEFAULT_ATTACHMENTS_SUBFOLDER = "Saved Attachments";

    public static final ConfigKey.BooleanKey ENABLE_SAVE_EDITS_HISTORY = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN, KEY_ENABLE_SAVE_EDITS_HISTORY, false, BackupPolicy.NORMAL, ConfigScope.GLOBAL);
    public static final ConfigKey.BooleanKey MESSAGE_SAVING_SAVE_MEDIA = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN, KEY_MESSAGE_SAVING_SAVE_MEDIA, true, BackupPolicy.NORMAL, ConfigScope.GLOBAL);
    public static final ConfigKey.BooleanKey SAVE_MEDIA_IN_PRIVATE_CHATS = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN, KEY_SAVE_MEDIA_IN_PRIVATE_CHATS, true, BackupPolicy.NORMAL, ConfigScope.GLOBAL);
    public static final ConfigKey.BooleanKey SAVE_MEDIA_IN_PUBLIC_CHANNELS = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN, KEY_SAVE_MEDIA_IN_PUBLIC_CHANNELS, true, BackupPolicy.NORMAL, ConfigScope.GLOBAL);
    public static final ConfigKey.BooleanKey SAVE_MEDIA_IN_PRIVATE_CHANNELS = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN, KEY_SAVE_MEDIA_IN_PRIVATE_CHANNELS, true, BackupPolicy.NORMAL, ConfigScope.GLOBAL);
    public static final ConfigKey.BooleanKey SAVE_MEDIA_IN_PUBLIC_GROUPS = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN, KEY_SAVE_MEDIA_IN_PUBLIC_GROUPS, true, BackupPolicy.NORMAL, ConfigScope.GLOBAL);
    public static final ConfigKey.BooleanKey SAVE_MEDIA_IN_PRIVATE_GROUPS = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN, KEY_SAVE_MEDIA_IN_PRIVATE_GROUPS, true, BackupPolicy.NORMAL, ConfigScope.GLOBAL);
    public static final ConfigKey.StringKey AYU_ATTACHMENTS_SUBFOLDER = ConfigKey.stringKey(
            ConfigStores.STORE_MAIN, KEY_AYU_ATTACHMENTS_SUBFOLDER, DEFAULT_ATTACHMENTS_SUBFOLDER,
            BackupPolicy.NORMAL, ConfigScope.GLOBAL, HistoryConfig::isValidAttachmentsSubfolder);
    public static final ConfigKey.IntKey AYU_ATTACHMENTS_MAX_SIZE_MB = ConfigKey.intKey(
            ConfigStores.STORE_MAIN, KEY_AYU_ATTACHMENTS_MAX_SIZE_MB, 5120,
            BackupPolicy.NORMAL, ConfigScope.GLOBAL, value -> value >= 0);
    public static final ConfigKey.IntKey AYU_SAVE_MEDIA_MAX_FILE_MB = ConfigKey.intKey(
            ConfigStores.STORE_MAIN, KEY_AYU_SAVE_MEDIA_MAX_FILE_MB, 0,
            BackupPolicy.NORMAL, ConfigScope.GLOBAL, value -> value >= 0);
    public static final ConfigKey.BooleanKey TRANSLUCENT_DELETED_MESSAGES = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN, KEY_TRANSLUCENT_DELETED_MESSAGES, true, BackupPolicy.NORMAL, ConfigScope.GLOBAL);
    public static final ConfigKey.BooleanKey DISABLE_ADS = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN, KEY_DISABLE_ADS, true, BackupPolicy.NORMAL, ConfigScope.GLOBAL);
    /** Durable device-only maintenance record stored outside resettable {@code nkmrcfg}. */
    public static final ConfigKey.StringKey PENDING_ATTACHMENT_QUARANTINES = ConfigKey.stringKey(
            ConfigStores.STORE_MAINTENANCE, KEY_PENDING_ATTACHMENT_QUARANTINES, "",
            BackupPolicy.DEVICE_ONLY, ConfigScope.GLOBAL, null);
    /** Legacy Phase 6B.1 key location in {@code nkmrcfg}; kept DEVICE_ONLY for backup exclusion & one-time migration. */
    public static final ConfigKey.StringKey LEGACY_PENDING_ATTACHMENT_QUARANTINES = ConfigKey.stringKey(
            ConfigStores.STORE_MAIN, KEY_PENDING_ATTACHMENT_QUARANTINES, "",
            BackupPolicy.DEVICE_ONLY, ConfigScope.GLOBAL, null);

    static {
        registerAll();
    }

    private HistoryConfig() {
    }

    public static boolean isValidAttachmentsSubfolder(String raw) {
        if (raw == null) {
            return false;
        }
        String trimmed = raw.trim();
        return !trimmed.isEmpty() && !trimmed.equals(".") && !trimmed.equals("..")
                && !trimmed.contains("/") && !trimmed.contains("\\") && !trimmed.contains("\0");
    }

    public static String sanitizeAttachmentsSubfolder(String raw) {
        if (!isValidAttachmentsSubfolder(raw)) {
            return DEFAULT_ATTACHMENTS_SUBFOLDER;
        }
        return raw.trim();
    }

    public static void registerAll() {
        ConfigRegistry.register(ENABLE_SAVE_EDITS_HISTORY);
        ConfigRegistry.register(MESSAGE_SAVING_SAVE_MEDIA);
        ConfigRegistry.register(SAVE_MEDIA_IN_PRIVATE_CHATS);
        ConfigRegistry.register(SAVE_MEDIA_IN_PUBLIC_CHANNELS);
        ConfigRegistry.register(SAVE_MEDIA_IN_PRIVATE_CHANNELS);
        ConfigRegistry.register(SAVE_MEDIA_IN_PUBLIC_GROUPS);
        ConfigRegistry.register(SAVE_MEDIA_IN_PRIVATE_GROUPS);
        ConfigRegistry.register(AYU_ATTACHMENTS_SUBFOLDER);
        ConfigRegistry.register(AYU_ATTACHMENTS_MAX_SIZE_MB);
        ConfigRegistry.register(AYU_SAVE_MEDIA_MAX_FILE_MB);
        ConfigRegistry.register(TRANSLUCENT_DELETED_MESSAGES);
        ConfigRegistry.register(DISABLE_ADS);
        ConfigRegistry.register(PENDING_ATTACHMENT_QUARANTINES);
        ConfigRegistry.register(LEGACY_PENDING_ATTACHMENT_QUARANTINES);
    }
}
