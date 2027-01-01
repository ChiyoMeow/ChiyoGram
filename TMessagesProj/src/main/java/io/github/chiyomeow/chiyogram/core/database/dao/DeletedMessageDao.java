package io.github.chiyomeow.chiyogram.core.database.dao;

import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.Query;
import androidx.room.Transaction;

import java.util.List;

import io.github.chiyomeow.chiyogram.core.database.entities.DeletedMessage;
import io.github.chiyomeow.chiyogram.core.database.entities.DeletedMessageFull;
import io.github.chiyomeow.chiyogram.core.database.entities.DeletedMessageReaction;

@Dao
public interface DeletedMessageDao {
    int REACTION_CLEANUP_BATCH_SIZE = 400;

    @Transaction
    @Query("SELECT * FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId AND messageId = :messageId")
    DeletedMessageFull getMessage(long userId, long dialogId, int messageId);

    @Query("SELECT mediaPath FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId AND messageId = :messageId LIMIT 1")
    String getMediaPath(long userId, long dialogId, int messageId);

    @Query("SELECT hqThumbPath FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId AND messageId = :messageId LIMIT 1")
    String getHqThumbPath(long userId, long dialogId, int messageId);

    @Query("SELECT fakeId FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId AND messageId = :msgId")
    List<Long> getFakeIdsByMessage(long userId, long dialogId, int msgId);

    @Query("SELECT fakeId FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId")
    List<Long> getFakeIdsByDialog(long userId, long dialogId);

    @Query("SELECT fakeId FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId AND messageId IN (:messageIds)")
    List<Long> getFakeIdsByMessageIds(long userId, long dialogId, List<Integer> messageIds);

    @Query("SELECT fakeId FROM deletedmessage WHERE userId = :userId")
    List<Long> getFakeIdsByUser(long userId);

    @Transaction
    @Query("SELECT * FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId AND :startId <= messageId AND messageId <= :endId ORDER BY messageId LIMIT :limit")
    List<DeletedMessageFull> getMessages(long userId, long dialogId, long startId, long endId, int limit);

    @Transaction
    @Query("SELECT * FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId AND topicId = :topicId AND :startId <= messageId AND messageId <= :endId ORDER BY messageId LIMIT :limit")
    List<DeletedMessageFull> getTopicMessages(long userId, long dialogId, long topicId, long startId, long endId, int limit);

    @Transaction
    @Query("SELECT * FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId AND replyMessageId = :threadMessageId AND :startId <= messageId AND messageId <= :endId ORDER BY messageId LIMIT :limit")
    List<DeletedMessageFull> getThreadMessages(long userId, long dialogId, long threadMessageId, long startId, long endId, int limit);

    @Transaction
    @Query("SELECT * FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId AND groupedId = :groupedId ORDER BY messageId")
    List<DeletedMessageFull> getMessagesGrouped(long userId, long dialogId, long groupedId);

    @Transaction
    @Query("SELECT * FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId AND groupedId IN (:groupedIds) ORDER BY messageId")
    List<DeletedMessageFull> getMessagesGroupedIn(long userId, long dialogId, List<Long> groupedIds);

    @Transaction
    @Query("SELECT * FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId")
    List<DeletedMessageFull> getMessagesByDialog(long userId, long dialogId);

    @Query("SELECT mediaPath FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId AND mediaPath IS NOT NULL AND mediaPath != ''")
    List<String> getMediaPathsByDialog(long userId, long dialogId);

    @Query("SELECT hqThumbPath FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId AND hqThumbPath IS NOT NULL AND hqThumbPath != ''")
    List<String> getHqThumbPathsByDialog(long userId, long dialogId);

    @Query("SELECT mediaPath FROM deletedmessage WHERE userId = :userId AND mediaPath IS NOT NULL AND mediaPath != ''")
    List<String> getMediaPathsByUser(long userId);

    @Query("SELECT hqThumbPath FROM deletedmessage WHERE userId = :userId AND hqThumbPath IS NOT NULL AND hqThumbPath != ''")
    List<String> getHqThumbPathsByUser(long userId);

    @Query("SELECT mediaPath FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId AND messageId IN (:messageIds) AND mediaPath IS NOT NULL AND mediaPath != ''")
    List<String> getMediaPathsByIds(long userId, long dialogId, List<Integer> messageIds);

    @Query("SELECT hqThumbPath FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId AND messageId IN (:messageIds) AND hqThumbPath IS NOT NULL AND hqThumbPath != ''")
    List<String> getHqThumbPathsByIds(long userId, long dialogId, List<Integer> messageIds);

    @Query("SELECT COUNT(*) FROM deletedmessage WHERE mediaPath = :mediaPath")
    int countMediaPathReferences(String mediaPath);

    @Query("SELECT DISTINCT mediaPath FROM deletedmessage WHERE mediaPath IN (:mediaPaths)")
    List<String> getReferencedMediaPaths(List<String> mediaPaths);

    @Query("SELECT DISTINCT hqThumbPath FROM deletedmessage WHERE hqThumbPath IN (:paths)")
    List<String> getReferencedHqThumbPaths(List<String> paths);

    @Transaction
    @Query("SELECT * FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId ORDER BY messageId DESC LIMIT :limit")
    List<DeletedMessageFull> getLatestMessages(long userId, long dialogId, int limit);

    @Transaction
    @Query("SELECT * FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId AND messageId < :before ORDER BY messageId DESC LIMIT :limit")
    List<DeletedMessageFull> getOlderMessagesBefore(long userId, long dialogId, int before, int limit);

    @Transaction
    @Query("SELECT messageId FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId AND messageId IN (:messageIds)")
    List<Integer> getExistingMessageIds(long userId, long dialogId, List<Integer> messageIds);

    @Transaction
    @Query("SELECT * FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId AND messageId IN (:messageIds)")
    List<DeletedMessageFull> getMessagesByIds(long userId, long dialogId, List<Integer> messageIds);

    @Insert
    long insert(DeletedMessage msg);

    @Insert
    void insertReaction(DeletedMessageReaction reaction);

    @Transaction
    default long insertWithReactions(DeletedMessage msg, List<DeletedMessageReaction> reactions) {
        long fakeMsgId = insert(msg);
        if (reactions != null && !reactions.isEmpty()) {
            for (DeletedMessageReaction reaction : reactions) {
                reaction.deletedMessageId = fakeMsgId;
                insertReaction(reaction);
            }
        }
        return fakeMsgId;
    }

    @Query("SELECT COUNT(*) FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId")
    int countByDialog(long userId, long dialogId);

    @Query("SELECT COUNT(*) FROM deletedmessage WHERE userId = :userId")
    int countAll(long userId);

    @Query("SELECT COUNT(DISTINCT dialogId) FROM deletedmessage WHERE userId = :userId")
    int countDialogs(long userId);

    @Query("SELECT COUNT(*) FROM deletedmessagereaction")
    int countAllReactions();

    @Query("SELECT COUNT(*) FROM deletedmessagereaction WHERE NOT EXISTS (SELECT 1 FROM deletedmessage WHERE deletedmessage.fakeId = deletedmessagereaction.deletedMessageId)")
    int countOrphanedReactions();

    @Query("SELECT EXISTS(SELECT * FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId AND topicId = :topicId AND messageId = :msgId)")
    boolean exists(long userId, long dialogId, long topicId, int msgId);

    @Query("DELETE FROM deletedmessagereaction WHERE deletedMessageId IN (SELECT fakeId FROM deletedmessage WHERE userId = :userId AND fakeId IN (:parentFakeIds))")
    void deleteReactionsByParentFakeIds(long userId, List<Long> parentFakeIds);

    @Query("DELETE FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId AND messageId = :msgId")
    void deleteMessageRow(long userId, long dialogId, int msgId);

    @Query("DELETE FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId")
    void deleteMessageRowsByDialog(long userId, long dialogId);

    @Query("DELETE FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId AND messageId IN (:messageIds)")
    void deleteMessageRowsByIds(long userId, long dialogId, List<Integer> messageIds);

    @Query("DELETE FROM deletedmessage WHERE userId = :userId")
    void deleteMessageRowsByUser(long userId);

    @Transaction
    default void delete(long userId, long dialogId, int msgId) {
        List<Long> fakeIds = getFakeIdsByMessage(userId, dialogId, msgId);
        deleteReactionsInChunks(this, userId, fakeIds);
        deleteMessageRow(userId, dialogId, msgId);
    }

    @Transaction
    default void deleteByDialog(long userId, long dialogId) {
        List<Long> fakeIds = getFakeIdsByDialog(userId, dialogId);
        deleteReactionsInChunks(this, userId, fakeIds);
        deleteMessageRowsByDialog(userId, dialogId);
    }

    @Transaction
    default void deleteMessages(long userId, long dialogId, List<Integer> messageIds) {
        if (messageIds == null || messageIds.isEmpty()) {
            return;
        }
        for (int start = 0; start < messageIds.size(); start += REACTION_CLEANUP_BATCH_SIZE) {
            int end = Math.min(start + REACTION_CLEANUP_BATCH_SIZE, messageIds.size());
            List<Integer> idBatch = messageIds.subList(start, end);
            List<Long> fakeIds = getFakeIdsByMessageIds(userId, dialogId, idBatch);
            deleteReactionsInChunks(this, userId, fakeIds);
            deleteMessageRowsByIds(userId, dialogId, idBatch);
        }
    }

    @Transaction
    default void deleteByUser(long userId) {
        List<Long> fakeIds = getFakeIdsByUser(userId);
        deleteReactionsInChunks(this, userId, fakeIds);
        deleteMessageRowsByUser(userId);
    }

    static void deleteReactionsInChunks(DeletedMessageDao dao, long userId, List<Long> parentFakeIds) {
        if (parentFakeIds == null || parentFakeIds.isEmpty()) {
            return;
        }
        for (int start = 0; start < parentFakeIds.size(); start += REACTION_CLEANUP_BATCH_SIZE) {
            int end = Math.min(start + REACTION_CLEANUP_BATCH_SIZE, parentFakeIds.size());
            dao.deleteReactionsByParentFakeIds(userId, parentFakeIds.subList(start, end));
        }
    }

    @Query("UPDATE deletedmessage SET mediaPath = :newPath WHERE userId = :userId AND dialogId = :dialogId AND messageId = :messageId AND (mediaPath IS NULL OR mediaPath = '')")
    void updateMediaPathIfEmpty(long userId, long dialogId, int messageId, String newPath);
}
