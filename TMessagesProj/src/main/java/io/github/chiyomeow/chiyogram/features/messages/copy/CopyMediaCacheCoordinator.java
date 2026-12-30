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
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
     * Pure-Java single-settlement caching state machine testable off-device without Android
     * {@link NotificationCenter} or dialogs.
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
        private final AtomicBoolean settled = new AtomicBoolean(false);
        private final Consumer<String> fileCanceller;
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
            this.fileCanceller = Objects.requireNonNull(fileCanceller, "fileCanceller");
            this.cleanup = Objects.requireNonNull(cleanup, "cleanup");
            this.progressReporter = progressReporter;
            this.listener = Objects.requireNonNull(listener, "listener");
        }

        public void recordResolved(@NonNull T message, @NonNull String path) {
            resolvedPaths.put(message, path);
        }

        /**
         * Registers a message waiting on {@code fileName}.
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
            if (settled.get()) {
                return;
            }
            List<T> bucket = pendingByFileName.remove(fileName);
            if (bucket == null) {
                return;
            }
            progressByFileName.remove(fileName);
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
            if (settled.get()) {
                return;
            }
            List<T> bucket = pendingByFileName.remove(fileName);
            if (bucket == null) {
                return;
            }
            progressByFileName.remove(fileName);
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
                    progressByFileName.remove(fn);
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
            cancelPendingFiles();
            cleanup.run();
            listener.onCancelled();
        }

        public void settleReady() {
            if (!settled.compareAndSet(false, true)) {
                return;
            }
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
            cancelPendingFiles();
            cleanup.run();
            listener.onFailed();
        }

        private void cancelPendingFiles() {
            for (String fn : new ArrayList<>(pendingByFileName.keySet())) {
                fileCanceller.accept(fn);
            }
            pendingByFileName.clear();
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
        final ArrayList<Runnable> startLoads = new ArrayList<>();
        final NotificationCenter.NotificationCenterDelegate[] delegateHolder =
                new NotificationCenter.NotificationCenterDelegate[1];
        final AlertDialog[] progressDialogHolder = new AlertDialog[1];
        final int[] totalFilesHolder = new int[1];

        final Runnable cleanup = () -> {
            if (delegateHolder[0] != null) {
                NotificationCenter nc = NotificationCenter.getInstance(account);
                nc.removeObserver(delegateHolder[0], NotificationCenter.fileLoaded);
                nc.removeObserver(delegateHolder[0], NotificationCenter.fileLoadProgressChanged);
                nc.removeObserver(delegateHolder[0], NotificationCenter.fileLoadFailed);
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
                fileLoader::cancelLoadFile,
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
                    startLoads.add(() -> fileLoader.loadFile(imageLocation, msg, null, FileLoader.PRIORITY_HIGH, cacheType));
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
                    startLoads.add(() -> fileLoader.loadFile(doc, msg, FileLoader.PRIORITY_HIGH, cacheType));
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

        Function<MessageObject, String> fallbackResolver = msg -> {
            String path = MessageMediaPathResolver.resolvePath(msg, account);
            if (TextUtils.isEmpty(path)) {
                path = MessageMediaPathResolver.findBestCachedPhotoFallback(msg, account);
            }
            return path;
        };

        delegateHolder[0] = (id, acc, args) -> {
            if (session.isSettled() || args == null || args.length == 0 || !(args[0] instanceof String fileName)) {
                return;
            }
            if (id == NotificationCenter.fileLoadProgressChanged) {
                if (args.length >= 3 && args[1] instanceof Long loaded && args[2] instanceof Long total) {
                    session.onProgress(fileName, loaded, total);
                }
            } else if (id == NotificationCenter.fileLoaded) {
                File loadedFile = args.length >= 2 && args[1] instanceof File f ? f : null;
                String loadedPath = (loadedFile != null && loadedFile.isFile() && loadedFile.length() > 0)
                        ? loadedFile.getAbsolutePath()
                        : null;
                session.onFileLoaded(fileName, loadedPath, fallbackResolver);
            } else if (id == NotificationCenter.fileLoadFailed) {
                session.onFileFailed(fileName, fallbackResolver);
            }
        };

        NotificationCenter nc = NotificationCenter.getInstance(account);
        nc.addObserver(delegateHolder[0], NotificationCenter.fileLoaded);
        nc.addObserver(delegateHolder[0], NotificationCenter.fileLoadProgressChanged);
        nc.addObserver(delegateHolder[0], NotificationCenter.fileLoadFailed);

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

        for (int i = 0; i < startLoads.size(); i++) {
            startLoads.get(i).run();
        }

        session.reconcileAlreadyAvailable(msg -> MessageMediaPathResolver.resolvePath(msg, account));
    }
}
