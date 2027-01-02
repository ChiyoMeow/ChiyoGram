package io.github.chiyomeow.chiyogram.features.history;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import io.github.chiyomeow.chiyogram.core.database.dao.DeletedMessageDao;
import io.github.chiyomeow.chiyogram.core.database.dao.EditedMessageDao;
import io.github.chiyomeow.chiyogram.core.database.entities.DeletedMessage;
import io.github.chiyomeow.chiyogram.core.database.entities.DeletedMessageFull;
import io.github.chiyomeow.chiyogram.core.database.entities.DeletedMessageReaction;
import io.github.chiyomeow.chiyogram.core.database.entities.EditedMessage;
import io.github.chiyomeow.chiyogram.features.history.MessageHistoryController;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.github.chiyomeow.chiyogram.features.privacy.exclusions.SaveDeletedPreferences;
import io.github.chiyomeow.chiyogram.utils.FileUtils;

/**
 * Regression tests for Step 5B.pre (P0): verifies that all destructive history DAO queries and
 * {@link MessageHistoryController} deletion paths strictly isolate by {@code userId}, include
 * {@code mergeDialogId} under the same account boundary, gather attachment paths before DB
 * deletion, and never unlink attachment files still referenced by another account or revision.
 */
public class HistoryAccountIsolationTest {

    private static final Pattern QUERY_AND_METHOD_PATTERN = Pattern.compile(
            "@Query\\(\"([^\"]+)\"\\)\\s+[\\w<>?,\\s]+?\\s+(\\w+)\\s*\\(",
            Pattern.DOTALL
    );

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void roomDaoAnnotationsEnforceUserIdOnEveryDestructiveAndDialogScopedQuery() throws Exception {
        // androidx.room.Query has CLASS retention, so parse the real DAO source files directly.
        String[] daoRelativePaths = new String[]{
                "src/main/java/io/github/chiyomeow/chiyogram/core/database/dao/DeletedMessageDao.java",
                "src/main/java/io/github/chiyomeow/chiyogram/core/database/dao/EditedMessageDao.java",
                "src/main/java/io/github/chiyomeow/chiyogram/core/database/dao/ReadReceiptDao.java"
        };
        int deleteQueriesChecked = 0;
        int mediaAndDialogQueriesChecked = 0;
        for (String relPath : daoRelativePaths) {
            Path file = resolveModuleSource(relPath);
            String source = new String(Files.readAllBytes(file), StandardCharsets.UTF_8);
            Matcher matcher = QUERY_AND_METHOD_PATTERN.matcher(source);
            while (matcher.find()) {
                String sql = matcher.group(1);
                String methodName = matcher.group(2);
                String normalized = sql.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
                if (normalized.startsWith("delete ")) {
                    deleteQueriesChecked++;
                    assertTrue(
                            file.getFileName() + "." + methodName
                                    + " DELETE query MUST filter by userId: " + sql,
                            normalized.contains("userid = :userid")
                    );
                }
                if (methodName.equals("getMessagesByDialog")
                        || methodName.equals("getMediaPath")
                        || methodName.equals("getHqThumbPath")
                        || methodName.equals("getMediaPathsByDialog")
                        || methodName.equals("getHqThumbPathsByDialog")
                        || methodName.equals("getMediaPathsByUser")
                        || methodName.equals("getHqThumbPathsByUser")
                        || methodName.equals("getMediaPathsByIds")
                        || methodName.equals("getHqThumbPathsByIds")
                        || methodName.equals("getMediaPathByFakeId")
                        || methodName.equals("getHqThumbPathByFakeId")) {
                    mediaAndDialogQueriesChecked++;
                    assertTrue(
                            file.getFileName() + "." + methodName
                                    + " MUST filter by userId: " + sql,
                            normalized.contains("userid = :userid")
                    );
                }
            }
        }
        assertEquals("Expected 11 DELETE queries across DeletedMessageDao, EditedMessageDao, ReadReceiptDao",
                11, deleteQueriesChecked);
        assertEquals("Expected 17 dialog/user/fakeId media, hqThumb & dialog queries across DeletedMessageDao & EditedMessageDao",
                17, mediaAndDialogQueriesChecked);
    }

    private static Path resolveModuleSource(String relPath) {
        Path direct = Paths.get(relPath);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromRepoRoot = Paths.get("TMessagesProj").resolve(relPath);
        if (Files.exists(fromRepoRoot)) {
            return fromRepoRoot;
        }
        throw new AssertionError("Could not locate DAO source file: " + relPath
                + " from cwd=" + Paths.get("").toAbsolutePath());
    }

    @Test
    public void deleteCurrentIsolatesAccountsAcrossPrimaryAndMergeDialogsAndPreservesSharedAttachments() throws Exception {
        File ownedDir = tempFolder.newFolder("Saved Attachments");
        InMemoryDeletedDao deletedDao = new InMemoryDeletedDao();
        InMemoryEditedDao editedDao = new InMemoryEditedDao();
        MessageHistoryController controller = MessageHistoryController.createForTesting(deletedDao, editedDao, () -> ownedDir);

        long accountA = 1001L;
        long accountB = 2002L;
        long channelId = -100999888L;
        long mergeGroupId = -555444L;

        File exclusiveA = new File(ownedDir, "exclusive_a.jpg");
        File exclusiveAMerge = new File(ownedDir, "exclusive_a_merge.jpg");
        File exclusiveAEdit = new File(ownedDir, "exclusive_a_edit.jpg");
        File sharedAB = new File(ownedDir, "shared_ab.jpg");
        File exclusiveB = new File(ownedDir, "exclusive_b.jpg");
        FileUtils.writeUtf8String("a", exclusiveA);
        FileUtils.writeUtf8String("am", exclusiveAMerge);
        FileUtils.writeUtf8String("ae", exclusiveAEdit);
        FileUtils.writeUtf8String("ab", sharedAB);
        FileUtils.writeUtf8String("b", exclusiveB);

        // Both accounts joined the same channel + merge group and saved identical message IDs.
        deletedDao.insert(deletedRow(accountA, channelId, 10, exclusiveA.getAbsolutePath()));
        deletedDao.insert(deletedRow(accountA, channelId, 11, sharedAB.getAbsolutePath()));
        deletedDao.insert(deletedRow(accountA, mergeGroupId, 12, exclusiveAMerge.getAbsolutePath()));
        editedDao.insert(editedRow(1L, accountA, channelId, 10, exclusiveAEdit.getAbsolutePath()));
        editedDao.insert(editedRow(2L, accountA, mergeGroupId, 12, null));

        deletedDao.insert(deletedRow(accountB, channelId, 10, exclusiveB.getAbsolutePath()));
        deletedDao.insert(deletedRow(accountB, channelId, 11, sharedAB.getAbsolutePath()));
        deletedDao.insert(deletedRow(accountB, mergeGroupId, 12, exclusiveB.getAbsolutePath()));
        editedDao.insert(editedRow(3L, accountB, channelId, 10, exclusiveB.getAbsolutePath()));
        editedDao.insert(editedRow(4L, accountB, mergeGroupId, 12, null));

        AtomicReference<Boolean> callbackOutcome = new AtomicReference<>();
        controller.deleteCurrent(accountA, channelId, mergeGroupId, callbackOutcome::set);

        assertEquals(Boolean.TRUE, callbackOutcome.get());
        // Account A rows in both primary and merge dialogs are gone.
        assertEquals(0, deletedDao.countByDialog(accountA, channelId));
        assertEquals(0, deletedDao.countByDialog(accountA, mergeGroupId));
        assertFalse(editedDao.hasAnyRevisions(accountA, channelId, 10));
        assertFalse(editedDao.hasAnyRevisions(accountA, mergeGroupId, 12));

        // Account B rows in BOTH dialogs remain completely untouched!
        assertEquals(2, deletedDao.countByDialog(accountB, channelId));
        assertEquals(1, deletedDao.countByDialog(accountB, mergeGroupId));
        assertTrue(editedDao.hasAnyRevisions(accountB, channelId, 10));
        assertTrue(editedDao.hasAnyRevisions(accountB, mergeGroupId, 12));

        // Account A's unreferenced files are deleted; Account B's and shared files survive!
        assertFalse("Account A exclusive file should be cleaned up", exclusiveA.exists());
        assertFalse("Account A merge exclusive file should be cleaned up", exclusiveAMerge.exists());
        assertFalse("Account A edit exclusive file should be cleaned up", exclusiveAEdit.exists());
        assertTrue("Shared file still referenced by Account B MUST NOT be deleted", sharedAB.exists());
        assertTrue("Account B exclusive file MUST NOT be deleted", exclusiveB.exists());
    }

    @Test
    public void deleteMessagesCollectsAttachmentsBeforeDeletionAndIsolatesEditedHistoryByAccount() throws Exception {
        File ownedDir = tempFolder.newFolder("Saved Attachments");
        InMemoryDeletedDao deletedDao = new InMemoryDeletedDao();
        InMemoryEditedDao editedDao = new InMemoryEditedDao();
        MessageHistoryController controller = MessageHistoryController.createForTesting(deletedDao, editedDao, () -> ownedDir);

        long accountA = 1001L;
        long accountB = 2002L;
        long channelId = -100777L;

        File fileADeleted = new File(ownedDir, "a_del_42.jpg");
        File fileAEdited = new File(ownedDir, "a_edit_42.jpg");
        File fileBShared = new File(ownedDir, "shared_42.jpg");
        FileUtils.writeUtf8String("d", fileADeleted);
        FileUtils.writeUtf8String("e", fileAEdited);
        FileUtils.writeUtf8String("s", fileBShared);

        deletedDao.insert(deletedRow(accountA, channelId, 42, fileADeleted.getAbsolutePath()));
        editedDao.insert(editedRow(10L, accountA, channelId, 42, fileAEdited.getAbsolutePath()));
        deletedDao.insert(deletedRow(accountA, channelId, 43, fileBShared.getAbsolutePath()));

        deletedDao.insert(deletedRow(accountB, channelId, 42, fileBShared.getAbsolutePath()));
        editedDao.insert(editedRow(11L, accountB, channelId, 42, fileBShared.getAbsolutePath()));

        controller.deleteMessages(accountA, channelId, Arrays.asList(42, 43));

        // Account A's deleted and edited rows for 42 & 43 are gone; exclusive files are unlinked.
        assertEquals(0, deletedDao.countByDialog(accountA, channelId));
        assertFalse(editedDao.hasAnyRevisions(accountA, channelId, 42));
        assertFalse("Attachment collected BEFORE DB delete must be cleaned up", fileADeleted.exists());
        assertFalse("Edited revision attachment must be cleaned up", fileAEdited.exists());

        // Account B's deleted + edited rows for message 42 and shared attachment survive!
        assertEquals(1, deletedDao.countByDialog(accountB, channelId));
        assertTrue(editedDao.hasAnyRevisions(accountB, channelId, 42));
        assertTrue("Shared attachment still referenced by Account B must survive", fileBShared.exists());
    }

    @Test
    public void deleteRevisionAndZeroUserIdGuardsEnforceAccountBoundaries() throws Exception {
        File ownedDir = tempFolder.newFolder("Saved Attachments");
        InMemoryDeletedDao deletedDao = new InMemoryDeletedDao();
        InMemoryEditedDao editedDao = new InMemoryEditedDao();
        MessageHistoryController controller = MessageHistoryController.createForTesting(deletedDao, editedDao, () -> ownedDir);

        long accountA = 1001L;
        long accountB = 2002L;
        long channelId = -100333L;

        File fileB = new File(ownedDir, "rev_b.jpg");
        FileUtils.writeUtf8String("revb", fileB);
        editedDao.insert(editedRow(99L, accountB, channelId, 5, fileB.getAbsolutePath()));
        deletedDao.insert(deletedRow(accountB, channelId, 5, fileB.getAbsolutePath()));

        // Account A cannot delete Account B's revision even if it passes Account B's fakeId.
        controller.deleteRevision(accountA, 99L);
        assertTrue(editedDao.hasAnyRevisions(accountB, channelId, 5));
        assertTrue(fileB.exists());

        // Uninitialized userId == 0 must be a complete no-op for all destructive calls.
        controller.delete(0L, channelId, 5);
        controller.deleteMessages(0L, channelId, Collections.singletonList(5));
        controller.deleteRevision(0L, 99L);
        controller.deleteCurrent(0L, channelId, 0L, null);
        assertEquals(1, deletedDao.countByDialog(accountB, channelId));
        assertTrue(editedDao.hasAnyRevisions(accountB, channelId, 5));
        assertTrue(fileB.exists());

        // Account B deletes its revision; file STILL survives because DeletedMessage still references it.
        controller.deleteRevision(accountB, 99L);
        assertFalse(editedDao.hasAnyRevisions(accountB, channelId, 5));
        assertTrue("File still referenced by DeletedMessage must not be deleted", fileB.exists());

        // Now Account B deletes the DeletedMessage too -> last reference gone -> file deleted!
        controller.delete(accountB, channelId, 5);
        assertEquals(0, deletedDao.countByDialog(accountB, channelId));
        assertFalse("Unreferenced file must be cleaned up after final reference is removed", fileB.exists());
        assertNotNull(deletedDao);
    }

    @Test
    public void cleanupNeverDeletesOriginalTelegramMediaOrPathsOutsideOwnedAttachmentsDir() throws Exception {
        File ownedDir = tempFolder.newFolder("Saved Attachments");
        File siblingPrefixDir = tempFolder.newFolder("Saved Attachments_extra");
        File telegramMediaDir = tempFolder.newFolder("Telegram Images");

        File telegramOriginal = new File(telegramMediaDir, "normal_photo.jpg");
        File siblingFile = new File(siblingPrefixDir, "other.jpg");
        File traversalTarget = new File(telegramMediaDir, "traversal.jpg");
        File nomedia = new File(ownedDir, ".nomedia");
        File ownedCopy = new File(ownedDir, "copied@abc123.jpg");
        FileUtils.writeUtf8String("orig", telegramOriginal);
        FileUtils.writeUtf8String("sib", siblingFile);
        FileUtils.writeUtf8String("trav", traversalTarget);
        FileUtils.writeUtf8String("", nomedia);
        FileUtils.writeUtf8String("copy", ownedCopy);

        // Verify pure ownership helper directly on tricky boundary cases.
        assertTrue(HistoryMediaUtils.isOwnedAttachmentFile(ownedCopy, ownedDir));
        assertFalse(HistoryMediaUtils.isOwnedAttachmentFile(telegramOriginal, ownedDir));
        assertFalse(HistoryMediaUtils.isOwnedAttachmentFile(siblingFile, ownedDir));
        assertFalse(HistoryMediaUtils.isOwnedAttachmentFile(nomedia, ownedDir));
        assertFalse(HistoryMediaUtils.isOwnedAttachmentFile(ownedDir, ownedDir));
        File dotDotEscape = new File(ownedDir, "../Telegram Images/traversal.jpg");
        assertFalse(HistoryMediaUtils.isOwnedAttachmentFile(dotDotEscape, ownedDir));
        assertFalse(HistoryMediaUtils.isOwnedAttachmentFile(ownedCopy, null));

        InMemoryDeletedDao deletedDao = new InMemoryDeletedDao();
        InMemoryEditedDao editedDao = new InMemoryEditedDao();
        MessageHistoryController controller = MessageHistoryController.createForTesting(deletedDao, editedDao, () -> ownedDir);

        long userId = 3003L;
        long dialogId = -100555L;
        // Edit-only history revision referencing Telegram's normal media file (sameMedia == true).
        editedDao.insert(editedRow(1L, userId, dialogId, 100, telegramOriginal.getAbsolutePath()));
        // Prefix collision, path traversal, and .nomedia must also never be deleted.
        editedDao.insert(editedRow(2L, userId, dialogId, 101, siblingFile.getAbsolutePath()));
        editedDao.insert(editedRow(3L, userId, dialogId, 102, dotDotEscape.getPath()));
        deletedDao.insert(deletedRow(userId, dialogId, 103, nomedia.getAbsolutePath()));
        // Owned attachment copy SHOULD be deleted once DB rows are removed.
        deletedDao.insert(deletedRow(userId, dialogId, 104, ownedCopy.getAbsolutePath()));

        controller.deleteCurrent(userId, dialogId, 0L, null);

        assertEquals(0, deletedDao.countByDialog(userId, dialogId));
        assertFalse(editedDao.hasAnyRevisions(userId, dialogId, 100));
        assertTrue("Original Telegram media referenced by edit-only history MUST survive", telegramOriginal.exists());
        assertTrue("Sibling directory with same prefix MUST NOT be treated as owned", siblingFile.exists());
        assertTrue("Path traversal target outside attachments root MUST survive", traversalTarget.exists());
        assertTrue(".nomedia sentinel MUST survive", nomedia.exists());
        assertFalse("Unreferenced owned copy inside Saved Attachments should be cleaned up", ownedCopy.exists());

        // Fail-closed: when no attachments root is configured, even owned files are never unlinked.
        File failClosedFile = new File(ownedDir, "fail_closed@111111.jpg");
        FileUtils.writeUtf8String("keep", failClosedFile);
        deletedDao.insert(deletedRow(userId, dialogId, 105, failClosedFile.getAbsolutePath()));
        MessageHistoryController failClosedController = MessageHistoryController.createForTesting(deletedDao, editedDao);
        failClosedController.delete(userId, dialogId, 105);
        assertEquals(0, deletedDao.countByDialog(userId, dialogId));
        assertTrue("Fail-closed controller without attachments root must not unlink files", failClosedFile.exists());
    }

    @Test
    public void deleteCurrentRunsOffCallerThreadInTransactionAndBatchesReferenceChecks() throws Exception {
        File ownedDir = tempFolder.newFolder("Saved Attachments Batch");
        InMemoryDeletedDao deletedDao = new InMemoryDeletedDao();
        InMemoryEditedDao editedDao = new InMemoryEditedDao();
        AtomicInteger transactionCount = new AtomicInteger(0);
        AtomicReference<Thread> executionThread = new AtomicReference<>();
        ExecutorService backgroundExecutor = Executors.newSingleThreadExecutor();
        try {
            MessageHistoryController controller = MessageHistoryController.createForTesting(
                    deletedDao,
                    editedDao,
                    () -> ownedDir,
                    work -> {
                        transactionCount.incrementAndGet();
                        work.run();
                    },
                    work -> backgroundExecutor.execute(() -> {
                        executionThread.set(Thread.currentThread());
                        work.run();
                    })
            );

            long accountA = 4001L;
            long accountB = 4002L;
            long channelId = -100888L;

            // Seed 1,000 unique owned attachment paths (plus 1 shared with Account B) to prove batching.
            File sharedFile = new File(ownedDir, "batch_shared.jpg");
            FileUtils.writeUtf8String("shared", sharedFile);
            deletedDao.insert(deletedRow(accountA, channelId, 0, sharedFile.getAbsolutePath()));
            deletedDao.insert(deletedRow(accountB, channelId, 0, sharedFile.getAbsolutePath()));

            File firstExclusive = new File(ownedDir, "batch_0001.jpg");
            FileUtils.writeUtf8String("first", firstExclusive);
            deletedDao.insert(deletedRow(accountA, channelId, 1, firstExclusive.getAbsolutePath()));
            for (int i = 2; i < 1000; i++) {
                // Non-existent files inside ownedDir still go through batched reference checks cleanly.
                deletedDao.insert(deletedRow(accountA, channelId, i,
                        new File(ownedDir, "batch_" + i + ".jpg").getAbsolutePath()));
            }

            CountDownLatch done = new CountDownLatch(1);
            AtomicReference<Boolean> asyncOutcome = new AtomicReference<>();
            controller.deleteCurrent(accountA, channelId, 0L, success -> {
                asyncOutcome.set(success);
                done.countDown();
            });
            assertTrue("Async deleteCurrent must finish promptly", done.await(5, TimeUnit.SECONDS));
            assertEquals(Boolean.TRUE, asyncOutcome.get());

            assertNotNull(executionThread.get());
            assertFalse("deleteCurrent must run off the caller/UI thread",
                    executionThread.get() == Thread.currentThread());
            assertEquals("DB deletions must be coordinated inside a transaction", 1, transactionCount.get());
            assertEquals("Per-path count queries must NOT be used during cleanup",
                    0, deletedDao.perPathCountCalls.get());
            assertEquals("Per-path count queries must NOT be used during cleanup",
                    0, editedDao.perPathCountCalls.get());
            int expectedBatches = (1000 + MessageHistoryController.MEDIA_PATH_QUERY_BATCH_SIZE - 1)
                    / MessageHistoryController.MEDIA_PATH_QUERY_BATCH_SIZE;
            assertEquals("1,000 paths must be checked in ceil(1000/400)=3 batches per table",
                    expectedBatches, deletedDao.batchRefCalls.get());
            assertEquals("1,000 paths must be checked in ceil(1000/400)=3 batches per table",
                    expectedBatches, editedDao.batchRefCalls.get());
            assertFalse("Unreferenced owned file must be deleted", firstExclusive.exists());
            assertTrue("Shared owned file still referenced by Account B must survive", sharedFile.exists());
            assertEquals(0, deletedDao.countByDialog(accountA, channelId));
            assertEquals(1, deletedDao.countByDialog(accountB, channelId));
        } finally {
            backgroundExecutor.shutdownNow();
        }

        // SaveDeletedPreferences must never block main thread or storageQueue with CountDownLatch.
        assertFalse(SaveDeletedPreferences.shouldBlockForStorageUserLookup(true, false));
        assertFalse(SaveDeletedPreferences.shouldBlockForStorageUserLookup(false, true));
        assertTrue(SaveDeletedPreferences.shouldBlockForStorageUserLookup(false, false));
    }

    @Test
    public void deleteArchivedAndDecideServerRpcRunsOffMainThreadAndHandlesLiveArchivedMixedAndErrorCases() throws Exception {
        File ownedDir = tempFolder.newFolder("Saved Attachments AsyncDelete");
        InMemoryDeletedDao deletedDao = new InMemoryDeletedDao();
        InMemoryEditedDao editedDao = new InMemoryEditedDao();
        Thread simulatedMainThread = Thread.currentThread();
        deletedDao.forbiddenMainThread = simulatedMainThread;

        ExecutorService bgExecutor = Executors.newSingleThreadExecutor();
        try {
            MessageHistoryController controller = MessageHistoryController.createForTesting(
                    deletedDao,
                    editedDao,
                    () -> ownedDir,
                    Runnable::run,
                    bgExecutor::execute
            );

            long accountA = 7001L;
            long accountB = 7002L;
            long dialogId = -100777L;

            // Seed one archived deleted message (200) for Account A with an exclusive attachment,
            // plus one shared attachment referenced by Account B.
            File exclusiveFile = new File(ownedDir, "archived_200.jpg");
            FileUtils.writeUtf8String("archived", exclusiveFile);
            deletedDao.insert(deletedRow(accountA, dialogId, 200, exclusiveFile.getAbsolutePath()));

            File sharedFile = new File(ownedDir, "archived_shared.jpg");
            FileUtils.writeUtf8String("shared", sharedFile);
            deletedDao.insert(deletedRow(accountA, dialogId, 201, sharedFile.getAbsolutePath()));
            deletedDao.insert(deletedRow(accountB, dialogId, 201, sharedFile.getAbsolutePath()));

            // 1. Live message (100, not in archive) with keepLocally=false -> must NOT touch DAO on main thread
            //    and must decide shouldSendServerRpc=true.
            CountDownLatch liveLatch = new CountDownLatch(1);
            AtomicReference<Boolean> liveSendRpc = new AtomicReference<>();
            controller.deleteArchivedAndDecideServerRpcAsync(
                    accountA, dialogId,
                    Collections.singletonList(100),
                    Collections.singletonList(100),
                    Runnable::run,
                    send -> {
                        liveSendRpc.set(send);
                        liveLatch.countDown();
                    }
            );
            assertTrue(liveLatch.await(5, TimeUnit.SECONDS));
            assertEquals("Live message must still send server delete RPC", Boolean.TRUE, liveSendRpc.get());

            // 2. Purely archived deleted message (200) -> removes Room row & exclusive file, skips server RPC.
            CountDownLatch archivedLatch = new CountDownLatch(1);
            AtomicReference<Boolean> archivedSendRpc = new AtomicReference<>();
            controller.deleteArchivedAndDecideServerRpcAsync(
                    accountA, dialogId,
                    Arrays.asList(200, 200), // duplicate IDs must still be recognized as fully archived
                    Collections.singletonList(200),
                    Runnable::run,
                    send -> {
                        archivedSendRpc.set(send);
                        archivedLatch.countDown();
                    }
            );
            assertTrue(archivedLatch.await(5, TimeUnit.SECONDS));
            assertEquals("Archived-only message must skip unnecessary server RPC", Boolean.FALSE, archivedSendRpc.get());
            assertNull("Archived message row must be removed for Account A", deletedDao.getMessage(accountA, dialogId, 200));
            assertFalse("Exclusive archived attachment must be deleted", exclusiveFile.exists());

            // 3. Mixed selection (live 101 + archived 201) -> deletes Account A's archived row, preserves Account B's
            //    row & shared attachment, and STILL sends server delete RPC for live message 101.
            CountDownLatch mixedLatch = new CountDownLatch(1);
            AtomicReference<Boolean> mixedSendRpc = new AtomicReference<>();
            controller.deleteArchivedAndDecideServerRpcAsync(
                    accountA, dialogId,
                    Arrays.asList(101, 201),
                    Arrays.asList(101, 201),
                    Runnable::run,
                    send -> {
                        mixedSendRpc.set(send);
                        mixedLatch.countDown();
                    }
            );
            assertTrue(mixedLatch.await(5, TimeUnit.SECONDS));
            assertEquals("Mixed selection with live message must send server RPC", Boolean.TRUE, mixedSendRpc.get());
            assertNull(deletedDao.getMessage(accountA, dialogId, 201));
            assertNotNull("Account B's archived row must remain untouched", deletedDao.getMessage(accountB, dialogId, 201));
            assertTrue("Shared attachment still referenced by Account B must survive", sharedFile.exists());

            // 4. Bulk (>400 IDs) lookup batches cleanly without hitting SQLite's 999-parameter cap.
            List<Integer> bulkIds = new ArrayList<>();
            for (int i = 1; i <= 850; i++) {
                bulkIds.add(10_000 + i);
            }
            deletedDao.existingQueryCalls.set(0);
            CountDownLatch bulkLatch = new CountDownLatch(1);
            AtomicReference<Boolean> bulkSendRpc = new AtomicReference<>();
            controller.deleteArchivedAndDecideServerRpcAsync(
                    accountA, dialogId, bulkIds, bulkIds, Runnable::run,
                    send -> {
                        bulkSendRpc.set(send);
                        bulkLatch.countDown();
                    }
            );
            assertTrue(bulkLatch.await(5, TimeUnit.SECONDS));
            assertEquals(Boolean.TRUE, bulkSendRpc.get());
            int expectedBulkBatches = (850 + MessageHistoryController.MEDIA_PATH_QUERY_BATCH_SIZE - 1)
                    / MessageHistoryController.MEDIA_PATH_QUERY_BATCH_SIZE;
            assertEquals("850 IDs must be queried in 3 chunks of <=400",
                    expectedBulkBatches, deletedDao.existingQueryCalls.get());

            // 5. Unexpected archive read exception must fail open (still send server delete RPC).
            deletedDao.failExistingQuery = true;
            CountDownLatch errLatch = new CountDownLatch(1);
            AtomicReference<Boolean> errSendRpc = new AtomicReference<>();
            controller.deleteArchivedAndDecideServerRpcAsync(
                    accountA, dialogId,
                    Collections.singletonList(300),
                    Collections.singletonList(300),
                    Runnable::run,
                    send -> {
                        errSendRpc.set(send);
                        errLatch.countDown();
                    }
            );
            assertTrue(errLatch.await(5, TimeUnit.SECONDS));
            assertEquals("Archive read error must fail open so live delete RPC is never dropped",
                    Boolean.TRUE, errSendRpc.get());
        } finally {
            bgExecutor.shutdownNow();
        }
    }

    @Test
    public void cleanupIncludesOwnedHqThumbPathsAndRespectsCrossColumnAndCrossAccountReferences() throws Exception {
        File ownedDir = tempFolder.newFolder("Saved Attachments Thumbs");
        File externalDir = tempFolder.newFolder("External Thumbs");
        InMemoryDeletedDao deletedDao = new InMemoryDeletedDao();
        InMemoryEditedDao editedDao = new InMemoryEditedDao();
        MessageHistoryController controller = MessageHistoryController.createForTesting(deletedDao, editedDao, () -> ownedDir);

        long accountA = 5001L;
        long accountB = 5002L;
        long dialogId = -100112233L;
        long mergeDialogId = -445566L;

        File ownedDelThumb = new File(ownedDir, "video_del_thumb@aaa.jpg");
        File ownedMsgThumb = new File(ownedDir, "video_msgs_thumb@bbb.jpg");
        File ownedRevThumb = new File(ownedDir, "video_rev_thumb@ccc.jpg");
        File ownedCurrThumb = new File(ownedDir, "video_curr_thumb@ddd.jpg");
        File ownedMergeThumb = new File(ownedDir, "video_merge_thumb@eee.jpg");
        File sharedAccountThumb = new File(ownedDir, "video_shared_acct@fff.jpg");
        File crossColumnShared = new File(ownedDir, "video_cross_col@ggg.jpg");
        File externalThumb = new File(externalDir, "telegram_thumb.jpg");
        for (File f : new File[]{ownedDelThumb, ownedMsgThumb, ownedRevThumb, ownedCurrThumb,
                ownedMergeThumb, sharedAccountThumb, crossColumnShared, externalThumb}) {
            FileUtils.writeUtf8String("thumb", f);
        }

        // 1. delete(userId, dialogId, msgId) cleans up owned hqThumbPath.
        deletedDao.insert(deletedRowWithThumb(accountA, dialogId, 1, null, ownedDelThumb.getAbsolutePath()));
        controller.delete(accountA, dialogId, 1);
        assertFalse("Owned hqThumbPath must be cleaned up on single delete", ownedDelThumb.exists());

        // 2. deleteMessages cleans up owned hqThumbPath while protecting cross-account & cross-column refs.
        deletedDao.insert(deletedRowWithThumb(accountA, dialogId, 2, null, ownedMsgThumb.getAbsolutePath()));
        deletedDao.insert(deletedRowWithThumb(accountA, dialogId, 3, null, sharedAccountThumb.getAbsolutePath()));
        deletedDao.insert(deletedRowWithThumb(accountB, dialogId, 3, null, sharedAccountThumb.getAbsolutePath()));
        // Account A row 4 has path in hqThumbPath; Account B row 4 references the exact same file in mediaPath!
        deletedDao.insert(deletedRowWithThumb(accountA, dialogId, 4, null, crossColumnShared.getAbsolutePath()));
        editedDao.insert(editedRowWithThumb(70L, accountB, dialogId, 4, crossColumnShared.getAbsolutePath(), null));
        controller.deleteMessages(accountA, dialogId, Arrays.asList(2, 3, 4));
        assertFalse("Exclusive owned hqThumbPath must be cleaned up on deleteMessages", ownedMsgThumb.exists());
        assertTrue("Cross-account shared hqThumbPath MUST survive", sharedAccountThumb.exists());
        assertTrue("Path still referenced in editedmessage.mediaPath MUST survive", crossColumnShared.exists());

        // 3. deleteRevision cleans up owned hqThumbPath.
        editedDao.insert(editedRowWithThumb(80L, accountA, dialogId, 5, null, ownedRevThumb.getAbsolutePath()));
        controller.deleteRevision(accountA, 80L);
        assertFalse("Owned hqThumbPath must be cleaned up on deleteRevision", ownedRevThumb.exists());

        // 4. deleteCurrent cleans up owned hqThumbPath across primary & merge dialogs, never external paths.
        deletedDao.insert(deletedRowWithThumb(accountA, dialogId, 6, null, ownedCurrThumb.getAbsolutePath()));
        editedDao.insert(editedRowWithThumb(81L, accountA, mergeDialogId, 7, null, ownedMergeThumb.getAbsolutePath()));
        deletedDao.insert(deletedRowWithThumb(accountA, dialogId, 8, null, externalThumb.getAbsolutePath()));
        AtomicReference<Boolean> currOutcome = new AtomicReference<>();
        controller.deleteCurrent(accountA, dialogId, mergeDialogId, currOutcome::set);
        assertEquals(Boolean.TRUE, currOutcome.get());
        assertFalse("Primary dialog owned hqThumbPath must be cleaned up on deleteCurrent", ownedCurrThumb.exists());
        assertFalse("Merge dialog owned hqThumbPath must be cleaned up on deleteCurrent", ownedMergeThumb.exists());
        assertTrue("External hqThumbPath outside Saved Attachments MUST survive", externalThumb.exists());
    }

    @Test
    public void deleteCurrentReportsFailureOnTransactionErrorOrZeroUserIdWithoutUnlinkingFiles() throws Exception {
        File ownedDir = tempFolder.newFolder("Saved Attachments Failure");
        InMemoryDeletedDao deletedDao = new InMemoryDeletedDao();
        InMemoryEditedDao editedDao = new InMemoryEditedDao();

        File ownedFile = new File(ownedDir, "must_survive_tx_failure.jpg");
        FileUtils.writeUtf8String("keep", ownedFile);
        long userId = 6001L;
        long dialogId = -100666L;
        deletedDao.insert(deletedRow(userId, dialogId, 1, ownedFile.getAbsolutePath()));

        // Simulate DB transaction throwing RuntimeException (e.g., disk full / SQLite failure).
        MessageHistoryController failingController = MessageHistoryController.createForTesting(
                deletedDao,
                editedDao,
                () -> ownedDir,
                work -> {
                    throw new IllegalStateException("simulated database failure");
                },
                Runnable::run
        );
        AtomicReference<Boolean> failedOutcome = new AtomicReference<>();
        failingController.deleteCurrent(userId, dialogId, 0L, failedOutcome::set);
        assertEquals("Failed DB transaction MUST report false to callback",
                Boolean.FALSE, failedOutcome.get());
        assertEquals("Rows must remain intact when transaction fails",
                1, deletedDao.countByDialog(userId, dialogId));
        assertTrue("Owned attachment must NOT be unlinked when DB transaction fails", ownedFile.exists());

        // Uninitialized userId == 0 must report false immediately without touching rows or files.
        AtomicReference<Boolean> zeroUserOutcome = new AtomicReference<>();
        failingController.deleteCurrent(0L, dialogId, 0L, zeroUserOutcome::set);
        assertEquals("userId == 0 MUST report false to callback", Boolean.FALSE, zeroUserOutcome.get());
        assertEquals(1, deletedDao.countByDialog(userId, dialogId));
        assertTrue(ownedFile.exists());
    }

    @Test
    public void mergedDialogDeletedLookupStrictlyScopesByDialogIdentityAndNeverMisMarksSupergroupMessage() {
        long supergroupId = -1001234567890L;
        long basicGroupId = -7654321L;
        record FakeMessage(long dialogId, int id, String label) {
        }

        // Supergroup (messagesDict[0]) has msg #42; legacy basic group (messagesDict[1]) does NOT have msg #42 loaded.
        FakeMessage superMsg42 = new FakeMessage(supergroupId, 42, "supergroup-42");
        FakeMessage basicMsg77 = new FakeMessage(basicGroupId, 77, "basic-77");
        Map<Integer, FakeMessage> primaryDict = Collections.singletonMap(42, superMsg42);
        Map<Integer, FakeMessage> mergedDict = Collections.singletonMap(77, basicMsg77);

        // 1. Explicit delete notification for legacy basic group (mid=42 unloaded) MUST NOT fall back to supergroup #42!
        DeletedMessageLookup.Match<FakeMessage> unloadedBasicMatch = DeletedMessageLookup.resolveMessage(
                supergroupId, basicGroupId, true, basicGroupId, 42,
                primaryDict::get, mergedDict::get, FakeMessage::dialogId
        );
        assertNull("Unloaded legacy basic-group message MUST NOT cross-match supergroup message with same ID",
                unloadedBasicMatch);

        // 2. Explicit delete notification for legacy basic group (mid=77 loaded) matches ONLY the legacy message.
        DeletedMessageLookup.Match<FakeMessage> loadedBasicMatch = DeletedMessageLookup.resolveMessage(
                supergroupId, basicGroupId, true, basicGroupId, 77,
                primaryDict::get, mergedDict::get, FakeMessage::dialogId
        );
        assertNotNull(loadedBasicMatch);
        assertSame(basicMsg77, loadedBasicMatch.message());
        assertEquals(basicGroupId, loadedBasicMatch.effectiveDialogId());

        // 3. Explicit delete notification for supergroup (mid=77 unloaded) MUST NOT cross-match basic group #77.
        DeletedMessageLookup.Match<FakeMessage> unloadedSuperMatch = DeletedMessageLookup.resolveMessage(
                supergroupId, basicGroupId, true, supergroupId, 77,
                primaryDict::get, mergedDict::get, FakeMessage::dialogId
        );
        assertNull("Unloaded supergroup message MUST NOT cross-match legacy basic-group message",
                unloadedSuperMatch);

        // 4. Explicit delete notification for supergroup (mid=42 loaded) matches ONLY the supergroup message.
        DeletedMessageLookup.Match<FakeMessage> loadedSuperMatch = DeletedMessageLookup.resolveMessage(
                supergroupId, basicGroupId, true, supergroupId, 42,
                primaryDict::get, mergedDict::get, FakeMessage::dialogId
        );
        assertNotNull(loadedSuperMatch);
        assertSame(superMsg42, loadedSuperMatch.message());
        assertEquals(supergroupId, loadedSuperMatch.effectiveDialogId());

        // 5. Unknown-source non-channel update (eventDialogId == 0) in a migrated supergroup MUST NEVER
        //    touch supergroup messagesDict[0], and may only match non-channel legacy messagesDict[1].
        assertNull("Unknown-source non-channel delete must not mark supergroup channel message #42",
                DeletedMessageLookup.resolveMessage(
                        supergroupId, basicGroupId, true, 0L, 42,
                        primaryDict::get, mergedDict::get, FakeMessage::dialogId
                ));
        DeletedMessageLookup.Match<FakeMessage> unknownMergedMatch = DeletedMessageLookup.resolveMessage(
                supergroupId, basicGroupId, true, 0L, 77,
                primaryDict::get, mergedDict::get, FakeMessage::dialogId
        );
        assertNotNull(unknownMergedMatch);
        assertSame(basicMsg77, unknownMergedMatch.message());
        assertEquals(basicGroupId, unknownMergedMatch.effectiveDialogId());

        // 6. Regular non-channel chat handles eventDialogId == 0 against primaryDict and rejects unrelated dialogs.
        long privateChatId = 99999L;
        FakeMessage pmMsg5 = new FakeMessage(privateChatId, 5, "pm-5");
        Map<Integer, FakeMessage> pmDict = Collections.singletonMap(5, pmMsg5);
        DeletedMessageLookup.Match<FakeMessage> pmUnknownMatch = DeletedMessageLookup.resolveMessage(
                privateChatId, 0L, false, 0L, 5,
                pmDict::get, id -> null, FakeMessage::dialogId
        );
        assertNotNull(pmUnknownMatch);
        assertSame(pmMsg5, pmUnknownMatch.message());
        assertEquals(privateChatId, pmUnknownMatch.effectiveDialogId());

        assertNull("Unrelated dialog notification must be ignored",
                DeletedMessageLookup.resolveMessage(
                        privateChatId, 0L, false, 88888L, 5,
                        pmDict::get, id -> null, FakeMessage::dialogId
                ));
    }

    @Test
    public void deletedMessageReactionsAreRemovedAcrossSingleBatchAndMergeDeletesWithinAccountScope() {
        InMemoryDeletedDao deletedDao = new InMemoryDeletedDao();
        InMemoryEditedDao editedDao = new InMemoryEditedDao();
        MessageHistoryController controller = MessageHistoryController.createForTesting(deletedDao, editedDao);

        long accountA = 7001L;
        long accountB = 7002L;
        long primaryDialog = -100777888L;
        long mergeDialog = -334455L;

        DeletedMessageReaction rA1 = new DeletedMessageReaction();
        rA1.emoticon = "\uD83D\uDC4D";
        DeletedMessageReaction rA2 = new DeletedMessageReaction();
        rA2.emoticon = "\u2764\uFE0F";
        DeletedMessageReaction rA3 = new DeletedMessageReaction();
        rA3.emoticon = "\uD83D\uDD25";
        DeletedMessageReaction rB1 = new DeletedMessageReaction();
        rB1.emoticon = "\u2728";

        deletedDao.insertWithReactions(deletedRow(accountA, primaryDialog, 1, null), Collections.singletonList(rA1));
        deletedDao.insertWithReactions(deletedRow(accountA, primaryDialog, 2, null), Collections.singletonList(rA2));
        deletedDao.insertWithReactions(deletedRow(accountA, mergeDialog, 3, null), Collections.singletonList(rA3));
        deletedDao.insertWithReactions(deletedRow(accountB, primaryDialog, 1, null), Collections.singletonList(rB1));

        controller.delete(accountA, primaryDialog, 1);
        assertEquals(0, deletedDao.countOrphanedReactions());
        assertEquals(3, deletedDao.countAllReactions());

        controller.deleteMessages(accountA, primaryDialog, Collections.singletonList(2));
        assertEquals(0, deletedDao.countOrphanedReactions());
        assertEquals(2, deletedDao.countAllReactions());

        AtomicReference<Boolean> mergedOk = new AtomicReference<>();
        controller.deleteCurrent(accountA, primaryDialog, mergeDialog, mergedOk::set);
        assertEquals(Boolean.TRUE, mergedOk.get());
        assertEquals(0, deletedDao.countOrphanedReactions());
        assertEquals(1, deletedDao.countAllReactions());
        assertEquals(1, deletedDao.getMessage(accountB, primaryDialog, 1).reactions.size());
    }

    private static DeletedMessage deletedRow(long userId, long dialogId, int msgId, String mediaPath) {
        return deletedRowWithThumb(userId, dialogId, msgId, mediaPath, null);
    }

    private static DeletedMessage deletedRowWithThumb(
            long userId, long dialogId, int msgId, String mediaPath, String hqThumbPath
    ) {
        DeletedMessage m = new DeletedMessage();
        m.userId = userId;
        m.dialogId = dialogId;
        m.messageId = msgId;
        m.mediaPath = mediaPath;
        m.hqThumbPath = hqThumbPath;
        return m;
    }

    private static EditedMessage editedRow(long fakeId, long userId, long dialogId, int msgId, String mediaPath) {
        return editedRowWithThumb(fakeId, userId, dialogId, msgId, mediaPath, null);
    }

    private static EditedMessage editedRowWithThumb(
            long fakeId, long userId, long dialogId, int msgId, String mediaPath, String hqThumbPath
    ) {
        EditedMessage e = new EditedMessage();
        e.fakeId = fakeId;
        e.userId = userId;
        e.dialogId = dialogId;
        e.messageId = msgId;
        e.mediaPath = mediaPath;
        e.hqThumbPath = hqThumbPath;
        return e;
    }

    private static final class InMemoryDeletedDao implements DeletedMessageDao {
        private final List<DeletedMessage> rows = new ArrayList<>();
        private final List<DeletedMessageReaction> reactions = new ArrayList<>();
        final AtomicInteger perPathCountCalls = new AtomicInteger(0);
        final AtomicInteger batchRefCalls = new AtomicInteger(0);
        final AtomicInteger existingQueryCalls = new AtomicInteger(0);
        volatile Thread forbiddenMainThread;
        volatile boolean failExistingQuery;
        private long nextFakeId = 1L;
        private long nextReactionId = 1L;

        @Override
        public DeletedMessageFull getMessage(long userId, long dialogId, int messageId) {
            for (DeletedMessage m : rows) {
                if (m.userId == userId && m.dialogId == dialogId && m.messageId == messageId) {
                    return wrap(m);
                }
            }
            return null;
        }

        @Override
        public String getMediaPath(long userId, long dialogId, int messageId) {
            DeletedMessageFull full = getMessage(userId, dialogId, messageId);
            return full != null ? full.message.mediaPath : null;
        }

        @Override
        public String getHqThumbPath(long userId, long dialogId, int messageId) {
            DeletedMessageFull full = getMessage(userId, dialogId, messageId);
            return full != null ? full.message.hqThumbPath : null;
        }

        @Override
        public List<Long> getFakeIdsByMessage(long userId, long dialogId, int msgId) {
            List<Long> out = new ArrayList<>();
            for (DeletedMessage m : rows) {
                if (m.userId == userId && m.dialogId == dialogId && m.messageId == msgId) {
                    out.add(m.fakeId);
                }
            }
            return out;
        }

        @Override
        public List<Long> getFakeIdsByDialog(long userId, long dialogId) {
            List<Long> out = new ArrayList<>();
            for (DeletedMessage m : rows) {
                if (m.userId == userId && m.dialogId == dialogId) {
                    out.add(m.fakeId);
                }
            }
            return out;
        }

        @Override
        public List<Long> getFakeIdsByMessageIds(long userId, long dialogId, List<Integer> messageIds) {
            List<Long> out = new ArrayList<>();
            for (DeletedMessage m : rows) {
                if (m.userId == userId && m.dialogId == dialogId && messageIds.contains(m.messageId)) {
                    out.add(m.fakeId);
                }
            }
            return out;
        }

        @Override
        public List<Long> getFakeIdsByUser(long userId) {
            List<Long> out = new ArrayList<>();
            for (DeletedMessage m : rows) {
                if (m.userId == userId) {
                    out.add(m.fakeId);
                }
            }
            return out;
        }

        @Override
        public List<DeletedMessageFull> getMessages(long userId, long dialogId, long startId, long endId, int limit) {
            return Collections.emptyList();
        }

        @Override
        public List<DeletedMessageFull> getTopicMessages(long userId, long dialogId, long topicId, long startId, long endId, int limit) {
            return Collections.emptyList();
        }

        @Override
        public List<DeletedMessageFull> getThreadMessages(long userId, long dialogId, long threadMessageId, long startId, long endId, int limit) {
            return Collections.emptyList();
        }

        @Override
        public List<DeletedMessageFull> getMessagesGrouped(long userId, long dialogId, long groupedId) {
            return Collections.emptyList();
        }

        @Override
        public List<DeletedMessageFull> getMessagesGroupedIn(long userId, long dialogId, List<Long> groupedIds) {
            return Collections.emptyList();
        }

        @Override
        public List<DeletedMessageFull> getMessagesByDialog(long userId, long dialogId) {
            List<DeletedMessageFull> out = new ArrayList<>();
            for (DeletedMessage m : rows) {
                if (m.userId == userId && m.dialogId == dialogId) {
                    out.add(wrap(m));
                }
            }
            return out;
        }

        @Override
        public List<String> getMediaPathsByDialog(long userId, long dialogId) {
            List<String> out = new ArrayList<>();
            for (DeletedMessage m : rows) {
                if (m.userId == userId && m.dialogId == dialogId && m.mediaPath != null && !m.mediaPath.isEmpty()) {
                    out.add(m.mediaPath);
                }
            }
            return out;
        }

        @Override
        public List<String> getHqThumbPathsByDialog(long userId, long dialogId) {
            List<String> out = new ArrayList<>();
            for (DeletedMessage m : rows) {
                if (m.userId == userId && m.dialogId == dialogId && m.hqThumbPath != null && !m.hqThumbPath.isEmpty()) {
                    out.add(m.hqThumbPath);
                }
            }
            return out;
        }

        @Override
        public List<String> getMediaPathsByUser(long userId) {
            List<String> out = new ArrayList<>();
            for (DeletedMessage m : rows) {
                if (m.userId == userId && m.mediaPath != null && !m.mediaPath.isEmpty()) {
                    out.add(m.mediaPath);
                }
            }
            return out;
        }

        @Override
        public List<String> getHqThumbPathsByUser(long userId) {
            List<String> out = new ArrayList<>();
            for (DeletedMessage m : rows) {
                if (m.userId == userId && m.hqThumbPath != null && !m.hqThumbPath.isEmpty()) {
                    out.add(m.hqThumbPath);
                }
            }
            return out;
        }

        @Override
        public List<String> getMediaPathsByIds(long userId, long dialogId, List<Integer> messageIds) {
            List<String> out = new ArrayList<>();
            for (DeletedMessage m : rows) {
                if (m.userId == userId && m.dialogId == dialogId
                        && messageIds.contains(m.messageId)
                        && m.mediaPath != null && !m.mediaPath.isEmpty()) {
                    out.add(m.mediaPath);
                }
            }
            return out;
        }

        @Override
        public List<String> getHqThumbPathsByIds(long userId, long dialogId, List<Integer> messageIds) {
            List<String> out = new ArrayList<>();
            for (DeletedMessage m : rows) {
                if (m.userId == userId && m.dialogId == dialogId
                        && messageIds.contains(m.messageId)
                        && m.hqThumbPath != null && !m.hqThumbPath.isEmpty()) {
                    out.add(m.hqThumbPath);
                }
            }
            return out;
        }

        @Override
        public int countMediaPathReferences(String mediaPath) {
            perPathCountCalls.incrementAndGet();
            int count = 0;
            for (DeletedMessage m : rows) {
                if (mediaPath != null && mediaPath.equals(m.mediaPath)) {
                    count++;
                }
            }
            return count;
        }

        @Override
        public List<String> getReferencedMediaPaths(List<String> mediaPaths) {
            batchRefCalls.incrementAndGet();
            if (mediaPaths == null || mediaPaths.isEmpty()) {
                return Collections.emptyList();
            }
            Set<String> lookup = new HashSet<>(mediaPaths);
            Set<String> found = new HashSet<>();
            for (DeletedMessage m : rows) {
                if (m.mediaPath != null && lookup.contains(m.mediaPath)) {
                    found.add(m.mediaPath);
                }
            }
            return new ArrayList<>(found);
        }

        @Override
        public List<String> getReferencedHqThumbPaths(List<String> paths) {
            if (paths == null || paths.isEmpty()) {
                return Collections.emptyList();
            }
            Set<String> lookup = new HashSet<>(paths);
            Set<String> found = new HashSet<>();
            for (DeletedMessage m : rows) {
                if (m.hqThumbPath != null && lookup.contains(m.hqThumbPath)) {
                    found.add(m.hqThumbPath);
                }
            }
            return new ArrayList<>(found);
        }

        @Override
        public List<DeletedMessageFull> getLatestMessages(long userId, long dialogId, int limit) {
            return Collections.emptyList();
        }

        @Override
        public List<DeletedMessageFull> getOlderMessagesBefore(long userId, long dialogId, int before, int limit) {
            return Collections.emptyList();
        }

        @Override
        public List<Integer> getExistingMessageIds(long userId, long dialogId, List<Integer> messageIds) {
            if (forbiddenMainThread != null && Thread.currentThread() == forbiddenMainThread) {
                throw new IllegalStateException(
                        "Cannot access database on the main thread since it may potentially lock the UI for a long period of time.");
            }
            existingQueryCalls.incrementAndGet();
            if (failExistingQuery) {
                throw new RuntimeException("Simulated archive query failure");
            }
            List<Integer> out = new ArrayList<>();
            if (messageIds == null || messageIds.isEmpty()) {
                return out;
            }
            Set<Integer> wanted = new HashSet<>(messageIds);
            for (DeletedMessage m : rows) {
                if (m.userId == userId && m.dialogId == dialogId && wanted.contains(m.messageId)) {
                    out.add(m.messageId);
                }
            }
            return out;
        }

        @Override
        public List<DeletedMessageFull> getMessagesByIds(long userId, long dialogId, List<Integer> messageIds) {
            return Collections.emptyList();
        }

        @Override
        public long insert(DeletedMessage msg) {
            if (msg.fakeId == 0L) {
                msg.fakeId = nextFakeId++;
            }
            rows.add(msg);
            return msg.fakeId;
        }

        @Override
        public void insertReaction(DeletedMessageReaction reaction) {
            if (reaction.fakeReactionId == 0L) {
                reaction.fakeReactionId = nextReactionId++;
            }
            reactions.add(reaction);
        }

        @Override
        public int countByDialog(long userId, long dialogId) {
            int count = 0;
            for (DeletedMessage m : rows) {
                if (m.userId == userId && m.dialogId == dialogId) {
                    count++;
                }
            }
            return count;
        }

        @Override
        public int countAll(long userId) {
            int count = 0;
            for (DeletedMessage m : rows) {
                if (m.userId == userId) {
                    count++;
                }
            }
            return count;
        }

        @Override
        public int countDialogs(long userId) {
            return 0;
        }

        @Override
        public int countAllReactions() {
            return reactions.size();
        }

        @Override
        public int countOrphanedReactions() {
            Set<Long> parentIds = new HashSet<>();
            for (DeletedMessage m : rows) {
                parentIds.add(m.fakeId);
            }
            int orphans = 0;
            for (DeletedMessageReaction r : reactions) {
                if (!parentIds.contains(r.deletedMessageId)) {
                    orphans++;
                }
            }
            return orphans;
        }

        @Override
        public boolean exists(long userId, long dialogId, long topicId, int msgId) {
            return getMessage(userId, dialogId, msgId) != null;
        }

        @Override
        public void deleteReactionsByParentFakeIds(long userId, List<Long> parentFakeIds) {
            Set<Long> allowed = new HashSet<>();
            for (DeletedMessage m : rows) {
                if (m.userId == userId && parentFakeIds.contains(m.fakeId)) {
                    allowed.add(m.fakeId);
                }
            }
            reactions.removeIf(r -> allowed.contains(r.deletedMessageId));
        }

        @Override
        public void deleteMessageRow(long userId, long dialogId, int msgId) {
            rows.removeIf(m -> m.userId == userId && m.dialogId == dialogId && m.messageId == msgId);
        }

        @Override
        public void deleteMessageRowsByDialog(long userId, long dialogId) {
            rows.removeIf(m -> m.userId == userId && m.dialogId == dialogId);
        }

        @Override
        public void deleteMessageRowsByIds(long userId, long dialogId, List<Integer> messageIds) {
            rows.removeIf(m -> m.userId == userId && m.dialogId == dialogId && messageIds.contains(m.messageId));
        }

        @Override
        public void deleteMessageRowsByUser(long userId) {
            rows.removeIf(m -> m.userId == userId);
        }

        @Override
        public void updateMediaPathIfEmpty(long userId, long dialogId, int messageId, String newPath) {
        }

        private DeletedMessageFull wrap(DeletedMessage m) {
            DeletedMessageFull full = new DeletedMessageFull();
            full.message = m;
            List<DeletedMessageReaction> matched = new ArrayList<>();
            for (DeletedMessageReaction r : reactions) {
                if (r.deletedMessageId == m.fakeId) {
                    matched.add(r);
                }
            }
            full.reactions = matched;
            return full;
        }
    }

    private static final class InMemoryEditedDao implements EditedMessageDao {
        private final List<EditedMessage> rows = new ArrayList<>();
        final AtomicInteger perPathCountCalls = new AtomicInteger(0);
        final AtomicInteger batchRefCalls = new AtomicInteger(0);

        @Override
        public List<EditedMessage> getAllRevisions(long userId, long dialogId, long messageId) {
            List<EditedMessage> out = new ArrayList<>();
            for (EditedMessage e : rows) {
                if (e.userId == userId && e.dialogId == dialogId && e.messageId == messageId) {
                    out.add(e);
                }
            }
            return out;
        }

        @Override
        public void updateAttachmentForRevisionsBetweenDates(long userId, long dialogId, long messageId, String oldPath, String newPath) {
        }

        @Override
        public EditedMessage getLastRevision(long userId, long dialogId, long messageId) {
            List<EditedMessage> all = getAllRevisions(userId, dialogId, messageId);
            return all.isEmpty() ? null : all.get(all.size() - 1);
        }

        @Override
        public boolean hasAnyRevisions(long userId, long dialogId, long messageId) {
            return !getAllRevisions(userId, dialogId, messageId).isEmpty();
        }

        @Override
        public List<Integer> getEditedMessageIdsByDialog(long userId, long dialogId) {
            Set<Integer> ids = new HashSet<>();
            for (EditedMessage e : rows) {
                if (e.userId == userId && e.dialogId == dialogId) {
                    ids.add(e.messageId);
                }
            }
            return new ArrayList<>(ids);
        }

        @Override
        public List<String> getMediaPathsByDialog(long userId, long dialogId) {
            List<String> out = new ArrayList<>();
            for (EditedMessage e : rows) {
                if (e.userId == userId && e.dialogId == dialogId && e.mediaPath != null && !e.mediaPath.isEmpty()) {
                    out.add(e.mediaPath);
                }
            }
            return out;
        }

        @Override
        public List<String> getHqThumbPathsByDialog(long userId, long dialogId) {
            List<String> out = new ArrayList<>();
            for (EditedMessage e : rows) {
                if (e.userId == userId && e.dialogId == dialogId && e.hqThumbPath != null && !e.hqThumbPath.isEmpty()) {
                    out.add(e.hqThumbPath);
                }
            }
            return out;
        }

        @Override
        public List<String> getMediaPathsByUser(long userId) {
            List<String> out = new ArrayList<>();
            for (EditedMessage e : rows) {
                if (e.userId == userId && e.mediaPath != null && !e.mediaPath.isEmpty()) {
                    out.add(e.mediaPath);
                }
            }
            return out;
        }

        @Override
        public List<String> getHqThumbPathsByUser(long userId) {
            List<String> out = new ArrayList<>();
            for (EditedMessage e : rows) {
                if (e.userId == userId && e.hqThumbPath != null && !e.hqThumbPath.isEmpty()) {
                    out.add(e.hqThumbPath);
                }
            }
            return out;
        }

        @Override
        public List<String> getMediaPathsByIds(long userId, long dialogId, List<Integer> messageIds) {
            List<String> out = new ArrayList<>();
            for (EditedMessage e : rows) {
                if (e.userId == userId && e.dialogId == dialogId
                        && messageIds.contains(e.messageId)
                        && e.mediaPath != null && !e.mediaPath.isEmpty()) {
                    out.add(e.mediaPath);
                }
            }
            return out;
        }

        @Override
        public List<String> getHqThumbPathsByIds(long userId, long dialogId, List<Integer> messageIds) {
            List<String> out = new ArrayList<>();
            for (EditedMessage e : rows) {
                if (e.userId == userId && e.dialogId == dialogId
                        && messageIds.contains(e.messageId)
                        && e.hqThumbPath != null && !e.hqThumbPath.isEmpty()) {
                    out.add(e.hqThumbPath);
                }
            }
            return out;
        }

        @Override
        public int countMediaPathReferences(String mediaPath) {
            perPathCountCalls.incrementAndGet();
            int count = 0;
            for (EditedMessage e : rows) {
                if (mediaPath != null && mediaPath.equals(e.mediaPath)) {
                    count++;
                }
            }
            return count;
        }

        @Override
        public List<String> getReferencedMediaPaths(List<String> mediaPaths) {
            batchRefCalls.incrementAndGet();
            if (mediaPaths == null || mediaPaths.isEmpty()) {
                return Collections.emptyList();
            }
            Set<String> lookup = new HashSet<>(mediaPaths);
            Set<String> found = new HashSet<>();
            for (EditedMessage e : rows) {
                if (e.mediaPath != null && lookup.contains(e.mediaPath)) {
                    found.add(e.mediaPath);
                }
            }
            return new ArrayList<>(found);
        }

        @Override
        public List<String> getReferencedHqThumbPaths(List<String> paths) {
            if (paths == null || paths.isEmpty()) {
                return Collections.emptyList();
            }
            Set<String> lookup = new HashSet<>(paths);
            Set<String> found = new HashSet<>();
            for (EditedMessage e : rows) {
                if (e.hqThumbPath != null && lookup.contains(e.hqThumbPath)) {
                    found.add(e.hqThumbPath);
                }
            }
            return new ArrayList<>(found);
        }

        @Override
        public void deleteByDialog(long userId, long dialogId) {
            rows.removeIf(e -> e.userId == userId && e.dialogId == dialogId);
        }

        @Override
        public void deleteByDialogIdAndMessageIds(long userId, long dialogId, List<Integer> messageIds) {
            rows.removeIf(e -> e.userId == userId && e.dialogId == dialogId && messageIds.contains(e.messageId));
        }

        @Override
        public int deleteByFakeId(long userId, long fakeId) {
            int removed = 0;
            Iterator<EditedMessage> it = rows.iterator();
            while (it.hasNext()) {
                EditedMessage e = it.next();
                if (e.userId == userId && e.fakeId == fakeId) {
                    it.remove();
                    removed++;
                }
            }
            return removed;
        }

        @Override
        public void deleteByUser(long userId) {
            rows.removeIf(e -> e.userId == userId);
        }

        @Override
        public String getMediaPathByFakeId(long userId, long fakeId) {
            for (EditedMessage e : rows) {
                if (e.userId == userId && e.fakeId == fakeId) {
                    return e.mediaPath;
                }
            }
            return null;
        }

        @Override
        public String getHqThumbPathByFakeId(long userId, long fakeId) {
            for (EditedMessage e : rows) {
                if (e.userId == userId && e.fakeId == fakeId) {
                    return e.hqThumbPath;
                }
            }
            return null;
        }

        @Override
        public void insert(EditedMessage revision) {
            rows.add(revision);
        }
    }
}
