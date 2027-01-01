package io.github.chiyomeow.chiyogram.core.database;

import android.content.Context;
import android.database.Cursor;

import androidx.room.Room;
import androidx.sqlite.db.SupportSQLiteDatabase;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import io.github.chiyomeow.chiyogram.core.database.ChiyoDatabase;
import io.github.chiyomeow.chiyogram.core.database.entities.DeletedMessage;
import io.github.chiyomeow.chiyogram.core.database.entities.DeletedMessageFull;
import io.github.chiyomeow.chiyogram.core.database.entities.DeletedMessageReaction;
import io.github.chiyomeow.chiyogram.core.database.entities.EditedMessage;
import io.github.chiyomeow.chiyogram.features.history.MessageHistoryController;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Phase 6A.1 Android Room instrumentation tests verifying transactional cleanup and insertion of
 * {@link DeletedMessageReaction} rows scoped strictly by {@code (userId, dialogId, ...)},
 * including merge-dialog cleanup, cross-account isolation, attachment reference protection, and
 * rollback on mid-transaction failure.
 */
@RunWith(AndroidJUnit4.class)
public class DeletedMessageReactionIntegrityTest {

    private static final long ACCOUNT_A = 11001L;
    private static final long ACCOUNT_B = 22002L;
    private static final long PRIMARY_DIALOG = -1001234567890L;
    private static final long MERGE_DIALOG = -7654321L;
    private static final long OTHER_DIALOG = -100999888777L;

    private Context targetContext;
    private final List<String> createdDbNames = new ArrayList<>();
    private final List<File> createdDirs = new ArrayList<>();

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
        for (File dir : createdDirs) {
            deleteRecursively(dir);
        }
        createdDirs.clear();
    }

    private ChiyoDatabase openFreshDb(String tag) {
        String name = "phase6a1-" + tag + "-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        createdDbNames.add(name);
        targetContext.deleteDatabase(name);
        return ChiyoDatabase.builder(targetContext, name)
                .allowMainThreadQueries()
                .build();
    }

    private File newOwnedAttachmentsDir(String tag) {
        File dir = new File(targetContext.getCacheDir(),
                "phase6a1-att-" + tag + "-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8));
        assertTrue(dir.mkdirs());
        createdDirs.add(dir);
        return dir;
    }

    private MessageHistoryController newController(ChiyoDatabase db, File ownedDir) {
        return MessageHistoryController.createForTesting(
                db.deletedMessageDao(),
                db.editedMessageDao(),
                () -> ownedDir,
                db::runInTransaction,
                Runnable::run
        );
    }

    @Test
    public void singleMessageDeleteRemovesOwnReactionsWithoutTouchingOtherAccountOrDialog() throws Exception {
        ChiyoDatabase db = openFreshDb("single-del");
        File ownedDir = newOwnedAttachmentsDir("single-del");
        MessageHistoryController controller = newController(db, ownedDir);
        try {
            File exclusiveA = writeTempFile(ownedDir, "a_only.jpg", "a");
            File sharedAB = writeTempFile(ownedDir, "shared_ab.jpg", "ab");

            long fakeA42 = insertParentWithReactions(db, ACCOUNT_A, PRIMARY_DIALOG, 42,
                    exclusiveA.getAbsolutePath(), "\uD83D\uDC4D", "\u2764\uFE0F");
            long fakeA43 = insertParentWithReactions(db, ACCOUNT_A, PRIMARY_DIALOG, 43,
                    sharedAB.getAbsolutePath(), "\uD83D\uDD25");
            long fakeAOther = insertParentWithReactions(db, ACCOUNT_A, OTHER_DIALOG, 42,
                    null, "\u2728");
            long fakeB42 = insertParentWithReactions(db, ACCOUNT_B, PRIMARY_DIALOG, 42,
                    sharedAB.getAbsolutePath(), "\uD83D\uDE02", "\uD83C\uDF89");

            assertEquals(6, countAllReactionsRaw(db));
            assertEquals(0, countOrphanedReactionsRaw(db));

            controller.delete(ACCOUNT_A, PRIMARY_DIALOG, 42);

            assertNull(db.deletedMessageDao().getMessage(ACCOUNT_A, PRIMARY_DIALOG, 42));
            assertEquals("Deleted parent's reactions must be deleted", 0, countReactionsForParentRaw(db, fakeA42));
            assertEquals("No orphaned reactions may remain after single delete", 0, countOrphanedReactionsRaw(db));
            assertEquals("Remaining reactions count must be 4", 4, countAllReactionsRaw(db));

            assertEquals(1, countReactionsForParentRaw(db, fakeA43));
            assertEquals(1, countReactionsForParentRaw(db, fakeAOther));
            assertEquals(2, countReactionsForParentRaw(db, fakeB42));

            assertFalse("Unreferenced owned attachment should be deleted", exclusiveA.exists());
            assertTrue("Shared attachment still referenced by Account A #43 and Account B #42 must survive", sharedAB.exists());
        } finally {
            db.close();
        }
    }

    @Test
    public void dialogAndMergeDialogDeleteRemovesOwnReactionsAndPreservesOtherAccountAndSharedMedia() throws Exception {
        ChiyoDatabase db = openFreshDb("dialog-merge-del");
        File ownedDir = newOwnedAttachmentsDir("dialog-merge-del");
        MessageHistoryController controller = newController(db, ownedDir);
        try {
            File exclusivePrimary = writeTempFile(ownedDir, "a_primary.jpg", "p");
            File exclusiveMerge = writeTempFile(ownedDir, "a_merge.jpg", "m");
            File sharedWithB = writeTempFile(ownedDir, "shared_dialog.jpg", "s");

            long aPrimary1 = insertParentWithReactions(db, ACCOUNT_A, PRIMARY_DIALOG, 10,
                    exclusivePrimary.getAbsolutePath(), "\uD83D\uDC4D");
            long aPrimary2 = insertParentWithReactions(db, ACCOUNT_A, PRIMARY_DIALOG, 11,
                    sharedWithB.getAbsolutePath(), "\u2764\uFE0F");
            long aMerge1 = insertParentWithReactions(db, ACCOUNT_A, MERGE_DIALOG, 20,
                    exclusiveMerge.getAbsolutePath(), "\uD83D\uDD25", "\u2728");
            long aOther = insertParentWithReactions(db, ACCOUNT_A, OTHER_DIALOG, 10,
                    null, "\uD83C\uDF1F");

            long bPrimary1 = insertParentWithReactions(db, ACCOUNT_B, PRIMARY_DIALOG, 10,
                    sharedWithB.getAbsolutePath(), "\uD83D\uDE02");
            long bMerge1 = insertParentWithReactions(db, ACCOUNT_B, MERGE_DIALOG, 20,
                    null, "\uD83C\uDF89");

            AtomicReference<Boolean> outcome = new AtomicReference<>();
            controller.deleteCurrent(ACCOUNT_A, PRIMARY_DIALOG, MERGE_DIALOG, outcome::set);
            assertEquals(Boolean.TRUE, outcome.get());

            assertEquals(0, db.deletedMessageDao().countByDialog(ACCOUNT_A, PRIMARY_DIALOG));
            assertEquals(0, db.deletedMessageDao().countByDialog(ACCOUNT_A, MERGE_DIALOG));
            assertEquals(0, countReactionsForParentRaw(db, aPrimary1));
            assertEquals(0, countReactionsForParentRaw(db, aPrimary2));
            assertEquals(0, countReactionsForParentRaw(db, aMerge1));
            assertEquals("No orphaned reactions may remain after dialog+merge delete", 0, countOrphanedReactionsRaw(db));

            // Other dialog of Account A and BOTH primary+merge dialogs of Account B remain untouched.
            assertEquals(1, db.deletedMessageDao().countByDialog(ACCOUNT_A, OTHER_DIALOG));
            assertEquals(1, countReactionsForParentRaw(db, aOther));
            assertEquals(1, db.deletedMessageDao().countByDialog(ACCOUNT_B, PRIMARY_DIALOG));
            assertEquals(1, countReactionsForParentRaw(db, bPrimary1));
            assertEquals(1, db.deletedMessageDao().countByDialog(ACCOUNT_B, MERGE_DIALOG));
            assertEquals(1, countReactionsForParentRaw(db, bMerge1));

            assertFalse(exclusivePrimary.exists());
            assertFalse(exclusiveMerge.exists());
            assertTrue("Shared attachment referenced by Account B must survive", sharedWithB.exists());
        } finally {
            db.close();
        }
    }

    @Test
    public void batchDeleteMessagesRemovesOnlyTargetedReactionsWithinAccountScope() throws Exception {
        ChiyoDatabase db = openFreshDb("batch-del");
        File ownedDir = newOwnedAttachmentsDir("batch-del");
        MessageHistoryController controller = newController(db, ownedDir);
        try {
            long a10 = insertParentWithReactions(db, ACCOUNT_A, PRIMARY_DIALOG, 10, null, "\uD83D\uDC4D");
            long a11 = insertParentWithReactions(db, ACCOUNT_A, PRIMARY_DIALOG, 11, null, "\u2764\uFE0F", "\uD83D\uDD25");
            long a12 = insertParentWithReactions(db, ACCOUNT_A, PRIMARY_DIALOG, 12, null, "\u2728");
            long b10 = insertParentWithReactions(db, ACCOUNT_B, PRIMARY_DIALOG, 10, null, "\uD83D\uDE02");
            long b11 = insertParentWithReactions(db, ACCOUNT_B, PRIMARY_DIALOG, 11, null, "\uD83C\uDF89");

            controller.deleteMessages(ACCOUNT_A, PRIMARY_DIALOG, Arrays.asList(10, 11));

            assertNull(db.deletedMessageDao().getMessage(ACCOUNT_A, PRIMARY_DIALOG, 10));
            assertNull(db.deletedMessageDao().getMessage(ACCOUNT_A, PRIMARY_DIALOG, 11));
            assertEquals(0, countReactionsForParentRaw(db, a10));
            assertEquals(0, countReactionsForParentRaw(db, a11));
            assertEquals("No orphaned reactions may remain after batch delete", 0, countOrphanedReactionsRaw(db));

            assertNotNull(db.deletedMessageDao().getMessage(ACCOUNT_A, PRIMARY_DIALOG, 12));
            assertEquals(1, countReactionsForParentRaw(db, a12));
            assertNotNull(db.deletedMessageDao().getMessage(ACCOUNT_B, PRIMARY_DIALOG, 10));
            assertEquals(1, countReactionsForParentRaw(db, b10));
            assertNotNull(db.deletedMessageDao().getMessage(ACCOUNT_B, PRIMARY_DIALOG, 11));
            assertEquals(1, countReactionsForParentRaw(db, b11));
        } finally {
            db.close();
        }
    }

    @Test
    public void midTransactionDeleteFailureRollsBackReactionsParentRowsAndPreservesFiles() throws Exception {
        ChiyoDatabase db = openFreshDb("tx-rollback-del");
        File ownedDir = newOwnedAttachmentsDir("tx-rollback-del");
        MessageHistoryController controller = newController(db, ownedDir);
        try {
            File ownedFile = writeTempFile(ownedDir, "rollback_keep.jpg", "keep");
            long parentFakeId = insertParentWithReactions(db, ACCOUNT_A, PRIMARY_DIALOG, 55,
                    ownedFile.getAbsolutePath(), "\uD83D\uDC4D", "\u2764\uFE0F");
            EditedMessage edit = new EditedMessage();
            edit.userId = ACCOUNT_A;
            edit.dialogId = PRIMARY_DIALOG;
            edit.messageId = 55;
            edit.entityCreateDate = 1700000200;
            edit.text = "edit-before-abort";
            db.editedMessageDao().insert(edit);

            // Abort AFTER DeletedMessageReaction + DeletedMessage deletion when EditedMessage is deleted.
            SupportSQLiteDatabase raw = db.getOpenHelper().getWritableDatabase();
            raw.execSQL("CREATE TRIGGER fail_edit_delete BEFORE DELETE ON EditedMessage "
                    + "BEGIN SELECT RAISE(ABORT, 'simulated mid-tx failure'); END");
            AtomicReference<Boolean> outcome = new AtomicReference<>();
            try {
                controller.deleteCurrent(ACCOUNT_A, PRIMARY_DIALOG, 0L, outcome::set);
            } finally {
                raw.execSQL("DROP TRIGGER IF EXISTS fail_edit_delete");
            }

            assertEquals(Boolean.FALSE, outcome.get());
            DeletedMessageFull full = db.deletedMessageDao().getMessage(ACCOUNT_A, PRIMARY_DIALOG, 55);
            assertNotNull("Parent DeletedMessage must roll back on mid-tx failure", full);
            assertEquals("Reactions must roll back with parent on mid-tx failure",
                    2, countReactionsForParentRaw(db, parentFakeId));
            assertEquals(2, full.reactions.size());
            assertEquals("EditedMessage must roll back on mid-tx failure",
                    true, db.editedMessageDao().hasAnyRevisions(ACCOUNT_A, PRIMARY_DIALOG, 55));
            assertTrue("Owned attachment file must NOT be unlinked when DB transaction rolls back",
                    ownedFile.exists());
        } finally {
            db.close();
        }
    }

    @Test
    public void midTransactionParentDeleteFailureRollsBackReactionDeletion() {
        ChiyoDatabase db = openFreshDb("tx-rollback-parent-del");
        try {
            long parentFakeId = insertParentWithReactions(db, ACCOUNT_A, PRIMARY_DIALOG, 88,
                    null, "\uD83D\uDC4D", "\u2764\uFE0F");
            SupportSQLiteDatabase raw = db.getOpenHelper().getWritableDatabase();
            raw.execSQL("CREATE TRIGGER fail_parent_delete BEFORE DELETE ON DeletedMessage "
                    + "BEGIN SELECT RAISE(ABORT, 'simulated parent delete failure'); END");
            boolean threw = false;
            try {
                db.deletedMessageDao().delete(ACCOUNT_A, PRIMARY_DIALOG, 88);
            } catch (RuntimeException expected) {
                threw = true;
            } finally {
                raw.execSQL("DROP TRIGGER IF EXISTS fail_parent_delete");
            }

            assertTrue("Trigger must abort parent delete", threw);
            assertNotNull("Parent must remain after rollback",
                    db.deletedMessageDao().getMessage(ACCOUNT_A, PRIMARY_DIALOG, 88));
            assertEquals("Reactions deleted earlier in the same transaction must roll back",
                    2, countReactionsForParentRaw(db, parentFakeId));
            assertEquals(0, db.deletedMessageDao().countOrphanedReactions());
        } finally {
            db.close();
        }
    }

    @Test
    public void midTransactionInsertFailureRollsBackParentAndEarlierReactions() {
        ChiyoDatabase db = openFreshDb("tx-rollback-insert");
        try {
            DeletedMessage dm = new DeletedMessage();
            dm.userId = ACCOUNT_A;
            dm.dialogId = PRIMARY_DIALOG;
            dm.peerId = PRIMARY_DIALOG;
            dm.fromId = ACCOUNT_A;
            dm.messageId = 99;
            dm.date = 1700000000;
            dm.entityCreateDate = 1700000100;
            dm.text = "atomic-insert";

            DeletedMessageReaction okReaction = new DeletedMessageReaction();
            okReaction.emoticon = "\uD83D\uDC4D";
            okReaction.count = 1;
            DeletedMessageReaction boomReaction = new DeletedMessageReaction();
            boomReaction.emoticon = "BOOM";
            boomReaction.count = 2;

            SupportSQLiteDatabase raw = db.getOpenHelper().getWritableDatabase();
            raw.execSQL("CREATE TRIGGER fail_boom_reaction BEFORE INSERT ON DeletedMessageReaction "
                    + "WHEN NEW.emoticon = 'BOOM' "
                    + "BEGIN SELECT RAISE(ABORT, 'simulated reaction insert failure'); END");
            boolean threw = false;
            try {
                db.deletedMessageDao().insertWithReactions(dm, Arrays.asList(okReaction, boomReaction));
            } catch (RuntimeException expected) {
                threw = true;
            } finally {
                raw.execSQL("DROP TRIGGER IF EXISTS fail_boom_reaction");
            }

            assertTrue("Trigger must abort second reaction insert", threw);
            assertNull("Parent row must roll back when reaction insert fails",
                    db.deletedMessageDao().getMessage(ACCOUNT_A, PRIMARY_DIALOG, 99));
            assertEquals("No reactions may remain committed after insert rollback",
                    0, db.deletedMessageDao().countAllReactions());
            assertEquals(0, db.deletedMessageDao().countOrphanedReactions());
        } finally {
            db.close();
        }
    }

    @Test
    public void preExistingOrphanedReactionsAreCountedWithoutDestructiveMutation() {
        ChiyoDatabase db = openFreshDb("preexisting-orphans");
        try {
            // Seed a pre-existing orphaned reaction (e.g., from an older app version)
            DeletedMessageReaction orphan = new DeletedMessageReaction();
            orphan.deletedMessageId = 999999L;
            orphan.emoticon = "\uD83D\uDC7B";
            orphan.count = 1;
            db.deletedMessageDao().insertReaction(orphan);

            long validParent = insertParentWithReactions(db, ACCOUNT_A, PRIMARY_DIALOG, 101,
                    null, "\uD83D\uDC4D");
            assertEquals(2, db.deletedMessageDao().countAllReactions());
            assertEquals(1, db.deletedMessageDao().countOrphanedReactions());

            // Deleting the valid parent removes ONLY its own reaction, leaving pre-existing orphan counted intact.
            db.deletedMessageDao().delete(ACCOUNT_A, PRIMARY_DIALOG, 101);
            assertEquals(0, countReactionsForParentRaw(db, validParent));
            assertEquals(1, db.deletedMessageDao().countAllReactions());
            assertEquals(1, db.deletedMessageDao().countOrphanedReactions());
        } finally {
            db.close();
        }
    }

    @Test
    public void largeBatchDeleteAcrossChunkBoundaryCleansAllReactionsWithinAccountScope() {
        ChiyoDatabase db = openFreshDb("large-batch-del");
        File ownedDir = newOwnedAttachmentsDir("large-batch-del");
        MessageHistoryController controller = newController(db, ownedDir);
        try {
            List<Integer> idsToDelete = new ArrayList<>();
            db.runInTransaction(() -> {
                for (int i = 1; i <= 450; i++) {
                    insertParentWithReactions(db, ACCOUNT_A, PRIMARY_DIALOG, i, null, "\uD83D\uDC4D");
                    idsToDelete.add(i);
                }
                insertParentWithReactions(db, ACCOUNT_B, PRIMARY_DIALOG, 1, null, "\u2764\uFE0F");
                insertParentWithReactions(db, ACCOUNT_B, PRIMARY_DIALOG, 450, null, "\u2728");
            });

            assertEquals(452, db.deletedMessageDao().countAllReactions());
            controller.deleteMessages(ACCOUNT_A, PRIMARY_DIALOG, idsToDelete);

            assertEquals(0, db.deletedMessageDao().countByDialog(ACCOUNT_A, PRIMARY_DIALOG));
            assertEquals(2, db.deletedMessageDao().countByDialog(ACCOUNT_B, PRIMARY_DIALOG));
            assertEquals(2, db.deletedMessageDao().countAllReactions());
            assertEquals(0, db.deletedMessageDao().countOrphanedReactions());
        } finally {
            db.close();
        }
    }

    private static long insertParentWithReactions(
            ChiyoDatabase db,
            long userId,
            long dialogId,
            int messageId,
            String mediaPath,
            String... emoticons
    ) {
        DeletedMessage dm = new DeletedMessage();
        dm.userId = userId;
        dm.dialogId = dialogId;
        dm.peerId = dialogId;
        dm.fromId = userId;
        dm.messageId = messageId;
        dm.date = 1700000000;
        dm.entityCreateDate = 1700000100;
        dm.text = "msg-" + userId + "-" + dialogId + "-" + messageId;
        dm.mediaPath = mediaPath;
        long fakeId = db.deletedMessageDao().insert(dm);
        for (String emoticon : emoticons) {
            DeletedMessageReaction r = new DeletedMessageReaction();
            r.deletedMessageId = fakeId;
            r.emoticon = emoticon;
            r.count = 1;
            db.deletedMessageDao().insertReaction(r);
        }
        return fakeId;
    }

    private static int countAllReactionsRaw(ChiyoDatabase db) {
        return queryInt(db, "SELECT COUNT(*) FROM DeletedMessageReaction");
    }

    private static int countReactionsForParentRaw(ChiyoDatabase db, long fakeId) {
        return queryInt(db, "SELECT COUNT(*) FROM DeletedMessageReaction WHERE deletedMessageId = " + fakeId);
    }

    private static int countOrphanedReactionsRaw(ChiyoDatabase db) {
        return queryInt(db, "SELECT COUNT(*) FROM DeletedMessageReaction WHERE NOT EXISTS "
                + "(SELECT 1 FROM DeletedMessage WHERE DeletedMessage.fakeId = DeletedMessageReaction.deletedMessageId)");
    }

    private static int queryInt(ChiyoDatabase db, String sql) {
        try (Cursor c = db.getOpenHelper().getReadableDatabase().query(sql)) {
            assertTrue(c.moveToFirst());
            return c.getInt(0);
        }
    }

    private static File writeTempFile(File dir, String name, String content) throws IOException {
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
