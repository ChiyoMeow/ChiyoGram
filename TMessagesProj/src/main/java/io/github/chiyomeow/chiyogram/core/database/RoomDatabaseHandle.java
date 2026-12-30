package io.github.chiyomeow.chiyogram.core.database;

import android.content.Context;
import android.database.Cursor;

import androidx.annotation.NonNull;
import androidx.room.RoomDatabase;
import androidx.sqlite.db.SupportSQLiteDatabase;

import java.io.IOException;

import io.github.chiyomeow.chiyogram.core.database.dao.DeletedMessageDao;
import io.github.chiyomeow.chiyogram.core.database.dao.EditedMessageDao;
import io.github.chiyomeow.chiyogram.core.database.dao.LastSeenDao;
import io.github.chiyomeow.chiyogram.core.database.dao.ReadReceiptDao;

/**
 * Production {@link DatabaseHandle} backed by Room's {@link ChiyoDatabase}.
 */
public final class RoomDatabaseHandle implements DatabaseHandle {
    private final ChiyoDatabase database;
    private final DeletedMessageDao deletedMessageDao;
    private final EditedMessageDao editedMessageDao;
    private final LastSeenDao lastSeenDao;
    private final ReadReceiptDao readReceiptDao;

    public RoomDatabaseHandle(@NonNull ChiyoDatabase database) {
        this.database = database;
        this.deletedMessageDao = database.deletedMessageDao();
        this.editedMessageDao = database.editedMessageDao();
        this.lastSeenDao = database.lastSeenDao();
        this.readReceiptDao = database.readReceiptDao();
    }

    @NonNull
    public static RoomDatabaseHandle open(
            @NonNull Context context,
            @NonNull String databaseName,
            boolean allowMainThreadQueries
    ) {
        RoomDatabase.Builder<ChiyoDatabase> builder = ChiyoDatabase.builder(context, databaseName);
        if (allowMainThreadQueries) {
            builder.allowMainThreadQueries();
        }
        return new RoomDatabaseHandle(builder.build());
    }

    public ChiyoDatabase getRoomDatabase() {
        return database;
    }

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
        return lastSeenDao;
    }

    @Override
    public ReadReceiptDao readReceiptDao() {
        return readReceiptDao;
    }

    @Override
    public void runInTransaction(Runnable body) {
        database.runInTransaction(body);
    }

    @Override
    public void checkpointFull() throws IOException {
        SupportSQLiteDatabase db = database.getOpenHelper().getWritableDatabase();
        try (Cursor cursor = db.query("PRAGMA wal_checkpoint(FULL)")) {
            if (!cursor.moveToFirst() || cursor.getInt(0) != 0) {
                throw new IOException("Chiyo database WAL checkpoint is busy");
            }
        }
    }

    @Override
    public void ensureWritable() throws IOException {
        try {
            SupportSQLiteDatabase db = database.getOpenHelper().getWritableDatabase();
            if (!db.isOpen()) {
                throw new IOException("Chiyo database failed to open");
            }
        } catch (IOException e) {
            throw e;
        } catch (RuntimeException e) {
            throw new IOException("Failed to open writable Chiyo database", e);
        }
    }

    @Override
    public void close() {
        database.close();
    }
}
