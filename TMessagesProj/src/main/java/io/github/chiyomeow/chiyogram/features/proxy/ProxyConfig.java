package io.github.chiyomeow.chiyogram.features.proxy;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;

/**
 * Proxy automation configuration persisted in {@code nkmrcfg}.
 */
public final class ProxyConfig {

    public static final String KEY_DISABLE_PROXY_WHEN_VPN_ENABLED = "DisableProxyWhenVpnEnabled";

    public static final ConfigKey.BooleanKey DISABLE_PROXY_WHEN_VPN_ENABLED = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_DISABLE_PROXY_WHEN_VPN_ENABLED,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    static {
        registerAll();
    }

    private ProxyConfig() {
    }

    public static void registerAll() {
        ConfigRegistry.register(DISABLE_PROXY_WHEN_VPN_ENABLED);
    }
}
