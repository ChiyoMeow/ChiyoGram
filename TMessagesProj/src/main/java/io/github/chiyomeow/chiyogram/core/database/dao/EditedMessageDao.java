package io.github.chiyomeow.chiyogram.core.database.dao;

import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.Query;

import java.util.List;

import io.github.chiyomeow.chiyogram.core.database.entities.EditedMessage;

@Dao
public interface EditedMessageDao {
    @Query("SELECT * FROM editedmessage WHERE userId = :userId AND dialogId = :dialogId AND messageId = :messageId ORDER BY entityCreateDate")
    List<EditedMessage> getAllRevisions(long userId, long dialogId, long messageId);

    @Query("UPDATE editedmessage SET mediaPath = :newPath WHERE userId = :userId AND dialogId = :dialogId AND messageId = :messageId AND mediaPath = :oldPath")
    void updateAttachmentForRevisionsBetweenDates(long userId, long dialogId, long messageId, String oldPath, String newPath);

    @Query("SELECT * FROM editedmessage WHERE userId = :userId AND dialogId = :dialogId AND messageId = :messageId ORDER BY entityCreateDate DESC LIMIT 1")
    EditedMessage getLastRevision(long userId, long dialogId, long messageId);

    @Query("SELECT EXISTS(SELECT * FROM editedmessage WHERE userId = :userId AND dialogId = :dialogId AND messageId = :messageId)")
    boolean hasAnyRevisions(long userId, long dialogId, long messageId);

    @Query("SELECT DISTINCT messageId FROM editedmessage WHERE userId = :userId AND dialogId = :dialogId")
    List<Integer> getEditedMessageIdsByDialog(long userId, long dialogId);

    @Query("SELECT mediaPath FROM editedmessage WHERE userId = :userId AND dialogId = :dialogId AND mediaPath IS NOT NULL AND mediaPath != ''")
    List<String> getMediaPathsByDialog(long userId, long dialogId);

    @Query("SELECT hqThumbPath FROM editedmessage WHERE userId = :userId AND dialogId = :dialogId AND hqThumbPath IS NOT NULL AND hqThumbPath != ''")
    List<String> getHqThumbPathsByDialog(long userId, long dialogId);

    @Query("SELECT mediaPath FROM editedmessage WHERE userId = :userId AND mediaPath IS NOT NULL AND mediaPath != ''")
    List<String> getMediaPathsByUser(long userId);

    @Query("SELECT hqThumbPath FROM editedmessage WHERE userId = :userId AND hqThumbPath IS NOT NULL AND hqThumbPath != ''")
    List<String> getHqThumbPathsByUser(long userId);

    @Query("SELECT mediaPath FROM editedmessage WHERE userId = :userId AND dialogId = :dialogId AND messageId IN (:messageIds) AND mediaPath IS NOT NULL AND mediaPath != ''")
    List<String> getMediaPathsByIds(long userId, long dialogId, List<Integer> messageIds);

    @Query("SELECT hqThumbPath FROM editedmessage WHERE userId = :userId AND dialogId = :dialogId AND messageId IN (:messageIds) AND hqThumbPath IS NOT NULL AND hqThumbPath != ''")
    List<String> getHqThumbPathsByIds(long userId, long dialogId, List<Integer> messageIds);

    @Query("SELECT COUNT(*) FROM editedmessage WHERE mediaPath = :mediaPath")
    int countMediaPathReferences(String mediaPath);

    @Query("SELECT DISTINCT mediaPath FROM editedmessage WHERE mediaPath IN (:mediaPaths)")
    List<String> getReferencedMediaPaths(List<String> mediaPaths);

    @Query("SELECT DISTINCT hqThumbPath FROM editedmessage WHERE hqThumbPath IN (:paths)")
    List<String> getReferencedHqThumbPaths(List<String> paths);

    @Query("DELETE FROM editedmessage WHERE userId = :userId AND dialogId = :dialogId")
    void deleteByDialog(long userId, long dialogId);

    @Query("DELETE FROM editedmessage WHERE userId = :userId AND dialogId = :dialogId AND messageId IN (:messageIds)")
    void deleteByDialogIdAndMessageIds(long userId, long dialogId, List<Integer> messageIds);

    @Query("DELETE FROM editedmessage WHERE userId = :userId AND fakeId = :fakeId")
    int deleteByFakeId(long userId, long fakeId);

    @Query("DELETE FROM editedmessage WHERE userId = :userId")
    void deleteByUser(long userId);

    @Query("SELECT mediaPath FROM editedmessage WHERE userId = :userId AND fakeId = :fakeId LIMIT 1")
    String getMediaPathByFakeId(long userId, long fakeId);

    @Query("SELECT hqThumbPath FROM editedmessage WHERE userId = :userId AND fakeId = :fakeId LIMIT 1")
    String getHqThumbPathByFakeId(long userId, long fakeId);

    @Insert
    void insert(EditedMessage revision);
}
