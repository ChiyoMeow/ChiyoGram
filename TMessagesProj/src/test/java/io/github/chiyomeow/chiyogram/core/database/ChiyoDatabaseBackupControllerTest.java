package io.github.chiyomeow.chiyogram.core.database;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import io.github.chiyomeow.chiyogram.core.config.ConfigStore;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.features.history.HistoryConfig;
import io.github.chiyomeow.chiyogram.features.history.MessageHistoryController;
import io.github.chiyomeow.chiyogram.settings.backup.SettingsResetController;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import io.github.chiyomeow.chiyogram.core.database.dao.DeletedMessageDao;
import io.github.chiyomeow.chiyogram.core.database.dao.EditedMessageDao;
import io.github.chiyomeow.chiyogram.core.database.dao.LastSeenDao;
import io.github.chiyomeow.chiyogram.core.database.dao.ReadReceiptDao;
import io.github.chiyomeow.chiyogram.core.database.entities.DeletedMessage;
import io.github.chiyomeow.chiyogram.core.database.entities.DeletedMessageFull;
import io.github.chiyomeow.chiyogram.core.database.entities.DeletedMessageReaction;
import io.github.chiyomeow.chiyogram.core.database.entities.EditedMessage;
import io.github.chiyomeow.chiyogram.core.database.entities.ReadReceiptEntity;
import io.github.chiyomeow.chiyogram.utils.FileUtils;

/**
 * Step 6A.4 fault-injection and isolation tests for {@link ChiyoDatabaseBackupController} and
 * per-account vs all-accounts database cleanup.
 */
public class ChiyoDatabaseBackupControllerTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void exportToFileAndStreamCheckpointAtomicallyAndCleanTempOnFailure() throws Exception {
        File dbDir = tempFolder.newFolder("db-export");
        File liveDb = new File(dbDir, "ayu-data");
        File stagingDb = new File(dbDir, "ayu-data-import");
        byte[] livePayload = "LIVE-V27-BYTES".getBytes(StandardCharsets.UTF_8);
        Files.write(liveDb.toPath(), livePayload);

        AtomicInteger checkpoints = new AtomicInteger(0);
        ChiyoDatabaseManager manager = ChiyoDatabaseManager.createForTesting(() -> new FileBackedHandle(liveDb, checkpoints, false));

        ChiyoDatabaseBackupController controller = new ChiyoDatabaseBackupController(
                manager,
                liveDb,
                stagingDb,
                "ayu-data-import",
                f -> {
                },
                name -> new FileBackedHandle(stagingDb, new AtomicInteger(), false),
                null,
                ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS
        );

        // 1) File export
        File exportTarget = new File(tempFolder.newFolder("out"), "ayu-data.db");
        controller.exportToFile(exportTarget);
        assertEquals(1, checkpoints.get());
        assertArrayEquals(livePayload, Files.readAllBytes(exportTarget.toPath()));

        // 2) Stream export
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        controller.exportToStream(baos);
        assertEquals(2, checkpoints.get());
        assertArrayEquals(livePayload, baos.toByteArray());

        // 3) Copy failure (e.g. ENOSPC) during file export leaves existing export file intact with no .tmp leftover
        ChiyoDatabaseBackupController failingExportController = new ChiyoDatabaseBackupController(
                manager,
                liveDb,
                stagingDb,
                "ayu-data-import",
                f -> {
                },
                name -> new FileBackedHandle(stagingDb, new AtomicInteger(), false),
                null,
                new DelegatingFileOps() {
                    @Override
                    public void copyStreamToFile(InputStream source, File target) throws IOException {
                        Files.write(target.toPath(), "PARTIAL".getBytes(StandardCharsets.UTF_8));
                        throw new IOException("ENOSPC: no space left on device");
                    }
                }
        );
        try {
            failingExportController.exportToFile(exportTarget);
            fail("Expected ENOSPC");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("ENOSPC"));
        }
        assertArrayEquals("Existing export target must remain intact on failed export",
                livePayload, Files.readAllBytes(exportTarget.toPath()));
        File[] leftovers = exportTarget.getParentFile().listFiles((d, n) -> n.contains(".tmp."));
        assertEquals(0, leftovers == null ? 0 : leftovers.length);
    }

    @Test
    public void importFailsClosedOnCheckpointBusyOrDiskFullLeavingLiveDatabaseOpenAndUntouched() throws Exception {
        File dbDir = tempFolder.newFolder("db-busy-enospc");
        File liveDb = new File(dbDir, "ayu-data");
        File stagingDb = new File(dbDir, "ayu-data-import");
        byte[] originalBytes = "ORIGINAL-LIVE-DB".getBytes(StandardCharsets.UTF_8);
        byte[] incomingBytes = "INCOMING-VALID-DB".getBytes(StandardCharsets.UTF_8);
        Files.write(liveDb.toPath(), originalBytes);

        AtomicBoolean failLiveCheckpoint = new AtomicBoolean(true);
        ChiyoDatabaseManager manager = ChiyoDatabaseManager.createForTesting(
                () -> new FileBackedHandle(liveDb, new AtomicInteger(), failLiveCheckpoint.get()));
        long initialGen = manager.getGeneration();

        // 1) Live WAL checkpoint busy -> aborts before closing live DB!
        ChiyoDatabaseBackupController busyController = new ChiyoDatabaseBackupController(
                manager,
                liveDb,
                stagingDb,
                "ayu-data-import",
                f -> {
                },
                name -> new FileBackedHandle(stagingDb, new AtomicInteger(), false),
                null,
                ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS
        );
        try {
            busyController.importFromStream(new ByteArrayInputStream(incomingBytes));
            fail("Expected busy checkpoint failure");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("busy"));
        }
        assertTrue(manager.isOpen());
        assertEquals("Generation must not change when checkpoint fails before close",
                initialGen, manager.getGeneration());
        assertArrayEquals(originalBytes, Files.readAllBytes(liveDb.toPath()));
        assertFalse("Staging file must be cleaned up", stagingDb.exists());

        // 2) Disk full during staging copy -> live DB stays open & untouched!
        failLiveCheckpoint.set(false);
        ChiyoDatabaseBackupController enospcController = new ChiyoDatabaseBackupController(
                manager,
                liveDb,
                stagingDb,
                "ayu-data-import",
                f -> fail("validator must not run after staging copy failure"),
                name -> {
                    fail("staging handle must not open after staging copy failure");
                    return null;
                },
                null,
                new DelegatingFileOps() {
                    @Override
                    public void copyStreamToFile(InputStream source, File target) throws IOException {
                        Files.write(target.toPath(), "TRUNC".getBytes(StandardCharsets.UTF_8));
                        throw new IOException("ENOSPC during staging");
                    }
                }
        );
        try {
            enospcController.importFromStream(new ByteArrayInputStream(incomingBytes));
            fail("Expected ENOSPC");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("ENOSPC"));
        }
        assertTrue(manager.isOpen());
        assertEquals(initialGen, manager.getGeneration());
        assertArrayEquals(originalBytes, Files.readAllBytes(liveDb.toPath()));
        assertFalse(stagingDb.exists());
    }

    @Test
    public void importRollsBackOriginalDatabaseBytesWhenSwapOrPostSwapReopenFails() throws Exception {
        File dbDir = tempFolder.newFolder("db-rollback");
        File liveDb = new File(dbDir, "ayu-data");
        File stagingDb = new File(dbDir, "ayu-data-import");
        byte[] originalBytes = "ORIGINAL-DATA-MUST-SURVIVE".getBytes(StandardCharsets.UTF_8);
        byte[] incomingBytes = "CANDIDATE-NEW-DATA".getBytes(StandardCharsets.UTF_8);
        Files.write(liveDb.toPath(), originalBytes);

        ChiyoDatabaseManager manager = ChiyoDatabaseManager.createForTesting(
                () -> new FileBackedHandle(liveDb, new AtomicInteger(), false));

        // 1) Failure moving stagingDb -> liveDb AFTER liveDb was moved to .rollback
        ChiyoDatabaseBackupController renameFailController = new ChiyoDatabaseBackupController(
                manager,
                liveDb,
                stagingDb,
                "ayu-data-import",
                f -> {
                },
                name -> new FileBackedHandle(stagingDb, new AtomicInteger(), false),
                null,
                new DelegatingFileOps() {
                    @Override
                    public void atomicMove(File source, File target) throws IOException {
                        if (source.equals(stagingDb) && target.equals(liveDb)) {
                            throw new IOException("simulated atomic rename failure");
                        }
                        super.atomicMove(source, target);
                    }
                }
        );
        try {
            renameFailController.importFromStream(new ByteArrayInputStream(incomingBytes));
            fail("Expected rename failure");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("simulated atomic rename failure"));
        }
        assertTrue("Manager must be open after rollback", manager.isOpen());
        assertArrayEquals("Original DB bytes MUST be restored after rename failure",
                originalBytes, Files.readAllBytes(liveDb.toPath()));
        assertFalse(stagingDb.exists());

        // 2) Failure during post-swap reopen verification AFTER swap completed
        ChiyoDatabaseBackupController reopenFailController = new ChiyoDatabaseBackupController(
                manager,
                liveDb,
                stagingDb,
                "ayu-data-import",
                f -> {
                },
                name -> new FileBackedHandle(stagingDb, new AtomicInteger(), false),
                reopenedHandle -> {
                    throw new IOException("simulated post-swap reopen failure");
                },
                ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS
        );
        try {
            reopenFailController.importFromStream(new ByteArrayInputStream(incomingBytes));
            fail("Expected post-swap reopen failure");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("simulated post-swap reopen failure"));
        }
        assertTrue("Manager must recover and reopen original DB", manager.isOpen());
        assertArrayEquals("Original DB bytes MUST be restored after post-swap reopen failure",
                originalBytes, Files.readAllBytes(liveDb.toPath()));
        assertFalse(new File(liveDb.getAbsolutePath() + ".rollback").exists());
        assertFalse(stagingDb.exists());

        // 3) Successful import replaces liveDb cleanly, fires REPLACED event, and removes .rollback!
        List<ChiyoDatabaseManager.LifecycleEvent> events = new CopyOnWriteArrayList<>();
        manager.addLifecycleListener((event, prev, next) -> events.add(event));
        ChiyoDatabaseBackupController okController = new ChiyoDatabaseBackupController(
                manager,
                liveDb,
                stagingDb,
                "ayu-data-import",
                f -> {
                },
                name -> new FileBackedHandle(stagingDb, new AtomicInteger(), false),
                null,
                ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS
        );
        long prevGen = manager.getGeneration();
        long nextGen = okController.importFromStream(new ByteArrayInputStream(incomingBytes));
        assertTrue(nextGen > prevGen);
        assertArrayEquals(incomingBytes, Files.readAllBytes(liveDb.toPath()));
        assertTrue(events.contains(ChiyoDatabaseManager.LifecycleEvent.REPLACED));
        assertFalse(new File(liveDb.getAbsolutePath() + ".rollback").exists());
        assertFalse(stagingDb.exists());
    }

    @Test
    public void cleanAllDatabaseFilesWipesMainAndSidecarsAndCleanAccountIsolatesOtherAccounts() throws Exception {
        File dbDir = tempFolder.newFolder("db-clean");
        File liveDb = new File(dbDir, "ayu-data");
        File walFile = new File(dbDir, "ayu-data-wal");
        File shmFile = new File(dbDir, "ayu-data-shm");
        File stagingDb = new File(dbDir, "ayu-data-import");
        Files.write(liveDb.toPath(), "DB".getBytes(StandardCharsets.UTF_8));
        Files.write(walFile.toPath(), "WAL".getBytes(StandardCharsets.UTF_8));
        Files.write(shmFile.toPath(), "SHM".getBytes(StandardCharsets.UTF_8));

        ChiyoDatabaseManager cleanManager = ChiyoDatabaseManager.createForTesting(
                () -> new FileBackedHandle(liveDb, new AtomicInteger(), false));
        List<ChiyoDatabaseManager.LifecycleEvent> events = new CopyOnWriteArrayList<>();
        cleanManager.addLifecycleListener((e, p, n) -> events.add(e));
        ChiyoDatabaseBackupController backupController = new ChiyoDatabaseBackupController(
                cleanManager,
                liveDb,
                stagingDb,
                "ayu-data-import",
                f -> {
                },
                name -> new FileBackedHandle(stagingDb, new AtomicInteger(), false),
                null,
                ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS
        );
        assertEquals(8L, backupController.getDatabaseSizeBytes());
        backupController.cleanAllDatabaseFiles();
        assertFalse(liveDb.exists());
        assertFalse(walFile.exists());
        assertFalse(shmFile.exists());
        assertTrue(events.contains(ChiyoDatabaseManager.LifecycleEvent.CLEANED));

        // Now verify per-account cleanAccount(userId) isolates rows, reactions, read receipts & shared attachments!
        File ownedDir = tempFolder.newFolder("Saved Attachments CleanAccount");
        File exclA = new File(ownedDir, "excl_a.jpg");
        File exclAThumb = new File(ownedDir, "excl_a_thumb.jpg");
        File sharedAB = new File(ownedDir, "shared_ab.jpg");
        File exclB = new File(ownedDir, "excl_b.jpg");
        for (File f : Arrays.asList(exclA, exclAThumb, sharedAB, exclB)) {
            FileUtils.writeUtf8String("data", f);
        }

        SimpleDeletedDao deletedDao = new SimpleDeletedDao();
        SimpleEditedDao editedDao = new SimpleEditedDao();
        SimpleReadReceiptDao receiptDao = new SimpleReadReceiptDao();
        ChiyoDatabaseManager acctManager = ChiyoDatabaseManager.createForTesting(() -> new DatabaseHandle() {
            @Override public DeletedMessageDao deletedMessageDao() { return deletedDao; }
            @Override public EditedMessageDao editedMessageDao() { return editedDao; }
            @Override public LastSeenDao lastSeenDao() { return null; }
            @Override public ReadReceiptDao readReceiptDao() { return receiptDao; }
            @Override public void runInTransaction(Runnable body) { body.run(); }
            @Override public void checkpointFull() {}
            @Override public void ensureWritable() {}
            @Override public void close() {}
        });

        long acctA = 101L;
        long acctB = 202L;
        DeletedMessage dmA = new DeletedMessage();
        dmA.userId = acctA;
        dmA.dialogId = -1001L;
        dmA.messageId = 1;
        dmA.mediaPath = exclA.getAbsolutePath();
        dmA.hqThumbPath = exclAThumb.getAbsolutePath();
        DeletedMessageReaction rA = new DeletedMessageReaction();
        rA.emoticon = "\uD83D\uDC4D";
        deletedDao.insertWithReactions(dmA, Collections.singletonList(rA));

        DeletedMessage dmAShared = new DeletedMessage();
        dmAShared.userId = acctA;
        dmAShared.dialogId = -1001L;
        dmAShared.messageId = 2;
        dmAShared.mediaPath = sharedAB.getAbsolutePath();
        deletedDao.insert(dmAShared);

        EditedMessage emA = new EditedMessage();
        emA.fakeId = 1L;
        emA.userId = acctA;
        emA.dialogId = -1001L;
        emA.messageId = 1;
        editedDao.insert(emA);

        ReadReceiptEntity rrA = new ReadReceiptEntity();
        rrA.userId = acctA;
        rrA.dialogId = 55L;
        rrA.minMessageId = 1;
        rrA.maxMessageId = 5;
        rrA.readDate = 1700000100;
        receiptDao.upsert(rrA);

        DeletedMessage dmB = new DeletedMessage();
        dmB.userId = acctB;
        dmB.dialogId = -1001L;
        dmB.messageId = 1;
        dmB.mediaPath = sharedAB.getAbsolutePath();
        dmB.hqThumbPath = exclB.getAbsolutePath();
        DeletedMessageReaction rB = new DeletedMessageReaction();
        rB.emoticon = "\u2764\uFE0F";
        deletedDao.insertWithReactions(dmB, Collections.singletonList(rB));

        ReadReceiptEntity rrB = new ReadReceiptEntity();
        rrB.userId = acctB;
        rrB.dialogId = 55L;
        rrB.minMessageId = 1;
        rrB.maxMessageId = 5;
        rrB.readDate = 1700000200;
        receiptDao.upsert(rrB);

        MessageHistoryController msgController = MessageHistoryController.createForTesting(acctManager, () -> ownedDir, Runnable::run);
        assertTrue(msgController.cleanAccount(acctA));

        assertEquals(0, deletedDao.countAll(acctA));
        assertFalse(editedDao.hasAnyRevisions(acctA, -1001L, 1));
        assertEquals(0, receiptDao.countAll(acctA));
        assertEquals(0, deletedDao.countOrphanedReactions());

        // Account B rows, reactions, read receipts, and shared attachment remain 100% intact!
        assertEquals(1, deletedDao.countAll(acctB));
        assertEquals(1, deletedDao.countAllReactions());
        assertEquals(1, receiptDao.countAll(acctB));
        assertFalse(exclA.exists());
        assertFalse(exclAThumb.exists());
        assertTrue("Shared file still referenced by Account B must survive", sharedAB.exists());
        assertTrue("Account B exclusive thumbnail must survive", exclB.exists());
    }

    @Test
    public void failedFirstRenameLeavesExistingLiveDbUntouched() throws Exception {
        File dir = tempFolder.newFolder("first-move");
        File live = new File(dir, "ayu-data");
        File stage = new File(dir, "ayu-data-import");
        File rollback = new File(dir, "ayu-data.rollback");
        byte[] original = "ORIGINAL".getBytes(StandardCharsets.UTF_8);
        Files.write(live.toPath(), original);
        ChiyoDatabaseManager manager = ChiyoDatabaseManager.createForTesting(
                () -> new FileBackedHandle(live, new AtomicInteger(), false));
        long initialGen = manager.getGeneration();
        ChiyoDatabaseBackupController backup = new ChiyoDatabaseBackupController(
                manager, live, stage, stage.getName(),
                f -> {
                },
                n -> new FileBackedHandle(stage, new AtomicInteger(), false),
                null,
                new DelegatingFileOps() {
                    @Override
                    public void atomicMove(File source, File target) throws IOException {
                        if (live.equals(source)) {
                            throw new IOException("first move failed");
                        }
                        super.atomicMove(source, target);
                    }
                }
        );
        try {
            backup.importFromStream(new ByteArrayInputStream(new byte[]{1, 2, 3}));
            fail("Expected IOException");
        } catch (IOException expected) {
            assertEquals("first move failed", expected.getMessage());
        }
        assertTrue("live file must still exist", live.isFile());
        assertArrayEquals(original, Files.readAllBytes(live.toPath()));
        assertFalse("rollback file must not exist", rollback.exists());
        assertFalse("staging file must be cleaned up", stage.exists());
        assertTrue("manager must reopen original live DB", manager.isOpen());
        assertTrue("generation must advance after close/reopen", manager.getGeneration() > initialGen);
        // Confirm reopened manager remains writable
        manager.write(session -> {
        });
    }

    @Test
    public void rollbackMoveFailureAndRestoredReopenFailureFailClosedWithoutLosingOriginalCopy() throws Exception {
        // Case A: rollback move (rollback -> live) fails after second move failed ->
        // manager MUST stay CLOSED and rollback copy MUST stay intact on disk!
        File dirA = tempFolder.newFolder("rollback-move-fail");
        File liveA = new File(dirA, "ayu-data");
        File stageA = new File(dirA, "ayu-data-import");
        File rollbackA = new File(dirA, "ayu-data.rollback");
        byte[] originalA = "ORIGINAL-ROLLBACK-MUST-SURVIVE".getBytes(StandardCharsets.UTF_8);
        Files.write(liveA.toPath(), originalA);

        ChiyoDatabaseManager managerA = ChiyoDatabaseManager.createForTesting(
                () -> new FileBackedHandle(liveA, new AtomicInteger(), false));
        List<ChiyoDatabaseManager.LifecycleEvent> eventsA = new CopyOnWriteArrayList<>();
        managerA.addLifecycleListener((event, prev, next) -> eventsA.add(event));
        ChiyoDatabaseBackupController controllerA = new ChiyoDatabaseBackupController(
                managerA, liveA, stageA, stageA.getName(),
                f -> {
                },
                n -> new FileBackedHandle(stageA, new AtomicInteger(), false),
                null,
                new DelegatingFileOps() {
                    @Override
                    public void atomicMove(File source, File target) throws IOException {
                        if (stageA.equals(source) && liveA.equals(target)) {
                            throw new IOException("second move failed");
                        }
                        if (!stageA.equals(source) && liveA.equals(target)) {
                            throw new IOException("rollback restore move failed");
                        }
                        super.atomicMove(source, target);
                    }
                }
        );
        try {
            controllerA.importFromStream(new ByteArrayInputStream("NEW".getBytes(StandardCharsets.UTF_8)));
            fail("Expected IOException");
        } catch (IOException expected) {
            assertEquals("second move failed", expected.getMessage());
            assertTrue("Suppressed restore failure expected", expected.getSuppressed().length >= 1);
        }
        assertFalse("Manager must stay CLOSED when rollback restore fails", managerA.isOpen());
        assertTrue("LifecycleEvent.CLOSED must fire", eventsA.contains(ChiyoDatabaseManager.LifecycleEvent.CLOSED));
        assertTrue("Rollback copy MUST survive on disk", rollbackA.isFile());
        assertArrayEquals(originalA, Files.readAllBytes(rollbackA.toPath()));

        // Case B: rollback restores live file cleanly, but reopening restored handle fails ->
        // manager stays CLOSED while live file preserves intact original bytes!
        File dirB = tempFolder.newFolder("restored-reopen-fail");
        File liveB = new File(dirB, "ayu-data");
        File stageB = new File(dirB, "ayu-data-import");
        File rollbackB = new File(dirB, "ayu-data.rollback");
        byte[] originalB = "ORIGINAL-BEFORE-REOPEN-FAIL".getBytes(StandardCharsets.UTF_8);
        Files.write(liveB.toPath(), originalB);

        AtomicInteger openCount = new AtomicInteger(0);
        ChiyoDatabaseManager managerB = ChiyoDatabaseManager.createForTesting(() -> {
            int n = openCount.incrementAndGet();
            if (n >= 3) {
                throw new IllegalStateException("restored handle reopen failed");
            }
            return new FileBackedHandle(liveB, new AtomicInteger(), false);
        });
        ChiyoDatabaseBackupController controllerB = new ChiyoDatabaseBackupController(
                managerB, liveB, stageB, stageB.getName(),
                f -> {
                },
                n -> new FileBackedHandle(stageB, new AtomicInteger(), false),
                h -> {
                    throw new IOException("candidate verify failed");
                },
                ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS
        );
        try {
            controllerB.importFromStream(new ByteArrayInputStream("CANDIDATE".getBytes(StandardCharsets.UTF_8)));
            fail("Expected IOException");
        } catch (IOException expected) {
            assertEquals("candidate verify failed", expected.getMessage());
            assertTrue("Suppressed reopen failure expected", expected.getSuppressed().length >= 1);
        }
        assertFalse("Manager must stay CLOSED when restored handle cannot reopen", managerB.isOpen());
        assertTrue("Original live file must be restored intact on disk", liveB.isFile());
        assertArrayEquals(originalB, Files.readAllBytes(liveB.toPath()));
        assertFalse("Rollback file was moved back to live", rollbackB.exists());
    }

    @Test
    public void retryCannotOverwriteOnlyPreCrashBackupBeforeACandidateIsVerified() throws Exception {
        File dir = tempFolder.newFolder("restart-after-first-move");
        File live = new File(dir, "ayu-data");
        File stage = new File(dir, "ayu-data-import");
        File prior = new File(dir, "ayu-data.rollback");
        byte[] original = "ORIGINAL".getBytes(StandardCharsets.UTF_8);
        Files.write(prior.toPath(), original);
        ChiyoDatabaseManager manager = ChiyoDatabaseManager.createForTesting(
                () -> new FileBackedHandle(live, new AtomicInteger(), false));
        ChiyoDatabaseBackupController controller = new ChiyoDatabaseBackupController(
                manager, live, stage,
                stage.getName(), f -> {
                },
                n -> new FileBackedHandle(stage, new AtomicInteger(), false),
                h -> {
                    throw new IOException("verification failed");
                },
                ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS
        );
        try {
            controller.importFromStream(new ByteArrayInputStream(new byte[]{1, 2, 3}));
            fail("Expected IOException");
        } catch (IOException expected) {
            // Recovery restores prior backup to live, then candidate fails verification and rolls back.
        }
        assertTrue("No copy of original data survives", live.exists() || prior.exists());
        assertArrayEquals(original, Files.readAllBytes(live.exists() ? live.toPath() : prior.toPath()));
    }

    @Test
    public void startupCrashRecoveryHandlesAllFourSwapWindowsAndPreservesAmbiguousStates() throws Exception {
        byte[] original = "ORIGINAL-LIVE-DB".getBytes(StandardCharsets.UTF_8);
        byte[] candidate = "CANDIDATE-NEW-DB".getBytes(StandardCharsets.UTF_8);

        // Window 1: Crashed during PREPARING (live untouched, staging leftover) -> preserves live, cleans staging & marker
        File dir1 = tempFolder.newFolder("crash-w1-preparing");
        File live1 = new File(dir1, "ayu-data");
        File stage1 = new File(dir1, "ayu-data-import");
        File marker1 = ChiyoDatabaseBackupController.swapMarkerFileFor(live1);
        Files.write(live1.toPath(), original);
        Files.write(stage1.toPath(), candidate);
        ChiyoDatabaseBackupController.writeSwapMarker(
                marker1, ChiyoDatabaseBackupController.SwapPhase.PREPARING, true,
                ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS);
        ChiyoDatabaseManager mgr1 = ChiyoDatabaseManager.createForTesting(
                () -> new FileBackedHandle(live1, new AtomicInteger(), false),
                () -> ChiyoDatabaseBackupController.recoverPendingSwap(
                        live1, stage1, ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS));
        assertTrue(mgr1.isOpen());
        assertArrayEquals(original, Files.readAllBytes(live1.toPath()));
        assertFalse(stage1.exists());
        assertFalse(marker1.exists());

        // Window 2: Crashed at MOVED_LIVE_TO_ROLLBACK (rollback + staging exist, live missing) ->
        // startup recovery restores rollback -> live BEFORE Room opens!
        File dir2 = tempFolder.newFolder("crash-w2-moved-live");
        File live2 = new File(dir2, "ayu-data");
        File stage2 = new File(dir2, "ayu-data-import");
        File rollback2 = ChiyoDatabaseBackupController.rollbackFileFor(live2);
        File marker2 = ChiyoDatabaseBackupController.swapMarkerFileFor(live2);
        Files.write(rollback2.toPath(), original);
        Files.write(stage2.toPath(), candidate);
        ChiyoDatabaseBackupController.writeSwapMarker(
                marker2, ChiyoDatabaseBackupController.SwapPhase.MOVED_LIVE_TO_ROLLBACK, true,
                ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS);
        AtomicBoolean liveExistedWhenOpened = new AtomicBoolean(false);
        ChiyoDatabaseManager mgr2 = ChiyoDatabaseManager.createForTesting(
                () -> {
                    liveExistedWhenOpened.set(live2.isFile());
                    return new FileBackedHandle(live2, new AtomicInteger(), false);
                },
                () -> ChiyoDatabaseBackupController.recoverPendingSwap(
                        live2, stage2, ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS));
        assertTrue("Recovery MUST restore live before opening handle", liveExistedWhenOpened.get());
        assertTrue(mgr2.isOpen());
        assertArrayEquals(original, Files.readAllBytes(live2.toPath()));
        assertFalse(rollback2.exists());
        assertFalse(stage2.exists());
        assertFalse(marker2.exists());

        // Window 3: Crashed at MOVED_STAGING_TO_LIVE (candidate at live unverified, rollback exists) ->
        // startup recovery discards unverified candidate and restores original rollback!
        File dir3 = tempFolder.newFolder("crash-w3-unverified-live");
        File live3 = new File(dir3, "ayu-data");
        File stage3 = new File(dir3, "ayu-data-import");
        File rollback3 = ChiyoDatabaseBackupController.rollbackFileFor(live3);
        File marker3 = ChiyoDatabaseBackupController.swapMarkerFileFor(live3);
        Files.write(live3.toPath(), candidate);
        Files.write(rollback3.toPath(), original);
        ChiyoDatabaseBackupController.writeSwapMarker(
                marker3, ChiyoDatabaseBackupController.SwapPhase.MOVED_STAGING_TO_LIVE, true,
                ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS);
        ChiyoDatabaseBackupController.recoverPendingSwap(
                live3, stage3, ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS);
        assertArrayEquals("Unverified candidate MUST be rolled back to original",
                original, Files.readAllBytes(live3.toPath()));
        assertFalse(rollback3.exists());
        assertFalse(marker3.exists());

        // Window 4: Crashed at COMMITTED (candidate verified, rollback not yet deleted) ->
        // startup recovery keeps verified candidate and cleans rollback + marker!
        File dir4 = tempFolder.newFolder("crash-w4-committed");
        File live4 = new File(dir4, "ayu-data");
        File stage4 = new File(dir4, "ayu-data-import");
        File rollback4 = ChiyoDatabaseBackupController.rollbackFileFor(live4);
        File marker4 = ChiyoDatabaseBackupController.swapMarkerFileFor(live4);
        Files.write(live4.toPath(), candidate);
        Files.write(rollback4.toPath(), original);
        ChiyoDatabaseBackupController.writeSwapMarker(
                marker4, ChiyoDatabaseBackupController.SwapPhase.COMMITTED, true,
                ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS);
        ChiyoDatabaseBackupController.recoverPendingSwap(
                live4, stage4, ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS);
        assertArrayEquals("Committed candidate MUST be preserved",
                candidate, Files.readAllBytes(live4.toPath()));
        assertFalse(rollback4.exists());
        assertFalse(marker4.exists());

        // Window 5 (Ambiguous): BOTH live and rollback exist with NO marker ->
        // fail closed without deleting either file and refuse opening blank DB!
        File dir5 = tempFolder.newFolder("crash-w5-ambiguous");
        File live5 = new File(dir5, "ayu-data");
        File stage5 = new File(dir5, "ayu-data-import");
        File rollback5 = ChiyoDatabaseBackupController.rollbackFileFor(live5);
        Files.write(live5.toPath(), candidate);
        Files.write(rollback5.toPath(), original);
        try {
            ChiyoDatabaseManager.createForTesting(
                    () -> new FileBackedHandle(live5, new AtomicInteger(), false),
                    () -> ChiyoDatabaseBackupController.recoverPendingSwap(
                            live5, stage5, ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS));
            fail("Expected DatabaseUnavailableException on ambiguous state");
        } catch (DatabaseUnavailableException expected) {
            assertTrue(expected.getCause() instanceof IOException);
        }
        assertArrayEquals("Ambiguous live copy MUST be preserved", candidate, Files.readAllBytes(live5.toPath()));
        assertArrayEquals("Ambiguous rollback copy MUST be preserved", original, Files.readAllBytes(rollback5.toPath()));
    }

    @Test
    public void committedSwapMustRecoverIfRollbackCleanupFailsOnce() throws Exception {
        File dir = tempFolder.newFolder("commit-cleanup");
        File live = new File(dir, "ayu-data");
        File stage = new File(dir, "ayu-data-import");
        File rollback = ChiyoDatabaseBackupController.rollbackFileFor(live);
        File marker = ChiyoDatabaseBackupController.swapMarkerFileFor(live);
        Files.write(live.toPath(), new byte[]{1});
        ChiyoDatabaseManager manager = ChiyoDatabaseManager.createForTesting(
                () -> new FileBackedHandle(live, new AtomicInteger(), false));
        AtomicBoolean injected = new AtomicBoolean();
        DelegatingFileOps ops = new DelegatingFileOps() {
            @Override
            public void deleteIfExists(File file) throws IOException {
                if (rollback.equals(file) && file.exists() && injected.compareAndSet(false, true)) {
                    throw new IOException("temporary rollback cleanup failure");
                }
                super.deleteIfExists(file);
            }
        };
        ChiyoDatabaseBackupController backup = new ChiyoDatabaseBackupController(
                manager, live, stage, stage.getName(),
                f -> {
                },
                n -> new FileBackedHandle(stage, new AtomicInteger(), false),
                null,
                ops);
        backup.importFromStream(new ByteArrayInputStream(new byte[]{2}));
        assertTrue(injected.get());
        assertArrayEquals(new byte[]{2}, Files.readAllBytes(live.toPath()));
        assertTrue("COMMITTED marker must stay while rollback still exists", marker.isFile());
        assertTrue("Rollback still present after injected cleanup failure", rollback.isFile());
        manager.close();

        ChiyoDatabaseBackupController.recoverPendingSwap(live, stage, ops);
        assertArrayEquals(new byte[]{2}, Files.readAllBytes(live.toPath()));
        assertFalse(rollback.exists());
        assertFalse(marker.exists());
    }

    @Test
    public void committedSwapRepeatedCleanupFailuresAndSubsequentImportSucceedCleanly() throws Exception {
        File dir = tempFolder.newFolder("commit-cleanup-repeated");
        File live = new File(dir, "ayu-data");
        File stage = new File(dir, "ayu-data-import");
        File rollback = ChiyoDatabaseBackupController.rollbackFileFor(live);
        File marker = ChiyoDatabaseBackupController.swapMarkerFileFor(live);
        Files.write(live.toPath(), new byte[]{1});

        AtomicInteger rollbackDeleteFailuresRemaining = new AtomicInteger(2);
        AtomicBoolean failMarkerDeleteOnce = new AtomicBoolean(true);
        DelegatingFileOps ops = new DelegatingFileOps() {
            @Override
            public void deleteIfExists(File file) throws IOException {
                if (rollback.equals(file) && file.exists()
                        && rollbackDeleteFailuresRemaining.getAndDecrement() > 0) {
                    throw new IOException("repeated rollback cleanup failure");
                }
                if (marker.equals(file) && file.exists() && !rollback.exists()
                        && failMarkerDeleteOnce.compareAndSet(true, false)) {
                    throw new IOException("transient marker cleanup failure after rollback deleted");
                }
                super.deleteIfExists(file);
            }
        };

        ChiyoDatabaseManager manager = ChiyoDatabaseManager.createForTesting(
                () -> new FileBackedHandle(live, new AtomicInteger(), false));
        ChiyoDatabaseBackupController backup = new ChiyoDatabaseBackupController(
                manager, live, stage, stage.getName(),
                f -> {
                },
                n -> new FileBackedHandle(stage, new AtomicInteger(), false),
                null,
                ops);

        // First import commits {2}, fails 1st rollback delete -> keeps COMMITTED marker.
        backup.importFromStream(new ByteArrayInputStream(new byte[]{2}));
        assertArrayEquals(new byte[]{2}, Files.readAllBytes(live.toPath()));
        assertTrue(rollback.isFile());
        assertTrue(marker.isFile());

        // First recovery retry fails 2nd rollback delete -> STILL preserves live={2}, rollback, COMMITTED marker!
        try {
            ChiyoDatabaseBackupController.recoverPendingSwap(live, stage, ops);
            fail("Expected second rollback cleanup failure");
        } catch (IOException expected) {
            assertEquals("repeated rollback cleanup failure", expected.getMessage());
        }
        assertArrayEquals(new byte[]{2}, Files.readAllBytes(live.toPath()));
        assertTrue(rollback.isFile());
        assertTrue(marker.isFile());

        // Second recovery retry deletes rollback, then fails deleting COMMITTED marker!
        try {
            ChiyoDatabaseBackupController.recoverPendingSwap(live, stage, ops);
            fail("Expected transient marker cleanup failure");
        } catch (IOException expected) {
            assertEquals("transient marker cleanup failure after rollback deleted", expected.getMessage());
        }
        assertArrayEquals(new byte[]{2}, Files.readAllBytes(live.toPath()));
        assertFalse(rollback.exists());
        assertTrue(marker.isFile());

        // Next import automatically recovers lingering COMMITTED marker and commits {3}!
        backup.importFromStream(new ByteArrayInputStream(new byte[]{3}));
        assertArrayEquals(new byte[]{3}, Files.readAllBytes(live.toPath()));
        assertFalse(rollback.exists());
        assertFalse(marker.exists());
        assertTrue(manager.isOpen());
    }

    @Test
    public void recoveryRetryAfterOriginalWasRestoredButMarkerDeletionFailed() throws Exception {
        File dir = tempFolder.newFolder("restore-cleanup");
        File live = new File(dir, "ayu-data");
        File stage = new File(dir, "ayu-data-import");
        File marker = ChiyoDatabaseBackupController.swapMarkerFileFor(live);
        File rollback = ChiyoDatabaseBackupController.rollbackFileFor(live);
        Files.write(rollback.toPath(), new byte[]{1});
        Files.write(stage.toPath(), new byte[]{2});
        AtomicBoolean injected = new AtomicBoolean();
        DelegatingFileOps ops = new DelegatingFileOps() {
            @Override
            public void deleteIfExists(File file) throws IOException {
                if (marker.equals(file) && file.exists() && injected.compareAndSet(false, true)) {
                    throw new IOException("temporary swap marker cleanup failure");
                }
                super.deleteIfExists(file);
            }
        };
        ChiyoDatabaseBackupController.writeSwapMarker(marker,
                ChiyoDatabaseBackupController.SwapPhase.MOVED_LIVE_TO_ROLLBACK, true, ops);
        try {
            ChiyoDatabaseBackupController.recoverPendingSwap(live, stage, ops);
            fail("Expected marker deletion failure");
        } catch (IOException expected) {
            assertEquals("temporary swap marker cleanup failure", expected.getMessage());
        }
        assertTrue(injected.get());
        assertArrayEquals(new byte[]{1}, Files.readAllBytes(live.toPath()));
        ChiyoDatabaseBackupController.recoverPendingSwap(live, stage, ops);
        assertArrayEquals(new byte[]{1}, Files.readAllBytes(live.toPath()));
        assertFalse(marker.exists());
        assertFalse(rollback.exists());
    }

    @Test
    public void recoveryIsIdempotentAcrossSecondaryFaultsAtEveryStepAndStillRejectsUnverifiedLiveWithoutRollback() throws Exception {
        byte[] original = "ORIGINAL-BYTES".getBytes(StandardCharsets.UTF_8);
        byte[] candidate = "CANDIDATE-BYTES".getBytes(StandardCharsets.UTF_8);

        // Fault point A: crash/failure right after copying rollback->live, BEFORE writing RESTORED marker
        // under MOVED_STAGING_TO_LIVE, MOVED_LIVE_TO_ROLLBACK, and PREPARING (!live && rollback).
        ChiyoDatabaseBackupController.SwapPhase[] phases = new ChiyoDatabaseBackupController.SwapPhase[]{
                ChiyoDatabaseBackupController.SwapPhase.MOVED_STAGING_TO_LIVE,
                ChiyoDatabaseBackupController.SwapPhase.MOVED_LIVE_TO_ROLLBACK,
                ChiyoDatabaseBackupController.SwapPhase.PREPARING
        };
        for (ChiyoDatabaseBackupController.SwapPhase phase : phases) {
            File dir = tempFolder.newFolder("idempotent-before-restored-" + phase.name());
            File live = new File(dir, "ayu-data");
            File stage = new File(dir, "ayu-data-import");
            File rollback = ChiyoDatabaseBackupController.rollbackFileFor(live);
            File marker = ChiyoDatabaseBackupController.swapMarkerFileFor(live);
            Files.write(rollback.toPath(), original);
            Files.write(stage.toPath(), candidate);
            if (phase == ChiyoDatabaseBackupController.SwapPhase.MOVED_STAGING_TO_LIVE) {
                Files.write(live.toPath(), candidate);
            }
            ChiyoDatabaseBackupController.writeSwapMarker(
                    marker, phase, true, ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS);

            AtomicBoolean liveMaterialized = new AtomicBoolean(false);
            AtomicBoolean injectedBeforeRestored = new AtomicBoolean(false);
            AtomicBoolean injectedRollbackDelete = new AtomicBoolean(false);
            AtomicBoolean injectedMarkerDelete = new AtomicBoolean(false);
            DelegatingFileOps ops = new DelegatingFileOps() {
                @Override
                public void atomicMove(File source, File target) throws IOException {
                    if (live.equals(target)) {
                        super.atomicMove(source, target);
                        liveMaterialized.set(true);
                        return;
                    }
                    if (marker.equals(target) && liveMaterialized.get()
                            && injectedBeforeRestored.compareAndSet(false, true)) {
                        throw new IOException("crash before RESTORED marker");
                    }
                    super.atomicMove(source, target);
                }

                @Override
                public void deleteIfExists(File file) throws IOException {
                    if (rollback.equals(file) && file.exists()
                            && injectedRollbackDelete.compareAndSet(false, true)) {
                        throw new IOException("crash before rollback delete");
                    }
                    if (marker.equals(file) && file.exists() && !rollback.exists()
                            && injectedMarkerDelete.compareAndSet(false, true)) {
                        throw new IOException("crash before marker delete");
                    }
                    super.deleteIfExists(file);
                }
            };

            // Attempt 1: stops AFTER copying rollback -> live, BEFORE persisting RESTORED marker.
            try {
                ChiyoDatabaseBackupController.recoverPendingSwap(live, stage, ops);
                fail("Expected crash before RESTORED marker for " + phase);
            } catch (IOException expected) {
                assertEquals("crash before RESTORED marker", expected.getMessage());
            }
            assertTrue("Rollback must still survive before RESTORED is persisted", rollback.isFile());

            // Attempt 2: writes RESTORED marker, stops at rollback deletion.
            try {
                ChiyoDatabaseBackupController.recoverPendingSwap(live, stage, ops);
                fail("Expected crash before rollback delete for " + phase);
            } catch (IOException expected) {
                assertEquals("crash before rollback delete", expected.getMessage());
            }
            assertArrayEquals(original, Files.readAllBytes(live.toPath()));
            assertTrue("RESTORED marker must remain while rollback exists", marker.isFile());

            // Attempt 3: deletes rollback, stops at marker deletion.
            try {
                ChiyoDatabaseBackupController.recoverPendingSwap(live, stage, ops);
                fail("Expected crash before marker delete for " + phase);
            } catch (IOException expected) {
                assertEquals("crash before marker delete", expected.getMessage());
            }
            assertArrayEquals(original, Files.readAllBytes(live.toPath()));
            assertFalse(rollback.exists());
            assertTrue(marker.isFile());

            // Attempt 4: cleans marker & completes cleanly; repeat call is also a safe no-op!
            ChiyoDatabaseBackupController.recoverPendingSwap(live, stage, ops);
            ChiyoDatabaseBackupController.recoverPendingSwap(live, stage, ops);
            assertArrayEquals(original, Files.readAllBytes(live.toPath()));
            assertFalse(rollback.exists());
            assertFalse(stage.exists());
            assertFalse(marker.exists());
        }

        // Fault point B: rollbackWhileClosed() restores original inside importFromStream(),
        // fails deleting marker -> manager stays closed, next startup recovers RESTORED cleanly!
        File dirRb = tempFolder.newFolder("rollback-while-closed-marker-fail");
        File liveRb = new File(dirRb, "ayu-data");
        File stageRb = new File(dirRb, "ayu-data-import");
        File markerRb = ChiyoDatabaseBackupController.swapMarkerFileFor(liveRb);
        Files.write(liveRb.toPath(), original);
        AtomicBoolean injectedRbMarkerFail = new AtomicBoolean(false);
        DelegatingFileOps rbOps = new DelegatingFileOps() {
            @Override
            public void deleteIfExists(File file) throws IOException {
                if (markerRb.equals(file) && file.exists()
                        && injectedRbMarkerFail.compareAndSet(false, true)) {
                    throw new IOException("rollback marker delete failed");
                }
                super.deleteIfExists(file);
            }
        };
        ChiyoDatabaseManager rbMgr = ChiyoDatabaseManager.createForTesting(
                () -> new FileBackedHandle(liveRb, new AtomicInteger(), false));
        ChiyoDatabaseBackupController rbBackup = new ChiyoDatabaseBackupController(
                rbMgr, liveRb, stageRb, stageRb.getName(),
                f -> {
                },
                n -> new FileBackedHandle(stageRb, new AtomicInteger(), false),
                h -> {
                    throw new IOException("candidate verify failed");
                },
                rbOps);
        try {
            rbBackup.importFromStream(new ByteArrayInputStream(candidate));
            fail("Expected import verification failure");
        } catch (IOException expected) {
            assertEquals("candidate verify failed", expected.getMessage());
        }
        assertFalse("Manager must stay closed when rollback cleanup failed", rbMgr.isOpen());
        assertTrue(injectedRbMarkerFail.get());
        assertTrue(markerRb.isFile());
        assertArrayEquals(original, Files.readAllBytes(liveRb.toPath()));
        // Next startup opens cleanly via pre-open recovery!
        ChiyoDatabaseManager reopened = ChiyoDatabaseManager.createForTesting(
                () -> new FileBackedHandle(liveRb, new AtomicInteger(), false),
                () -> ChiyoDatabaseBackupController.recoverPendingSwap(liveRb, stageRb, rbOps));
        assertTrue(reopened.isOpen());
        assertFalse(markerRb.exists());
        assertArrayEquals(original, Files.readAllBytes(liveRb.toPath()));

        // Security invariant: unverified candidate at live WITHOUT rollback under
        // MOVED_STAGING_TO_LIVE or MOVED_LIVE_TO_ROLLBACK MUST STILL FAIL CLOSED!
        for (ChiyoDatabaseBackupController.SwapPhase unverifiedPhase : new ChiyoDatabaseBackupController.SwapPhase[]{
                ChiyoDatabaseBackupController.SwapPhase.MOVED_STAGING_TO_LIVE,
                ChiyoDatabaseBackupController.SwapPhase.MOVED_LIVE_TO_ROLLBACK
        }) {
            File dirUnv = tempFolder.newFolder("unverified-no-rollback-" + unverifiedPhase.name());
            File liveUnv = new File(dirUnv, "ayu-data");
            File stageUnv = new File(dirUnv, "ayu-data-import");
            File markerUnv = ChiyoDatabaseBackupController.swapMarkerFileFor(liveUnv);
            Files.write(liveUnv.toPath(), candidate);
            ChiyoDatabaseBackupController.writeSwapMarker(
                    markerUnv, unverifiedPhase, true, ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS);
            try {
                ChiyoDatabaseBackupController.recoverPendingSwap(
                        liveUnv, stageUnv, ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS);
                fail("Must NOT blindly trust live without rollback in phase " + unverifiedPhase);
            } catch (IOException expected) {
                assertTrue(markerUnv.isFile());
                assertArrayEquals(candidate, Files.readAllBytes(liveUnv.toPath()));
            }
        }
    }

    @Test
    public void failedMoveMarkerThenInterruptedRestoreMustBeReplayable() throws Exception {
        File dir = tempFolder.newFolder("two-marker-failures");
        File live = new File(dir, "ayu-data");
        File stage = new File(dir, "ayu-data-import");
        File marker = ChiyoDatabaseBackupController.swapMarkerFileFor(live);
        File rollback = ChiyoDatabaseBackupController.rollbackFileFor(live);
        byte[] original = new byte[]{1};
        Files.write(live.toPath(), original);
        AtomicInteger injected = new AtomicInteger();
        DelegatingFileOps ops = new DelegatingFileOps() {
            @Override
            public void atomicMove(File src, File dst) throws IOException {
                if (marker.equals(dst) && rollback.exists() && injected.get() < 2) {
                    injected.incrementAndGet();
                    throw new IOException("marker write failed");
                }
                super.atomicMove(src, dst);
            }
        };
        ChiyoDatabaseManager manager = ChiyoDatabaseManager.createForTesting(
                () -> new FileBackedHandle(live, new AtomicInteger(), false),
                () -> ChiyoDatabaseBackupController.recoverPendingSwap(live, stage, ops));
        ChiyoDatabaseBackupController backup = new ChiyoDatabaseBackupController(
                manager, live, stage, stage.getName(),
                f -> {
                },
                n -> new FileBackedHandle(stage, new AtomicInteger(), false),
                null,
                ops);
        try {
            backup.importFromStream(new ByteArrayInputStream(new byte[]{2}));
            fail("import should fail");
        } catch (IOException expected) {
            assertEquals("marker write failed", expected.getMessage());
        }
        assertEquals(2, injected.get());
        manager.close();
        manager.open();
        assertArrayEquals(original, Files.readAllBytes(live.toPath()));
        assertFalse(marker.exists());
        assertFalse(rollback.exists());
    }

    @Test
    public void cleanAllPreservesAttachmentsWhenSidecarDeleteOrReopenFailsAndCleanAccountFailsClosed() throws Exception {
        // 1) Sidecar deletion failure during cleanAllDatabaseFiles -> cleanAll() returns false & preserves attachments!
        File dir1 = tempFolder.newFolder("clean-sidecar-fail");
        File live1 = new File(dir1, "ayu-data");
        File wal1 = new File(dir1, "ayu-data-wal");
        File stage1 = new File(dir1, "ayu-data-import");
        Files.write(live1.toPath(), "DB1".getBytes(StandardCharsets.UTF_8));
        Files.write(wal1.toPath(), "WAL1".getBytes(StandardCharsets.UTF_8));
        File attDir1 = tempFolder.newFolder("att-sidecar-fail");
        File attFile1 = new File(attDir1, "photo.jpg");
        FileUtils.writeUtf8String("KEEP-ME", attFile1);

        ChiyoDatabaseManager mgr1 = ChiyoDatabaseManager.createForTesting(
                () -> new FileBackedHandle(live1, new AtomicInteger(), false));
        ChiyoDatabaseBackupController backup1 = new ChiyoDatabaseBackupController(
                mgr1, live1, stage1, stage1.getName(),
                f -> {
                },
                n -> new FileBackedHandle(stage1, new AtomicInteger(), false),
                null,
                new DelegatingFileOps() {
                    @Override
                    public void deleteIfExists(File file) throws IOException {
                        if (wal1.equals(file)) {
                            throw new IOException("simulated wal delete failure");
                        }
                        super.deleteIfExists(file);
                    }
                }
        );
        MessageHistoryController history1 = MessageHistoryController.createForTesting(
                mgr1, () -> attDir1, Runnable::run,
                () -> {
                    try {
                        backup1.cleanAllDatabaseFiles();
                        return true;
                    } catch (IOException | RuntimeException e) {
                        return false;
                    }
                }
        );
        assertFalse("cleanAll must return false when sidecar deletion fails", history1.cleanAll());
        assertTrue("Attachments MUST remain intact when cleanAll fails", attFile1.isFile());

        // 2) Reopen failure after wiping DB files -> cleanAll() returns false & preserves attachments!
        File dir2 = tempFolder.newFolder("clean-reopen-fail");
        File live2 = new File(dir2, "ayu-data");
        File stage2 = new File(dir2, "ayu-data-import");
        Files.write(live2.toPath(), "DB2".getBytes(StandardCharsets.UTF_8));
        File attDir2 = tempFolder.newFolder("att-reopen-fail");
        File attFile2 = new File(attDir2, "keep2.jpg");
        FileUtils.writeUtf8String("KEEP-ME-2", attFile2);

        AtomicInteger openCounter = new AtomicInteger(0);
        ChiyoDatabaseManager mgr2 = ChiyoDatabaseManager.createForTesting(() -> {
            if (openCounter.incrementAndGet() >= 2) {
                throw new IllegalStateException("post-clean reopen failed");
            }
            return new FileBackedHandle(live2, new AtomicInteger(), false);
        });
        ChiyoDatabaseBackupController backup2 = new ChiyoDatabaseBackupController(
                mgr2, live2, stage2, stage2.getName(),
                f -> {
                },
                n -> new FileBackedHandle(stage2, new AtomicInteger(), false),
                null,
                ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS
        );
        MessageHistoryController history2 = MessageHistoryController.createForTesting(
                mgr2, () -> attDir2, Runnable::run,
                () -> {
                    try {
                        backup2.cleanAllDatabaseFiles();
                        return true;
                    } catch (IOException | RuntimeException e) {
                        return false;
                    }
                }
        );
        assertFalse("cleanAll must return false when post-clean reopen fails", history2.cleanAll());
        assertFalse("Manager must stay closed when reopen fails", mgr2.isOpen());
        assertTrue("Attachments MUST remain intact when reopen fails", attFile2.isFile());

        // 3) Successful cleanAll deletes attachments and returns true; closed manager cleanAccount returns false!
        File dir3 = tempFolder.newFolder("clean-ok");
        File live3 = new File(dir3, "ayu-data");
        File stage3 = new File(dir3, "ayu-data-import");
        Files.write(live3.toPath(), "DB3".getBytes(StandardCharsets.UTF_8));
        File attDir3 = tempFolder.newFolder("att-ok");
        File attFile3 = new File(attDir3, "delete3.jpg");
        FileUtils.writeUtf8String("DELETE-ME", attFile3);

        ChiyoDatabaseManager mgr3 = ChiyoDatabaseManager.createForTesting(
                () -> new FileBackedHandle(live3, new AtomicInteger(), false));
        ChiyoDatabaseBackupController backup3 = new ChiyoDatabaseBackupController(
                mgr3, live3, stage3, stage3.getName(),
                f -> {
                },
                n -> new FileBackedHandle(stage3, new AtomicInteger(), false),
                null,
                ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS
        );
        MessageHistoryController history3 = MessageHistoryController.createForTesting(
                mgr3, () -> attDir3, Runnable::run,
                () -> {
                    try {
                        backup3.cleanAllDatabaseFiles();
                        return true;
                    } catch (IOException | RuntimeException e) {
                        return false;
                    }
                }
        );
        assertTrue("cleanAll must return true after DB wipe and reopen succeed", history3.cleanAll());
        assertFalse("Attachment file must be deleted after confirmed cleanAll success", attFile3.exists());

        mgr3.close();
        AtomicBoolean listenerCalled = new AtomicBoolean(false);
        MessageHistoryController.setAccountCleanedListener(u -> listenerCalled.set(true));
        try {
            assertFalse("cleanAccount on closed manager must return false", history3.cleanAccount(101L));
            assertFalse("accountCleanedListener must NOT fire when cleanAccount fails", listenerCalled.get());
        } finally {
            MessageHistoryController.setAccountCleanedListener(null);
        }
    }

    @Test
    public void cleanAllDoesNotClaimSuccessIfAttachmentDirectoryCannotBeCleaned() throws Exception {
        File dir = tempFolder.newFolder("unreadable-attachments");
        File photo = new File(dir, "photo.jpg");
        Files.write(photo.toPath(), new byte[]{1});
        File inaccessible = new File(dir.getPath()) {
            @Override
            public File[] listFiles() {
                return null;
            }

            @Override
            public boolean delete() {
                return false;
            }
        };
        File live = tempFolder.newFile("ayu-data");
        ChiyoDatabaseManager manager = ChiyoDatabaseManager.createForTesting(
                () -> new FileBackedHandle(live, new AtomicInteger(), false));
        MessageHistoryController history = MessageHistoryController.createForTesting(
                manager, () -> inaccessible, Runnable::run, () -> true);
        boolean success = history.cleanAll();
        assertTrue(photo.isFile());
        assertFalse("Attachments remain but full cleanup reported success", success);
        assertEquals(MessageHistoryController.CleanAllResult.PARTIAL_ATTACHMENTS_REMAINING,
                history.cleanAllDetailed());
    }

    @Test
    public void cleanAllTreatsMissingAttachmentsDirAsSuccessAndRetryPreservesNewDataWhileRemovingLeftovers() throws Exception {
        // 1) Missing attachments dir -> SUCCESS
        File parent = tempFolder.newFolder("missing-att-parent");
        File missingDir = new File(parent, "never-created");
        assertFalse(missingDir.exists());
        File live1 = tempFolder.newFile("ayu-data-missing-dir");
        ChiyoDatabaseManager mgr1 = ChiyoDatabaseManager.createForTesting(
                () -> new FileBackedHandle(live1, new AtomicInteger(), false));
        MessageHistoryController missingHistory = MessageHistoryController.createForTesting(
                mgr1, () -> missingDir, Runnable::run, () -> true);
        assertEquals(MessageHistoryController.CleanAllResult.SUCCESS, missingHistory.cleanAllDetailed());
        assertTrue(missingHistory.cleanAll());

        // 2) Database failure -> DATABASE_FAILED without touching attachments
        File attFailDb = tempFolder.newFolder("att-db-failed");
        File keepOnDbFail = new File(attFailDb, "keep.jpg");
        Files.write(keepOnDbFail.toPath(), new byte[]{7});
        MessageHistoryController dbFailHistory = MessageHistoryController.createForTesting(
                mgr1, () -> attFailDb, Runnable::run, () -> false);
        assertEquals(MessageHistoryController.CleanAllResult.DATABASE_FAILED, dbFailHistory.cleanAllDetailed());
        assertTrue(keepOnDbFail.isFile());

        // 3) Partial failure with enumerable bounded snapshot followed by new message + attachment,
        // same-name replacement, and directory switch before retry:
        // retry MUST NOT clear the DB again, MUST NOT touch dir B, MUST preserve newly referenced
        // and same-name-replaced files, and MUST remove only the unchanged stale leftovers!
        File realAttDir = tempFolder.newFolder("retry-attachments-real");
        File otherAttDir = tempFolder.newFolder("retry-attachments-switched");
        File otherDirPhoto = new File(otherAttDir, "keep_in_dir_b.jpg");
        Files.write(otherDirPhoto.toPath(), new byte[]{5, 5});

        File staleLeftover = new File(realAttDir, "stale_leftover.jpg");
        File replacedSameName = new File(realAttDir, "same_name.jpg");
        File staleSubdir = new File(realAttDir, "stale_sub");
        assertTrue(staleSubdir.mkdirs());
        File staleSubFile = new File(staleSubdir, "nested_old.jpg");
        Files.write(staleLeftover.toPath(), new byte[]{1});
        Files.write(replacedSameName.toPath(), new byte[]{3});
        Files.write(staleSubFile.toPath(), new byte[]{2});

        SimpleDeletedDao deletedDao = new SimpleDeletedDao();
        SimpleEditedDao editedDao = new SimpleEditedDao();
        ChiyoDatabaseManager retryManager = ChiyoDatabaseManager.createForTesting(() -> new DatabaseHandle() {
            @Override public DeletedMessageDao deletedMessageDao() { return deletedDao; }
            @Override public EditedMessageDao editedMessageDao() { return editedDao; }
            @Override public LastSeenDao lastSeenDao() { return null; }
            @Override public ReadReceiptDao readReceiptDao() { return null; }
            @Override public void runInTransaction(Runnable body) { body.run(); }
            @Override public void checkpointFull() {}
            @Override public void ensureWritable() {}
            @Override public void close() {}
        });

        AtomicBoolean lockOldFiles = new AtomicBoolean(true);
        java.util.concurrent.atomic.AtomicReference<File> activeDir =
                new java.util.concurrent.atomic.AtomicReference<>(realAttDir);
        AtomicInteger dbCleanCalls = new AtomicInteger(0);
        MessageHistoryController retryHistory = MessageHistoryController.createForTesting(
                retryManager,
                activeDir::get,
                Runnable::run,
                () -> {
                    dbCleanCalls.incrementAndGet();
                    deletedDao.deleteMessageRowsByUser(101L);
                    return true;
                },
                new MessageHistoryController.AttachmentCleanupFileOps() {
                    @Override
                    public boolean renameDirectory(File source, File target) {
                        // Force Strategy 2 (bounded identity snapshot) deterministically across OSes.
                        return false;
                    }

                    @Override
                    public boolean deleteEntry(File entry) {
                        if (lockOldFiles.get() && (staleLeftover.equals(entry)
                                || replacedSameName.equals(entry)
                                || staleSubFile.equals(entry))) {
                            return false;
                        }
                        return entry.delete();
                    }
                }
        );

        assertEquals(MessageHistoryController.CleanAllResult.PARTIAL_ATTACHMENTS_REMAINING,
                retryHistory.cleanAllDetailed());
        assertEquals(1, dbCleanCalls.get());
        assertTrue(staleLeftover.isFile());
        assertTrue(replacedSameName.isFile());

        // Between initial reset and retry:
        // (a) A new message & attachment arrive in original dir
        File newlySavedPhoto = new File(realAttDir, "new_after_reset.jpg");
        Files.write(newlySavedPhoto.toPath(), new byte[]{9, 9});
        DeletedMessage newlySavedRow = new DeletedMessage();
        newlySavedRow.userId = 101L;
        newlySavedRow.dialogId = -500L;
        newlySavedRow.messageId = 42;
        newlySavedRow.mediaPath = newlySavedPhoto.getAbsolutePath();
        deletedDao.insert(newlySavedRow);

        // (b) Same-name file is replaced with new content (different file identity!)
        Files.write(replacedSameName.toPath(), new byte[]{8, 8, 8, 8, 8});

        // (c) User changes configured attachments directory to dir B
        activeDir.set(otherAttDir);

        // Retry attachment cleanup once locks clear!
        lockOldFiles.set(false);
        assertTrue("cleanAttachmentsOnly must remove unchanged leftovers and report success",
                retryHistory.cleanAttachmentsOnly());
        assertEquals("Attachment-only retry MUST NOT re-run full DB clean", 1, dbCleanCalls.get());
        assertEquals("Newly inserted DB row MUST survive attachment-only retry",
                1, deletedDao.countAll(101L));
        assertTrue("Newly referenced attachment MUST survive attachment-only retry",
                newlySavedPhoto.isFile());
        assertTrue("Same-name replaced file with new identity MUST survive retry",
                replacedSameName.isFile());
        assertTrue("File in newly switched attachments directory B MUST survive retry",
                otherDirPhoto.isFile());
        assertFalse("Unchanged stale leftover must be deleted", staleLeftover.exists());
        assertFalse("Unchanged nested stale file must be deleted", staleSubFile.exists());
        assertFalse("Empty stale subdirectory must be deleted", staleSubdir.exists());
    }

    @Test
    public void retryDuringPendingAttachmentSaveMustNotOrphanTheRow() throws Exception {
        File dir = tempFolder.newFolder("pending-save");
        File photo = new File(dir, "pending.jpg");
        SimpleDeletedDao dao = new SimpleDeletedDao();
        SimpleEditedDao edits = new SimpleEditedDao();
        ChiyoDatabaseManager manager = ChiyoDatabaseManager.createForTesting(() -> new DatabaseHandle() {
            @Override public DeletedMessageDao deletedMessageDao() { return dao; }
            @Override public EditedMessageDao editedMessageDao() { return edits; }
            @Override public LastSeenDao lastSeenDao() { return null; }
            @Override public ReadReceiptDao readReceiptDao() { return null; }
            @Override public void runInTransaction(Runnable body) { body.run(); }
            @Override public void checkpointFull() {}
            @Override public void ensureWritable() {}
            @Override public void close() {}
        });
        File inaccessible = new File(dir.getPath()) {
            @Override public File[] listFiles() { return null; }
            @Override public boolean delete() { return false; }
        };
        Files.write(new File(dir, "old.jpg").toPath(), new byte[]{1});
        AtomicBoolean ready = new AtomicBoolean(false);
        MessageHistoryController history = MessageHistoryController.createForTesting(manager,
                () -> ready.get() ? dir : inaccessible, Runnable::run, () -> true);
        assertEquals(MessageHistoryController.CleanAllResult.PARTIAL_ATTACHMENTS_REMAINING,
                history.cleanAllDetailed());
        ready.set(true);
        java.util.concurrent.CountDownLatch onDisk = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch allowInsert = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.FutureTask<Void> save = new java.util.concurrent.FutureTask<>(() -> {
            Files.write(photo.toPath(), new byte[]{7});
            DeletedMessage row = new DeletedMessage();
            row.userId = 101L;
            row.dialogId = -500L;
            row.messageId = 42;
            row.mediaPath = photo.getAbsolutePath();
            onDisk.countDown();
            assertTrue(allowInsert.await(10, java.util.concurrent.TimeUnit.SECONDS));
            manager.write(session -> session.deletedMessageDao().insert(row));
            return null;
        });
        new Thread(save).start();
        boolean success;
        try {
            assertTrue(onDisk.await(5, java.util.concurrent.TimeUnit.SECONDS));
            success = history.cleanAttachmentsOnly();
        } finally {
            allowInsert.countDown();
        }
        save.get(5, java.util.concurrent.TimeUnit.SECONDS);
        assertEquals(1, dao.countAll(101L));
        assertTrue("Committed row lost the file, reported success=" + success, photo.isFile());
    }

    @Test
    public void retryMustNotSwitchToAnotherAttachmentsDirectory() throws Exception {
        File first = tempFolder.newFolder("original-root");
        File oldFile = new File(first, "old.jpg");
        Files.write(oldFile.toPath(), new byte[]{1});
        File inaccessible = new File(first.getPath()) {
            @Override public File[] listFiles() { return null; }
            @Override public boolean delete() { return false; }
        };
        File second = tempFolder.newFolder("changed-root");
        File unrelated = new File(second, "other.jpg");
        Files.write(unrelated.toPath(), new byte[]{2});
        java.util.concurrent.atomic.AtomicReference<File> dir =
                new java.util.concurrent.atomic.AtomicReference<>(inaccessible);
        SimpleDeletedDao dao = new SimpleDeletedDao();
        SimpleEditedDao edits = new SimpleEditedDao();
        ChiyoDatabaseManager manager = ChiyoDatabaseManager.createForTesting(() -> new DatabaseHandle() {
            @Override public DeletedMessageDao deletedMessageDao() { return dao; }
            @Override public EditedMessageDao editedMessageDao() { return edits; }
            @Override public LastSeenDao lastSeenDao() { return null; }
            @Override public ReadReceiptDao readReceiptDao() { return null; }
            @Override public void runInTransaction(Runnable body) { body.run(); }
            @Override public void checkpointFull() {}
            @Override public void ensureWritable() {}
            @Override public void close() {}
        });
        MessageHistoryController history = MessageHistoryController.createForTesting(manager, dir::get, Runnable::run, () -> true);
        assertEquals(MessageHistoryController.CleanAllResult.PARTIAL_ATTACHMENTS_REMAINING,
                history.cleanAllDetailed());
        dir.set(second);
        boolean success = history.cleanAttachmentsOnly();
        assertTrue("Retry deleted a file in the wrong directory", unrelated.isFile());
        assertFalse("Old file still exists", success && oldFile.exists());
    }

    @Test
    public void quarantineRetryAndSaveLockCoordinateWithConcurrentDiskWriteBeforeDbCommit() throws Exception {
        // Part A: Quarantine mode isolates pre-reset leftovers into a sibling trash dir; retry
        // deletes only quarantine and never touches live files or a switched directory.
        File qDir = tempFolder.newFolder("quarantine-root");
        File qSwitched = tempFolder.newFolder("quarantine-switched");
        File qSwitchedPhoto = new File(qSwitched, "untouched.jpg");
        Files.write(qSwitchedPhoto.toPath(), new byte[]{4});
        File qOld = new File(qDir, "old_q.jpg");
        Files.write(qOld.toPath(), new byte[]{1});

        SimpleDeletedDao dao = new SimpleDeletedDao();
        SimpleEditedDao edits = new SimpleEditedDao();
        ChiyoDatabaseManager manager = ChiyoDatabaseManager.createForTesting(() -> new DatabaseHandle() {
            @Override public DeletedMessageDao deletedMessageDao() { return dao; }
            @Override public EditedMessageDao editedMessageDao() { return edits; }
            @Override public LastSeenDao lastSeenDao() { return null; }
            @Override public ReadReceiptDao readReceiptDao() { return null; }
            @Override public void runInTransaction(Runnable body) { body.run(); }
            @Override public void checkpointFull() {}
            @Override public void ensureWritable() {}
            @Override public void close() {}
        });

        AtomicBoolean blockQuarantineDelete = new AtomicBoolean(true);
        java.util.concurrent.atomic.AtomicReference<File> activeDir =
                new java.util.concurrent.atomic.AtomicReference<>(qDir);
        MessageHistoryController qHistory = MessageHistoryController.createForTesting(
                manager,
                activeDir::get,
                Runnable::run,
                () -> true,
                new MessageHistoryController.AttachmentCleanupFileOps() {
                    @Override
                    public boolean renameDirectory(File source, File target) {
                        return source.renameTo(target);
                    }

                    @Override
                    public boolean deleteEntry(File entry) {
                        if (blockQuarantineDelete.get() && "old_q.jpg".equals(entry.getName())) {
                            return false;
                        }
                        return entry.delete();
                    }
                }
        );

        assertEquals(MessageHistoryController.CleanAllResult.PARTIAL_ATTACHMENTS_REMAINING,
                qHistory.cleanAllDetailed());
        // Fresh live directory immediately accepts new files while quarantined old_q.jpg waits.
        File newLivePhoto = new File(qDir, "new_live.jpg");
        Files.write(newLivePhoto.toPath(), new byte[]{7, 7});
        activeDir.set(qSwitched);

        blockQuarantineDelete.set(false);
        assertTrue("Quarantine retry must succeed once lock clears", qHistory.cleanAttachmentsOnly());
        assertTrue("New live file created after quarantine must remain intact", newLivePhoto.isFile());
        assertTrue("File in switched directory must remain intact", qSwitchedPhoto.isFile());
        File[] leftoverQuarantines = qDir.getParentFile().listFiles(
                (d, name) -> name.startsWith("." + qDir.getName() + ".cleanup."));
        assertEquals(0, leftoverQuarantines == null ? 0 : leftoverQuarantines.length);

        // Part B: Bounded snapshot retry coordinates via attachmentIoLock with a real in-flight
        // save holding runWithAttachmentSaveLock across disk write -> DB commit!
        File lockDir = tempFolder.newFolder("save-lock-coord");
        File staleLocked = new File(lockDir, "shared_name.jpg");
        Files.write(staleLocked.toPath(), new byte[]{1});
        AtomicBoolean failFirstDelete = new AtomicBoolean(true);
        MessageHistoryController lockHistory = MessageHistoryController.createForTesting(
                manager,
                () -> lockDir,
                Runnable::run,
                () -> true,
                new MessageHistoryController.AttachmentCleanupFileOps() {
                    @Override
                    public boolean renameDirectory(File source, File target) {
                        return false;
                    }

                    @Override
                    public boolean deleteEntry(File entry) {
                        if (failFirstDelete.get() && staleLocked.equals(entry)) {
                            return false;
                        }
                        return entry.delete();
                    }
                }
        );
        assertEquals(MessageHistoryController.CleanAllResult.PARTIAL_ATTACHMENTS_REMAINING,
                lockHistory.cleanAllDetailed());
        failFirstDelete.set(false);

        // In-flight save re-uses the exact same file identity (or references it before DB commit)
        // while holding runWithAttachmentSaveLock; cleanAttachmentsOnly MUST wait until commit!
        java.util.concurrent.CountDownLatch inSaveLock = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch allowCommit = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch retryStarted = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch retryFinished = new java.util.concurrent.CountDownLatch(1);
        AtomicBoolean retryResult = new AtomicBoolean(false);

        Thread saveThread = new Thread(() -> lockHistory.runWithAttachmentSaveLock(() -> {
            inSaveLock.countDown();
            try {
                assertTrue(allowCommit.await(5, java.util.concurrent.TimeUnit.SECONDS));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new RuntimeException(e);
            }
            DeletedMessage row = new DeletedMessage();
            row.userId = 202L;
            row.dialogId = -700L;
            row.messageId = 99;
            row.mediaPath = staleLocked.getAbsolutePath();
            manager.write(s -> s.deletedMessageDao().insert(row));
        }));
        saveThread.start();
        assertTrue(inSaveLock.await(5, java.util.concurrent.TimeUnit.SECONDS));

        Thread retryThread = new Thread(() -> {
            retryStarted.countDown();
            retryResult.set(lockHistory.cleanAttachmentsOnly());
            retryFinished.countDown();
        });
        retryThread.start();
        assertTrue(retryStarted.await(5, java.util.concurrent.TimeUnit.SECONDS));
        assertFalse("Retry must block while in-flight save holds attachmentIoLock",
                retryFinished.await(150, java.util.concurrent.TimeUnit.MILLISECONDS));

        allowCommit.countDown();
        saveThread.join(5000);
        assertTrue(retryFinished.await(5, java.util.concurrent.TimeUnit.SECONDS));
        assertTrue(retryResult.get());
        assertEquals(1, dao.countAll(202L));
        assertTrue("File committed under save lock MUST NOT be deleted by overlapping retry",
                staleLocked.isFile());
    }

    @Test
    public void secondResetMustNotForgetAnOlderFailedQuarantine() throws Exception {
        File dir = tempFolder.newFolder("two-resets");
        File live = tempFolder.newFile("data-two-resets");
        var manager = ChiyoDatabaseManager.createForTesting(
                () -> new FileBackedHandle(live, new AtomicInteger(), false));
        Files.write(new File(dir, "retained.jpg").toPath(), new byte[]{1});
        var blocked = new AtomicBoolean(true);
        var oldCopy = new java.util.concurrent.atomic.AtomicReference<File>();
        var ops = new MessageHistoryController.AttachmentCleanupFileOps() {
            @Override
            public boolean renameDirectory(File from, File to) {
                return from.renameTo(to);
            }

            @Override
            public boolean deleteEntry(File entry) {
                if ("retained.jpg".equals(entry.getName()) && blocked.get()) {
                    oldCopy.set(entry);
                    return false;
                }
                return entry.delete();
            }
        };
        var history = MessageHistoryController.createForTesting(
                manager, () -> dir, Runnable::run, () -> true, ops);
        assertEquals(MessageHistoryController.CleanAllResult.PARTIAL_ATTACHMENTS_REMAINING,
                history.cleanAllDetailed());
        assertTrue(oldCopy.get().isFile());
        var second = history.cleanAllDetailed();
        boolean retainedAfterSecond = oldCopy.get().isFile();
        assertEquals("Second reset must stay PARTIAL while older quarantine remains",
                MessageHistoryController.CleanAllResult.PARTIAL_ATTACHMENTS_REMAINING, second);
        assertTrue(retainedAfterSecond);

        blocked.set(false);
        boolean retried = history.cleanAttachmentsOnly();
        assertTrue("Retry must succeed once the older quarantine can be deleted", retried);
        assertFalse("Second reset=" + second + ", retry=" + retried + ", old file still present",
                oldCopy.get().isFile());
        assertFalse("Must report partial while first quarantine remains",
                retainedAfterSecond && second == MessageHistoryController.CleanAllResult.SUCCESS);
    }

    @Test
    public void persistedQuarantinesSurviveRestartAndRejectUntrustedPaths() throws Exception {
        File parent = tempFolder.newFolder("restart-quarantine-parent");
        File dir = new File(parent, "Saved Attachments");
        assertTrue(dir.mkdirs());
        File unrelatedDir = new File(parent, "UserDocuments");
        assertTrue(unrelatedDir.mkdirs());
        File unrelatedFile = new File(unrelatedDir, "keep.txt");
        Files.write(unrelatedFile.toPath(), new byte[]{42});

        File live = tempFolder.newFile("data-restart-quarantine");
        var manager = ChiyoDatabaseManager.createForTesting(
                () -> new FileBackedHandle(live, new AtomicInteger(), false));
        Files.write(new File(dir, "secret.jpg").toPath(), new byte[]{7, 8});

        var mainStore = new io.github.chiyomeow.chiyogram.core.config.ConfigStores.InMemoryConfigStore(
                io.github.chiyomeow.chiyogram.core.config.ConfigStores.STORE_MAIN);
        var maintenanceStore = new io.github.chiyomeow.chiyogram.core.config.ConfigStores.InMemoryConfigStore(
                io.github.chiyomeow.chiyogram.core.config.ConfigStores.STORE_MAINTENANCE);
        io.github.chiyomeow.chiyogram.core.config.ConfigStores.setFactoryForTesting(name ->
                io.github.chiyomeow.chiyogram.core.config.ConfigStores.STORE_MAINTENANCE.equals(name)
                        ? maintenanceStore : mainStore);
        try {
            assertEquals(io.github.chiyomeow.chiyogram.core.config.BackupPolicy.DEVICE_ONLY,
                    io.github.chiyomeow.chiyogram.features.history.HistoryConfig.PENDING_ATTACHMENT_QUARANTINES.getBackupPolicy());
            assertEquals(io.github.chiyomeow.chiyogram.core.config.ConfigStores.STORE_MAINTENANCE,
                    io.github.chiyomeow.chiyogram.features.history.HistoryConfig.PENDING_ATTACHMENT_QUARANTINES.getStoreName());

            var blocked = new AtomicBoolean(true);
            var quarantinedFile = new java.util.concurrent.atomic.AtomicReference<File>();
            var ops = new MessageHistoryController.AttachmentCleanupFileOps() {
                @Override
                public boolean renameDirectory(File from, File to) {
                    return from.renameTo(to);
                }

                @Override
                public boolean deleteEntry(File entry) {
                    if ("secret.jpg".equals(entry.getName()) && blocked.get()) {
                        quarantinedFile.set(entry);
                        return false;
                    }
                    return entry.delete();
                }
            };

            // Process 1: quarantine succeeds, delete fails -> persisted to STORE_MAINTENANCE.
            var process1 = MessageHistoryController.createForTesting(
                    manager, () -> dir, Runnable::run, () -> true, ops,
                    new MessageHistoryController.ConfigBackedQuarantineStore());
            assertEquals(MessageHistoryController.CleanAllResult.PARTIAL_ATTACHMENTS_REMAINING,
                    process1.cleanAllDetailed());
            assertTrue(quarantinedFile.get().isFile());
            assertTrue(process1.hasRetryablePendingAttachments());

            // Simulate user clicking "Reset Settings" (wipes STORE_MAIN / nkmrcfg):
            // maintenance quarantine records MUST survive intact!
            mainStore.removeAll(new ArrayList<>(mainStore.getAll().keySet()));
            assertFalse("Maintenance store must survive clearing nkmrcfg",
                    maintenanceStore.getString(
                            io.github.chiyomeow.chiyogram.features.history.HistoryConfig.KEY_PENDING_ATTACHMENT_QUARANTINES,
                            "").isEmpty());

            // Inject a tampered record pointing to an unrelated non-quarantine folder alongside the real one.
            var persisted = new ArrayList<>(
                    new MessageHistoryController.ConfigBackedQuarantineStore().load());
            assertEquals(1, persisted.size());
            persisted.add(new MessageHistoryController.QuarantineRecord(
                    unrelatedDir.getCanonicalPath(), parent.getCanonicalPath()));
            new MessageHistoryController.ConfigBackedQuarantineStore().save(persisted);

            // Process 2 (fresh instance simulating app restart, empty in-memory state):
            blocked.set(false);
            var process2 = MessageHistoryController.createForTesting(
                    manager, () -> dir, Runnable::run, () -> true, ops,
                    new MessageHistoryController.ConfigBackedQuarantineStore());
            assertTrue("Fresh instance after restart must see persisted quarantine",
                    process2.hasRetryablePendingAttachments());
            assertTrue("Retry after restart must remove persisted quarantine cleanly",
                    process2.cleanAttachmentsOnly());
            assertFalse("Quarantined file must be removed after restart recovery",
                    quarantinedFile.get().isFile());
            assertTrue("Tampered unrelated directory must NEVER be deleted",
                    unrelatedFile.isFile());
            assertFalse(process2.hasRetryablePendingAttachments());
        } finally {
            io.github.chiyomeow.chiyogram.core.config.ConfigStores.resetForTesting();
        }
    }

    @Test
    public void interruptedAfterRenameCanStillRetry() throws Exception {
        File dir = tempFolder.newFolder("after-rename");
        File live = tempFolder.newFile("data-after-rename");
        var manager = ChiyoDatabaseManager.createForTesting(
                () -> new FileBackedHandle(live, new AtomicInteger(), false));
        Files.write(new File(dir, "retained.jpg").toPath(), new byte[]{1});
        var store = new MessageHistoryController.InMemoryQuarantineStore();
        var old = new java.util.concurrent.atomic.AtomicReference<File>();
        class SimulatedExit extends Error {}
        var ops = new MessageHistoryController.AttachmentCleanupFileOps() {
            @Override
            public boolean renameDirectory(File from, File to) {
                if (!from.renameTo(to)) return false;
                old.set(new File(to, "retained.jpg"));
                throw new SimulatedExit();
            }

            @Override
            public boolean deleteEntry(File entry) {
                return entry.delete();
            }
        };
        var first = MessageHistoryController.createForTesting(
                manager, () -> dir, Runnable::run, () -> true, ops, store);
        org.junit.Assert.assertThrows(SimulatedExit.class, first::cleanAllDetailed);
        assertTrue(old.get().isFile());

        // Simulated restart with fresh controller sharing durable store:
        var second = MessageHistoryController.createForTesting(
                manager, () -> dir, Runnable::run, () -> true, ops, store);
        assertTrue("Post-rename crash must still report retryable pending attachments",
                second.hasRetryablePendingAttachments());
        assertTrue("Retry after post-rename crash must delete quarantined directory",
                second.cleanAttachmentsOnly());
        assertFalse("Old quarantined file must be deleted after retry", old.get().isFile());
        assertFalse(second.hasRetryablePendingAttachments());
    }

    @Test
    public void retryMustReportFailedStoreReadAndPreserveRecordsUntilReadable() throws Exception {
        File dir = tempFolder.newFolder("store-read-fail");
        File live = tempFolder.newFile("data-store-read-fail");
        var manager = ChiyoDatabaseManager.createForTesting(
                () -> new FileBackedHandle(live, new AtomicInteger(), false));
        Files.write(new File(dir, "retained.jpg").toPath(), new byte[]{1});
        var blocked = new AtomicBoolean(true);
        var oldCopy = new java.util.concurrent.atomic.AtomicReference<File>();
        var ops = new MessageHistoryController.AttachmentCleanupFileOps() {
            @Override
            public boolean renameDirectory(File from, File to) {
                return from.renameTo(to);
            }

            @Override
            public boolean deleteEntry(File entry) {
                if ("retained.jpg".equals(entry.getName()) && blocked.get()) {
                    oldCopy.set(entry);
                    return false;
                }
                return entry.delete();
            }
        };
        var fail = new AtomicBoolean(false);
        var backing = new MessageHistoryController.InMemoryQuarantineStore();
        var store = new MessageHistoryController.PendingQuarantineStore() {
            @Override
            public List<MessageHistoryController.QuarantineRecord> load() {
                if (fail.get()) {
                    throw new IllegalStateException("simulated unavailable store");
                }
                return backing.load();
            }

            @Override
            public void save(List<MessageHistoryController.QuarantineRecord> entries) {
                backing.save(entries);
            }
        };
        var history = MessageHistoryController.createForTesting(
                manager, () -> dir, Runnable::run, () -> true, ops, store);
        assertEquals(MessageHistoryController.CleanAllResult.PARTIAL_ATTACHMENTS_REMAINING,
                history.cleanAllDetailed());
        assertTrue(oldCopy.get().isFile());

        // While store read fails, retry MUST fail closed (false), keep retryable=true, and keep backing record!
        fail.set(true);
        assertTrue("Store read failure must fail closed on hasRetryablePendingAttachments",
                history.hasRetryablePendingAttachments());
        assertFalse("Store read failure must NOT falsely succeed", history.cleanAttachmentsOnly());
        assertTrue(oldCopy.get().isFile());
        assertEquals("Store read failure must NOT wipe persisted records", 1, backing.load().size());

        // Once both store read and file deletion recover, retry succeeds and removes old file!
        fail.set(false);
        blocked.set(false);
        assertTrue(history.cleanAttachmentsOnly());
        assertFalse(oldCopy.get().isFile());
        assertFalse(history.hasRetryablePendingAttachments());
    }

    @Test
    public void resetBeforeFirstHistoryReadMustPreserveLegacyQuarantine() throws Exception {
        File root = tempFolder.newFolder("upgrade");
        File dir = new File(root, ".attachments.cleanup." + "1".repeat(32));
        assertTrue(dir.mkdir());
        File old = new File(dir, "old.jpg");
        Files.write(old.toPath(), new byte[]{1});
        var main = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAIN);
        var maintenance = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAINTENANCE);
        ConfigStores.setFactoryForTesting(name -> ConfigStores.STORE_MAIN.equals(name)
                ? main : maintenance);
        try {
            String key = "PendingAttachmentQuarantines";
            var entry = new com.google.gson.JsonObject();
            entry.addProperty("q", dir.getCanonicalPath());
            entry.addProperty("p", root.getCanonicalPath());
            main.putString(key, "[" + entry + "]");
            var result = SettingsResetController.resetAll(name -> {
                if (ConfigStores.STORE_MAIN.equals(name)) {
                    main.removeAll(new ArrayList<>(main.getAll().keySet()));
                }
                return true;
            });
            assertTrue(result.isFullSuccess());
            var records = new MessageHistoryController.ConfigBackedQuarantineStore().load();
            assertFalse("reset succeeded while a legacy file was lost to retry",
                    records.isEmpty() && old.exists());
        } finally {
            ConfigStores.resetForTesting();
        }
    }

    @Test
    public void corruptQuarantineDataDoesNotMeanThereIsNothingToRetry() throws Exception {
        var main = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAIN);
        var maintenance = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAINTENANCE);
        ConfigStores.setFactoryForTesting(name -> ConfigStores.STORE_MAIN.equals(name)
                ? main : maintenance);
        try {
            File dir = tempFolder.newFolder("corrupt-live");
            File file = tempFolder.newFile("corrupt-data");
            var manager = ChiyoDatabaseManager.createForTesting(
                    () -> new FileBackedHandle(file, new AtomicInteger(), false));
            maintenance.putString("PendingAttachmentQuarantines", "[{");
            var ops = new MessageHistoryController.AttachmentCleanupFileOps() {
                public boolean renameDirectory(File a, File b) { return false; }
                public boolean deleteEntry(File f) { return false; }
            };
            var h = MessageHistoryController.createForTesting(manager, () -> dir,
                    Runnable::run, () -> true, ops,
                    new MessageHistoryController.ConfigBackedQuarantineStore());
            boolean retryable = h.hasRetryablePendingAttachments();
            assertTrue("corrupt JSON must keep retryable=true", retryable);
            assertFalse("bad JSON, retryable=" + retryable + ", retry returned success",
                    h.cleanAttachmentsOnly());
            assertEquals("Raw corrupt JSON must be preserved untouched",
                    "[{", maintenance.getString("PendingAttachmentQuarantines", ""));
        } finally {
            ConfigStores.resetForTesting();
        }
    }

    @Test
    public void preResetMigrationMergesCoexistingStoresFailsClosedOnCommitErrorAndRecoversOnRetry() throws Exception {
        File root = tempFolder.newFolder("coexist-upgrade");
        File legacyDir = new File(root, ".attachments.cleanup." + "a".repeat(32));
        File maintDir = new File(root, ".attachments.cleanup." + "b".repeat(32));
        assertTrue(legacyDir.mkdir());
        assertTrue(maintDir.mkdir());
        Files.write(new File(legacyDir, "legacy.jpg").toPath(), new byte[]{1});
        Files.write(new File(maintDir, "maint.jpg").toPath(), new byte[]{2});

        var main = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAIN);
        var backingMaint = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAINTENANCE);
        AtomicBoolean failMaintCommit = new AtomicBoolean(true);
        ConfigStore flakyMaint = new ConfigStore() {
            @Override public String getName() { return backingMaint.getName(); }
            @Override public boolean contains(String key) { return backingMaint.contains(key); }
            @Override public boolean getBoolean(String key, boolean defaultValue) { return backingMaint.getBoolean(key, defaultValue); }
            @Override public void putBoolean(String key, boolean value) { backingMaint.putBoolean(key, value); }
            @Override public int getInt(String key, int defaultValue) { return backingMaint.getInt(key, defaultValue); }
            @Override public void putInt(String key, int value) { backingMaint.putInt(key, value); }
            @Override public long getLong(String key, long defaultValue) { return backingMaint.getLong(key, defaultValue); }
            @Override public void putLong(String key, long value) { backingMaint.putLong(key, value); }
            @Override public float getFloat(String key, float defaultValue) { return backingMaint.getFloat(key, defaultValue); }
            @Override public void putFloat(String key, float value) { backingMaint.putFloat(key, value); }
            @Override public String getString(String key, String defaultValue) { return backingMaint.getString(key, defaultValue); }
            @Override public void putString(String key, String value) { backingMaint.putString(key, value); }
            @Override public boolean putStringCommit(String key, String value) {
                if (failMaintCommit.get()) {
                    return false;
                }
                return backingMaint.putStringCommit(key, value);
            }
            @Override public void remove(String key) { backingMaint.remove(key); }
            @Override public boolean removeCommit(String key) { return backingMaint.removeCommit(key); }
            @Override public void removeAll(java.util.Collection<String> keys) { backingMaint.removeAll(keys); }
            @Override public java.util.Map<String, ?> getAll() { return backingMaint.getAll(); }
        };

        ConfigStores.setFactoryForTesting(name -> ConfigStores.STORE_MAIN.equals(name) ? main : flakyMaint);
        try {
            String key = HistoryConfig.KEY_PENDING_ATTACHMENT_QUARANTINES;
            var legacyObj = new com.google.gson.JsonObject();
            legacyObj.addProperty("q", legacyDir.getCanonicalPath());
            legacyObj.addProperty("p", root.getCanonicalPath());
            var maintObj = new com.google.gson.JsonObject();
            maintObj.addProperty("q", maintDir.getCanonicalPath());
            maintObj.addProperty("p", root.getCanonicalPath());
            main.putString(key, "[" + legacyObj + "]");
            main.putBoolean("someUserPref", true);
            backingMaint.putString(key, "[" + maintObj + "]");

            // Attempt 1: maintenance commit fails -> nkmrcfg MUST NOT be cleared and failure is reported!
            var failedResult = SettingsResetController.resetAll(name -> {
                if (ConfigStores.STORE_MAIN.equals(name)) {
                    main.removeAll(new ArrayList<>(main.getAll().keySet()));
                }
                return true;
            });
            assertFalse("Reset must fail when legacy quarantine migration cannot commit",
                    failedResult.isFullSuccess());
            assertTrue(failedResult.failedStores.contains(ConfigStores.STORE_MAIN));
            assertTrue("Legacy key must survive failed pre-reset migration", main.contains(key));
            assertTrue("User store must remain uncleared when migration fails", main.contains("someUserPref"));

            // Attempt 2: maintenance commit recovers -> both coexisting records are merged & nkmrcfg clears!
            failMaintCommit.set(false);
            var okResult = SettingsResetController.resetAll(name -> {
                if (ConfigStores.STORE_MAIN.equals(name)) {
                    main.removeAll(new ArrayList<>(main.getAll().keySet()));
                }
                return true;
            });
            assertTrue(okResult.isFullSuccess());
            assertFalse(main.contains("someUserPref"));
            var merged = new MessageHistoryController.ConfigBackedQuarantineStore().load();
            assertEquals("Both coexisting quarantine records must be preserved after merge", 2, merged.size());
        } finally {
            ConfigStores.resetForTesting();
        }
    }

    @Test
    public void strictQuarantineDecodingDistinguishesAbsentEmptyWrongTypeAndMixedCorruptEntries() throws Exception {
        var main = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAIN);
        var maintenance = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAINTENANCE);
        ConfigStores.setFactoryForTesting(name -> ConfigStores.STORE_MAIN.equals(name) ? main : maintenance);
        try {
            String key = HistoryConfig.KEY_PENDING_ATTACHMENT_QUARANTINES;
            // 1. Absent vs valid empty list ("[]") vs non-string type vs non-array JSON
            assertEquals(MessageHistoryController.DecodedQuarantineState.ABSENT,
                    MessageHistoryController.readQuarantineStore(maintenance, key).state);
            maintenance.putString(key, "[]");
            assertEquals(MessageHistoryController.DecodedQuarantineState.EMPTY,
                    MessageHistoryController.readQuarantineStore(maintenance, key).state);
            maintenance.putInt(key, 12345);
            var wrongType = MessageHistoryController.readQuarantineStore(maintenance, key);
            assertEquals(MessageHistoryController.DecodedQuarantineState.CORRUPT, wrongType.state);
            assertTrue(wrongType.errorDetail != null && wrongType.errorDetail.contains("non-string"));

            // 2. Corrupt legacy key in nkmrcfg MUST NOT be deleted on read OR reset!
            maintenance.remove(key);
            main.putString(key, "{\"not\":\"an-array\"}");
            var resetBlocked = SettingsResetController.resetAll(name -> {
                if (ConfigStores.STORE_MAIN.equals(name)) {
                    main.removeAll(new ArrayList<>(main.getAll().keySet()));
                }
                return true;
            });
            assertFalse("Corrupt legacy quarantine must block clearing STORE_MAIN", resetBlocked.isFullSuccess());
            assertEquals("{\"not\":\"an-array\"}", main.getString(key, ""));

            // 3. Mixed valid owned + untrusted + corrupt entry: cleans owned dir, spares untrusted dir,
            //    preserves raw corrupt JSON untouched, keeps retryable=true, and returns false!
            main.remove(key);
            File parent = tempFolder.newFolder("mixed-parent");
            File activeDir = new File(parent, "Saved Attachments");
            assertTrue(activeDir.mkdir());
            File ownedQ = new File(parent, ".Saved Attachments.cleanup." + "c".repeat(32));
            assertTrue(ownedQ.mkdir());
            File ownedFile = new File(ownedQ, "stale.jpg");
            Files.write(ownedFile.toPath(), new byte[]{9});
            File untrustedDir = new File(parent, "PersonalPhotos");
            assertTrue(untrustedDir.mkdir());
            File personalFile = new File(untrustedDir, "precious.jpg");
            Files.write(personalFile.toPath(), new byte[]{7});

            var ownedObj = new com.google.gson.JsonObject();
            ownedObj.addProperty("q", ownedQ.getCanonicalPath());
            ownedObj.addProperty("p", parent.getCanonicalPath());
            var untrustedObj = new com.google.gson.JsonObject();
            untrustedObj.addProperty("q", untrustedDir.getCanonicalPath());
            untrustedObj.addProperty("p", parent.getCanonicalPath());
            String mixedRaw = "[" + ownedObj + "," + untrustedObj + ",{\"broken\":1}]";
            maintenance.putString(key, mixedRaw);

            var decodedMixed = MessageHistoryController.readQuarantineStore(maintenance, key);
            assertEquals(MessageHistoryController.DecodedQuarantineState.CORRUPT, decodedMixed.state);
            assertEquals(1, decodedMixed.corruptEntries);
            assertEquals(2, decodedMixed.records.size());

            File dbFile = tempFolder.newFile("mixed-data");
            var manager = ChiyoDatabaseManager.createForTesting(
                    () -> new FileBackedHandle(dbFile, new AtomicInteger(), false));
            var history = MessageHistoryController.createForTesting(
                    manager, () -> activeDir, Runnable::run, () -> true,
                    MessageHistoryController.DEFAULT_ATTACHMENT_FILE_OPS,
                    new MessageHistoryController.ConfigBackedQuarantineStore());

            assertTrue(history.hasRetryablePendingAttachments());
            assertFalse("Mixed corrupt payload must never confirm completion", history.cleanAttachmentsOnly());
            assertFalse("Valid owned quarantine inside mixed payload should still be cleaned", ownedQ.exists());
            assertTrue("Untrusted path inside mixed payload MUST still be protected", personalFile.isFile());
            assertEquals("Raw mixed corrupt JSON must be preserved untouched",
                    mixedRaw, maintenance.getString(key, ""));
        } finally {
            ConfigStores.resetForTesting();
        }
    }

    private static class DelegatingFileOps implements ChiyoDatabaseBackupController.FileOperations {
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
            ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS.copyStreamToFile(source, target);
        }

        @Override
        public void copyFileToStream(File source, OutputStream target) throws IOException {
            ChiyoDatabaseBackupController.DEFAULT_FILE_OPERATIONS.copyFileToStream(source, target);
        }
    }

    private static final class FileBackedHandle implements DatabaseHandle {
        private final File file;
        private final AtomicInteger checkpoints;
        private final boolean busyCheckpoint;

        FileBackedHandle(File file, AtomicInteger checkpoints, boolean busyCheckpoint) {
            this.file = file;
            this.checkpoints = checkpoints;
            this.busyCheckpoint = busyCheckpoint;
        }

        @Override public DeletedMessageDao deletedMessageDao() { return null; }
        @Override public EditedMessageDao editedMessageDao() { return null; }
        @Override public LastSeenDao lastSeenDao() { return null; }
        @Override public ReadReceiptDao readReceiptDao() { return null; }
        @Override public void runInTransaction(Runnable body) { body.run(); }

        @Override
        public void checkpointFull() throws IOException {
            checkpoints.incrementAndGet();
            if (busyCheckpoint) {
                throw new IOException("WAL checkpoint is busy");
            }
        }

        @Override
        public void ensureWritable() throws IOException {
            if (!file.exists()) {
                // Fresh empty DB reopen after cleanAll is valid even before first SQLite write.
            }
        }

        @Override
        public void close() {
        }
    }

    private static final class SimpleDeletedDao implements DeletedMessageDao {
        private final List<DeletedMessage> rows = new ArrayList<>();
        private final List<DeletedMessageReaction> reactions = new ArrayList<>();
        private long nextFakeId = 1L;

        @Override public DeletedMessageFull getMessage(long u, long d, int m) { return null; }
        @Override public String getMediaPath(long u, long d, int m) { return null; }
        @Override public String getHqThumbPath(long u, long d, int m) { return null; }
        @Override public List<Long> getFakeIdsByMessage(long u, long d, int m) { return Collections.emptyList(); }
        @Override public List<Long> getFakeIdsByDialog(long u, long d) { return Collections.emptyList(); }
        @Override public List<Long> getFakeIdsByMessageIds(long u, long d, List<Integer> ids) { return Collections.emptyList(); }
        @Override public List<Long> getFakeIdsByUser(long u) {
            List<Long> out = new ArrayList<>();
            for (DeletedMessage m : rows) if (m.userId == u) out.add(m.fakeId);
            return out;
        }
        @Override public List<DeletedMessageFull> getMessages(long u, long d, long s, long e, int l) { return Collections.emptyList(); }
        @Override public List<DeletedMessageFull> getTopicMessages(long u, long d, long t, long s, long e, int l) { return Collections.emptyList(); }
        @Override public List<DeletedMessageFull> getThreadMessages(long u, long d, long t, long s, long e, int l) { return Collections.emptyList(); }
        @Override public List<DeletedMessageFull> getMessagesGrouped(long u, long d, long g) { return Collections.emptyList(); }
        @Override public List<DeletedMessageFull> getMessagesGroupedIn(long u, long d, List<Long> g) { return Collections.emptyList(); }
        @Override public List<DeletedMessageFull> getMessagesByDialog(long u, long d) { return Collections.emptyList(); }
        @Override public List<String> getMediaPathsByDialog(long u, long d) { return Collections.emptyList(); }
        @Override public List<String> getHqThumbPathsByDialog(long u, long d) { return Collections.emptyList(); }
        @Override public List<String> getMediaPathsByUser(long u) {
            List<String> out = new ArrayList<>();
            for (DeletedMessage m : rows) if (m.userId == u && m.mediaPath != null) out.add(m.mediaPath);
            return out;
        }
        @Override public List<String> getHqThumbPathsByUser(long u) {
            List<String> out = new ArrayList<>();
            for (DeletedMessage m : rows) if (m.userId == u && m.hqThumbPath != null) out.add(m.hqThumbPath);
            return out;
        }
        @Override public List<String> getMediaPathsByIds(long u, long d, List<Integer> ids) { return Collections.emptyList(); }
        @Override public List<String> getHqThumbPathsByIds(long u, long d, List<Integer> ids) { return Collections.emptyList(); }
        @Override public int countMediaPathReferences(String p) { return 0; }
        @Override public List<String> getReferencedMediaPaths(List<String> p) {
            Set<String> set = new HashSet<>(p);
            List<String> out = new ArrayList<>();
            for (DeletedMessage m : rows) if (m.mediaPath != null && set.contains(m.mediaPath)) out.add(m.mediaPath);
            return out;
        }
        @Override public List<String> getReferencedHqThumbPaths(List<String> p) {
            Set<String> set = new HashSet<>(p);
            List<String> out = new ArrayList<>();
            for (DeletedMessage m : rows) if (m.hqThumbPath != null && set.contains(m.hqThumbPath)) out.add(m.hqThumbPath);
            return out;
        }
        @Override public List<DeletedMessageFull> getLatestMessages(long u, long d, int l) { return Collections.emptyList(); }
        @Override public List<DeletedMessageFull> getOlderMessagesBefore(long u, long d, int b, int l) { return Collections.emptyList(); }
        @Override public List<Integer> getExistingMessageIds(long u, long d, List<Integer> ids) { return Collections.emptyList(); }
        @Override public List<DeletedMessageFull> getMessagesByIds(long u, long d, List<Integer> ids) { return Collections.emptyList(); }
        @Override public long insert(DeletedMessage msg) {
            if (msg.fakeId == 0L) msg.fakeId = nextFakeId++;
            rows.add(msg);
            return msg.fakeId;
        }
        @Override public void insertReaction(DeletedMessageReaction reaction) { reactions.add(reaction); }
        @Override public int countByDialog(long u, long d) { return 0; }
        @Override public int countAll(long u) {
            int c = 0;
            for (DeletedMessage m : rows) if (m.userId == u) c++;
            return c;
        }
        @Override public int countDialogs(long u) { return 0; }
        @Override public int countAllReactions() { return reactions.size(); }
        @Override public int countOrphanedReactions() {
            Set<Long> ids = new HashSet<>();
            for (DeletedMessage m : rows) ids.add(m.fakeId);
            int c = 0;
            for (DeletedMessageReaction r : reactions) if (!ids.contains(r.deletedMessageId)) c++;
            return c;
        }
        @Override public boolean exists(long u, long d, long t, int m) { return false; }
        @Override public void deleteReactionsByParentFakeIds(long u, List<Long> parentFakeIds) {
            Set<Long> allowed = new HashSet<>();
            for (DeletedMessage m : rows) if (m.userId == u && parentFakeIds.contains(m.fakeId)) allowed.add(m.fakeId);
            reactions.removeIf(r -> allowed.contains(r.deletedMessageId));
        }
        @Override public void deleteMessageRow(long u, long d, int m) {}
        @Override public void deleteMessageRowsByDialog(long u, long d) {}
        @Override public void deleteMessageRowsByIds(long u, long d, List<Integer> ids) {}
        @Override public void deleteMessageRowsByUser(long u) { rows.removeIf(m -> m.userId == u); }
        @Override public void updateMediaPathIfEmpty(long u, long d, int m, String p) {}
    }

    private static final class SimpleEditedDao implements EditedMessageDao {
        private final List<EditedMessage> rows = new ArrayList<>();
        @Override public List<EditedMessage> getAllRevisions(long u, long d, long m) { return Collections.emptyList(); }
        @Override public void updateAttachmentForRevisionsBetweenDates(long u, long d, long m, String o, String n) {}
        @Override public EditedMessage getLastRevision(long u, long d, long m) { return null; }
        @Override public boolean hasAnyRevisions(long u, long d, long m) {
            for (EditedMessage e : rows) if (e.userId == u && e.dialogId == d && e.messageId == m) return true;
            return false;
        }
        @Override public List<Integer> getEditedMessageIdsByDialog(long u, long d) { return Collections.emptyList(); }
        @Override public List<String> getMediaPathsByDialog(long u, long d) { return Collections.emptyList(); }
        @Override public List<String> getHqThumbPathsByDialog(long u, long d) { return Collections.emptyList(); }
        @Override public List<String> getMediaPathsByUser(long u) {
            List<String> out = new ArrayList<>();
            for (EditedMessage e : rows) if (e.userId == u && e.mediaPath != null) out.add(e.mediaPath);
            return out;
        }
        @Override public List<String> getHqThumbPathsByUser(long u) {
            List<String> out = new ArrayList<>();
            for (EditedMessage e : rows) if (e.userId == u && e.hqThumbPath != null) out.add(e.hqThumbPath);
            return out;
        }
        @Override public List<String> getMediaPathsByIds(long u, long d, List<Integer> ids) { return Collections.emptyList(); }
        @Override public List<String> getHqThumbPathsByIds(long u, long d, List<Integer> ids) { return Collections.emptyList(); }
        @Override public int countMediaPathReferences(String p) { return 0; }
        @Override public List<String> getReferencedMediaPaths(List<String> p) {
            Set<String> set = new HashSet<>(p);
            List<String> out = new ArrayList<>();
            for (EditedMessage e : rows) if (e.mediaPath != null && set.contains(e.mediaPath)) out.add(e.mediaPath);
            return out;
        }
        @Override public List<String> getReferencedHqThumbPaths(List<String> p) {
            Set<String> set = new HashSet<>(p);
            List<String> out = new ArrayList<>();
            for (EditedMessage e : rows) if (e.hqThumbPath != null && set.contains(e.hqThumbPath)) out.add(e.hqThumbPath);
            return out;
        }
        @Override public void deleteByDialog(long u, long d) {}
        @Override public void deleteByDialogIdAndMessageIds(long u, long d, List<Integer> ids) {}
        @Override public int deleteByFakeId(long u, long f) { return 0; }
        @Override public void deleteByUser(long u) { rows.removeIf(e -> e.userId == u); }
        @Override public String getMediaPathByFakeId(long u, long f) { return null; }
        @Override public String getHqThumbPathByFakeId(long u, long f) { return null; }
        @Override public void insert(EditedMessage r) { rows.add(r); }
    }

    private static final class SimpleReadReceiptDao implements ReadReceiptDao {
        private final List<ReadReceiptEntity> rows = new ArrayList<>();
        @Override public void upsert(ReadReceiptEntity entity) { rows.add(entity); }
        @Override public Integer getReadDate(long u, long d, int m) { return null; }
        @Override public List<ReadReceiptEntity> getByDialog(long u, long d) { return Collections.emptyList(); }
        @Override public int countAll(long u) {
            int c = 0;
            for (ReadReceiptEntity r : rows) if (r.userId == u) c++;
            return c;
        }
        @Override public void deleteByDialog(long u, long d) { rows.removeIf(r -> r.userId == u && r.dialogId == d); }
        @Override public void deleteByUser(long u) { rows.removeIf(r -> r.userId == u); }
    }
}
