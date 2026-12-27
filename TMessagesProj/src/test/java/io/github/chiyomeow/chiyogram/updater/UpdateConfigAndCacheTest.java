package io.github.chiyomeow.chiyogram.updater;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigStore;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import tw.nekomimi.nekogram.helpers.SettingsBackupCodec;

public class UpdateConfigAndCacheTest {

    private static final String VALID_SHA256 =
            "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";
    private static final String VALID_URL =
            "https://github.com/ChiyoMeow/ChiyoGram/releases/download/v13.4.6-Fraisier/app.apk";

    @Before
    public void setUp() {
        ConfigStores.setFactoryForTesting(ConfigStores.InMemoryConfigStore::new);
        ConfigRegistry.clearForTesting();
        UpdateConfig.register();
        UpdateCache.register();
    }

    @After
    public void tearDown() {
        ConfigRegistry.clearForTesting();
        ConfigStores.resetForTesting();
    }

    @Test
    public void updateConfigDefaultsToOffAndSupportsAllThreeChannels() {
        assertEquals(UpdateConfig.CHANNEL_OFF, UpdateConfig.getChannel());
        assertFalse(UpdateConfig.isAutoCheckEnabled());
        assertFalse(UpdateConfig.includesPrerelease());

        UpdateConfig.setChannel(UpdateConfig.CHANNEL_RELEASE);
        assertEquals(UpdateConfig.CHANNEL_RELEASE, UpdateConfig.getChannel());
        assertTrue(UpdateConfig.isAutoCheckEnabled());
        assertFalse(UpdateConfig.includesPrerelease());
        assertEquals(1, ConfigStores.main().getInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, -1));

        UpdateConfig.setChannel(UpdateConfig.CHANNEL_BETA);
        assertEquals(UpdateConfig.CHANNEL_BETA, UpdateConfig.getChannel());
        assertTrue(UpdateConfig.isAutoCheckEnabled());
        assertTrue(UpdateConfig.includesPrerelease());

        try {
            UpdateConfig.setChannel(3);
            fail("Expected invalid channel to be rejected");
        } catch (IllegalArgumentException expected) {
        }

        // Corrupted persisted value clamps back to safe OFF default
        ConfigStores.main().putInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, -5);
        assertEquals(UpdateConfig.CHANNEL_OFF, UpdateConfig.getChannel());
    }

    @Test
    public void channelFilterBlocksPrereleaseOutsideBetaChannel() {
        UpdateReleaseInfo stable = sampleRelease(1269L, false);
        UpdateReleaseInfo beta = sampleRelease(1270L, true);

        UpdateConfig.setChannel(UpdateConfig.CHANNEL_OFF);
        assertTrue(UpdateConfig.isReleaseAllowedForCurrentChannel(stable));
        assertFalse(UpdateConfig.isReleaseAllowedForCurrentChannel(beta));

        UpdateConfig.setChannel(UpdateConfig.CHANNEL_RELEASE);
        assertTrue(UpdateConfig.isReleaseAllowedForCurrentChannel(stable));
        assertFalse(UpdateConfig.isReleaseAllowedForCurrentChannel(beta));

        UpdateConfig.setChannel(UpdateConfig.CHANNEL_BETA);
        assertTrue(UpdateConfig.isReleaseAllowedForCurrentChannel(stable));
        assertTrue(UpdateConfig.isReleaseAllowedForCurrentChannel(beta));
    }

    @Test
    public void autoUpdateChannelExportsAndRestoresThroughSettingsBackupCodec() {
        UpdateConfig.setChannel(UpdateConfig.CHANNEL_BETA);
        String json = SettingsBackupCodec.exportSettingsToJson(
                sp -> ConfigStores.STORE_MAIN.equals(sp) ? ConfigStores.main().getAll() : Collections.emptyMap(),
                Collections.emptySet(),
                false,
                0,
                false
        );

        JsonObject parsed = JsonParser.parseString(json).getAsJsonObject();
        assertEquals(2, parsed.getAsJsonObject(ConfigStores.STORE_MAIN).get("AutoUpdateChannel").getAsInt());

        Map<String, Object> restored = SettingsBackupCodec.decodeImport(
                parsed, Collections.emptyMap(), new String[0], Collections.emptySet(), "pushServiceType")
                .get(ConfigStores.STORE_MAIN);
        assertEquals(Integer.valueOf(UpdateConfig.CHANNEL_BETA), restored.get("AutoUpdateChannel"));

        // Invalid value in crafted backup is rejected by UpdateConfig's validator
        JsonObject invalid = JsonParser.parseString("{\"nkmrcfg\":{\"AutoUpdateChannel\":9}}").getAsJsonObject();
        Map<String, Object> rejected = SettingsBackupCodec.decodeImport(
                invalid, Collections.emptyMap(), new String[0], Collections.emptySet(), "pushServiceType")
                .get(ConfigStores.STORE_MAIN);
        assertFalse(rejected.containsKey("AutoUpdateChannel"));
    }

    @Test
    public void updateCacheManagesChannelSpecificEtagsDismissalAndFullCleanup() throws Exception {
        UpdateCache cache = new UpdateCache();
        UpdateReleaseInfo release = sampleRelease(1269L, false);

        cache.recordFreshApiResponse(false, "[{\"tag_name\":\"v1\"}]", "\"etag-rel\"", 1000L);
        cache.recordFreshApiResponse(true, "[{\"tag_name\":\"v2-beta\"}]", "\"etag-beta\"", 2000L);
        cache.setRateLimitUntil(5000L);
        cache.saveCachedRelease(release);
        cache.dismissPopupFor(release);

        assertEquals("\"etag-rel\"", cache.getEtag(false));
        assertEquals("\"etag-beta\"", cache.getEtag(true));
        assertEquals("[{\"tag_name\":\"v1\"}]", cache.getCachedApiJson(false));
        assertEquals("[{\"tag_name\":\"v2-beta\"}]", cache.getCachedApiJson(true));
        assertEquals(2000L, cache.getLastCheckTime());
        assertEquals(5000L, cache.getRateLimitUntil());
        assertNotNull(cache.getCachedRelease());
        assertEquals(1269L, cache.getCachedRelease().versionCode);
        assertTrue(cache.isPopupDismissedFor(release));

        // Channel switch clears cached release & dismissed popup but preserves rate-limit and ETags
        cache.clearOnChannelChanged();
        assertNull(cache.getCachedRelease());
        assertFalse(cache.isPopupDismissedFor(release));
        assertEquals("\"etag-rel\"", cache.getEtag(false));
        assertEquals(5000L, cache.getRateLimitUntil());

        // Full cleanup wipes all keys and cached APK files
        File tempDir = Files.createTempDirectory("chiyo_updater_test").toFile();
        File fakeApk = new File(tempDir, "chiyogram-1269-arm64-v8a.apk");
        assertTrue(fakeApk.createNewFile());
        try {
            cache.saveCachedRelease(release);
            cache.dismissPopupFor(release);
            cache.clearAll(tempDir);

            assertNull(cache.getCachedRelease());
            assertFalse(cache.isPopupDismissedFor(release));
            assertNull(cache.getEtag(false));
            assertNull(cache.getEtag(true));
            assertNull(cache.getCachedApiJson(false));
            assertNull(cache.getCachedApiJson(true));
            assertEquals(0L, cache.getLastCheckTime());
            assertEquals(0L, cache.getRateLimitUntil());
            assertFalse(fakeApk.exists());
        } finally {
            tempDir.delete();
        }

        // All updater cache keys are declared DEVICE_ONLY
        assertEquals(BackupPolicy.DEVICE_ONLY,
                ConfigRegistry.findBackupPolicy(ConfigStores.STORE_UPDATER, UpdateCache.KEY_CACHED_UPDATE));
        assertEquals(BackupPolicy.DEVICE_ONLY,
                ConfigRegistry.findBackupPolicy(ConfigStores.STORE_UPDATER, UpdateCache.KEY_ETAG_RELEASE));
    }

    @Test
    public void legacyUpdateCallbackCompletesImmediatelyWithNoUpdateAndNoNetwork() {
        final boolean[] called = {false};
        final Object[] captured = new Object[2];
        GitHubUpdateManager.completeLegacyUpdateCheck((res, err) -> {
            called[0] = true;
            captured[0] = res;
            captured[1] = err;
        });
        assertTrue(called[0]);
        assertNull(captured[0]);
        assertNull(captured[1]);

        // Null delegate is safely ignored.
        GitHubUpdateManager.completeLegacyUpdateCheck(null);
    }

    @Test
    public void recordFreshApiResponseClearsStaleEtagWhenNewResponseOmitsOrBlanksEtag() {
        UpdateCache cache = new UpdateCache();

        cache.recordFreshApiResponse(false, "{\"body\":\"v1\"}", "\"tagV1\"", 1000L);
        cache.recordFreshApiResponse(true, "{\"body\":\"betaV1\"}", "\"betaTagV1\"", 1500L);
        assertEquals("{\"body\":\"v1\"}", cache.getCachedApiJson(false));
        assertEquals("\"tagV1\"", cache.getEtag(false));
        assertEquals("\"betaTagV1\"", cache.getEtag(true));

        // Second response on release channel omits ETag (null): stale tagV1 must be removed.
        cache.recordFreshApiResponse(false, "{\"body\":\"v2\"}", null, 2000L);
        assertEquals("{\"body\":\"v2\"}", cache.getCachedApiJson(false));
        assertNull("Stale ETag must be removed when fresh response has null ETag", cache.getEtag(false));
        assertEquals(2000L, cache.getLastCheckTime());
        // Beta channel ETag remains untouched.
        assertEquals("{\"body\":\"betaV1\"}", cache.getCachedApiJson(true));
        assertEquals("\"betaTagV1\"", cache.getEtag(true));

        // Blank ETag also clears any prior ETag.
        cache.recordFreshApiResponse(false, "{\"body\":\"v3\"}", "\"tagV3\"", 3000L);
        assertEquals("\"tagV3\"", cache.getEtag(false));
        cache.recordFreshApiResponse(false, "{\"body\":\"v4\"}", "", 4000L);
        assertEquals("{\"body\":\"v4\"}", cache.getCachedApiJson(false));
        assertNull("Stale ETag must be removed when fresh response has empty ETag", cache.getEtag(false));
    }

    @Test
    public void multiKeyCacheMutationsCommitInSingleBatchAndRollbackOnFailure() {
        ConfigStores.InMemoryConfigStore backing = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_UPDATER);
        AtomicInteger batchCalls = new AtomicInteger(0);
        AtomicInteger singleWriteCalls = new AtomicInteger(0);

        ConfigStore spyStore = new ConfigStore() {
            @Override public String getName() { return backing.getName(); }
            @Override public boolean contains(String key) { return backing.contains(key); }
            @Override public boolean getBoolean(String key, boolean defaultValue) { return backing.getBoolean(key, defaultValue); }
            @Override public void putBoolean(String key, boolean value) { singleWriteCalls.incrementAndGet(); backing.putBoolean(key, value); }
            @Override public int getInt(String key, int defaultValue) { return backing.getInt(key, defaultValue); }
            @Override public void putInt(String key, int value) { singleWriteCalls.incrementAndGet(); backing.putInt(key, value); }
            @Override public long getLong(String key, long defaultValue) { return backing.getLong(key, defaultValue); }
            @Override public void putLong(String key, long value) { singleWriteCalls.incrementAndGet(); backing.putLong(key, value); }
            @Override public float getFloat(String key, float defaultValue) { return backing.getFloat(key, defaultValue); }
            @Override public void putFloat(String key, float value) { singleWriteCalls.incrementAndGet(); backing.putFloat(key, value); }
            @Override public String getString(String key, String defaultValue) { return backing.getString(key, defaultValue); }
            @Override public void putString(String key, String value) { singleWriteCalls.incrementAndGet(); backing.putString(key, value); }
            @Override public void remove(String key) { singleWriteCalls.incrementAndGet(); backing.remove(key); }
            @Override public void removeAll(Collection<String> keys) { singleWriteCalls.incrementAndGet(); backing.removeAll(keys); }
            @Override public Map<String, ?> getAll() { return backing.getAll(); }
            @Override public void edit(Consumer<BatchEditor> mutations) {
                batchCalls.incrementAndGet();
                backing.edit(mutations);
            }
        };

        UpdateCache cache = new UpdateCache(spyStore);
        cache.recordFreshApiResponse(false, "{\"v\":1}", "\"etag1\"", 100L);
        assertEquals(1, batchCalls.get());
        assertEquals(0, singleWriteCalls.get());

        cache.recordNotModifiedCheck(200L);
        assertEquals(2, batchCalls.get());
        assertEquals(0, singleWriteCalls.get());

        cache.recordNotFound(300L);
        assertEquals(3, batchCalls.get());
        assertEquals(0, singleWriteCalls.get());

        cache.clearOnChannelChanged();
        assertEquals(4, batchCalls.get());
        assertEquals(0, singleWriteCalls.get());

        cache.clearAll(null);
        assertEquals(5, batchCalls.get());
        assertEquals(0, singleWriteCalls.get());

        // Partial mutation inside an aborted edit() must not leak into InMemoryConfigStore.
        backing.putString(UpdateCache.KEY_CACHED_JSON_RELEASE, "before");
        try {
            backing.edit(editor -> {
                editor.putString(UpdateCache.KEY_CACHED_JSON_RELEASE, "mutated");
                editor.putString(UpdateCache.KEY_ETAG_RELEASE, "aborted-etag");
                throw new RuntimeException("simulated failure");
            });
            fail("Expected simulated failure to propagate");
        } catch (RuntimeException expected) {
        }
        assertEquals("before", backing.getString(UpdateCache.KEY_CACHED_JSON_RELEASE, null));
        assertNull(backing.getString(UpdateCache.KEY_ETAG_RELEASE, null));
    }

    @Test
    public void channelEpochDetectsStaleInFlightChecksWhenChannelSwitches() {
        assertFalse(GitHubUpdateManager.isCheckEpochStale(0L, 0L));
        assertFalse(GitHubUpdateManager.isCheckEpochStale(3L, 3L));
        assertTrue(GitHubUpdateManager.isCheckEpochStale(1L, 2L));
        assertTrue(GitHubUpdateManager.isCheckEpochStale(0L, 1L));
    }

    private static UpdateReleaseInfo sampleRelease(long versionCode, boolean prerelease) {
        return new UpdateReleaseInfo(
                "v13.4.6-Fraisier",
                "ChiyoGram v13.4.6-Fraisier",
                "13.4.6-Fraisier",
                versionCode,
                prerelease,
                "Notes",
                UpdateSecurityPolicy.RELEASES_HTML_URL,
                "2026-12-27T05:00:00Z",
                "arm64-v8a",
                "app.apk",
                VALID_URL,
                50_000_000L,
                VALID_SHA256
        );
    }
}
