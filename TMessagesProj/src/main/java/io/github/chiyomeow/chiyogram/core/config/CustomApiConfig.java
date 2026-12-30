package io.github.chiyomeow.chiyogram.core.config;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.BuildConfig;

/**
 * Typed configuration for custom Telegram API credentials persisted in the isolated
 * {@code nekox_config} namespace ({@link ConfigStores#STORE_LEGACY_API}) with
 * {@link BackupPolicy#NEVER}.
 *
 * <p>Replaces legacy {@code tw.nekomimi.nekogram.NekoXConfig} credential persistence while
 * preserving exact physical SharedPreferences store and key names ({@code custom_api},
 * {@code custom_app_id}, {@code custom_app_hash}).
 */
public final class CustomApiConfig {

    public static final int API_TYPE_DEFAULT = 0;
    public static final int API_TYPE_CUSTOM = 3;

    public static final String KEY_CUSTOM_API = "custom_api";
    public static final String KEY_CUSTOM_APP_ID = "custom_app_id";
    public static final String KEY_CUSTOM_APP_HASH = "custom_app_hash";

    public static final int APP_HASH_LENGTH = 32;

    public static final ConfigKey.IntKey CUSTOM_API = ConfigKey.intKey(
            ConfigStores.STORE_LEGACY_API,
            KEY_CUSTOM_API,
            API_TYPE_DEFAULT,
            BackupPolicy.NEVER,
            ConfigScope.DEVICE,
            v -> v == API_TYPE_DEFAULT || v == API_TYPE_CUSTOM
    );

    public static final ConfigKey.IntKey CUSTOM_APP_ID = ConfigKey.intKey(
            ConfigStores.STORE_LEGACY_API,
            KEY_CUSTOM_APP_ID,
            0,
            BackupPolicy.NEVER,
            ConfigScope.DEVICE,
            v -> v >= 0
    );

    public static final ConfigKey.StringKey CUSTOM_APP_HASH = ConfigKey.stringKey(
            ConfigStores.STORE_LEGACY_API,
            KEY_CUSTOM_APP_HASH,
            "",
            BackupPolicy.NEVER,
            ConfigScope.DEVICE,
            null
    );

    static {
        registerAll();
    }

    private CustomApiConfig() {
    }

    public static void registerAll() {
        ConfigRegistry.register(CUSTOM_API);
        ConfigRegistry.register(CUSTOM_APP_ID);
        ConfigRegistry.register(CUSTOM_APP_HASH);
    }

    public static boolean isCustomApiEnabled() {
        return CUSTOM_API.get() == API_TYPE_CUSTOM
                && isValidCustomAppId(CUSTOM_APP_ID.get())
                && isValidCustomAppHash(CUSTOM_APP_HASH.get());
    }

    public static boolean isCustomApiSelected() {
        return CUSTOM_API.get() == API_TYPE_CUSTOM;
    }

    public static int getStoredCustomAppId() {
        return CUSTOM_APP_ID.get();
    }

    @NonNull
    public static String getStoredCustomAppHash() {
        String value = CUSTOM_APP_HASH.get();
        return value != null ? value : "";
    }

    public static int currentAppId() {
        return currentAppId(BuildConfig.APP_ID);
    }

    public static int currentAppId(int defaultAppId) {
        return isCustomApiEnabled() ? CUSTOM_APP_ID.get() : defaultAppId;
    }

    @NonNull
    public static String currentAppHash() {
        return currentAppHash(BuildConfig.APP_HASH);
    }

    @NonNull
    public static String currentAppHash(@NonNull String defaultAppHash) {
        return isCustomApiEnabled() ? getStoredCustomAppHash() : defaultAppHash;
    }

    public static boolean isValidCustomAppId(int appId) {
        return appId > 0;
    }

    public static boolean isValidCustomAppHash(@Nullable String appHash) {
        if (appHash == null) {
            return false;
        }
        String trimmed = appHash.trim();
        return trimmed.length() == APP_HASH_LENGTH;
    }

    /**
     * Atomically saves validated custom API credentials into {@code nekox_config}.
     */
    public static void setCustomApi(int appId, @NonNull String appHash) {
        if (!isValidCustomAppId(appId)) {
            throw new IllegalArgumentException("Invalid custom App ID: " + appId);
        }
        String trimmedHash = appHash != null ? appHash.trim() : "";
        if (!isValidCustomAppHash(trimmedHash)) {
            throw new IllegalArgumentException("Invalid custom App Hash length");
        }
        ConfigStores.get(ConfigStores.STORE_LEGACY_API).edit(batch -> {
            batch.putInt(KEY_CUSTOM_API, API_TYPE_CUSTOM);
            batch.putInt(KEY_CUSTOM_APP_ID, appId);
            batch.putString(KEY_CUSTOM_APP_HASH, trimmedHash);
        });
    }

    /**
     * Atomically resets custom API credentials back to the default build credentials.
     */
    public static void resetToDefault() {
        ConfigStores.get(ConfigStores.STORE_LEGACY_API).edit(batch -> {
            batch.putInt(KEY_CUSTOM_API, API_TYPE_DEFAULT);
            batch.putInt(KEY_CUSTOM_APP_ID, 0);
            batch.putString(KEY_CUSTOM_APP_HASH, "");
        });
    }
}
