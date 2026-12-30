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

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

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
            File dbPath = targetContext.getDatabasePath(name);
            File rollback = ChiyoDatabaseBackupController.rollbackFileFor(dbPath);
            if (rollback.exists()) {
                rollback.delete();
            }
            File marker = ChiyoDatabaseBackupController.swapMarkerFileFor(dbPath);
            if (marker.exists()) {
                marker.delete();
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

    @Test
    public void trueConcurrentWalWriteOverlapsProductionExportFileAndStream() throws Exception {
        String liveName = nextDbName("concurrent-wal-export");
        String stagingName = nextDbName("concurrent-wal-stage");
        File liveFile = targetContext.getDatabasePath(liveName);
        File stagingFile = targetContext.getDatabasePath(stagingName);

        ChiyoDatabaseManager manager = ChiyoDatabaseManager.createForTesting(
                () -> RoomDatabaseHandle.open(targetContext, liveName, false));
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            // Seed 10 WAL rows
            for (int i = 1; i <= 10; i++) {
                final int id = i;
                manager.write(s -> s.deletedMessageDao().insert(buildDeleted(ACCOUNT_A, DIALOG_ID, id, "PreExport-" + id)));
            }

            // 1) Pause inside exportToFile copy and fire a concurrent WAL insert on another thread:
            // writer MUST block on manager exclusive lock while export copies, snapshot MUST be
            // consistent (10 rows), and writer MUST commit immediately after export releases lock!
            CountDownLatch exportInCopy = new CountDownLatch(1);
            CountDownLatch allowExportFinish = new CountDownLatch(1);
            ChiyoDatabaseBackupController pausedExporter = new ChiyoDatabaseBackupController(
                    manager,
                    liveFile,
                    stagingFile,
                    stagingName,
                    ChiyoDatabaseBackupController::validateSqliteDatabaseFile,
                    name -> RoomDatabaseHandle.open(targetContext, name, false),
                    null,
                    new ChiyoDatabaseBackupController.FileOperations() {
                        @Override
                        public void atomicMove(File source, File target) throws IOException {
                            ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS.atomicMove(source, target);
                        }

                        @Override
                        public void deleteIfExists(File file) throws IOException {
                            ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS.deleteIfExists(file);
                        }

                        @Override
                        public void copyStreamToFile(InputStream source, File target) throws IOException {
                            exportInCopy.countDown();
                            try {
                                assertTrue(allowExportFinish.await(5, TimeUnit.SECONDS));
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                                throw new IOException("interrupted", e);
                            }
                            ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS.copyStreamToFile(source, target);
                        }

                        @Override
                        public void copyFileToStream(File source, OutputStream target) throws IOException {
                            ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS.copyFileToStream(source, target);
                        }
                    }
            );

            File exportedFile = nextTempFile("concurrent-snapshot.db");
            AtomicReference<Throwable> exportErr = new AtomicReference<>();
            CountDownLatch exportDone = new CountDownLatch(1);
            pool.execute(() -> {
                try {
                    pausedExporter.exportToFile(exportedFile);
                } catch (Throwable t) {
                    exportErr.set(t);
                } finally {
                    exportDone.countDown();
                }
            });
            assertTrue("Export must enter copy phase", exportInCopy.await(5, TimeUnit.SECONDS));

            CountDownLatch concurrentWriteDone = new CountDownLatch(1);
            AtomicReference<Throwable> writeErr = new AtomicReference<>();
            pool.execute(() -> {
                try {
                    manager.write(s -> s.deletedMessageDao().insert(buildDeleted(ACCOUNT_A, DIALOG_ID, 11, "PostExport-11")));
                } catch (Throwable t) {
                    writeErr.set(t);
                } finally {
                    concurrentWriteDone.countDown();
                }
            });

            // Concurrent write MUST block while export holds exclusive lock!
            assertFalse("Concurrent write must wait for exclusive export lock",
                    concurrentWriteDone.await(200, TimeUnit.MILLISECONDS));

            allowExportFinish.countDown();
            assertTrue(exportDone.await(10, TimeUnit.SECONDS));
            assertTrue(concurrentWriteDone.await(10, TimeUnit.SECONDS));
            assertEquals(null, exportErr.get());
            assertEquals(null, writeErr.get());

            // Verify exported snapshot opens cleanly in Room with exact 10 pre-export rows!
            ChiyoDatabaseBackupController.validateSqliteDatabaseFile(exportedFile);
            String verifyName = nextDbName("concurrent-verify");
            File verifyFile = targetContext.getDatabasePath(verifyName);
            verifyFile.getParentFile().mkdirs();
            Files.copy(exportedFile.toPath(), verifyFile.toPath());
            RoomDatabaseHandle verifyHandle = RoomDatabaseHandle.open(targetContext, verifyName, false);
            try {
                assertEquals(10, verifyHandle.deletedMessageDao().countAll(ACCOUNT_A));
                assertEquals("PreExport-10",
                        verifyHandle.deletedMessageDao().getMessage(ACCOUNT_A, DIALOG_ID, 10).message.text);
            } finally {
                verifyHandle.close();
            }

            // Live DB now has all 11 rows
            assertEquals(11, manager.read(s -> s.deletedMessageDao().countAll(ACCOUNT_A)).intValue());

            // 2) Mid-stream exportToStream IOException leaves live DB completely open & writable!
            ChiyoDatabaseBackupController normalExporter = new ChiyoDatabaseBackupController(
                    manager, liveFile, stagingFile, stagingName,
                    ChiyoDatabaseBackupController::validateSqliteDatabaseFile,
                    name -> RoomDatabaseHandle.open(targetContext, name, false),
                    null,
                    ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS
            );
            OutputStream failingStream = new OutputStream() {
                private int written = 0;

                @Override
                public void write(int b) throws IOException {
                    if (++written > 128) {
                        throw new IOException("simulated mid-stream write failure");
                    }
                }
            };
            try {
                normalExporter.exportToStream(failingStream);
                fail("Expected mid-stream IOException");
            } catch (IOException expected) {
                assertTrue(expected.getMessage().contains("simulated mid-stream write failure"));
            }
            manager.write(s -> s.deletedMessageDao().insert(buildDeleted(ACCOUNT_A, DIALOG_ID, 12, "AfterStreamFailure-12")));
            assertEquals(12, manager.read(s -> s.deletedMessageDao().countAll(ACCOUNT_A)).intValue());

            // 3) Blocking exportToStream with concurrent WAL write: writer MUST block until stream
            // finishes, streamed snapshot MUST contain exact 12 pre-export rows, and 13th row commits after!
            CountDownLatch streamEntered = new CountDownLatch(1);
            CountDownLatch allowStreamFinish = new CountDownLatch(1);
            ByteArrayOutputStream validOut = new ByteArrayOutputStream();
            OutputStream gatedOut = new OutputStream() {
                private boolean gated = false;

                @Override
                public void write(int b) throws IOException {
                    waitOnce();
                    validOut.write(b);
                }

                @Override
                public void write(byte[] b, int off, int len) throws IOException {
                    waitOnce();
                    validOut.write(b, off, len);
                }

                private void waitOnce() throws IOException {
                    if (!gated) {
                        gated = true;
                        streamEntered.countDown();
                        try {
                            assertTrue(allowStreamFinish.await(5, TimeUnit.SECONDS));
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new IOException("interrupted", e);
                        }
                    }
                }
            };
            AtomicReference<Throwable> streamExportErr = new AtomicReference<>();
            CountDownLatch streamExportDone = new CountDownLatch(1);
            pool.execute(() -> {
                try {
                    normalExporter.exportToStream(gatedOut);
                } catch (Throwable t) {
                    streamExportErr.set(t);
                } finally {
                    streamExportDone.countDown();
                }
            });
            assertTrue("Streaming export must begin writing", streamEntered.await(5, TimeUnit.SECONDS));

            CountDownLatch streamConcurrentWriteDone = new CountDownLatch(1);
            AtomicReference<Throwable> streamWriteErr = new AtomicReference<>();
            pool.execute(() -> {
                try {
                    manager.write(s -> s.deletedMessageDao().insert(buildDeleted(ACCOUNT_A, DIALOG_ID, 13, "PostStreamExport-13")));
                } catch (Throwable t) {
                    streamWriteErr.set(t);
                } finally {
                    streamConcurrentWriteDone.countDown();
                }
            });
            assertFalse("Concurrent WAL write must block while exportToStream holds exclusive lock",
                    streamConcurrentWriteDone.await(200, TimeUnit.MILLISECONDS));

            allowStreamFinish.countDown();
            assertTrue(streamExportDone.await(10, TimeUnit.SECONDS));
            assertTrue(streamConcurrentWriteDone.await(10, TimeUnit.SECONDS));
            assertEquals(null, streamExportErr.get());
            assertEquals(null, streamWriteErr.get());

            File streamDump = nextTempFile("stream-export-12.db");
            Files.write(streamDump.toPath(), validOut.toByteArray());
            ChiyoDatabaseBackupController.validateSqliteDatabaseFile(streamDump);
            String streamVerifyName = nextDbName("stream-concurrent-verify");
            File streamVerifyFile = targetContext.getDatabasePath(streamVerifyName);
            streamVerifyFile.getParentFile().mkdirs();
            Files.copy(streamDump.toPath(), streamVerifyFile.toPath());
            RoomDatabaseHandle streamVerifyHandle = RoomDatabaseHandle.open(targetContext, streamVerifyName, false);
            try {
                assertEquals(12, streamVerifyHandle.deletedMessageDao().countAll(ACCOUNT_A));
                assertEquals("AfterStreamFailure-12",
                        streamVerifyHandle.deletedMessageDao().getMessage(ACCOUNT_A, DIALOG_ID, 12).message.text);
            } finally {
                streamVerifyHandle.close();
            }
            assertEquals(13, manager.read(s -> s.deletedMessageDao().countAll(ACCOUNT_A)).intValue());
        } finally {
            pool.shutdownNow();
            manager.close();
        }
    }

    @Test
    public void corruptAndIncompleteDatabasesFailThroughFullFileAndStreamImportPipelines() throws Exception {
        String liveName = nextDbName("bad-import-live");
        String stagingName = nextDbName("bad-import-stage");
        File liveFile = targetContext.getDatabasePath(liveName);
        File stagingFile = targetContext.getDatabasePath(stagingName);

        ChiyoDatabaseManager manager = ChiyoDatabaseManager.createForTesting(
                () -> RoomDatabaseHandle.open(targetContext, liveName, false));
        try {
            manager.write(s -> s.deletedMessageDao().insert(buildDeleted(ACCOUNT_A, DIALOG_ID, 1, "BaselineMustSurvive")));

            ChiyoDatabaseBackupController controller = new ChiyoDatabaseBackupController(
                    manager, liveFile, stagingFile, stagingName,
                    ChiyoDatabaseBackupController::validateSqliteDatabaseFile,
                    name -> RoomDatabaseHandle.open(targetContext, name, false),
                    null,
                    ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS
            );

            // Build valid snapshot first so we can derive a truncated copy
            File validSnapshot = nextTempFile("valid-for-trunc.db");
            controller.exportToFile(validSnapshot);
            byte[] validBytes = Files.readAllBytes(validSnapshot.toPath());

            File truncated = nextTempFile("truncated.db");
            try (FileOutputStream out = new FileOutputStream(truncated)) {
                out.write(validBytes, 0, Math.min(128, validBytes.length));
            }
            File garbage = writeFile(targetContext.getCacheDir(), "garbage-" + UUID.randomUUID() + ".db", "NOT-A-SQLITE-FILE");
            createdFiles.add(garbage);

            File v20 = nextTempFile("v20.db");
            try (SQLiteDatabase raw = SQLiteDatabase.openOrCreateDatabase(v20, null)) {
                raw.execSQL("CREATE TABLE dummy (id INTEGER PRIMARY KEY)");
                raw.setVersion(20);
            }
            File v28 = nextTempFile("v28.db");
            try (SQLiteDatabase raw = SQLiteDatabase.openOrCreateDatabase(v28, null)) {
                raw.execSQL("CREATE TABLE dummy (id INTEGER PRIMARY KEY)");
                raw.setVersion(28);
            }
            // Valid SQLite v27 file missing ChiyoGram's 5 business tables -> MUST fail in Stage 3 BEFORE swap!
            File incompleteV27 = nextTempFile("incomplete-v27.db");
            try (SQLiteDatabase raw = SQLiteDatabase.openOrCreateDatabase(incompleteV27, null)) {
                raw.execSQL("CREATE TABLE dummy_only (id INTEGER PRIMARY KEY)");
                raw.setVersion(ChiyoDatabase.VERSION);
            }

            File[] badCandidates = new File[]{truncated, garbage, v20, v28, incompleteV27};
            int writeSeq = 2;
            for (File bad : badCandidates) {
                try {
                    controller.importFromFile(bad);
                    fail("importFromFile must reject " + bad.getName());
                } catch (IOException | RuntimeException expected) {
                    // Expected fail-closed rejection
                }
                try (FileInputStream in = new FileInputStream(bad)) {
                    controller.importFromStream(in);
                    fail("importFromStream must reject " + bad.getName());
                } catch (IOException | RuntimeException expected) {
                    // Expected fail-closed rejection
                }

                // Live DB MUST remain untouched, open, writable, and clean of staging/rollback/marker leftovers
                assertTrue("Manager must stay open after rejecting " + bad.getName(), manager.isOpen());
                assertEquals("BaselineMustSurvive",
                        manager.read(s -> s.deletedMessageDao().getMessage(ACCOUNT_A, DIALOG_ID, 1)).message.text);
                final int nextId = writeSeq++;
                manager.write(s -> s.deletedMessageDao().insert(buildDeleted(ACCOUNT_A, DIALOG_ID, nextId, "Write-" + nextId)));
                assertFalse("Staging must be cleaned up after rejecting " + bad.getName(), stagingFile.exists());
                assertFalse("Rollback must not linger after rejecting " + bad.getName(),
                        ChiyoDatabaseBackupController.rollbackFileFor(liveFile).exists());
                assertFalse("Swap marker must not linger after rejecting " + bad.getName(),
                        ChiyoDatabaseBackupController.swapMarkerFileFor(liveFile).exists());
            }
            assertEquals(1 + badCandidates.length, manager.read(s -> s.deletedMessageDao().countAll(ACCOUNT_A)).intValue());
        } finally {
            manager.close();
        }
    }

    @Test
    public void migratedV21WithLegacyDefaultsReopensCleanlyUnderStrictNoMainThreadQueries() throws Exception {
        String dbName = nextDbName("v21-reopen-strict");
        SupportSQLiteDatabase v21 = migrationHelper.createDatabase(dbName, 21);
        ContentValues dm = new ContentValues();
        dm.put("userId", ACCOUNT_A);
        dm.put("dialogId", DIALOG_ID);
        dm.put("groupedId", 0L);
        dm.put("peerId", DIALOG_ID);
        dm.put("fromId", ACCOUNT_A);
        dm.put("topicId", 0L);
        dm.put("messageId", 501);
        dm.put("date", 1700000000);
        dm.put("flags", 0);
        dm.put("editDate", 0);
        dm.put("views", 3);
        dm.put("fwdFlags", 0);
        dm.put("fwdFromId", 0L);
        dm.put("fwdDate", 0);
        dm.put("replyFlags", 0);
        dm.put("replyMessageId", 0);
        dm.put("replyPeerId", 0L);
        dm.put("replyTopId", 0);
        dm.put("replyForumTopic", 0);
        dm.put("entityCreateDate", 1700000100);
        dm.put("text", "Legacy v21 row before double reopen");
        dm.put("documentType", 0);
        long fakeId = v21.insert("DeletedMessage", SQLiteDatabase.CONFLICT_ABORT, dm);

        ContentValues em = new ContentValues();
        em.put("userId", ACCOUNT_A);
        em.put("dialogId", DIALOG_ID);
        em.put("groupedId", 0L);
        em.put("peerId", DIALOG_ID);
        em.put("fromId", ACCOUNT_A);
        em.put("topicId", 0L);
        em.put("messageId", 502);
        em.put("date", 1700000010);
        em.put("flags", 0);
        em.put("editDate", 1700000020);
        em.put("views", 1);
        em.put("fwdFlags", 0);
        em.put("fwdFromId", 0L);
        em.put("fwdDate", 0);
        em.put("replyFlags", 0);
        em.put("replyMessageId", 0);
        em.put("replyPeerId", 0L);
        em.put("replyTopId", 0);
        em.put("replyForumTopic", 0);
        em.put("entityCreateDate", 1700000110);
        em.put("text", "Legacy v21 edit row");
        em.put("documentType", 0);
        v21.insert("EditedMessage", SQLiteDatabase.CONFLICT_ABORT, em);

        ContentValues rv = new ContentValues();
        rv.put("deletedMessageId", fakeId);
        rv.put("emoticon", "\uD83D\uDD25");
        rv.put("documentId", 0L);
        rv.put("isCustom", 0);
        rv.put("count", 4);
        rv.put("selfSelected", 0);
        v21.insert("DeletedMessageReaction", SQLiteDatabase.CONFLICT_ABORT, rv);
        v21.close();

        // First open under strict production mode (allowMainThreadQueries = false): runs v21 -> v27 migrations!
        RoomDatabaseHandle firstOpen = RoomDatabaseHandle.open(targetContext, dbName, false);
        try {
            DeletedMessageFull row = firstOpen.deletedMessageDao().getMessage(ACCOUNT_A, DIALOG_ID, 501);
            assertNotNull(row);
            assertEquals("Legacy v21 row before double reopen", row.message.text);
            assertFalse(row.message.replyQuote);
            assertEquals(0, row.message.forwards);
            assertEquals(1, row.reactions.size());
            assertTrue(firstOpen.editedMessageDao().hasAnyRevisions(ACCOUNT_A, DIALOG_ID, 502));
            firstOpen.checkpointFull();
        } finally {
            firstOpen.close();
        }

        // Second cold reopen under strict production mode (no migration runs, opens upgraded v27 directly!)
        RoomDatabaseHandle secondOpen = RoomDatabaseHandle.open(targetContext, dbName, false);
        try {
            ChiyoDatabaseBackupController.defaultVerifyHandle(secondOpen);
            DeletedMessageFull row = secondOpen.deletedMessageDao().getMessage(ACCOUNT_A, DIALOG_ID, 501);
            assertNotNull(row);
            assertEquals("Legacy v21 row before double reopen", row.message.text);
            secondOpen.deletedMessageDao().insert(buildDeleted(ACCOUNT_B, DIALOG_ID, 503, "Second-open write"));
            assertEquals(1, secondOpen.deletedMessageDao().countAll(ACCOUNT_B));
        } finally {
            secondOpen.close();
        }
    }

    @Test
    public void androidStartupRecoveryRestoresRealRoomDatabaseFromCrashWindow() throws Exception {
        String liveName = nextDbName("android-crash-recovery");
        String stagingName = nextDbName("android-crash-stage");
        File liveFile = targetContext.getDatabasePath(liveName);
        File stagingFile = targetContext.getDatabasePath(stagingName);
        File rollbackFile = ChiyoDatabaseBackupController.rollbackFileFor(liveFile);
        File markerFile = ChiyoDatabaseBackupController.swapMarkerFileFor(liveFile);

        // Seed real Room DB, checkpoint, close, and simulate hard crash at MOVED_LIVE_TO_ROLLBACK!
        RoomDatabaseHandle initial = RoomDatabaseHandle.open(targetContext, liveName, false);
        try {
            initial.deletedMessageDao().insert(buildDeleted(ACCOUNT_A, DIALOG_ID, 777, "SurvivedCrashWindow"));
            initial.checkpointFull();
        } finally {
            initial.close();
        }
        ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS.atomicMove(liveFile, rollbackFile);
        ChiyoDatabaseBackupController.writeSwapMarker(
                markerFile, ChiyoDatabaseBackupController.SwapPhase.MOVED_LIVE_TO_ROLLBACK, true,
                ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS);
        writeFile(stagingFile.getParentFile(), stagingFile.getName(), "LEFTOVER-STAGING");

        assertFalse("Simulated crash leaves live missing before startup", liveFile.exists());
        assertTrue("Rollback file holds original DB", rollbackFile.isFile());

        // Start a fresh ChiyoDatabaseManager wired with exact production pre-open recovery hook!
        ChiyoDatabaseManager recoveredManager = ChiyoDatabaseManager.createForTesting(
                () -> RoomDatabaseHandle.open(targetContext, liveName, false),
                () -> ChiyoDatabaseBackupController.recoverPendingSwap(
                        liveFile, stagingFile, ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS));
        try {
            assertTrue(recoveredManager.isOpen());
            assertTrue(liveFile.isFile());
            assertFalse(rollbackFile.exists());
            assertFalse(markerFile.exists());
            assertFalse(stagingFile.exists());

            DeletedMessageFull recovered = recoveredManager.read(
                    s -> s.deletedMessageDao().getMessage(ACCOUNT_A, DIALOG_ID, 777));
            assertNotNull("Original Room record MUST be recovered on startup", recovered);
            assertEquals("SurvivedCrashWindow", recovered.message.text);

            recoveredManager.write(s -> s.deletedMessageDao().insert(buildDeleted(ACCOUNT_A, DIALOG_ID, 778, "PostRecoveryWrite")));
            assertEquals(2, recoveredManager.read(s -> s.deletedMessageDao().countAll(ACCOUNT_A)).intValue());
        } finally {
            recoveredManager.close();
        }
    }

    @Test
    public void androidSecondaryFaultRecoveryRemainsIdempotentAcrossCommittedAndRestoredWindows() throws Exception {
        // Part A: Real Room COMMITTED import where deleting .rollback fails once ->
        // COMMITTED marker stays intact, next startup cleans .rollback & marker and opens imported DB!
        String srcName = nextDbName("android-sec-src");
        File srcFile = targetContext.getDatabasePath(srcName);
        RoomDatabaseHandle srcHandle = RoomDatabaseHandle.open(targetContext, srcName, false);
        try {
            srcHandle.deletedMessageDao().insert(buildDeleted(ACCOUNT_A, DIALOG_ID, 901, "ImportedRealRoomRow"));
            srcHandle.checkpointFull();
        } finally {
            srcHandle.close();
        }
        File importSource = nextTempFile("android-sec-import.db");
        Files.copy(srcFile.toPath(), importSource.toPath());

        String liveNameA = nextDbName("android-sec-commit-live");
        String stageNameA = nextDbName("android-sec-commit-stage");
        File liveFileA = targetContext.getDatabasePath(liveNameA);
        File stageFileA = targetContext.getDatabasePath(stageNameA);
        File rollbackFileA = ChiyoDatabaseBackupController.rollbackFileFor(liveFileA);
        File markerFileA = ChiyoDatabaseBackupController.swapMarkerFileFor(liveFileA);

        ChiyoDatabaseManager mgrA = ChiyoDatabaseManager.createForTesting(
                () -> RoomDatabaseHandle.open(targetContext, liveNameA, false));
        java.util.concurrent.atomic.AtomicBoolean injectedRollbackFail = new java.util.concurrent.atomic.AtomicBoolean(false);
        ChiyoDatabaseBackupController.FileOperations failRollbackOnceOps = new ChiyoDatabaseBackupController.FileOperations() {
            @Override
            public void atomicMove(File source, File target) throws IOException {
                ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS.atomicMove(source, target);
            }

            @Override
            public void deleteIfExists(File file) throws IOException {
                if (rollbackFileA.equals(file) && file.exists() && injectedRollbackFail.compareAndSet(false, true)) {
                    throw new IOException("simulated Android rollback delete failure");
                }
                ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS.deleteIfExists(file);
            }

            @Override
            public void copyStreamToFile(InputStream source, File target) throws IOException {
                ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS.copyStreamToFile(source, target);
            }

            @Override
            public void copyFileToStream(File source, OutputStream target) throws IOException {
                ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS.copyFileToStream(source, target);
            }
        };
        try {
            mgrA.write(s -> s.deletedMessageDao().insert(buildDeleted(ACCOUNT_A, DIALOG_ID, 900, "PreImportRow")));
            ChiyoDatabaseBackupController controllerA = new ChiyoDatabaseBackupController(
                    mgrA, liveFileA, stageFileA, stageNameA,
                    ChiyoDatabaseBackupController::validateSqliteDatabaseFile,
                    name -> RoomDatabaseHandle.open(targetContext, name, false),
                    null,
                    failRollbackOnceOps
            );
            controllerA.importFromFile(importSource);
            assertTrue(injectedRollbackFail.get());
            assertTrue("Rollback must still exist after injected failure", rollbackFileA.isFile());
            assertTrue("COMMITTED marker must remain until rollback is deleted", markerFileA.isFile());
        } finally {
            mgrA.close();
        }

        ChiyoDatabaseManager restartedA = ChiyoDatabaseManager.createForTesting(
                () -> RoomDatabaseHandle.open(targetContext, liveNameA, false),
                () -> ChiyoDatabaseBackupController.recoverPendingSwap(
                        liveFileA, stageFileA, ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS));
        try {
            assertTrue(restartedA.isOpen());
            assertFalse(rollbackFileA.exists());
            assertFalse(markerFileA.exists());
            DeletedMessageFull row = restartedA.read(
                    s -> s.deletedMessageDao().getMessage(ACCOUNT_A, DIALOG_ID, 901));
            assertNotNull(row);
            assertEquals("ImportedRealRoomRow", row.message.text);
        } finally {
            restartedA.close();
        }

        // Part B: Real Room MOVED_LIVE_TO_ROLLBACK recovery where deleting marker fails once ->
        // RESTORED marker allows second startup to finish cleanup and open intact original Room DB!
        String liveNameB = nextDbName("android-sec-restore-live");
        String stageNameB = nextDbName("android-sec-restore-stage");
        File liveFileB = targetContext.getDatabasePath(liveNameB);
        File stageFileB = targetContext.getDatabasePath(stageNameB);
        File rollbackFileB = ChiyoDatabaseBackupController.rollbackFileFor(liveFileB);
        File markerFileB = ChiyoDatabaseBackupController.swapMarkerFileFor(liveFileB);

        RoomDatabaseHandle origHandle = RoomDatabaseHandle.open(targetContext, liveNameB, false);
        try {
            origHandle.deletedMessageDao().insert(buildDeleted(ACCOUNT_A, DIALOG_ID, 950, "OriginalSurvivedDoubleFault"));
            origHandle.checkpointFull();
        } finally {
            origHandle.close();
        }
        ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS.atomicMove(liveFileB, rollbackFileB);
        ChiyoDatabaseBackupController.writeSwapMarker(
                markerFileB, ChiyoDatabaseBackupController.SwapPhase.MOVED_LIVE_TO_ROLLBACK, true,
                ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS);
        writeFile(stageFileB.getParentFile(), stageFileB.getName(), "LEFTOVER-STAGE");

        java.util.concurrent.atomic.AtomicBoolean injectedMarkerFail = new java.util.concurrent.atomic.AtomicBoolean(false);
        ChiyoDatabaseBackupController.FileOperations failMarkerOnceOps = new ChiyoDatabaseBackupController.FileOperations() {
            @Override
            public void atomicMove(File source, File target) throws IOException {
                ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS.atomicMove(source, target);
            }

            @Override
            public void deleteIfExists(File file) throws IOException {
                if (markerFileB.equals(file) && file.exists() && injectedMarkerFail.compareAndSet(false, true)) {
                    throw new IOException("simulated Android marker delete failure");
                }
                ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS.deleteIfExists(file);
            }

            @Override
            public void copyStreamToFile(InputStream source, File target) throws IOException {
                ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS.copyStreamToFile(source, target);
            }

            @Override
            public void copyFileToStream(File source, OutputStream target) throws IOException {
                ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS.copyFileToStream(source, target);
            }
        };

        try {
            ChiyoDatabaseBackupController.recoverPendingSwap(liveFileB, stageFileB, failMarkerOnceOps);
            fail("Expected simulated marker delete failure");
        } catch (IOException expected) {
            assertEquals("simulated Android marker delete failure", expected.getMessage());
        }
        assertTrue(injectedMarkerFail.get());
        assertTrue(liveFileB.isFile());
        assertFalse(rollbackFileB.exists());
        assertTrue(markerFileB.isFile());

        ChiyoDatabaseManager restartedB = ChiyoDatabaseManager.createForTesting(
                () -> RoomDatabaseHandle.open(targetContext, liveNameB, false),
                () -> ChiyoDatabaseBackupController.recoverPendingSwap(
                        liveFileB, stageFileB, ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS));
        try {
            assertTrue(restartedB.isOpen());
            assertFalse(markerFileB.exists());
            assertFalse(rollbackFileB.exists());
            DeletedMessageFull row = restartedB.read(
                    s -> s.deletedMessageDao().getMessage(ACCOUNT_A, DIALOG_ID, 950));
            assertNotNull(row);
            assertEquals("OriginalSurvivedDoubleFault", row.message.text);
            restartedB.write(s -> s.deletedMessageDao().insert(buildDeleted(ACCOUNT_A, DIALOG_ID, 951, "WritableAfterDoubleFault")));
            assertEquals(2, restartedB.read(s -> s.deletedMessageDao().countAll(ACCOUNT_A)).intValue());
        } finally {
            restartedB.close();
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
