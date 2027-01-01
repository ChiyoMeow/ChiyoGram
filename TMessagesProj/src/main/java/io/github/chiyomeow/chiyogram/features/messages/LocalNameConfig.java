package io.github.chiyomeow.chiyogram.features.messages;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.core.config.ConfigValueType;

/**
 * Dynamic preference schema for local chat and user display-name overrides.
 *
 * <p>Real Telegram {@code Chat.id} values persisted by {@link LocalNameRepository} are positive
 * longs, while legacy or channel keys may also use signed longs; both forms are preserved.
 */
public final class LocalNameConfig {

    public static final String PREFIX_CHAT_NAME_OVERRIDE = "chatNameOverride_";
    public static final String PREFIX_USER_NAME_OVERRIDE = "userNameOverride_";

    private static final ConfigRegistry.DynamicKeyRule RULE_CHAT_NAME_OVERRIDE =
            new ConfigRegistry.DynamicKeyRule(
                    ConfigStores.STORE_MAIN,
                    "chatNameOverride",
                    k -> matchesSignedLongSuffix(k, PREFIX_CHAT_NAME_OVERRIDE),
                    ConfigValueType.STRING,
                    BackupPolicy.NORMAL,
                    ConfigScope.USER_DIALOG
            );

    private static final ConfigRegistry.DynamicKeyRule RULE_USER_NAME_OVERRIDE =
            new ConfigRegistry.DynamicKeyRule(
                    ConfigStores.STORE_MAIN,
                    "userNameOverride",
                    k -> matchesSignedLongSuffix(k, PREFIX_USER_NAME_OVERRIDE),
                    ConfigValueType.STRING,
                    BackupPolicy.NORMAL,
                    ConfigScope.USER_DIALOG
            );

    private LocalNameConfig() {
    }

    public static void registerAll() {
        ConfigRegistry.registerDynamicRule(RULE_CHAT_NAME_OVERRIDE);
        ConfigRegistry.registerDynamicRule(RULE_USER_NAME_OVERRIDE);
    }

    static boolean matchesSignedLongSuffix(String key, String prefix) {
        if (key == null || !key.startsWith(prefix)) {
            return false;
        }
        String suffix = key.substring(prefix.length());
        if (suffix.isEmpty()) {
            return false;
        }
        int start = 0;
        char first = suffix.charAt(0);
        if (first == '-') {
            if (suffix.length() == 1) {
                return false;
            }
            start = 1;
        } else if (first == '+') {
            return false;
        }
        for (int i = start; i < suffix.length(); i++) {
            char c = suffix.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        try {
            Long.parseLong(suffix);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }
}
