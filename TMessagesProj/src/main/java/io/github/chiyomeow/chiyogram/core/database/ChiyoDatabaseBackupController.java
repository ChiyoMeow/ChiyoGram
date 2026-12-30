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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Objects;
import java.util.UUID;

/**
 * Unified, fail-closed database export, staged import, Room migration verification, crash-safe
 * atomic swap with persisted recovery marker, rollback recovery, and full-database reset controller.
 *
 * <p>Owned strictly by {@code core/database}: performs zero UI, restart, or attachment-directory
 * side effects.
 */
public final class ChiyoDatabaseBackupController {

    private static final String[] SIDECAR_SUFFIXES = {"-journal", "-shm", "-wal"};
    private static final int COPY_BUFFER_SIZE = 16 * 1024;
    public static final String ROLLBACK_SUFFIX = ".rollback";
    public static final String SWAP_MARKER_SUFFIX = ".swap-state";
    private static final String RESTORE_TEMP_MARKER = ".restore.tmp.";

    enum SwapPhase {
        PREPARING,
        MOVED_LIVE_TO_ROLLBACK,
        MOVED_STAGING_TO_LIVE,
        COMMITTED,
        RESTORED
    }

    static final class SwapMarker {
        final SwapPhase phase;
        final boolean hadOriginalLive;

        SwapMarker(SwapPhase phase, boolean hadOriginalLive) {
            this.phase = phase;
            this.hadOriginalLive = hadOriginalLive;
        }

        String serialize() {
            return phase.name() + ":" + (hadOriginalLive ? "HAD_LIVE" : "NO_PRIOR") + "\n";
        }

        @Nullable
        static SwapMarker parse(@Nullable String raw) {
            if (raw == null) {
                return null;
            }
            String trimmed = raw.trim();
            if (trimmed.isEmpty()) {
                return null;
            }
            String[] parts = trimmed.split(":");
            if (parts.length != 2) {
                return null;
            }
            SwapPhase parsedPhase;
            try {
                parsedPhase = SwapPhase.valueOf(parts[0]);
            } catch (IllegalArgumentException e) {
                return null;
            }
            boolean hadLive;
            if ("HAD_LIVE".equals(parts[1])) {
                hadLive = true;
            } else if ("NO_PRIOR".equals(parts[1])) {
                hadLive = false;
            } else {
                return null;
            }
            return new SwapMarker(parsedPhase, hadLive);
        }
    }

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
        this.postSwapVerifier = postSwapVerifier != null ? postSwapVerifier : ChiyoDatabaseBackupController::defaultVerifyHandle;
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
                ChiyoDatabaseBackupController::defaultVerifyHandle,
                DEFAULT_FILE_OPERATIONS
        );
    }

    @NonNull
    public static File rollbackFileFor(@NonNull File liveDatabaseFile) {
        return new File(liveDatabaseFile.getAbsolutePath() + ROLLBACK_SUFFIX);
    }

    @NonNull
    public static File swapMarkerFileFor(@NonNull File liveDatabaseFile) {
        return new File(liveDatabaseFile.getAbsolutePath() + SWAP_MARKER_SUFFIX);
    }

    /**
     * Resolves any interrupted previous database swap left on disk before opening Room or starting
     * a new maintenance operation.
     *
     * <p>Covers all five persisted crash/recovery windows ({@code PREPARING},
     * {@code MOVED_LIVE_TO_ROLLBACK}, {@code MOVED_STAGING_TO_LIVE}, {@code COMMITTED},
     * {@code RESTORED}) plus marker-less pre-crash rollback files. Every recovery transition is
     * strictly idempotent across repeated interruptions: rollback copies remain intact until the
     * original live copy is materialized and persisted as {@code RESTORED}, and terminal markers
     * ({@code COMMITTED} / {@code RESTORED}) are never deleted while {@code .rollback} still exists.
     * Whenever on-disk state is ambiguous or corrupted, preserves all surviving files and fails
     * closed by throwing {@link IOException}.
     */
    public static void recoverPendingSwap(
            @NonNull File liveDatabaseFile,
            @NonNull File stagingDatabaseFile,
            @NonNull FileOperations fileOps
    ) throws IOException {
        Objects.requireNonNull(liveDatabaseFile, "liveDatabaseFile");
        Objects.requireNonNull(stagingDatabaseFile, "stagingDatabaseFile");
        Objects.requireNonNull(fileOps, "fileOps");

        cleanupStaleTempFilesQuietly(liveDatabaseFile, fileOps);

        File rollbackFile = rollbackFileFor(liveDatabaseFile);
        File markerFile = swapMarkerFileFor(liveDatabaseFile);
        boolean markerExists = markerFile.exists();
        boolean rollbackExists = rollbackFile.exists();
        boolean liveExists = liveDatabaseFile.exists();

        if (!markerExists && !rollbackExists) {
            cleanupDatabaseAndSidecarsQuietly(stagingDatabaseFile, fileOps);
            return;
        }

        if (!markerExists) {
            // Marker-less pre-crash rollback copy on disk.
            if (!liveExists) {
                // Persist recovery phase BEFORE copying rollback -> live so any crash mid-recovery
                // never creates an ambiguous marker-less (live + rollback) pair.
                writeSwapMarker(markerFile, SwapPhase.MOVED_LIVE_TO_ROLLBACK, true, fileOps);
                restoreFromRollbackAndCleanup(
                        liveDatabaseFile, rollbackFile, stagingDatabaseFile, markerFile, fileOps);
                return;
            }
            // Both live and rollback exist with no marker explaining which is authoritative:
            // never delete either copy!
            throw new IOException(
                    "Unresolved database rollback copy exists alongside live database without swap marker; preserving both copies");
        }

        SwapMarker marker = readSwapMarker(markerFile);
        if (marker == null) {
            throw new IOException("Corrupt database swap state marker; preserving all database files");
        }

        switch (marker.phase) {
            case COMMITTED:
                if (!liveExists) {
                    throw new IOException(
                            "Committed swap marker found but live database is missing; preserving rollback file");
                }
                finalizeTerminalArtifacts(rollbackFile, stagingDatabaseFile, markerFile, fileOps);
                return;

            case RESTORED:
                if (marker.hadOriginalLive) {
                    if (!liveExists) {
                        if (rollbackExists) {
                            restoreFromRollbackAndCleanup(
                                    liveDatabaseFile, rollbackFile, stagingDatabaseFile, markerFile, fileOps);
                            return;
                        }
                        throw new IOException(
                                "Restored swap marker found but both live and rollback databases are missing");
                    }
                    finalizeTerminalArtifacts(rollbackFile, stagingDatabaseFile, markerFile, fileOps);
                    return;
                }
                if (liveExists) {
                    throw new IOException(
                            "Restored no-prior swap marker found alongside unexpected live database; preserving files");
                }
                finalizeTerminalArtifacts(rollbackFile, stagingDatabaseFile, markerFile, fileOps);
                return;

            case MOVED_STAGING_TO_LIVE:
                if (marker.hadOriginalLive) {
                    if (!rollbackExists) {
                        throw new IOException(
                                "Unverified candidate database found without rollback copy; preserving live database");
                    }
                    restoreFromRollbackAndCleanup(
                            liveDatabaseFile, rollbackFile, stagingDatabaseFile, markerFile, fileOps);
                    return;
                }
                if (liveExists) {
                    cleanupDatabaseAndSidecars(liveDatabaseFile, fileOps);
                    if (liveDatabaseFile.exists()) {
                        throw new IOException("Failed to remove unverified candidate database");
                    }
                } else {
                    deleteSidecars(liveDatabaseFile, fileOps);
                }
                writeSwapMarker(markerFile, SwapPhase.RESTORED, false, fileOps);
                finalizeTerminalArtifacts(rollbackFile, stagingDatabaseFile, markerFile, fileOps);
                return;

            case MOVED_LIVE_TO_ROLLBACK:
                if (!rollbackExists) {
                    if (marker.hadOriginalLive) {
                        throw new IOException(
                                "Interrupted swap marker MOVED_LIVE_TO_ROLLBACK without rollback copy; preserving remaining files");
                    }
                    cleanupDatabaseAndSidecarsQuietly(stagingDatabaseFile, fileOps);
                    fileOps.deleteIfExists(markerFile);
                    return;
                }
                restoreFromRollbackAndCleanup(
                        liveDatabaseFile, rollbackFile, stagingDatabaseFile, markerFile, fileOps);
                return;

            case PREPARING:
                if (liveExists && rollbackExists) {
                    throw new IOException(
                            "Ambiguous PREPARING swap state: both live and rollback exist; preserving both copies");
                }
                if (!liveExists && rollbackExists) {
                    // First move (live -> rollback) completed before marker advanced; record
                    // MOVED_LIVE_TO_ROLLBACK before copying rollback -> live so a crash before
                    // writing RESTORED never collides with PREPARING's dual-file ambiguity check.
                    writeSwapMarker(markerFile, SwapPhase.MOVED_LIVE_TO_ROLLBACK, true, fileOps);
                    restoreFromRollbackAndCleanup(
                            liveDatabaseFile, rollbackFile, stagingDatabaseFile, markerFile, fileOps);
                    return;
                }
                if (marker.hadOriginalLive && !liveExists) {
                    throw new IOException(
                            "Interrupted PREPARING swap state with missing live and rollback files");
                }
                cleanupDatabaseAndSidecarsQuietly(stagingDatabaseFile, fileOps);
                fileOps.deleteIfExists(markerFile);
                return;

            default:
                throw new IOException("Unsupported swap marker phase: " + marker.phase);
        }
    }

    /**
     * Ensures any interrupted prior swap is safely recovered under exclusive database manager lock
     * before beginning a new maintenance operation.
     */
    public void recoverPendingSwapIfNeeded() throws IOException {
        synchronized (maintenanceLock) {
            recoverPendingSwapUnderManagerLocked();
        }
    }

    private void recoverPendingSwapUnderManagerLocked() throws IOException {
        File rollbackFile = rollbackFileFor(liveDatabaseFile);
        File markerFile = swapMarkerFileFor(liveDatabaseFile);
        if (!markerFile.exists() && !rollbackFile.exists()) {
            return;
        }
        databaseManager.recoverWhileClosed(
                () -> recoverPendingSwap(liveDatabaseFile, stagingDatabaseFile, fileOps));
    }

    /**
     * Checkpoints the live WAL database under exclusive lock and exports a consistent snapshot
     * atomically into {@code destinationFile}.
     */
    public void exportToFile(@NonNull File destinationFile) throws IOException {
        Objects.requireNonNull(destinationFile, "destinationFile");
        synchronized (maintenanceLock) {
            recoverPendingSwapUnderManagerLocked();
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
            recoverPendingSwapUnderManagerLocked();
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
     * crash-safe atomic swap, verification, and rollback-recovery pipeline.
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
     * validation, Room migration, crash-safe atomic swap, verification, and rollback-recovery pipeline.
     */
    public long importFromStream(@NonNull InputStream source) throws IOException {
        Objects.requireNonNull(source, "source");
        synchronized (maintenanceLock) {
            // Stage 0: recover any interrupted previous swap BEFORE touching staging or rollback!
            recoverPendingSwapUnderManagerLocked();

            File rollbackFile = rollbackFileFor(liveDatabaseFile);
            File markerFile = swapMarkerFileFor(liveDatabaseFile);
            cleanupDatabaseAndSidecarsQuietly(stagingDatabaseFile, fileOps);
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

                // Stage 3: Open staging database through Room to execute & validate v21..v27 migrations,
                // verify all 5 business tables BEFORE touching live DB, and collapse WAL pages cleanly.
                DatabaseHandle stagingHandle = stagingOpener.openStaging(stagingDatabaseName);
                try {
                    defaultVerifyHandle(stagingHandle);
                    stagingHandle.checkpointFull();
                } finally {
                    stagingHandle.close();
                }
                deleteSidecars(stagingDatabaseFile, fileOps);

                // Stage 4: Under exclusive manager lock, persist swap phase markers across each
                // transition so both in-process failures and hard process kills recover losslessly.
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
                        if (rollbackFile.exists() || markerFile.exists()) {
                            throw new IOException("Unexpected pre-existing rollback or swap marker before swap");
                        }
                        hadOriginalLive[0] = liveDatabaseFile.exists();
                        writeSwapMarker(markerFile, SwapPhase.PREPARING, hadOriginalLive[0], fileOps);
                        deleteSidecars(liveDatabaseFile, fileOps);
                        if (hadOriginalLive[0]) {
                            fileOps.atomicMove(liveDatabaseFile, rollbackFile);
                            movedLiveToRollback[0] = true;
                            writeSwapMarker(markerFile, SwapPhase.MOVED_LIVE_TO_ROLLBACK, true, fileOps);
                        }
                        fileOps.atomicMove(stagingDatabaseFile, liveDatabaseFile);
                        movedStagingToLive[0] = true;
                        writeSwapMarker(markerFile, SwapPhase.MOVED_STAGING_TO_LIVE, hadOriginalLive[0], fileOps);
                    }

                    @Override
                    public void verifyReopened(@NonNull DatabaseHandle newHandle) throws IOException {
                        postSwapVerifier.verify(newHandle);
                        writeSwapMarker(markerFile, SwapPhase.COMMITTED, hadOriginalLive[0], fileOps);
                    }

                    @Override
                    public void rollbackWhileClosed() throws IOException {
                        if (movedStagingToLive[0]) {
                            if (hadOriginalLive[0]) {
                                if (!movedLiveToRollback[0] || !rollbackFile.exists()) {
                                    throw new IOException("Rollback copy missing; refusing to delete live database");
                                }
                                restoreFromRollbackAndCleanup(
                                        liveDatabaseFile, rollbackFile, stagingDatabaseFile, markerFile, fileOps);
                                return;
                            }
                            cleanupDatabaseAndSidecars(liveDatabaseFile, fileOps);
                            if (liveDatabaseFile.exists()) {
                                throw new IOException("Failed to remove unverified candidate database");
                            }
                            writeSwapMarker(markerFile, SwapPhase.RESTORED, false, fileOps);
                            finalizeTerminalArtifacts(rollbackFile, stagingDatabaseFile, markerFile, fileOps);
                            return;
                        }

                        if (movedLiveToRollback[0]) {
                            if (!rollbackFile.exists()) {
                                throw new IOException("Rollback copy missing after first move; refusing destructive cleanup");
                            }
                            restoreFromRollbackAndCleanup(
                                    liveDatabaseFile, rollbackFile, stagingDatabaseFile, markerFile, fileOps);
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
                            writeSwapMarker(markerFile, SwapPhase.MOVED_LIVE_TO_ROLLBACK, true, fileOps);
                            restoreFromRollbackAndCleanup(
                                    liveDatabaseFile, rollbackFile, stagingDatabaseFile, markerFile, fileOps);
                            return;
                        }
                        if (hadOriginalLive[0] && !liveExists) {
                            throw new IOException("Original live database disappeared during failed first move");
                        }
                        fileOps.deleteIfExists(markerFile);
                    }

                    @Override
                    public void verifyRolledBack(@NonNull DatabaseHandle restoredHandle) throws IOException {
                        if (hadOriginalLive[0] && !liveDatabaseFile.isFile()) {
                            throw new IOException("Original live database file missing after rollback");
                        }
                        restoredHandle.ensureWritable();
                    }
                }, ChiyoDatabaseManager.LifecycleEvent.REPLACED);

                // Best-effort post-commit cleanup: NEVER delete COMMITTED marker unless rollbackFile
                // is confirmed absent! If rollback deletion fails, leave COMMITTED marker on disk so
                // the next startup or maintenance operation retries cleanup idempotently.
                cleanupCommittedArtifactsBestEffort(rollbackFile, stagingDatabaseFile, markerFile, fileOps);
                return newGeneration;
            } finally {
                cleanupDatabaseAndSidecarsQuietly(stagingDatabaseFile, fileOps);
            }
        }
    }

    /**
     * Wipes the entire shared physical database across all accounts under exclusive lock and
     * immediately reopens a fresh empty database.
     */
    public long cleanAllDatabaseFiles() throws IOException {
        synchronized (maintenanceLock) {
            recoverPendingSwapUnderManagerLocked();
            return databaseManager.replaceDatabase(new ChiyoDatabaseManager.ExclusiveReplacement() {
                @Override
                public void swapWhileClosed() throws IOException {
                    cleanupDatabaseAndSidecars(liveDatabaseFile, fileOps);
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

    static void defaultVerifyHandle(@NonNull DatabaseHandle handle) throws IOException {
        handle.ensureWritable();
        try {
            if (handle.deletedMessageDao() != null) {
                handle.deletedMessageDao().countAll(0L);
                handle.deletedMessageDao().countAllReactions();
            }
            if (handle.editedMessageDao() != null) {
                handle.editedMessageDao().hasAnyRevisions(0L, 0L, 0);
            }
            if (handle.readReceiptDao() != null) {
                handle.readReceiptDao().countAll(0L);
            }
            if (handle.lastSeenDao() != null) {
                handle.lastSeenDao().countAll();
            }
        } catch (RuntimeException e) {
            throw new IOException("Database table verification query failed", e);
        }
    }

    static void writeSwapMarker(
            @NonNull File markerFile,
            @NonNull SwapPhase phase,
            boolean hadOriginalLive,
            @NonNull FileOperations fileOps
    ) throws IOException {
        File parent = markerFile.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("Failed to create swap marker directory");
        }
        File tmp = new File(parent != null ? parent : markerFile.getAbsoluteFile().getParentFile(),
                markerFile.getName() + ".tmp." + UUID.randomUUID().toString().replace("-", ""));
        byte[] content = new SwapMarker(phase, hadOriginalLive).serialize().getBytes(StandardCharsets.UTF_8);
        boolean moved = false;
        try {
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(content);
                out.flush();
                out.getFD().sync();
            }
            fileOps.atomicMove(tmp, markerFile);
            moved = true;
        } finally {
            if (!moved && tmp.exists()) {
                try {
                    fileOps.deleteIfExists(tmp);
                } catch (IOException ignored) {
                }
            }
        }
    }

    /**
     * Restores the original database from {@code rollbackFile} to {@code liveDatabaseFile} while
     * keeping {@code rollbackFile} intact until {@link SwapPhase#RESTORED} is atomically persisted,
     * then removes {@code rollbackFile} before deleting {@code markerFile}.
     */
    private static void restoreFromRollbackAndCleanup(
            @NonNull File liveDatabaseFile,
            @NonNull File rollbackFile,
            @NonNull File stagingDatabaseFile,
            @NonNull File markerFile,
            @NonNull FileOperations fileOps
    ) throws IOException {
        if (!rollbackFile.isFile()) {
            throw new IOException("Rollback copy missing; refusing destructive recovery");
        }
        if (liveDatabaseFile.exists()) {
            cleanupDatabaseAndSidecars(liveDatabaseFile, fileOps);
            if (liveDatabaseFile.exists()) {
                throw new IOException("Failed to remove stale live database before restore");
            }
        } else {
            deleteSidecars(liveDatabaseFile, fileOps);
        }

        long expectedLength = rollbackFile.length();
        File parent = liveDatabaseFile.getParentFile();
        File restoreTemp = new File(
                parent != null ? parent : liveDatabaseFile.getAbsoluteFile().getParentFile(),
                liveDatabaseFile.getName() + RESTORE_TEMP_MARKER + UUID.randomUUID().toString().replace("-", ""));
        boolean movedToLive = false;
        try {
            try (FileInputStream in = new FileInputStream(rollbackFile)) {
                fileOps.copyStreamToFile(in, restoreTemp);
            }
            if (!restoreTemp.isFile() || restoreTemp.length() != expectedLength) {
                throw new IOException("Restored database copy size mismatch; preserving rollback copy");
            }
            fileOps.atomicMove(restoreTemp, liveDatabaseFile);
            movedToLive = true;
        } finally {
            if (!movedToLive && restoreTemp.exists()) {
                try {
                    fileOps.deleteIfExists(restoreTemp);
                } catch (IOException ignored) {
                }
            }
        }

        if (!liveDatabaseFile.isFile() || liveDatabaseFile.length() != expectedLength) {
            throw new IOException("Restored live database verification failed; preserving rollback copy");
        }
        writeSwapMarker(markerFile, SwapPhase.RESTORED, true, fileOps);
        finalizeTerminalArtifacts(rollbackFile, stagingDatabaseFile, markerFile, fileOps);
    }

    /**
     * Completes cleanup for terminal swap states ({@link SwapPhase#COMMITTED} or
     * {@link SwapPhase#RESTORED}): guarantees {@code markerFile} is NEVER deleted unless
     * {@code rollbackFile} is confirmed absent from disk.
     */
    private static void finalizeTerminalArtifacts(
            @NonNull File rollbackFile,
            @NonNull File stagingDatabaseFile,
            @NonNull File markerFile,
            @NonNull FileOperations fileOps
    ) throws IOException {
        if (rollbackFile.exists()) {
            fileOps.deleteIfExists(rollbackFile);
            if (rollbackFile.exists()) {
                throw new IOException("Failed to remove rollback copy; preserving swap marker for retry");
            }
        }
        cleanupDatabaseAndSidecarsQuietly(stagingDatabaseFile, fileOps);
        fileOps.deleteIfExists(markerFile);
    }

    private static void cleanupCommittedArtifactsBestEffort(
            @NonNull File rollbackFile,
            @NonNull File stagingDatabaseFile,
            @NonNull File markerFile,
            @NonNull FileOperations fileOps
    ) {
        try {
            if (rollbackFile.exists()) {
                fileOps.deleteIfExists(rollbackFile);
            }
        } catch (IOException ignored) {
            // Keep COMMITTED marker on disk so next startup/maintenance retries deleting rollbackFile.
            return;
        }
        if (rollbackFile.exists()) {
            return;
        }
        cleanupDatabaseAndSidecarsQuietly(stagingDatabaseFile, fileOps);
        try {
            fileOps.deleteIfExists(markerFile);
        } catch (IOException ignored) {
            // COMMITTED marker with live present and rollback absent will be cleaned on next recovery.
        }
    }

    private static void cleanupStaleTempFilesQuietly(
            @NonNull File liveDatabaseFile,
            @NonNull FileOperations fileOps
    ) {
        File parent = liveDatabaseFile.getParentFile();
        if (parent == null || !parent.isDirectory()) {
            return;
        }
        String restorePrefix = liveDatabaseFile.getName() + RESTORE_TEMP_MARKER;
        String markerTempPrefix = swapMarkerFileFor(liveDatabaseFile).getName() + ".tmp.";
        File[] children = parent.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            if (child == null || !child.isFile()) {
                continue;
            }
            String name = child.getName();
            if (name.startsWith(restorePrefix) || name.startsWith(markerTempPrefix)) {
                try {
                    fileOps.deleteIfExists(child);
                } catch (IOException ignored) {
                }
            }
        }
    }

    @Nullable
    static SwapMarker readSwapMarker(@NonNull File markerFile) throws IOException {
        if (!markerFile.isFile()) {
            return null;
        }
        byte[] bytes = Files.readAllBytes(markerFile.toPath());
        return SwapMarker.parse(new String(bytes, StandardCharsets.UTF_8));
    }

    private static void deleteSidecars(@NonNull File baseFile, @NonNull FileOperations fileOps) throws IOException {
        for (String suffix : SIDECAR_SUFFIXES) {
            fileOps.deleteIfExists(new File(baseFile.getAbsolutePath() + suffix));
        }
    }

    private static void cleanupDatabaseAndSidecars(@NonNull File baseFile, @NonNull FileOperations fileOps) throws IOException {
        deleteSidecars(baseFile, fileOps);
        fileOps.deleteIfExists(baseFile);
    }

    private static void cleanupDatabaseAndSidecarsQuietly(@NonNull File baseFile, @NonNull FileOperations fileOps) {
        try {
            cleanupDatabaseAndSidecars(baseFile, fileOps);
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
