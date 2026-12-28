package io.github.chiyomeow.chiyogram.features.filters;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;

/**
 * Configuration owner for regex message filters, shadow-ban lists, and blocked-peer filtering
 * persisted in {@code nkmrcfg}.
 */
public final class FilterConfig {

    public static final String KEY_IGNORE_BLOCKED = "IgnoreBlocked";
    public static final String KEY_REGEX_FILTERS_ENABLED = "RegexFilters";
    public static final String KEY_REGEX_FILTERS_DATA = "RegexFiltersData";
    public static final String KEY_REGEX_FILTERS_ENABLE_IN_CHATS = "RegexFiltersEnableInChats";
    public static final String KEY_REGEX_CHAT_FILTERS_DATA = "RegexChatFiltersData";
    public static final String KEY_REGEX_FILTERS_EXCLUDED_DIALOGS = "RegexFiltersExcludedDialogs";
    public static final String KEY_BLOCKED_CHANNELS_DATA = "BlockedChannelsData";
    public static final String KEY_CUSTOM_FILTERED_USERS_DATA = "CustomFilteredUsersData";

    public static final ConfigKey.BooleanKey IGNORE_BLOCKED = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_IGNORE_BLOCKED,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey REGEX_FILTERS_ENABLED = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_REGEX_FILTERS_ENABLED,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.StringKey REGEX_FILTERS_DATA = ConfigKey.stringKey(
            ConfigStores.STORE_MAIN,
            KEY_REGEX_FILTERS_DATA,
            "[]",
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            null
    );

    public static final ConfigKey.BooleanKey REGEX_FILTERS_ENABLE_IN_CHATS = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_REGEX_FILTERS_ENABLE_IN_CHATS,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.StringKey REGEX_CHAT_FILTERS_DATA = ConfigKey.stringKey(
            ConfigStores.STORE_MAIN,
            KEY_REGEX_CHAT_FILTERS_DATA,
            "[]",
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            null
    );

    public static final ConfigKey.StringKey REGEX_FILTERS_EXCLUDED_DIALOGS = ConfigKey.stringKey(
            ConfigStores.STORE_MAIN,
            KEY_REGEX_FILTERS_EXCLUDED_DIALOGS,
            "[]",
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            null
    );

    public static final ConfigKey.StringKey BLOCKED_CHANNELS_DATA = ConfigKey.stringKey(
            ConfigStores.STORE_MAIN,
            KEY_BLOCKED_CHANNELS_DATA,
            "[]",
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            null
    );

    public static final ConfigKey.StringKey CUSTOM_FILTERED_USERS_DATA = ConfigKey.stringKey(
            ConfigStores.STORE_MAIN,
            KEY_CUSTOM_FILTERED_USERS_DATA,
            "[]",
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            null
    );

    static {
        registerAll();
    }

    private FilterConfig() {
    }

    public static void registerAll() {
        ConfigRegistry.register(IGNORE_BLOCKED);
        ConfigRegistry.register(REGEX_FILTERS_ENABLED);
        ConfigRegistry.register(REGEX_FILTERS_DATA);
        ConfigRegistry.register(REGEX_FILTERS_ENABLE_IN_CHATS);
        ConfigRegistry.register(REGEX_CHAT_FILTERS_DATA);
        ConfigRegistry.register(REGEX_FILTERS_EXCLUDED_DIALOGS);
        ConfigRegistry.register(BLOCKED_CHANNELS_DATA);
        ConfigRegistry.register(CUSTOM_FILTERED_USERS_DATA);
    }
}
