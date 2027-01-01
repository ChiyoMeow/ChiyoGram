package io.github.chiyomeow.chiyogram.features.gestures;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;

/**
 * Chat gesture preferences persisted in {@code nkmrcfg}.
 */
public final class GestureConfig {

    public static final String KEY_DOUBLE_TAP_ACTION = "DoubleTapAction";
    public static final String KEY_DOUBLE_TAP_ACTION_OUT = "DoubleTapActionOut";

    public static final ConfigKey.IntKey DOUBLE_TAP_ACTION = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            KEY_DOUBLE_TAP_ACTION,
            DoubleTapAction.TRANSLATE,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            DoubleTapAction::isValid
    );

    public static final ConfigKey.IntKey DOUBLE_TAP_ACTION_OUT = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            KEY_DOUBLE_TAP_ACTION_OUT,
            DoubleTapAction.EDIT,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            DoubleTapAction::isValid
    );

    static {
        registerAll();
    }

    private GestureConfig() {
    }

    public static void registerAll() {
        ConfigRegistry.register(DOUBLE_TAP_ACTION);
        ConfigRegistry.register(DOUBLE_TAP_ACTION_OUT);
    }
}
