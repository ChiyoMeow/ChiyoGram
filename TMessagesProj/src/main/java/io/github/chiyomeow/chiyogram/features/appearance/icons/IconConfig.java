package io.github.chiyomeow.chiyogram.features.appearance.icons;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStore;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;

/**
 * Icon pack and notification icon preferences persisted in {@code nkmrcfg}.
 */
public final class IconConfig {

    public static final int ICON_PACK_DEFAULT = 0;
    public static final int ICON_PACK_SOLAR = 1;

    public static final int NOTIFICATION_ICON_TELEGRAM = 0;
    public static final int NOTIFICATION_ICON_CHIYOGRAM = 1;

    public static final String KEY_ICON_REPLACEMENTS = "IconReplacements";
    public static final String KEY_NOTIFICATION_ICON = "NotificationIcon";

    public static final ConfigKey.IntKey ICON_REPLACEMENTS = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            KEY_ICON_REPLACEMENTS,
            ICON_PACK_DEFAULT,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            v -> v >= ICON_PACK_DEFAULT && v <= ICON_PACK_SOLAR
    );

    public static final ConfigKey.IntKey NOTIFICATION_ICON = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            KEY_NOTIFICATION_ICON,
            NOTIFICATION_ICON_CHIYOGRAM,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            v -> v >= NOTIFICATION_ICON_TELEGRAM && v <= NOTIFICATION_ICON_CHIYOGRAM
    );

    public static final List<ConfigKey<?>> ALL_KEYS = Collections.unmodifiableList(Arrays.asList(
            ICON_REPLACEMENTS,
            NOTIFICATION_ICON
    ));

    private IconConfig() {
    }

    public static void registerAll() {
        for (ConfigKey<?> key : ALL_KEYS) {
            ConfigRegistry.register(key);
        }
    }

    /**
     * Normalizes removed upstream fork notification icon values ({@code 2=Nagram}, {@code 3=NekoX},
     * {@code 4=legacy ChiyoGram}) or out-of-range values to {@link #NOTIFICATION_ICON_CHIYOGRAM}.
     */
    public static void migrateLegacy() {
        ConfigStore store = ConfigStores.get(ConfigStores.STORE_MAIN);
        if (store.contains(KEY_NOTIFICATION_ICON)) {
            int raw = store.getInt(KEY_NOTIFICATION_ICON, NOTIFICATION_ICON_CHIYOGRAM);
            if (raw < NOTIFICATION_ICON_TELEGRAM || raw > NOTIFICATION_ICON_CHIYOGRAM) {
                NOTIFICATION_ICON.set(NOTIFICATION_ICON_CHIYOGRAM);
            }
        }
    }

    public static int getIconReplacements() {
        return ICON_REPLACEMENTS.get();
    }

    public static int getNotificationIcon() {
        return NOTIFICATION_ICON.get();
    }
}
