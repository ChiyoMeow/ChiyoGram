package io.github.chiyomeow.chiyogram.core.database;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.IOException;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Single owner of the ChiyoGram Room database instance, DAOs, transactions, and lifecycle epochs.
 *
 * <p>All reads, writes, and transactions acquire a fair shared lock so concurrent operations run
 * safely while any lifecycle transition ({@link #close()}, {@link #reopen()},
 * {@link #replaceDatabase(ExclusiveReplacement, LifecycleEvent)},
 * {@link #withExclusiveAccess(ExclusiveAction)}) acquires the exclusive write lock, blocking new
 * operations and draining all in-flight operations before closing or swapping the database.
 *
 * <p>Every lifecycle transition increments a monotonic generation epoch so delayed async callbacks
 * captured against an older database instance can never write stale data into a newly opened or
 * replaced database.
 */
public final class ChiyoDatabaseManager {

    public enum LifecycleEvent {
        OPENED,
        CLOSED,
        REOPENED,
        REPLACED,
        CLEANED
    }

    public interface LifecycleListener {
        void onDatabaseLifecycleChanged(LifecycleEvent event, long previousGeneration, long newGeneration);
    }

    @FunctionalInterface
    public interface ExclusiveAction {
        void execute(@NonNull DatabaseHandle activeHandle, long activeGeneration) throws IOException;
    }

    @FunctionalInterface
    public interface RecoveryAction {
        void recover() throws IOException;
    }

    public interface ExclusiveReplacement {
        /**
         * Runs while the old database handle is still open under the exclusive lock (e.g., WAL
         * checkpoint). Throwing here aborts the transition with the old database untouched.
         */
        default void beforeClose(@Nullable DatabaseHandle activeHandle) throws IOException {
        }

        /**
         * Runs under the exclusive lock after the old database handle has been closed.
         */
        void swapWhileClosed() throws IOException;

        /**
         * Optional verification hook executed on the newly opened database handle before committing
         * the transition. Throwing triggers {@link #rollbackWhileClosed()} and restores the old DB.
         */
        default void verifyReopened(@NonNull DatabaseHandle newHandle) throws IOException {
            newHandle.ensureWritable();
        }

        /**
         * Runs if {@link #swapWhileClosed()} or {@link #verifyReopened(DatabaseHandle)} fails after
         * closing the previous handle, before the manager reopens the original database.
         */
        default void rollbackWhileClosed() throws IOException {
        }

        /**
         * Optional hook executed after reopening the rolled-back database handle to confirm the
         * restored file is physically intact before marking the manager open again.
         */
        default void verifyRolledBack(@NonNull DatabaseHandle restoredHandle) throws IOException {
            restoredHandle.ensureWritable();
        }
    }

    private static final Object SINGLETON_LOCK = new Object();
    private static volatile ChiyoDatabaseManager defaultInstance;

    private final ReentrantReadWriteLock rwLock = new ReentrantReadWriteLock(true);
    private final AtomicLong generation = new AtomicLong(0L);
    private final Supplier<DatabaseHandle> handleFactory;
    @Nullable
    private final RecoveryAction preOpenRecovery;
    private final CopyOnWriteArrayList<LifecycleListener> listeners = new CopyOnWriteArrayList<>();

    private DatabaseHandle activeHandle;
    private volatile boolean open;

    public ChiyoDatabaseManager(@NonNull Supplier<DatabaseHandle> handleFactory) {
        this(handleFactory, null);
    }

    public ChiyoDatabaseManager(
            @NonNull Supplier<DatabaseHandle> handleFactory,
            @Nullable RecoveryAction preOpenRecovery
    ) {
        this.handleFactory = Objects.requireNonNull(handleFactory, "handleFactory");
        this.preOpenRecovery = preOpenRecovery;
    }

    @NonNull
    public static ChiyoDatabaseManager createProduction(@NonNull Context context) {
        Context appContext = context.getApplicationContext();
        java.io.File liveFile = appContext.getDatabasePath(ChiyoDatabaseConstants.DATABASE_NAME);
        java.io.File stagingFile = appContext.getDatabasePath(ChiyoDatabaseConstants.IMPORT_DATABASE_NAME);
        ChiyoDatabaseManager manager = new ChiyoDatabaseManager(
                () -> RoomDatabaseHandle.open(appContext, ChiyoDatabaseConstants.DATABASE_NAME, false),
                () -> ChiyoDatabaseBackupController.recoverPendingSwap(
                        liveFile, stagingFile, ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS)
        );
        manager.open();
        return manager;
    }

    @NonNull
    public static ChiyoDatabaseManager initializeDefault(@NonNull Context context) {
        ChiyoDatabaseManager existing = defaultInstance;
        if (existing != null) {
            return existing;
        }
        synchronized (SINGLETON_LOCK) {
            if (defaultInstance == null) {
                defaultInstance = createProduction(context);
            }
            return defaultInstance;
        }
    }

    @Nullable
    public static ChiyoDatabaseManager getDefaultOrNull() {
        return defaultInstance;
    }

    @NonNull
    public static ChiyoDatabaseManager createForTesting(@NonNull Supplier<DatabaseHandle> handleFactory) {
        ChiyoDatabaseManager manager = new ChiyoDatabaseManager(handleFactory);
        manager.open();
        return manager;
    }

    @NonNull
    public static ChiyoDatabaseManager createForTesting(
            @NonNull Supplier<DatabaseHandle> handleFactory,
            @Nullable RecoveryAction preOpenRecovery
    ) {
        ChiyoDatabaseManager manager = new ChiyoDatabaseManager(handleFactory, preOpenRecovery);
        manager.open();
        return manager;
    }

    public void addLifecycleListener(@NonNull LifecycleListener listener) {
        Objects.requireNonNull(listener, "listener");
        listeners.addIfAbsent(listener);
    }

    public void removeLifecycleListener(@NonNull LifecycleListener listener) {
        listeners.remove(listener);
    }

    /**
     * Returns the current monotonic generation when open, or {@code 0} when closed.
     */
    public long getGeneration() {
        return open ? generation.get() : 0L;
    }

    public boolean isOpen() {
        return open;
    }

    public long open() {
        long previousGen;
        long newGen;
        boolean openedNow = false;
        rwLock.writeLock().lock();
        try {
            previousGen = generation.get();
            if (open && activeHandle != null) {
                return previousGen;
            }
            if (preOpenRecovery != null) {
                try {
                    preOpenRecovery.recover();
                } catch (IOException e) {
                    throw new DatabaseUnavailableException("Failed to recover pending database swap before open", e);
                }
            }
            DatabaseHandle handle = Objects.requireNonNull(handleFactory.get(), "handleFactory returned null");
            activeHandle = handle;
            newGen = generation.incrementAndGet();
            open = true;
            openedNow = true;
        } finally {
            rwLock.writeLock().unlock();
        }
        if (openedNow) {
            notifyListeners(LifecycleEvent.OPENED, previousGen, newGen);
        }
        return newGen;
    }

    public void close() {
        long previousGen;
        long closedGen;
        boolean closedNow = false;
        rwLock.writeLock().lock();
        try {
            previousGen = generation.get();
            if (!open && activeHandle == null) {
                return;
            }
            open = false;
            closedGen = generation.incrementAndGet();
            DatabaseHandle toClose = activeHandle;
            activeHandle = null;
            if (toClose != null) {
                toClose.close();
            }
            closedNow = true;
        } finally {
            rwLock.writeLock().unlock();
        }
        if (closedNow) {
            notifyListeners(LifecycleEvent.CLOSED, previousGen, closedGen);
        }
    }

    public long reopen() {
        long previousGen;
        long newGen;
        rwLock.writeLock().lock();
        try {
            previousGen = generation.get();
            closeLockedInternal();
            if (preOpenRecovery != null) {
                try {
                    preOpenRecovery.recover();
                } catch (IOException e) {
                    throw new DatabaseUnavailableException("Failed to recover pending database swap before reopen", e);
                }
            }
            DatabaseHandle handle = Objects.requireNonNull(handleFactory.get(), "handleFactory returned null");
            activeHandle = handle;
            newGen = generation.incrementAndGet();
            open = true;
        } finally {
            rwLock.writeLock().unlock();
        }
        notifyListeners(LifecycleEvent.REOPENED, previousGen, newGen);
        return newGen;
    }

    /**
     * Executes a filesystem recovery action under the exclusive write lock while the database
     * handle is closed, then reopens the handle if it was open beforehand. If recovery fails,
     * the manager stays closed (fail-closed) and notifies {@link LifecycleEvent#CLOSED}.
     */
    public void recoverWhileClosed(@NonNull RecoveryAction recoveryAction) throws IOException {
        Objects.requireNonNull(recoveryAction, "recoveryAction");
        long previousGen = 0L;
        LifecycleEvent notifyEvent = null;
        rwLock.writeLock().lock();
        try {
            previousGen = generation.get();
            boolean wasOpen = open && activeHandle != null;
            if (wasOpen) {
                closeLockedInternal();
                generation.incrementAndGet();
            }
            try {
                recoveryAction.recover();
            } catch (IOException | RuntimeException failure) {
                if (wasOpen) {
                    notifyEvent = LifecycleEvent.CLOSED;
                }
                throw failure;
            }
            if (wasOpen) {
                DatabaseHandle reopened = Objects.requireNonNull(handleFactory.get(), "handleFactory returned null");
                reopened.ensureWritable();
                activeHandle = reopened;
                generation.incrementAndGet();
                open = true;
                notifyEvent = LifecycleEvent.REOPENED;
            }
        } finally {
            long finalGen = generation.get();
            rwLock.writeLock().unlock();
            if (notifyEvent != null) {
                notifyListeners(notifyEvent, previousGen, finalGen);
            }
        }
    }

    public <T> T read(@NonNull Function<ChiyoDatabaseSession, T> action) {
        Objects.requireNonNull(action, "action");
        rwLock.readLock().lock();
        try {
            ChiyoDatabaseSession session = requireOpenSessionLocked();
            return action.apply(session);
        } finally {
            rwLock.readLock().unlock();
        }
    }

    public <T> T readIfGeneration(
            long expectedGeneration,
            @NonNull Function<ChiyoDatabaseSession, T> action,
            @Nullable T staleFallback
    ) {
        Objects.requireNonNull(action, "action");
        if (expectedGeneration <= 0L) {
            return staleFallback;
        }
        rwLock.readLock().lock();
        try {
            ChiyoDatabaseSession session = getMatchingSessionLocked(expectedGeneration);
            if (session == null) {
                return staleFallback;
            }
            return action.apply(session);
        } finally {
            rwLock.readLock().unlock();
        }
    }

    public void write(@NonNull Consumer<ChiyoDatabaseSession> action) {
        Objects.requireNonNull(action, "action");
        rwLock.readLock().lock();
        try {
            ChiyoDatabaseSession session = requireOpenSessionLocked();
            action.accept(session);
        } finally {
            rwLock.readLock().unlock();
        }
    }

    /**
     * Executes {@code action} only if the database is open and its generation still matches
     * {@code expectedGeneration} while holding the shared lock.
     *
     * @return {@code true} if executed against the expected generation, {@code false} if stale or closed.
     */
    public boolean writeIfGeneration(long expectedGeneration, @NonNull Consumer<ChiyoDatabaseSession> action) {
        Objects.requireNonNull(action, "action");
        if (expectedGeneration <= 0L) {
            return false;
        }
        rwLock.readLock().lock();
        try {
            ChiyoDatabaseSession session = getMatchingSessionLocked(expectedGeneration);
            if (session == null) {
                return false;
            }
            action.accept(session);
            return true;
        } finally {
            rwLock.readLock().unlock();
        }
    }

    public <T> T runInTransaction(@NonNull Function<ChiyoDatabaseSession, T> action) {
        Objects.requireNonNull(action, "action");
        rwLock.readLock().lock();
        try {
            ChiyoDatabaseSession session = requireOpenSessionLocked();
            AtomicReference<T> result = new AtomicReference<>();
            session.runInTransaction(() -> result.set(action.apply(session)));
            return result.get();
        } finally {
            rwLock.readLock().unlock();
        }
    }

    public void runInTransaction(@NonNull Consumer<ChiyoDatabaseSession> action) {
        Objects.requireNonNull(action, "action");
        rwLock.readLock().lock();
        try {
            ChiyoDatabaseSession session = requireOpenSessionLocked();
            session.runInTransaction(() -> action.accept(session));
        } finally {
            rwLock.readLock().unlock();
        }
    }

    /**
     * Runs {@code action} inside a single database transaction only if the active database still
     * matches {@code expectedGeneration}.
     *
     * @return {@code true} if the transaction committed against the expected generation, {@code false}
     * if skipped because the database was closed or replaced.
     */
    public boolean runInTransactionIfGeneration(
            long expectedGeneration,
            @NonNull Consumer<ChiyoDatabaseSession> action
    ) {
        Objects.requireNonNull(action, "action");
        if (expectedGeneration <= 0L) {
            return false;
        }
        rwLock.readLock().lock();
        try {
            ChiyoDatabaseSession session = getMatchingSessionLocked(expectedGeneration);
            if (session == null) {
                return false;
            }
            session.runInTransaction(() -> action.accept(session));
            return true;
        } finally {
            rwLock.readLock().unlock();
        }
    }

    /**
     * Executes an exclusive operation (such as a consistent WAL checkpoint + snapshot export) after
     * draining all in-flight operations and blocking new ones.
     */
    public void withExclusiveAccess(@NonNull ExclusiveAction action) throws IOException {
        Objects.requireNonNull(action, "action");
        rwLock.writeLock().lock();
        try {
            if (!open || activeHandle == null) {
                throw new DatabaseUnavailableException("Chiyo database is closed");
            }
            action.execute(activeHandle, generation.get());
        } finally {
            rwLock.writeLock().unlock();
        }
    }

    /**
     * Atomically coordinates a close -> file swap/clean -> reopen -> verify lifecycle transition
     * under the exclusive write lock, automatically rolling back and restoring the previous database
     * if swapping or reopening fails.
     */
    public long replaceDatabase(
            @NonNull ExclusiveReplacement replacement,
            @NonNull LifecycleEvent successEvent
    ) throws IOException {
        Objects.requireNonNull(replacement, "replacement");
        Objects.requireNonNull(successEvent, "successEvent");
        long previousGen = 0L;
        long finalGen;
        LifecycleEvent notifyEvent = null;
        rwLock.writeLock().lock();
        try {
            previousGen = generation.get();
            if (open && activeHandle != null) {
                replacement.beforeClose(activeHandle);
            }

            // Close current handle and advance generation so any pending stale callback is rejected.
            closeLockedInternal();
            generation.incrementAndGet();

            DatabaseHandle candidateHandle = null;
            try {
                replacement.swapWhileClosed();
                candidateHandle = Objects.requireNonNull(handleFactory.get(), "handleFactory returned null");
                replacement.verifyReopened(candidateHandle);
                activeHandle = candidateHandle;
                finalGen = generation.incrementAndGet();
                open = true;
                notifyEvent = successEvent;
            } catch (Exception swapOrReopenFailure) {
                if (candidateHandle != null) {
                    try {
                        candidateHandle.close();
                    } catch (Exception closeFailure) {
                        swapOrReopenFailure.addSuppressed(closeFailure);
                    }
                }
                activeHandle = null;
                open = false;

                try {
                    replacement.rollbackWhileClosed();
                    DatabaseHandle restoredHandle = Objects.requireNonNull(
                            handleFactory.get(), "handleFactory returned null during rollback");
                    try {
                        replacement.verifyRolledBack(restoredHandle);
                    } catch (Exception verifyRollbackFailure) {
                        try {
                            restoredHandle.close();
                        } catch (Exception closeFailure) {
                            verifyRollbackFailure.addSuppressed(closeFailure);
                        }
                        throw verifyRollbackFailure;
                    }
                    activeHandle = restoredHandle;
                    finalGen = generation.incrementAndGet();
                    open = true;
                    notifyEvent = LifecycleEvent.REOPENED;
                } catch (Exception restoreFailure) {
                    swapOrReopenFailure.addSuppressed(restoreFailure);
                    finalGen = generation.get();
                    notifyEvent = LifecycleEvent.CLOSED;
                }

                if (swapOrReopenFailure instanceof IOException) {
                    throw (IOException) swapOrReopenFailure;
                }
                if (swapOrReopenFailure instanceof RuntimeException) {
                    throw (RuntimeException) swapOrReopenFailure;
                }
                throw new IOException("Database replacement failed", swapOrReopenFailure);
            }
        } finally {
            long notifiedGen = generation.get();
            rwLock.writeLock().unlock();
            if (notifyEvent != null) {
                notifyListeners(notifyEvent, previousGen, notifiedGen);
            }
        }
        return finalGen;
    }

    private void closeLockedInternal() {
        open = false;
        DatabaseHandle toClose = activeHandle;
        activeHandle = null;
        if (toClose != null) {
            toClose.close();
        }
    }

    private ChiyoDatabaseSession requireOpenSessionLocked() {
        if (!open || activeHandle == null) {
            throw new DatabaseUnavailableException("Chiyo database is not open");
        }
        return new ChiyoDatabaseSession(generation.get(), activeHandle);
    }

    @Nullable
    private ChiyoDatabaseSession getMatchingSessionLocked(long expectedGeneration) {
        if (!open || activeHandle == null) {
            return null;
        }
        long current = generation.get();
        if (current != expectedGeneration) {
            return null;
        }
        return new ChiyoDatabaseSession(current, activeHandle);
    }

    private void notifyListeners(LifecycleEvent event, long previousGen, long newGen) {
        for (LifecycleListener listener : listeners) {
            try {
                listener.onDatabaseLifecycleChanged(event, previousGen, newGen);
            } catch (RuntimeException ignored) {
                // Listeners must not break database lifecycle completion.
            }
        }
    }
}
