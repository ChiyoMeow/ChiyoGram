package io.github.chiyomeow.chiyogram.features.appearance.peer;

import androidx.annotation.Nullable;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.core.config.ConfigValueType;

/**
 * Local Premium and per-user local peer color / emoji status preferences persisted in {@code nkmrcfg}.
 */
public final class LocalPeerAppearanceConfig {

    public static final String KEY_LOCAL_PREMIUM = "localPremium";
    public static final String KEY_LEGACY_LOCAL_QUOTE_COLOR_DATA = "useLocalQuoteColorData";
    public static final String KEY_LEGACY_LOCAL_EMOJI_STATUS_DATA = "useLocalEmojiStatusData";

    public static final String PREFIX_LOCAL_QUOTE_COLOR = "useLocalQuoteColorData_";
    public static final String PREFIX_LOCAL_EMOJI_STATUS = "useLocalEmojiStatusData_";

    public static final ConfigKey.BooleanKey LOCAL_PREMIUM = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_LOCAL_PREMIUM,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.StringKey LEGACY_LOCAL_QUOTE_COLOR_DATA = ConfigKey.stringKey(
            ConfigStores.STORE_MAIN,
            KEY_LEGACY_LOCAL_QUOTE_COLOR_DATA,
            "",
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            null
    );

    public static final ConfigKey.StringKey LEGACY_LOCAL_EMOJI_STATUS_DATA = ConfigKey.stringKey(
            ConfigStores.STORE_MAIN,
            KEY_LEGACY_LOCAL_EMOJI_STATUS_DATA,
            "",
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            null
    );

    public static final ConfigRegistry.DynamicKeyRule LOCAL_QUOTE_COLOR_RULE =
            new ConfigRegistry.DynamicKeyRule(
                    ConfigStores.STORE_MAIN,
                    "localQuoteColorData",
                    key -> matchesSignedLongSuffix(key, PREFIX_LOCAL_QUOTE_COLOR),
                    ConfigValueType.STRING,
                    BackupPolicy.NORMAL,
                    ConfigScope.USER_ID
            );

    public static final ConfigRegistry.DynamicKeyRule LOCAL_EMOJI_STATUS_RULE =
            new ConfigRegistry.DynamicKeyRule(
                    ConfigStores.STORE_MAIN,
                    "localEmojiStatusData",
                    key -> matchesSignedLongSuffix(key, PREFIX_LOCAL_EMOJI_STATUS),
                    ConfigValueType.STRING,
                    BackupPolicy.NORMAL,
                    ConfigScope.USER_ID
            );

    static {
        registerAll();
    }

    private LocalPeerAppearanceConfig() {
    }

    public static void registerAll() {
        ConfigRegistry.register(LOCAL_PREMIUM);
        ConfigRegistry.register(LEGACY_LOCAL_QUOTE_COLOR_DATA);
        ConfigRegistry.register(LEGACY_LOCAL_EMOJI_STATUS_DATA);
        ConfigRegistry.registerDynamicRule(LOCAL_QUOTE_COLOR_RULE);
        ConfigRegistry.registerDynamicRule(LOCAL_EMOJI_STATUS_RULE);
    }

    static boolean matchesSignedLongSuffix(@Nullable String key, String prefix) {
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
