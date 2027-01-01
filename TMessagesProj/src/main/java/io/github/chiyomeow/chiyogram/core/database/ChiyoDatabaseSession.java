package io.github.chiyomeow.chiyogram.core.database;

import io.github.chiyomeow.chiyogram.core.database.dao.DeletedMessageDao;
import io.github.chiyomeow.chiyogram.core.database.dao.EditedMessageDao;
import io.github.chiyomeow.chiyogram.core.database.dao.LastSeenDao;
import io.github.chiyomeow.chiyogram.core.database.dao.ReadReceiptDao;

/**
 * Generation-bound view of the active database valid strictly inside a {@link ChiyoDatabaseManager}
 * execution scope.
 */
public final class ChiyoDatabaseSession {
    private final long generation;
    private final DatabaseHandle handle;

    ChiyoDatabaseSession(long generation, DatabaseHandle handle) {
        this.generation = generation;
        this.handle = handle;
    }

    public long getGeneration() {
        return generation;
    }

    public DeletedMessageDao deletedMessageDao() {
        return handle.deletedMessageDao();
    }

    public EditedMessageDao editedMessageDao() {
        return handle.editedMessageDao();
    }

    public LastSeenDao lastSeenDao() {
        return handle.lastSeenDao();
    }

    public ReadReceiptDao readReceiptDao() {
        return handle.readReceiptDao();
    }

    public void runInTransaction(Runnable body) {
        handle.runInTransaction(body);
    }
}
