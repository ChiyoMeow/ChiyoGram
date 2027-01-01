package io.github.chiyomeow.chiyogram.updater;

import java.io.File;
import java.util.Arrays;
import java.util.List;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStore;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;

/**
 * Manages device-local updater cache metadata ({@code chiyo_updater}):
 * per-channel ETags, cached GitHub JSON payloads, discovered release info,
 * dismissed version codes, rate-limit windows, and cache directory cleanup.
 *
 * <p>Kept strictly separate from {@link UpdateConfig} so user preferences and
 * ephemeral device caches have distinct lifecycles and backup policies.
 */
public final class UpdateCache {

    public static final String KEY_LAST_CHECK_TIME = "last_check_time";
    public static final String KEY_RATE_LIMIT_UNTIL = "rate_limit_until";
    public static final String KEY_ETAG_RELEASE = "etag_release";
    public static final String KEY_ETAG_BETA = "etag_beta";
    public static final String KEY_CACHED_JSON_RELEASE = "cached_json_release";
    public static final String KEY_CACHED_JSON_BETA = "cached_json_beta";
    public static final String KEY_CACHED_UPDATE = "cached_update_info";
    public static final String KEY_DISMISSED_VERSION = "dismissed_version_code";

    private static final List<String> ALL_CACHE_KEYS = Arrays.asList(
            KEY_CACHED_UPDATE,
            KEY_DISMISSED_VERSION,
            KEY_ETAG_RELEASE,
            KEY_ETAG_BETA,
            KEY_CACHED_JSON_RELEASE,
            KEY_CACHED_JSON_BETA,
            KEY_LAST_CHECK_TIME,
            KEY_RATE_LIMIT_UNTIL
    );

    public static final ConfigKey.LongKey LAST_CHECK_TIME = ConfigRegistry.register(
            ConfigKey.longKey(ConfigStores.STORE_UPDATER, KEY_LAST_CHECK_TIME, 0L, BackupPolicy.DEVICE_ONLY, ConfigScope.DEVICE, null));
    public static final ConfigKey.LongKey RATE_LIMIT_UNTIL = ConfigRegistry.register(
            ConfigKey.longKey(ConfigStores.STORE_UPDATER, KEY_RATE_LIMIT_UNTIL, 0L, BackupPolicy.DEVICE_ONLY, ConfigScope.DEVICE, null));
    public static final ConfigKey.StringKey ETAG_RELEASE = ConfigRegistry.register(
            ConfigKey.stringKey(ConfigStores.STORE_UPDATER, KEY_ETAG_RELEASE, null, BackupPolicy.DEVICE_ONLY, ConfigScope.DEVICE, null));
    public static final ConfigKey.StringKey ETAG_BETA = ConfigRegistry.register(
            ConfigKey.stringKey(ConfigStores.STORE_UPDATER, KEY_ETAG_BETA, null, BackupPolicy.DEVICE_ONLY, ConfigScope.DEVICE, null));
    public static final ConfigKey.StringKey CACHED_JSON_RELEASE = ConfigRegistry.register(
            ConfigKey.stringKey(ConfigStores.STORE_UPDATER, KEY_CACHED_JSON_RELEASE, null, BackupPolicy.DEVICE_ONLY, ConfigScope.DEVICE, null));
    public static final ConfigKey.StringKey CACHED_JSON_BETA = ConfigRegistry.register(
            ConfigKey.stringKey(ConfigStores.STORE_UPDATER, KEY_CACHED_JSON_BETA, null, BackupPolicy.DEVICE_ONLY, ConfigScope.DEVICE, null));
    public static final ConfigKey.StringKey CACHED_UPDATE = ConfigRegistry.register(
            ConfigKey.stringKey(ConfigStores.STORE_UPDATER, KEY_CACHED_UPDATE, null, BackupPolicy.DEVICE_ONLY, ConfigScope.DEVICE, null));
    public static final ConfigKey.LongKey DISMISSED_VERSION = ConfigRegistry.register(
            ConfigKey.longKey(ConfigStores.STORE_UPDATER, KEY_DISMISSED_VERSION, -1L, BackupPolicy.DEVICE_ONLY, ConfigScope.DEVICE, null));

    private final ConfigStore store;

    public UpdateCache() {
        this(ConfigStores.updater());
    }

    public UpdateCache(ConfigStore store) {
        this.store = store;
    }

    public static void register() {
        ConfigRegistry.register(LAST_CHECK_TIME);
        ConfigRegistry.register(RATE_LIMIT_UNTIL);
        ConfigRegistry.register(ETAG_RELEASE);
        ConfigRegistry.register(ETAG_BETA);
        ConfigRegistry.register(CACHED_JSON_RELEASE);
        ConfigRegistry.register(CACHED_JSON_BETA);
        ConfigRegistry.register(CACHED_UPDATE);
        ConfigRegistry.register(DISMISSED_VERSION);
    }

    public long getLastCheckTime() {
        return store.getLong(KEY_LAST_CHECK_TIME, 0L);
    }

    public void setLastCheckTime(long epochMs) {
        store.putLong(KEY_LAST_CHECK_TIME, epochMs);
    }

    public long getRateLimitUntil() {
        return store.getLong(KEY_RATE_LIMIT_UNTIL, 0L);
    }

    public void setRateLimitUntil(long epochMs) {
        store.putLong(KEY_RATE_LIMIT_UNTIL, epochMs);
    }

    public void clearRateLimit() {
        store.remove(KEY_RATE_LIMIT_UNTIL);
    }

    public String getEtag(boolean includePrerelease) {
        return store.getString(includePrerelease ? KEY_ETAG_BETA : KEY_ETAG_RELEASE, null);
    }

    public String getCachedApiJson(boolean includePrerelease) {
        return store.getString(includePrerelease ? KEY_CACHED_JSON_BETA : KEY_CACHED_JSON_RELEASE, null);
    }

    public void recordFreshApiResponse(boolean includePrerelease, String rawJson, String etag, long checkTimeMs) {
        String jsonKey = includePrerelease ? KEY_CACHED_JSON_BETA : KEY_CACHED_JSON_RELEASE;
        String etagKey = includePrerelease ? KEY_ETAG_BETA : KEY_ETAG_RELEASE;
        store.edit(editor -> {
            editor.putString(jsonKey, rawJson);
            editor.putLong(KEY_LAST_CHECK_TIME, checkTimeMs);
            editor.remove(KEY_RATE_LIMIT_UNTIL);
            if (etag != null && !etag.isEmpty()) {
                editor.putString(etagKey, etag);
            } else {
                editor.remove(etagKey);
            }
        });
    }

    public void recordNotModifiedCheck(long checkTimeMs) {
        store.edit(editor -> {
            editor.putLong(KEY_LAST_CHECK_TIME, checkTimeMs);
            editor.remove(KEY_RATE_LIMIT_UNTIL);
        });
    }

    public void recordNotFound(long checkTimeMs) {
        store.edit(editor -> {
            editor.putLong(KEY_LAST_CHECK_TIME, checkTimeMs);
            editor.remove(KEY_RATE_LIMIT_UNTIL);
            editor.remove(KEY_CACHED_UPDATE);
        });
    }

    public UpdateReleaseInfo getCachedRelease() {
        String json = store.getString(KEY_CACHED_UPDATE, null);
        return UpdateReleaseInfo.fromJsonString(json);
    }

    public void saveCachedRelease(UpdateReleaseInfo release) {
        if (release == null) {
            clearCachedRelease();
        } else {
            store.putString(KEY_CACHED_UPDATE, release.toJsonString());
        }
    }

    public void clearCachedRelease() {
        store.remove(KEY_CACHED_UPDATE);
    }

    public boolean isPopupDismissedFor(UpdateReleaseInfo release) {
        if (release == null) {
            return false;
        }
        return store.getLong(KEY_DISMISSED_VERSION, -1L) == release.versionCode;
    }

    public void dismissPopupFor(UpdateReleaseInfo release) {
        if (release != null) {
            store.putLong(KEY_DISMISSED_VERSION, release.versionCode);
        }
    }

    public void clearOnChannelChanged() {
        store.edit(editor -> editor.removeAll(Arrays.asList(KEY_CACHED_UPDATE, KEY_DISMISSED_VERSION)));
    }

    public void clearAll(File updatesDir) {
        store.edit(editor -> editor.removeAll(ALL_CACHE_KEYS));
        cleanDirectory(updatesDir, null);
    }

    @SuppressWarnings("ResultOfMethodCallIgnored")
    public static void cleanDirectory(File dir, File keepFile) {
        if (dir == null || !dir.isDirectory()) {
            return;
        }
        File[] children = dir.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            if (keepFile != null && keepFile.equals(child)) {
                continue;
            }
            if (child.isDirectory()) {
                cleanDirectory(child, null);
            }
            child.delete();
        }
    }
}
