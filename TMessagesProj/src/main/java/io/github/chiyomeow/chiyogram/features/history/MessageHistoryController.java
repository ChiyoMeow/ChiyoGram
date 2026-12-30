package io.github.chiyomeow.chiyogram.features.history;

import android.os.Environment;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLRPC;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import java.util.function.Supplier;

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

    private final ChiyoDatabaseManager databaseManager;
    private final Supplier<File> attachmentsDirSupplier;
    private final Consumer<Runnable> cleanupExecutor;
    private final BooleanSupplier allDatabaseCleaner;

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
        initializeAttachmentsFolder();
        HistoryExclusionPolicy.Holder.get().preloadAsync();
        enforceAttachmentsSizeLimitAsync();
    }

    private MessageHistoryController(
            ChiyoDatabaseManager databaseManager,
            Supplier<File> attachmentsDirSupplier,
            Consumer<Runnable> cleanupExecutor,
            BooleanSupplier allDatabaseCleaner
    ) {
        this.databaseManager = databaseManager;
        this.attachmentsDirSupplier = attachmentsDirSupplier;
        this.cleanupExecutor = cleanupExecutor != null ? cleanupExecutor : Runnable::run;
        this.allDatabaseCleaner = allDatabaseCleaner != null ? allDatabaseCleaner : HistoryDatabaseActions::cleanAllDatabaseFiles;
    }

    public static MessageHistoryController createForTesting(
            ChiyoDatabaseManager databaseManager,
            Supplier<File> attachmentsDirSupplier,
            Consumer<Runnable> cleanupExecutor
    ) {
        return new MessageHistoryController(databaseManager, attachmentsDirSupplier, cleanupExecutor, null);
    }

    public static MessageHistoryController createForTesting(
            ChiyoDatabaseManager databaseManager,
            Supplier<File> attachmentsDirSupplier,
            Consumer<Runnable> cleanupExecutor,
            BooleanSupplier allDatabaseCleaner
    ) {
        return new MessageHistoryController(databaseManager, attachmentsDirSupplier, cleanupExecutor, allDatabaseCleaner);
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
        return new MessageHistoryController(testManager, attachmentsDirSupplier, cleanupExecutor, null);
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

        var revision = new EditedMessage();
        HistoryMessageMapper.map(prefs, revision);
        HistoryMessageMapper.mapMedia(prefs, revision, !sameMedia);

        boolean written = databaseManager.runInTransactionIfGeneration(expectedGeneration, session -> {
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
    }

    public static List<DeletedMessageReaction> extractDeletedReactions(TLRPC.TL_messageReactions reactions) {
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
            return databaseManager.read(session -> session.deletedMessageDao().getExistingMessageIds(userId, dialogId, messageIds));
        } catch (DatabaseUnavailableException e) {
            return Collections.emptyList();
        }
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

    public enum CleanAllResult {
        SUCCESS,
        PARTIAL_ATTACHMENTS_REMAINING,
        DATABASE_FAILED
    }

    @NonNull
    public CleanAllResult cleanAllDetailed() {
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
        return cleanAttachmentsFolder()
                ? CleanAllResult.SUCCESS
                : CleanAllResult.PARTIAL_ATTACHMENTS_REMAINING;
    }

    public boolean cleanAll() {
        return cleanAllDetailed() == CleanAllResult.SUCCESS;
    }

    /**
     * Retries removing unreferenced leftover files from the saved-attachments directory without
     * wiping database rows or attachments created since the previous reset.
     */
    public boolean cleanAttachmentsOnly() {
        File dir = attachmentsDirSupplier != null ? attachmentsDirSupplier.get() : null;
        if (dir == null) {
            return true;
        }
        if (!dir.exists()) {
            initializeAttachmentsFolder(dir);
            return hasNoRemainingBusinessEntries(dir, Collections.emptySet());
        }
        if (!dir.isDirectory()) {
            return false;
        }

        List<File> businessFiles = new ArrayList<>();
        List<File> subdirsPostOrder = new ArrayList<>();
        if (!collectAttachmentEntriesStrict(dir, businessFiles, subdirsPostOrder)) {
            return false;
        }
        if (businessFiles.isEmpty() && subdirsPostOrder.isEmpty()) {
            initializeAttachmentsFolder(dir);
            return hasNoRemainingBusinessEntries(dir, Collections.emptySet());
        }

        Set<String> referencedKeys;
        try {
            referencedKeys = queryReferencedAttachmentKeys(businessFiles);
        } catch (RuntimeException e) {
            FileLog.e("cleanAttachmentsOnly", e);
            return false;
        }

        boolean allRemoved = true;
        for (File file : businessFiles) {
            if (isReferencedAttachment(file, referencedKeys)) {
                continue;
            }
            if (file.exists() && !file.delete()) {
                allRemoved = false;
            }
        }
        for (File subdir : subdirsPostOrder) {
            File[] remaining = subdir.listFiles();
            if (remaining == null) {
                allRemoved = false;
                continue;
            }
            if (remaining.length == 0 && !subdir.delete()) {
                allRemoved = false;
            }
        }
        initializeAttachmentsFolder(dir);
        return allRemoved && hasNoRemainingBusinessEntries(dir, referencedKeys);
    }

    private boolean cleanAttachmentsFolder() {
        File dir = attachmentsDirSupplier != null ? attachmentsDirSupplier.get() : null;
        if (dir == null) {
            return true;
        }
        if (!dir.exists()) {
            initializeAttachmentsFolder(dir);
            return hasNoRemainingBusinessEntries(dir, Collections.emptySet());
        }
        boolean deleted = FileUtils.deleteDirectory(dir);
        initializeAttachmentsFolder(dir);
        if (!hasNoRemainingBusinessEntries(dir, Collections.emptySet())) {
            return false;
        }
        return deleted || !dir.exists() || dir.isDirectory();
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
