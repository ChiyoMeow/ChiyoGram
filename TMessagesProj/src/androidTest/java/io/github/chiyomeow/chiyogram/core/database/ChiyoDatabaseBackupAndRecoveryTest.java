package io.github.chiyomeow.chiyogram.core.database;

import android.content.ContentValues;
import android.content.Context;
import android.database.sqlite.SQLiteDatabase;

import androidx.room.testing.MigrationTestHelper;
import androidx.sqlite.db.SupportSQLiteDatabase;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import io.github.chiyomeow.chiyogram.features.history.MessageHistoryController;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import io.github.chiyomeow.chiyogram.core.database.entities.DeletedMessage;
import io.github.chiyomeow.chiyogram.core.database.entities.DeletedMessageFull;
import io.github.chiyomeow.chiyogram.core.database.entities.DeletedMessageReaction;
import io.github.chiyomeow.chiyogram.core.database.entities.EditedMessage;
import io.github.chiyomeow.chiyogram.core.database.entities.LastSeenEntity;
import io.github.chiyomeow.chiyogram.core.database.entities.ReadReceiptEntity;
import io.github.chiyomeow.chiyogram.features.history.MessageHistoryRepository;
import io.github.chiyomeow.chiyogram.features.privacy.lastseen.LastSeenRepository;
import io.github.chiyomeow.chiyogram.features.privacy.readreceipts.ReadReceiptRepository;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Step 6A.4 real Android Room instrumentation tests covering unified export, staged v21 -> v27
 * import without app restart, post-swap reopen failure rollback recovery, and per-account clean
 * isolation on synthetic isolated databases.
 */
@RunWith(AndroidJUnit4.class)
public class ChiyoDatabaseBackupAndRecoveryTest {

    private static final long ACCOUNT_A = 81001L;
    private static final long ACCOUNT_B = 82002L;
    private static final long DIALOG_ID = -10044556677L;

    @Rule
    public final MigrationTestHelper migrationHelper = new MigrationTestHelper(
            InstrumentationRegistry.getInstrumentation(),
            ChiyoDatabase.class
    );

    private Context targetContext;
    private final List<String> createdDbNames = new ArrayList<>();
    private final List<File> createdFiles = new ArrayList<>();

    @Before
    public void setUp() {
        targetContext = InstrumentationRegistry.getInstrumentation().getTargetContext();
    }

    @After
    public void tearDown() {
        for (String name : createdDbNames) {
            targetContext.deleteDatabase(name);
            File rollback = new File(targetContext.getDatabasePath(name).getAbsolutePath() + ".rollback");
            if (rollback.exists()) {
                rollback.delete();
            }
        }
        createdDbNames.clear();
        for (File f : createdFiles) {
            deleteRecursively(f);
        }
        createdFiles.clear();
    }

    private String nextDbName(String tag) {
        String name = "phase6a4-" + tag + "-" + UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        createdDbNames.add(name);
        targetContext.deleteDatabase(name);
        return name;
    }

    private File nextTempFile(String name) {
        File f = new File(targetContext.getCacheDir(),
                "phase6a4-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8) + "-" + name);
        createdFiles.add(f);
        return f;
    }

    private ChiyoDatabaseManager openManagedDb(String dbName) {
        return ChiyoDatabaseManager.createForTesting(() -> RoomDatabaseHandle.open(targetContext, dbName, true));
    }

    @Test
    public void unifiedExportAndStagedV21ImportUpgradesAndSwitchesLiveManagerWithoutRestart() throws Exception {
        String liveName = nextDbName("live-v27");
        String stagingName = nextDbName("staging");
        String legacyV21Name = nextDbName("backup-v21");

        // 1) Create a synthetic historical v21 backup DB
        SupportSQLiteDatabase v21 = migrationHelper.createDatabase(legacyV21Name, 21);
        ContentValues cv = new ContentValues();
        cv.put("userId", ACCOUNT_A);
        cv.put("dialogId", DIALOG_ID);
        cv.put("groupedId", 0L);
        cv.put("peerId", DIALOG_ID);
        cv.put("fromId", ACCOUNT_A);
        cv.put("topicId", 0L);
        cv.put("messageId", 301);
        cv.put("date", 1700000000);
        cv.put("flags", 0);
        cv.put("editDate", 0);
        cv.put("views", 1);
        cv.put("fwdFlags", 0);
        cv.put("fwdFromId", 0L);
        cv.put("fwdDate", 0);
        cv.put("replyFlags", 0);
        cv.put("replyMessageId", 0);
        cv.put("replyPeerId", 0L);
        cv.put("replyTopId", 0);
        cv.put("replyForumTopic", 0);
        cv.put("entityCreateDate", 1700000100);
        cv.put("text", "Historical v21 backup row");
        cv.put("documentType", 0);
        long fakeId = v21.insert("DeletedMessage", SQLiteDatabase.CONFLICT_ABORT, cv);
        ContentValues rv = new ContentValues();
        rv.put("deletedMessageId", fakeId);
        rv.put("emoticon", "\u2728");
        rv.put("documentId", 0L);
        rv.put("isCustom", 0);
        rv.put("count", 9);
        rv.put("selfSelected", 1);
        v21.insert("DeletedMessageReaction", SQLiteDatabase.CONFLICT_ABORT, rv);
        v21.close();
        File v21BackupFile = targetContext.getDatabasePath(legacyV21Name);

        // 2) Open live v27 DB managed by ChiyoDatabaseManager & seed a different row
        ChiyoDatabaseManager manager = openManagedDb(liveName);
        try {
            long gen1 = manager.getGeneration();
            List<ChiyoDatabaseManager.LifecycleEvent> events = new CopyOnWriteArrayList<>();
            manager.addLifecycleListener((e, prev, next) -> events.add(e));

            manager.write(session -> {
                DeletedMessage dm = buildDeleted(ACCOUNT_A, DIALOG_ID, 1, "Before import");
                session.deletedMessageDao().insert(dm);
            });

            ChiyoDatabaseBackupController backupController = new ChiyoDatabaseBackupController(
                    manager,
                    targetContext.getDatabasePath(liveName),
                    targetContext.getDatabasePath(stagingName),
                    stagingName,
                    ChiyoDatabaseBackupController::validateSqliteDatabaseFile,
                    name -> RoomDatabaseHandle.open(targetContext, name, true),
                    null,
                    ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS
            );

            // Export live DB first and verify file snapshot is valid SQLite v27
            File exportedBefore = nextTempFile("exported-before.db");
            backupController.exportToFile(exportedBefore);
            ChiyoDatabaseBackupController.validateSqliteDatabaseFile(exportedBefore);

            // Import historical v21 backup via unified stream path -> migrates v21 -> v27 & swaps live!
            long gen2;
            try (FileInputStream in = new FileInputStream(v21BackupFile)) {
                gen2 = backupController.importFromStream(in);
            }
            assertTrue("Import must advance DB generation", gen2 > gen1);
            assertTrue(events.contains(ChiyoDatabaseManager.LifecycleEvent.REPLACED));

            // Immediately read migrated v21 row + reaction & perform fresh v27 write WITHOUT app restart!
            DeletedMessageFull migrated = manager.read(
                    session -> session.deletedMessageDao().getMessage(ACCOUNT_A, DIALOG_ID, 301));
            assertNotNull(migrated);
            assertEquals("Historical v21 backup row", migrated.message.text);
            assertEquals(1, migrated.reactions.size());
            assertEquals(9, migrated.reactions.get(0).count);

            manager.write(session -> session.deletedMessageDao().insert(buildDeleted(ACCOUNT_B, DIALOG_ID, 302, "Post-import write")));
            assertEquals(1, manager.read(s -> s.deletedMessageDao().countAll(ACCOUNT_B)).intValue());
        } finally {
            manager.close();
        }
    }

    @Test
    public void postSwapReopenFailureRollsBackRealAndroidSqliteDatabaseLosslessly() throws Exception {
        String liveName = nextDbName("live-rollback");
        String stagingName = nextDbName("staging-rollback");
        String candidateName = nextDbName("candidate-src");

        // Build valid candidate DB with different data
        ChiyoDatabaseManager candidateMgr = openManagedDb(candidateName);
        File candidateExport = nextTempFile("candidate.db");
        try {
            candidateMgr.write(s -> s.deletedMessageDao().insert(buildDeleted(ACCOUNT_A, DIALOG_ID, 999, "Candidate row")));
            ChiyoDatabaseBackupController candidateExporter = new ChiyoDatabaseBackupController(
                    candidateMgr,
                    targetContext.getDatabasePath(candidateName),
                    targetContext.getDatabasePath(stagingName),
                    stagingName,
                    ChiyoDatabaseBackupController::validateSqliteDatabaseFile,
                    name -> RoomDatabaseHandle.open(targetContext, name, true),
                    null,
                    ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS
            );
            candidateExporter.exportToFile(candidateExport);
        } finally {
            candidateMgr.close();
        }

        // Open live DB with baseline data, then inject a post-swap reopen failure
        ChiyoDatabaseManager liveManager = openManagedDb(liveName);
        try {
            liveManager.write(s -> {
                s.deletedMessageDao().insert(buildDeleted(ACCOUNT_A, DIALOG_ID, 10, "Original A survives"));
                s.deletedMessageDao().insert(buildDeleted(ACCOUNT_B, DIALOG_ID, 10, "Original B survives"));
            });

            ChiyoDatabaseBackupController failingController = new ChiyoDatabaseBackupController(
                    liveManager,
                    targetContext.getDatabasePath(liveName),
                    targetContext.getDatabasePath(stagingName),
                    stagingName,
                    ChiyoDatabaseBackupController::validateSqliteDatabaseFile,
                    name -> RoomDatabaseHandle.open(targetContext, name, true),
                    reopenedHandle -> {
                        throw new IOException("injected post-swap reopen failure");
                    },
                    ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS
            );

            try {
                failingController.importFromFile(candidateExport);
                fail("Expected injected reopen failure");
            } catch (IOException expected) {
                assertTrue(expected.getMessage().contains("injected post-swap reopen failure"));
            }

            // Live DB MUST be open, rolled back to original data, and still writable!
            assertTrue(liveManager.isOpen());
            assertEquals("Original A survives",
                    liveManager.read(s -> s.deletedMessageDao().getMessage(ACCOUNT_A, DIALOG_ID, 10)).message.text);
            assertEquals("Original B survives",
                    liveManager.read(s -> s.deletedMessageDao().getMessage(ACCOUNT_B, DIALOG_ID, 10)).message.text);
            liveManager.write(s -> s.deletedMessageDao().insert(buildDeleted(ACCOUNT_A, DIALOG_ID, 11, "Writable after rollback")));
            assertEquals(2, liveManager.read(s -> s.deletedMessageDao().countAll(ACCOUNT_A)).intValue());
        } finally {
            liveManager.close();
        }
    }

    @Test
    public void cleanAccountOnRealRoomIsolatesOtherAccountReactionsReadReceiptsAndSharedAttachments() throws Exception {
        String dbName = nextDbName("clean-acct");
        File ownedDir = new File(targetContext.getCacheDir(),
                "phase6a4-att-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8));
        assertTrue(ownedDir.mkdirs());
        createdFiles.add(ownedDir);

        File exclA = writeFile(ownedDir, "a_excl.jpg", "a");
        File exclAThumb = writeFile(ownedDir, "a_thumb.jpg", "at");
        File sharedAB = writeFile(ownedDir, "ab_shared.jpg", "ab");

        ChiyoDatabaseManager manager = openManagedDb(dbName);
        try {
            manager.runInTransaction(session -> {
                DeletedMessage dmA = buildDeleted(ACCOUNT_A, DIALOG_ID, 1, "A deleted");
                dmA.mediaPath = exclA.getAbsolutePath();
                dmA.hqThumbPath = exclAThumb.getAbsolutePath();
                DeletedMessageReaction rA = new DeletedMessageReaction();
                rA.emoticon = "\uD83D\uDC4D";
                rA.count = 2;
                session.deletedMessageDao().insertWithReactions(dmA, Collections.singletonList(rA));

                DeletedMessage dmAShared = buildDeleted(ACCOUNT_A, DIALOG_ID, 2, "A shared");
                dmAShared.mediaPath = sharedAB.getAbsolutePath();
                session.deletedMessageDao().insert(dmAShared);

                EditedMessage emA = new EditedMessage();
                emA.userId = ACCOUNT_A;
                emA.dialogId = DIALOG_ID;
                emA.messageId = 1;
                emA.entityCreateDate = 1700000200;
                emA.text = "A edit";
                session.editedMessageDao().insert(emA);

                ReadReceiptEntity rrA = new ReadReceiptEntity();
                rrA.userId = ACCOUNT_A;
                rrA.dialogId = 777L;
                rrA.minMessageId = 1;
                rrA.maxMessageId = 10;
                rrA.readDate = 1700000300;
                session.readReceiptDao().upsert(rrA);

                DeletedMessage dmB = buildDeleted(ACCOUNT_B, DIALOG_ID, 1, "B deleted");
                dmB.mediaPath = sharedAB.getAbsolutePath();
                DeletedMessageReaction rB = new DeletedMessageReaction();
                rB.emoticon = "\u2764\uFE0F";
                rB.count = 3;
                session.deletedMessageDao().insertWithReactions(dmB, Collections.singletonList(rB));

                ReadReceiptEntity rrB = new ReadReceiptEntity();
                rrB.userId = ACCOUNT_B;
                rrB.dialogId = 777L;
                rrB.minMessageId = 1;
                rrB.maxMessageId = 10;
                rrB.readDate = 1700000400;
                session.readReceiptDao().upsert(rrB);

                LastSeenEntity ls = new LastSeenEntity();
                ls.userId = 999888L;
                ls.lastSeen = 1700000500;
                session.lastSeenDao().upsertAll(Collections.singletonList(ls));
            });

            MessageHistoryController controller = MessageHistoryController.createForTesting(manager, () -> ownedDir, Runnable::run);
            assertTrue(controller.cleanAccount(ACCOUNT_A));

            assertEquals(0, manager.read(s -> s.deletedMessageDao().countAll(ACCOUNT_A)).intValue());
            assertFalse(manager.read(s -> s.editedMessageDao().hasAnyRevisions(ACCOUNT_A, DIALOG_ID, 1)));
            assertEquals(0, manager.read(s -> s.readReceiptDao().countAll(ACCOUNT_A)).intValue());
            assertEquals(0, manager.read(s -> s.deletedMessageDao().countOrphanedReactions()).intValue());

            // Account B & shared LastSeenEntity remain intact!
            assertEquals(1, manager.read(s -> s.deletedMessageDao().countAll(ACCOUNT_B)).intValue());
            assertEquals(1, manager.read(s -> s.deletedMessageDao().countAllReactions()).intValue());
            assertEquals(1, manager.read(s -> s.readReceiptDao().countAll(ACCOUNT_B)).intValue());
            assertEquals(1, manager.read(s -> s.lastSeenDao().countAll()).intValue());

            assertFalse(exclA.exists());
            assertFalse(exclAThumb.exists());
            assertTrue("Shared attachment still referenced by Account B must survive", sharedAB.exists());
        } finally {
            manager.close();
        }
    }

    @Test
    public void repositoriesServeMainThreadWithoutAllowMainThreadQueriesEnabled() throws Exception {
        String dbName = nextDbName("no-main-thread-queries");
        ChiyoDatabaseManager strictManager = ChiyoDatabaseManager.createForTesting(
                () -> RoomDatabaseHandle.open(targetContext, dbName, false));
        ExecutorService bg = Executors.newSingleThreadExecutor();
        try {
            // Seed data on background thread (strict Room rejects main-thread queries!)
            bg.submit(() -> strictManager.runInTransaction(session -> {
                EditedMessage em = new EditedMessage();
                em.userId = ACCOUNT_A;
                em.dialogId = DIALOG_ID;
                em.messageId = 77;
                em.entityCreateDate = 1700000100;
                em.text = "strict-edit";
                session.editedMessageDao().insert(em);

                ReadReceiptEntity rr = new ReadReceiptEntity();
                rr.userId = ACCOUNT_A;
                rr.dialogId = 555L;
                rr.minMessageId = 1;
                rr.maxMessageId = 100;
                rr.readDate = 1700009999;
                session.readReceiptDao().upsert(rr);

                LastSeenEntity ls = new LastSeenEntity();
                ls.userId = 555L;
                ls.lastSeen = (int) (System.currentTimeMillis() / 1000L) - 120;
                session.lastSeenDao().upsertAll(Collections.singletonList(ls));
            })).get(5, TimeUnit.SECONDS);

            MessageHistoryRepository historyRepo = new MessageHistoryRepository(strictManager, bg::execute);
            ReadReceiptRepository receiptRepo = new ReadReceiptRepository(strictManager, bg::execute, () -> true);
            LastSeenRepository lastSeenRepo = new LastSeenRepository(
                    strictManager, bg::execute, (r, d) -> bg.execute(r), () -> true, System::currentTimeMillis);

            // Calling main-thread lookup APIs directly on the REAL Android UI thread must NEVER throw!
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                assertFalse(historyRepo.hasAnyRevisionsCached(ACCOUNT_A, DIALOG_ID, 77));
                assertEquals(0, receiptRepo.getCachedReadDate(ACCOUNT_A, 555L, 50));
                assertEquals(0, lastSeenRepo.getLastSeen(555L));
                lastSeenRepo.preload();
            });

            // Wait for background prefetches to drain
            bg.submit(() -> {}).get(5, TimeUnit.SECONDS);

            // Now main-thread lookups hit warm in-memory caches cleanly with ZERO Room queries!
            AtomicInteger asyncReadDate = new AtomicInteger(0);
            CountDownLatch asyncDone = new CountDownLatch(1);
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                assertTrue(historyRepo.hasAnyRevisionsCached(ACCOUNT_A, DIALOG_ID, 77));
                assertEquals(1700009999, receiptRepo.getCachedReadDate(ACCOUNT_A, 555L, 50));
                assertTrue(lastSeenRepo.getLastSeen(555L) > 0);
                receiptRepo.getReadDateAsync(ACCOUNT_A, 555L, 50, d -> {
                    asyncReadDate.set(d);
                    asyncDone.countDown();
                });
            });
            assertTrue(asyncDone.await(5, TimeUnit.SECONDS));
            assertEquals(1700009999, asyncReadDate.get());
        } finally {
            bg.shutdownNow();
            strictManager.close();
        }
    }

    private static DeletedMessage buildDeleted(long userId, long dialogId, int msgId, String text) {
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

    private static File writeFile(File dir, String name, String content) throws IOException {
        File file = new File(dir, name);
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
        }
        return file;
    }

    private static void deleteRecursively(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursively(child);
                }
            }
        }
        file.delete();
    }
}
