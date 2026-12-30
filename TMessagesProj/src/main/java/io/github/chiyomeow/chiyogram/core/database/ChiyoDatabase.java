package io.github.chiyomeow.chiyogram.core.database;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.room.Database;
import androidx.room.Room;
import androidx.room.RoomDatabase;

import io.github.chiyomeow.chiyogram.core.database.dao.DeletedMessageDao;
import io.github.chiyomeow.chiyogram.core.database.dao.EditedMessageDao;
import io.github.chiyomeow.chiyogram.core.database.dao.LastSeenDao;
import io.github.chiyomeow.chiyogram.core.database.dao.ReadReceiptDao;
import io.github.chiyomeow.chiyogram.core.database.entities.DeletedMessage;
import io.github.chiyomeow.chiyogram.core.database.entities.DeletedMessageReaction;
import io.github.chiyomeow.chiyogram.core.database.entities.EditedMessage;
import io.github.chiyomeow.chiyogram.core.database.entities.LastSeenEntity;
import io.github.chiyomeow.chiyogram.core.database.entities.ReadReceiptEntity;

@Database(entities = {
        EditedMessage.class,
        DeletedMessage.class,
        DeletedMessageReaction.class,
        LastSeenEntity.class,
        ReadReceiptEntity.class
}, version = ChiyoDatabaseConstants.VERSION)
public abstract class ChiyoDatabase extends RoomDatabase {

    public static final int MIN_SUPPORTED_VERSION = ChiyoDatabaseConstants.MIN_SUPPORTED_VERSION;
    public static final int VERSION = ChiyoDatabaseConstants.VERSION;

    public abstract EditedMessageDao editedMessageDao();

    public abstract DeletedMessageDao deletedMessageDao();

    public abstract LastSeenDao lastSeenDao();

    public abstract ReadReceiptDao readReceiptDao();

    @NonNull
    public static RoomDatabase.Builder<ChiyoDatabase> builder(@NonNull Context context, @NonNull String name) {
        return Room.databaseBuilder(context.getApplicationContext(), ChiyoDatabase.class, name)
                .addMigrations(ChiyoDatabaseMigrations.all());
    }
}
