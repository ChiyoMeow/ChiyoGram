package io.github.chiyomeow.chiyogram.features.folders;

import androidx.annotation.Nullable;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.core.config.ConfigValueType;

/**
 * Per-dialog tri-state forum tabs configuration persisted in {@code nkmrcfg} under
 * {@code customForumTabs_<dialogId>}.
 *
 * <p>Tri-state semantics MUST be preserved:
 * <ul>
 *     <li>Key absent ({@link #hasCustomForumTabsConfig(long)} == {@code false}): inherit Telegram default.</li>
 *     <li>Key {@code true}: force forum tabs layout.</li>
 *     <li>Key {@code false}: force forum list layout.</li>
 * </ul>
 */
public final class DialogConfig {

    public static final String CUSTOM_FORUM_TAB_PREFIX = "customForumTabs_";

    public static final ConfigRegistry.DynamicKeyRule CUSTOM_FORUM_TABS_RULE =
            new ConfigRegistry.DynamicKeyRule(
                    ConfigStores.STORE_MAIN,
                    "customForumTabs",
                    DialogConfig::isCustomForumTabsKey,
                    ConfigValueType.BOOLEAN,
                    BackupPolicy.NORMAL,
                    ConfigScope.USER_DIALOG
            );

    static {
        registerAll();
    }

    private DialogConfig() {
    }

    public static void registerAll() {
        ConfigRegistry.registerDynamicRule(CUSTOM_FORUM_TABS_RULE);
    }

    public static String getCustomForumTabsKey(long dialogId) {
        return CUSTOM_FORUM_TAB_PREFIX + dialogId;
    }

    public static boolean isCustomForumTabsKey(@Nullable String key) {
        if (key == null || !key.startsWith(CUSTOM_FORUM_TAB_PREFIX)) {
            return false;
        }
        String suffix = key.substring(CUSTOM_FORUM_TAB_PREFIX.length());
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

    public static boolean hasCustomForumTabsConfig(long dialogId) {
        return ConfigStores.main().contains(getCustomForumTabsKey(dialogId));
    }

    public static boolean isCustomForumTabsEnable(long dialogId) {
        return ConfigStores.main().getBoolean(getCustomForumTabsKey(dialogId), false);
    }

    @Nullable
    public static Boolean getCustomForumTabsOverride(long dialogId) {
        String key = getCustomForumTabsKey(dialogId);
        if (!ConfigStores.main().contains(key)) {
            return null;
        }
        return ConfigStores.main().getBoolean(key, false);
    }

    public static void setCustomForumTabsEnable(long dialogId, boolean enable) {
        ConfigStores.main().putBoolean(getCustomForumTabsKey(dialogId), enable);
    }

    public static void removeCustomForumTabsConfig(long dialogId) {
        ConfigStores.main().remove(getCustomForumTabsKey(dialogId));
    }
}
