package io.github.chiyomeow.chiyogram.features.messages;

import org.telegram.messenger.MessagesController;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import io.github.chiyomeow.chiyogram.core.config.ConfigStore;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;

/**
 * Repository for local chat and user display-name overrides backed by {@link ConfigStores#main()}.
 *
 * <p>Synchronizes Telegram's {@link MessagesController#chatOverrideNameCache} and
 * {@link MessagesController#userOverrideNameCache}, and exposes {@link #invalidateCaches()} so
 * settings backup restores immediately clear stale in-memory overrides.
 */
public final class LocalNameRepository {

    public static final String CHAT_NAME_OVERRIDE_PREFIX = LocalNameConfig.PREFIX_CHAT_NAME_OVERRIDE;
    public static final String USER_NAME_OVERRIDE_PREFIX = LocalNameConfig.PREFIX_USER_NAME_OVERRIDE;

    private static volatile Runnable cacheInvalidationHookForTesting;

    private LocalNameRepository() {
    }

    static void setCacheInvalidationHookForTesting(Runnable hook) {
        cacheInvalidationHookForTesting = hook;
    }

    public static String getChatNameOverride(long chatId) {
        return ConfigStores.main().getString(CHAT_NAME_OVERRIDE_PREFIX + chatId, null);
    }

    public static void setChatNameOverride(long chatId, String name) {
        ConfigStores.main().putString(CHAT_NAME_OVERRIDE_PREFIX + chatId, name);
        putChatCacheSafely(chatId, name);
    }

    public static void clearChatNameOverride(long chatId) {
        ConfigStores.main().remove(CHAT_NAME_OVERRIDE_PREFIX + chatId);
        removeChatCacheSafely(chatId);
    }

    public static String getUserNameOverride(long userId) {
        return ConfigStores.main().getString(USER_NAME_OVERRIDE_PREFIX + userId, null);
    }

    public static void setUserNameOverride(long userId, String name) {
        ConfigStores.main().putString(USER_NAME_OVERRIDE_PREFIX + userId, name);
        putUserCacheSafely(userId, name);
    }

    public static void clearUserNameOverride(long userId) {
        ConfigStores.main().remove(USER_NAME_OVERRIDE_PREFIX + userId);
        removeUserCacheSafely(userId);
    }

    public static void clearAllLocalNameOverrides() {
        ConfigStore store = ConfigStores.main();
        Map<String, ?> all = store.getAll();
        if (all != null && !all.isEmpty()) {
            List<String> keysToRemove = new ArrayList<>();
            for (String key : all.keySet()) {
                if (key != null && (key.startsWith(CHAT_NAME_OVERRIDE_PREFIX)
                        || key.startsWith(USER_NAME_OVERRIDE_PREFIX))) {
                    keysToRemove.add(key);
                }
            }
            if (!keysToRemove.isEmpty()) {
                store.removeAll(keysToRemove);
            }
        }
        invalidateCaches();
    }

    public static void invalidateCaches() {
        Runnable hook = cacheInvalidationHookForTesting;
        if (hook != null) {
            hook.run();
        }
        try {
            MessagesController.chatOverrideNameCache.clear();
            MessagesController.userOverrideNameCache.clear();
        } catch (Throwable ignore) {
        }
    }

    private static void putChatCacheSafely(long chatId, String name) {
        try {
            if (name == null) {
                MessagesController.chatOverrideNameCache.remove(chatId);
            } else {
                MessagesController.chatOverrideNameCache.put(chatId, name);
            }
        } catch (Throwable ignore) {
        }
    }

    private static void removeChatCacheSafely(long chatId) {
        try {
            MessagesController.chatOverrideNameCache.remove(chatId);
        } catch (Throwable ignore) {
        }
    }

    private static void putUserCacheSafely(long userId, String name) {
        try {
            if (name == null) {
                MessagesController.userOverrideNameCache.remove(userId);
            } else {
                MessagesController.userOverrideNameCache.put(userId, name);
            }
        } catch (Throwable ignore) {
        }
    }

    private static void removeUserCacheSafely(long userId) {
        try {
            MessagesController.userOverrideNameCache.remove(userId);
        } catch (Throwable ignore) {
        }
    }
}
