package io.github.chiyomeow.chiyogram.core.database;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import androidx.room.Room;
import androidx.room.testing.MigrationTestHelper;
import androidx.sqlite.db.SupportSQLiteDatabase;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import io.github.chiyomeow.chiyogram.core.database.ChiyoDatabaseBackupController;
import io.github.chiyomeow.chiyogram.core.database.ChiyoDatabase;
import io.github.chiyomeow.chiyogram.core.database.ChiyoDatabaseConstants;
import io.github.chiyomeow.chiyogram.core.database.ChiyoDatabaseMigrations;
import io.github.chiyomeow.chiyogram.core.database.entities.DeletedMessage;
import io.github.chiyomeow.chiyogram.core.database.entities.DeletedMessageFull;
import io.github.chiyomeow.chiyogram.core.database.entities.DeletedMessageReaction;
import io.github.chiyomeow.chiyogram.core.database.entities.EditedMessage;
import io.github.chiyomeow.chiyogram.core.database.entities.LastSeenEntity;
import io.github.chiyomeow.chiyogram.core.database.entities.ReadReceiptEntity;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Phase 6A.0 Android instrumentation baseline verifying lossless Room schema upgrades across every
 * supported historical version ({@code v21 -> v27}), direct v27 open, fresh v27 creation, schema
 * identity hash stability, cross-account isolation, WAL export safety, and fail-closed import
 * validation against strictly synthetic isolated databases.
 */
@RunWith(AndroidJUnit4.class)
public class AyuDatabaseMigrationBaselineTest {

    public static final String EXPECTED_V27_IDENTITY_HASH = ChiyoDatabaseConstants.EXPECTED_V27_IDENTITY_HASH;

    private static final long ACCOUNT_A = 1001001L;
    private static final long ACCOUNT_B = 2002002L;
    private static final long SHARED_CHANNEL_DIALOG = -10099887766L;
    private static final int SHARED_MSG_ID = 42;

    @Rule
    public final MigrationTestHelper migrationHelper = new MigrationTestHelper(
            InstrumentationRegistry.getInstrumentation(),
            ChiyoDatabase.class
    );

    private Context targetContext;
    private final List<String> createdDbNames = new ArrayList<>();
    private final List<File> createdTempFiles = new ArrayList<>();

    @Before
    public void setUp() {
        targetContext = InstrumentationRegistry.getInstrumentation().getTargetContext();
    }

    @After
    public void tearDown() {
        for (String name : createdDbNames) {
            targetContext.deleteDatabase(name);
        }
        createdDbNames.clear();
        for (File file : createdTempFiles) {
            if (file.exists()) {
                file.delete();
            }
        }
        createdTempFiles.clear();
    }

    private String nextSyntheticDbName(String tag) {
        String name = "phase6a0-" + tag + "-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        createdDbNames.add(name);
        targetContext.deleteDatabase(name);
        return name;
    }

    private File nextTempFile(String name) {
        File file = new File(targetContext.getCacheDir(), "phase6a0-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8) + "-" + name);
        createdTempFiles.add(file);
        return file;
    }

    private ChiyoDatabase openProductionRoom(String dbName) {
        return ChiyoDatabase.builder(targetContext, dbName)
                .allowMainThreadQueries()
                .build();
    }

    @Test
    public void migrateFromV21ToV27PreservesDataDefaultsIndicesAndCrossAccountIsolation() throws Exception {
        String dbName = nextSyntheticDbName("v21-to-v27");
        SupportSQLiteDatabase v21 = migrationHelper.createDatabase(dbName, 21);
        long fakeIdA = insertSyntheticMessageRow(v21, "DeletedMessage", 21, ACCOUNT_A, SHARED_CHANNEL_DIALOG, SHARED_MSG_ID, "Deleted A v21");
        long fakeIdB = insertSyntheticMessageRow(v21, "DeletedMessage", 21, ACCOUNT_B, SHARED_CHANNEL_DIALOG, SHARED_MSG_ID, "Deleted B v21");
        insertReactionRow(v21, fakeIdA, "\uD83D\uDC4D", 0L, false, 3, true);
        insertReactionRow(v21, fakeIdB, "\u2764\uFE0F", 9001L, true, 7, false);
        insertSyntheticMessageRow(v21, "EditedMessage", 21, ACCOUNT_A, SHARED_CHANNEL_DIALOG, SHARED_MSG_ID, "Edited A v21");
        insertSyntheticMessageRow(v21, "EditedMessage", 21, ACCOUNT_B, SHARED_CHANNEL_DIALOG, SHARED_MSG_ID, "Edited B v21");
        v21.close();

        SupportSQLiteDatabase migrated = migrationHelper.runMigrationsAndValidate(
                dbName, ChiyoDatabase.VERSION, true, ChiyoDatabaseMigrations.all()
        );
        assertExpectedIndicesPresent(migrated);
        migrated.close();

        ChiyoDatabase roomDb = openProductionRoom(dbName);
        try {
            assertEquals(1, roomDb.deletedMessageDao().countByDialog(ACCOUNT_A, SHARED_CHANNEL_DIALOG));
            assertEquals(1, roomDb.deletedMessageDao().countByDialog(ACCOUNT_B, SHARED_CHANNEL_DIALOG));

            DeletedMessageFull fullA = roomDb.deletedMessageDao().getMessage(ACCOUNT_A, SHARED_CHANNEL_DIALOG, SHARED_MSG_ID);
            DeletedMessageFull fullB = roomDb.deletedMessageDao().getMessage(ACCOUNT_B, SHARED_CHANNEL_DIALOG, SHARED_MSG_ID);
            assertNotNull(fullA);
            assertNotNull(fullB);
            assertEquals("Deleted A v21", fullA.message.text);
            assertEquals("Deleted B v21", fullB.message.text);
            // Migrated default values for columns added in v23..v25
            assertFalse(fullA.message.replyQuote);
            assertNull(fullA.message.replyQuoteText);
            assertNull(fullA.message.replyQuoteEntities);
            assertNull(fullA.message.replyFromSerialized);
            assertNull(fullA.message.replyMarkupSerialized);
            assertEquals(0, fullA.message.forwards);

            assertEquals(1, fullA.reactions.size());
            assertEquals("\uD83D\uDC4D", fullA.reactions.get(0).emoticon);
            assertEquals(3, fullA.reactions.get(0).count);
            assertTrue(fullA.reactions.get(0).selfSelected);

            assertEquals(1, fullB.reactions.size());
            assertEquals("\u2764\uFE0F", fullB.reactions.get(0).emoticon);
            assertEquals(9001L, fullB.reactions.get(0).documentId);
            assertTrue(fullB.reactions.get(0).isCustom);

            List<EditedMessage> editsA = roomDb.editedMessageDao().getAllRevisions(ACCOUNT_A, SHARED_CHANNEL_DIALOG, SHARED_MSG_ID);
            List<EditedMessage> editsB = roomDb.editedMessageDao().getAllRevisions(ACCOUNT_B, SHARED_CHANNEL_DIALOG, SHARED_MSG_ID);
            assertEquals(1, editsA.size());
            assertEquals(1, editsB.size());
            assertEquals("Edited A v21", editsA.get(0).text);
            assertEquals("Edited B v21", editsB.get(0).text);
            assertFalse(editsA.get(0).replyQuote);
            assertEquals(0, editsA.get(0).forwards);

            // Verify post-migration v27 writes and read-backs across all 5 tables work cleanly!
            verifyPostMigrationV27WritesAndReads(roomDb);
        } finally {
            roomDb.close();
        }
    }

    @Test
    public void legacyAyuDatabaseV27SchemaOpensDirectlyInChiyoDatabaseWithoutMigration() throws Exception {
        // Construct a synthetic v27 SQLite DB strictly from the preserved historical
        // com.radolyn.ayugram.database.AyuDatabase/27.json schema (simulating an old APK DB on disk),
        // then open it directly with the new ChiyoDatabase without destructive fallback!
        String legacyDbName = nextSyntheticDbName("legacy-ayu-v27-direct");
        File legacyDbFile = targetContext.getDatabasePath(legacyDbName);
        if (legacyDbFile.getParentFile() != null) {
            legacyDbFile.getParentFile().mkdirs();
        }
        String schemaJson = readInstrumentationAsset("com.radolyn.ayugram.database.AyuDatabase/27.json");
        JSONObject root = new JSONObject(schemaJson);
        JSONObject databaseObj = root.getJSONObject("database");
        assertEquals(EXPECTED_V27_IDENTITY_HASH, databaseObj.getString("identityHash"));

        try (SQLiteDatabase raw = SQLiteDatabase.openOrCreateDatabase(legacyDbFile, null)) {
            JSONArray entities = databaseObj.getJSONArray("entities");
            for (int i = 0; i < entities.length(); i++) {
                JSONObject entity = entities.getJSONObject(i);
                String tableName = entity.getString("tableName");
                String createSql = entity.getString("createSql").replace("${TABLE_NAME}", tableName);
                raw.execSQL(createSql);
                JSONArray indices = entity.optJSONArray("indices");
                if (indices != null) {
                    for (int j = 0; j < indices.length(); j++) {
                        JSONObject idx = indices.getJSONObject(j);
                        String idxSql = idx.getString("createSql").replace("${TABLE_NAME}", tableName);
                        raw.execSQL(idxSql);
                    }
                }
            }
            JSONArray setupQueries = databaseObj.getJSONArray("setupQueries");
            for (int i = 0; i < setupQueries.length(); i++) {
                raw.execSQL(setupQueries.getString(i));
            }
            raw.setVersion(ChiyoDatabaseConstants.VERSION);

            // Seed rows across all 5 tables in the legacy v27 DB
            long fakeId = insertSyntheticMessageRowRaw(raw, "DeletedMessage", ACCOUNT_A, SHARED_CHANNEL_DIALOG, 901, "Legacy APK Deleted");
            ContentValues rcv = new ContentValues();
            rcv.put("deletedMessageId", fakeId);
            rcv.put("emoticon", "\uD83D\uDC4D");
            rcv.put("documentId", 0L);
            rcv.put("isCustom", 0);
            rcv.put("count", 5);
            rcv.put("selfSelected", 1);
            raw.insertOrThrow("DeletedMessageReaction", null, rcv);
            insertSyntheticMessageRowRaw(raw, "EditedMessage", ACCOUNT_A, SHARED_CHANNEL_DIALOG, 901, "Legacy APK Edited");
            ContentValues lsv = new ContentValues();
            lsv.put("userId", 555001L);
            lsv.put("lastSeen", 1700012345);
            raw.insertOrThrow("LastSeenEntity", null, lsv);
            ContentValues rrv = new ContentValues();
            rrv.put("userId", ACCOUNT_A);
            rrv.put("dialogId", SHARED_CHANNEL_DIALOG);
            rrv.put("minMessageId", 900);
            rrv.put("maxMessageId", 910);
            rrv.put("readDate", 1700012999);
            raw.insertOrThrow("ReadReceiptEntity", null, rrv);
        }

        // Open directly with new ChiyoDatabase (no fallbackToDestructiveMigration!)
        ChiyoDatabase chiyoDb = ChiyoDatabase.builder(targetContext, legacyDbName)
                .allowMainThreadQueries()
                .build();
        try {
            assertEquals(EXPECTED_V27_IDENTITY_HASH, readRoomIdentityHash(chiyoDb.getOpenHelper().getReadableDatabase()));
            DeletedMessageFull full = chiyoDb.deletedMessageDao().getMessage(ACCOUNT_A, SHARED_CHANNEL_DIALOG, 901);
            assertNotNull(full);
            assertEquals("Legacy APK Deleted", full.message.text);
            assertEquals(1, full.reactions.size());
            assertEquals(5, full.reactions.get(0).count);
            EditedMessage edit = chiyoDb.editedMessageDao().getLastRevision(ACCOUNT_A, SHARED_CHANNEL_DIALOG, 901);
            assertNotNull(edit);
            assertEquals("Legacy APK Edited", edit.text);
            assertEquals(1, chiyoDb.lastSeenDao().countAll());
            assertEquals(Integer.valueOf(1700012999),
                    chiyoDb.readReceiptDao().getReadDate(ACCOUNT_A, SHARED_CHANNEL_DIALOG, 905));
            verifyPostMigrationV27WritesAndReads(chiyoDb);
        } finally {
            chiyoDb.close();
        }
    }

    @Test
    public void migrateFromV22ToV27PreservesRecordsAndIndices() throws Exception {
        String dbName = nextSyntheticDbName("v22-to-v27");
        SupportSQLiteDatabase v22 = migrationHelper.createDatabase(dbName, 22);
        long fakeId = insertSyntheticMessageRow(v22, "DeletedMessage", 22, ACCOUNT_A, SHARED_CHANNEL_DIALOG, 100, "Deleted v22");
        insertReactionRow(v22, fakeId, "\uD83D\uDD25", 0L, false, 2, false);
        insertSyntheticMessageRow(v22, "EditedMessage", 22, ACCOUNT_A, SHARED_CHANNEL_DIALOG, 100, "Edited v22");
        v22.close();

        SupportSQLiteDatabase migrated = migrationHelper.runMigrationsAndValidate(
                dbName, ChiyoDatabase.VERSION, true, ChiyoDatabaseMigrations.all()
        );
        assertExpectedIndicesPresent(migrated);
        migrated.close();

        ChiyoDatabase roomDb = openProductionRoom(dbName);
        try {
            DeletedMessageFull full = roomDb.deletedMessageDao().getMessage(ACCOUNT_A, SHARED_CHANNEL_DIALOG, 100);
            assertNotNull(full);
            assertEquals("Deleted v22", full.message.text);
            assertFalse(full.message.replyQuote);
            assertEquals(0, full.message.forwards);
            assertEquals(1, full.reactions.size());
            verifyPostMigrationV27WritesAndReads(roomDb);
        } finally {
            roomDb.close();
        }
    }

    @Test
    public void migrateFromV23ToV27PreservesQuoteFields() throws Exception {
        String dbName = nextSyntheticDbName("v23-to-v27");
        SupportSQLiteDatabase v23 = migrationHelper.createDatabase(dbName, 23);
        insertSyntheticMessageRow(v23, "DeletedMessage", 23, ACCOUNT_A, SHARED_CHANNEL_DIALOG, 101, "Deleted v23");
        insertSyntheticMessageRow(v23, "EditedMessage", 23, ACCOUNT_A, SHARED_CHANNEL_DIALOG, 101, "Edited v23");
        v23.close();

        SupportSQLiteDatabase migrated = migrationHelper.runMigrationsAndValidate(
                dbName, ChiyoDatabase.VERSION, true, ChiyoDatabaseMigrations.all()
        );
        assertExpectedIndicesPresent(migrated);
        migrated.close();

        ChiyoDatabase roomDb = openProductionRoom(dbName);
        try {
            DeletedMessageFull full = roomDb.deletedMessageDao().getMessage(ACCOUNT_A, SHARED_CHANNEL_DIALOG, 101);
            assertNotNull(full);
            assertTrue(full.message.replyQuote);
            assertEquals("quoted-v23", full.message.replyQuoteText);
            assertArrayEquals("ent".getBytes(StandardCharsets.UTF_8), full.message.replyQuoteEntities);
            assertArrayEquals("from".getBytes(StandardCharsets.UTF_8), full.message.replyFromSerialized);
            assertNull(full.message.replyMarkupSerialized);
            assertEquals(0, full.message.forwards);

            EditedMessage edit = roomDb.editedMessageDao().getLastRevision(ACCOUNT_A, SHARED_CHANNEL_DIALOG, 101);
            assertNotNull(edit);
            assertTrue(edit.replyQuote);
            assertEquals("quoted-v23", edit.replyQuoteText);
            verifyPostMigrationV27WritesAndReads(roomDb);
        } finally {
            roomDb.close();
        }
    }

    @Test
    public void migrateFromV24ToV27PreservesReplyMarkup() throws Exception {
        String dbName = nextSyntheticDbName("v24-to-v27");
        SupportSQLiteDatabase v24 = migrationHelper.createDatabase(dbName, 24);
        insertSyntheticMessageRow(v24, "DeletedMessage", 24, ACCOUNT_A, SHARED_CHANNEL_DIALOG, 102, "Deleted v24");
        insertSyntheticMessageRow(v24, "EditedMessage", 24, ACCOUNT_A, SHARED_CHANNEL_DIALOG, 102, "Edited v24");
        v24.close();

        SupportSQLiteDatabase migrated = migrationHelper.runMigrationsAndValidate(
                dbName, ChiyoDatabase.VERSION, true, ChiyoDatabaseMigrations.all()
        );
        assertExpectedIndicesPresent(migrated);
        migrated.close();

        ChiyoDatabase roomDb = openProductionRoom(dbName);
        try {
            DeletedMessageFull full = roomDb.deletedMessageDao().getMessage(ACCOUNT_A, SHARED_CHANNEL_DIALOG, 102);
            assertNotNull(full);
            assertArrayEquals("markup-v24".getBytes(StandardCharsets.UTF_8), full.message.replyMarkupSerialized);
            assertEquals(0, full.message.forwards);
            verifyPostMigrationV27WritesAndReads(roomDb);
        } finally {
            roomDb.close();
        }
    }

    @Test
    public void migrateFromV25ToV27PreservesForwardsCount() throws Exception {
        String dbName = nextSyntheticDbName("v25-to-v27");
        SupportSQLiteDatabase v25 = migrationHelper.createDatabase(dbName, 25);
        insertSyntheticMessageRow(v25, "DeletedMessage", 25, ACCOUNT_A, SHARED_CHANNEL_DIALOG, 103, "Deleted v25");
        insertSyntheticMessageRow(v25, "EditedMessage", 25, ACCOUNT_A, SHARED_CHANNEL_DIALOG, 103, "Edited v25");
        v25.close();

        SupportSQLiteDatabase migrated = migrationHelper.runMigrationsAndValidate(
                dbName, ChiyoDatabase.VERSION, true, ChiyoDatabaseMigrations.all()
        );
        assertExpectedIndicesPresent(migrated);
        migrated.close();

        ChiyoDatabase roomDb = openProductionRoom(dbName);
        try {
            DeletedMessageFull full = roomDb.deletedMessageDao().getMessage(ACCOUNT_A, SHARED_CHANNEL_DIALOG, 103);
            assertNotNull(full);
            assertEquals(19, full.message.forwards);
            EditedMessage edit = roomDb.editedMessageDao().getLastRevision(ACCOUNT_A, SHARED_CHANNEL_DIALOG, 103);
            assertNotNull(edit);
            assertEquals(19, edit.forwards);
            verifyPostMigrationV27WritesAndReads(roomDb);
        } finally {
            roomDb.close();
        }
    }

    @Test
    public void migrateFromV26ToV27PreservesLastSeenAndAddsReadReceiptTable() throws Exception {
        String dbName = nextSyntheticDbName("v26-to-v27");
        SupportSQLiteDatabase v26 = migrationHelper.createDatabase(dbName, 26);
        insertSyntheticMessageRow(v26, "DeletedMessage", 26, ACCOUNT_A, SHARED_CHANNEL_DIALOG, 104, "Deleted v26");
        ContentValues ls = new ContentValues();
        ls.put("userId", 777001L);
        ls.put("lastSeen", 1700001234);
        v26.insert("LastSeenEntity", SQLiteDatabase.CONFLICT_REPLACE, ls);
        v26.close();

        SupportSQLiteDatabase migrated = migrationHelper.runMigrationsAndValidate(
                dbName, ChiyoDatabase.VERSION, true, ChiyoDatabaseMigrations.all()
        );
        assertExpectedIndicesPresent(migrated);
        migrated.close();

        ChiyoDatabase roomDb = openProductionRoom(dbName);
        try {
            List<LastSeenEntity> lastSeens = roomDb.lastSeenDao().getAll();
            assertEquals(1, lastSeens.size());
            assertEquals(777001L, lastSeens.get(0).userId);
            assertEquals(1700001234, lastSeens.get(0).lastSeen);
            verifyPostMigrationV27WritesAndReads(roomDb);
        } finally {
            roomDb.close();
        }
    }

    @Test
    public void directOpenV27AndFreshCreateV27MatchIdentityHashAndCrossAccountContracts() throws Exception {
        // 1) Direct open of pre-existing v27 schema DB
        String directDbName = nextSyntheticDbName("v27-direct");
        SupportSQLiteDatabase v27 = migrationHelper.createDatabase(directDbName, 27);
        insertSyntheticMessageRow(v27, "DeletedMessage", 27, ACCOUNT_A, SHARED_CHANNEL_DIALOG, SHARED_MSG_ID, "Direct A");
        insertSyntheticMessageRow(v27, "DeletedMessage", 27, ACCOUNT_B, SHARED_CHANNEL_DIALOG, SHARED_MSG_ID, "Direct B");
        ContentValues rr = new ContentValues();
        rr.put("userId", ACCOUNT_A);
        rr.put("dialogId", SHARED_CHANNEL_DIALOG);
        rr.put("minMessageId", 10);
        rr.put("maxMessageId", 50);
        rr.put("readDate", 1700009999);
        v27.insert("ReadReceiptEntity", SQLiteDatabase.CONFLICT_REPLACE, rr);
        v27.close();

        ChiyoDatabase directRoom = openProductionRoom(directDbName);
        try {
            assertEquals(EXPECTED_V27_IDENTITY_HASH, readRoomIdentityHash(directRoom.getOpenHelper().getReadableDatabase()));
            assertExpectedIndicesPresent(directRoom.getOpenHelper().getReadableDatabase());
            assertEquals("Direct A", directRoom.deletedMessageDao().getMessage(ACCOUNT_A, SHARED_CHANNEL_DIALOG, SHARED_MSG_ID).message.text);
            assertEquals("Direct B", directRoom.deletedMessageDao().getMessage(ACCOUNT_B, SHARED_CHANNEL_DIALOG, SHARED_MSG_ID).message.text);
            assertEquals(Integer.valueOf(1700009999), directRoom.readReceiptDao().getReadDate(ACCOUNT_A, SHARED_CHANNEL_DIALOG, 42));
            assertNull("Read receipt must stay isolated by userId",
                    directRoom.readReceiptDao().getReadDate(ACCOUNT_B, SHARED_CHANNEL_DIALOG, 42));
        } finally {
            directRoom.close();
        }

        // 2) Fresh v27 creation via Room.databaseBuilder
        String freshDbName = nextSyntheticDbName("v27-fresh");
        ChiyoDatabase freshRoom = openProductionRoom(freshDbName);
        try {
            assertEquals(EXPECTED_V27_IDENTITY_HASH, readRoomIdentityHash(freshRoom.getOpenHelper().getWritableDatabase()));
            assertExpectedIndicesPresent(freshRoom.getOpenHelper().getReadableDatabase());
            verifyPostMigrationV27WritesAndReads(freshRoom);
        } finally {
            freshRoom.close();
        }
    }

    @Test
    public void importValidationRejectsCorruptTruncatedTooOldAndTooNewFilesLeavingSyntheticLiveDbIntact() throws Exception {
        String liveDbName = nextSyntheticDbName("live-guard");
        ChiyoDatabase liveDb = openProductionRoom(liveDbName);
        try {
            DeletedMessage baseline = buildDeletedMessage(ACCOUNT_A, SHARED_CHANNEL_DIALOG, 701, "Live baseline");
            liveDb.deletedMessageDao().insert(baseline);
            assertEquals(1, liveDb.deletedMessageDao().countAll(ACCOUNT_A));

            // 1) Garbage / non-SQLite file
            File garbage = nextTempFile("garbage.db");
            try (FileOutputStream out = new FileOutputStream(garbage)) {
                out.write("NOT A SQLITE DATABASE AT ALL".getBytes(StandardCharsets.UTF_8));
            }
            assertImportValidationFails("garbage bytes", garbage);

            // 2) Truncated SQLite file (only first 64 bytes of a valid v27 DB)
            File validSnapshot = exportSyntheticSnapshot(liveDb, liveDbName, "valid-src.db");
            File truncated = nextTempFile("truncated.db");
            byte[] headerBytes = new byte[64];
            try (FileInputStream in = new FileInputStream(validSnapshot)) {
                assertEquals(64, in.read(headerBytes));
            }
            try (FileOutputStream out = new FileOutputStream(truncated)) {
                out.write(headerBytes);
            }
            assertImportValidationFails("truncated sqlite", truncated);

            // 3) Integrity check failure (corrupt interior B-tree page in a valid SQLite file)
            File corrupt = nextTempFile("corrupt.db");
            copyFile(validSnapshot, corrupt);
            try (RandomAccessFile raf = new RandomAccessFile(corrupt, "rw")) {
                long pageSize = 4096L;
                long offset = Math.min(Math.max(pageSize, raf.length() - 512L), raf.length() - 128L);
                raf.seek(offset);
                byte[] bad = new byte[128];
                Arrays.fill(bad, (byte) 0xFF);
                raf.write(bad);
            }
            assertImportValidationFails("corrupted page", corrupt);

            // 4) Version < 21 (v20)
            File tooOld = nextTempFile("v20.db");
            try (SQLiteDatabase raw = SQLiteDatabase.openOrCreateDatabase(tooOld, null)) {
                raw.execSQL("CREATE TABLE dummy (id INTEGER PRIMARY KEY)");
                raw.setVersion(ChiyoDatabase.MIN_SUPPORTED_VERSION - 1);
            }
            assertImportValidationFails("version 20 < min 21", tooOld);

            // 5) Version > 27 (v28)
            File tooNew = nextTempFile("v28.db");
            try (SQLiteDatabase raw = SQLiteDatabase.openOrCreateDatabase(tooNew, null)) {
                raw.execSQL("CREATE TABLE dummy (id INTEGER PRIMARY KEY)");
                raw.setVersion(ChiyoDatabase.VERSION + 1);
            }
            assertImportValidationFails("version 28 > max 27", tooNew);

            // 6) Valid v27 snapshot passes validation
            ChiyoDatabaseBackupController.validateSqliteDatabaseFile(validSnapshot);

            // Live synthetic DB must remain 100% readable AND writable after all failed checks!
            assertEquals("Live baseline",
                    liveDb.deletedMessageDao().getMessage(ACCOUNT_A, SHARED_CHANNEL_DIALOG, 701).message.text);
            liveDb.deletedMessageDao().insert(buildDeletedMessage(ACCOUNT_A, SHARED_CHANNEL_DIALOG, 702, "Still writable"));
            assertEquals(2, liveDb.deletedMessageDao().countAll(ACCOUNT_A));
        } finally {
            liveDb.close();
        }
    }

    @Test
    public void exportDuringWalWritesAndFailedReplacementPreserveSyntheticLiveDatabase() throws Exception {
        String liveDbName = nextSyntheticDbName("wal-export");
        ChiyoDatabase liveDb = openProductionRoom(liveDbName);
        ExecutorService writerPool = Executors.newSingleThreadExecutor();
        try {
            // Seed initial row and run concurrent WAL writes
            final ChiyoDatabase writerDb = liveDb;
            writerDb.deletedMessageDao().insert(buildDeletedMessage(ACCOUNT_A, SHARED_CHANNEL_DIALOG, 800, "Initial WAL row"));
            CountDownLatch writesDone = new CountDownLatch(1);
            AtomicReference<Throwable> writeError = new AtomicReference<>();
            writerPool.execute(() -> {
                try {
                    for (int i = 1; i <= 15; i++) {
                        writerDb.deletedMessageDao().insert(
                                buildDeletedMessage(ACCOUNT_A, SHARED_CHANNEL_DIALOG, 800 + i, "Concurrent WAL #" + i));
                    }
                } catch (Throwable t) {
                    writeError.set(t);
                } finally {
                    writesDone.countDown();
                }
            });
            assertTrue("Concurrent WAL writes must complete promptly", writesDone.await(10, TimeUnit.SECONDS));
            assertNull("Unexpected write error: " + writeError.get(), writeError.get());

            // Checkpoint WAL + export snapshot -> verify independent Room DB sees all 16 committed rows!
            File exported = exportSyntheticSnapshot(liveDb, liveDbName, "wal-exported.db");
            String verifyDbName = nextSyntheticDbName("wal-verify");
            File verifyDbFile = targetContext.getDatabasePath(verifyDbName);
            verifyDbFile.getParentFile().mkdirs();
            copyFile(exported, verifyDbFile);
            ChiyoDatabase verifyRoom = openProductionRoom(verifyDbName);
            try {
                assertEquals(16, verifyRoom.deletedMessageDao().countAll(ACCOUNT_A));
                assertEquals("Concurrent WAL #15",
                        verifyRoom.deletedMessageDao().getMessage(ACCOUNT_A, SHARED_CHANNEL_DIALOG, 815).message.text);
            } finally {
                verifyRoom.close();
            }

            // Simulate a failed staging/replacement attempt (broken candidate fails before swap) ->
            // reopen live DB and verify all 16 rows survive AND further writes succeed!
            File brokenCandidate = nextTempFile("broken-replace.db");
            try (FileOutputStream out = new FileOutputStream(brokenCandidate)) {
                out.write("broken-payload".getBytes(StandardCharsets.UTF_8));
            }
            boolean replacementFailed = false;
            try {
                ChiyoDatabaseBackupController.validateSqliteDatabaseFile(brokenCandidate);
            } catch (Exception expected) {
                replacementFailed = true;
            }
            assertTrue("Broken candidate must abort replacement before touching live DB", replacementFailed);

            liveDb.close();
            liveDb = openProductionRoom(liveDbName);
            assertEquals(16, liveDb.deletedMessageDao().countAll(ACCOUNT_A));
            liveDb.deletedMessageDao().insert(buildDeletedMessage(ACCOUNT_B, SHARED_CHANNEL_DIALOG, 900, "Post-failure write"));
            assertEquals(1, liveDb.deletedMessageDao().countAll(ACCOUNT_B));
        } finally {
            writerPool.shutdownNow();
            liveDb.close();
        }
    }

    private void verifyPostMigrationV27WritesAndReads(ChiyoDatabase db) {
        DeletedMessage dm = buildDeletedMessage(ACCOUNT_A, SHARED_CHANNEL_DIALOG, 5001, "Fresh v27 deleted");
        dm.replyQuote = true;
        dm.replyQuoteText = "v27-quote";
        dm.replyMarkupSerialized = "v27-markup".getBytes(StandardCharsets.UTF_8);
        dm.forwards = 12;
        long insertedFakeId = db.deletedMessageDao().insert(dm);
        assertTrue(insertedFakeId > 0);

        DeletedMessageReaction reaction = new DeletedMessageReaction();
        reaction.deletedMessageId = insertedFakeId;
        reaction.emoticon = "\u2728";
        reaction.count = 4;
        reaction.selfSelected = true;
        db.deletedMessageDao().insertReaction(reaction);

        DeletedMessageFull readBack = db.deletedMessageDao().getMessage(ACCOUNT_A, SHARED_CHANNEL_DIALOG, 5001);
        assertNotNull(readBack);
        assertTrue(readBack.message.replyQuote);
        assertEquals("v27-quote", readBack.message.replyQuoteText);
        assertArrayEquals("v27-markup".getBytes(StandardCharsets.UTF_8), readBack.message.replyMarkupSerialized);
        assertEquals(12, readBack.message.forwards);
        assertEquals(1, readBack.reactions.size());
        assertEquals("\u2728", readBack.reactions.get(0).emoticon);

        EditedMessage em = new EditedMessage();
        em.userId = ACCOUNT_B;
        em.dialogId = SHARED_CHANNEL_DIALOG;
        em.messageId = 5001;
        em.entityCreateDate = 1700005000;
        em.text = "Fresh v27 edit";
        em.replyQuote = true;
        em.forwards = 5;
        db.editedMessageDao().insert(em);
        EditedMessage readEdit = db.editedMessageDao().getLastRevision(ACCOUNT_B, SHARED_CHANNEL_DIALOG, 5001);
        assertNotNull(readEdit);
        assertEquals("Fresh v27 edit", readEdit.text);
        assertEquals(5, readEdit.forwards);

        LastSeenEntity ls = new LastSeenEntity();
        ls.userId = 888999L;
        ls.lastSeen = 1700006000;
        db.lastSeenDao().upsertAll(Collections.singletonList(ls));
        assertTrue(db.lastSeenDao().countAll() >= 1);

        ReadReceiptEntity rr = new ReadReceiptEntity();
        rr.userId = ACCOUNT_A;
        rr.dialogId = SHARED_CHANNEL_DIALOG;
        rr.minMessageId = 5000;
        rr.maxMessageId = 5010;
        rr.readDate = 1700007000;
        db.readReceiptDao().upsert(rr);
        assertEquals(Integer.valueOf(1700007000),
                db.readReceiptDao().getReadDate(ACCOUNT_A, SHARED_CHANNEL_DIALOG, 5001));
    }

    private static DeletedMessage buildDeletedMessage(long userId, long dialogId, int msgId, String text) {
        DeletedMessage dm = new DeletedMessage();
        dm.userId = userId;
        dm.dialogId = dialogId;
        dm.peerId = dialogId;
        dm.fromId = userId;
        dm.messageId = msgId;
        dm.date = 1700000000;
        dm.entityCreateDate = 1700000100;
        dm.text = text;
        return dm;
    }

    private static long insertSyntheticMessageRow(
            SupportSQLiteDatabase db,
            String table,
            int schemaVersion,
            long userId,
            long dialogId,
            int messageId,
            String text
    ) {
        ContentValues cv = new ContentValues();
        cv.put("userId", userId);
        cv.put("dialogId", dialogId);
        cv.put("groupedId", 0L);
        cv.put("peerId", dialogId);
        cv.put("fromId", userId);
        cv.put("topicId", 0L);
        cv.put("messageId", messageId);
        cv.put("date", 1700000000);
        cv.put("flags", 0);
        cv.put("editDate", 0);
        cv.put("views", 10);
        cv.put("fwdFlags", 0);
        cv.put("fwdFromId", 0L);
        cv.put("fwdDate", 0);
        cv.put("replyFlags", 0);
        cv.put("replyMessageId", 0);
        cv.put("replyPeerId", 0L);
        cv.put("replyTopId", 0);
        cv.put("replyForumTopic", 0);
        cv.put("entityCreateDate", 1700000100);
        cv.put("text", text);
        cv.put("documentType", 0);

        if (schemaVersion >= 23) {
            cv.put("replyQuote", 1);
            cv.put("replyQuoteText", "quoted-v" + schemaVersion);
            cv.put("replyQuoteEntities", "ent".getBytes(StandardCharsets.UTF_8));
            cv.put("replyFromSerialized", "from".getBytes(StandardCharsets.UTF_8));
        }
        if (schemaVersion >= 24) {
            cv.put("replyMarkupSerialized", ("markup-v" + schemaVersion).getBytes(StandardCharsets.UTF_8));
        }
        if (schemaVersion >= 25) {
            cv.put("forwards", 19);
        }
        return db.insert(table, SQLiteDatabase.CONFLICT_ABORT, cv);
    }

    private static void insertReactionRow(
            SupportSQLiteDatabase db,
            long deletedMessageId,
            String emoticon,
            long documentId,
            boolean isCustom,
            int count,
            boolean selfSelected
    ) {
        ContentValues cv = new ContentValues();
        cv.put("deletedMessageId", deletedMessageId);
        cv.put("emoticon", emoticon);
        cv.put("documentId", documentId);
        cv.put("isCustom", isCustom ? 1 : 0);
        cv.put("count", count);
        cv.put("selfSelected", selfSelected ? 1 : 0);
        db.insert("DeletedMessageReaction", SQLiteDatabase.CONFLICT_ABORT, cv);
    }

    private static void assertExpectedIndicesPresent(SupportSQLiteDatabase db) {
        Set<String> lowerIndexNames = new HashSet<>();
        try (Cursor c = db.query("SELECT name FROM sqlite_master WHERE type = 'index' AND name IS NOT NULL")) {
            while (c.moveToNext()) {
                lowerIndexNames.add(c.getString(0).toLowerCase(java.util.Locale.ROOT));
            }
        }
        String[] expected = {
                "index_deletedmessage_userid_dialogid_messageid",
                "index_deletedmessage_userid_dialogid_topicid_messageid",
                "index_deletedmessage_userid_dialogid_replymessageid_messageid",
                "index_deletedmessage_userid_dialogid_groupedid_messageid",
                "index_deletedmessage_dialogid",
                "index_editedmessage_userid_dialogid_messageid_entitycreatedate",
                "index_editedmessage_userid_entitycreatedate",
                "index_editedmessage_dialogid_messageid",
                "index_deletedmessagereaction_deletedmessageid",
                "index_readreceiptentity_userid_dialogid_maxmessageid"
        };
        for (String idx : expected) {
            assertTrue("Missing expected index: " + idx + " (present=" + lowerIndexNames + ")",
                    lowerIndexNames.contains(idx));
        }
    }

    private static String readRoomIdentityHash(SupportSQLiteDatabase db) {
        try (Cursor c = db.query("SELECT identity_hash FROM room_master_table LIMIT 1")) {
            assertTrue("room_master_table must contain identity_hash", c.moveToFirst());
            return c.getString(0);
        }
    }

    private File exportSyntheticSnapshot(ChiyoDatabase db, String dbName, String outFileName) throws IOException {
        try (Cursor c = db.getOpenHelper().getWritableDatabase().query("PRAGMA wal_checkpoint(FULL)")) {
            assertTrue("WAL checkpoint must return a row", c.moveToFirst());
            assertEquals("WAL checkpoint must not be busy", 0, c.getInt(0));
        }
        File src = targetContext.getDatabasePath(dbName);
        File dst = nextTempFile(outFileName);
        copyFile(src, dst);
        return dst;
    }

    private static void copyFile(File src, File dst) throws IOException {
        try (FileInputStream in = new FileInputStream(src);
             FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            out.flush();
        }
    }

    private static void assertImportValidationFails(String label, File file) {
        try {
            ChiyoDatabaseBackupController.validateSqliteDatabaseFile(file);
            fail("Expected import validation to reject " + label);
        } catch (Exception expected) {
            // Expected fail-closed rejection (IOException or SQLiteException)
        }
    }

    private static String readInstrumentationAsset(String assetPath) throws IOException {
        Context testContext = InstrumentationRegistry.getInstrumentation().getContext();
        try (InputStream in = testContext.getAssets().open(assetPath);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }

    private static long insertSyntheticMessageRowRaw(
            SQLiteDatabase db,
            String table,
            long userId,
            long dialogId,
            int messageId,
            String text
    ) {
        ContentValues cv = new ContentValues();
        cv.put("userId", userId);
        cv.put("dialogId", dialogId);
        cv.put("groupedId", 0L);
        cv.put("peerId", dialogId);
        cv.put("fromId", userId);
        cv.put("topicId", 0L);
        cv.put("messageId", messageId);
        cv.put("date", 1700000000);
        cv.put("flags", 0);
        cv.put("editDate", 0);
        cv.put("views", 10);
        cv.put("forwards", 3);
        cv.put("fwdFlags", 0);
        cv.put("fwdFromId", 0L);
        cv.put("fwdDate", 0);
        cv.put("replyFlags", 0);
        cv.put("replyMessageId", 0);
        cv.put("replyPeerId", 0L);
        cv.put("replyTopId", 0);
        cv.put("replyForumTopic", 0);
        cv.put("replyQuote", 0);
        cv.put("entityCreateDate", 1700000100);
        cv.put("text", text);
        cv.put("documentType", 0);
        return db.insertOrThrow(table, null, cv);
    }
}
