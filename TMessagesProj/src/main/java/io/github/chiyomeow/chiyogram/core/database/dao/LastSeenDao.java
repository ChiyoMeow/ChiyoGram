package io.github.chiyomeow.chiyogram.core.database.dao;

import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;

import java.util.List;

import io.github.chiyomeow.chiyogram.core.database.entities.LastSeenEntity;

@Dao
public interface LastSeenDao {
    @Query("SELECT * FROM LastSeenEntity")
    List<LastSeenEntity> getAll();

    @Query("SELECT COUNT(*) FROM LastSeenEntity")
    int countAll();

    @Query("DELETE FROM LastSeenEntity WHERE lastSeen < :cutoff")
    void deleteOlderThan(int cutoff);

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    void upsertAll(List<LastSeenEntity> entities);
}
