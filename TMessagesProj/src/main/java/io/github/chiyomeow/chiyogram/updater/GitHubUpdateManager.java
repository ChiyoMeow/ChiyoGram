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
import org.telegram.tgnet.TLRPC;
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
        void onLegacyResponse(TLRPC.TL_help_appUpdate res, String error);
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

    public interface CheckCallback {
        void onComplete(UpdateReleaseInfo release, String errorMessage, boolean rateLimited);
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
    private final AtomicBoolean downloadCancelled = new AtomicBoolean(false);
    private final AtomicReference<Call> activeDownloadCall = new AtomicReference<>();
    private final List<CheckCallback> pendingCallbacks = new ArrayList<>();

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
        downloadCancelled.set(true);
        Call activeCall = activeDownloadCall.getAndSet(null);
        if (activeCall != null) {
            activeCall.cancel();
        }
        final List<CheckCallback> staleCallbacks;
        final long newEpoch;
        synchronized (stateLock) {
            newEpoch = ++channelEpoch;
            checkInProgress = false;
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
        notifyStateChanged(newEpoch, true, false);
        for (CheckCallback cb : staleCallbacks) {
            deliverCallback(cb, null, null, false);
        }
    }

    public void checkForUpdate(boolean manual, CheckCallback callback) {
        env.clearLegacyPendingUpdate();

        int channel = UpdateConfig.getChannel();
        if (!manual && channel == UpdateConfig.CHANNEL_OFF) {
            deliverCallback(callback, null, null, false);
            return;
        }

        if (!env.isNetworkOnline()) {
            deliverCallback(callback, manual ? null : currentUpdate, manual ? env.getWaitingForNetworkMessage() : null, false);
            return;
        }

        long now = env.nowMs();
        long rateLimitUntil = cache.getRateLimitUntil();
        if (!manual && now < rateLimitUntil) {
            deliverCallback(callback, hasAvailableUpdate() ? currentUpdate : null, null, false);
            return;
        }

        long lastCheck = cache.getLastCheckTime();
        if (!manual && Math.abs(now - lastCheck) < AUTO_CHECK_INTERVAL_MS) {
            deliverCallback(callback, hasAvailableUpdate() ? currentUpdate : null, null, false);
            return;
        }

        final long checkEpoch;
        synchronized (stateLock) {
            if (callback != null) {
                pendingCallbacks.add(callback);
            }
            if (checkInProgress) {
                return;
            }
            checkInProgress = true;
            checkEpoch = channelEpoch;
            if (state == State.IDLE || state == State.ERROR) {
                state = State.CHECKING;
            }
        }
        notifyStateChanged(checkEpoch, false, false);

        final boolean includePrerelease = channel == UpdateConfig.CHANNEL_BETA;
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
                        foundUpdate = resolved.release;
                        applyDiscoveredUpdateLocked(foundUpdate);
                    } else if (resolved.errorMessage != null) {
                        errorMessage = resolved.errorMessage;
                    } else {
                        cache.clearCachedRelease();
                        shouldCleanDir = clearAvailableUpdateIfNotBusyLocked();
                    }
                }
                if (shouldCleanDir) {
                    UpdateCache.cleanDirectory(env.getUpdatesDir(), null);
                }
            }
        } catch (Throwable t) {
            env.logError("GitHub update check failed", t);
            errorMessage = t.getMessage() != null ? t.getMessage() : "Update check failed";
        } finally {
            List<CheckCallback> callbacksToRun = Collections.emptyList();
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
                notifyStateChanged(checkEpoch, true, false);

                final UpdateReleaseInfo finalUpdate = foundUpdate;
                final String finalError = errorMessage;
                final boolean finalRateLimited = rateLimited;
                for (CheckCallback cb : callbacksToRun) {
                    deliverCallback(cb, finalUpdate, finalError, finalRateLimited);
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

    private void applyDiscoveredUpdateLocked(UpdateReleaseInfo release) {
        cache.saveCachedRelease(release);

        if (state == State.DOWNLOADING || state == State.VERIFYING) {
            if (currentUpdate != null && currentUpdate.versionCode == release.versionCode) {
                currentUpdate = release;
                return;
            }
        }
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
        final UpdateReleaseInfo release;
        final long downloadEpoch;
        boolean clearedStale = false;
        synchronized (stateLock) {
            if (currentUpdate == null) {
                return;
            }
            if (state == State.DOWNLOADING || state == State.VERIFYING) {
                return;
            }
            release = currentUpdate;
            downloadEpoch = channelEpoch;
            long installed = env.getInstalledVersionCode();
            if (!ReleaseParser.isNewerVersion(release.versionCode, installed)) {
                clearedStale = clearAvailableUpdateIfNotBusyLocked();
                if (clearedStale) {
                    cache.clearCachedRelease();
                }
            } else {
                downloadCancelled.set(false);
                lastError = null;
                downloadProgress = 0.0f;
                downloadedBytes = 0L;
                totalBytes = release.assetSize;
                state = State.DOWNLOADING;
            }
        }
        if (clearedStale) {
            UpdateCache.cleanDirectory(env.getUpdatesDir(), null);
            notifyStateChanged(downloadEpoch, true, false);
            return;
        }
        notifyStateChanged(downloadEpoch, true, true);

        downloadExecutor.execute(() -> performDownloadAndVerify(release, downloadEpoch));
    }

    private void performDownloadAndVerify(UpdateReleaseInfo release, long downloadEpoch) {
        File finalApk = env.getApkFile(release);
        File tempPart = env.getTempPartFile(release);

        try {
            if (finalApk != null && finalApk.isFile()) {
                if (!setStateIfEpochMatches(downloadEpoch, State.VERIFYING, 1.0f, finalApk.length(), finalApk.length(), null)) {
                    return;
                }
                notifyStateChanged(downloadEpoch, true, true);
                ApkVerifier.VerificationResult existingCheck = env.verifyApk(finalApk, release);
                if (existingCheck.verified) {
                    synchronized (stateLock) {
                        if (isCheckEpochStale(downloadEpoch, channelEpoch)) {
                            return;
                        }
                        downloadedApkFile = finalApk;
                        downloadProgress = 1.0f;
                        downloadedBytes = finalApk.length();
                        totalBytes = finalApk.length();
                        lastError = null;
                        state = State.READY_TO_INSTALL;
                    }
                    UpdateCache.cleanDirectory(env.getUpdatesDir(), finalApk);
                    notifyStateChanged(downloadEpoch, true, true);
                    return;
                } else {
                    deleteQuietly(finalApk);
                    if (!setStateIfEpochMatches(downloadEpoch, State.DOWNLOADING, 0.0f, 0L, release.assetSize, null)) {
                        return;
                    }
                    notifyStateChanged(downloadEpoch, true, true);
                }
            }

            try {
                fetcher.downloadApkToFile(
                        release.downloadUrl,
                        tempPart,
                        release.assetSize,
                        (downloaded, total) -> {
                            float progress = total > 0L ? Math.min(1.0f, Math.max(0.0f, downloaded / (float) total)) : 0.0f;
                            synchronized (stateLock) {
                                if (isCheckEpochStale(downloadEpoch, channelEpoch) || state != State.DOWNLOADING) {
                                    return;
                                }
                                downloadProgress = progress;
                                downloadedBytes = downloaded;
                                totalBytes = total > 0L ? total : release.assetSize;
                            }
                            notifyStateChanged(downloadEpoch, false, true);
                        },
                        activeDownloadCall,
                        downloadCancelled
                );
            } catch (IOException e) {
                deleteQuietly(tempPart);
                if (isCheckEpochStale(downloadEpoch, channelEpoch)) {
                    return;
                }
                if (downloadCancelled.get()) {
                    if (setStateIfEpochMatches(downloadEpoch, State.AVAILABLE, 0.0f, 0L, release.assetSize, null)) {
                        notifyStateChanged(downloadEpoch, true, true);
                    }
                    return;
                }
                String err = env.formatDownloadFailedMessage(e.getMessage() != null ? e.getMessage() : "I/O error");
                if (setStateIfEpochMatches(downloadEpoch, State.ERROR, 0.0f, 0L, release.assetSize, err)) {
                    notifyStateChanged(downloadEpoch, true, true);
                }
                return;
            }

            if (isCheckEpochStale(downloadEpoch, channelEpoch)) {
                deleteQuietly(tempPart);
                return;
            }

            if (downloadCancelled.get()) {
                deleteQuietly(tempPart);
                if (setStateIfEpochMatches(downloadEpoch, State.AVAILABLE, 0.0f, 0L, release.assetSize, null)) {
                    notifyStateChanged(downloadEpoch, true, true);
                }
                return;
            }

            if (!setStateIfEpochMatches(downloadEpoch, State.VERIFYING, 1.0f, tempPart.length(), tempPart.length(), null)) {
                deleteQuietly(tempPart);
                return;
            }
            notifyStateChanged(downloadEpoch, true, true);

            ApkVerifier.VerificationResult verification = env.verifyApk(tempPart, release);
            if (isCheckEpochStale(downloadEpoch, channelEpoch)) {
                deleteQuietly(tempPart);
                return;
            }
            if (!verification.verified) {
                deleteQuietly(tempPart);
                deleteQuietly(finalApk);
                String err = formatVerificationFailure(verification);
                if (setStateIfEpochMatches(downloadEpoch, State.ERROR, 0.0f, 0L, release.assetSize, err)) {
                    notifyStateChanged(downloadEpoch, true, true);
                }
                return;
            }

            try {
                moveFileAtomically(tempPart, finalApk);
            } catch (IOException e) {
                deleteQuietly(tempPart);
                deleteQuietly(finalApk);
                String err = env.formatDownloadFailedMessage(e.getMessage());
                if (setStateIfEpochMatches(downloadEpoch, State.ERROR, 0.0f, 0L, release.assetSize, err)) {
                    notifyStateChanged(downloadEpoch, true, true);
                }
                return;
            }

            synchronized (stateLock) {
                if (isCheckEpochStale(downloadEpoch, channelEpoch)) {
                    deleteQuietly(finalApk);
                    return;
                }
                downloadedApkFile = finalApk;
                downloadProgress = 1.0f;
                downloadedBytes = finalApk.length();
                totalBytes = finalApk.length();
                lastError = null;
                state = State.READY_TO_INSTALL;
            }
            UpdateCache.cleanDirectory(env.getUpdatesDir(), finalApk);
            notifyStateChanged(downloadEpoch, true, true);
        } catch (Throwable t) {
            env.logError("GitHub update download/verify failed", t);
            deleteQuietly(tempPart);
            if (isCheckEpochStale(downloadEpoch, channelEpoch)) {
                return;
            }
            String err = env.formatDownloadFailedMessage(
                    t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName()
            );
            if (setStateIfEpochMatches(downloadEpoch, State.ERROR, 0.0f, 0L, release.assetSize, err)) {
                notifyStateChanged(downloadEpoch, true, true);
            }
        }
    }

    public void cancelDownload() {
        downloadCancelled.set(true);
        Call call = activeDownloadCall.getAndSet(null);
        if (call != null) {
            call.cancel();
        }
        final long epochSnapshot;
        synchronized (stateLock) {
            epochSnapshot = channelEpoch;
            if (state == State.DOWNLOADING) {
                state = currentUpdate != null ? State.AVAILABLE : State.IDLE;
                downloadProgress = 0.0f;
                downloadedBytes = 0L;
            }
        }
        notifyStateChanged(epochSnapshot, true, true);
    }

    public void installUpdate(Activity activity) {
        if (activity == null || activity.isFinishing()) {
            return;
        }
        final UpdateReleaseInfo release;
        final File apkFile;
        final long installEpoch;
        synchronized (stateLock) {
            release = currentUpdate;
            apkFile = downloadedApkFile;
            if (release == null || apkFile == null || !apkFile.isFile() || state == State.VERIFYING || state == State.DOWNLOADING) {
                return;
            }
            installEpoch = channelEpoch;
            state = State.VERIFYING;
            downloadProgress = 1.0f;
            downloadedBytes = apkFile.length();
            totalBytes = apkFile.length();
            lastError = null;
        }
        notifyStateChanged(installEpoch, true, true);

        downloadExecutor.execute(() -> {
            try {
                ApkVerifier.VerificationResult verification = env.verifyApk(apkFile, release);
                if (!verification.verified) {
                    deleteQuietly(apkFile);
                    String err = formatVerificationFailure(verification);
                    synchronized (stateLock) {
                        if (isCheckEpochStale(installEpoch, channelEpoch)) {
                            return;
                        }
                        downloadedApkFile = null;
                        state = State.ERROR;
                        downloadProgress = 0.0f;
                        downloadedBytes = 0L;
                        totalBytes = release.assetSize;
                        lastError = err;
                    }
                    notifyStateChanged(installEpoch, true, true);
                    env.runOnUiThread(() -> {
                        if (!isCheckEpochStale(installEpoch, channelEpoch) && !activity.isFinishing()) {
                            env.showErrorAlert(activity, err);
                        }
                    });
                    return;
                }

                synchronized (stateLock) {
                    if (isCheckEpochStale(installEpoch, channelEpoch)) {
                        return;
                    }
                    state = State.READY_TO_INSTALL;
                    lastError = null;
                }
                notifyStateChanged(installEpoch, true, true);

                env.runOnUiThread(() -> {
                    if (!isCheckEpochStale(installEpoch, channelEpoch) && !activity.isFinishing()) {
                        env.launchInstaller(activity, apkFile);
                    }
                });
            } catch (Throwable t) {
                env.logError("GitHub update pre-install verify failed", t);
                String err = env.formatVerifyFailedMessage(
                        t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName()
                );
                if (!setStateIfEpochMatches(installEpoch, State.ERROR, 0.0f, 0L, release.assetSize, err)) {
                    return;
                }
                notifyStateChanged(installEpoch, true, true);
                env.runOnUiThread(() -> {
                    if (!isCheckEpochStale(installEpoch, channelEpoch) && !activity.isFinishing()) {
                        env.showErrorAlert(activity, err);
                    }
                });
            }
        });
    }

    public void cleanAppUpdate() {
        downloadCancelled.set(true);
        Call call = activeDownloadCall.getAndSet(null);
        if (call != null) {
            call.cancel();
        }
        final List<CheckCallback> staleCallbacks;
        final long newEpoch;
        synchronized (stateLock) {
            newEpoch = ++channelEpoch;
            checkInProgress = false;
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
        env.clearLegacyPendingUpdate();
        UpdateCache.cleanDirectory(env.getUpdatesDir(), null);
        notifyStateChanged(newEpoch, true, true);
        for (CheckCallback cb : staleCallbacks) {
            deliverCallback(cb, null, null, false);
        }
    }

    private String formatVerificationFailure(ApkVerifier.VerificationResult verification) {
        String reason = verification.detail != null ? verification.detail : verification.reason.name();
        return env.formatVerifyFailedMessage(reason);
    }

    private boolean setStateIfEpochMatches(long expectedEpoch, State newState, float progress, long downloaded, long total, String error) {
        synchronized (stateLock) {
            if (isCheckEpochStale(expectedEpoch, channelEpoch)) {
                return false;
            }
            state = newState;
            downloadProgress = progress;
            downloadedBytes = downloaded;
            totalBytes = total;
            lastError = error;
            return true;
        }
    }

    private void notifyStateChanged(long expectedEpoch, boolean postAvailableEvent, boolean postLoadingEvent) {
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
            snapshotState = state;
            snapshotRelease = currentUpdate;
            snapshotProgress = downloadProgress;
            snapshotDownloaded = downloadedBytes;
            snapshotTotal = totalBytes;
            snapshotError = lastError;
        }

        env.runOnUiThread(() -> {
            if (isCheckEpochStale(expectedEpoch, channelEpoch)) {
                return;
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

    private void deliverCallback(CheckCallback callback, UpdateReleaseInfo release, String error, boolean rateLimited) {
        if (callback == null) {
            return;
        }
        env.runOnUiThread(() -> callback.onComplete(release, error, rateLimited));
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
