package io.github.chiyomeow.chiyogram.core.database.dao;

import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;

import java.util.List;

import io.github.chiyomeow.chiyogram.core.database.entities.ReadReceiptEntity;

@Dao
public interface ReadReceiptDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void upsert(ReadReceiptEntity entity);

    @Query("SELECT readDate FROM ReadReceiptEntity WHERE userId = :userId AND dialogId = :dialogId AND minMessageId <= :messageId AND maxMessageId >= :messageId ORDER BY (maxMessageId - minMessageId) ASC, readDate ASC LIMIT 1")
    Integer getReadDate(long userId, long dialogId, int messageId);

    @Query("SELECT * FROM ReadReceiptEntity WHERE userId = :userId AND dialogId = :dialogId")
    List<ReadReceiptEntity> getByDialog(long userId, long dialogId);

    @Query("SELECT COUNT(*) FROM ReadReceiptEntity WHERE userId = :userId")
    int countAll(long userId);

    @Query("DELETE FROM ReadReceiptEntity WHERE userId = :userId AND dialogId = :dialogId")
    void deleteByDialog(long userId, long dialogId);

    @Query("DELETE FROM ReadReceiptEntity WHERE userId = :userId")
    void deleteByUser(long userId);
}
