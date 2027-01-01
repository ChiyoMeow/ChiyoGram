package io.github.chiyomeow.chiyogram.features.messages;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;

/**
 * Configuration keys and constants for pinned reactions in chats and channels.
 */
public final class PinnedReactionsConfig {

    public static final int PINNED_REACTIONS_LIMIT = 7;

    public static final String KEY_USE_PINNED_REACTIONS_CHATS = "UsePinnedReactionsChats";
    public static final String KEY_PINNED_REACTIONS_CHATS = "PinnedReactionsChats";
    public static final String KEY_USE_PINNED_REACTIONS_CHANNELS = "UsePinnedReactionsChannels";
    public static final String KEY_PINNED_REACTIONS_CHANNELS = "PinnedReactionsChannels";

    public static final ConfigKey.BooleanKey USE_PINNED_REACTIONS_CHATS = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_USE_PINNED_REACTIONS_CHATS,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.StringKey PINNED_REACTIONS_CHATS = ConfigKey.stringKey(
            ConfigStores.STORE_MAIN,
            KEY_PINNED_REACTIONS_CHATS,
            "[]",
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            null
    );

    public static final ConfigKey.BooleanKey USE_PINNED_REACTIONS_CHANNELS = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_USE_PINNED_REACTIONS_CHANNELS,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.StringKey PINNED_REACTIONS_CHANNELS = ConfigKey.stringKey(
            ConfigStores.STORE_MAIN,
            KEY_PINNED_REACTIONS_CHANNELS,
            "[]",
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            null
    );

    public static final List<ConfigKey<?>> ALL_KEYS = Collections.unmodifiableList(Arrays.asList(
            USE_PINNED_REACTIONS_CHATS,
            PINNED_REACTIONS_CHATS,
            USE_PINNED_REACTIONS_CHANNELS,
            PINNED_REACTIONS_CHANNELS
    ));

    private PinnedReactionsConfig() {
    }

    public static void registerAll() {
        for (ConfigKey<?> key : ALL_KEYS) {
            ConfigRegistry.register(key);
        }
    }
}
