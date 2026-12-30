package io.github.chiyomeow.chiyogram.core.database.entities;

import androidx.room.Entity;

/**
 * Last seen timestamp keyed by target user ID. Preserved as-is during schema-compatible migration.
 */
@Entity(tableName = "LastSeenEntity", primaryKeys = {"userId"})
public class LastSeenEntity {
    public long userId;
    public int lastSeen;
}
