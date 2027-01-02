package io.github.chiyomeow.chiyogram.updater;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.app.Activity;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStore;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.settings.backup.BackupConfigRegistry;
import io.github.chiyomeow.chiyogram.settings.backup.SettingsBackupCodec;
import io.github.chiyomeow.chiyogram.settings.backup.SettingsResetController;
import okhttp3.Call;

/**
 * Exhaustive JVM tests for {@link UpdateChannelPromptPolicy}, storage contracts, corrupt values,
 * cross-store interruption recovery, backup/reset boundaries, and zero-network-call guarantees.
 */
public class UpdateChannelPromptPolicyTest {

    private static final UpdateChannelPromptPolicy.ForegroundContext SAFE_HOME =
            new UpdateChannelPromptPolicy.ForegroundContext(
                    true, true, false, true, true, false, false, false, false);

    @Before
    public void setUp() {
        ConfigStores.setFactoryForTesting(ConfigStores.InMemoryConfigStore::new);
        ConfigRegistry.clearForTesting();
        UpdateConfig.register();
        UpdateCache.register();
        UpdateChannelPromptPolicy.resetActiveSessionForTesting();
    }

    @After
    public void tearDown() {
        UpdateChannelPromptPolicy.resetActiveSessionForTesting();
        ConfigRegistry.clearForTesting();
        ConfigStores.resetForTesting();
    }

    @Test
    public void freshInstallAndLegacyUpgradeWithoutKeyTriggerShowPromptAndPauseAutoCheck() {
        assertEquals(UpdateChannelPromptPolicy.ChannelPresence.ABSENT,
                UpdateChannelPromptPolicy.inspectChannel().presence);
        assertTrue(UpdateChannelPromptPolicy.shouldPauseStartupAutoCheck());
        assertEquals(UpdateChannelPromptPolicy.LaunchDecision.SHOW_PROMPT,
                UpdateChannelPromptPolicy.evaluateOnLaunch(SAFE_HOME));
        assertFalse(UpdateConfig.isPromptHandled());
        assertFalse(ConfigStores.main().contains(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL));
    }

    @Test
    public void existingValidChannelsZeroOneTwoAreAdoptedSilentlyAndBackfillHandledMarker() {
        for (int channel : new int[]{UpdateConfig.CHANNEL_OFF, UpdateConfig.CHANNEL_RELEASE, UpdateConfig.CHANNEL_BETA}) {
            setUp();
            ConfigStores.main().putInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, channel);
            assertFalse(UpdateConfig.isPromptHandled());
            assertFalse(UpdateChannelPromptPolicy.shouldPauseStartupAutoCheck());

            assertEquals(UpdateChannelPromptPolicy.LaunchDecision.ADOPT_EXISTING,
                    UpdateChannelPromptPolicy.evaluateOnLaunch(SAFE_HOME));
            assertTrue("Adopting existing valid channel " + channel + " must backfill handled marker",
                    UpdateConfig.isPromptHandled());
            assertEquals(channel, UpdateConfig.getChannel());
        }
    }

    @Test
    public void corruptAutoUpdateChannelValuesFailClosedWithoutPromptingOrAutoEnabling() {
        Object[] corruptValues = new Object[]{"1", "beta", Boolean.TRUE, 2L, -1, 3, 99};
        for (Object corrupt : corruptValues) {
            setUp();
            ConfigStore mainStore = new RawObjectConfigStore(ConfigStores.STORE_MAIN,
                    Collections.singletonMap(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, corrupt));
            ConfigStore updaterStore = ConfigStores.updater();

            UpdateChannelPromptPolicy.ChannelInspection inspection =
                    UpdateChannelPromptPolicy.inspectChannel(mainStore);
            assertEquals("Expected CORRUPT for " + corrupt,
                    UpdateChannelPromptPolicy.ChannelPresence.CORRUPT, inspection.presence);
            assertEquals(UpdateConfig.CHANNEL_OFF, inspection.validChannel);
            assertFalse(UpdateChannelPromptPolicy.shouldPauseStartupAutoCheck(mainStore, updaterStore));
            assertEquals(UpdateChannelPromptPolicy.LaunchDecision.CORRUPT_STAY_OFF,
                    UpdateChannelPromptPolicy.evaluateOnLaunch(mainStore, updaterStore, SAFE_HOME));
            assertEquals("Corrupt value must not be overwritten silently",
                    corrupt, mainStore.getAll().get(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL));
        }
    }

    @Test
    public void explicitSavePersistsAllThreeChannelsAndMarksHandled() {
        // Stable (1)
        assertEquals(UpdateChannelPromptPolicy.SaveOutcome.SAVED_AUTO_ENABLED,
                UpdateChannelPromptPolicy.saveExplicitSelection(UpdateConfig.CHANNEL_RELEASE));
        assertEquals(UpdateConfig.CHANNEL_RELEASE, UpdateConfig.getChannel());
        assertTrue(ConfigStores.main().contains(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL));
        assertTrue(UpdateConfig.isPromptHandled());
        assertEquals(UpdateChannelPromptPolicy.LaunchDecision.ADOPT_EXISTING,
                UpdateChannelPromptPolicy.evaluateOnLaunch(SAFE_HOME));

        // Beta (2)
        setUp();
        assertEquals(UpdateChannelPromptPolicy.SaveOutcome.SAVED_AUTO_ENABLED,
                UpdateChannelPromptPolicy.saveExplicitSelection(UpdateConfig.CHANNEL_BETA));
        assertEquals(UpdateConfig.CHANNEL_BETA, UpdateConfig.getChannel());
        assertTrue(UpdateConfig.isPromptHandled());

        // Explicit Manual (0) must write key=0 AND mark handled
        setUp();
        assertEquals(UpdateChannelPromptPolicy.SaveOutcome.SAVED_MANUAL,
                UpdateChannelPromptPolicy.saveExplicitSelection(UpdateConfig.CHANNEL_OFF));
        assertTrue(ConfigStores.main().contains(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL));
        assertEquals(UpdateConfig.CHANNEL_OFF, UpdateConfig.getChannel());
        assertTrue(UpdateConfig.isPromptHandled());
        assertEquals(UpdateChannelPromptPolicy.LaunchDecision.ADOPT_EXISTING,
                UpdateChannelPromptPolicy.evaluateOnLaunch(SAFE_HOME));

        // Invalid channel throws
        setUp();
        try {
            UpdateChannelPromptPolicy.saveExplicitSelection(99);
            fail("Expected IllegalArgumentException for unsupported channel");
        } catch (IllegalArgumentException expected) {
        }
    }

    @Test
    public void explicitSkipMarksHandledWithoutWritingChannelKeyAndPreventsFuturePrompts() {
        assertEquals(UpdateChannelPromptPolicy.SaveOutcome.SKIPPED,
                UpdateChannelPromptPolicy.recordExplicitSkip());
        assertFalse(ConfigStores.main().contains(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL));
        assertEquals(UpdateConfig.CHANNEL_OFF, UpdateConfig.getChannel());
        assertTrue(UpdateConfig.isPromptHandled());
        assertFalse(UpdateChannelPromptPolicy.shouldPauseStartupAutoCheck());
        assertEquals(UpdateChannelPromptPolicy.LaunchDecision.ALREADY_HANDLED,
                UpdateChannelPromptPolicy.evaluateOnLaunch(SAFE_HOME));
    }

    @Test
    public void handledMarkerIsDeviceOnlyExcludedFromBackupsCacheClearAndSettingsReset() throws Exception {
        BackupConfigRegistry.registerAll();
        assertEquals(BackupPolicy.DEVICE_ONLY,
                ConfigRegistry.findBackupPolicy(ConfigStores.STORE_UPDATER, UpdateConfig.KEY_UPDATE_CHANNEL_PROMPT_HANDLED));
        assertEquals(ConfigScope.DEVICE, UpdateConfig.UPDATE_CHANNEL_PROMPT_HANDLED.getScope());

        assertEquals(UpdateChannelPromptPolicy.SaveOutcome.SAVED_AUTO_ENABLED,
                UpdateChannelPromptPolicy.saveExplicitSelection(UpdateConfig.CHANNEL_RELEASE));

        // 1. Excluded from SettingsBackupCodec export
        String json = SettingsBackupCodec.exportSettingsToJson(
                sp -> ConfigStores.STORE_MAIN.equals(sp)
                        ? ConfigStores.main().getAll()
                        : (ConfigStores.STORE_UPDATER.equals(sp) ? ConfigStores.updater().getAll() : Collections.emptyMap()),
                Collections.emptySet(),
                false,
                0,
                false
        );
        JsonObject parsed = JsonParser.parseString(json).getAsJsonObject();
        assertFalse(parsed.has(ConfigStores.STORE_UPDATER));
        assertFalse(json.contains(UpdateConfig.KEY_UPDATE_CHANNEL_PROMPT_HANDLED));

        // 2. Preserved across UpdateCache.clearAll()
        UpdateCache cache = new UpdateCache();
        File tempDir = Files.createTempDirectory("chiyo_updater_prompt_cache").toFile();
        try {
            cache.setLastCheckTime(123456L);
            cache.clearAll(tempDir);
            assertTrue("UpdateCache.clearAll must preserve update_channel_prompt_handled",
                    UpdateConfig.isPromptHandled());
            assertEquals(0L, cache.getLastCheckTime());
        } finally {
            tempDir.delete();
        }

        // 3. Preserved across normal SettingsResetController.resetAll()
        SettingsResetController.ResetResult reset = SettingsResetController.resetAll(
                storeName -> {
                    ConfigStore store = ConfigStores.get(storeName);
                    store.removeAll(store.getAll().keySet());
                    return true;
                },
                null,
                () -> true
        );
        assertTrue(reset.isFullSuccess());
        assertFalse(ConfigStores.main().contains(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL));
        assertTrue("Normal settings reset must keep update_channel_prompt_handled",
                UpdateConfig.isPromptHandled());
        assertEquals(UpdateChannelPromptPolicy.LaunchDecision.ALREADY_HANDLED,
                UpdateChannelPromptPolicy.evaluateOnLaunch(SAFE_HOME));
    }

    @Test
    public void crossStoreWriteInterruptionsFailClosedOrSelfHealOnNextLaunch() {
        // Case A: nkmrcfg commit fails -> WRITE_FAILED, updater handled remains false
        FailingCommitStore failingMain = new FailingCommitStore(ConfigStores.STORE_MAIN, true);
        ConfigStore updater = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_UPDATER);
        assertEquals(UpdateChannelPromptPolicy.SaveOutcome.WRITE_FAILED,
                UpdateChannelPromptPolicy.saveExplicitSelection(failingMain, updater, UpdateConfig.CHANNEL_RELEASE));
        assertFalse(failingMain.contains(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL));
        assertFalse(UpdateConfig.isPromptHandled(updater));

        // Case B: nkmrcfg succeeds (1), chiyo_updater commit fails -> next launch adopts valid channel & heals marker
        ConfigStore healthyMain = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAIN);
        FailingCommitStore failingUpdater = new FailingCommitStore(ConfigStores.STORE_UPDATER, true);
        assertEquals(UpdateChannelPromptPolicy.SaveOutcome.SAVED_AUTO_ENABLED,
                UpdateChannelPromptPolicy.saveExplicitSelection(healthyMain, failingUpdater, UpdateConfig.CHANNEL_RELEASE));
        assertEquals(UpdateConfig.CHANNEL_RELEASE, healthyMain.getInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, -1));
        assertFalse(UpdateConfig.isPromptHandled(failingUpdater));

        // Simulated restart with working updater store: adopts existing channel and backfills handled=true
        failingUpdater.setFailCommits(false);
        assertEquals(UpdateChannelPromptPolicy.LaunchDecision.ADOPT_EXISTING,
                UpdateChannelPromptPolicy.evaluateOnLaunch(healthyMain, failingUpdater, SAFE_HOME));
        assertTrue(UpdateConfig.isPromptHandled(failingUpdater));

        // Case C: explicit skip fails to commit -> WRITE_FAILED (no silent misreport)
        ConfigStore emptyMain = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAIN);
        FailingCommitStore brokenUpdater = new FailingCommitStore(ConfigStores.STORE_UPDATER, true);
        assertEquals(UpdateChannelPromptPolicy.SaveOutcome.WRITE_FAILED,
                UpdateChannelPromptPolicy.recordExplicitSkip(emptyMain, brokenUpdater));
        assertFalse(emptyMain.contains(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL));
    }

    @Test
    public void stalePromptSheetCannotOverwriteConcurrentBackupRestoreOrSettingsChange() {
        assertEquals(UpdateChannelPromptPolicy.LaunchDecision.SHOW_PROMPT,
                UpdateChannelPromptPolicy.evaluateOnLaunch(SAFE_HOME));

        // Concurrent backup restore writes Beta (2) while prompt sheet is open
        ConfigStores.main().putInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, UpdateConfig.CHANNEL_BETA);

        // Stale sheet attempting to save Manual (0) or Skip must abort without clobbering Beta
        assertEquals(UpdateChannelPromptPolicy.SaveOutcome.STALE_ABORTED,
                UpdateChannelPromptPolicy.saveExplicitSelection(UpdateConfig.CHANNEL_OFF));
        assertEquals(UpdateConfig.CHANNEL_BETA, UpdateConfig.getChannel());
        assertTrue(UpdateConfig.isPromptHandled());

        setUp();
        ConfigStores.main().putInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, UpdateConfig.CHANNEL_RELEASE);
        assertEquals(UpdateChannelPromptPolicy.SaveOutcome.STALE_ABORTED,
                UpdateChannelPromptPolicy.recordExplicitSkip());
        assertEquals(UpdateConfig.CHANNEL_RELEASE, UpdateConfig.getChannel());
        assertTrue(UpdateConfig.isPromptHandled());
    }

    @Test
    public void unsafeForegroundStatesDeferWithoutMarkingHandledAndSessionTokenPreventsStacking() {
        UpdateChannelPromptPolicy.ForegroundContext[] unsafeContexts = new UpdateChannelPromptPolicy.ForegroundContext[]{
                new UpdateChannelPromptPolicy.ForegroundContext(false, true, false, true, true, false, false, false, false), // secondary process
                new UpdateChannelPromptPolicy.ForegroundContext(true, false, false, true, true, false, false, false, false), // paused/background
                new UpdateChannelPromptPolicy.ForegroundContext(true, true, true, true, true, false, false, false, false),   // finishing/destroyed
                new UpdateChannelPromptPolicy.ForegroundContext(true, true, false, false, true, false, false, false, false), // not logged in
                new UpdateChannelPromptPolicy.ForegroundContext(true, true, false, true, false, false, false, false, false), // not on home screen
                new UpdateChannelPromptPolicy.ForegroundContext(true, true, false, true, true, true, false, false, false),   // passcode locked
                new UpdateChannelPromptPolicy.ForegroundContext(true, true, false, true, true, false, true, false, false),   // language/ToS/login flow
                new UpdateChannelPromptPolicy.ForegroundContext(true, true, false, true, true, false, false, true, false),   // deep-link/share
                new UpdateChannelPromptPolicy.ForegroundContext(true, true, false, true, true, false, false, false, true)    // another overlay visible
        };

        for (UpdateChannelPromptPolicy.ForegroundContext ctx : unsafeContexts) {
            assertEquals(UpdateChannelPromptPolicy.LaunchDecision.DEFER,
                    UpdateChannelPromptPolicy.evaluateOnLaunch(ctx));
            assertFalse(UpdateConfig.isPromptHandled());
        }

        // Single-session token prevents duplicate stacked sheets across Activities; release on rotation allows re-show
        Object token1 = new Object();
        Object token2 = new Object();
        assertTrue(UpdateChannelPromptPolicy.tryAcquirePromptSession(token1));
        assertFalse(UpdateChannelPromptPolicy.tryAcquirePromptSession(token2));
        assertEquals(UpdateChannelPromptPolicy.LaunchDecision.DEFER,
                UpdateChannelPromptPolicy.evaluateOnLaunch(SAFE_HOME));

        // Wrong token cannot release active session
        UpdateChannelPromptPolicy.releasePromptSession(token2);
        assertTrue(UpdateChannelPromptPolicy.isPromptSessionActive());

        // Rotation / Activity destroy releases token WITHOUT marking handled
        UpdateChannelPromptPolicy.releasePromptSession(token1);
        assertFalse(UpdateChannelPromptPolicy.isPromptSessionActive());
        assertFalse(UpdateConfig.isPromptHandled());
        assertEquals(UpdateChannelPromptPolicy.LaunchDecision.SHOW_PROMPT,
                UpdateChannelPromptPolicy.evaluateOnLaunch(SAFE_HOME));
    }

    @Test
    public void zeroNetworkRequestsOccurWhenPromptPendingSkippedManualOrCorruptAndExactlyOneAfterEnabling() {
        AtomicInteger networkCalls = new AtomicInteger(0);
        GitHubUpdateManager manager = createCountingManager(networkCalls);

        // 1. Fresh install before choice: 0 network calls
        assertTrue(UpdateChannelPromptPolicy.shouldPauseStartupAutoCheck());
        manager.checkForUpdateWithResult(false, result -> {
        });
        assertEquals(0, networkCalls.get());

        // 2. Skip: 0 network calls
        assertEquals(UpdateChannelPromptPolicy.SaveOutcome.SKIPPED,
                UpdateChannelPromptPolicy.recordExplicitSkip());
        manager.checkForUpdateWithResult(false, result -> {
        });
        assertEquals(0, networkCalls.get());

        // 3. Fresh install + explicit Manual (0): 0 network calls
        setUp();
        manager = createCountingManager(networkCalls);
        assertEquals(UpdateChannelPromptPolicy.SaveOutcome.SAVED_MANUAL,
                UpdateChannelPromptPolicy.saveExplicitSelection(UpdateConfig.CHANNEL_OFF));
        manager.checkForUpdateWithResult(false, result -> {
        });
        assertEquals(0, networkCalls.get());

        // 4. Corrupt value (out-of-range int): 0 network calls on auto check
        setUp();
        ConfigStores.main().putInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, 99);
        manager = createCountingManager(networkCalls, true, 1_735_200_000_000L);
        manager.checkForUpdateWithResult(false, result -> {
        });
        assertEquals(0, networkCalls.get());

        // 5. Explicit manual check on OFF channel works and never mutates AutoUpdateChannel
        setUp();
        assertEquals(UpdateChannelPromptPolicy.SaveOutcome.SKIPPED,
                UpdateChannelPromptPolicy.recordExplicitSkip());
        manager = createCountingManager(networkCalls, true, 1_735_200_000_000L);
        manager.checkForUpdateWithResult(true, result -> {
        });
        assertEquals(1, networkCalls.get());
        assertFalse(ConfigStores.main().contains(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL));

        // 6. Fresh install + explicit Stable (1): triggers 1 check when LaunchActivity runs auto-check,
        // and a second immediate auto-check is throttled (still 1 network call total).
        networkCalls.set(0);
        setUp();
        manager = createCountingManager(networkCalls, true, 1_735_200_000_000L);
        assertEquals(UpdateChannelPromptPolicy.SaveOutcome.SAVED_AUTO_ENABLED,
                UpdateChannelPromptPolicy.saveExplicitSelection(UpdateConfig.CHANNEL_RELEASE));
        assertFalse(UpdateChannelPromptPolicy.shouldPauseStartupAutoCheck());
        manager.checkForUpdateWithResult(false, result -> {
        });
        assertEquals(1, networkCalls.get());
        manager.checkForUpdateWithResult(false, result -> {
        });
        assertEquals(1, networkCalls.get());

        // 7. Fresh install + explicit Beta (2) while offline: 0 network calls until online
        networkCalls.set(0);
        setUp();
        manager = createCountingManager(networkCalls, false, 1_735_200_000_000L);
        assertEquals(UpdateChannelPromptPolicy.SaveOutcome.SAVED_AUTO_ENABLED,
                UpdateChannelPromptPolicy.saveExplicitSelection(UpdateConfig.CHANNEL_BETA));
        manager.checkForUpdateWithResult(false, result -> {
        });
        assertEquals(0, networkCalls.get());
    }

    @Test
    public void singleKeyInspectionNeverCallsGetAllAndShortCircuitsMainStoreWhenHandled() {
        AtomicInteger mainContainsCalls = new AtomicInteger();
        AtomicInteger mainGetIntCalls = new AtomicInteger();
        ConfigStores.InMemoryConfigStore backingMain = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAIN);
        ConfigStores.InMemoryConfigStore backingUpdater = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_UPDATER);

        ConfigStore noGetAllMain = new ConfigStore() {
            @Override public String getName() { return backingMain.getName(); }
            @Override public boolean contains(String key) {
                mainContainsCalls.incrementAndGet();
                return backingMain.contains(key);
            }
            @Override public boolean getBoolean(String key, boolean defaultValue) { return backingMain.getBoolean(key, defaultValue); }
            @Override public void putBoolean(String key, boolean value) { backingMain.putBoolean(key, value); }
            @Override public int getInt(String key, int defaultValue) {
                mainGetIntCalls.incrementAndGet();
                return backingMain.getInt(key, defaultValue);
            }
            @Override public void putInt(String key, int value) { backingMain.putInt(key, value); }
            @Override public long getLong(String key, long defaultValue) { return backingMain.getLong(key, defaultValue); }
            @Override public void putLong(String key, long value) { backingMain.putLong(key, value); }
            @Override public float getFloat(String key, float defaultValue) { return backingMain.getFloat(key, defaultValue); }
            @Override public void putFloat(String key, float value) { backingMain.putFloat(key, value); }
            @Override public String getString(String key, String defaultValue) { return backingMain.getString(key, defaultValue); }
            @Override public void putString(String key, String value) { backingMain.putString(key, value); }
            @Override public void remove(String key) { backingMain.remove(key); }
            @Override public void removeAll(Collection<String> keys) { backingMain.removeAll(keys); }
            @Override public Map<String, ?> getAll() {
                throw new AssertionError("Hot-path channel inspection must NEVER call getAll()");
            }
        };

        // 1. Unhandled fresh device: single contains(), 0 getAll()
        assertTrue(UpdateChannelPromptPolicy.shouldPauseStartupAutoCheck(noGetAllMain, backingUpdater));
        assertEquals(1, mainContainsCalls.get());
        assertEquals(0, mainGetIntCalls.get());

        // 2. Valid channel present: contains() + getInt(), 0 getAll()
        backingMain.putInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, UpdateConfig.CHANNEL_RELEASE);
        UpdateChannelPromptPolicy.ChannelInspection valid =
                UpdateChannelPromptPolicy.inspectChannel(noGetAllMain);
        assertEquals(UpdateChannelPromptPolicy.ChannelPresence.VALID, valid.presence);
        assertEquals(UpdateConfig.CHANNEL_RELEASE, valid.validChannel);

        // 3. Handled device: shouldPauseStartupAutoCheck short-circuits without touching mainStore at all!
        backingUpdater.putBoolean(UpdateConfig.KEY_UPDATE_CHANNEL_PROMPT_HANDLED, true);
        int containsBefore = mainContainsCalls.get();
        int getIntBefore = mainGetIntCalls.get();
        assertFalse(UpdateChannelPromptPolicy.shouldPauseStartupAutoCheck(noGetAllMain, backingUpdater));
        assertEquals("Handled device must not touch nkmrcfg on navigation checks",
                containsBefore, mainContainsCalls.get());
        assertEquals(getIntBefore, mainGetIntCalls.get());

        // 4. ClassCastException from Android SharedPreferences on wrong type -> CORRUPT (0 getAll)
        ConfigStore throwingTypeStore = new ConfigStore() {
            @Override public String getName() { return ConfigStores.STORE_MAIN; }
            @Override public boolean contains(String key) { return UpdateConfig.KEY_AUTO_UPDATE_CHANNEL.equals(key); }
            @Override public boolean getBoolean(String key, boolean defaultValue) { return defaultValue; }
            @Override public void putBoolean(String key, boolean value) {}
            @Override public int getInt(String key, int defaultValue) { throw new ClassCastException("String cannot be cast to Integer"); }
            @Override public void putInt(String key, int value) {}
            @Override public long getLong(String key, long defaultValue) { return defaultValue; }
            @Override public void putLong(String key, long value) {}
            @Override public float getFloat(String key, float defaultValue) { return defaultValue; }
            @Override public void putFloat(String key, float value) {}
            @Override public String getString(String key, String defaultValue) { return defaultValue; }
            @Override public void putString(String key, String value) {}
            @Override public void remove(String key) {}
            @Override public void removeAll(Collection<String> keys) {}
            @Override public Map<String, ?> getAll() {
                throw new AssertionError("Corrupt type detection must NEVER call getAll()");
            }
        };
        assertEquals(UpdateChannelPromptPolicy.ChannelPresence.CORRUPT,
                UpdateChannelPromptPolicy.inspectChannel(throwingTypeStore).presence);
    }

    private static GitHubUpdateManager createCountingManager(AtomicInteger networkCalls) {
        return createCountingManager(networkCalls, true, 1_735_200_000_000L);
    }

    private static GitHubUpdateManager createCountingManager(
            AtomicInteger networkCalls,
            boolean online,
            long nowMs
    ) {
        File updatesDir = new File(System.getProperty("java.io.tmpdir"), "chiyo-prompt-test-updates");
        GitHubUpdateManager.Environment env = new GitHubUpdateManager.Environment() {
            @Override
            public boolean isNetworkOnline() {
                return online;
            }

            @Override
            public long getInstalledVersionCode() {
                return 1273L;
            }

            @Override
            public String getApplicationId() {
                return "io.github.chiyomeow.ChiyoGram";
            }

            @Override
            public String[] getSupportedAbis() {
                return new String[]{"arm64-v8a"};
            }

            @Override
            public File getUpdatesDir() {
                return updatesDir;
            }

            @Override
            public File getApkFile(UpdateReleaseInfo release) {
                return new File(updatesDir, UpdateSecurityPolicy.canonicalApkFileName(release.versionCode, release.selectedAbi));
            }

            @Override
            public File getTempPartFile(UpdateReleaseInfo release) {
                return new File(updatesDir, UpdateSecurityPolicy.canonicalApkFileName(release.versionCode, release.selectedAbi) + ".part");
            }

            @Override
            public ApkVerifier.VerificationResult verifyApk(File apkFile, UpdateReleaseInfo release) {
                return ApkVerifier.VerificationResult.ok(release.versionCode, release.expectedSha256);
            }

            @Override
            public void launchInstaller(Activity activity, File apkFile) {
            }

            @Override
            public void showErrorAlert(Activity activity, String message) {
            }

            @Override
            public void clearLegacyPendingUpdate() {
            }

            @Override
            public void runOnUiThread(Runnable runnable) {
                runnable.run();
            }

            @Override
            public void notifyGlobalEvents(boolean postAvailableEvent, boolean postLoadingEvent) {
            }

            @Override
            public String getWaitingForNetworkMessage() {
                return "Offline";
            }

            @Override
            public String getRateLimitedMessage() {
                return "Rate limited";
            }

            @Override
            public String getNoMatchingAbiMessage() {
                return "No matching ABI";
            }

            @Override
            public String getMissingChecksumMessage() {
                return "Missing checksum";
            }

            @Override
            public String formatVerifyFailedMessage(String reason) {
                return "Verify failed: " + reason;
            }

            @Override
            public String formatDownloadFailedMessage(String reason) {
                return "Download failed: " + reason;
            }

            @Override
            public long nowMs() {
                return nowMs;
            }

            @Override
            public void logWarn(String message) {
            }

            @Override
            public void logError(String message, Throwable t) {
            }
        };
        GitHubUpdateManager.ReleaseFetcher countingFetcher = new GitHubUpdateManager.ReleaseFetcher() {
            @Override
            public GitHubReleaseClient.ApiResponse fetchReleasesJson(boolean includePrerelease, String etag) {
                networkCalls.incrementAndGet();
                return GitHubReleaseClient.ApiResponse.notFound();
            }

            @Override
            public String fetchSmallTextAsset(String downloadUrl) throws IOException {
                throw new UnsupportedOperationException();
            }

            @Override
            public void downloadApkToFile(
                    String downloadUrl,
                    File destinationFile,
                    long expectedSize,
                    GitHubReleaseClient.DownloadProgressListener progressListener,
                    AtomicReference<Call> activeCallRef,
                    AtomicBoolean cancelled
            ) throws IOException {
                throw new UnsupportedOperationException();
            }
        };
        return new GitHubUpdateManager(countingFetcher, new UpdateCache(), env, Runnable::run, Runnable::run);
    }

    private static final class RawObjectConfigStore implements ConfigStore {
        private final String name;
        private final Map<String, Object> map;

        RawObjectConfigStore(String name, Map<String, Object> initial) {
            this.name = name;
            this.map = new LinkedHashMap<>(initial);
        }

        @Override public String getName() { return name; }
        @Override public boolean contains(String key) { return map.containsKey(key); }
        @Override public boolean getBoolean(String key, boolean defaultValue) {
            Object v = map.get(key);
            return v instanceof Boolean ? (Boolean) v : defaultValue;
        }
        @Override public void putBoolean(String key, boolean value) { map.put(key, value); }
        @Override public int getInt(String key, int defaultValue) {
            Object v = map.get(key);
            return v instanceof Integer ? (Integer) v : defaultValue;
        }
        @Override public void putInt(String key, int value) { map.put(key, value); }
        @Override public long getLong(String key, long defaultValue) {
            Object v = map.get(key);
            return v instanceof Long ? (Long) v : defaultValue;
        }
        @Override public void putLong(String key, long value) { map.put(key, value); }
        @Override public float getFloat(String key, float defaultValue) {
            Object v = map.get(key);
            return v instanceof Float ? (Float) v : defaultValue;
        }
        @Override public void putFloat(String key, float value) { map.put(key, value); }
        @Override public String getString(String key, String defaultValue) {
            Object v = map.get(key);
            return v instanceof String ? (String) v : defaultValue;
        }
        @Override public void putString(String key, String value) {
            if (value == null) map.remove(key); else map.put(key, value);
        }
        @Override public void remove(String key) { map.remove(key); }
        @Override public void removeAll(Collection<String> keys) { keys.forEach(map::remove); }
        @Override public Map<String, ?> getAll() { return Collections.unmodifiableMap(new LinkedHashMap<>(map)); }
    }

    private static final class FailingCommitStore implements ConfigStore {
        private final ConfigStores.InMemoryConfigStore delegate;
        private boolean failCommits;

        FailingCommitStore(String name, boolean failCommits) {
            this.delegate = new ConfigStores.InMemoryConfigStore(name);
            this.failCommits = failCommits;
        }

        void setFailCommits(boolean failCommits) {
            this.failCommits = failCommits;
        }

        @Override public String getName() { return delegate.getName(); }
        @Override public boolean contains(String key) { return delegate.contains(key); }
        @Override public boolean getBoolean(String key, boolean defaultValue) { return delegate.getBoolean(key, defaultValue); }
        @Override public void putBoolean(String key, boolean value) { delegate.putBoolean(key, value); }
        @Override public int getInt(String key, int defaultValue) { return delegate.getInt(key, defaultValue); }
        @Override public void putInt(String key, int value) { delegate.putInt(key, value); }
        @Override public long getLong(String key, long defaultValue) { return delegate.getLong(key, defaultValue); }
        @Override public void putLong(String key, long value) { delegate.putLong(key, value); }
        @Override public float getFloat(String key, float defaultValue) { return delegate.getFloat(key, defaultValue); }
        @Override public void putFloat(String key, float value) { delegate.putFloat(key, value); }
        @Override public String getString(String key, String defaultValue) { return delegate.getString(key, defaultValue); }
        @Override public void putString(String key, String value) { delegate.putString(key, value); }
        @Override public void remove(String key) { delegate.remove(key); }
        @Override public void removeAll(Collection<String> keys) { delegate.removeAll(keys); }
        @Override public Map<String, ?> getAll() { return delegate.getAll(); }

        @Override
        public boolean editCommit(Consumer<BatchEditor> mutations) {
            if (failCommits) {
                return false;
            }
            return delegate.editCommit(mutations);
        }
    }
}
