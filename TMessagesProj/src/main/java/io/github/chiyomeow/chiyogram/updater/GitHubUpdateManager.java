package io.github.chiyomeow.chiyogram.updater;

import static org.telegram.messenger.LocaleController.getString;

import android.app.Activity;
import android.content.Context;
import android.os.Build;
import android.text.TextUtils;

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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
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

    private final GitHubReleaseClient client = new GitHubReleaseClient();
    private final UpdateCache cache = new UpdateCache();
    private final ExecutorService checkExecutor = Executors.newSingleThreadExecutor(r -> new Thread(r, "ChiyoUpdateCheck"));
    private final ExecutorService downloadExecutor = Executors.newSingleThreadExecutor(r -> new Thread(r, "ChiyoUpdateDownload"));
    private final CopyOnWriteArrayList<UpdateStateListener> listeners = new CopyOnWriteArrayList<>();

    private final Object stateLock = new Object();
    private final AtomicBoolean checkInProgress = new AtomicBoolean(false);
    private final AtomicLong channelEpoch = new AtomicLong(0L);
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
        UpdateConfig.register();
        UpdateCache.register();
        clearLegacyPendingUpdate();
        restoreCachedUpdateState();
    }

    private void clearLegacyPendingUpdate() {
        try {
            if (SharedConfig.pendingAppUpdate != null) {
                SharedConfig.pendingAppUpdate = null;
                SharedConfig.saveConfig();
            }
        } catch (Throwable ignored) {
        }
    }

    private void restoreCachedUpdateState() {
        try {
            Context context = ApplicationLoader.applicationContext;
            if (context == null) {
                return;
            }
            UpdateReleaseInfo cached = cache.getCachedRelease();
            if (cached == null) {
                return;
            }
            long installedVersionCode = ApkVerifier.getInstalledVersionCode(context);
            if (!ReleaseParser.isNewerVersion(cached.versionCode, installedVersionCode)) {
                cache.clearCachedRelease();
                UpdateInstaller.cleanUpdateDirectory(context, null);
                return;
            }
            if (!UpdateConfig.isReleaseAllowedForCurrentChannel(cached)) {
                cache.clearCachedRelease();
                UpdateInstaller.cleanUpdateDirectory(context, null);
                return;
            }
            currentUpdate = cached;
            File cachedApk = UpdateInstaller.getApkFile(context, cached);
            if (cachedApk.isFile() && cachedApk.length() > 0L) {
                downloadedApkFile = cachedApk;
                downloadProgress = 1.0f;
                downloadedBytes = cachedApk.length();
                totalBytes = cached.assetSize > 0L ? cached.assetSize : cachedApk.length();
                state = State.READY_TO_INSTALL;
            } else {
                state = State.AVAILABLE;
            }
        } catch (Throwable e) {
            FileLog.e("Failed to restore cached update state", e);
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
        long installed = ApkVerifier.getInstalledVersionCode(ApplicationLoader.applicationContext);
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
        cache.dismissPopupFor(currentUpdate);
    }

    public void onChannelChanged() {
        channelEpoch.incrementAndGet();
        cancelDownload();
        List<CheckCallback> staleCallbacks;
        synchronized (stateLock) {
            checkInProgress.set(false);
            staleCallbacks = new ArrayList<>(pendingCallbacks);
            pendingCallbacks.clear();
            currentUpdate = null;
            downloadedApkFile = null;
            downloadProgress = 0.0f;
            downloadedBytes = 0L;
            totalBytes = 0L;
            lastError = null;
            state = State.IDLE;
        }
        cache.clearOnChannelChanged();
        notifyStateChanged(true, false);
        for (CheckCallback cb : staleCallbacks) {
            deliverCallback(cb, null, null, false);
        }
    }

    public void checkForUpdate(boolean manual, CheckCallback callback) {
        clearLegacyPendingUpdate();

        int channel = UpdateConfig.getChannel();
        if (!manual && channel == UpdateConfig.CHANNEL_OFF) {
            deliverCallback(callback, null, null, false);
            return;
        }

        if (!ApplicationLoader.isNetworkOnline()) {
            deliverCallback(callback, manual ? null : currentUpdate, manual ? getString(R.string.WaitingForNetwork) : null, false);
            return;
        }

        long now = System.currentTimeMillis();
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
            if (!checkInProgress.compareAndSet(false, true)) {
                return;
            }
            checkEpoch = channelEpoch.get();
            if (state == State.IDLE || state == State.ERROR) {
                state = State.CHECKING;
            }
        }
        notifyStateChanged(false, false);

        final boolean includePrerelease = channel == UpdateConfig.CHANNEL_BETA;
        checkExecutor.execute(() -> performCheckInternal(includePrerelease, checkEpoch));
    }

    private void performCheckInternal(boolean includePrerelease, long checkEpoch) {
        UpdateReleaseInfo foundUpdate = null;
        String errorMessage = null;
        boolean rateLimited = false;

        try {
            Context context = ApplicationLoader.applicationContext;
            long installedVersionCode = ApkVerifier.getInstalledVersionCode(context);

            String savedEtag = cache.getEtag(includePrerelease);
            GitHubReleaseClient.ApiResponse response = client.fetchReleasesJson(includePrerelease, savedEtag);

            String rawApiJson = null;
            if (response.notModified) {
                rawApiJson = cache.getCachedApiJson(includePrerelease);
                if (TextUtils.isEmpty(rawApiJson)) {
                    response = client.fetchReleasesJson(includePrerelease, null);
                }
            }

            if (isCheckEpochStale(checkEpoch, channelEpoch.get())) {
                return;
            }

            if (response.rateLimited) {
                rateLimited = true;
                errorMessage = getString(R.string.ChiyoUpdateRateLimited);
                cache.setRateLimitUntil(response.rateLimitResetEpochMs);
            } else if (response.notFound) {
                cache.recordNotFound(System.currentTimeMillis());
                clearAvailableUpdateIfNotBusy();
            } else if (!response.isSuccess()) {
                errorMessage = response.errorMessage != null ? response.errorMessage : "Request failed";
            } else {
                if (!response.notModified && !TextUtils.isEmpty(response.body)) {
                    rawApiJson = response.body;
                    cache.recordFreshApiResponse(includePrerelease, rawApiJson, response.etag, System.currentTimeMillis());
                } else {
                    cache.recordNotModifiedCheck(System.currentTimeMillis());
                }

                ResolveBestResult resolved = resolveBestNewerRelease(rawApiJson, includePrerelease, installedVersionCode);
                if (isCheckEpochStale(checkEpoch, channelEpoch.get())) {
                    return;
                }
                if (resolved.release != null) {
                    foundUpdate = resolved.release;
                    applyDiscoveredUpdate(context, foundUpdate);
                } else if (resolved.errorMessage != null) {
                    errorMessage = resolved.errorMessage;
                } else {
                    cache.clearCachedRelease();
                    clearAvailableUpdateIfNotBusy();
                }
            }
        } catch (Throwable t) {
            FileLog.e("GitHub update check failed", t);
            errorMessage = t.getMessage() != null ? t.getMessage() : "Update check failed";
        } finally {
            List<CheckCallback> callbacksToRun = Collections.emptyList();
            boolean stale;
            synchronized (stateLock) {
                stale = isCheckEpochStale(checkEpoch, channelEpoch.get());
                if (!stale) {
                    checkInProgress.set(false);
                    if (state == State.CHECKING) {
                        state = hasAvailableUpdate() ? State.AVAILABLE : State.IDLE;
                    }
                    callbacksToRun = new ArrayList<>(pendingCallbacks);
                    pendingCallbacks.clear();
                }
            }
            if (!stale) {
                notifyStateChanged(true, false);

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
            long installedVersionCode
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
                    metadataJson = client.fetchSmallTextAsset(candidate.metadataAsset.downloadUrl);
                } catch (IOException e) {
                    FileLog.e("Failed to fetch update metadata asset", e);
                }
            }

            String sha256SumsText = null;
            if (candidate.sha256SumsAsset != null) {
                try {
                    sha256SumsText = client.fetchSmallTextAsset(candidate.sha256SumsAsset.downloadUrl);
                } catch (IOException e) {
                    FileLog.e("Failed to fetch SHA256SUMS asset", e);
                }
            }

            ReleaseParser.ResolutionResult result = ReleaseParser.resolveCandidate(
                    candidate,
                    metadataJson,
                    sha256SumsText,
                    BuildConfig.APPLICATION_ID,
                    Build.SUPPORTED_ABIS
            );
            if (result.isSuccess()) {
                UpdateReleaseInfo info = result.releaseInfo;
                if (ReleaseParser.isNewerVersion(info.versionCode, installedVersionCode)) {
                    if (bestNewer == null || info.versionCode > bestNewer.versionCode) {
                        bestNewer = info;
                    }
                }
            } else {
                FileLog.w("GitHubUpdateManager: failed to resolve " + candidate.tagName + ": " + result.errorCode);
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
            return getString(R.string.ChiyoUpdateNoMatchingAbi);
        }
        if ("MISSING_SHA256".equals(errorCode) || "CHECKSUM_SOURCE_MISMATCH".equals(errorCode)) {
            return getString(R.string.ChiyoUpdateMissingChecksum);
        }
        if (!TextUtils.isEmpty(errorCode)) {
            return LocaleController.formatString(R.string.ChiyoUpdateVerifyFailed, errorCode);
        }
        return null;
    }

    private void applyDiscoveredUpdate(Context context, UpdateReleaseInfo release) {
        cache.saveCachedRelease(release);

        synchronized (stateLock) {
            if (state == State.DOWNLOADING || state == State.VERIFYING) {
                if (currentUpdate != null && currentUpdate.versionCode == release.versionCode) {
                    currentUpdate = release;
                    return;
                }
            }
            currentUpdate = release;
            lastError = null;
            File existingApk = UpdateInstaller.getApkFile(context, release);
            if (existingApk.isFile() && existingApk.length() > 0L) {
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
    }

    private void clearAvailableUpdateIfNotBusy() {
        synchronized (stateLock) {
            if (state == State.DOWNLOADING || state == State.VERIFYING) {
                return;
            }
            currentUpdate = null;
            downloadedApkFile = null;
            downloadProgress = 0.0f;
            downloadedBytes = 0L;
            totalBytes = 0L;
            lastError = null;
            state = State.IDLE;
        }
        UpdateInstaller.cleanUpdateDirectory(ApplicationLoader.applicationContext, null);
    }

    public void startDownload() {
        final UpdateReleaseInfo release;
        synchronized (stateLock) {
            if (currentUpdate == null) {
                return;
            }
            if (state == State.DOWNLOADING || state == State.VERIFYING) {
                return;
            }
            release = currentUpdate;
            long installed = ApkVerifier.getInstalledVersionCode(ApplicationLoader.applicationContext);
            if (!ReleaseParser.isNewerVersion(release.versionCode, installed)) {
                clearAvailableUpdateIfNotBusy();
                notifyStateChanged(true, false);
                return;
            }
            downloadCancelled.set(false);
            lastError = null;
            downloadProgress = 0.0f;
            downloadedBytes = 0L;
            totalBytes = release.assetSize;
            state = State.DOWNLOADING;
        }
        notifyStateChanged(true, true);

        downloadExecutor.execute(() -> performDownloadAndVerify(release));
    }

    private void performDownloadAndVerify(UpdateReleaseInfo release) {
        Context context = ApplicationLoader.applicationContext;
        File finalApk = UpdateInstaller.getApkFile(context, release);
        File tempPart = UpdateInstaller.getTempPartFile(context, release);

        try {
            if (finalApk.isFile()) {
                setState(State.VERIFYING, 1.0f, finalApk.length(), finalApk.length(), null);
                notifyStateChanged(true, true);
                ApkVerifier.VerificationResult existingCheck = ApkVerifier.verifyDownloadedApk(context, finalApk, release);
                if (existingCheck.verified) {
                    synchronized (stateLock) {
                        downloadedApkFile = finalApk;
                        downloadProgress = 1.0f;
                        downloadedBytes = finalApk.length();
                        totalBytes = finalApk.length();
                        lastError = null;
                        state = State.READY_TO_INSTALL;
                    }
                    UpdateInstaller.cleanUpdateDirectory(context, finalApk);
                    notifyStateChanged(true, true);
                    return;
                } else {
                    //noinspection ResultOfMethodCallIgnored
                    finalApk.delete();
                    setState(State.DOWNLOADING, 0.0f, 0L, release.assetSize, null);
                    notifyStateChanged(true, true);
                }
            }

            try {
                client.downloadApkToFile(
                        release.downloadUrl,
                        tempPart,
                        release.assetSize,
                        (downloaded, total) -> {
                            float progress = total > 0L ? Math.min(1.0f, Math.max(0.0f, downloaded / (float) total)) : 0.0f;
                            synchronized (stateLock) {
                                if (state != State.DOWNLOADING) {
                                    return;
                                }
                                downloadProgress = progress;
                                downloadedBytes = downloaded;
                                totalBytes = total > 0L ? total : release.assetSize;
                            }
                            notifyStateChanged(false, true);
                        },
                        activeDownloadCall,
                        downloadCancelled
                );
            } catch (IOException e) {
                deleteQuietly(tempPart);
                if (downloadCancelled.get()) {
                    setState(State.AVAILABLE, 0.0f, 0L, release.assetSize, null);
                    notifyStateChanged(true, true);
                    return;
                }
                String err = LocaleController.formatString(
                        R.string.ChiyoUpdateDownloadFailed,
                        e.getMessage() != null ? e.getMessage() : "I/O error"
                );
                setState(State.ERROR, 0.0f, 0L, release.assetSize, err);
                notifyStateChanged(true, true);
                return;
            }

            if (downloadCancelled.get()) {
                deleteQuietly(tempPart);
                setState(State.AVAILABLE, 0.0f, 0L, release.assetSize, null);
                notifyStateChanged(true, true);
                return;
            }

            setState(State.VERIFYING, 1.0f, tempPart.length(), tempPart.length(), null);
            notifyStateChanged(true, true);

            ApkVerifier.VerificationResult verification = ApkVerifier.verifyDownloadedApk(context, tempPart, release);
            if (!verification.verified) {
                deleteQuietly(tempPart);
                deleteQuietly(finalApk);
                String err = formatVerificationFailure(verification);
                setState(State.ERROR, 0.0f, 0L, release.assetSize, err);
                notifyStateChanged(true, true);
                return;
            }

            try {
                moveFileAtomically(tempPart, finalApk);
                UpdateInstaller.cleanUpdateDirectory(context, finalApk);
            } catch (IOException e) {
                deleteQuietly(tempPart);
                deleteQuietly(finalApk);
                String err = LocaleController.formatString(R.string.ChiyoUpdateDownloadFailed, e.getMessage());
                setState(State.ERROR, 0.0f, 0L, release.assetSize, err);
                notifyStateChanged(true, true);
                return;
            }

            synchronized (stateLock) {
                downloadedApkFile = finalApk;
                downloadProgress = 1.0f;
                downloadedBytes = finalApk.length();
                totalBytes = finalApk.length();
                lastError = null;
                state = State.READY_TO_INSTALL;
            }
            notifyStateChanged(true, true);
        } catch (Throwable t) {
            FileLog.e("GitHub update download/verify failed", t);
            deleteQuietly(tempPart);
            String err = LocaleController.formatString(
                    R.string.ChiyoUpdateDownloadFailed,
                    t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName()
            );
            setState(State.ERROR, 0.0f, 0L, release.assetSize, err);
            notifyStateChanged(true, true);
        }
    }

    public void cancelDownload() {
        downloadCancelled.set(true);
        Call call = activeDownloadCall.getAndSet(null);
        if (call != null) {
            call.cancel();
        }
        synchronized (stateLock) {
            if (state == State.DOWNLOADING) {
                state = currentUpdate != null ? State.AVAILABLE : State.IDLE;
                downloadProgress = 0.0f;
                downloadedBytes = 0L;
            }
        }
        notifyStateChanged(true, true);
    }

    public void installUpdate(Activity activity) {
        if (activity == null || activity.isFinishing()) {
            return;
        }
        final UpdateReleaseInfo release;
        final File apkFile;
        synchronized (stateLock) {
            release = currentUpdate;
            apkFile = downloadedApkFile;
            if (release == null || apkFile == null || !apkFile.isFile() || state == State.VERIFYING || state == State.DOWNLOADING) {
                return;
            }
            state = State.VERIFYING;
            downloadProgress = 1.0f;
            downloadedBytes = apkFile.length();
            totalBytes = apkFile.length();
            lastError = null;
        }
        notifyStateChanged(true, true);

        downloadExecutor.execute(() -> {
            try {
                ApkVerifier.VerificationResult verification =
                        ApkVerifier.verifyDownloadedApk(ApplicationLoader.applicationContext, apkFile, release);
                if (!verification.verified) {
                    deleteQuietly(apkFile);
                    synchronized (stateLock) {
                        downloadedApkFile = null;
                    }
                    String err = formatVerificationFailure(verification);
                    setState(State.ERROR, 0.0f, 0L, release.assetSize, err);
                    notifyStateChanged(true, true);
                    AndroidUtilities.runOnUIThread(() -> {
                        if (!activity.isFinishing()) {
                            AlertsCreator.createSimpleAlert(activity, err).show();
                        }
                    });
                    return;
                }

                synchronized (stateLock) {
                    state = State.READY_TO_INSTALL;
                    lastError = null;
                }
                notifyStateChanged(true, true);

                AndroidUtilities.runOnUIThread(() -> UpdateInstaller.launchPackageInstaller(activity, apkFile));
            } catch (Throwable t) {
                FileLog.e("GitHub update pre-install verify failed", t);
                String err = LocaleController.formatString(
                        R.string.ChiyoUpdateVerifyFailed,
                        t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName()
                );
                setState(State.ERROR, 0.0f, 0L, release.assetSize, err);
                notifyStateChanged(true, true);
                AndroidUtilities.runOnUIThread(() -> {
                    if (!activity.isFinishing()) {
                        AlertsCreator.createSimpleAlert(activity, err).show();
                    }
                });
            }
        });
    }

    public void cleanAppUpdate() {
        channelEpoch.incrementAndGet();
        cancelDownload();
        clearLegacyPendingUpdate();
        List<CheckCallback> staleCallbacks;
        synchronized (stateLock) {
            checkInProgress.set(false);
            staleCallbacks = new ArrayList<>(pendingCallbacks);
            pendingCallbacks.clear();
            currentUpdate = null;
            downloadedApkFile = null;
            downloadProgress = 0.0f;
            downloadedBytes = 0L;
            totalBytes = 0L;
            lastError = null;
            state = State.IDLE;
        }
        cache.clearAll(UpdateInstaller.getUpdatesDir(ApplicationLoader.applicationContext));
        notifyStateChanged(true, true);
        for (CheckCallback cb : staleCallbacks) {
            deliverCallback(cb, null, null, false);
        }
    }

    private String formatVerificationFailure(ApkVerifier.VerificationResult verification) {
        String reason = verification.detail != null ? verification.detail : verification.reason.name();
        return LocaleController.formatString(R.string.ChiyoUpdateVerifyFailed, reason);
    }

    private void setState(State newState, float progress, long downloaded, long total, String error) {
        synchronized (stateLock) {
            state = newState;
            downloadProgress = progress;
            downloadedBytes = downloaded;
            totalBytes = total;
            lastError = error;
        }
    }

    private void notifyStateChanged(boolean postAvailableEvent, boolean postLoadingEvent) {
        final State snapshotState;
        final UpdateReleaseInfo snapshotRelease;
        final float snapshotProgress;
        final long snapshotDownloaded;
        final long snapshotTotal;
        final String snapshotError;
        synchronized (stateLock) {
            snapshotState = state;
            snapshotRelease = currentUpdate;
            snapshotProgress = downloadProgress;
            snapshotDownloaded = downloadedBytes;
            snapshotTotal = totalBytes;
            snapshotError = lastError;
        }

        AndroidUtilities.runOnUIThread(() -> {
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
                    FileLog.e(e);
                }
            }
            if (postAvailableEvent) {
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.appUpdateAvailable);
            }
            if (postLoadingEvent) {
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.appUpdateLoading);
            }
        });
    }

    private static void deliverCallback(CheckCallback callback, UpdateReleaseInfo release, String error, boolean rateLimited) {
        if (callback == null) {
            return;
        }
        AndroidUtilities.runOnUIThread(() -> callback.onComplete(release, error, rateLimited));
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
}
