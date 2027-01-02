package io.github.chiyomeow.chiyogram.updater;

import static org.telegram.messenger.LocaleController.getString;

import android.app.Activity;
import android.content.Context;
import android.os.Build;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.BetaUpdate;
import org.telegram.messenger.BuildConfig;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.tlgen.*;
import org.telegram.ui.Components.AlertsCreator;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.Call;

public final class GitHubUpdateManager {

    private static final long AUTO_CHECK_INTERVAL_MS = TimeUnit.HOURS.toMillis(6);
    private static final int MAX_CANDIDATES_TO_RESOLVE = 5;

    public interface LegacyUpdateDelegate {
        void onLegacyResponse(TLGen_help_AppUpdate_appUpdate res, String error);
    }

    /**
     * Completes legacy Telegram app-update callbacks immediately without issuing any network call.
     * Preserves request termination semantics for legacy callers such as {@code FileRefController}.
     */
    public static void completeLegacyUpdateCheck(LegacyUpdateDelegate delegate) {
        completeLegacyUpdateCheck(delegate, false);
    }

    public static void completeLegacyUpdateCheck(LegacyUpdateDelegate delegate, boolean updateAlways) {
        if (delegate != null) {
            delegate.onLegacyResponse(null, null);
        }
    }

    static boolean isCheckEpochStale(long startedEpoch, long currentEpoch) {
        return startedEpoch != currentEpoch;
    }

    public enum State {
        IDLE,
        CHECKING,
        AVAILABLE,
        DOWNLOADING,
        VERIFYING,
        READY_TO_INSTALL,
        ERROR
    }

    public enum CheckStatus {
        UPDATE_AVAILABLE,
        UP_TO_DATE,
        ERROR,
        RATE_LIMITED,
        CANCELLED
    }

    public static final class CheckResult {
        public final CheckStatus status;
        public final UpdateReleaseInfo release;
        public final String errorMessage;
        public final boolean rateLimited;

        private CheckResult(CheckStatus status, UpdateReleaseInfo release, String errorMessage, boolean rateLimited) {
            this.status = status;
            this.release = release;
            this.errorMessage = errorMessage;
            this.rateLimited = rateLimited;
        }

        public static CheckResult updateAvailable(UpdateReleaseInfo release) {
            return new CheckResult(CheckStatus.UPDATE_AVAILABLE, release, null, false);
        }

        public static CheckResult upToDate() {
            return new CheckResult(CheckStatus.UP_TO_DATE, null, null, false);
        }

        public static CheckResult error(String errorMessage) {
            return new CheckResult(CheckStatus.ERROR, null, errorMessage, false);
        }

        public static CheckResult rateLimited(String errorMessage) {
            return new CheckResult(CheckStatus.RATE_LIMITED, null, errorMessage, true);
        }

        public static CheckResult cancelled() {
            return new CheckResult(CheckStatus.CANCELLED, null, null, false);
        }

        public boolean isCancelled() {
            return status == CheckStatus.CANCELLED;
        }
    }

    public interface CheckCallback {
        void onComplete(UpdateReleaseInfo release, String errorMessage, boolean rateLimited);
    }

    public interface CheckResultCallback {
        void onResult(CheckResult result);
    }

    private static final class DownloadSession {
        final long generation;
        final long channelEpoch;
        final UpdateReleaseInfo release;
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        final AtomicReference<Call> activeCall = new AtomicReference<>();

        DownloadSession(long generation, long channelEpoch, UpdateReleaseInfo release) {
            this.generation = generation;
            this.channelEpoch = channelEpoch;
            this.release = release;
        }

        void cancel() {
            cancelled.set(true);
            Call call = activeCall.getAndSet(null);
            if (call != null) {
                call.cancel();
            }
        }
    }

    public interface UpdateStateListener {
        void onUpdateStateChanged(
                State state,
                UpdateReleaseInfo release,
                float downloadProgress,
                long downloadedBytes,
                long totalBytes,
                String errorMessage
        );
    }

    interface ReleaseFetcher {
        GitHubReleaseClient.ApiResponse fetchReleasesJson(boolean includePrerelease, String etag);

        String fetchSmallTextAsset(String downloadUrl) throws IOException;

        void downloadApkToFile(
                String downloadUrl,
                File destinationFile,
                long expectedSize,
                GitHubReleaseClient.DownloadProgressListener progressListener,
                AtomicReference<Call> activeCallRef,
                AtomicBoolean cancelled
        ) throws IOException;
    }

    interface Environment {
        boolean isNetworkOnline();

        long getInstalledVersionCode();

        String getApplicationId();

        String[] getSupportedAbis();

        File getUpdatesDir();

        File getApkFile(UpdateReleaseInfo release);

        File getTempPartFile(UpdateReleaseInfo release);

        ApkVerifier.VerificationResult verifyApk(File apkFile, UpdateReleaseInfo release);

        void launchInstaller(Activity activity, File apkFile);

        void showErrorAlert(Activity activity, String message);

        void clearLegacyPendingUpdate();

        void runOnUiThread(Runnable runnable);

        void notifyGlobalEvents(boolean postAvailableEvent, boolean postLoadingEvent);

        String getWaitingForNetworkMessage();

        String getRateLimitedMessage();

        String getNoMatchingAbiMessage();

        String getMissingChecksumMessage();

        String formatVerifyFailedMessage(String reason);

        String formatDownloadFailedMessage(String reason);

        long nowMs();

        void logWarn(String message);

        void logError(String message, Throwable t);
    }

    private final ReleaseFetcher fetcher;
    private final UpdateCache cache;
    private final Environment env;
    private final Executor checkExecutor;
    private final Executor downloadExecutor;
    private final CopyOnWriteArrayList<UpdateStateListener> listeners = new CopyOnWriteArrayList<>();

    private final Object stateLock = new Object();
    private boolean checkInProgress = false;
    private volatile long channelEpoch = 0L;
    private long downloadGeneration = 0L;
    private DownloadSession activeDownloadSession = null;
    private final List<CheckResultCallback> pendingCallbacks = new ArrayList<>();

    private volatile State state = State.IDLE;
    private volatile UpdateReleaseInfo currentUpdate;
    private volatile File downloadedApkFile;
    private volatile float downloadProgress = 0.0f;
    private volatile long downloadedBytes = 0L;
    private volatile long totalBytes = 0L;
    private volatile String lastError;

    private static final class InstanceHolder {
        private static final GitHubUpdateManager INSTANCE = new GitHubUpdateManager();
    }

    public static GitHubUpdateManager getInstance() {
        return InstanceHolder.INSTANCE;
    }

    private GitHubUpdateManager() {
        this(
                new DefaultReleaseFetcher(new GitHubReleaseClient()),
                new UpdateCache(),
                new AndroidEnvironment(),
                Executors.newSingleThreadExecutor(r -> new Thread(r, "ChiyoUpdateCheck")),
                Executors.newSingleThreadExecutor(r -> new Thread(r, "ChiyoUpdateDownload"))
        );
    }

    GitHubUpdateManager(
            ReleaseFetcher fetcher,
            UpdateCache cache,
            Environment env,
            Executor checkExecutor,
            Executor downloadExecutor
    ) {
        this.fetcher = fetcher;
        this.cache = cache;
        this.env = env;
        this.checkExecutor = checkExecutor;
        this.downloadExecutor = downloadExecutor;
        UpdateConfig.register();
        UpdateCache.register();
        env.clearLegacyPendingUpdate();
        restoreCachedUpdateState();
    }

    private void restoreCachedUpdateState() {
        try {
            UpdateReleaseInfo cached = cache.getCachedRelease();
            if (cached == null) {
                return;
            }
            long installedVersionCode = env.getInstalledVersionCode();
            if (!ReleaseParser.isNewerVersion(cached.versionCode, installedVersionCode)) {
                cache.clearCachedRelease();
                UpdateCache.cleanDirectory(env.getUpdatesDir(), null);
                return;
            }
            if (!UpdateConfig.isReleaseAllowedForCurrentChannel(cached)) {
                cache.clearCachedRelease();
                UpdateCache.cleanDirectory(env.getUpdatesDir(), null);
                return;
            }
            synchronized (stateLock) {
                currentUpdate = cached;
                File cachedApk = env.getApkFile(cached);
                if (cachedApk != null && cachedApk.isFile() && cachedApk.length() > 0L) {
                    downloadedApkFile = cachedApk;
                    downloadProgress = 1.0f;
                    downloadedBytes = cachedApk.length();
                    totalBytes = cached.assetSize > 0L ? cached.assetSize : cachedApk.length();
                    state = State.READY_TO_INSTALL;
                } else {
                    state = State.AVAILABLE;
                }
            }
        } catch (Throwable e) {
            env.logError("Failed to restore cached update state", e);
        }
    }

    public void addListener(UpdateStateListener listener) {
        if (listener != null) {
            listeners.addIfAbsent(listener);
        }
    }

    public void removeListener(UpdateStateListener listener) {
        if (listener != null) {
            listeners.remove(listener);
        }
    }

    public State getState() {
        return state;
    }

    public UpdateReleaseInfo getCurrentUpdate() {
        return currentUpdate;
    }

    public boolean hasAvailableUpdate() {
        UpdateReleaseInfo info = currentUpdate;
        if (info == null) {
            return false;
        }
        long installed = env.getInstalledVersionCode();
        return ReleaseParser.isNewerVersion(info.versionCode, installed);
    }

    public BetaUpdate getBetaUpdateProjection() {
        UpdateReleaseInfo info = currentUpdate;
        if (info == null || !hasAvailableUpdate()) {
            return null;
        }
        int clampedCode = info.versionCode > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) info.versionCode;
        return new BetaUpdate(info.versionName, clampedCode, info.releaseNotes);
    }

    public boolean isDownloading() {
        return state == State.DOWNLOADING;
    }

    public boolean isVerifying() {
        return state == State.VERIFYING;
    }

    public boolean isReadyToInstall() {
        return state == State.READY_TO_INSTALL && downloadedApkFile != null && downloadedApkFile.isFile();
    }

    public float getDownloadProgress() {
        return downloadProgress;
    }

    public long getDownloadedBytes() {
        return downloadedBytes;
    }

    public long getTotalBytes() {
        return totalBytes;
    }

    public String getLastError() {
        return lastError;
    }

    public File getDownloadedUpdateFile() {
        return isReadyToInstall() ? downloadedApkFile : null;
    }

    public boolean isAutoCheckEnabled() {
        return UpdateConfig.isAutoCheckEnabled();
    }

    public boolean isPopupDismissedFor(UpdateReleaseInfo release) {
        return cache.isPopupDismissedFor(release);
    }

    public void dismissUpdatePopup() {
        synchronized (stateLock) {
            cache.dismissPopupFor(currentUpdate);
        }
    }

    public void onChannelChanged() {
        final List<CheckResultCallback> staleCallbacks;
        final DownloadSession sessionToCancel;
        final long newEpoch;
        synchronized (stateLock) {
            newEpoch = ++channelEpoch;
            checkInProgress = false;
            sessionToCancel = invalidateActiveDownloadLocked();
            staleCallbacks = new ArrayList<>(pendingCallbacks);
            pendingCallbacks.clear();
            currentUpdate = null;
            downloadedApkFile = null;
            downloadProgress = 0.0f;
            downloadedBytes = 0L;
            totalBytes = 0L;
            lastError = null;
            state = State.IDLE;
            cache.clearOnChannelChanged();
        }
        if (sessionToCancel != null) {
            sessionToCancel.cancel();
        }
        notifyStateChanged(newEpoch, null, true, false);
        for (CheckResultCallback cb : staleCallbacks) {
            deliverCallback(-1L, cb, CheckResult.cancelled());
        }
    }

    public void checkForUpdate(boolean manual, CheckCallback callback) {
        CheckResultCallback adapted = callback == null
                ? null
                : result -> callback.onComplete(result.release, result.errorMessage, result.rateLimited);
        checkForUpdateWithResult(manual, adapted);
    }

    public void checkForUpdateWithResult(boolean manual, CheckResultCallback callback) {
        env.clearLegacyPendingUpdate();

        if (!manual && UpdateConfig.getChannel() == UpdateConfig.CHANNEL_OFF) {
            deliverCallback(-1L, callback, CheckResult.upToDate());
            return;
        }

        if (!env.isNetworkOnline()) {
            if (manual) {
                deliverCallback(-1L, callback, CheckResult.error(env.getWaitingForNetworkMessage()));
            } else {
                final long epochSnapshot;
                final UpdateReleaseInfo availableSnapshot;
                synchronized (stateLock) {
                    epochSnapshot = channelEpoch;
                    availableSnapshot = hasAvailableUpdate() ? currentUpdate : null;
                }
                deliverCallback(epochSnapshot, callback,
                        availableSnapshot != null ? CheckResult.updateAvailable(availableSnapshot) : CheckResult.upToDate());
            }
            return;
        }

        long now = env.nowMs();
        if (!manual) {
            final long epochSnapshot;
            final UpdateReleaseInfo availableSnapshot;
            final boolean throttled;
            synchronized (stateLock) {
                epochSnapshot = channelEpoch;
                long rateLimitUntil = cache.getRateLimitUntil();
                long lastCheck = cache.getLastCheckTime();
                throttled = now < rateLimitUntil || Math.abs(now - lastCheck) < AUTO_CHECK_INTERVAL_MS;
                availableSnapshot = hasAvailableUpdate() ? currentUpdate : null;
            }
            if (throttled) {
                deliverCallback(epochSnapshot, callback,
                        availableSnapshot != null ? CheckResult.updateAvailable(availableSnapshot) : CheckResult.upToDate());
                return;
            }
        }

        final long checkEpoch;
        final boolean includePrerelease;
        boolean skippedBecauseOff = false;
        boolean joinedExistingCheck = false;
        synchronized (stateLock) {
            int currentChannel = UpdateConfig.getChannel();
            checkEpoch = channelEpoch;
            if (!manual && currentChannel == UpdateConfig.CHANNEL_OFF) {
                skippedBecauseOff = true;
                includePrerelease = false;
            } else {
                if (callback != null) {
                    pendingCallbacks.add(callback);
                }
                if (checkInProgress) {
                    joinedExistingCheck = true;
                    includePrerelease = currentChannel == UpdateConfig.CHANNEL_BETA;
                } else {
                    checkInProgress = true;
                    includePrerelease = currentChannel == UpdateConfig.CHANNEL_BETA;
                    if (state == State.IDLE || state == State.ERROR) {
                        state = State.CHECKING;
                    }
                }
            }
        }
        if (skippedBecauseOff) {
            deliverCallback(checkEpoch, callback, CheckResult.upToDate());
            return;
        }
        if (joinedExistingCheck) {
            return;
        }
        notifyStateChanged(checkEpoch, null, false, false);

        checkExecutor.execute(() -> performCheckInternal(includePrerelease, checkEpoch));
    }

    private void performCheckInternal(boolean includePrerelease, long checkEpoch) {
        UpdateReleaseInfo foundUpdate = null;
        String errorMessage = null;
        boolean rateLimited = false;

        try {
            long installedVersionCode = env.getInstalledVersionCode();

            String savedEtag;
            String cachedJsonSnapshot;
            synchronized (stateLock) {
                if (isCheckEpochStale(checkEpoch, channelEpoch)) {
                    return;
                }
                savedEtag = cache.getEtag(includePrerelease);
                cachedJsonSnapshot = cache.getCachedApiJson(includePrerelease);
            }

            GitHubReleaseClient.ApiResponse response = fetcher.fetchReleasesJson(includePrerelease, savedEtag);

            String rawApiJson = null;
            if (response.notModified) {
                rawApiJson = cachedJsonSnapshot;
                if (isEmpty(rawApiJson)) {
                    response = fetcher.fetchReleasesJson(includePrerelease, null);
                }
            }

            if (isCheckEpochStale(checkEpoch, channelEpoch)) {
                return;
            }

            if (response.rateLimited) {
                rateLimited = true;
                errorMessage = env.getRateLimitedMessage();
                synchronized (stateLock) {
                    if (isCheckEpochStale(checkEpoch, channelEpoch)) {
                        return;
                    }
                    cache.setRateLimitUntil(response.rateLimitResetEpochMs);
                }
            } else if (response.notFound) {
                boolean shouldCleanDir = false;
                synchronized (stateLock) {
                    if (isCheckEpochStale(checkEpoch, channelEpoch)) {
                        return;
                    }
                    cache.recordNotFound(env.nowMs());
                    shouldCleanDir = clearAvailableUpdateIfNotBusyLocked();
                }
                if (shouldCleanDir) {
                    UpdateCache.cleanDirectory(env.getUpdatesDir(), null);
                }
            } else if (!response.isSuccess()) {
                errorMessage = response.errorMessage != null ? response.errorMessage : "Request failed";
            } else {
                final boolean freshBody = !response.notModified && !isEmpty(response.body);
                if (freshBody) {
                    rawApiJson = response.body;
                }

                // Resolve candidates and download small metadata assets completely off-lock.
                ResolveBestResult resolved = resolveBestNewerRelease(rawApiJson, includePrerelease, installedVersionCode, checkEpoch);

                boolean shouldCleanDir = false;
                DownloadSession sessionToCancel = null;
                synchronized (stateLock) {
                    if (isCheckEpochStale(checkEpoch, channelEpoch)) {
                        return;
                    }
                    if (freshBody) {
                        cache.recordFreshApiResponse(includePrerelease, rawApiJson, response.etag, env.nowMs());
                    } else {
                        cache.recordNotModifiedCheck(env.nowMs());
                    }

                    if (resolved.release != null) {
                        if (UpdateConfig.isReleaseAllowedForCurrentChannel(resolved.release)) {
                            foundUpdate = resolved.release;
                            sessionToCancel = applyDiscoveredUpdateLocked(foundUpdate);
                        } else {
                            cache.clearCachedRelease();
                            shouldCleanDir = clearAvailableUpdateIfNotBusyLocked();
                        }
                    } else if (resolved.errorMessage != null) {
                        errorMessage = resolved.errorMessage;
                    } else {
                        cache.clearCachedRelease();
                        shouldCleanDir = clearAvailableUpdateIfNotBusyLocked();
                    }
                }
                if (sessionToCancel != null) {
                    sessionToCancel.cancel();
                }
                if (shouldCleanDir) {
                    UpdateCache.cleanDirectory(env.getUpdatesDir(), null);
                }
            }
        } catch (Throwable t) {
            env.logError("GitHub update check failed", t);
            errorMessage = t.getMessage() != null ? t.getMessage() : "Update check failed";
        } finally {
            List<CheckResultCallback> callbacksToRun = Collections.emptyList();
            boolean stale;
            synchronized (stateLock) {
                stale = isCheckEpochStale(checkEpoch, channelEpoch);
                if (!stale) {
                    checkInProgress = false;
                    if (state == State.CHECKING) {
                        state = hasAvailableUpdate() ? State.AVAILABLE : State.IDLE;
                    }
                    callbacksToRun = new ArrayList<>(pendingCallbacks);
                    pendingCallbacks.clear();
                }
            }
            if (!stale) {
                notifyStateChanged(checkEpoch, null, true, false);

                final CheckResult result;
                if (foundUpdate != null) {
                    result = CheckResult.updateAvailable(foundUpdate);
                } else if (rateLimited) {
                    result = CheckResult.rateLimited(errorMessage);
                } else if (!isEmpty(errorMessage)) {
                    result = CheckResult.error(errorMessage);
                } else {
                    result = CheckResult.upToDate();
                }
                for (CheckResultCallback cb : callbacksToRun) {
                    deliverCallback(checkEpoch, cb, result);
                }
            }
        }
    }

    private static final class ResolveBestResult {
        final UpdateReleaseInfo release;
        final String errorMessage;

        ResolveBestResult(UpdateReleaseInfo release, String errorMessage) {
            this.release = release;
            this.errorMessage = errorMessage;
        }
    }

    private ResolveBestResult resolveBestNewerRelease(
            String rawApiJson,
            boolean includePrerelease,
            long installedVersionCode,
            long checkEpoch
    ) {
        List<ReleaseParser.ReleaseCandidate> candidates =
                ReleaseParser.parseReleaseCandidates(rawApiJson, includePrerelease);
        if (candidates.isEmpty()) {
            return new ResolveBestResult(null, null);
        }

        List<ReleaseParser.ReleaseCandidate> ordered = new ArrayList<>(candidates);
        Collections.sort(ordered, (a, b) -> Long.compare(b.hintedVersionCode, a.hintedVersionCode));

        UpdateReleaseInfo bestNewer = null;
        String firstResolutionError = null;
        int resolvedCount = 0;

        for (ReleaseParser.ReleaseCandidate candidate : ordered) {
            if (isCheckEpochStale(checkEpoch, channelEpoch)) {
                return new ResolveBestResult(null, null);
            }
            if (resolvedCount >= MAX_CANDIDATES_TO_RESOLVE) {
                break;
            }
            long currentFloor = bestNewer != null ? bestNewer.versionCode : installedVersionCode;
            if (candidate.metadataAsset == null
                    && candidate.hintedVersionCode > 0L
                    && candidate.hintedVersionCode <= currentFloor) {
                continue;
            }
            resolvedCount++;

            String metadataJson = null;
            if (candidate.metadataAsset != null) {
                try {
                    metadataJson = fetcher.fetchSmallTextAsset(candidate.metadataAsset.downloadUrl);
                } catch (IOException e) {
                    env.logError("Failed to fetch update metadata asset", e);
                }
            }

            String sha256SumsText = null;
            if (candidate.sha256SumsAsset != null) {
                try {
                    sha256SumsText = fetcher.fetchSmallTextAsset(candidate.sha256SumsAsset.downloadUrl);
                } catch (IOException e) {
                    env.logError("Failed to fetch SHA256SUMS asset", e);
                }
            }

            ReleaseParser.ResolutionResult result = ReleaseParser.resolveCandidate(
                    candidate,
                    metadataJson,
                    sha256SumsText,
                    env.getApplicationId(),
                    env.getSupportedAbis()
            );
            if (result.isSuccess()) {
                UpdateReleaseInfo info = result.releaseInfo;
                if (ReleaseParser.isNewerVersion(info.versionCode, installedVersionCode)) {
                    if (bestNewer == null || info.versionCode > bestNewer.versionCode) {
                        bestNewer = info;
                    }
                }
            } else {
                env.logWarn("GitHubUpdateManager: failed to resolve " + candidate.tagName + ": " + result.errorCode);
                if (firstResolutionError == null) {
                    firstResolutionError = mapResolutionError(result.errorCode);
                }
            }
        }

        if (bestNewer != null) {
            return new ResolveBestResult(bestNewer, null);
        }
        return new ResolveBestResult(null, firstResolutionError);
    }

    private String mapResolutionError(String errorCode) {
        if ("NO_MATCHING_ABI".equals(errorCode)) {
            return env.getNoMatchingAbiMessage();
        }
        if ("MISSING_SHA256".equals(errorCode) || "CHECKSUM_SOURCE_MISMATCH".equals(errorCode)) {
            return env.getMissingChecksumMessage();
        }
        if (!isEmpty(errorCode)) {
            return env.formatVerifyFailedMessage(errorCode);
        }
        return null;
    }

    private DownloadSession applyDiscoveredUpdateLocked(UpdateReleaseInfo release) {
        cache.saveCachedRelease(release);

        if (state == State.DOWNLOADING || state == State.VERIFYING) {
            if (currentUpdate != null && currentUpdate.versionCode == release.versionCode) {
                currentUpdate = release;
                return null;
            }
        }
        DownloadSession superseded = invalidateActiveDownloadLocked();
        currentUpdate = release;
        lastError = null;
        File existingApk = env.getApkFile(release);
        if (existingApk != null && existingApk.isFile() && existingApk.length() > 0L) {
            downloadedApkFile = existingApk;
            downloadProgress = 1.0f;
            downloadedBytes = existingApk.length();
            totalBytes = release.assetSize > 0L ? release.assetSize : existingApk.length();
            state = State.READY_TO_INSTALL;
        } else {
            downloadedApkFile = null;
            downloadProgress = 0.0f;
            downloadedBytes = 0L;
            totalBytes = release.assetSize;
            state = State.AVAILABLE;
        }
        return superseded;
    }

    private boolean clearAvailableUpdateIfNotBusyLocked() {
        if (state == State.DOWNLOADING || state == State.VERIFYING) {
            return false;
        }
        currentUpdate = null;
        downloadedApkFile = null;
        downloadProgress = 0.0f;
        downloadedBytes = 0L;
        totalBytes = 0L;
        lastError = null;
        state = State.IDLE;
        return true;
    }

    public void startDownload() {
        final DownloadSession session;
        final long staleEpoch;
        boolean clearedStale = false;
        synchronized (stateLock) {
            if (currentUpdate == null) {
                return;
            }
            if (state == State.DOWNLOADING || state == State.VERIFYING) {
                return;
            }
            UpdateReleaseInfo release = currentUpdate;
            staleEpoch = channelEpoch;
            long installed = env.getInstalledVersionCode();
            if (!ReleaseParser.isNewerVersion(release.versionCode, installed)) {
                clearedStale = clearAvailableUpdateIfNotBusyLocked();
                if (clearedStale) {
                    cache.clearCachedRelease();
                }
                session = null;
            } else {
                session = new DownloadSession(++downloadGeneration, channelEpoch, release);
                activeDownloadSession = session;
                lastError = null;
                downloadProgress = 0.0f;
                downloadedBytes = 0L;
                totalBytes = release.assetSize;
                state = State.DOWNLOADING;
            }
        }
        if (clearedStale) {
            UpdateCache.cleanDirectory(env.getUpdatesDir(), null);
            notifyStateChanged(staleEpoch, null, true, false);
            return;
        }
        if (session == null) {
            return;
        }
        notifyStateChanged(session.channelEpoch, session, true, true);

        downloadExecutor.execute(() -> performDownloadAndVerify(session));
    }

    private void performDownloadAndVerify(DownloadSession session) {
        UpdateReleaseInfo release = session.release;
        File finalApk = env.getApkFile(release);
        File baseTempPart = env.getTempPartFile(release);
        File sessionTempPart = baseTempPart != null
                ? new File(baseTempPart.getParentFile(), baseTempPart.getName() + "." + session.generation)
                : null;

        try {
            if (!isSessionActive(session)) {
                return;
            }

            if (finalApk != null && finalApk.isFile()) {
                if (!setStateIfSessionActive(session, State.VERIFYING, 1.0f, finalApk.length(), finalApk.length(), null, false)) {
                    return;
                }
                notifyStateChanged(session.channelEpoch, session, true, true);
                ApkVerifier.VerificationResult existingCheck = env.verifyApk(finalApk, release);
                if (existingCheck.verified) {
                    boolean committed;
                    synchronized (stateLock) {
                        committed = isSessionActiveLocked(session);
                        if (committed) {
                            activeDownloadSession = null;
                            downloadedApkFile = finalApk;
                            downloadProgress = 1.0f;
                            downloadedBytes = finalApk.length();
                            totalBytes = finalApk.length();
                            lastError = null;
                            state = State.READY_TO_INSTALL;
                        }
                    }
                    if (committed) {
                        UpdateCache.cleanDirectory(env.getUpdatesDir(), finalApk);
                        notifyStateChanged(session.channelEpoch, null, true, true);
                    }
                    return;
                } else {
                    if (!isSessionActive(session)) {
                        return;
                    }
                    deleteQuietly(finalApk);
                    if (!setStateIfSessionActive(session, State.DOWNLOADING, 0.0f, 0L, release.assetSize, null, false)) {
                        return;
                    }
                    notifyStateChanged(session.channelEpoch, session, true, true);
                }
            }

            try {
                fetcher.downloadApkToFile(
                        release.downloadUrl,
                        sessionTempPart,
                        release.assetSize,
                        (downloaded, total) -> {
                            float progress = total > 0L ? Math.min(1.0f, Math.max(0.0f, downloaded / (float) total)) : 0.0f;
                            synchronized (stateLock) {
                                if (!isSessionActiveLocked(session) || state != State.DOWNLOADING) {
                                    return;
                                }
                                downloadProgress = progress;
                                downloadedBytes = downloaded;
                                totalBytes = total > 0L ? total : release.assetSize;
                            }
                            notifyStateChanged(session.channelEpoch, session, false, true);
                        },
                        session.activeCall,
                        session.cancelled
                );
            } catch (IOException e) {
                deleteQuietly(sessionTempPart);
                if (!isSessionActive(session)) {
                    return;
                }
                String err = env.formatDownloadFailedMessage(e.getMessage() != null ? e.getMessage() : "I/O error");
                if (setStateIfSessionActive(session, State.ERROR, 0.0f, 0L, release.assetSize, err, true)) {
                    notifyStateChanged(session.channelEpoch, null, true, true);
                }
                return;
            }

            if (!isSessionActive(session)) {
                deleteQuietly(sessionTempPart);
                return;
            }

            if (!setStateIfSessionActive(session, State.VERIFYING, 1.0f, sessionTempPart.length(), sessionTempPart.length(), null, false)) {
                deleteQuietly(sessionTempPart);
                return;
            }
            notifyStateChanged(session.channelEpoch, session, true, true);

            ApkVerifier.VerificationResult verification = env.verifyApk(sessionTempPart, release);
            if (!isSessionActive(session)) {
                deleteQuietly(sessionTempPart);
                return;
            }
            if (!verification.verified) {
                deleteQuietly(sessionTempPart);
                deleteQuietly(finalApk);
                String err = formatVerificationFailure(verification);
                if (setStateIfSessionActive(session, State.ERROR, 0.0f, 0L, release.assetSize, err, true)) {
                    notifyStateChanged(session.channelEpoch, null, true, true);
                }
                return;
            }

            try {
                moveFileAtomically(sessionTempPart, finalApk);
            } catch (IOException e) {
                deleteQuietly(sessionTempPart);
                if (!isSessionActive(session)) {
                    return;
                }
                deleteQuietly(finalApk);
                String err = env.formatDownloadFailedMessage(e.getMessage());
                if (setStateIfSessionActive(session, State.ERROR, 0.0f, 0L, release.assetSize, err, true)) {
                    notifyStateChanged(session.channelEpoch, null, true, true);
                }
                return;
            }

            boolean committed;
            boolean deleteOrphanedFinalApk = false;
            synchronized (stateLock) {
                committed = isSessionActiveLocked(session);
                if (committed) {
                    activeDownloadSession = null;
                    downloadedApkFile = finalApk;
                    downloadProgress = 1.0f;
                    downloadedBytes = finalApk.length();
                    totalBytes = finalApk.length();
                    lastError = null;
                    state = State.READY_TO_INSTALL;
                } else {
                    boolean newerSameVersionActive = activeDownloadSession != null
                            && activeDownloadSession.release.versionCode == release.versionCode;
                    boolean alreadyOwnedByState = downloadedApkFile != null && downloadedApkFile.equals(finalApk);
                    deleteOrphanedFinalApk = !newerSameVersionActive && !alreadyOwnedByState;
                }
            }
            if (!committed) {
                if (deleteOrphanedFinalApk) {
                    deleteQuietly(finalApk);
                }
                return;
            }
            UpdateCache.cleanDirectory(env.getUpdatesDir(), finalApk);
            notifyStateChanged(session.channelEpoch, null, true, true);
        } catch (Throwable t) {
            env.logError("GitHub update download/verify failed", t);
            deleteQuietly(sessionTempPart);
            if (!isSessionActive(session)) {
                return;
            }
            String err = env.formatDownloadFailedMessage(
                    t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName()
            );
            if (setStateIfSessionActive(session, State.ERROR, 0.0f, 0L, release.assetSize, err, true)) {
                notifyStateChanged(session.channelEpoch, null, true, true);
            }
        }
    }

    public void cancelDownload() {
        final DownloadSession sessionToCancel;
        final long epochSnapshot;
        synchronized (stateLock) {
            epochSnapshot = channelEpoch;
            sessionToCancel = invalidateActiveDownloadLocked();
            if (state == State.DOWNLOADING || state == State.VERIFYING) {
                state = currentUpdate != null ? State.AVAILABLE : State.IDLE;
                downloadProgress = 0.0f;
                downloadedBytes = 0L;
                lastError = null;
            }
        }
        if (sessionToCancel != null) {
            sessionToCancel.cancel();
        }
        notifyStateChanged(epochSnapshot, null, true, true);
    }

    public void installUpdate(Activity activity) {
        if (activity == null || activity.isFinishing()) {
            return;
        }
        final UpdateReleaseInfo release;
        final File apkFile;
        final DownloadSession installSession;
        synchronized (stateLock) {
            release = currentUpdate;
            apkFile = downloadedApkFile;
            if (release == null || apkFile == null || !apkFile.isFile() || state == State.VERIFYING || state == State.DOWNLOADING) {
                return;
            }
            installSession = new DownloadSession(++downloadGeneration, channelEpoch, release);
            activeDownloadSession = installSession;
            state = State.VERIFYING;
            downloadProgress = 1.0f;
            downloadedBytes = apkFile.length();
            totalBytes = apkFile.length();
            lastError = null;
        }
        notifyStateChanged(installSession.channelEpoch, installSession, true, true);

        downloadExecutor.execute(() -> {
            try {
                if (!isSessionActive(installSession)) {
                    return;
                }
                ApkVerifier.VerificationResult verification = env.verifyApk(apkFile, release);
                if (!verification.verified) {
                    String err = formatVerificationFailure(verification);
                    boolean committed;
                    synchronized (stateLock) {
                        committed = isSessionActiveLocked(installSession);
                        if (committed) {
                            activeDownloadSession = null;
                            downloadedApkFile = null;
                            state = State.ERROR;
                            downloadProgress = 0.0f;
                            downloadedBytes = 0L;
                            totalBytes = release.assetSize;
                            lastError = err;
                        }
                    }
                    if (!committed) {
                        return;
                    }
                    deleteQuietly(apkFile);
                    notifyStateChanged(installSession.channelEpoch, null, true, true);
                    env.runOnUiThread(() -> {
                        if (!isCheckEpochStale(installSession.channelEpoch, channelEpoch) && !activity.isFinishing()) {
                            env.showErrorAlert(activity, err);
                        }
                    });
                    return;
                }

                synchronized (stateLock) {
                    if (!isSessionActiveLocked(installSession)) {
                        return;
                    }
                    activeDownloadSession = null;
                    state = State.READY_TO_INSTALL;
                    lastError = null;
                }
                notifyStateChanged(installSession.channelEpoch, null, true, true);

                env.runOnUiThread(() -> {
                    boolean stillValid;
                    synchronized (stateLock) {
                        stillValid = !isCheckEpochStale(installSession.channelEpoch, channelEpoch)
                                && state == State.READY_TO_INSTALL
                                && currentUpdate != null
                                && currentUpdate.versionCode == release.versionCode
                                && apkFile.equals(downloadedApkFile);
                    }
                    if (stillValid && !activity.isFinishing()) {
                        env.launchInstaller(activity, apkFile);
                    }
                });
            } catch (Throwable t) {
                env.logError("GitHub update pre-install verify failed", t);
                String err = env.formatVerifyFailedMessage(
                        t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName()
                );
                if (!setStateIfSessionActive(installSession, State.ERROR, 0.0f, 0L, release.assetSize, err, true)) {
                    return;
                }
                notifyStateChanged(installSession.channelEpoch, null, true, true);
                env.runOnUiThread(() -> {
                    if (!isCheckEpochStale(installSession.channelEpoch, channelEpoch) && !activity.isFinishing()) {
                        env.showErrorAlert(activity, err);
                    }
                });
            }
        });
    }

    public void cleanAppUpdate() {
        final List<CheckResultCallback> staleCallbacks;
        final DownloadSession sessionToCancel;
        final long newEpoch;
        synchronized (stateLock) {
            newEpoch = ++channelEpoch;
            checkInProgress = false;
            sessionToCancel = invalidateActiveDownloadLocked();
            staleCallbacks = new ArrayList<>(pendingCallbacks);
            pendingCallbacks.clear();
            currentUpdate = null;
            downloadedApkFile = null;
            downloadProgress = 0.0f;
            downloadedBytes = 0L;
            totalBytes = 0L;
            lastError = null;
            state = State.IDLE;
            cache.clearAll(null);
        }
        if (sessionToCancel != null) {
            sessionToCancel.cancel();
        }
        env.clearLegacyPendingUpdate();
        UpdateCache.cleanDirectory(env.getUpdatesDir(), null);
        notifyStateChanged(newEpoch, null, true, true);
        for (CheckResultCallback cb : staleCallbacks) {
            deliverCallback(-1L, cb, CheckResult.cancelled());
        }
    }

    private String formatVerificationFailure(ApkVerifier.VerificationResult verification) {
        String reason = verification.detail != null ? verification.detail : verification.reason.name();
        return env.formatVerifyFailedMessage(reason);
    }

    private DownloadSession invalidateActiveDownloadLocked() {
        DownloadSession prev = activeDownloadSession;
        activeDownloadSession = null;
        if (prev != null) {
            prev.cancelled.set(true);
        }
        return prev;
    }

    private boolean isSessionActive(DownloadSession session) {
        synchronized (stateLock) {
            return isSessionActiveLocked(session);
        }
    }

    private boolean isSessionActiveLocked(DownloadSession session) {
        return session != null
                && activeDownloadSession == session
                && !session.cancelled.get()
                && !isCheckEpochStale(session.channelEpoch, channelEpoch)
                && currentUpdate != null
                && currentUpdate.versionCode == session.release.versionCode;
    }

    private boolean setStateIfSessionActive(
            DownloadSession session,
            State newState,
            float progress,
            long downloaded,
            long total,
            String error,
            boolean clearActiveSession
    ) {
        synchronized (stateLock) {
            if (!isSessionActiveLocked(session)) {
                return false;
            }
            if (clearActiveSession) {
                activeDownloadSession = null;
            }
            state = newState;
            downloadProgress = progress;
            downloadedBytes = downloaded;
            totalBytes = total;
            lastError = error;
            return true;
        }
    }

    private void notifyStateChanged(
            long expectedEpoch,
            DownloadSession expectedSession,
            boolean postAvailableEvent,
            boolean postLoadingEvent
    ) {
        final State snapshotState;
        final UpdateReleaseInfo snapshotRelease;
        final float snapshotProgress;
        final long snapshotDownloaded;
        final long snapshotTotal;
        final String snapshotError;
        synchronized (stateLock) {
            if (isCheckEpochStale(expectedEpoch, channelEpoch)) {
                return;
            }
            if (expectedSession != null && !isSessionActiveLocked(expectedSession)) {
                return;
            }
            snapshotState = state;
            snapshotRelease = currentUpdate;
            snapshotProgress = downloadProgress;
            snapshotDownloaded = downloadedBytes;
            snapshotTotal = totalBytes;
            snapshotError = lastError;
        }

        env.runOnUiThread(() -> {
            synchronized (stateLock) {
                if (isCheckEpochStale(expectedEpoch, channelEpoch)) {
                    return;
                }
                if (expectedSession != null && !isSessionActiveLocked(expectedSession)) {
                    return;
                }
            }
            for (UpdateStateListener listener : listeners) {
                try {
                    listener.onUpdateStateChanged(
                            snapshotState,
                            snapshotRelease,
                            snapshotProgress,
                            snapshotDownloaded,
                            snapshotTotal,
                            snapshotError
                    );
                } catch (Throwable e) {
                    env.logError("UpdateStateListener failed", e);
                }
            }
            env.notifyGlobalEvents(postAvailableEvent, postLoadingEvent);
        });
    }

    private void deliverCallback(long expectedEpoch, CheckResultCallback callback, CheckResult result) {
        if (callback == null) {
            return;
        }
        env.runOnUiThread(() -> {
            CheckResult effective = result;
            if (expectedEpoch >= 0L && isCheckEpochStale(expectedEpoch, channelEpoch)) {
                effective = CheckResult.cancelled();
            }
            callback.onResult(effective);
        });
    }

    private static boolean isEmpty(String s) {
        return s == null || s.isEmpty();
    }

    private static void moveFileAtomically(File src, File dst) throws IOException {
        if (dst.exists() && !dst.delete()) {
            throw new IOException("Unable to overwrite existing APK cache");
        }
        if (src.renameTo(dst)) {
            return;
        }
        try (FileInputStream in = new FileInputStream(src);
             FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[32 * 1024];
            int read;
            while ((read = in.read(buf)) != -1) {
                out.write(buf, 0, read);
            }
            out.flush();
        }
        deleteQuietly(src);
    }

    @SuppressWarnings("ResultOfMethodCallIgnored")
    private static void deleteQuietly(File file) {
        if (file != null && file.exists()) {
            if (!file.delete()) {
                file.deleteOnExit();
            }
        }
    }

    private static final class DefaultReleaseFetcher implements ReleaseFetcher {
        private final GitHubReleaseClient delegate;

        DefaultReleaseFetcher(GitHubReleaseClient delegate) {
            this.delegate = delegate;
        }

        @Override
        public GitHubReleaseClient.ApiResponse fetchReleasesJson(boolean includePrerelease, String etag) {
            return delegate.fetchReleasesJson(includePrerelease, etag);
        }

        @Override
        public String fetchSmallTextAsset(String downloadUrl) throws IOException {
            return delegate.fetchSmallTextAsset(downloadUrl);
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
            delegate.downloadApkToFile(downloadUrl, destinationFile, expectedSize, progressListener, activeCallRef, cancelled);
        }
    }

    private static final class AndroidEnvironment implements Environment {
        @Override
        public boolean isNetworkOnline() {
            return ApplicationLoader.isNetworkOnline();
        }

        @Override
        public long getInstalledVersionCode() {
            return ApkVerifier.getInstalledVersionCode(ApplicationLoader.applicationContext);
        }

        @Override
        public String getApplicationId() {
            return BuildConfig.APPLICATION_ID;
        }

        @Override
        public String[] getSupportedAbis() {
            return Build.SUPPORTED_ABIS;
        }

        @Override
        public File getUpdatesDir() {
            Context context = ApplicationLoader.applicationContext;
            return context != null ? UpdateInstaller.getUpdatesDir(context) : null;
        }

        @Override
        public File getApkFile(UpdateReleaseInfo release) {
            return UpdateInstaller.getApkFile(ApplicationLoader.applicationContext, release);
        }

        @Override
        public File getTempPartFile(UpdateReleaseInfo release) {
            return UpdateInstaller.getTempPartFile(ApplicationLoader.applicationContext, release);
        }

        @Override
        public ApkVerifier.VerificationResult verifyApk(File apkFile, UpdateReleaseInfo release) {
            return ApkVerifier.verifyDownloadedApk(ApplicationLoader.applicationContext, apkFile, release);
        }

        @Override
        public void launchInstaller(Activity activity, File apkFile) {
            UpdateInstaller.launchPackageInstaller(activity, apkFile);
        }

        @Override
        public void showErrorAlert(Activity activity, String message) {
            AlertsCreator.createSimpleAlert(activity, message).show();
        }

        @Override
        public void clearLegacyPendingUpdate() {
            try {
                if (SharedConfig.pendingAppUpdate != null) {
                    SharedConfig.pendingAppUpdate = null;
                    SharedConfig.saveConfig();
                }
            } catch (Throwable ignored) {
            }
        }

        @Override
        public void runOnUiThread(Runnable runnable) {
            AndroidUtilities.runOnUIThread(runnable);
        }

        @Override
        public void notifyGlobalEvents(boolean postAvailableEvent, boolean postLoadingEvent) {
            if (postAvailableEvent) {
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.appUpdateAvailable);
            }
            if (postLoadingEvent) {
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.appUpdateLoading);
            }
        }

        @Override
        public String getWaitingForNetworkMessage() {
            return getString(R.string.WaitingForNetwork);
        }

        @Override
        public String getRateLimitedMessage() {
            return getString(R.string.ChiyoUpdateRateLimited);
        }

        @Override
        public String getNoMatchingAbiMessage() {
            return getString(R.string.ChiyoUpdateNoMatchingAbi);
        }

        @Override
        public String getMissingChecksumMessage() {
            return getString(R.string.ChiyoUpdateMissingChecksum);
        }

        @Override
        public String formatVerifyFailedMessage(String reason) {
            return LocaleController.formatString(R.string.ChiyoUpdateVerifyFailed, reason);
        }

        @Override
        public String formatDownloadFailedMessage(String reason) {
            return LocaleController.formatString(R.string.ChiyoUpdateDownloadFailed, reason);
        }

        @Override
        public long nowMs() {
            return System.currentTimeMillis();
        }

        @Override
        public void logWarn(String message) {
            FileLog.w(message);
        }

        @Override
        public void logError(String message, Throwable t) {
            FileLog.e(message, t);
        }
    }
}
