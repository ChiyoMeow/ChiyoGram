package io.github.chiyomeow.chiyogram.updater;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.app.Activity;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import okhttp3.Call;

/**
 * Controlled thread-interleaving concurrency tests verifying that channel switches
 * and {@link GitHubUpdateManager#cleanAppUpdate()} prevent stale in-flight checks,
 * downloads, and verification workers from committing outdated state or cache entries.
 */
public class GitHubUpdateManagerConcurrencyTest {

    private static final String PACKAGE_NAME = "io.github.chiyomeow.ChiyoGram";
    private static final String HASH_BETA =
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String HASH_STABLE =
            "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";
    private static final String BETA_APK = "ChiyoGram-v13.4.6-Beta-1270-arm64-v8a.apk";
    private static final String STABLE_APK = "ChiyoGram-v13.4.6-Fraisier-1269-arm64-v8a.apk";
    private static final String BETA_URL =
            "https://github.com/ChiyoMeow/ChiyoGram/releases/download/v13.4.6-Beta/" + BETA_APK;
    private static final String STABLE_URL =
            "https://github.com/ChiyoMeow/ChiyoGram/releases/download/v13.4.6-Fraisier/" + STABLE_APK;

    private File tempDir;
    private ExecutorService checkPool;
    private ExecutorService downloadPool;

    @Before
    public void setUp() throws Exception {
        ConfigStores.setFactoryForTesting(ConfigStores.InMemoryConfigStore::new);
        ConfigRegistry.clearForTesting();
        UpdateConfig.register();
        UpdateCache.register();
        tempDir = Files.createTempDirectory("chiyo_mgr_concurrency").toFile();
        checkPool = Executors.newCachedThreadPool();
        downloadPool = Executors.newCachedThreadPool();
    }

    @After
    public void tearDown() {
        checkPool.shutdownNow();
        downloadPool.shutdownNow();
        UpdateCache.cleanDirectory(tempDir, null);
        tempDir.delete();
        ConfigRegistry.clearForTesting();
        ConfigStores.resetForTesting();
    }

    @Test
    public void channelSwitchDuringInFlightBetaCheckNeverCommitsStaleBetaRelease() throws Exception {
        UpdateConfig.setChannel(UpdateConfig.CHANNEL_BETA);

        CountDownLatch betaFetchEntered = new CountDownLatch(1);
        CountDownLatch allowBetaFetchToReturn = new CountDownLatch(1);
        CountDownLatch betaWorkerDone = new CountDownLatch(1);

        GitHubUpdateManager.ReleaseFetcher fetcher = new StubFetcher() {
            @Override
            public GitHubReleaseClient.ApiResponse fetchReleasesJson(boolean includePrerelease, String etag) {
                assertTrue(includePrerelease);
                betaFetchEntered.countDown();
                awaitLatch(allowBetaFetchToReturn);
                return GitHubReleaseClient.ApiResponse.ok(200, 
                        releaseJson("v13.4.6-Beta", true, BETA_APK, BETA_URL, 50_000_000L, HASH_BETA),
                        "\"etag-beta\""
                );
            }
        };

        UpdateCache cache = new UpdateCache();
        FakeEnvironment env = new FakeEnvironment(tempDir, 1268L);
        GitHubUpdateManager manager = new GitHubUpdateManager(
                fetcher, cache, env,
                r -> checkPool.execute(() -> {
                    try {
                        r.run();
                    } finally {
                        betaWorkerDone.countDown();
                    }
                }),
                downloadPool
        );

        List<UpdateReleaseInfo> observedReleases = new CopyOnWriteArrayList<>();
        manager.addListener((state, release, p, d, t, err) -> {
            if (release != null) {
                observedReleases.add(release);
            }
        });

        CountDownLatch staleCallbackDone = new CountDownLatch(1);
        AtomicReference<UpdateReleaseInfo> staleCallbackRelease = new AtomicReference<>();
        manager.checkForUpdate(true, (release, error, rateLimited) -> {
            staleCallbackRelease.set(release);
            staleCallbackDone.countDown();
        });

        assertTrue("Beta worker must enter fetch", betaFetchEntered.await(5, TimeUnit.SECONDS));

        // User switches from Beta to Release while Beta check is paused mid-flight.
        UpdateConfig.setChannel(UpdateConfig.CHANNEL_RELEASE);
        manager.onChannelChanged();

        assertTrue("Stale callback must complete cleanly on channel switch", staleCallbackDone.await(5, TimeUnit.SECONDS));
        assertNull(staleCallbackRelease.get());
        assertEquals(GitHubUpdateManager.State.IDLE, manager.getState());
        assertNull(manager.getCurrentUpdate());
        assertNull(cache.getCachedRelease());

        // Resume paused Beta worker and wait for full termination.
        allowBetaFetchToReturn.countDown();
        assertTrue("Beta worker must terminate", betaWorkerDone.await(5, TimeUnit.SECONDS));

        // Stale Beta release must NOT be committed to memory, cache, or listeners.
        assertEquals(GitHubUpdateManager.State.IDLE, manager.getState());
        assertNull(manager.getCurrentUpdate());
        assertNull(cache.getCachedRelease());
        assertNull(cache.getEtag(true));
        assertTrue("No listener should ever receive stale Beta release", observedReleases.isEmpty());
    }

    @Test
    public void newReleaseCheckSucceedsImmediatelyAfterChannelSwitchWhileStaleBetaCompletesLater() throws Exception {
        UpdateConfig.setChannel(UpdateConfig.CHANNEL_BETA);

        CountDownLatch betaEntered = new CountDownLatch(1);
        CountDownLatch releaseBetaWorker = new CountDownLatch(1);
        CountDownLatch betaFinished = new CountDownLatch(1);

        GitHubUpdateManager.ReleaseFetcher fetcher = new StubFetcher() {
            @Override
            public GitHubReleaseClient.ApiResponse fetchReleasesJson(boolean includePrerelease, String etag) {
                if (includePrerelease) {
                    betaEntered.countDown();
                    awaitLatch(releaseBetaWorker);
                    return GitHubReleaseClient.ApiResponse.ok(200, 
                            releaseJson("v13.4.6-Beta", true, BETA_APK, BETA_URL, 50_000_000L, HASH_BETA),
                            "\"etag-beta\""
                    );
                }
                return GitHubReleaseClient.ApiResponse.ok(200, 
                        releaseJson("v13.4.6-Fraisier", false, STABLE_APK, STABLE_URL, 50_000_000L, HASH_STABLE),
                        "\"etag-stable\""
                );
            }
        };

        UpdateCache cache = new UpdateCache();
        FakeEnvironment env = new FakeEnvironment(tempDir, 1268L);
        GitHubUpdateManager manager = new GitHubUpdateManager(
                fetcher, cache, env,
                r -> checkPool.execute(() -> {
                    try {
                        r.run();
                    } finally {
                        if (betaEntered.getCount() == 0 && releaseBetaWorker.getCount() == 0) {
                            betaFinished.countDown();
                        }
                    }
                }),
                downloadPool
        );

        manager.checkForUpdate(true, null);
        assertTrue(betaEntered.await(5, TimeUnit.SECONDS));

        // Switch to Release and trigger fresh Release check while old Beta worker is still blocked.
        UpdateConfig.setChannel(UpdateConfig.CHANNEL_RELEASE);
        manager.onChannelChanged();

        CountDownLatch stableCallbackDone = new CountDownLatch(1);
        AtomicReference<UpdateReleaseInfo> stableResult = new AtomicReference<>();
        manager.checkForUpdate(true, (release, error, rateLimited) -> {
            stableResult.set(release);
            stableCallbackDone.countDown();
        });

        assertTrue(stableCallbackDone.await(5, TimeUnit.SECONDS));
        assertNotNull(stableResult.get());
        assertFalse(stableResult.get().prerelease);
        assertEquals(1269L, stableResult.get().versionCode);

        // Now let the old Beta worker finish and verify it does NOT clobber stable v1269.
        releaseBetaWorker.countDown();
        assertTrue(betaFinished.await(5, TimeUnit.SECONDS));

        assertEquals(GitHubUpdateManager.State.AVAILABLE, manager.getState());
        assertNotNull(manager.getCurrentUpdate());
        assertFalse(manager.getCurrentUpdate().prerelease);
        assertEquals(1269L, manager.getCurrentUpdate().versionCode);
        assertNotNull(cache.getCachedRelease());
        assertFalse(cache.getCachedRelease().prerelease);
        assertEquals(1269L, cache.getCachedRelease().versionCode);
    }

    @Test
    public void cleanAppUpdateDuringInFlightDownloadAndVerifyPreventsReadyToInstallCommit() throws Exception {
        UpdateConfig.setChannel(UpdateConfig.CHANNEL_RELEASE);

        CountDownLatch verifyEntered = new CountDownLatch(1);
        CountDownLatch allowVerifyToFinish = new CountDownLatch(1);
        CountDownLatch downloadWorkerDone = new CountDownLatch(1);

        GitHubUpdateManager.ReleaseFetcher fetcher = new StubFetcher() {
            @Override
            public GitHubReleaseClient.ApiResponse fetchReleasesJson(boolean includePrerelease, String etag) {
                return GitHubReleaseClient.ApiResponse.ok(200, 
                        releaseJson("v13.4.6-Fraisier", false, STABLE_APK, STABLE_URL, 1024L, HASH_STABLE),
                        "\"etag-stable\""
                );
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
                destinationFile.getParentFile().mkdirs();
                try (FileOutputStream out = new FileOutputStream(destinationFile)) {
                    out.write("fake-apk-bytes".getBytes(StandardCharsets.UTF_8));
                }
                progressListener.onProgress(14L, 14L);
            }
        };

        UpdateCache cache = new UpdateCache();
        FakeEnvironment env = new FakeEnvironment(tempDir, 1268L) {
            @Override
            public ApkVerifier.VerificationResult verifyApk(File apkFile, UpdateReleaseInfo release) {
                verifyEntered.countDown();
                awaitLatch(allowVerifyToFinish);
                return ApkVerifier.VerificationResult.ok(release.versionCode, release.expectedSha256);
            }
        };

        GitHubUpdateManager manager = new GitHubUpdateManager(
                fetcher, cache, env,
                Runnable::run,
                r -> downloadPool.execute(() -> {
                    try {
                        r.run();
                    } finally {
                        downloadWorkerDone.countDown();
                    }
                })
        );

        manager.checkForUpdate(true, null);
        assertEquals(GitHubUpdateManager.State.AVAILABLE, manager.getState());
        assertNotNull(manager.getCurrentUpdate());

        manager.startDownload();
        assertTrue("Verify phase must start", verifyEntered.await(5, TimeUnit.SECONDS));

        // User clears app update mid-verification.
        manager.cleanAppUpdate();
        assertEquals(GitHubUpdateManager.State.IDLE, manager.getState());
        assertNull(manager.getCurrentUpdate());
        assertNull(manager.getDownloadedUpdateFile());

        // Resume verification worker and confirm it does NOT transition back to READY_TO_INSTALL.
        allowVerifyToFinish.countDown();
        assertTrue(downloadWorkerDone.await(5, TimeUnit.SECONDS));

        assertEquals(GitHubUpdateManager.State.IDLE, manager.getState());
        assertNull(manager.getCurrentUpdate());
        assertNull(manager.getDownloadedUpdateFile());
        assertNull(cache.getCachedRelease());
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            assertTrue("Latch timed out", latch.await(5, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        }
    }

    private static String releaseJson(String tag, boolean prerelease, String assetName, String url, long size, String sha256) {
        return "{"
                + "\"tag_name\":\"" + tag + "\","
                + "\"name\":\"ChiyoGram " + tag + "\","
                + "\"draft\":false,"
                + "\"prerelease\":" + prerelease + ","
                + "\"body\":\"Notes\","
                + "\"html_url\":\"https://github.com/ChiyoMeow/ChiyoGram/releases/tag/" + tag + "\","
                + "\"published_at\":\"2026-12-27T05:00:00Z\","
                + "\"assets\":[{"
                + "\"name\":\"" + assetName + "\","
                + "\"browser_download_url\":\"" + url + "\","
                + "\"size\":" + size + ","
                + "\"digest\":\"sha256:" + sha256 + "\""
                + "}]"
                + "}";
    }

    private abstract static class StubFetcher implements GitHubUpdateManager.ReleaseFetcher {
        @Override
        public String fetchSmallTextAsset(String downloadUrl) {
            return null;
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
    }

    private static class FakeEnvironment implements GitHubUpdateManager.Environment {
        private final File updatesDir;
        private final long installedVersionCode;

        FakeEnvironment(File updatesDir, long installedVersionCode) {
            this.updatesDir = updatesDir;
            this.installedVersionCode = installedVersionCode;
        }

        @Override
        public boolean isNetworkOnline() {
            return true;
        }

        @Override
        public long getInstalledVersionCode() {
            return installedVersionCode;
        }

        @Override
        public String getApplicationId() {
            return PACKAGE_NAME;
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
            return "Waiting for network";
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
            return 1735200000000L;
        }

        @Override
        public void logWarn(String message) {
        }

        @Override
        public void logError(String message, Throwable t) {
        }
    }
}
