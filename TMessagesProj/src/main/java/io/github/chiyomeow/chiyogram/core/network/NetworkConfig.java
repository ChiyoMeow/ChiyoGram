package io.github.chiyomeow.chiyogram.core.network;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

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
            BackupPolicy.EXPLICIT_OPT_IN,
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

    /**
     * Reconciles {@code DnsType} and {@code CustomDoH} during backup restore so a backup exported
     * without opt-in secrets never leaves a target device stuck on {@link #DNS_TYPE_CUSTOM_DOH}
     * without a valid custom DoH endpoint, nor silently activates an inactive leftover local URL.
     */
    public static void reconcileImportedPreferences(
            @Nullable Map<String, Object> importedNeko,
            @Nullable Map<String, ?> existingNeko
    ) {
        if (importedNeko == null) {
            return;
        }
        boolean hasImportedCustomDoh = importedNeko.containsKey(KEY_CUSTOM_DOH);
        String importedCustomDoh = importedNeko.get(KEY_CUSTOM_DOH) instanceof String s ? s : null;
        boolean importedCustomDohValid = importedCustomDoh != null
                && !parseValidCustomDohUrls(importedCustomDoh).isEmpty();

        Object rawImportedDnsType = importedNeko.get(KEY_DNS_TYPE);
        if (!(rawImportedDnsType instanceof Integer importedDnsType)
                || importedDnsType != DNS_TYPE_CUSTOM_DOH) {
            return;
        }

        if (hasImportedCustomDoh) {
            if (!importedCustomDohValid) {
                importedNeko.put(KEY_DNS_TYPE, DNS_TYPE_DEFAULT);
            }
            return;
        }

        // Backup requested DNS_TYPE_CUSTOM_DOH without exporting CustomDoH (e.g. default backup).
        // Keep CUSTOM_DOH only if this device was already actively using a valid custom DoH URL;
        // otherwise fall back cleanly to DNS_TYPE_DEFAULT.
        boolean existingAlreadyUsingValidCustomDoh = false;
        if (existingNeko != null) {
            Object rawExistingType = existingNeko.get(KEY_DNS_TYPE);
            Object rawExistingDoh = existingNeko.get(KEY_CUSTOM_DOH);
            if (rawExistingType instanceof Integer existingType
                    && existingType == DNS_TYPE_CUSTOM_DOH
                    && rawExistingDoh instanceof String existingDoh
                    && !parseValidCustomDohUrls(existingDoh).isEmpty()) {
                existingAlreadyUsingValidCustomDoh = true;
            }
        }
        if (!existingAlreadyUsingValidCustomDoh) {
            importedNeko.put(KEY_DNS_TYPE, DNS_TYPE_DEFAULT);
        }
    }
}
