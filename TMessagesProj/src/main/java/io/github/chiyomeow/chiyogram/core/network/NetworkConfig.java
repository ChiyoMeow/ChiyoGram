package io.github.chiyomeow.chiyogram.core.network;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import okhttp3.HttpUrl;

/**
 * Network, IPv6, and DNS-over-HTTPS configuration persisted in {@code nkmrcfg}.
 */
public final class NetworkConfig {

    public static final int DNS_TYPE_DEFAULT = 0;
    public static final int DNS_TYPE_NAX = 1;
    public static final int DNS_TYPE_SYSTEM = 2;
    public static final int DNS_TYPE_CUSTOM_DOH = 3;

    public static final String KEY_DNS_TYPE = "DnsType";
    public static final String KEY_CUSTOM_DOH = "CustomDoH";
    public static final String KEY_USE_IPV6 = "IPv6";

    public static final ConfigKey.IntKey DNS_TYPE = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            KEY_DNS_TYPE,
            DNS_TYPE_DEFAULT,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            v -> v >= DNS_TYPE_DEFAULT && v <= DNS_TYPE_CUSTOM_DOH
    );

    public static final ConfigKey.StringKey CUSTOM_DOH = ConfigKey.stringKey(
            ConfigStores.STORE_MAIN,
            KEY_CUSTOM_DOH,
            "",
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            null
    );

    public static final ConfigKey.BooleanKey USE_IPV6 = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_USE_IPV6,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    static {
        registerAll();
    }

    private NetworkConfig() {
    }

    public static void registerAll() {
        ConfigRegistry.register(DNS_TYPE);
        ConfigRegistry.register(CUSTOM_DOH);
        ConfigRegistry.register(USE_IPV6);
    }

    /**
     * Parses a comma-separated list of custom DoH endpoints, keeping only valid {@code https://} URLs.
     */
    public static List<String> parseValidCustomDohUrls(@Nullable String raw) {
        if (raw == null || raw.isEmpty()) {
            return Collections.emptyList();
        }
        String[] parts = raw.split(",");
        List<String> valid = new ArrayList<>();
        for (String part : parts) {
            String trimmed = part.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            HttpUrl parsed = HttpUrl.parse(trimmed);
            if (parsed != null && parsed.isHttps()) {
                valid.add(trimmed);
            }
        }
        return valid;
    }
}
