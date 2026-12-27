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
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import okhttp3.Call;

/**
 * Controlled thread-interleaving concurrency tests verifying that channel switches,
 * {@link GitHubUpdateManager#cleanAppUpdate()}, same-channel release refreshes,
 * download cancel/restart races, and queued UI callbacks never commit stale state
 * or mismatch release versions with downloaded APK files.
 */
public class GitHubUpdateManagerConcurrencyTest {

    private static final String PACKAGE_NAME = "io.github.chiyomeow.ChiyoGram";
    private static final String HASH_BETA =
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String HASH_STABLE =
            "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";
    private static final String HASH_STABLE_NEWER =
            "cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc";
    private static final String BETA_APK = "ChiyoGram-v13.4.6-Beta-1270-arm64-v8a.apk";
    private static final String STABLE_APK = "ChiyoGram-v13.4.6-Fraisier-1269-arm64-v8a.apk";
    private static final String STABLE_NEWER_APK = "ChiyoGram-v13.4.6-Ganache-1270-arm64-v8a.apk";
    private static final String BETA_URL =
            "https://github.com/ChiyoMeow/ChiyoGram/releases/download/v13.4.6-Beta/" + BETA_APK;
    private static final String STABLE_URL =
            "https://github.com/ChiyoMeow/ChiyoGram/releases/download/v13.4.6-Fraisier/" + STABLE_APK;
    private static final String STABLE_NEWER_URL =
            "https://github.com/ChiyoMeow/ChiyoGram/releases/download/v13.4.6-Ganache/" + STABLE_NEWER_APK;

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
        AtomicReference<GitHubUpdateManager.CheckResult> staleResult = new AtomicReference<>();
        manager.checkForUpdateWithResult(true, result -> {
            staleResult.set(result);
            staleCallbackDone.countDown();
        });

        assertTrue("Beta worker must enter fetch", betaFetchEntered.await(5, TimeUnit.SECONDS));

        // User switches from Beta to Release while Beta check is paused mid-flight.
        UpdateConfig.setChannel(UpdateConfig.CHANNEL_RELEASE);
        manager.onChannelChanged();

        assertTrue("Stale callback must complete cleanly on channel switch", staleCallbackDone.await(5, TimeUnit.SECONDS));
        assertNotNull(staleResult.get());
        assertEquals(GitHubUpdateManager.CheckStatus.CANCELLED, staleResult.get().status);
        assertNull(staleResult.get().release);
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

    @Test
    public void newerVersionDiscoveredDuringDownloadNeverCommitsOldApkToNewRelease() throws Exception {
        UpdateConfig.setChannel(UpdateConfig.CHANNEL_RELEASE);

        AtomicInteger checkCount = new AtomicInteger(0);
        CountDownLatch download1269Entered = new CountDownLatch(1);
        CountDownLatch allowDownload1269ToFinish = new CountDownLatch(1);
        CountDownLatch download1269Done = new CountDownLatch(1);

        GitHubUpdateManager.ReleaseFetcher fetcher = new StubFetcher() {
            @Override
            public GitHubReleaseClient.ApiResponse fetchReleasesJson(boolean includePrerelease, String etag) {
                if (checkCount.incrementAndGet() == 1) {
                    return GitHubReleaseClient.ApiResponse.ok(200,
                            releaseJson("v13.4.6-Fraisier", false, STABLE_APK, STABLE_URL, 1024L, HASH_STABLE),
                            "\"etag-1269\""
                    );
                }
                return GitHubReleaseClient.ApiResponse.ok(200,
                        releaseJson("v13.4.6-Ganache", false, STABLE_NEWER_APK, STABLE_NEWER_URL, 2048L, HASH_STABLE_NEWER),
                        "\"etag-1270\""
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
                download1269Entered.countDown();
                awaitLatch(allowDownload1269ToFinish);
                destinationFile.getParentFile().mkdirs();
                try (FileOutputStream out = new FileOutputStream(destinationFile)) {
                    out.write("apk-1269-bytes".getBytes(StandardCharsets.UTF_8));
                }
                progressListener.onProgress(14L, 1024L);
            }
        };

        UpdateCache cache = new UpdateCache();
        FakeEnvironment env = new FakeEnvironment(tempDir, 1268L);
        GitHubUpdateManager manager = new GitHubUpdateManager(
                fetcher, cache, env,
                Runnable::run,
                r -> downloadPool.execute(() -> {
                    try {
                        r.run();
                    } finally {
                        download1269Done.countDown();
                    }
                })
        );

        // 1. Discover v1269 and start downloading it.
        manager.checkForUpdate(true, null);
        assertEquals(1269L, manager.getCurrentUpdate().versionCode);
        manager.startDownload();
        assertTrue(download1269Entered.await(5, TimeUnit.SECONDS));

        // 2. While v1269 is downloading, a new check discovers v1270 on the same channel.
        manager.checkForUpdate(true, null);
        assertEquals(1270L, manager.getCurrentUpdate().versionCode);
        assertEquals(GitHubUpdateManager.State.AVAILABLE, manager.getState());
        assertNull(manager.getDownloadedUpdateFile());

        // 3. Let the stale v1269 download complete; it must NEVER attach 1269's APK to 1270.
        allowDownload1269ToFinish.countDown();
        assertTrue(download1269Done.await(5, TimeUnit.SECONDS));

        assertEquals(GitHubUpdateManager.State.AVAILABLE, manager.getState());
        assertEquals(1270L, manager.getCurrentUpdate().versionCode);
        assertNull("Stale 1269 APK must not be bound to 1270", manager.getDownloadedUpdateFile());
    }

    @Test
    public void cancelAndImmediateRestartDownloadIsNotClobberedByOldCancelledException() throws Exception {
        UpdateConfig.setChannel(UpdateConfig.CHANNEL_RELEASE);

        AtomicInteger downloadAttempt = new AtomicInteger(0);
        CountDownLatch attempt1Entered = new CountDownLatch(1);
        CountDownLatch allowAttempt1ToFail = new CountDownLatch(1);
        CountDownLatch attempt1Done = new CountDownLatch(1);
        CountDownLatch attempt2ProgressReported = new CountDownLatch(1);
        CountDownLatch allowAttempt2ToFinish = new CountDownLatch(1);
        CountDownLatch attempt2Done = new CountDownLatch(1);

        GitHubUpdateManager.ReleaseFetcher fetcher = new StubFetcher() {
            @Override
            public GitHubReleaseClient.ApiResponse fetchReleasesJson(boolean includePrerelease, String etag) {
                return GitHubReleaseClient.ApiResponse.ok(200,
                        releaseJson("v13.4.6-Fraisier", false, STABLE_APK, STABLE_URL, 1024L, HASH_STABLE),
                        "\"etag-1269\""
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
                int attempt = downloadAttempt.incrementAndGet();
                if (attempt == 1) {
                    attempt1Entered.countDown();
                    awaitLatch(allowAttempt1ToFail);
                    assertTrue("First download session must observe its own cancelled flag", cancelled.get());
                    throw new IOException("cancelled");
                }
                assertFalse("Fresh second download session must not be cancelled", cancelled.get());
                destinationFile.getParentFile().mkdirs();
                try (FileOutputStream out = new FileOutputStream(destinationFile)) {
                    out.write("fresh-apk-bytes".getBytes(StandardCharsets.UTF_8));
                }
                progressListener.onProgress(512L, 1024L);
                attempt2ProgressReported.countDown();
                awaitLatch(allowAttempt2ToFinish);
                progressListener.onProgress(1024L, 1024L);
            }
        };

        UpdateCache cache = new UpdateCache();
        FakeEnvironment env = new FakeEnvironment(tempDir, 1268L);
        AtomicInteger submittedTask = new AtomicInteger(0);
        GitHubUpdateManager manager = new GitHubUpdateManager(
                fetcher, cache, env,
                Runnable::run,
                r -> {
                    int taskIndex = submittedTask.incrementAndGet();
                    downloadPool.execute(() -> {
                        try {
                            r.run();
                        } finally {
                            if (taskIndex == 1) {
                                attempt1Done.countDown();
                            } else {
                                attempt2Done.countDown();
                            }
                        }
                    });
                }
        );

        manager.checkForUpdate(true, null);
        manager.startDownload();
        assertTrue(attempt1Entered.await(5, TimeUnit.SECONDS));

        // Cancel attempt #1 and immediately restart download #2.
        manager.cancelDownload();
        assertEquals(GitHubUpdateManager.State.AVAILABLE, manager.getState());

        manager.startDownload();
        assertTrue("Second download must report progress", attempt2ProgressReported.await(5, TimeUnit.SECONDS));
        assertEquals(GitHubUpdateManager.State.DOWNLOADING, manager.getState());
        assertEquals(512L, manager.getDownloadedBytes());
        assertNull(manager.getLastError());

        // Now let old attempt #1 throw IOException("cancelled").
        allowAttempt1ToFail.countDown();
        assertTrue(attempt1Done.await(5, TimeUnit.SECONDS));

        // Attempt #2 must remain intact (no ERROR overwrite, no progress reset, temp file intact).
        assertEquals(GitHubUpdateManager.State.DOWNLOADING, manager.getState());
        assertEquals(512L, manager.getDownloadedBytes());
        assertNull(manager.getLastError());

        // Complete attempt #2 and verify clean READY_TO_INSTALL.
        allowAttempt2ToFinish.countDown();
        assertTrue(attempt2Done.await(5, TimeUnit.SECONDS));
        assertEquals(GitHubUpdateManager.State.READY_TO_INSTALL, manager.getState());
        assertNotNull(manager.getDownloadedUpdateFile());
        assertTrue(manager.getDownloadedUpdateFile().isFile());
    }

    @Test
    public void channelSwitchDuringNetworkOnlineCheckUsesConsistentChannelAndEpochSnapshot() throws Exception {
        UpdateConfig.setChannel(UpdateConfig.CHANNEL_BETA);

        CountDownLatch onlineCheckEntered = new CountDownLatch(1);
        CountDownLatch allowOnlineCheckToReturn = new CountDownLatch(1);
        List<Boolean> fetchedPrereleaseFlags = new CopyOnWriteArrayList<>();

        GitHubUpdateManager.ReleaseFetcher fetcher = new StubFetcher() {
            @Override
            public GitHubReleaseClient.ApiResponse fetchReleasesJson(boolean includePrerelease, String etag) {
                fetchedPrereleaseFlags.add(includePrerelease);
                if (includePrerelease) {
                    return GitHubReleaseClient.ApiResponse.ok(200,
                            releaseJson("v13.4.6-Beta", true, BETA_APK, BETA_URL, 1024L, HASH_BETA),
                            "\"etag-beta\""
                    );
                }
                return GitHubReleaseClient.ApiResponse.ok(200,
                        releaseJson("v13.4.6-Fraisier", false, STABLE_APK, STABLE_URL, 1024L, HASH_STABLE),
                        "\"etag-stable\""
                );
            }
        };

        UpdateCache cache = new UpdateCache();
        FakeEnvironment env = new FakeEnvironment(tempDir, 1268L) {
            @Override
            public boolean isNetworkOnline() {
                onlineCheckEntered.countDown();
                awaitLatch(allowOnlineCheckToReturn);
                return true;
            }
        };

        GitHubUpdateManager manager = new GitHubUpdateManager(
                fetcher, cache, env,
                Runnable::run,
                downloadPool
        );

        CountDownLatch checkFinished = new CountDownLatch(1);
        AtomicReference<GitHubUpdateManager.CheckResult> captured = new AtomicReference<>();
        checkPool.execute(() -> manager.checkForUpdateWithResult(true, result -> {
            captured.set(result);
            checkFinished.countDown();
        }));

        assertTrue(onlineCheckEntered.await(5, TimeUnit.SECONDS));

        // Switch from Beta to Release while checkForUpdate is paused inside isNetworkOnline().
        UpdateConfig.setChannel(UpdateConfig.CHANNEL_RELEASE);
        manager.onChannelChanged();

        allowOnlineCheckToReturn.countDown();
        assertTrue(checkFinished.await(5, TimeUnit.SECONDS));

        // Must have fetched Release (not Beta) under the new epoch.
        assertEquals(1, fetchedPrereleaseFlags.size());
        assertFalse("Must snapshot Release channel after channel switch", fetchedPrereleaseFlags.get(0));
        assertNotNull(captured.get());
        assertEquals(GitHubUpdateManager.CheckStatus.UPDATE_AVAILABLE, captured.get().status);
        assertFalse(captured.get().release.prerelease);
        assertEquals(1269L, manager.getCurrentUpdate().versionCode);
        assertFalse(manager.getCurrentUpdate().prerelease);
    }

    @Test
    public void queuedUiCallbackAfterChannelSwitchDeliversCancelledInsteadOfStaleBeta() throws Exception {
        UpdateConfig.setChannel(UpdateConfig.CHANNEL_BETA);

        GitHubUpdateManager.ReleaseFetcher fetcher = new StubFetcher() {
            @Override
            public GitHubReleaseClient.ApiResponse fetchReleasesJson(boolean includePrerelease, String etag) {
                return GitHubReleaseClient.ApiResponse.ok(200,
                        releaseJson("v13.4.6-Beta", true, BETA_APK, BETA_URL, 1024L, HASH_BETA),
                        "\"etag-beta\""
                );
            }
        };

        UpdateCache cache = new UpdateCache();
        QueuedUiEnvironment uiEnv = new QueuedUiEnvironment(tempDir, 1268L);
        ExecutorService singleCheck = Executors.newSingleThreadExecutor();
        ExecutorService singleDownload = Executors.newSingleThreadExecutor();
        try {
            GitHubUpdateManager manager = new GitHubUpdateManager(
                    fetcher, cache, uiEnv, singleCheck, singleDownload
            );

            List<UpdateReleaseInfo> listenerReleases = new CopyOnWriteArrayList<>();
            manager.addListener((state, release, p, d, t, err) -> {
                if (release != null) {
                    listenerReleases.add(release);
                }
            });

            List<GitHubUpdateManager.CheckResult> receivedResults = new CopyOnWriteArrayList<>();
            manager.checkForUpdateWithResult(true, receivedResults::add);

            // Wait until the single-threaded check worker finishes and posts callback to UI queue.
            singleCheck.submit(() -> {}).get(5, TimeUnit.SECONDS);
            assertTrue("Callback runnable must be queued on UI queue", uiEnv.pendingUiCount() > 0);
            assertTrue("Nothing should have executed before UI queue drains", receivedResults.isEmpty());

            // User switches to Release BEFORE the queued UI callback executes.
            UpdateConfig.setChannel(UpdateConfig.CHANNEL_RELEASE);
            manager.onChannelChanged();

            // Now drain the UI queue.
            uiEnv.drainUiQueue();

            assertEquals(1, receivedResults.size());
            assertEquals("Queued stale callback must deliver CANCELLED, never BETA or UP_TO_DATE",
                    GitHubUpdateManager.CheckStatus.CANCELLED, receivedResults.get(0).status);
            assertNull(receivedResults.get(0).release);
            assertTrue("Listener must never receive stale Beta state from queued UI event",
                    listenerReleases.isEmpty());
            assertEquals(GitHubUpdateManager.State.IDLE, manager.getState());
            assertNull(cache.getCachedRelease());
        } finally {
            singleCheck.shutdownNow();
            singleDownload.shutdownNow();
        }
    }

    @Test
    public void productionSingleThreadExecutorsHandleQueuedDownloadCancelAndRestartCleanly() throws Exception {
        UpdateConfig.setChannel(UpdateConfig.CHANNEL_RELEASE);

        AtomicInteger downloadCalls = new AtomicInteger(0);
        CountDownLatch firstDownloadStarted = new CountDownLatch(1);
        CountDownLatch releaseFirstDownload = new CountDownLatch(1);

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
                int call = downloadCalls.incrementAndGet();
                if (call == 1) {
                    firstDownloadStarted.countDown();
                    awaitLatch(releaseFirstDownload);
                    throw new IOException("cancelled");
                }
                destinationFile.getParentFile().mkdirs();
                try (FileOutputStream out = new FileOutputStream(destinationFile)) {
                    out.write("second-attempt-apk".getBytes(StandardCharsets.UTF_8));
                }
                progressListener.onProgress(18L, 18L);
            }
        };

        UpdateCache cache = new UpdateCache();
        QueuedUiEnvironment uiEnv = new QueuedUiEnvironment(tempDir, 1268L);
        ExecutorService singleCheck = Executors.newSingleThreadExecutor();
        ExecutorService singleDownload = Executors.newSingleThreadExecutor();
        try {
            GitHubUpdateManager manager = new GitHubUpdateManager(
                    fetcher, cache, uiEnv, singleCheck, singleDownload
            );

            manager.checkForUpdate(true, null);
            singleCheck.submit(() -> {}).get(5, TimeUnit.SECONDS);
            uiEnv.drainUiQueue();
            assertEquals(GitHubUpdateManager.State.AVAILABLE, manager.getState());

            manager.startDownload();
            assertTrue(firstDownloadStarted.await(5, TimeUnit.SECONDS));

            // Cancel first download and queue second download on production-like SingleThreadExecutor.
            manager.cancelDownload();
            manager.startDownload();

            // Unblock first download so it throws cancelled exception, then second runs on same single thread.
            releaseFirstDownload.countDown();
            singleDownload.submit(() -> {}).get(5, TimeUnit.SECONDS);
            uiEnv.drainUiQueue();

            assertEquals(2, downloadCalls.get());
            assertEquals(GitHubUpdateManager.State.READY_TO_INSTALL, manager.getState());
            assertNull(manager.getLastError());
            assertNotNull(manager.getDownloadedUpdateFile());
            assertTrue(manager.getDownloadedUpdateFile().isFile());
        } finally {
            singleCheck.shutdownNow();
            singleDownload.shutdownNow();
        }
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

    private static class QueuedUiEnvironment extends FakeEnvironment {
        private final Queue<Runnable> uiQueue = new ConcurrentLinkedQueue<>();

        QueuedUiEnvironment(File updatesDir, long installedVersionCode) {
            super(updatesDir, installedVersionCode);
        }

        @Override
        public void runOnUiThread(Runnable runnable) {
            uiQueue.add(runnable);
        }

        int pendingUiCount() {
            return uiQueue.size();
        }

        void drainUiQueue() {
            Runnable next;
            while ((next = uiQueue.poll()) != null) {
                next.run();
            }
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
