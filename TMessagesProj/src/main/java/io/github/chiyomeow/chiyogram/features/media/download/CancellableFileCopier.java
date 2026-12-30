package io.github.chiyomeow.chiyogram.features.media.download;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Pure-Java cancellable stream copy and managed target commit/rollback helper used by
 * {@code MediaController} save-to-downloads paths (especially Android 10+ MediaStore inserts).
 */
public final class CancellableFileCopier {

    private static final int COPY_BUFFER_SIZE = 8192;

    @FunctionalInterface
    public interface ProgressCallback {
        void onProgress(long bytesCopied, long totalBytes);
    }

    @FunctionalInterface
    public interface TargetSupplier<T> {
        @Nullable
        T create() throws Exception;
    }

    @FunctionalInterface
    public interface TargetWriter<T> {
        boolean write(@NonNull T target) throws Exception;
    }

    @FunctionalInterface
    public interface TargetCommitter<T> {
        boolean commit(@NonNull T target) throws Exception;
    }

    /**
     * Multi-permit waiting barrier whose {@link #cancelAndReleaseAll()} drains every remaining
     * permit immediately so a worker waiting on {@code N >= 2} files (such as live photo cover +
     * video) can never hang permanently after cancellation.
     */
    public static final class CancellableWaiter {
        private final CountDownLatch latch;
        private final AtomicBoolean cancelled = new AtomicBoolean(false);

        public CancellableWaiter(int count) {
            if (count < 0) {
                throw new IllegalArgumentException("count must be non-negative: " + count);
            }
            this.latch = new CountDownLatch(count);
        }

        public void countDownOne() {
            latch.countDown();
        }

        public void cancelAndReleaseAll() {
            cancelled.set(true);
            while (latch.getCount() > 0L) {
                latch.countDown();
            }
        }

        public void await() throws InterruptedException {
            if (cancelled.get()) {
                return;
            }
            latch.await();
        }

        public long getRemainingCount() {
            return latch.getCount();
        }

        public boolean isCancelled() {
            return cancelled.get();
        }
    }

    private CancellableFileCopier() {
    }

    /**
     * Copies {@code input} to {@code output} while checking {@code isCancelled} before starting,
     * after every read, after every write, and before returning success.
     *
     * @return {@code true} only if EOF was reached and {@code isCancelled} remained {@code false}.
     */
    public static boolean copyStream(
            @NonNull InputStream input,
            @NonNull OutputStream output,
            long totalBytes,
            @NonNull BooleanSupplier isCancelled,
            @Nullable ProgressCallback onProgress
    ) throws IOException {
        Objects.requireNonNull(input, "input");
        Objects.requireNonNull(output, "output");
        Objects.requireNonNull(isCancelled, "isCancelled");
        if (isCancelled.getAsBoolean()) {
            return false;
        }
        byte[] buffer = new byte[COPY_BUFFER_SIZE];
        long copied = 0L;
        int read;
        while ((read = input.read(buffer)) != -1) {
            if (isCancelled.getAsBoolean()) {
                return false;
            }
            if (read == 0) {
                continue;
            }
            output.write(buffer, 0, read);
            copied += read;
            if (isCancelled.getAsBoolean()) {
                return false;
            }
            if (onProgress != null) {
                onProgress.onProgress(copied, totalBytes);
            }
        }
        if (isCancelled.getAsBoolean()) {
            return false;
        }
        output.flush();
        return !isCancelled.getAsBoolean();
    }

    /**
     * Coordinates a managed target lifecycle (e.g., MediaStore {@code IS_PENDING} row):
     * <ol>
     *   <li>Refuses to create a target if already cancelled.</li>
     *   <li>Creates the target via {@code createTarget}.</li>
     *   <li>Runs {@code writeTarget} (caller is responsible for closing streams inside).</li>
     *   <li>If still not cancelled, commits the target via {@code commitTarget}.</li>
     *   <li>On cancellation or any failure, deletes ONLY the target created by this invocation via
     *       {@code deleteTarget} and returns {@code null}.</li>
     * </ol>
     */
    @Nullable
    public static <T> T saveToManagedTarget(
            @NonNull BooleanSupplier isCancelled,
            @NonNull TargetSupplier<T> createTarget,
            @NonNull TargetWriter<T> writeTarget,
            @NonNull TargetCommitter<T> commitTarget,
            @NonNull Consumer<T> deleteTarget
    ) throws Exception {
        Objects.requireNonNull(isCancelled, "isCancelled");
        Objects.requireNonNull(createTarget, "createTarget");
        Objects.requireNonNull(writeTarget, "writeTarget");
        Objects.requireNonNull(commitTarget, "commitTarget");
        Objects.requireNonNull(deleteTarget, "deleteTarget");

        if (isCancelled.getAsBoolean()) {
            return null;
        }

        T target = createTarget.create();
        if (target == null) {
            return null;
        }

        boolean committed = false;
        try {
            if (isCancelled.getAsBoolean()) {
                return null;
            }
            boolean written = writeTarget.write(target);
            if (!written || isCancelled.getAsBoolean()) {
                return null;
            }
            if (!commitTarget.commit(target) || isCancelled.getAsBoolean()) {
                return null;
            }
            committed = true;
            return target;
        } finally {
            if (!committed) {
                try {
                    deleteTarget.accept(target);
                } catch (Exception ignored) {
                }
            }
        }
    }
}
