/*
 * This is the source code of AyuGram for Android.
 *
 * We do not and cannot prevent the use of our code,
 * but be respectful and credit the original author.
 *
 * Copyright @Radolyn, 2023
 */

package com.radolyn.ayugram.messages;

import android.os.Environment;
import android.text.TextUtils;

import com.radolyn.ayugram.AyuConstants;
import io.github.chiyomeow.chiyogram.features.history.HistoryMediaUtils;
import com.radolyn.ayugram.database.AyuData;
import io.github.chiyomeow.chiyogram.core.database.dao.DeletedMessageDao;
import io.github.chiyomeow.chiyogram.core.database.dao.EditedMessageDao;
import io.github.chiyomeow.chiyogram.core.database.entities.DeletedMessage;
import io.github.chiyomeow.chiyogram.core.database.entities.DeletedMessageFull;
import io.github.chiyomeow.chiyogram.core.database.entities.DeletedMessageReaction;
import io.github.chiyomeow.chiyogram.core.database.entities.EditedMessage;
import com.radolyn.ayugram.proprietary.AyuMessageUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLRPC;

import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.function.Consumer;
import java.util.function.Supplier;

import io.github.chiyomeow.chiyogram.features.privacy.exclusions.SaveDeletedPreferences;
import io.github.chiyomeow.chiyogram.utils.FileUtils;
import xyz.nextalone.nagram.NaConfig;

public class AyuMessagesController {
    public static final String DEFAULT_ATTACHMENTS_SUBFOLDER = "Saved Attachments";
    public static final int MEDIA_PATH_QUERY_BATCH_SIZE = 400;
    private static volatile boolean lruCleanupScheduled;
    private static AyuMessagesController instance;
    private final Supplier<File> attachmentsDirSupplier;
    private final Consumer<Runnable> transactionRunner;
    private final Consumer<Runnable> cleanupExecutor;
    private EditedMessageDao editedMessageDao;
    private DeletedMessageDao deletedMessageDao;

    public static String sanitizeAttachmentsSubfolder(String raw) {
        if (TextUtils.isEmpty(raw)) {
            return DEFAULT_ATTACHMENTS_SUBFOLDER;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || trimmed.equals(".") || trimmed.equals("..")
                || trimmed.contains("/") || trimmed.contains("\\") || trimmed.contains("\0")) {
            return DEFAULT_ATTACHMENTS_SUBFOLDER;
        }
        return trimmed;
    }

    public static String getAttachmentsSubfolder() {
        return sanitizeAttachmentsSubfolder(NaConfig.INSTANCE.getAyuAttachmentsSubfolder().String());
    }

    public static File getAttachmentsPath() {
        String appFolder = TextUtils.isEmpty(AyuConstants.APP_NAME) ? "ChiyoGram" : AyuConstants.APP_NAME;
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
        int maxMb = NaConfig.INSTANCE.getAyuAttachmentsMaxSizeMb().Int();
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

    private AyuMessagesController() {
        this.attachmentsDirSupplier = AyuMessagesController::getAttachmentsPath;
        this.transactionRunner = AyuMessagesController::runInDatabaseTransaction;
        this.cleanupExecutor = Utilities.globalQueue::postRunnable;
        initializeAttachmentsFolder();
        AyuSavePreferences.loadAllExclusions();

        refreshDaos();
        enforceAttachmentsSizeLimitAsync();
    }

    private AyuMessagesController(
            DeletedMessageDao deletedMessageDao,
            EditedMessageDao editedMessageDao,
            Supplier<File> attachmentsDirSupplier,
            Consumer<Runnable> transactionRunner,
            Consumer<Runnable> cleanupExecutor
    ) {
        this.deletedMessageDao = deletedMessageDao;
        this.editedMessageDao = editedMessageDao;
        this.attachmentsDirSupplier = attachmentsDirSupplier;
        this.transactionRunner = transactionRunner != null ? transactionRunner : Runnable::run;
        this.cleanupExecutor = cleanupExecutor != null ? cleanupExecutor : Runnable::run;
    }

    public static AyuMessagesController createForTesting(
            DeletedMessageDao deletedMessageDao,
            EditedMessageDao editedMessageDao
    ) {
        return new AyuMessagesController(deletedMessageDao, editedMessageDao, () -> null, Runnable::run, Runnable::run);
    }

    public static AyuMessagesController createForTesting(
            DeletedMessageDao deletedMessageDao,
            EditedMessageDao editedMessageDao,
            Supplier<File> attachmentsDirSupplier
    ) {
        return new AyuMessagesController(deletedMessageDao, editedMessageDao, attachmentsDirSupplier, Runnable::run, Runnable::run);
    }

    public static AyuMessagesController createForTesting(
            DeletedMessageDao deletedMessageDao,
            EditedMessageDao editedMessageDao,
            Supplier<File> attachmentsDirSupplier,
            Consumer<Runnable> transactionRunner,
            Consumer<Runnable> cleanupExecutor
    ) {
        return new AyuMessagesController(
                deletedMessageDao,
                editedMessageDao,
                attachmentsDirSupplier,
                transactionRunner,
                cleanupExecutor
        );
    }

    private static void runInDatabaseTransaction(Runnable work) {
        var db = AyuData.getDatabase();
        if (db != null) {
            db.runInTransaction(work);
        } else {
            work.run();
        }
    }

    public void refreshDaos() {
        editedMessageDao = AyuData.getEditedMessageDao();
        deletedMessageDao = AyuData.getDeletedMessageDao();
    }

    private <T> T withDaoRetry(String tag, Callable<T> callable) {
        try {
            return callable.call();
        } catch (Exception e) {
            FileLog.e(tag, e);
        }

        try {
            refreshDaos();
            return callable.call();
        } catch (Exception e) {
            FileLog.e(tag, e);
        }

        return null;
    }

    public static void initializeAttachmentsFolder() {
        try {
            File attachmentsPath = getAttachmentsPath();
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

    public static AyuMessagesController getInstance() {
        if (instance == null) {
            instance = new AyuMessagesController();
        }
        return instance;
    }

    public void onMessageEdited(AyuSavePreferences prefs, TLRPC.Message newMessage) {
        Utilities.globalQueue.postRunnable(() -> {
            try {
                onMessageEditedInner(prefs, newMessage, false);
            } catch (Exception e) {
                FileLog.e("onMessageEdited", e);
            }
        });
    }

    public void onMessageEditedForce(AyuSavePreferences prefs) {
        Utilities.globalQueue.postRunnable(() -> {
            try {
                onMessageEditedInner(prefs, prefs.getMessage(), true);
            } catch (Exception e) {
                FileLog.e("onMessageEditedForce", e);
            }
        });
    }

    private void onMessageEditedInner(AyuSavePreferences prefs, TLRPC.Message newMessage, boolean force) {
        if (!force) {
            if (SaveDeletedPreferences.isExcludedForDialog(prefs.getAccountId(), prefs.getUserId(), prefs.getDialogId())
                    || (prefs.getFromUserId() != 0 && SaveDeletedPreferences.isExcludedForUser(prefs.getUserId(), prefs.getFromUserId()))) {
                return;
            }
        }
        var oldMessage = prefs.getMessage();

        boolean sameMedia = isSameMedia(newMessage, force, oldMessage);

        if (sameMedia && TextUtils.equals(oldMessage.message, newMessage.message)) {
            return;
        }

        var revision = new EditedMessage();
        AyuMessageUtils.map(prefs, revision);
        AyuMessageUtils.mapMedia(prefs, revision, !sameMedia);

        if (!sameMedia && !TextUtils.isEmpty(revision.mediaPath)) {
            var lastRevision = withDaoRetry(
                    "onMessageEditedInner#getLastRevision",
                    () -> editedMessageDao.getLastRevision(prefs.getUserId(), prefs.getDialogId(), prefs.getMessageId())
            );

            if (lastRevision != null && !TextUtils.equals(revision.mediaPath, lastRevision.mediaPath) && lastRevision.mediaPath != null && !lastRevision.mediaPath.contains(getAttachmentsSubfolder())) {
                // update previous revisions to reflect media change
                // like, there's no previous file, so replace it with one we copied before...
                withDaoRetry(
                        "onMessageEditedInner#updateAttachmentForRevisionsBetweenDates",
                        () -> {
                            editedMessageDao.updateAttachmentForRevisionsBetweenDates(prefs.getUserId(), prefs.getDialogId(), prefs.getMessageId(), lastRevision.mediaPath, revision.mediaPath);
                            return null;
                        }
                );
            }
        }

        withDaoRetry(
                "onMessageEditedInner#insert",
                () -> {
                    editedMessageDao.insert(revision);
                    return null;
                }
        );

        AndroidUtilities.runOnUIThread(() -> NotificationCenter.getInstance(prefs.getAccountId()).postNotificationName(AyuConstants.MESSAGE_EDITED_NOTIFICATION, prefs.getDialogId(), prefs.getMessageId()));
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

    public void onMessageDeleted(AyuSavePreferences prefs) {
        onMessageDeleted(prefs, true);
    }

    public void onMessageDeleted(AyuSavePreferences prefs, boolean useQueue) {
        if (prefs.getMessage() == null) {
            return;
        }
        try {
            if (useQueue) {
                Utilities.globalQueue.postRunnable(() -> onMessageDeletedInner(prefs));
            } else {
                onMessageDeletedInner(prefs);
            }
        } catch (Exception e) {
            FileLog.e("onMessageDeleted", e);
        }
    }

    private void onMessageDeletedInner(AyuSavePreferences prefs) {
        if (!AyuSavePreferences.saveDeletedMessageFor(prefs.getAccountId(), prefs.getDialogId(), prefs.getFromUserId())) {
            return;
        }

        Boolean exists = withDaoRetry(
                "onMessageDeletedInner#exists",
                () -> deletedMessageDao.exists(prefs.getUserId(), prefs.getDialogId(), prefs.getTopicId(), prefs.getMessageId())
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

        AyuMessageUtils.map(prefs, deletedMessage);
        AyuMessageUtils.mapMedia(prefs, deletedMessage, true);

        List<DeletedMessageReaction> reactions = extractDeletedReactions(msg != null ? msg.reactions : null);
        withDaoRetry(
                "onMessageDeletedInner#insertWithReactions",
                () -> deletedMessageDao.insertWithReactions(deletedMessage, reactions)
        );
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
        return editedMessageDao.hasAnyRevisions(userId, dialogId, messageId);
    }

    public List<EditedMessage> getRevisions(long userId, long dialogId, int messageId) {
        return editedMessageDao.getAllRevisions(userId, dialogId, messageId);
    }

    public DeletedMessageFull getMessage(long userId, long dialogId, int messageId) {
        return deletedMessageDao.getMessage(userId, dialogId, messageId);
    }

    public String getMediaPath(long userId, long dialogId, int messageId) {
        return deletedMessageDao.getMediaPath(userId, dialogId, messageId);
    }

    public List<DeletedMessageFull> getMessages(long userId, long dialogId, long startId, long endId, int limit) {
        return deletedMessageDao.getMessages(userId, dialogId, startId, endId, limit);
    }

    public List<DeletedMessageFull> getTopicMessages(long userId, long dialogId, long topicId, long startId, long endId, int limit) {
        return deletedMessageDao.getTopicMessages(userId, dialogId, topicId, startId, endId, limit);
    }

    public List<DeletedMessageFull> getThreadMessages(long userId, long dialogId, long threadMessageId, long startId, long endId, int limit) {
        return deletedMessageDao.getThreadMessages(userId, dialogId, threadMessageId, startId, endId, limit);
    }

    public List<DeletedMessageFull> getMessagesGroupedIn(long userId, long dialogId, List<Long> groupedIds) {
        if (groupedIds == null || groupedIds.isEmpty()) {
            return new ArrayList<>();
        }
        return deletedMessageDao.getMessagesGroupedIn(userId, dialogId, groupedIds);
    }

    public List<Integer> getExistingMessageIds(long userId, long dialogId, List<Integer> messageIds) {
        if (messageIds == null || messageIds.isEmpty()) {
            return new ArrayList<>();
        }
        return deletedMessageDao.getExistingMessageIds(userId, dialogId, messageIds);
    }

    public List<DeletedMessageFull> getMessagesByIds(long userId, long dialogId, List<Integer> messageIds) {
        if (messageIds == null || messageIds.isEmpty()) {
            return new ArrayList<>();
        }
        return deletedMessageDao.getMessagesByIds(userId, dialogId, messageIds);
    }

    public void delete(long userId, long dialogId, int messageId) {
        if (userId == 0L) {
            return;
        }
        Set<String> candidates = new LinkedHashSet<>();
        transactionRunner.accept(() -> {
            String mediaPath = deletedMessageDao.getMediaPath(userId, dialogId, messageId);
            String hqThumbPath = deletedMessageDao.getHqThumbPath(userId, dialogId, messageId);
            deletedMessageDao.delete(userId, dialogId, messageId);
            addNonEmptyPath(candidates, mediaPath);
            addNonEmptyPath(candidates, hqThumbPath);
        });
        if (!candidates.isEmpty()) {
            deleteUnreferencedMediaPaths(candidates);
        }
    }

    public void deleteMessages(long userId, long dialogId, List<Integer> messageIds) {
        if (userId == 0L || messageIds == null || messageIds.isEmpty()) {
            return;
        }

        // Collect all candidate attachment & thumbnail paths BEFORE deleting database rows inside
        // one transaction so cleanup finds every path while respecting cross-account / cross-row references.
        Set<String> candidatePaths = new LinkedHashSet<>();
        transactionRunner.accept(() -> {
            for (int start = 0; start < messageIds.size(); start += MEDIA_PATH_QUERY_BATCH_SIZE) {
                int end = Math.min(start + MEDIA_PATH_QUERY_BATCH_SIZE, messageIds.size());
                List<Integer> batch = messageIds.subList(start, end);
                addNonEmptyPaths(candidatePaths, deletedMessageDao.getMediaPathsByIds(userId, dialogId, batch));
                addNonEmptyPaths(candidatePaths, deletedMessageDao.getHqThumbPathsByIds(userId, dialogId, batch));
                addNonEmptyPaths(candidatePaths, editedMessageDao.getMediaPathsByIds(userId, dialogId, batch));
                addNonEmptyPaths(candidatePaths, editedMessageDao.getHqThumbPathsByIds(userId, dialogId, batch));

                deletedMessageDao.deleteMessages(userId, dialogId, batch);
                editedMessageDao.deleteByDialogIdAndMessageIds(userId, dialogId, batch);
            }
        });

        deleteUnreferencedMediaPaths(candidatePaths);
    }

    public void deleteRevision(long userId, long fakeId) {
        if (userId == 0L) {
            return;
        }
        Set<String> candidates = new LinkedHashSet<>();
        transactionRunner.accept(() -> {
            String mediaPath = editedMessageDao.getMediaPathByFakeId(userId, fakeId);
            String hqThumbPath = editedMessageDao.getHqThumbPathByFakeId(userId, fakeId);
            int deleted = editedMessageDao.deleteByFakeId(userId, fakeId);
            if (deleted > 0) {
                addNonEmptyPath(candidates, mediaPath);
                addNonEmptyPath(candidates, hqThumbPath);
            }
        });
        if (!candidates.isEmpty()) {
            deleteUnreferencedMediaPaths(candidates);
        }
    }

    public void deleteCurrent(long userId, long dialogId, long mergeDialogId, Consumer<Boolean> callback) {
        if (userId == 0L) {
            if (callback != null) {
                callback.accept(false);
            }
            return;
        }

        cleanupExecutor.accept(() -> {
            Set<String> candidatePaths = new LinkedHashSet<>();
            boolean dbDeleted = false;
            try {
                transactionRunner.accept(() -> {
                    addNonEmptyPaths(candidatePaths, deletedMessageDao.getMediaPathsByDialog(userId, dialogId));
                    addNonEmptyPaths(candidatePaths, deletedMessageDao.getHqThumbPathsByDialog(userId, dialogId));
                    addNonEmptyPaths(candidatePaths, editedMessageDao.getMediaPathsByDialog(userId, dialogId));
                    addNonEmptyPaths(candidatePaths, editedMessageDao.getHqThumbPathsByDialog(userId, dialogId));

                    if (mergeDialogId != 0L && mergeDialogId != dialogId) {
                        addNonEmptyPaths(candidatePaths, deletedMessageDao.getMediaPathsByDialog(userId, mergeDialogId));
                        addNonEmptyPaths(candidatePaths, deletedMessageDao.getHqThumbPathsByDialog(userId, mergeDialogId));
                        addNonEmptyPaths(candidatePaths, editedMessageDao.getMediaPathsByDialog(userId, mergeDialogId));
                        addNonEmptyPaths(candidatePaths, editedMessageDao.getHqThumbPathsByDialog(userId, mergeDialogId));
                    }

                    // Delete ONLY this account's messages and edit history from database
                    deletedMessageDao.deleteByDialog(userId, dialogId);
                    editedMessageDao.deleteByDialog(userId, dialogId);

                    if (mergeDialogId != 0L && mergeDialogId != dialogId) {
                        deletedMessageDao.deleteByDialog(userId, mergeDialogId);
                        editedMessageDao.deleteByDialog(userId, mergeDialogId);
                    }
                });
                dbDeleted = true;

                // Clean up owned attachment & thumbnail copies ONLY when no other account, row, or
                // column still references them. File unlink failures do not undo DB deletion.
                try {
                    deleteUnreferencedMediaPaths(candidatePaths);
                } catch (Exception cleanupError) {
                    FileLog.e("deleteCurrent#cleanup", cleanupError);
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

    private void deleteUnreferencedMediaPaths(Set<String> candidatePaths) {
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

        Set<String> stillReferenced = new HashSet<>();
        for (int start = 0; start < ownedPaths.size(); start += MEDIA_PATH_QUERY_BATCH_SIZE) {
            int end = Math.min(start + MEDIA_PATH_QUERY_BATCH_SIZE, ownedPaths.size());
            List<String> batch = ownedPaths.subList(start, end);
            List<String> deletedRefs = deletedMessageDao.getReferencedMediaPaths(batch);
            if (deletedRefs != null) {
                stillReferenced.addAll(deletedRefs);
            }
            List<String> deletedThumbRefs = deletedMessageDao.getReferencedHqThumbPaths(batch);
            if (deletedThumbRefs != null) {
                stillReferenced.addAll(deletedThumbRefs);
            }
            List<String> editedRefs = editedMessageDao.getReferencedMediaPaths(batch);
            if (editedRefs != null) {
                stillReferenced.addAll(editedRefs);
            }
            List<String> editedThumbRefs = editedMessageDao.getReferencedHqThumbPaths(batch);
            if (editedThumbRefs != null) {
                stillReferenced.addAll(editedThumbRefs);
            }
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

    public boolean isAyuDeletedMessageId(long userId, long dialogId, int messageId) {
        if (userId == 0 || dialogId == 0 || messageId == 0) {
            return false;
        }
        return AyuMessagesController.getInstance().getMessage(userId, dialogId, messageId) != null;
    }

    public int getDeletedCount(long userId, long dialogId) {
        return deletedMessageDao.countByDialog(userId, dialogId);
    }

    public List<DeletedMessageFull> getLatestMessages(long userId, long dialogId, int limit) {
        return deletedMessageDao.getLatestMessages(userId, dialogId, limit);
    }

    public List<DeletedMessageFull> getOlderMessagesBefore(long userId, long dialogId, int before, int limit) {
        return deletedMessageDao.getOlderMessagesBefore(userId, dialogId, before, limit);
    }

    public void updateMediaPath(long userId, long dialogId, int messageId, String newPath) {
        deletedMessageDao.updateMediaPathIfEmpty(userId, dialogId, messageId, newPath);
    }

    public void clean() {
        AyuData.clean();
        AyuData.create();

        refreshDaos();

        cleanAttachmentsFolder();

        // force to recreate a database to avoid crash
        instance = null;
    }

    private void cleanAttachmentsFolder() {
        FileUtils.deleteDirectory(getAttachmentsPath());
        initializeAttachmentsFolder();
    }
}
