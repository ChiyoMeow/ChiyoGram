package io.github.chiyomeow.chiyogram.core.database;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Objects;
import java.util.UUID;

/**
 * Unified, fail-closed database export, staged import, Room migration verification, atomic swap,
 * rollback recovery, and full-database reset controller.
 *
 * <p>Owned strictly by {@code core/database}: performs zero UI, restart, or attachment-directory
 * side effects.
 */
public final class ChiyoDatabaseBackupController {

    private static final String[] SIDECAR_SUFFIXES = {"-journal", "-shm", "-wal"};
    private static final int COPY_BUFFER_SIZE = 16 * 1024;

    @FunctionalInterface
    public interface DatabaseValidator {
        void validate(@NonNull File databaseFile) throws IOException;
    }

    @FunctionalInterface
    public interface StagingHandleOpener {
        @NonNull
        DatabaseHandle openStaging(@NonNull String stagingDatabaseName) throws IOException;
    }

    @FunctionalInterface
    public interface PostSwapVerifier {
        void verify(@NonNull DatabaseHandle reopenedHandle) throws IOException;
    }

    public interface FileOperations {
        void atomicMove(@NonNull File source, @NonNull File target) throws IOException;

        void deleteIfExists(@NonNull File file) throws IOException;

        void copyStreamToFile(@NonNull InputStream source, @NonNull File target) throws IOException;

        void copyFileToStream(@NonNull File source, @NonNull OutputStream target) throws IOException;
    }

    private final Object maintenanceLock = new Object();
    private final ChiyoDatabaseManager databaseManager;
    private final File liveDatabaseFile;
    private final File stagingDatabaseFile;
    private final String stagingDatabaseName;
    private final DatabaseValidator validator;
    private final StagingHandleOpener stagingOpener;
    private final PostSwapVerifier postSwapVerifier;
    private final FileOperations fileOps;

    public ChiyoDatabaseBackupController(
            @NonNull ChiyoDatabaseManager databaseManager,
            @NonNull File liveDatabaseFile,
            @NonNull File stagingDatabaseFile,
            @NonNull String stagingDatabaseName,
            @NonNull DatabaseValidator validator,
            @NonNull StagingHandleOpener stagingOpener,
            @Nullable PostSwapVerifier postSwapVerifier,
            @NonNull FileOperations fileOps
    ) {
        this.databaseManager = Objects.requireNonNull(databaseManager, "databaseManager");
        this.liveDatabaseFile = Objects.requireNonNull(liveDatabaseFile, "liveDatabaseFile");
        this.stagingDatabaseFile = Objects.requireNonNull(stagingDatabaseFile, "stagingDatabaseFile");
        this.stagingDatabaseName = Objects.requireNonNull(stagingDatabaseName, "stagingDatabaseName");
        this.validator = Objects.requireNonNull(validator, "validator");
        this.stagingOpener = Objects.requireNonNull(stagingOpener, "stagingOpener");
        this.postSwapVerifier = postSwapVerifier != null ? postSwapVerifier : ChiyoDatabaseBackupController::defaultVerifyReopened;
        this.fileOps = Objects.requireNonNull(fileOps, "fileOps");
    }

    @NonNull
    public static ChiyoDatabaseBackupController createProduction(
            @NonNull Context context,
            @NonNull ChiyoDatabaseManager databaseManager
    ) {
        Context appContext = context.getApplicationContext();
        return new ChiyoDatabaseBackupController(
                databaseManager,
                appContext.getDatabasePath(ChiyoDatabaseConstants.DATABASE_NAME),
                appContext.getDatabasePath(ChiyoDatabaseConstants.IMPORT_DATABASE_NAME),
                ChiyoDatabaseConstants.IMPORT_DATABASE_NAME,
                ChiyoDatabaseBackupController::validateSqliteDatabaseFile,
                name -> RoomDatabaseHandle.open(appContext, name, false),
                ChiyoDatabaseBackupController::defaultVerifyReopened,
                DEFAULT_FILE_OPERATIONS
        );
    }

    /**
     * Checkpoints the live WAL database under exclusive lock and exports a consistent snapshot
     * atomically into {@code destinationFile}.
     */
    public void exportToFile(@NonNull File destinationFile) throws IOException {
        Objects.requireNonNull(destinationFile, "destinationFile");
        synchronized (maintenanceLock) {
            File parent = destinationFile.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                throw new IOException("Failed to create export directory: " + parent);
            }
            File tempTarget = new File(parent != null ? parent : destinationFile.getAbsoluteFile().getParentFile(),
                    destinationFile.getName() + ".tmp." + UUID.randomUUID().toString().replace("-", ""));
            boolean moved = false;
            try {
                databaseManager.withExclusiveAccess((activeHandle, activeGeneration) -> {
                    activeHandle.checkpointFull();
                    if (!liveDatabaseFile.isFile()) {
                        throw new IOException("Live database file does not exist");
                    }
                    try (FileInputStream in = new FileInputStream(liveDatabaseFile)) {
                        fileOps.copyStreamToFile(in, tempTarget);
                    }
                });
                fileOps.atomicMove(tempTarget, destinationFile);
                moved = true;
            } finally {
                if (!moved && tempTarget.exists()) {
                    try {
                        fileOps.deleteIfExists(tempTarget);
                    } catch (IOException ignored) {
                        tempTarget.deleteOnExit();
                    }
                }
            }
        }
    }

    /**
     * Checkpoints the live WAL database under exclusive lock and streams a consistent snapshot to
     * {@code destination}.
     */
    public void exportToStream(@NonNull OutputStream destination) throws IOException {
        Objects.requireNonNull(destination, "destination");
        synchronized (maintenanceLock) {
            databaseManager.withExclusiveAccess((activeHandle, activeGeneration) -> {
                activeHandle.checkpointFull();
                if (!liveDatabaseFile.isFile()) {
                    throw new IOException("Live database file does not exist");
                }
                fileOps.copyFileToStream(liveDatabaseFile, destination);
            });
        }
    }

    /**
     * Imports a database from a local file through the unified staging, validation, Room migration,
     * atomic swap, verification, and rollback-recovery pipeline.
     */
    public long importFromFile(@NonNull File sourceFile) throws IOException {
        Objects.requireNonNull(sourceFile, "sourceFile");
        if (!sourceFile.isFile() || sourceFile.length() <= 0L) {
            throw new IOException("Import database file does not exist or is empty");
        }
        try (InputStream in = new FileInputStream(sourceFile)) {
            return importFromStream(in);
        }
    }

    /**
     * Imports a database from an input stream (e.g., SAF {@code Uri}) through the unified staging,
     * validation, Room migration, atomic swap, verification, and rollback-recovery pipeline.
     */
    public long importFromStream(@NonNull InputStream source) throws IOException {
        Objects.requireNonNull(source, "source");
        synchronized (maintenanceLock) {
            File rollbackFile = new File(liveDatabaseFile.getAbsolutePath() + ".rollback");
            cleanupDatabaseAndSidecarsQuietly(stagingDatabaseFile);
            try {
                // Stage 1: copy into isolated staging database (live DB remains completely untouched).
                File stagingParent = stagingDatabaseFile.getParentFile();
                if (stagingParent != null && !stagingParent.exists() && !stagingParent.mkdirs()) {
                    throw new IOException("Failed to create staging database directory");
                }
                fileOps.copyStreamToFile(source, stagingDatabaseFile);
                if (!stagingDatabaseFile.isFile() || stagingDatabaseFile.length() <= 0L) {
                    throw new IOException("Staged import database file is empty");
                }

                // Stage 2: SQLite integrity & supported schema version check [21..27].
                validator.validate(stagingDatabaseFile);

                // Stage 3: Open staging database through Room to execute & validate v21..v27 migrations
                // and collapse WAL pages cleanly into the single staged .db file.
                DatabaseHandle stagingHandle = stagingOpener.openStaging(stagingDatabaseName);
                try {
                    stagingHandle.ensureWritable();
                    stagingHandle.checkpointFull();
                } finally {
                    stagingHandle.close();
                }
                deleteSidecars(stagingDatabaseFile);

                // Stage 4: Under exclusive manager lock, checkpoint live DB, close it, move live DB to
                // .rollback, move staged DB into live path, reopen & verify — rolling back automatically
                // on any swap or post-swap reopen failure without ever deleting an unmoved original DB.
                final boolean[] hadOriginalLive = {false};
                final boolean[] movedLiveToRollback = {false};
                final boolean[] movedStagingToLive = {false};
                long newGeneration = databaseManager.replaceDatabase(new ChiyoDatabaseManager.ExclusiveReplacement() {
                    @Override
                    public void beforeClose(@Nullable DatabaseHandle activeHandle) throws IOException {
                        if (activeHandle != null) {
                            activeHandle.checkpointFull();
                        }
                    }

                    @Override
                    public void swapWhileClosed() throws IOException {
                        hadOriginalLive[0] = liveDatabaseFile.exists();
                        deleteSidecars(liveDatabaseFile);
                        if (hadOriginalLive[0]) {
                            fileOps.atomicMove(liveDatabaseFile, rollbackFile);
                            movedLiveToRollback[0] = true;
                        }
                        fileOps.atomicMove(stagingDatabaseFile, liveDatabaseFile);
                        movedStagingToLive[0] = true;
                    }

                    @Override
                    public void verifyReopened(@NonNull DatabaseHandle newHandle) throws IOException {
                        postSwapVerifier.verify(newHandle);
                    }

                    @Override
                    public void rollbackWhileClosed() throws IOException {
                        if (movedStagingToLive[0]) {
                            // Live path holds the unverified candidate; only discard it if we either
                            // had no prior DB or have a verified rollback copy on disk.
                            if (hadOriginalLive[0] && (!movedLiveToRollback[0] || !rollbackFile.exists())) {
                                throw new IOException("Rollback copy missing; refusing to delete live database");
                            }
                            cleanupDatabaseAndSidecars(liveDatabaseFile);
                            if (hadOriginalLive[0]) {
                                fileOps.atomicMove(rollbackFile, liveDatabaseFile);
                            }
                            return;
                        }

                        if (movedLiveToRollback[0]) {
                            // First move succeeded; second move (staging -> live) failed.
                            if (!rollbackFile.exists()) {
                                throw new IOException("Rollback copy missing after first move; refusing destructive cleanup");
                            }
                            if (liveDatabaseFile.exists()) {
                                cleanupDatabaseAndSidecars(liveDatabaseFile);
                            } else {
                                deleteSidecars(liveDatabaseFile);
                            }
                            fileOps.atomicMove(rollbackFile, liveDatabaseFile);
                            return;
                        }

                        // Failure happened before or during the first move (live -> rollback).
                        // Never delete an untouched original liveDatabaseFile!
                        boolean liveExists = liveDatabaseFile.exists();
                        boolean rollbackExists = rollbackFile.exists();
                        if (liveExists && rollbackExists) {
                            throw new IOException("Indeterminate first-move state: both live and rollback exist");
                        }
                        if (!liveExists && rollbackExists) {
                            deleteSidecars(liveDatabaseFile);
                            fileOps.atomicMove(rollbackFile, liveDatabaseFile);
                            return;
                        }
                        if (hadOriginalLive[0] && !liveExists) {
                            throw new IOException("Original live database disappeared during failed first move");
                        }
                        // Original live database is still untouched at liveDatabaseFile (or no live DB existed).
                    }

                    @Override
                    public void verifyRolledBack(@NonNull DatabaseHandle restoredHandle) throws IOException {
                        if (hadOriginalLive[0] && !liveDatabaseFile.isFile()) {
                            throw new IOException("Original live database file missing after rollback");
                        }
                        restoredHandle.ensureWritable();
                    }
                }, ChiyoDatabaseManager.LifecycleEvent.REPLACED);

                // Only remove rollback copy AFTER the replacement database has reopened and verified!
                try {
                    fileOps.deleteIfExists(rollbackFile);
                } catch (IOException ignored) {
                    rollbackFile.deleteOnExit();
                }
                return newGeneration;
            } finally {
                cleanupDatabaseAndSidecarsQuietly(stagingDatabaseFile);
            }
        }
    }

    /**
     * Wipes the entire shared physical database across all accounts under exclusive lock and
     * immediately reopens a fresh empty database.
     */
    public long cleanAllDatabaseFiles() throws IOException {
        synchronized (maintenanceLock) {
            return databaseManager.replaceDatabase(new ChiyoDatabaseManager.ExclusiveReplacement() {
                @Override
                public void swapWhileClosed() throws IOException {
                    cleanupDatabaseAndSidecars(liveDatabaseFile);
                }
            }, ChiyoDatabaseManager.LifecycleEvent.CLEANED);
        }
    }

    public long getDatabaseSizeBytes() {
        long size = 0L;
        if (liveDatabaseFile.isFile()) {
            size += liveDatabaseFile.length();
        }
        for (String suffix : SIDECAR_SUFFIXES) {
            File sidecar = new File(liveDatabaseFile.getAbsolutePath() + suffix);
            if (sidecar.isFile()) {
                size += sidecar.length();
            }
        }
        return size;
    }

    public static void validateSqliteDatabaseFile(@NonNull File importFile) throws IOException {
        if (!importFile.isFile() || importFile.length() <= 0L) {
            throw new IOException("Database file does not exist or is empty");
        }
        try (SQLiteDatabase imported = SQLiteDatabase.openDatabase(
                importFile.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY)) {
            if (!imported.isDatabaseIntegrityOk()) {
                throw new IOException("Database integrity check failed");
            }
            int version = imported.getVersion();
            if (version < ChiyoDatabaseConstants.MIN_SUPPORTED_VERSION || version > ChiyoDatabaseConstants.VERSION) {
                throw new IOException("Unsupported database version: " + version);
            }
        } catch (IOException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new IOException("Invalid SQLite database file", e);
        }
    }

    private static void defaultVerifyReopened(@NonNull DatabaseHandle handle) throws IOException {
        handle.ensureWritable();
        try {
            if (handle.deletedMessageDao() != null) {
                handle.deletedMessageDao().countAllReactions();
            }
            if (handle.lastSeenDao() != null) {
                handle.lastSeenDao().countAll();
            }
        } catch (RuntimeException e) {
            throw new IOException("Reopened database verification query failed", e);
        }
    }

    private void deleteSidecars(@NonNull File baseFile) throws IOException {
        for (String suffix : SIDECAR_SUFFIXES) {
            fileOps.deleteIfExists(new File(baseFile.getAbsolutePath() + suffix));
        }
    }

    private void cleanupDatabaseAndSidecars(@NonNull File baseFile) throws IOException {
        deleteSidecars(baseFile);
        fileOps.deleteIfExists(baseFile);
    }

    private void cleanupDatabaseAndSidecarsQuietly(@NonNull File baseFile) {
        try {
            cleanupDatabaseAndSidecars(baseFile);
        } catch (IOException ignored) {
        }
    }

    public static final FileOperations DEFAULT_FILE_OPERATIONS = new FileOperations() {
        @Override
        public void atomicMove(@NonNull File source, @NonNull File target) throws IOException {
            try {
                Files.move(source.toPath(), target.toPath(),
                        StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                return;
            } catch (IOException ignored) {
                // Fall back to regular replace move if filesystem does not support ATOMIC_MOVE.
            }
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }

        @Override
        public void deleteIfExists(@NonNull File file) throws IOException {
            if (file.exists() && !file.delete()) {
                throw new IOException("Failed to delete file: " + file.getName());
            }
        }

        @Override
        public void copyStreamToFile(@NonNull InputStream source, @NonNull File target) throws IOException {
            try (FileOutputStream out = new FileOutputStream(target)) {
                byte[] buffer = new byte[COPY_BUFFER_SIZE];
                int read;
                while ((read = source.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
                out.flush();
                out.getFD().sync();
            }
        }

        @Override
        public void copyFileToStream(@NonNull File source, @NonNull OutputStream target) throws IOException {
            try (FileInputStream in = new FileInputStream(source)) {
                byte[] buffer = new byte[COPY_BUFFER_SIZE];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    target.write(buffer, 0, read);
                }
                target.flush();
            }
        }
    };
}
