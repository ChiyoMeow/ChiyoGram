package io.github.chiyomeow.chiyogram.features.messages.copy;

import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.ImageLocation;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.LaunchActivity;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

import io.github.chiyomeow.chiyogram.features.messages.MessageMediaPathResolver;

/**
 * Coordinates pre-send media caching for copy-send flows with guaranteed single-settlement
 * semantics (exactly one of {@code onReady}, {@code onFailed}, or {@code onCancelled}),
 * deterministic observer cleanup, and identity-keyed multi-message mappings when multiple
 * messages share the same underlying attachment file.
 */
public final class CopyMediaCacheCoordinator {

    public interface MediaCacheCallback {
        void onReady(@Nullable Map<MessageObject, String> resolvedPaths);

        void onFailed();

        void onCancelled();
    }

    /**
     * Reference-counted per-(account, fileName) coordinator tracking active copy-cache waiters and
     * whether a file load was already running externally in {@link FileLoader}. Ensures cancelling
     * or failing one copy session never cancels a download shared by another session or started
     * outside this coordinator.
     */
    public static final class SharedFileLoadRegistry {
        private static final class Entry {
            int waiters;
            boolean externallyStarted;
        }

        private final Map<String, Entry> activeByKey = new HashMap<>();

        private static String key(int account, @NonNull String fileName) {
            return account + ":" + fileName;
        }

        /**
         * Registers a copy-cache session waiter right as downloads are dispatched.
         *
         * @param alreadyLoadingExternally {@code true} if {@link FileLoader#isLoadingFile} was
         *                                 already true before this coordinator dispatched a load
         * @return {@code true} if the caller should dispatch {@code fileLoader.loadFile(...)}
         *         (first waiter for this key and not already running externally)
         */
        public synchronized boolean acquire(
                int account,
                @NonNull String fileName,
                boolean alreadyLoadingExternally
        ) {
            String k = key(account, fileName);
            Entry entry = activeByKey.get(k);
            if (entry == null) {
                entry = new Entry();
                entry.waiters = 1;
                entry.externallyStarted = alreadyLoadingExternally;
                activeByKey.put(k, entry);
                return !alreadyLoadingExternally;
            }
            entry.waiters++;
            return false;
        }

        /**
         * Releases one waiter for {@code (account, fileName)}.
         *
         * @param cancelIfSoleOwner {@code true} when the session is aborting/cancelling;
         *                          {@code false} when the file completed, reconciled, or failed
         * @return {@code true} ONLY when {@code cancelIfSoleOwner} is true, this was the final
         *         waiter, and the load was exclusively initiated by this coordinator
         */
        public synchronized boolean release(
                int account,
                @NonNull String fileName,
                boolean cancelIfSoleOwner
        ) {
            String k = key(account, fileName);
            Entry entry = activeByKey.get(k);
            if (entry == null) {
                return false;
            }
            entry.waiters--;
            boolean shouldCancel = false;
            if (entry.waiters <= 0) {
                activeByKey.remove(k);
                shouldCancel = cancelIfSoleOwner && !entry.externallyStarted;
            }
            return shouldCancel;
        }

        public synchronized int getActiveWaiterCount(int account, @NonNull String fileName) {
            Entry entry = activeByKey.get(key(account, fileName));
            return entry != null ? entry.waiters : 0;
        }
    }

    private static final SharedFileLoadRegistry SHARED_FILE_LOADS = new SharedFileLoadRegistry();

    private static final class PendingLoad {
        final String fileName;
        final Runnable startAction;

        PendingLoad(@NonNull String fileName, @NonNull Runnable startAction) {
            this.fileName = fileName;
            this.startAction = startAction;
        }
    }

    /**
     * Pure-Java single-settlement caching state machine testable off-device without Android
     * {@link NotificationCenter} or dialogs.
     *
     * <p>Separates waiting files ({@code pendingByFileName}), files whose load this session
     * actually started ({@code startedFiles}), and files with exclusive cancellation ownership
     * ({@code exclusivelyOwnedFiles}) so pre-check failures or shared downloads never cancel
     * unrelated loads in {@link FileLoader}.
     */
    public static final class CacheSession<T> {
        public interface Listener<T> {
            void onReady(@NonNull Map<T, String> resolvedPaths);

            void onFailed();

            void onCancelled();
        }

        private final Map<T, String> resolvedPaths = new IdentityHashMap<>();
        private final Map<String, List<T>> pendingByFileName = new HashMap<>();
        private final Map<String, Float> progressByFileName = new HashMap<>();
        private final Map<String, Object> boundOperationByFileName = new HashMap<>();
        private final Set<String> startedFiles = new LinkedHashSet<>();
        private final Set<String> exclusivelyOwnedFiles = new LinkedHashSet<>();
        private final AtomicBoolean settled = new AtomicBoolean(false);
        private final Consumer<String> fileCanceller;
        @Nullable
        private final Consumer<String> fileCompletedReleaser;
        private final Runnable cleanup;
        @Nullable
        private final BiConsumer<Integer, Integer> progressReporter;
        private final Listener<T> listener;

        private int totalFiles = 0;
        private int completedFiles = 0;

        public CacheSession(
                @NonNull Consumer<String> fileCanceller,
                @NonNull Runnable cleanup,
                @Nullable BiConsumer<Integer, Integer> progressReporter,
                @NonNull Listener<T> listener
        ) {
            this(fileCanceller, null, cleanup, progressReporter, listener);
        }

        public CacheSession(
                @NonNull Consumer<String> fileCanceller,
                @Nullable Consumer<String> fileCompletedReleaser,
                @NonNull Runnable cleanup,
                @Nullable BiConsumer<Integer, Integer> progressReporter,
                @NonNull Listener<T> listener
        ) {
            this.fileCanceller = Objects.requireNonNull(fileCanceller, "fileCanceller");
            this.fileCompletedReleaser = fileCompletedReleaser;
            this.cleanup = Objects.requireNonNull(cleanup, "cleanup");
            this.progressReporter = progressReporter;
            this.listener = Objects.requireNonNull(listener, "listener");
        }

        public void recordResolved(@NonNull T message, @NonNull String path) {
            resolvedPaths.put(message, path);
        }

        /**
         * Registers a message waiting on {@code fileName}. Does NOT imply that a load has been
         * dispatched or that this session owns cancellation for {@code fileName}.
         *
         * @return {@code true} if this is the first message waiting on {@code fileName} (caller
         *         should schedule a single load for {@code fileName})
         */
        public boolean enqueuePending(@NonNull String fileName, @NonNull T message) {
            List<T> bucket = pendingByFileName.get(fileName);
            boolean firstForFile = false;
            if (bucket == null) {
                bucket = new ArrayList<>();
                pendingByFileName.put(fileName, bucket);
                progressByFileName.put(fileName, 0f);
                totalFiles++;
                firstForFile = true;
            }
            bucket.add(message);
            return firstForFile;
        }

        /**
         * Records that this session has transitioned {@code fileName} from pre-check into active
         * load waiting with exclusive cancellation eligibility (delegated to {@code fileCanceller}
         * or a backing {@link SharedFileLoadRegistry}).
         */
        public void markFileLoadStarted(@NonNull String fileName) {
            markFileLoadStarted(fileName, true);
        }

        /**
         * Records that this session has actively started waiting on {@code fileName}.
         *
         * @param ownsExclusiveCancel {@code true} if aborting this session may pass
         *                            {@code fileName} to {@code fileCanceller}; {@code false} if
         *                            the load is shared/external and must only detach this session
         */
        public void markFileLoadStarted(@NonNull String fileName, boolean ownsExclusiveCancel) {
            if (settled.get() || !pendingByFileName.containsKey(fileName)) {
                return;
            }
            startedFiles.add(fileName);
            if (ownsExclusiveCancel) {
                exclusivelyOwnedFiles.add(fileName);
            } else {
                exclusivelyOwnedFiles.remove(fileName);
            }
        }

        /**
         * Binds {@code fileName} to an exact underlying download {@code operationToken} so late
         * failure/completion callbacks from a cancelled prior operation (or unattributed
         * filename-only notifications) cannot settle this session.
         */
        public void bindFileOperation(@NonNull String fileName, @NonNull Object operationToken) {
            Objects.requireNonNull(fileName, "fileName");
            Objects.requireNonNull(operationToken, "operationToken");
            if (settled.get() || !pendingByFileName.containsKey(fileName)) {
                return;
            }
            boundOperationByFileName.put(fileName, operationToken);
        }

        public boolean isPendingEmpty() {
            return pendingByFileName.isEmpty();
        }

        public int getTotalFiles() {
            return totalFiles;
        }

        public boolean isSettled() {
            return settled.get();
        }

        public void onProgress(@NonNull String fileName, long loaded, long total) {
            if (settled.get() || total <= 0L || !pendingByFileName.containsKey(fileName)) {
                return;
            }
            progressByFileName.put(fileName, Math.max(0f, Math.min(1f, (float) loaded / (float) total)));
            reportProgress();
        }

        public void onFileLoaded(
                @NonNull String fileName,
                @Nullable String loadedFilePath,
                @NonNull Function<T, String> fallbackResolver
        ) {
            onFileLoaded(fileName, null, loadedFilePath, fallbackResolver);
        }

        public void onFileLoaded(
                @NonNull String fileName,
                @Nullable Object operationToken,
                @Nullable String loadedFilePath,
                @NonNull Function<T, String> fallbackResolver
        ) {
            if (settled.get()) {
                return;
            }
            Object expectedOperation = boundOperationByFileName.get(fileName);
            if (expectedOperation != null && expectedOperation != operationToken) {
                return;
            }
            List<T> bucket = pendingByFileName.remove(fileName);
            if (bucket == null) {
                return;
            }
            boundOperationByFileName.remove(fileName);
            progressByFileName.remove(fileName);
            releaseCompletedFile(fileName);
            boolean resolvedAll = true;
            for (T msg : bucket) {
                String path = (loadedFilePath != null && !loadedFilePath.isEmpty())
                        ? loadedFilePath
                        : fallbackResolver.apply(msg);
                if (path != null && !path.isEmpty()) {
                    resolvedPaths.put(msg, path);
                } else {
                    resolvedAll = false;
                }
            }
            if (!resolvedAll) {
                failRemainingAndSettle();
                return;
            }
            completedFiles++;
            reportProgress();
            if (pendingByFileName.isEmpty()) {
                settleReady();
            }
        }

        public void onFileFailed(
                @NonNull String fileName,
                @NonNull Function<T, String> fallbackResolver
        ) {
            onFileFailed(fileName, null, fallbackResolver);
        }

        public void onFileFailed(
                @NonNull String fileName,
                @Nullable Object operationToken,
                @NonNull Function<T, String> fallbackResolver
        ) {
            if (settled.get()) {
                return;
            }
            Object expectedOperation = boundOperationByFileName.get(fileName);
            if (expectedOperation != null && expectedOperation != operationToken) {
                return;
            }
            List<T> bucket = pendingByFileName.remove(fileName);
            if (bucket == null) {
                return;
            }
            boundOperationByFileName.remove(fileName);
            progressByFileName.remove(fileName);
            releaseCompletedFile(fileName);
            boolean recoveredAll = true;
            for (T msg : bucket) {
                String fallback = fallbackResolver.apply(msg);
                if (fallback != null && !fallback.isEmpty()) {
                    resolvedPaths.put(msg, fallback);
                } else {
                    recoveredAll = false;
                }
            }
            if (!recoveredAll) {
                failRemainingAndSettle();
                return;
            }
            completedFiles++;
            reportProgress();
            if (pendingByFileName.isEmpty()) {
                settleReady();
            }
        }

        /**
         * Synchronously reconciles any pending files that already finished on disk right after
         * loads were dispatched.
         */
        public void reconcileAlreadyAvailable(@NonNull Function<T, String> directPathResolver) {
            if (settled.get()) {
                return;
            }
            for (String fn : new ArrayList<>(pendingByFileName.keySet())) {
                if (settled.get()) {
                    break;
                }
                List<T> bucket = pendingByFileName.get(fn);
                if (bucket == null) {
                    continue;
                }
                boolean allReady = true;
                Map<T, String> batchPaths = new IdentityHashMap<>();
                for (T msg : bucket) {
                    String path = directPathResolver.apply(msg);
                    if (path == null || path.isEmpty()) {
                        allReady = false;
                        break;
                    }
                    batchPaths.put(msg, path);
                }
                if (allReady) {
                    resolvedPaths.putAll(batchPaths);
                    pendingByFileName.remove(fn);
                    boundOperationByFileName.remove(fn);
                    progressByFileName.remove(fn);
                    releaseCompletedFile(fn);
                    completedFiles++;
                }
            }
            if (!settled.get() && pendingByFileName.isEmpty()) {
                settleReady();
            } else if (!settled.get()) {
                reportProgress();
            }
        }

        public void cancel() {
            if (!settled.compareAndSet(false, true)) {
                return;
            }
            cancelStartedPendingFiles();
            cleanup.run();
            listener.onCancelled();
        }

        public void settleReady() {
            if (!settled.compareAndSet(false, true)) {
                return;
            }
            releaseAllRemainingWithoutCancel();
            cleanup.run();
            listener.onReady(resolvedPaths);
        }

        public void failImmediate() {
            failRemainingAndSettle();
        }

        private void failRemainingAndSettle() {
            if (!settled.compareAndSet(false, true)) {
                return;
            }
            cancelStartedPendingFiles();
            cleanup.run();
            listener.onFailed();
        }

        private void releaseCompletedFile(@NonNull String fileName) {
            exclusivelyOwnedFiles.remove(fileName);
            if (startedFiles.remove(fileName) && fileCompletedReleaser != null) {
                fileCompletedReleaser.accept(fileName);
            }
        }

        private void releaseAllRemainingWithoutCancel() {
            for (String fn : new ArrayList<>(startedFiles)) {
                if (fileCompletedReleaser != null) {
                    fileCompletedReleaser.accept(fn);
                }
            }
            startedFiles.clear();
            exclusivelyOwnedFiles.clear();
            pendingByFileName.clear();
            boundOperationByFileName.clear();
            progressByFileName.clear();
        }

        private void cancelStartedPendingFiles() {
            // ONLY files that this session actually started waiting on can be released/cancelled!
            // Unstarted pre-check entries in pendingByFileName are merely discarded so we NEVER
            // cancel an unrelated download in FileLoader on pre-check failure.
            for (String fn : new ArrayList<>(startedFiles)) {
                if (exclusivelyOwnedFiles.remove(fn)) {
                    fileCanceller.accept(fn);
                } else if (fileCompletedReleaser != null) {
                    fileCompletedReleaser.accept(fn);
                }
            }
            startedFiles.clear();
            exclusivelyOwnedFiles.clear();
            pendingByFileName.clear();
            boundOperationByFileName.clear();
            progressByFileName.clear();
        }

        private void reportProgress() {
            if (progressReporter == null || totalFiles <= 0) {
                return;
            }
            float sum = completedFiles;
            for (Float p : progressByFileName.values()) {
                if (p != null) {
                    sum += p;
                }
            }
            int pct = Math.max(0, Math.min(100, Math.round((sum / totalFiles) * 100f)));
            progressReporter.accept(pct, completedFiles);
        }
    }

    /**
     * Creates a {@link CacheSession} wired to {@code registry} so cancellation is forwarded to
     * {@code underlyingCanceller} ONLY when this session is the last waiter for an exclusively
     * coordinator-initiated download.
     */
    @NonNull
    public static <T> CacheSession<T> createRegistryBackedSession(
            int account,
            @NonNull SharedFileLoadRegistry registry,
            @NonNull Consumer<String> underlyingCanceller,
            @NonNull Runnable cleanup,
            @Nullable BiConsumer<Integer, Integer> progressReporter,
            @NonNull CacheSession.Listener<T> listener
    ) {
        Objects.requireNonNull(registry, "registry");
        Objects.requireNonNull(underlyingCanceller, "underlyingCanceller");
        return new CacheSession<>(
                fn -> {
                    if (registry.release(account, fn, true)) {
                        underlyingCanceller.accept(fn);
                    }
                },
                fn -> registry.release(account, fn, false),
                cleanup,
                progressReporter,
                listener
        );
    }

    private CopyMediaCacheCoordinator() {
    }

    public static void ensureMediaCachedAndRun(
            int account,
            @Nullable ArrayList<MessageObject> messages,
            @NonNull MediaCacheCallback callback
    ) {
        ArrayList<MessageObject> missing = MessageCopyPolicy.findMissingMediaForCopy(account, messages);
        if (missing.isEmpty()) {
            callback.onReady(null);
            return;
        }
        AndroidUtilities.runOnUIThread(() -> startMediaCachingDialog(account, missing, callback));
    }

    private static void startMediaCachingDialog(
            int account,
            @NonNull ArrayList<MessageObject> missing,
            @NonNull MediaCacheCallback callback
    ) {
        final FileLoader fileLoader = FileLoader.getInstance(account);
        final Object copyConsumerToken = new Object();
        final ArrayList<PendingLoad> pendingLoads = new ArrayList<>();
        final NotificationCenter.NotificationCenterDelegate[] delegateHolder =
                new NotificationCenter.NotificationCenterDelegate[1];
        final AlertDialog[] progressDialogHolder = new AlertDialog[1];
        final int[] totalFilesHolder = new int[1];

        final Runnable cleanup = () -> {
            if (delegateHolder[0] != null) {
                NotificationCenter nc = NotificationCenter.getInstance(account);
                nc.removeObserver(delegateHolder[0], NotificationCenter.fileLoadProgressChanged);
                delegateHolder[0] = null;
            }
            if (progressDialogHolder[0] != null) {
                try {
                    progressDialogHolder[0].dismiss();
                } catch (Exception ignore) {
                }
                progressDialogHolder[0] = null;
            }
        };

        final CacheSession<MessageObject> session = new CacheSession<>(
                fn -> fileLoader.releaseCopySessionLoad(copyConsumerToken, fn, true),
                fn -> fileLoader.releaseCopySessionLoad(copyConsumerToken, fn, false),
                cleanup,
                (pct, completed) -> {
                    AlertDialog dialog = progressDialogHolder[0];
                    if (dialog == null) {
                        return;
                    }
                    dialog.setProgress(pct);
                    if (totalFilesHolder[0] > 1) {
                        dialog.setMessage(getString(R.string.CachingMedia)
                                + " (" + completed + "/" + totalFilesHolder[0] + ")");
                    }
                },
                new CacheSession.Listener<>() {
                    @Override
                    public void onReady(@NonNull Map<MessageObject, String> resolvedPaths) {
                        callback.onReady(resolvedPaths);
                    }

                    @Override
                    public void onFailed() {
                        callback.onFailed();
                    }

                    @Override
                    public void onCancelled() {
                        callback.onCancelled();
                    }
                }
        );

        final Function<MessageObject, String> fallbackResolver = msg -> {
            String path = MessageMediaPathResolver.resolvePath(msg, account);
            if (TextUtils.isEmpty(path)) {
                path = MessageMediaPathResolver.findBestCachedPhotoFallback(msg, account);
            }
            return path;
        };

        // Operation-bound terminal listener delivered directly from FileLoader's
        // SharedDownloadOwnershipLedger so a delayed cancel/failure from an older operation A
        // can NEVER settle a newer copy session B waiting on operation B for the same fileName.
        final SharedDownloadOwnershipLedger.CopyLoadListener copyLoadListener =
                new SharedDownloadOwnershipLedger.CopyLoadListener() {
                    @Override
                    public void onOperationBound(@NonNull String fileName, @NonNull Object operationToken) {
                        AndroidUtilities.runOnUIThread(() -> {
                            if (!session.isSettled()) {
                                session.bindFileOperation(fileName, operationToken);
                            }
                        });
                    }

                    @Override
                    public void onOperationLoaded(
                            @NonNull String fileName,
                            @NonNull Object operationToken,
                            @Nullable String loadedFilePath
                    ) {
                        AndroidUtilities.runOnUIThread(() -> {
                            if (!session.isSettled()) {
                                session.onFileLoaded(fileName, operationToken, loadedFilePath, fallbackResolver);
                            }
                        });
                    }

                    @Override
                    public void onOperationFailed(
                            @NonNull String fileName,
                            @NonNull Object operationToken,
                            int reason
                    ) {
                        AndroidUtilities.runOnUIThread(() -> {
                            if (!session.isSettled()) {
                                session.onFileFailed(fileName, operationToken, fallbackResolver);
                            }
                        });
                    }
                };

        for (int i = 0; i < missing.size(); i++) {
            final MessageObject msg = missing.get(i);
            String existing = MessageMediaPathResolver.resolvePath(msg, account);
            if (!TextUtils.isEmpty(existing)) {
                session.recordResolved(msg, existing);
                continue;
            }
            TLRPC.MessageMedia media = MessageObject.getMedia(msg.messageOwner);
            if (msg.isPhoto() && media instanceof TLRPC.TL_messageMediaPhoto
                    && media.photo != null && media.photo.sizes != null && !media.photo.sizes.isEmpty()) {
                TLRPC.PhotoSize sizeFull = FileLoader.getClosestPhotoSizeWithSize(
                        media.photo.sizes, AndroidUtilities.getPhotoSize(true), false, null, true);
                final ImageLocation imageLocation = ImageLocation.getForPhoto(sizeFull, media.photo);
                if (imageLocation != null && !TextUtils.isEmpty(imageLocation.path)) {
                    File directFile = new File(imageLocation.path);
                    if (directFile.isFile() && directFile.length() > 0) {
                        session.recordResolved(msg, directFile.getAbsolutePath());
                        continue;
                    }
                }
                String fileName = (imageLocation != null && imageLocation.location != null)
                        ? FileLoader.getAttachFileName(imageLocation.location, null)
                        : null;
                if (TextUtils.isEmpty(fileName) || fileName.contains("" + Integer.MIN_VALUE) || fileName.startsWith("0_0")) {
                    String fallback = MessageMediaPathResolver.findBestCachedPhotoFallback(msg, account);
                    if (!TextUtils.isEmpty(fallback)) {
                        session.recordResolved(msg, fallback);
                        continue;
                    }
                    session.failImmediate();
                    return;
                }
                final int cacheType = media.ttl_seconds != 0 ? 1 : 0;
                if (session.enqueuePending(fileName, msg)) {
                    pendingLoads.add(new PendingLoad(
                            fileName,
                            () -> fileLoader.loadFileForCopySession(copyConsumerToken, imageLocation, msg, null, FileLoader.PRIORITY_HIGH, cacheType, copyLoadListener)));
                }
            } else if (msg.getDocument() != null) {
                final TLRPC.Document doc = msg.getDocument();
                if (!TextUtils.isEmpty(doc.localPath)) {
                    File directFile = new File(doc.localPath);
                    if (directFile.isFile() && directFile.length() > 0) {
                        session.recordResolved(msg, directFile.getAbsolutePath());
                        continue;
                    }
                }
                String fileName = FileLoader.getAttachFileName(doc);
                if (TextUtils.isEmpty(fileName) || fileName.contains("" + Integer.MIN_VALUE) || fileName.startsWith("0_0")) {
                    session.failImmediate();
                    return;
                }
                final int cacheType = (media != null && media.ttl_seconds != 0) ? 1 : 0;
                if (session.enqueuePending(fileName, msg)) {
                    pendingLoads.add(new PendingLoad(
                            fileName,
                            () -> fileLoader.loadFileForCopySession(copyConsumerToken, doc, msg, FileLoader.PRIORITY_HIGH, cacheType, copyLoadListener)));
                }
            } else {
                session.failImmediate();
                return;
            }
        }

        if (session.isPendingEmpty()) {
            session.settleReady();
            return;
        }

        totalFilesHolder[0] = session.getTotalFiles();
        final BaseFragment lastFragment = LaunchActivity.getSafeLastFragment();
        final Context context = lastFragment != null && lastFragment.getParentActivity() != null
                ? lastFragment.getParentActivity()
                : LaunchActivity.instance;
        final Theme.ResourcesProvider resourcesProvider = lastFragment != null ? lastFragment.getResourceProvider() : null;

        if (context != null && AndroidUtilities.isContextSafe(context)) {
            AlertDialog dialog = new AlertDialog(context, AlertDialog.ALERT_TYPE_LOADING, resourcesProvider);
            dialog.setMessage(totalFilesHolder[0] > 1
                    ? getString(R.string.CachingMedia) + " (0/" + totalFilesHolder[0] + ")"
                    : getString(R.string.CachingMedia));
            dialog.setCancelable(true);
            dialog.setCanceledOnTouchOutside(false);
            progressDialogHolder[0] = dialog;
        }

        // Observe ONLY progress notifications globally; terminal success/failure is delivered
        // exclusively via the operation-bound copyLoadListener above.
        delegateHolder[0] = (id, acc, args) -> {
            if (session.isSettled() || args == null || args.length == 0 || !(args[0] instanceof String fileName)) {
                return;
            }
            if (id == NotificationCenter.fileLoadProgressChanged
                    && args.length >= 3 && args[1] instanceof Long loaded && args[2] instanceof Long total) {
                session.onProgress(fileName, loaded, total);
            }
        };

        NotificationCenter nc = NotificationCenter.getInstance(account);
        nc.addObserver(delegateHolder[0], NotificationCenter.fileLoadProgressChanged);

        if (progressDialogHolder[0] != null) {
            progressDialogHolder[0].setNegativeButton(getString(R.string.Cancel), (d, which) -> session.cancel());
            progressDialogHolder[0].setOnCancelListener(d -> session.cancel());
            try {
                progressDialogHolder[0].show();
                progressDialogHolder[0].setCancelable(true);
            } catch (Exception e) {
                FileLog.e(e);
            }
        }

        for (int i = 0; i < pendingLoads.size(); i++) {
            if (session.isSettled()) {
                break;
            }
            PendingLoad load = pendingLoads.get(i);
            session.markFileLoadStarted(load.fileName, true);
            load.startAction.run();
        }

        session.reconcileAlreadyAvailable(msg -> MessageMediaPathResolver.resolvePath(msg, account));
    }
}
