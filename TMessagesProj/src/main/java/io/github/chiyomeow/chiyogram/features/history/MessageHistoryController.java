package io.github.chiyomeow.chiyogram.features.history;

import android.os.Environment;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLRPC;
import org.telegram.tlgen.*;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import io.github.chiyomeow.chiyogram.core.config.ConfigStore;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.core.database.ChiyoDatabaseManager;
import io.github.chiyomeow.chiyogram.core.database.DatabaseHandle;
import io.github.chiyomeow.chiyogram.core.database.DatabaseUnavailableException;
import io.github.chiyomeow.chiyogram.core.database.dao.DeletedMessageDao;
import io.github.chiyomeow.chiyogram.core.database.dao.EditedMessageDao;
import io.github.chiyomeow.chiyogram.core.database.dao.LastSeenDao;
import io.github.chiyomeow.chiyogram.core.database.dao.ReadReceiptDao;
import io.github.chiyomeow.chiyogram.core.database.entities.DeletedMessage;
import io.github.chiyomeow.chiyogram.core.database.entities.DeletedMessageFull;
import io.github.chiyomeow.chiyogram.core.database.entities.DeletedMessageReaction;
import io.github.chiyomeow.chiyogram.core.database.entities.EditedMessage;
import io.github.chiyomeow.chiyogram.utils.FileUtils;

/**
 * Coordinates deleted-message and edit-revision capture, transactional cleanup, attachment
 * lifecycle management, and per-account / all-accounts resets via {@link ChiyoDatabaseManager}.
 */
public final class MessageHistoryController implements DeletedMessageReadStore {
    public static final String DEFAULT_ATTACHMENTS_SUBFOLDER = HistoryConfig.DEFAULT_ATTACHMENTS_SUBFOLDER;
    public static final int MEDIA_PATH_QUERY_BATCH_SIZE = 400;

    private static volatile boolean lruCleanupScheduled;
    private static volatile MessageHistoryController instance;
    private static volatile LongConsumer accountCleanedListener;
    private static final ReentrantReadWriteLock SHARED_ATTACHMENT_IO_LOCK = new ReentrantReadWriteLock(true);
    private static final ReentrantReadWriteLock QUARANTINE_STORE_LOCK = new ReentrantReadWriteLock(true);

    public interface AttachmentCleanupFileOps {
        boolean renameDirectory(@NonNull File source, @NonNull File target);

        boolean deleteEntry(@NonNull File entry);
    }

    public static final AttachmentCleanupFileOps DEFAULT_ATTACHMENT_FILE_OPS = new AttachmentCleanupFileOps() {
        @Override
        public boolean renameDirectory(@NonNull File source, @NonNull File target) {
            return source.renameTo(target);
        }

        @Override
        public boolean deleteEntry(@NonNull File entry) {
            return entry.delete();
        }
    };

    private static final Pattern QUARANTINE_NAME_PATTERN =
            Pattern.compile("^\\..+\\.cleanup\\.[0-9a-f]{32}$");

    /**
     * Durable ownership record for a quarantined attachment directory created by
     * {@link #cleanAllDetailed()}.
     */
    public static final class QuarantineRecord {
        public final String quarantinePath;
        public final String expectedParentPath;

        public QuarantineRecord(@NonNull String quarantinePath, @NonNull String expectedParentPath) {
            this.quarantinePath = Objects.requireNonNull(quarantinePath, "quarantinePath");
            this.expectedParentPath = Objects.requireNonNull(expectedParentPath, "expectedParentPath");
        }
    }

    /**
     * Persistence abstraction for surviving quarantined attachment directories across app restarts.
     */
    public interface PendingQuarantineStore {
        @NonNull
        List<QuarantineRecord> load();

        void save(@NonNull List<QuarantineRecord> records);
    }

    public static final class InMemoryQuarantineStore implements PendingQuarantineStore {
        private final List<QuarantineRecord> records = new ArrayList<>();

        @NonNull
        @Override
        public synchronized List<QuarantineRecord> load() {
            return new ArrayList<>(records);
        }

        @Override
        public synchronized void save(@NonNull List<QuarantineRecord> updated) {
            records.clear();
            records.addAll(updated);
        }
    }

    public enum DecodedQuarantineState {
        ABSENT,
        EMPTY,
        RECORDS,
        CORRUPT
    }

    public static final class DecodedQuarantines {
        @NonNull
        public final DecodedQuarantineState state;
        @NonNull
        public final List<QuarantineRecord> records;
        public final int corruptEntries;
        @Nullable
        public final String errorDetail;

        private DecodedQuarantines(
                @NonNull DecodedQuarantineState state,
                @NonNull List<QuarantineRecord> records,
                int corruptEntries,
                @Nullable String errorDetail
        ) {
            this.state = state;
            this.records = Collections.unmodifiableList(new ArrayList<>(records));
            this.corruptEntries = corruptEntries;
            this.errorDetail = errorDetail;
        }

        @NonNull
        public static DecodedQuarantines absent() {
            return new DecodedQuarantines(DecodedQuarantineState.ABSENT, Collections.emptyList(), 0, null);
        }

        @NonNull
        public static DecodedQuarantines empty() {
            return new DecodedQuarantines(DecodedQuarantineState.EMPTY, Collections.emptyList(), 0, null);
        }

        @NonNull
        public static DecodedQuarantines records(@NonNull List<QuarantineRecord> records) {
            return new DecodedQuarantines(DecodedQuarantineState.RECORDS, records, 0, null);
        }

        @NonNull
        public static DecodedQuarantines corrupt(
                @NonNull List<QuarantineRecord> validRecords,
                int corruptEntries,
                @NonNull String errorDetail
        ) {
            return new DecodedQuarantines(
                    DecodedQuarantineState.CORRUPT,
                    validRecords,
                    Math.max(1, corruptEntries),
                    errorDetail
            );
        }
    }

    /**
     * Raised when persisted quarantine metadata is malformed, wrong-typed, or contains invalid
     * entries so callers fail closed without overwriting raw state.
     */
    public static final class QuarantineCorruptException extends RuntimeException {
        @Nullable
        private final DecodedQuarantines decodedQuarantines;

        public QuarantineCorruptException(
                @NonNull String message,
                @Nullable DecodedQuarantines decodedQuarantines
        ) {
            super(message);
            this.decodedQuarantines = decodedQuarantines;
        }

        @Nullable
        public DecodedQuarantines getDecodedQuarantines() {
            return decodedQuarantines;
        }
    }

    public static final class ConfigBackedQuarantineStore implements PendingQuarantineStore {
        @NonNull
        @Override
        public List<QuarantineRecord> load() {
            QUARANTINE_STORE_LOCK.writeLock().lock();
            try {
                ConfigStore maintenance = ConfigStores.get(ConfigStores.STORE_MAINTENANCE);
                DecodedQuarantines primary = readQuarantineStore(
                        maintenance, HistoryConfig.KEY_PENDING_ATTACHMENT_QUARANTINES);
                if (primary.state == DecodedQuarantineState.CORRUPT) {
                    throw new QuarantineCorruptException(
                            "Corrupt quarantine records in " + ConfigStores.STORE_MAINTENANCE
                                    + ": " + primary.errorDetail,
                            primary);
                }

                // Seamlessly migrate any legacy Phase 6B.1 records that were written to nkmrcfg.
                ConfigStore legacyMain = ConfigStores.get(ConfigStores.STORE_MAIN);
                DecodedQuarantines legacy = readQuarantineStore(
                        legacyMain, HistoryConfig.KEY_PENDING_ATTACHMENT_QUARANTINES);
                if (legacy.state == DecodedQuarantineState.CORRUPT) {
                    List<QuarantineRecord> combinedValid = mergeUniqueRecords(primary.records, legacy.records);
                    DecodedQuarantines combined = DecodedQuarantines.corrupt(
                            combinedValid, legacy.corruptEntries,
                            legacy.errorDetail != null ? legacy.errorDetail : "corrupt legacy quarantine");
                    throw new QuarantineCorruptException(
                            "Corrupt legacy quarantine records in " + ConfigStores.STORE_MAIN
                                    + ": " + legacy.errorDetail,
                            combined);
                }
                if (legacy.state == DecodedQuarantineState.RECORDS) {
                    List<QuarantineRecord> merged = mergeUniqueRecords(primary.records, legacy.records);
                    if (!maintenance.putStringCommit(
                            HistoryConfig.KEY_PENDING_ATTACHMENT_QUARANTINES,
                            encodeQuarantineRecords(merged))) {
                        throw new IllegalStateException("Failed to migrate legacy quarantine records");
                    }
                    legacyMain.removeCommit(HistoryConfig.KEY_PENDING_ATTACHMENT_QUARANTINES);
                    return merged;
                }
                if (legacy.state == DecodedQuarantineState.EMPTY) {
                    legacyMain.removeCommit(HistoryConfig.KEY_PENDING_ATTACHMENT_QUARANTINES);
                }
                return new ArrayList<>(primary.records);
            } finally {
                QUARANTINE_STORE_LOCK.writeLock().unlock();
            }
        }

        @Override
        public void save(@NonNull List<QuarantineRecord> records) {
            QUARANTINE_STORE_LOCK.writeLock().lock();
            try {
                ConfigStore maintenance = ConfigStores.get(ConfigStores.STORE_MAINTENANCE);
                String encoded = encodeQuarantineRecords(records);
                boolean committed = encoded.isEmpty()
                        ? maintenance.removeCommit(HistoryConfig.KEY_PENDING_ATTACHMENT_QUARANTINES)
                        : maintenance.putStringCommit(HistoryConfig.KEY_PENDING_ATTACHMENT_QUARANTINES, encoded);
                if (!committed) {
                    throw new IllegalStateException("Failed to commit pending attachment quarantines");
                }
            } finally {
                QUARANTINE_STORE_LOCK.writeLock().unlock();
            }
        }

        /**
         * Idempotently migrates any legacy Phase 6B.1 quarantine records stored in {@code nkmrcfg}
         * into {@code chiyogram_maintenance} before {@code nkmrcfg} is cleared during settings reset.
         * Never removes the legacy key unless the merged records are durably committed to
         * {@code chiyogram_maintenance}; throws on corruption or commit failure.
         */
        static boolean migrateLegacyIfPresent() {
            QUARANTINE_STORE_LOCK.writeLock().lock();
            try {
                ConfigStore legacyMain = ConfigStores.get(ConfigStores.STORE_MAIN);
                DecodedQuarantines legacy = readQuarantineStore(
                        legacyMain, HistoryConfig.KEY_PENDING_ATTACHMENT_QUARANTINES);
                if (legacy.state == DecodedQuarantineState.ABSENT) {
                    return true;
                }
                if (legacy.state == DecodedQuarantineState.CORRUPT) {
                    throw new QuarantineCorruptException(
                            "Corrupt legacy quarantine records in " + ConfigStores.STORE_MAIN
                                    + ": " + legacy.errorDetail,
                            legacy);
                }
                if (legacy.state == DecodedQuarantineState.EMPTY) {
                    legacyMain.removeCommit(HistoryConfig.KEY_PENDING_ATTACHMENT_QUARANTINES);
                    return true;
                }
                ConfigStore maintenance = ConfigStores.get(ConfigStores.STORE_MAINTENANCE);
                DecodedQuarantines primary = readQuarantineStore(
                        maintenance, HistoryConfig.KEY_PENDING_ATTACHMENT_QUARANTINES);
                if (primary.state == DecodedQuarantineState.CORRUPT) {
                    throw new QuarantineCorruptException(
                            "Cannot merge legacy quarantine records into corrupt "
                                    + ConfigStores.STORE_MAINTENANCE + ": " + primary.errorDetail,
                            primary);
                }
                List<QuarantineRecord> merged = mergeUniqueRecords(primary.records, legacy.records);
                if (!maintenance.putStringCommit(
                        HistoryConfig.KEY_PENDING_ATTACHMENT_QUARANTINES,
                        encodeQuarantineRecords(merged))) {
                    throw new IllegalStateException("Failed to commit migrated quarantine records");
                }
                legacyMain.removeCommit(HistoryConfig.KEY_PENDING_ATTACHMENT_QUARANTINES);
                return true;
            } finally {
                QUARANTINE_STORE_LOCK.writeLock().unlock();
            }
        }
    }

    private static final class QuarantineLoadResult {
        final boolean ok;
        final boolean corrupt;
        final List<QuarantineRecord> records;
        @Nullable
        final String errorDetail;

        private QuarantineLoadResult(
                boolean ok,
                boolean corrupt,
                @NonNull List<QuarantineRecord> records,
                @Nullable String errorDetail
        ) {
            this.ok = ok;
            this.corrupt = corrupt;
            this.records = records;
            this.errorDetail = errorDetail;
        }

        static QuarantineLoadResult success(@NonNull List<QuarantineRecord> records) {
            return new QuarantineLoadResult(true, false, records, null);
        }

        static QuarantineLoadResult corrupt(
                @NonNull List<QuarantineRecord> partialValidRecords,
                @Nullable String errorDetail
        ) {
            return new QuarantineLoadResult(false, true, partialValidRecords, errorDetail);
        }

        static QuarantineLoadResult failed(@Nullable String errorDetail) {
            return new QuarantineLoadResult(false, false, Collections.emptyList(), errorDetail);
        }
    }

    private final ChiyoDatabaseManager databaseManager;
    private final Supplier<File> attachmentsDirSupplier;
    private final Consumer<Runnable> cleanupExecutor;
    private final BooleanSupplier allDatabaseCleaner;
    private final AttachmentCleanupFileOps attachmentFileOps;
    private final PendingQuarantineStore quarantineStore;
    private final ReentrantReadWriteLock attachmentIoLock;
    private final List<PendingAttachmentCleanup> pendingSnapshots = new ArrayList<>();

    /**
     * Executes {@code action} while holding the shared attachment cleanup write lock so external
     * store-maintenance flows (such as settings reset) cannot race with attachment quarantine ops.
     */
    public static boolean runWithAttachmentWriteLock(@NonNull BooleanSupplier action) {
        Objects.requireNonNull(action, "action");
        SHARED_ATTACHMENT_IO_LOCK.writeLock().lock();
        try {
            return action.getAsBoolean();
        } finally {
            SHARED_ATTACHMENT_IO_LOCK.writeLock().unlock();
        }
    }

    /**
     * Ensures any legacy Phase 6B.1 quarantine records in {@code nkmrcfg} are durably migrated
     * into {@code chiyogram_maintenance} under the same attachment write lock used by cleanup jobs.
     *
     * @return {@code true} if no legacy records existed or migration committed durably;
     *         {@code false} if legacy/maintenance data is corrupt or persistence failed.
     */
    public static boolean migrateLegacyPendingQuarantinesSync() {
        return runWithAttachmentWriteLock(() -> {
            try {
                return ConfigBackedQuarantineStore.migrateLegacyIfPresent();
            } catch (RuntimeException e) {
                FileLog.e("migrateLegacyPendingQuarantinesSync", e);
                return false;
            }
        });
    }

    public static void setAccountCleanedListener(@Nullable LongConsumer listener) {
        accountCleanedListener = listener;
    }

    public static String sanitizeAttachmentsSubfolder(String raw) {
        return HistoryConfig.sanitizeAttachmentsSubfolder(raw);
    }

    public static String getAttachmentsSubfolder() {
        return HistoryConfig.sanitizeAttachmentsSubfolder(HistoryConfig.AYU_ATTACHMENTS_SUBFOLDER.get());
    }

    public static File getAttachmentsPath() {
        String appFolder = HistoryConstants.getAppSaveFolderName();
        return new File(new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), appFolder), getAttachmentsSubfolder());
    }

    public static void enforceAttachmentsSizeLimitAsync() {
        if (lruCleanupScheduled) {
            return;
        }
        lruCleanupScheduled = true;
        Utilities.globalQueue.postRunnable(() -> {
            lruCleanupScheduled = false;
            enforceAttachmentsSizeLimit();
        }, 1000);
    }

    public static void enforceAttachmentsSizeLimit() {
        int maxMb = HistoryConfig.AYU_ATTACHMENTS_MAX_SIZE_MB.get();
        if (maxMb <= 0) {
            return;
        }
        long maxBytes = maxMb * 1024L * 1024L;
        File dir = getAttachmentsPath();
        if (!dir.exists() || !dir.isDirectory()) {
            return;
        }
        try {
            ArrayList<File> files = new ArrayList<>();
            long totalBytes = collectFiles(dir, files);
            if (totalBytes <= maxBytes) {
                return;
            }
            files.sort(Comparator.comparingLong(File::lastModified));
            for (File f : files) {
                if (totalBytes <= maxBytes) {
                    break;
                }
                long len = f.length();
                if (f.delete()) {
                    totalBytes -= len;
                }
            }
        } catch (Exception e) {
            FileLog.e("enforceAttachmentsSizeLimit", e);
        }
    }

    private static long collectFiles(File dir, List<File> out) {
        long total = 0;
        File[] children = dir.listFiles();
        if (children == null) {
            return 0;
        }
        for (File child : children) {
            if (child == null) {
                continue;
            }
            if (child.isDirectory()) {
                total += collectFiles(child, out);
            } else if (!".nomedia".equals(child.getName())) {
                out.add(child);
                total += child.length();
            }
        }
        return total;
    }

    private MessageHistoryController() {
        this.databaseManager = HistoryDatabaseActions.getDatabaseManager();
        this.attachmentsDirSupplier = MessageHistoryController::getAttachmentsPath;
        this.cleanupExecutor = Utilities.globalQueue::postRunnable;
        this.allDatabaseCleaner = HistoryDatabaseActions::cleanAllDatabaseFiles;
        this.attachmentFileOps = DEFAULT_ATTACHMENT_FILE_OPS;
        this.quarantineStore = new ConfigBackedQuarantineStore();
        this.attachmentIoLock = SHARED_ATTACHMENT_IO_LOCK;
        initializeAttachmentsFolder();
        HistoryExclusionPolicy.Holder.get().preloadAsync();
        enforceAttachmentsSizeLimitAsync();
    }

    private MessageHistoryController(
            ChiyoDatabaseManager databaseManager,
            Supplier<File> attachmentsDirSupplier,
            Consumer<Runnable> cleanupExecutor,
            BooleanSupplier allDatabaseCleaner,
            AttachmentCleanupFileOps attachmentFileOps,
            PendingQuarantineStore quarantineStore
    ) {
        this.databaseManager = databaseManager;
        this.attachmentsDirSupplier = attachmentsDirSupplier;
        this.cleanupExecutor = cleanupExecutor != null ? cleanupExecutor : Runnable::run;
        this.allDatabaseCleaner = allDatabaseCleaner != null ? allDatabaseCleaner : HistoryDatabaseActions::cleanAllDatabaseFiles;
        this.attachmentFileOps = attachmentFileOps != null ? attachmentFileOps : DEFAULT_ATTACHMENT_FILE_OPS;
        this.quarantineStore = quarantineStore != null ? quarantineStore : new InMemoryQuarantineStore();
        this.attachmentIoLock = new ReentrantReadWriteLock(true);
    }

    public static MessageHistoryController createForTesting(
            ChiyoDatabaseManager databaseManager,
            Supplier<File> attachmentsDirSupplier,
            Consumer<Runnable> cleanupExecutor
    ) {
        return new MessageHistoryController(databaseManager, attachmentsDirSupplier, cleanupExecutor, null, DEFAULT_ATTACHMENT_FILE_OPS, new InMemoryQuarantineStore());
    }

    public static MessageHistoryController createForTesting(
            ChiyoDatabaseManager databaseManager,
            Supplier<File> attachmentsDirSupplier,
            Consumer<Runnable> cleanupExecutor,
            BooleanSupplier allDatabaseCleaner
    ) {
        return new MessageHistoryController(databaseManager, attachmentsDirSupplier, cleanupExecutor, allDatabaseCleaner, DEFAULT_ATTACHMENT_FILE_OPS, new InMemoryQuarantineStore());
    }

    public static MessageHistoryController createForTesting(
            ChiyoDatabaseManager databaseManager,
            Supplier<File> attachmentsDirSupplier,
            Consumer<Runnable> cleanupExecutor,
            BooleanSupplier allDatabaseCleaner,
            AttachmentCleanupFileOps attachmentFileOps
    ) {
        return new MessageHistoryController(databaseManager, attachmentsDirSupplier, cleanupExecutor, allDatabaseCleaner, attachmentFileOps, new InMemoryQuarantineStore());
    }

    public static MessageHistoryController createForTesting(
            ChiyoDatabaseManager databaseManager,
            Supplier<File> attachmentsDirSupplier,
            Consumer<Runnable> cleanupExecutor,
            BooleanSupplier allDatabaseCleaner,
            AttachmentCleanupFileOps attachmentFileOps,
            PendingQuarantineStore quarantineStore
    ) {
        return new MessageHistoryController(databaseManager, attachmentsDirSupplier, cleanupExecutor, allDatabaseCleaner, attachmentFileOps, quarantineStore);
    }

    public static MessageHistoryController createForTesting(
            DeletedMessageDao deletedMessageDao,
            EditedMessageDao editedMessageDao
    ) {
        return createForTesting(deletedMessageDao, editedMessageDao, () -> null, Runnable::run, Runnable::run);
    }

    public static MessageHistoryController createForTesting(
            DeletedMessageDao deletedMessageDao,
            EditedMessageDao editedMessageDao,
            Supplier<File> attachmentsDirSupplier
    ) {
        return createForTesting(deletedMessageDao, editedMessageDao, attachmentsDirSupplier, Runnable::run, Runnable::run);
    }

    public static MessageHistoryController createForTesting(
            DeletedMessageDao deletedMessageDao,
            EditedMessageDao editedMessageDao,
            Supplier<File> attachmentsDirSupplier,
            Consumer<Runnable> transactionRunner,
            Consumer<Runnable> cleanupExecutor
    ) {
        Consumer<Runnable> tx = transactionRunner != null ? transactionRunner : Runnable::run;
        ChiyoDatabaseManager testManager = ChiyoDatabaseManager.createForTesting(() -> new DatabaseHandle() {
            @Override
            public DeletedMessageDao deletedMessageDao() {
                return deletedMessageDao;
            }

            @Override
            public EditedMessageDao editedMessageDao() {
                return editedMessageDao;
            }

            @Override
            public LastSeenDao lastSeenDao() {
                return null;
            }

            @Override
            public ReadReceiptDao readReceiptDao() {
                return null;
            }

            @Override
            public void runInTransaction(Runnable body) {
                tx.accept(body);
            }

            @Override
            public void checkpointFull() {
            }

            @Override
            public void ensureWritable() {
            }

            @Override
            public void close() {
            }
        });
        return new MessageHistoryController(testManager, attachmentsDirSupplier, cleanupExecutor, null, DEFAULT_ATTACHMENT_FILE_OPS, new InMemoryQuarantineStore());
    }

    /**
     * Executes an attachment-save critical section (file write through database reference commit)
     * under the shared read lock so concurrent cleanup/retry operations never observe an on-disk
     * file before its database row is committed.
     */
    public void runWithAttachmentSaveLock(@NonNull Runnable saveOperation) {
        Objects.requireNonNull(saveOperation, "saveOperation");
        attachmentIoLock.readLock().lock();
        try {
            saveOperation.run();
        } finally {
            attachmentIoLock.readLock().unlock();
        }
    }

    public static void initializeAttachmentsFolder() {
        initializeAttachmentsFolder(getAttachmentsPath());
    }

    private static void initializeAttachmentsFolder(@Nullable File attachmentsPath) {
        if (attachmentsPath == null) {
            return;
        }
        try {
            File nomediaFile = new File(attachmentsPath, ".nomedia");
            if (attachmentsPath.exists() || attachmentsPath.mkdirs()) {
                AndroidUtilities.createEmptyFile(nomediaFile);
            }
            if (!nomediaFile.exists()) {
                File randomFile = new File(attachmentsPath, HistoryMediaUtils.generateRandomString(4));
                AndroidUtilities.createEmptyFile(randomFile);
                if (!randomFile.renameTo(nomediaFile)) {
                    if (!randomFile.delete()) {
                        randomFile.deleteOnExit();
                    }
                    FileLog.e("Failed to rename random .nomedia file to the correct name");
                } else {
                    FileLog.d("Created .nomedia file in attachments folder by renaming a random file");
                }
            } else {
                FileLog.d(".nomedia file already exists in attachments folder");
            }
        } catch (Exception e) {
            FileLog.e("initializeAttachmentsFolder", e);
        }
    }

    public static MessageHistoryController getInstance() {
        MessageHistoryController current = instance;
        if (current == null) {
            synchronized (MessageHistoryController.class) {
                current = instance;
                if (current == null) {
                    current = new MessageHistoryController();
                    instance = current;
                }
            }
        }
        return current;
    }

    public void onMessageEdited(HistorySavePreferences prefs, TLRPC.Message newMessage) {
        long expectedGeneration = databaseManager.getGeneration();
        if (expectedGeneration <= 0L) {
            return;
        }
        Utilities.globalQueue.postRunnable(() -> {
            try {
                onMessageEditedInner(prefs, newMessage, false, expectedGeneration);
            } catch (Exception e) {
                FileLog.e("onMessageEdited", e);
            }
        });
    }

    public void onMessageEditedForce(HistorySavePreferences prefs) {
        long expectedGeneration = databaseManager.getGeneration();
        if (expectedGeneration <= 0L) {
            return;
        }
        Utilities.globalQueue.postRunnable(() -> {
            try {
                onMessageEditedInner(prefs, prefs.getMessage(), true, expectedGeneration);
            } catch (Exception e) {
                FileLog.e("onMessageEditedForce", e);
            }
        });
    }

    private void onMessageEditedInner(
            HistorySavePreferences prefs,
            TLRPC.Message newMessage,
            boolean force,
            long expectedGeneration
    ) {
        if (!force) {
            HistoryExclusionPolicy policy = HistoryExclusionPolicy.Holder.get();
            if (policy.isExcludedForDialog(prefs.getAccountId(), prefs.getUserId(), prefs.getDialogId())
                    || (prefs.getFromUserId() != 0 && policy.isExcludedForUser(prefs.getUserId(), prefs.getFromUserId()))) {
                return;
            }
        }
        var oldMessage = prefs.getMessage();

        boolean sameMedia = isSameMedia(newMessage, force, oldMessage);

        if (sameMedia && TextUtils.equals(oldMessage.message, newMessage.message)) {
            return;
        }

        boolean written;
        attachmentIoLock.readLock().lock();
        try {
            var revision = new EditedMessage();
            HistoryMessageMapper.map(prefs, revision);
            HistoryMessageMapper.mapMedia(prefs, revision, !sameMedia);

            written = databaseManager.runInTransactionIfGeneration(expectedGeneration, session -> {
                EditedMessageDao dao = session.editedMessageDao();
                if (!sameMedia && !TextUtils.isEmpty(revision.mediaPath)) {
                    var lastRevision = dao.getLastRevision(prefs.getUserId(), prefs.getDialogId(), prefs.getMessageId());
                    if (lastRevision != null
                            && !TextUtils.equals(revision.mediaPath, lastRevision.mediaPath)
                            && lastRevision.mediaPath != null
                            && !lastRevision.mediaPath.contains(getAttachmentsSubfolder())) {
                        dao.updateAttachmentForRevisionsBetweenDates(
                                prefs.getUserId(), prefs.getDialogId(), prefs.getMessageId(),
                                lastRevision.mediaPath, revision.mediaPath
                        );
                    }
                }
                dao.insert(revision);
            });
        } finally {
            attachmentIoLock.readLock().unlock();
        }

        if (written) {
            MessageHistoryRepository historyRepo = MessageHistoryRepository.getDefaultOrNull();
            if (historyRepo != null) {
                historyRepo.recordEditedMessage(prefs.getUserId(), prefs.getDialogId(), prefs.getMessageId());
            }
            AndroidUtilities.runOnUIThread(() -> NotificationCenter.getInstance(prefs.getAccountId())
                    .postNotificationName(HistoryConstants.MESSAGE_EDITED_NOTIFICATION, prefs.getDialogId(), prefs.getMessageId()));
        }
    }

    private static boolean isSameMedia(TLRPC.Message newMessage, boolean force, TLRPC.Message oldMessage) {
        boolean sameMedia = oldMessage.media == newMessage.media ||
                (oldMessage.media != null && newMessage.media != null && oldMessage.media.getClass() == newMessage.media.getClass());
        if (oldMessage.media instanceof TLRPC.TL_messageMediaPhoto && newMessage.media instanceof TLRPC.TL_messageMediaPhoto && oldMessage.media.photo != null && newMessage.media.photo != null) {
            sameMedia = oldMessage.media.photo.id == newMessage.media.photo.id;
        } else if (oldMessage.media instanceof TLRPC.TL_messageMediaDocument && newMessage.media instanceof TLRPC.TL_messageMediaDocument && oldMessage.media.document != null && newMessage.media.document != null) {
            sameMedia = oldMessage.media.document.id == newMessage.media.document.id;
        }

        if (force) {
            sameMedia = false;
        }
        return sameMedia;
    }

    public void onMessageDeleted(HistorySavePreferences prefs) {
        onMessageDeleted(prefs, true);
    }

    public void onMessageDeleted(HistorySavePreferences prefs, boolean useQueue) {
        if (prefs.getMessage() == null) {
            return;
        }
        long expectedGeneration = databaseManager.getGeneration();
        if (expectedGeneration <= 0L) {
            return;
        }
        try {
            if (useQueue) {
                Utilities.globalQueue.postRunnable(() -> onMessageDeletedInner(prefs, expectedGeneration));
            } else {
                onMessageDeletedInner(prefs, expectedGeneration);
            }
        } catch (Exception e) {
            FileLog.e("onMessageDeleted", e);
        }
    }

    private void onMessageDeletedInner(HistorySavePreferences prefs, long expectedGeneration) {
        if (!HistoryExclusionPolicy.Holder.get().shouldSaveDeletedMessage(prefs.getAccountId(), prefs.getDialogId(), prefs.getFromUserId())) {
            return;
        }

        Boolean exists = databaseManager.readIfGeneration(
                expectedGeneration,
                session -> session.deletedMessageDao().exists(prefs.getUserId(), prefs.getDialogId(), prefs.getTopicId(), prefs.getMessageId()),
                null
        );

        if (exists == null || exists) {
            return;
        }

        var deletedMessage = new DeletedMessage();
        deletedMessage.userId = prefs.getUserId();
        deletedMessage.dialogId = prefs.getDialogId();
        deletedMessage.messageId = prefs.getMessageId();
        deletedMessage.entityCreateDate = prefs.getRequestCatchTime();

        var msg = prefs.getMessage();

        FileLog.d("saving message " + prefs.getMessageId() + " for " + prefs.getDialogId() + " with topic " + prefs.getTopicId());

        attachmentIoLock.readLock().lock();
        try {
            HistoryMessageMapper.map(prefs, deletedMessage);
            HistoryMessageMapper.mapMedia(prefs, deletedMessage, true);

            List<DeletedMessageReaction> reactions = extractDeletedReactions(msg != null ? msg.reactions : null);
            try {
                databaseManager.runInTransactionIfGeneration(expectedGeneration, session -> {
                    DeletedMessageDao dao = session.deletedMessageDao();
                    if (!dao.exists(prefs.getUserId(), prefs.getDialogId(), prefs.getTopicId(), prefs.getMessageId())) {
                        dao.insertWithReactions(deletedMessage, reactions);
                    }
                });
            } catch (Exception e) {
                FileLog.e("onMessageDeletedInner#insertWithReactions", e);
            }
        } finally {
            attachmentIoLock.readLock().unlock();
        }
    }

    public static List<DeletedMessageReaction> extractDeletedReactions(TLGen_MessageReactions reactions) {
        if (reactions == null || reactions.results == null || reactions.results.isEmpty()) {
            return new ArrayList<>();
        }
        ArrayList<DeletedMessageReaction> out = new ArrayList<>(reactions.results.size());
        for (var reaction : reactions.results) {
            if (reaction == null || reaction.reaction instanceof TLRPC.TL_reactionEmpty) {
                continue;
            }

            var deletedReaction = new DeletedMessageReaction();
            deletedReaction.count = reaction.count;
            deletedReaction.selfSelected = reaction.chosen;

            if (reaction.reaction instanceof TLRPC.TL_reactionEmoji) {
                deletedReaction.emoticon = ((TLRPC.TL_reactionEmoji) reaction.reaction).emoticon;
            } else if (reaction.reaction instanceof TLRPC.TL_reactionCustomEmoji) {
                deletedReaction.documentId = ((TLRPC.TL_reactionCustomEmoji) reaction.reaction).document_id;
                deletedReaction.isCustom = true;
            } else {
                continue;
            }
            out.add(deletedReaction);
        }
        return out;
    }

    public boolean hasAnyRevisions(long userId, long dialogId, int messageId) {
        try {
            return databaseManager.read(session -> session.editedMessageDao().hasAnyRevisions(userId, dialogId, messageId));
        } catch (DatabaseUnavailableException e) {
            return false;
        }
    }

    public List<EditedMessage> getRevisions(long userId, long dialogId, int messageId) {
        try {
            return databaseManager.read(session -> session.editedMessageDao().getAllRevisions(userId, dialogId, messageId));
        } catch (DatabaseUnavailableException e) {
            return Collections.emptyList();
        }
    }

    @Override
    @Nullable
    public DeletedMessageFull getDeletedMessage(long userId, long dialogId, int messageId) {
        return getMessage(userId, dialogId, messageId);
    }

    public DeletedMessageFull getMessage(long userId, long dialogId, int messageId) {
        try {
            return databaseManager.read(session -> session.deletedMessageDao().getMessage(userId, dialogId, messageId));
        } catch (DatabaseUnavailableException e) {
            return null;
        }
    }

    public String getMediaPath(long userId, long dialogId, int messageId) {
        try {
            return databaseManager.read(session -> session.deletedMessageDao().getMediaPath(userId, dialogId, messageId));
        } catch (DatabaseUnavailableException e) {
            return null;
        }
    }

    public List<DeletedMessageFull> getMessages(long userId, long dialogId, long startId, long endId, int limit) {
        try {
            return databaseManager.read(session -> session.deletedMessageDao().getMessages(userId, dialogId, startId, endId, limit));
        } catch (DatabaseUnavailableException e) {
            return Collections.emptyList();
        }
    }

    public List<DeletedMessageFull> getTopicMessages(long userId, long dialogId, long topicId, long startId, long endId, int limit) {
        try {
            return databaseManager.read(session -> session.deletedMessageDao().getTopicMessages(userId, dialogId, topicId, startId, endId, limit));
        } catch (DatabaseUnavailableException e) {
            return Collections.emptyList();
        }
    }

    public List<DeletedMessageFull> getThreadMessages(long userId, long dialogId, long threadMessageId, long startId, long endId, int limit) {
        try {
            return databaseManager.read(session -> session.deletedMessageDao().getThreadMessages(userId, dialogId, threadMessageId, startId, endId, limit));
        } catch (DatabaseUnavailableException e) {
            return Collections.emptyList();
        }
    }

    public List<DeletedMessageFull> getMessagesGroupedIn(long userId, long dialogId, List<Long> groupedIds) {
        if (groupedIds == null || groupedIds.isEmpty()) {
            return new ArrayList<>();
        }
        try {
            return databaseManager.read(session -> session.deletedMessageDao().getMessagesGroupedIn(userId, dialogId, groupedIds));
        } catch (DatabaseUnavailableException e) {
            return Collections.emptyList();
        }
    }

    public List<Integer> getExistingMessageIds(long userId, long dialogId, List<Integer> messageIds) {
        if (messageIds == null || messageIds.isEmpty()) {
            return new ArrayList<>();
        }
        try {
            return databaseManager.read(session -> {
                DeletedMessageDao dao = session.deletedMessageDao();
                if (messageIds.size() <= MEDIA_PATH_QUERY_BATCH_SIZE) {
                    List<Integer> found = dao.getExistingMessageIds(userId, dialogId, messageIds);
                    return found != null ? found : Collections.emptyList();
                }
                List<Integer> merged = new ArrayList<>();
                for (int start = 0; start < messageIds.size(); start += MEDIA_PATH_QUERY_BATCH_SIZE) {
                    int end = Math.min(start + MEDIA_PATH_QUERY_BATCH_SIZE, messageIds.size());
                    List<Integer> found = dao.getExistingMessageIds(userId, dialogId, messageIds.subList(start, end));
                    if (found != null && !found.isEmpty()) {
                        merged.addAll(found);
                    }
                }
                return merged;
            });
        } catch (DatabaseUnavailableException e) {
            return Collections.emptyList();
        }
    }

    /**
     * Asynchronously checks which of {@code permittedMessageIds} exist in the archived
     * deleted-message table, removes those archived records (and unreferenced owned attachments),
     * and dispatches {@code onDecision} on the UI thread with {@code true} when the caller should
     * still send the Telegram server delete RPC or {@code false} when every ID in
     * {@code allMessageIds} existed solely as a locally archived deleted message.
     *
     * <p>All Room database access executes strictly on {@link #cleanupExecutor} (never on the UI
     * thread). Unexpected archive read errors fail open ({@code true}) so live server deletion is
     * never silently dropped.
     */
    public void deleteArchivedAndDecideServerRpcAsync(
            long userId,
            long dialogId,
            @NonNull List<Integer> allMessageIds,
            @NonNull List<Integer> permittedMessageIds,
            @NonNull Consumer<Boolean> onDecision
    ) {
        deleteArchivedAndDecideServerRpcAsync(
                userId,
                dialogId,
                allMessageIds,
                permittedMessageIds,
                AndroidUtilities::runOnUIThread,
                onDecision
        );
    }

    public void deleteArchivedAndDecideServerRpcAsync(
            long userId,
            long dialogId,
            @NonNull List<Integer> allMessageIds,
            @NonNull List<Integer> permittedMessageIds,
            @NonNull Consumer<Runnable> callbackDispatcher,
            @NonNull Consumer<Boolean> onDecision
    ) {
        Objects.requireNonNull(allMessageIds, "allMessageIds");
        Objects.requireNonNull(permittedMessageIds, "permittedMessageIds");
        Objects.requireNonNull(callbackDispatcher, "callbackDispatcher");
        Objects.requireNonNull(onDecision, "onDecision");

        if (userId == 0L || allMessageIds.isEmpty() || permittedMessageIds.isEmpty()) {
            callbackDispatcher.accept(() -> onDecision.accept(true));
            return;
        }

        final List<Integer> allSnapshot = new ArrayList<>(allMessageIds);
        final List<Integer> permittedSnapshot = new ArrayList<>(permittedMessageIds);
        cleanupExecutor.accept(() -> {
            boolean shouldSendServerRpc = true;
            try {
                List<Integer> existingIds = getExistingMessageIds(userId, dialogId, permittedSnapshot);
                if (existingIds != null && !existingIds.isEmpty()) {
                    try {
                        deleteMessages(userId, dialogId, existingIds);
                    } catch (Throwable deleteError) {
                        FileLog.e("deleteArchivedAndDecideServerRpcAsync.deleteMessages", deleteError);
                    }
                    shouldSendServerRpc = !new HashSet<>(existingIds).containsAll(allSnapshot);
                }
            } catch (Throwable readError) {
                FileLog.e("deleteArchivedAndDecideServerRpcAsync.read", readError);
                shouldSendServerRpc = true;
            }
            final boolean sendRpc = shouldSendServerRpc;
            callbackDispatcher.accept(() -> onDecision.accept(sendRpc));
        });
    }

    public List<DeletedMessageFull> getMessagesByIds(long userId, long dialogId, List<Integer> messageIds) {
        if (messageIds == null || messageIds.isEmpty()) {
            return new ArrayList<>();
        }
        try {
            return databaseManager.read(session -> session.deletedMessageDao().getMessagesByIds(userId, dialogId, messageIds));
        } catch (DatabaseUnavailableException e) {
            return Collections.emptyList();
        }
    }

    public void delete(long userId, long dialogId, int messageId) {
        if (userId == 0L) {
            return;
        }
        long expectedGeneration = databaseManager.getGeneration();
        if (expectedGeneration <= 0L) {
            return;
        }
        Set<String> candidates = new LinkedHashSet<>();
        boolean committed = databaseManager.runInTransactionIfGeneration(expectedGeneration, session -> {
            DeletedMessageDao dao = session.deletedMessageDao();
            String mediaPath = dao.getMediaPath(userId, dialogId, messageId);
            String hqThumbPath = dao.getHqThumbPath(userId, dialogId, messageId);
            dao.delete(userId, dialogId, messageId);
            addNonEmptyPath(candidates, mediaPath);
            addNonEmptyPath(candidates, hqThumbPath);
        });
        if (committed && !candidates.isEmpty()) {
            deleteUnreferencedMediaPaths(candidates, expectedGeneration);
        }
    }

    public void deleteMessages(long userId, long dialogId, List<Integer> messageIds) {
        if (userId == 0L || messageIds == null || messageIds.isEmpty()) {
            return;
        }
        long expectedGeneration = databaseManager.getGeneration();
        if (expectedGeneration <= 0L) {
            return;
        }

        Set<String> candidatePaths = new LinkedHashSet<>();
        boolean committed = databaseManager.runInTransactionIfGeneration(expectedGeneration, session -> {
            DeletedMessageDao deletedDao = session.deletedMessageDao();
            EditedMessageDao editedDao = session.editedMessageDao();
            for (int start = 0; start < messageIds.size(); start += MEDIA_PATH_QUERY_BATCH_SIZE) {
                int end = Math.min(start + MEDIA_PATH_QUERY_BATCH_SIZE, messageIds.size());
                List<Integer> batch = messageIds.subList(start, end);
                addNonEmptyPaths(candidatePaths, deletedDao.getMediaPathsByIds(userId, dialogId, batch));
                addNonEmptyPaths(candidatePaths, deletedDao.getHqThumbPathsByIds(userId, dialogId, batch));
                addNonEmptyPaths(candidatePaths, editedDao.getMediaPathsByIds(userId, dialogId, batch));
                addNonEmptyPaths(candidatePaths, editedDao.getHqThumbPathsByIds(userId, dialogId, batch));

                deletedDao.deleteMessages(userId, dialogId, batch);
                editedDao.deleteByDialogIdAndMessageIds(userId, dialogId, batch);
            }
        });

        if (committed) {
            MessageHistoryRepository historyRepo = MessageHistoryRepository.getDefaultOrNull();
            if (historyRepo != null) {
                historyRepo.recordEditedMessagesRemoved(userId, dialogId, messageIds);
            }
            if (!candidatePaths.isEmpty()) {
                deleteUnreferencedMediaPaths(candidatePaths, expectedGeneration);
            }
        }
    }

    public void deleteRevision(long userId, long fakeId) {
        if (userId == 0L) {
            return;
        }
        long expectedGeneration = databaseManager.getGeneration();
        if (expectedGeneration <= 0L) {
            return;
        }
        Set<String> candidates = new LinkedHashSet<>();
        boolean committed = databaseManager.runInTransactionIfGeneration(expectedGeneration, session -> {
            EditedMessageDao editedDao = session.editedMessageDao();
            String mediaPath = editedDao.getMediaPathByFakeId(userId, fakeId);
            String hqThumbPath = editedDao.getHqThumbPathByFakeId(userId, fakeId);
            int deleted = editedDao.deleteByFakeId(userId, fakeId);
            if (deleted > 0) {
                addNonEmptyPath(candidates, mediaPath);
                addNonEmptyPath(candidates, hqThumbPath);
            }
        });
        if (committed) {
            MessageHistoryRepository historyRepo = MessageHistoryRepository.getDefaultOrNull();
            if (historyRepo != null) {
                historyRepo.invalidateAccount(userId);
            }
            if (!candidates.isEmpty()) {
                deleteUnreferencedMediaPaths(candidates, expectedGeneration);
            }
        }
    }

    public void deleteCurrent(long userId, long dialogId, long mergeDialogId, Consumer<Boolean> callback) {
        if (userId == 0L) {
            if (callback != null) {
                callback.accept(false);
            }
            return;
        }
        long expectedGeneration = databaseManager.getGeneration();
        if (expectedGeneration <= 0L) {
            if (callback != null) {
                callback.accept(false);
            }
            return;
        }

        cleanupExecutor.accept(() -> {
            Set<String> candidatePaths = new LinkedHashSet<>();
            boolean dbDeleted = false;
            try {
                dbDeleted = databaseManager.runInTransactionIfGeneration(expectedGeneration, session -> {
                    DeletedMessageDao deletedDao = session.deletedMessageDao();
                    EditedMessageDao editedDao = session.editedMessageDao();
                    addNonEmptyPaths(candidatePaths, deletedDao.getMediaPathsByDialog(userId, dialogId));
                    addNonEmptyPaths(candidatePaths, deletedDao.getHqThumbPathsByDialog(userId, dialogId));
                    addNonEmptyPaths(candidatePaths, editedDao.getMediaPathsByDialog(userId, dialogId));
                    addNonEmptyPaths(candidatePaths, editedDao.getHqThumbPathsByDialog(userId, dialogId));

                    if (mergeDialogId != 0L && mergeDialogId != dialogId) {
                        addNonEmptyPaths(candidatePaths, deletedDao.getMediaPathsByDialog(userId, mergeDialogId));
                        addNonEmptyPaths(candidatePaths, deletedDao.getHqThumbPathsByDialog(userId, mergeDialogId));
                        addNonEmptyPaths(candidatePaths, editedDao.getMediaPathsByDialog(userId, mergeDialogId));
                        addNonEmptyPaths(candidatePaths, editedDao.getHqThumbPathsByDialog(userId, mergeDialogId));
                    }

                    deletedDao.deleteByDialog(userId, dialogId);
                    editedDao.deleteByDialog(userId, dialogId);

                    if (mergeDialogId != 0L && mergeDialogId != dialogId) {
                        deletedDao.deleteByDialog(userId, mergeDialogId);
                        editedDao.deleteByDialog(userId, mergeDialogId);
                    }
                });

                if (dbDeleted) {
                    MessageHistoryRepository historyRepo = MessageHistoryRepository.getDefaultOrNull();
                    if (historyRepo != null) {
                        historyRepo.invalidateDialog(userId, dialogId);
                        if (mergeDialogId != 0L && mergeDialogId != dialogId) {
                            historyRepo.invalidateDialog(userId, mergeDialogId);
                        }
                    }
                }

                if (dbDeleted && !candidatePaths.isEmpty()) {
                    try {
                        deleteUnreferencedMediaPaths(candidatePaths, expectedGeneration);
                    } catch (Exception cleanupError) {
                        FileLog.e("deleteCurrent#cleanup", cleanupError);
                    }
                }
            } catch (Exception e) {
                FileLog.e("deleteCurrent", e);
            } finally {
                if (callback != null) {
                    callback.accept(dbDeleted);
                }
            }
        });
    }

    private static void addNonEmptyPath(Set<String> target, String path) {
        if (path != null && !path.isEmpty()) {
            target.add(path);
        }
    }

    private static void addNonEmptyPaths(Set<String> target, List<String> paths) {
        if (paths == null) {
            return;
        }
        for (String path : paths) {
            addNonEmptyPath(target, path);
        }
    }

    private File resolveAttachmentsRoot() {
        if (attachmentsDirSupplier == null) {
            return null;
        }
        try {
            return attachmentsDirSupplier.get();
        } catch (Exception e) {
            FileLog.e("resolveAttachmentsRoot", e);
            return null;
        }
    }

    private void deleteUnreferencedMediaPaths(Set<String> candidatePaths, long expectedGeneration) {
        if (candidatePaths == null || candidatePaths.isEmpty()) {
            return;
        }
        File attachmentsRoot = resolveAttachmentsRoot();
        if (attachmentsRoot == null) {
            return;
        }
        List<String> ownedPaths = new ArrayList<>();
        for (String path : candidatePaths) {
            if (path == null || path.isEmpty()) {
                continue;
            }
            if (HistoryMediaUtils.isOwnedAttachmentFile(new File(path), attachmentsRoot)) {
                ownedPaths.add(path);
            }
        }
        if (ownedPaths.isEmpty()) {
            return;
        }

        AtomicBoolean generationStillValid = new AtomicBoolean(false);
        Set<String> stillReferenced = databaseManager.readIfGeneration(expectedGeneration, session -> {
            generationStillValid.set(true);
            DeletedMessageDao deletedDao = session.deletedMessageDao();
            EditedMessageDao editedDao = session.editedMessageDao();
            Set<String> referenced = new HashSet<>();
            for (int start = 0; start < ownedPaths.size(); start += MEDIA_PATH_QUERY_BATCH_SIZE) {
                int end = Math.min(start + MEDIA_PATH_QUERY_BATCH_SIZE, ownedPaths.size());
                List<String> batch = ownedPaths.subList(start, end);
                List<String> deletedRefs = deletedDao.getReferencedMediaPaths(batch);
                if (deletedRefs != null) {
                    referenced.addAll(deletedRefs);
                }
                List<String> deletedThumbRefs = deletedDao.getReferencedHqThumbPaths(batch);
                if (deletedThumbRefs != null) {
                    referenced.addAll(deletedThumbRefs);
                }
                List<String> editedRefs = editedDao.getReferencedMediaPaths(batch);
                if (editedRefs != null) {
                    referenced.addAll(editedRefs);
                }
                List<String> editedThumbRefs = editedDao.getReferencedHqThumbPaths(batch);
                if (editedThumbRefs != null) {
                    referenced.addAll(editedThumbRefs);
                }
            }
            return referenced;
        }, null);
        if (!generationStillValid.get() || stillReferenced == null) {
            return;
        }

        for (String path : ownedPaths) {
            if (stillReferenced.contains(path)) {
                continue;
            }
            File mediaFile = new File(path);
            try {
                if (mediaFile.exists() && !mediaFile.delete()) {
                    mediaFile.deleteOnExit();
                }
            } catch (Exception e) {
                FileLog.e(e);
            }
        }
    }

    public int getDeletedCount(long userId, long dialogId) {
        try {
            return databaseManager.read(session -> session.deletedMessageDao().countByDialog(userId, dialogId));
        } catch (DatabaseUnavailableException e) {
            return 0;
        }
    }

    public List<DeletedMessageFull> getLatestMessages(long userId, long dialogId, int limit) {
        try {
            return databaseManager.read(session -> session.deletedMessageDao().getLatestMessages(userId, dialogId, limit));
        } catch (DatabaseUnavailableException e) {
            return Collections.emptyList();
        }
    }

    public List<DeletedMessageFull> getOlderMessagesBefore(long userId, long dialogId, int before, int limit) {
        try {
            return databaseManager.read(session -> session.deletedMessageDao().getOlderMessagesBefore(userId, dialogId, before, limit));
        } catch (DatabaseUnavailableException e) {
            return Collections.emptyList();
        }
    }

    public void updateMediaPath(long userId, long dialogId, int messageId, String newPath) {
        try {
            databaseManager.write(session -> session.deletedMessageDao().updateMediaPathIfEmpty(userId, dialogId, messageId, newPath));
        } catch (DatabaseUnavailableException ignored) {
        }
    }

    public boolean cleanAccount(long userId) {
        if (userId == 0L) {
            return false;
        }
        long expectedGeneration = databaseManager.getGeneration();
        if (expectedGeneration <= 0L) {
            return false;
        }
        // Invalidate in-flight per-account queued writes BEFORE deleting rows so an overlapping
        // write cannot commit after the delete transaction finishes (and invalidate again after commit).
        notifyAccountRepositoriesInvalidated(userId);
        Set<String> candidatePaths = new LinkedHashSet<>();
        boolean committed;
        try {
            committed = databaseManager.runInTransactionIfGeneration(expectedGeneration, session -> {
                DeletedMessageDao deletedDao = session.deletedMessageDao();
                EditedMessageDao editedDao = session.editedMessageDao();
                ReadReceiptDao readReceiptDao = session.readReceiptDao();

                addNonEmptyPaths(candidatePaths, deletedDao.getMediaPathsByUser(userId));
                addNonEmptyPaths(candidatePaths, deletedDao.getHqThumbPathsByUser(userId));
                addNonEmptyPaths(candidatePaths, editedDao.getMediaPathsByUser(userId));
                addNonEmptyPaths(candidatePaths, editedDao.getHqThumbPathsByUser(userId));

                deletedDao.deleteByUser(userId);
                editedDao.deleteByUser(userId);
                if (readReceiptDao != null) {
                    readReceiptDao.deleteByUser(userId);
                }
            });
        } catch (RuntimeException e) {
            FileLog.e("cleanAccount", e);
            return false;
        }
        if (committed) {
            notifyAccountRepositoriesInvalidated(userId);
            if (!candidatePaths.isEmpty()) {
                deleteUnreferencedMediaPaths(candidatePaths, expectedGeneration);
            }
        }
        return committed;
    }

    private static void notifyAccountRepositoriesInvalidated(long userId) {
        MessageHistoryRepository historyRepo = MessageHistoryRepository.getDefaultOrNull();
        if (historyRepo != null) {
            historyRepo.invalidateAccount(userId);
        }
        LongConsumer listener = accountCleanedListener;
        if (listener != null) {
            listener.accept(userId);
        }
    }

    private enum PendingCleanupMode {
        BOUNDED_SNAPSHOT,
        UNSCOPED_UNREADABLE
    }

    private static final class FileIdentity {
        final File file;
        final long size;
        @Nullable final FileTime lastModifiedTime;
        @Nullable final Object fileKey;

        private FileIdentity(
                @NonNull File file,
                long size,
                @Nullable FileTime lastModifiedTime,
                @Nullable Object fileKey
        ) {
            this.file = file;
            this.size = size;
            this.lastModifiedTime = lastModifiedTime;
            this.fileKey = fileKey;
        }

        @Nullable
        static FileIdentity capture(@NonNull File file) {
            if (!file.isFile()) {
                return null;
            }
            try {
                BasicFileAttributes attrs = Files.readAttributes(
                        file.toPath(), BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                if (!attrs.isRegularFile()) {
                    return null;
                }
                return new FileIdentity(file, attrs.size(), attrs.lastModifiedTime(), attrs.fileKey());
            } catch (IOException e) {
                return new FileIdentity(file, file.length(), FileTime.fromMillis(file.lastModified()), null);
            }
        }

        boolean matchesOnDisk() {
            if (!file.isFile()) {
                return false;
            }
            try {
                BasicFileAttributes attrs = Files.readAttributes(
                        file.toPath(), BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                if (!attrs.isRegularFile()) {
                    return false;
                }
                if (attrs.size() != size) {
                    return false;
                }
                if (lastModifiedTime != null && !lastModifiedTime.equals(attrs.lastModifiedTime())) {
                    return false;
                }
                if (fileKey != null && attrs.fileKey() != null && !fileKey.equals(attrs.fileKey())) {
                    return false;
                }
                return true;
            } catch (IOException e) {
                return false;
            }
        }
    }

    private static final class PendingAttachmentCleanup {
        final PendingCleanupMode mode;
        final File originalRoot;
        final List<FileIdentity> remainingFiles;
        final List<File> remainingSubdirs;

        private PendingAttachmentCleanup(
                @NonNull PendingCleanupMode mode,
                @NonNull File originalRoot,
                @NonNull List<FileIdentity> remainingFiles,
                @NonNull List<File> remainingSubdirs
        ) {
            this.mode = mode;
            this.originalRoot = originalRoot;
            this.remainingFiles = remainingFiles;
            this.remainingSubdirs = remainingSubdirs;
        }

        static PendingAttachmentCleanup boundedSnapshot(
                @NonNull File originalRoot,
                @NonNull List<FileIdentity> remainingFiles,
                @NonNull List<File> remainingSubdirs
        ) {
            return new PendingAttachmentCleanup(
                    PendingCleanupMode.BOUNDED_SNAPSHOT,
                    originalRoot,
                    Collections.unmodifiableList(new ArrayList<>(remainingFiles)),
                    Collections.unmodifiableList(new ArrayList<>(remainingSubdirs))
            );
        }

        static PendingAttachmentCleanup unscopedUnreadable(@NonNull File originalRoot) {
            return new PendingAttachmentCleanup(
                    PendingCleanupMode.UNSCOPED_UNREADABLE,
                    originalRoot,
                    Collections.emptyList(),
                    Collections.emptyList()
            );
        }
    }

    public enum CleanAllResult {
        SUCCESS,
        PARTIAL_ATTACHMENTS_REMAINING,
        DATABASE_FAILED
    }

    @NonNull
    public CleanAllResult cleanAllDetailed() {
        attachmentIoLock.writeLock().lock();
        try {
            boolean dbCleaned;
            try {
                dbCleaned = allDatabaseCleaner.getAsBoolean();
            } catch (RuntimeException e) {
                FileLog.e("cleanAll", e);
                return CleanAllResult.DATABASE_FAILED;
            }
            if (!dbCleaned) {
                return CleanAllResult.DATABASE_FAILED;
            }
            return cleanAttachmentsFolderLocked()
                    ? CleanAllResult.SUCCESS
                    : CleanAllResult.PARTIAL_ATTACHMENTS_REMAINING;
        } finally {
            attachmentIoLock.writeLock().unlock();
        }
    }

    public boolean cleanAll() {
        return cleanAllDetailed() == CleanAllResult.SUCCESS;
    }

    /**
     * Retries removing leftovers from all tracked failed quarantines (including those persisted
     * across process restarts) and in-memory bounded snapshots captured by prior partial
     * {@link #cleanAllDetailed()} calls without wiping the database, touching newly saved or
     * in-flight attachments, touching same-name replaced files, or switching to a newly configured
     * attachments directory.
     */
    public boolean cleanAttachmentsOnly() {
        attachmentIoLock.writeLock().lock();
        try {
            File activeDir = attachmentsDirSupplier != null ? attachmentsDirSupplier.get() : null;
            boolean quarantinesCleared = tryCleanPersistedQuarantinesLocked(activeDir);
            boolean snapshotsCleared = tryCleanPendingSnapshotsLocked(null);
            return quarantinesCleared && snapshotsCleared;
        } finally {
            attachmentIoLock.writeLock().unlock();
        }
    }

    public boolean hasUnreadablePendingAttachments() {
        attachmentIoLock.readLock().lock();
        try {
            for (PendingAttachmentCleanup pending : pendingSnapshots) {
                if (pending.mode == PendingCleanupMode.UNSCOPED_UNREADABLE) {
                    return true;
                }
            }
            return false;
        } finally {
            attachmentIoLock.readLock().unlock();
        }
    }

    public boolean hasRetryablePendingAttachments() {
        attachmentIoLock.readLock().lock();
        try {
            QuarantineLoadResult loaded = loadQuarantineRecordsChecked();
            if (!loaded.ok) {
                // Fail closed: if quarantine records cannot be read, keep retry available!
                return true;
            }
            File activeDir = attachmentsDirSupplier != null ? attachmentsDirSupplier.get() : null;
            for (QuarantineRecord record : loaded.records) {
                if (record != null && !record.quarantinePath.isEmpty()) {
                    File qDir = new File(record.quarantinePath);
                    if (qDir.exists() && isOwnedQuarantineDir(record, activeDir)) {
                        return true;
                    }
                }
            }
            for (PendingAttachmentCleanup pending : pendingSnapshots) {
                if (pending.mode == PendingCleanupMode.BOUNDED_SNAPSHOT) {
                    return true;
                }
            }
            return false;
        } finally {
            attachmentIoLock.readLock().unlock();
        }
    }

    private boolean tryCleanPendingSnapshotsLocked(@Nullable File skipRootToReplace) {
        if (pendingSnapshots.isEmpty()) {
            return true;
        }
        String skipCanonical = skipRootToReplace != null ? canonicalOrAbsolutePath(skipRootToReplace) : null;
        List<PendingAttachmentCleanup> remaining = new ArrayList<>();
        for (PendingAttachmentCleanup pending : pendingSnapshots) {
            if (skipCanonical != null && skipCanonical.equals(canonicalOrAbsolutePath(pending.originalRoot))) {
                continue;
            }
            if (pending.mode == PendingCleanupMode.BOUNDED_SNAPSHOT) {
                PendingAttachmentCleanup updated = retryBoundedSnapshotLocked(pending);
                if (updated != null) {
                    remaining.add(updated);
                }
            } else {
                // UNSCOPED_UNREADABLE: initial directory could not be enumerated or quarantined, so
                // we have no trustworthy snapshot of pre-reset leftovers. Fail closed rather than
                // blindly scanning/deleting newly saved files or a switched directory.
                remaining.add(pending);
            }
        }
        pendingSnapshots.clear();
        pendingSnapshots.addAll(remaining);
        return remaining.isEmpty();
    }

    @Nullable
    private PendingAttachmentCleanup retryBoundedSnapshotLocked(@NonNull PendingAttachmentCleanup pending) {
        List<File> queryCandidates = new ArrayList<>();
        for (FileIdentity snap : pending.remainingFiles) {
            if (snap.matchesOnDisk()) {
                queryCandidates.add(snap.file);
            }
        }
        Set<String> referencedKeys;
        try {
            referencedKeys = queryReferencedAttachmentKeys(queryCandidates);
        } catch (RuntimeException e) {
            FileLog.e("cleanAttachmentsOnly", e);
            return pending;
        }

        List<FileIdentity> stillRemainingFiles = new ArrayList<>();
        Set<String> remainingFilePaths = new HashSet<>();
        for (FileIdentity snap : pending.remainingFiles) {
            if (!snap.file.exists()) {
                continue;
            }
            if (isReferencedAttachment(snap.file, referencedKeys)) {
                // Actively referenced by a database record created since reset -> preserve!
                continue;
            }
            if (!snap.matchesOnDisk()) {
                // Original stale file was replaced by a newer file of the same name -> preserve!
                continue;
            }
            attachmentFileOps.deleteEntry(snap.file);
            if (snap.file.exists()) {
                stillRemainingFiles.add(snap);
                remainingFilePaths.add(snap.file.getAbsolutePath());
            }
        }

        List<File> stillRemainingSubdirs = new ArrayList<>();
        for (File subdir : pending.remainingSubdirs) {
            if (!subdir.exists() || !subdir.isDirectory()) {
                continue;
            }
            File[] children = subdir.listFiles();
            if (children == null) {
                stillRemainingSubdirs.add(subdir);
                continue;
            }
            if (children.length == 0) {
                attachmentFileOps.deleteEntry(subdir);
                if (subdir.exists()) {
                    stillRemainingSubdirs.add(subdir);
                }
            } else if (containsAnyPathUnder(subdir, remainingFilePaths)) {
                stillRemainingSubdirs.add(subdir);
            }
        }

        initializeAttachmentsFolder(pending.originalRoot);
        if (stillRemainingFiles.isEmpty() && stillRemainingSubdirs.isEmpty()) {
            return null;
        }
        return PendingAttachmentCleanup.boundedSnapshot(
                pending.originalRoot, stillRemainingFiles, stillRemainingSubdirs);
    }

    private boolean tryCleanPersistedQuarantinesLocked(@Nullable File activeDir) {
        QuarantineLoadResult loaded = loadQuarantineRecordsChecked();
        if (!loaded.ok) {
            // If payload was partially corrupt (mixed valid + malformed entries), still validate
            // path ownership and clean any valid owned quarantines while preserving the raw
            // corrupt value untouched and failing closed so completion is never falsely reported.
            if (loaded.corrupt && !loaded.records.isEmpty()) {
                Set<String> seenValid = new LinkedHashSet<>();
                for (QuarantineRecord record : loaded.records) {
                    if (record == null || record.quarantinePath.isEmpty()) {
                        continue;
                    }
                    File qDir = new File(record.quarantinePath);
                    if (!qDir.exists()) {
                        continue;
                    }
                    if (!isOwnedQuarantineDir(record, activeDir)) {
                        FileLog.e("Skipping untrusted attachment quarantine record in corrupt payload: "
                                + record.quarantinePath);
                        continue;
                    }
                    String key = canonicalOrAbsolutePath(qDir);
                    if (seenValid.add(key)) {
                        deleteTreeWithOps(qDir, attachmentFileOps);
                    }
                }
            }
            // Read or decode failure MUST fail closed without overwriting raw store state!
            return false;
        }
        if (loaded.records.isEmpty()) {
            return true;
        }
        List<QuarantineRecord> surviving = new ArrayList<>();
        Set<String> seenPaths = new LinkedHashSet<>();
        for (QuarantineRecord record : loaded.records) {
            if (record == null || record.quarantinePath.isEmpty()) {
                continue;
            }
            File qDir = new File(record.quarantinePath);
            if (!qDir.exists()) {
                continue;
            }
            if (!isOwnedQuarantineDir(record, activeDir)) {
                FileLog.e("Skipping untrusted attachment quarantine record: " + record.quarantinePath);
                continue;
            }
            String key = canonicalOrAbsolutePath(qDir);
            if (!seenPaths.add(key)) {
                continue;
            }
            deleteTreeWithOps(qDir, attachmentFileOps);
            if (qDir.exists()) {
                surviving.add(record);
            }
        }
        if (!saveQuarantineRecordsChecked(surviving)) {
            return false;
        }
        return surviving.isEmpty();
    }

    private boolean addPersistedQuarantineLocked(@NonNull File quarantineDir, @NonNull File expectedParent) {
        QuarantineLoadResult loaded = loadQuarantineRecordsChecked();
        if (!loaded.ok) {
            return false;
        }
        List<QuarantineRecord> current = new ArrayList<>(loaded.records);
        String qPath = canonicalOrAbsolutePath(quarantineDir);
        String pPath = canonicalOrAbsolutePath(expectedParent);
        for (QuarantineRecord r : current) {
            if (qPath.equals(r.quarantinePath)) {
                return true;
            }
        }
        current.add(new QuarantineRecord(qPath, pPath));
        return saveQuarantineRecordsChecked(current);
    }

    private boolean removePersistedQuarantineLocked(@NonNull File quarantineDir) {
        QuarantineLoadResult loaded = loadQuarantineRecordsChecked();
        if (!loaded.ok) {
            return false;
        }
        if (loaded.records.isEmpty()) {
            return true;
        }
        String qPath = canonicalOrAbsolutePath(quarantineDir);
        String absPath = quarantineDir.getAbsolutePath();
        List<QuarantineRecord> updated = new ArrayList<>(loaded.records.size());
        for (QuarantineRecord r : loaded.records) {
            if (!qPath.equals(r.quarantinePath) && !absPath.equals(r.quarantinePath)) {
                updated.add(r);
            }
        }
        if (updated.size() != loaded.records.size()) {
            return saveQuarantineRecordsChecked(updated);
        }
        return true;
    }

    private boolean isOwnedQuarantineDir(@NonNull QuarantineRecord record, @Nullable File activeDir) {
        if (record.quarantinePath.isEmpty() || record.expectedParentPath.isEmpty()) {
            return false;
        }
        File qDir = new File(record.quarantinePath);
        if (!QUARANTINE_NAME_PATTERN.matcher(qDir.getName()).matches()) {
            return false;
        }
        try {
            if (Files.isSymbolicLink(qDir.toPath())) {
                return false;
            }
        } catch (Exception e) {
            return false;
        }
        File actualParent = qDir.getParentFile();
        if (actualParent == null) {
            return false;
        }
        String actualParentCanonical = canonicalOrAbsolutePath(actualParent);
        String expectedParentCanonical = canonicalOrAbsolutePath(new File(record.expectedParentPath));
        if (!actualParentCanonical.equals(expectedParentCanonical)) {
            return false;
        }
        if (activeDir != null) {
            String qCanonical = canonicalOrAbsolutePath(qDir);
            String activeCanonical = canonicalOrAbsolutePath(activeDir);
            if (qCanonical.equals(activeCanonical)
                    || activeCanonical.startsWith(qCanonical + File.separator)) {
                return false;
            }
        }
        return true;
    }

    @NonNull
    private QuarantineLoadResult loadQuarantineRecordsChecked() {
        try {
            List<QuarantineRecord> loaded = quarantineStore.load();
            return QuarantineLoadResult.success(loaded != null ? new ArrayList<>(loaded) : new ArrayList<>());
        } catch (QuarantineCorruptException e) {
            FileLog.e("loadQuarantineRecords: " + e.getMessage(), e);
            List<QuarantineRecord> partialValid = e.getDecodedQuarantines() != null
                    ? e.getDecodedQuarantines().records
                    : Collections.emptyList();
            return QuarantineLoadResult.corrupt(partialValid, e.getMessage());
        } catch (RuntimeException e) {
            FileLog.e("loadQuarantineRecords", e);
            return QuarantineLoadResult.failed(e.getMessage());
        }
    }

    private boolean saveQuarantineRecordsChecked(@NonNull List<QuarantineRecord> records) {
        try {
            quarantineStore.save(records);
            return true;
        } catch (RuntimeException e) {
            FileLog.e("saveQuarantineRecords", e);
            return false;
        }
    }

    @NonNull
    static String encodeQuarantineRecords(@NonNull List<QuarantineRecord> records) {
        if (records.isEmpty()) {
            return "";
        }
        JsonArray arr = new JsonArray();
        for (QuarantineRecord r : records) {
            if (r == null || r.quarantinePath.isEmpty() || r.expectedParentPath.isEmpty()) {
                continue;
            }
            JsonObject obj = new JsonObject();
            obj.addProperty("q", r.quarantinePath);
            obj.addProperty("p", r.expectedParentPath);
            arr.add(obj);
        }
        return arr.size() == 0 ? "" : arr.toString();
    }

    @NonNull
    static List<QuarantineRecord> mergeUniqueRecords(
            @NonNull List<QuarantineRecord> primary,
            @NonNull List<QuarantineRecord> secondary
    ) {
        Set<String> seen = new LinkedHashSet<>();
        List<QuarantineRecord> merged = new ArrayList<>(primary.size() + secondary.size());
        for (QuarantineRecord r : primary) {
            if (r != null && !r.quarantinePath.isEmpty() && seen.add(r.quarantinePath)) {
                merged.add(r);
            }
        }
        for (QuarantineRecord r : secondary) {
            if (r != null && !r.quarantinePath.isEmpty() && seen.add(r.quarantinePath)) {
                merged.add(r);
            }
        }
        return merged;
    }

    @NonNull
    public static DecodedQuarantines readQuarantineStore(@NonNull ConfigStore store, @NonNull String key) {
        Map<String, ?> all = store.getAll();
        boolean inAll = all != null && all.containsKey(key);
        boolean present = inAll || store.contains(key);
        if (!present) {
            return DecodedQuarantines.absent();
        }
        if (inAll) {
            Object raw = all.get(key);
            if (raw == null) {
                return DecodedQuarantines.corrupt(
                        Collections.emptyList(), 1, "Stored quarantine value is null");
            }
            if (!(raw instanceof String)) {
                return DecodedQuarantines.corrupt(
                        Collections.emptyList(), 1,
                        "Stored quarantine value has non-string type: " + raw.getClass().getSimpleName());
            }
            return decodeQuarantineRecordsStrict((String) raw);
        }
        String raw = store.getString(key, null);
        if (raw == null) {
            return DecodedQuarantines.corrupt(
                    Collections.emptyList(), 1, "Stored quarantine value is unreadable as string");
        }
        return decodeQuarantineRecordsStrict(raw);
    }

    @NonNull
    public static DecodedQuarantines decodeQuarantineRecordsStrict(@Nullable String raw) {
        if (raw == null) {
            return DecodedQuarantines.corrupt(Collections.emptyList(), 1, "Null quarantine JSON");
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return DecodedQuarantines.empty();
        }
        JsonElement parsed;
        try {
            parsed = JsonParser.parseString(trimmed);
        } catch (Exception e) {
            return DecodedQuarantines.corrupt(
                    Collections.emptyList(), 1, "Malformed quarantine JSON: " + e.getMessage());
        }
        if (!parsed.isJsonArray()) {
            return DecodedQuarantines.corrupt(
                    Collections.emptyList(), 1, "Quarantine JSON root is not an array");
        }
        JsonArray arr = parsed.getAsJsonArray();
        if (arr.size() == 0) {
            return DecodedQuarantines.empty();
        }
        List<QuarantineRecord> valid = new ArrayList<>();
        int corruptCount = 0;
        String firstError = null;
        for (int i = 0; i < arr.size(); i++) {
            JsonElement elem = arr.get(i);
            if (elem == null || !elem.isJsonObject()) {
                corruptCount++;
                if (firstError == null) {
                    firstError = "Quarantine entry #" + i + " is not a JSON object";
                }
                continue;
            }
            JsonObject obj = elem.getAsJsonObject();
            JsonElement q = obj.get("q");
            JsonElement p = obj.get("p");
            if (q == null || !q.isJsonPrimitive() || !q.getAsJsonPrimitive().isString()
                    || p == null || !p.isJsonPrimitive() || !p.getAsJsonPrimitive().isString()) {
                corruptCount++;
                if (firstError == null) {
                    firstError = "Quarantine entry #" + i + " is missing string q/p fields";
                }
                continue;
            }
            String qStr = q.getAsString();
            String pStr = p.getAsString();
            if (qStr.trim().isEmpty() || pStr.trim().isEmpty()) {
                corruptCount++;
                if (firstError == null) {
                    firstError = "Quarantine entry #" + i + " has blank q/p path";
                }
                continue;
            }
            valid.add(new QuarantineRecord(qStr, pStr));
        }
        if (corruptCount > 0) {
            return DecodedQuarantines.corrupt(
                    valid,
                    corruptCount,
                    firstError + " (corrupt=" + corruptCount + ", valid=" + valid.size() + ")");
        }
        return DecodedQuarantines.records(valid);
    }

    @NonNull
    private static String canonicalOrAbsolutePath(@NonNull File file) {
        String canonical = canonicalPathOrNull(file);
        return canonical != null ? canonical : file.getAbsolutePath();
    }

    private boolean cleanAttachmentsFolderLocked() {
        File dir = attachmentsDirSupplier != null ? attachmentsDirSupplier.get() : null;

        // First retry ALL previously persisted quarantines and any snapshots for other folders.
        // Never discard surviving older quarantines even if the current live directory cleans up!
        boolean priorQuarantinesCleared = tryCleanPersistedQuarantinesLocked(dir);
        boolean otherSnapshotsCleared = tryCleanPendingSnapshotsLocked(dir);

        boolean activeCleared;
        if (dir == null) {
            activeCleared = true;
        } else if (!dir.exists()) {
            initializeAttachmentsFolder(dir);
            activeCleared = hasNoRemainingBusinessEntries(dir, Collections.emptySet());
        } else if (!dir.isDirectory()) {
            attachmentFileOps.deleteEntry(dir);
            if (!dir.exists()) {
                initializeAttachmentsFolder(dir);
                activeCleared = hasNoRemainingBusinessEntries(dir, Collections.emptySet());
            } else {
                pendingSnapshots.add(PendingAttachmentCleanup.unscopedUnreadable(dir));
                activeCleared = false;
            }
        } else if (dir.listFiles() == null) {
            // Verify readability/enumerability BEFORE attempting quarantine so an unreadable directory
            // never bypasses permission checks via parent rename.
            pendingSnapshots.add(PendingAttachmentCleanup.unscopedUnreadable(dir));
            activeCleared = false;
        } else {
            activeCleared = cleanReadableAttachmentsDirLocked(dir);
        }

        QuarantineLoadResult finalCheck = loadQuarantineRecordsChecked();
        return priorQuarantinesCleared
                && otherSnapshotsCleared
                && activeCleared
                && finalCheck.ok
                && finalCheck.records.isEmpty()
                && pendingSnapshots.isEmpty();
    }

    private boolean cleanReadableAttachmentsDirLocked(@NonNull File dir) {
        // Strategy 1: Write-ahead persist the quarantine ownership record BEFORE atomically
        // renaming the live directory, so a crash immediately after rename is always recoverable!
        File parent = dir.getParentFile();
        if (parent != null) {
            File quarantineDir = new File(
                    parent,
                    "." + dir.getName() + ".cleanup." + UUID.randomUUID().toString().replace("-", ""));
            if (addPersistedQuarantineLocked(quarantineDir, parent)) {
                if (attachmentFileOps.renameDirectory(dir, quarantineDir)) {
                    initializeAttachmentsFolder(dir);
                    deleteTreeWithOps(quarantineDir, attachmentFileOps);
                    if (!quarantineDir.exists()) {
                        return removePersistedQuarantineLocked(quarantineDir)
                                && hasNoRemainingBusinessEntries(dir, Collections.emptySet());
                    }
                    return false;
                }
                if (!quarantineDir.exists()) {
                    removePersistedQuarantineLocked(quarantineDir);
                }
            }
        }

        // Strategy 2: Quarantine rename was unavailable (e.g., locked file handle). Enumerate all
        // current entries under the write lock, delete everything possible, and snapshot exact file
        // identities of leftovers so retry ONLY touches unchanged pre-reset files in this exact dir.
        List<File> businessFiles = new ArrayList<>();
        List<File> subdirsPostOrder = new ArrayList<>();
        boolean enumeratedAll = collectAttachmentEntriesStrict(dir, businessFiles, subdirsPostOrder);

        List<FileIdentity> remainingFiles = new ArrayList<>();
        for (File file : businessFiles) {
            attachmentFileOps.deleteEntry(file);
            if (file.exists()) {
                FileIdentity identity = FileIdentity.capture(file);
                if (identity != null) {
                    remainingFiles.add(identity);
                }
            }
        }

        List<File> remainingSubdirs = new ArrayList<>();
        for (File subdir : subdirsPostOrder) {
            File[] children = subdir.listFiles();
            if (children == null) {
                enumeratedAll = false;
                remainingSubdirs.add(subdir);
                continue;
            }
            if (children.length == 0) {
                attachmentFileOps.deleteEntry(subdir);
                if (subdir.exists()) {
                    remainingSubdirs.add(subdir);
                }
            } else {
                remainingSubdirs.add(subdir);
            }
        }

        initializeAttachmentsFolder(dir);
        if (!enumeratedAll) {
            pendingSnapshots.add(PendingAttachmentCleanup.unscopedUnreadable(dir));
            return false;
        }
        if (remainingFiles.isEmpty() && remainingSubdirs.isEmpty()
                && hasNoRemainingBusinessEntries(dir, Collections.emptySet())) {
            return true;
        }
        pendingSnapshots.add(PendingAttachmentCleanup.boundedSnapshot(dir, remainingFiles, remainingSubdirs));
        return false;
    }

    private static boolean deleteTreeWithOps(@NonNull File root, @NonNull AttachmentCleanupFileOps ops) {
        if (!root.exists()) {
            return true;
        }
        if (root.isDirectory()) {
            File[] children = root.listFiles();
            if (children == null) {
                return false;
            }
            for (File child : children) {
                if (child != null) {
                    deleteTreeWithOps(child, ops);
                }
            }
        }
        return ops.deleteEntry(root);
    }

    private static boolean containsAnyPathUnder(@NonNull File dir, @NonNull Set<String> filePaths) {
        if (filePaths.isEmpty()) {
            return false;
        }
        String prefix = dir.getAbsolutePath() + File.separator;
        for (String path : filePaths) {
            if (path.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private static boolean collectAttachmentEntriesStrict(
            @NonNull File dir,
            @NonNull List<File> outFiles,
            @NonNull List<File> outSubdirsPostOrder
    ) {
        File[] children = dir.listFiles();
        if (children == null) {
            return false;
        }
        for (File child : children) {
            if (child == null) {
                continue;
            }
            if (child.isDirectory()) {
                if (!collectAttachmentEntriesStrict(child, outFiles, outSubdirsPostOrder)) {
                    return false;
                }
                outSubdirsPostOrder.add(child);
            } else if (!".nomedia".equals(child.getName())) {
                outFiles.add(child);
            }
        }
        return true;
    }

    private static boolean hasNoRemainingBusinessEntries(
            @NonNull File dir,
            @NonNull Set<String> allowedReferencedKeys
    ) {
        if (!dir.exists()) {
            return true;
        }
        if (!dir.isDirectory()) {
            return false;
        }
        File[] children = dir.listFiles();
        if (children == null) {
            return false;
        }
        for (File child : children) {
            if (child == null) {
                continue;
            }
            if (child.isDirectory()) {
                if (allowedReferencedKeys.isEmpty()) {
                    return false;
                }
                if (!hasNoRemainingBusinessEntries(child, allowedReferencedKeys)) {
                    return false;
                }
                continue;
            }
            if (".nomedia".equals(child.getName())) {
                continue;
            }
            if (!isReferencedAttachment(child, allowedReferencedKeys)) {
                return false;
            }
        }
        return true;
    }

    private Set<String> queryReferencedAttachmentKeys(@NonNull List<File> files) {
        if (files.isEmpty()) {
            return Collections.emptySet();
        }
        List<String> queryPaths = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (File file : files) {
            String abs = file.getAbsolutePath();
            if (seen.add(abs)) {
                queryPaths.add(abs);
            }
            String canonical = canonicalPathOrNull(file);
            if (canonical != null && seen.add(canonical)) {
                queryPaths.add(canonical);
            }
        }
        return databaseManager.read(session -> {
            DeletedMessageDao deletedDao = session.deletedMessageDao();
            EditedMessageDao editedDao = session.editedMessageDao();
            Set<String> referenced = new HashSet<>();
            for (int start = 0; start < queryPaths.size(); start += MEDIA_PATH_QUERY_BATCH_SIZE) {
                int end = Math.min(start + MEDIA_PATH_QUERY_BATCH_SIZE, queryPaths.size());
                List<String> batch = queryPaths.subList(start, end);
                if (deletedDao != null) {
                    addNormalizedPathKeys(referenced, deletedDao.getReferencedMediaPaths(batch));
                    addNormalizedPathKeys(referenced, deletedDao.getReferencedHqThumbPaths(batch));
                }
                if (editedDao != null) {
                    addNormalizedPathKeys(referenced, editedDao.getReferencedMediaPaths(batch));
                    addNormalizedPathKeys(referenced, editedDao.getReferencedHqThumbPaths(batch));
                }
            }
            return referenced;
        });
    }

    private static void addNormalizedPathKeys(@NonNull Set<String> target, @Nullable List<String> paths) {
        if (paths == null) {
            return;
        }
        for (String path : paths) {
            if (path == null || path.isEmpty()) {
                continue;
            }
            target.add(path);
            String canonical = canonicalPathOrNull(new File(path));
            if (canonical != null) {
                target.add(canonical);
            }
        }
    }

    private static boolean isReferencedAttachment(@NonNull File file, @NonNull Set<String> referencedKeys) {
        if (referencedKeys.isEmpty()) {
            return false;
        }
        if (referencedKeys.contains(file.getAbsolutePath())) {
            return true;
        }
        String canonical = canonicalPathOrNull(file);
        return canonical != null && referencedKeys.contains(canonical);
    }

    @Nullable
    private static String canonicalPathOrNull(@NonNull File file) {
        try {
            return file.getCanonicalPath();
        } catch (IOException e) {
            return null;
        }
    }
}
