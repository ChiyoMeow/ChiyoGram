package io.github.chiyomeow.chiyogram.core.database;

import java.io.IOException;

import io.github.chiyomeow.chiyogram.core.database.dao.DeletedMessageDao;
import io.github.chiyomeow.chiyogram.core.database.dao.EditedMessageDao;
import io.github.chiyomeow.chiyogram.core.database.dao.LastSeenDao;
import io.github.chiyomeow.chiyogram.core.database.dao.ReadReceiptDao;

/**
 * Low-level handle owned exclusively by {@link ChiyoDatabaseManager}.
 */
public interface DatabaseHandle {

    DeletedMessageDao deletedMessageDao();

    EditedMessageDao editedMessageDao();

    LastSeenDao lastSeenDao();

    ReadReceiptDao readReceiptDao();

    void runInTransaction(Runnable body);

    /**
     * Forces a blocking {@code PRAGMA wal_checkpoint(FULL)} and fails if SQLite reports busy.
     */
    void checkpointFull() throws IOException;

    /**
     * Verifies the underlying database can be opened and queried cleanly.
     */
    void ensureWritable() throws IOException;

    void close();
}
