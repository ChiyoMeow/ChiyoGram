package io.github.chiyomeow.chiyogram.features.history;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.room.Room;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.chiyomeow.chiyogram.core.database.ChiyoDatabase;
import io.github.chiyomeow.chiyogram.core.database.ChiyoDatabaseManager;
import io.github.chiyomeow.chiyogram.core.database.RoomDatabaseHandle;
import io.github.chiyomeow.chiyogram.core.database.entities.DeletedMessage;
import io.github.chiyomeow.chiyogram.core.database.entities.DeletedMessageFull;
import io.github.chiyomeow.chiyogram.core.database.entities.DeletedMessageReaction;
import io.github.chiyomeow.chiyogram.core.database.entities.EditedMessage;

/**
 * Step 6A.6 Android Room integration tests verifying deleted-message pagination, merged-dialog
 * cleanup, read-only {@link DeletedMessageReadStore} bookmark fallback, missing-attachment
 * resilience, and cross-account same-message-ID isolation.
 */
@RunWith(AndroidJUnit4.class)
public class DeletedMessagePaginationAndBookmarkReadTest {

    private static final long ACCOUNT_A = 100001L;
    private static final long ACCOUNT_B = 200002L;
    private static final long SHARED_SUPERGROUP = -100777001L;
    private static final long SHARED_BASIC_GROUP = -777001L;

    private Context targetContext;
    private final List<String> createdDbNames = new ArrayList<>();
    private File tempRoot;

    @Before
    public void setUp() {
        targetContext = InstrumentationRegistry.getInstrumentation().getTargetContext();
        tempRoot = new File(targetContext.getCacheDir(), "step6a6-" + UUID.randomUUID());
        assertTrue(tempRoot.mkdirs());
    }

    @After
    public void tearDown() {
        for (String name : createdDbNames) {
            targetContext.deleteDatabase(name);
        }
        deleteRecursively(tempRoot);
    }

    private ChiyoDatabase openNoMainThreadRoom(String dbName) {
        createdDbNames.add(dbName);
        return Room.databaseBuilder(targetContext, ChiyoDatabase.class, dbName)
                .build();
    }

    private static DeletedMessage makeDeleted(
            long userId,
            long dialogId,
            int messageId,
            String text,
            String mediaPath
    ) {
        DeletedMessage msg = new DeletedMessage();
        msg.userId = userId;
        msg.dialogId = dialogId;
        msg.groupedId = 0L;
        msg.peerId = dialogId;
        msg.fromId = userId;
        msg.topicId = 0L;
        msg.messageId = messageId;
        msg.date = 1_700_000_000 + messageId;
        msg.flags = 0;
        msg.entityCreateDate = 1_700_000_500 + messageId;
        msg.text = text;
        msg.mediaPath = mediaPath;
        msg.documentType = HistoryConstants.DOCUMENT_TYPE_NONE;
        return msg;
    }

    private static EditedMessage makeEdited(long userId, long dialogId, int messageId, String text) {
        EditedMessage msg = new EditedMessage();
        msg.userId = userId;
        msg.dialogId = dialogId;
        msg.groupedId = 0L;
        msg.peerId = dialogId;
        msg.fromId = userId;
        msg.topicId = 0L;
        msg.messageId = messageId;
        msg.date = 1_700_000_000 + messageId;
        msg.flags = 0;
        msg.entityCreateDate = 1_700_000_600 + messageId;
        msg.text = text;
        msg.documentType = HistoryConstants.DOCUMENT_TYPE_NONE;
        return msg;
    }

    @Test
    public void paginationReturnsNewestAndOlderPagesStrictlyIsolatedPerAccount() {
        ChiyoDatabase db = openNoMainThreadRoom("step6a6-pagination-" + UUID.randomUUID());
        ChiyoDatabaseManager manager = ChiyoDatabaseManager.createForTesting(() -> new RoomDatabaseHandle(db));
        try {
            File ownedDir = new File(tempRoot, "att-pagination");
            assertTrue(ownedDir.mkdirs());
            MessageHistoryController controller = MessageHistoryController.createForTesting(manager, () -> ownedDir, Runnable::run);

            for (int id = 1; id <= 12; id++) {
                db.deletedMessageDao().insert(makeDeleted(ACCOUNT_A, SHARED_SUPERGROUP, id, "A-" + id, null));
                db.deletedMessageDao().insert(makeDeleted(ACCOUNT_B, SHARED_SUPERGROUP, id, "B-" + id, null));
            }

            List<DeletedMessageFull> page1 = controller.getLatestMessages(ACCOUNT_A, SHARED_SUPERGROUP, 5);
            assertEquals(5, page1.size());
            assertEquals(12, page1.get(0).message.messageId);
            assertEquals("A-12", page1.get(0).message.text);
            assertEquals(8, page1.get(4).message.messageId);
            assertEquals("A-8", page1.get(4).message.text);

            List<DeletedMessageFull> page2 = controller.getOlderMessagesBefore(ACCOUNT_A, SHARED_SUPERGROUP, 8, 5);
            assertEquals(5, page2.size());
            assertEquals(7, page2.get(0).message.messageId);
            assertEquals("A-7", page2.get(0).message.text);
            assertEquals(3, page2.get(4).message.messageId);

            List<DeletedMessageFull> page3 = controller.getOlderMessagesBefore(ACCOUNT_A, SHARED_SUPERGROUP, 3, 5);
            assertEquals(2, page3.size());
            assertEquals(2, page3.get(0).message.messageId);
            assertEquals(1, page3.get(1).message.messageId);

            // Account B has identical dialogId & messageIds, completely untouched & distinct
            List<DeletedMessageFull> pageB = controller.getLatestMessages(ACCOUNT_B, SHARED_SUPERGROUP, 3);
            assertEquals(3, pageB.size());
            assertEquals("B-12", pageB.get(0).message.text);
            assertEquals(12, controller.getDeletedCount(ACCOUNT_B, SHARED_SUPERGROUP));
        } finally {
            manager.close();
        }
    }

    @Test
    public void deletedMessageReadStoreServesBookmarkFallbackAndToleratesMissingAttachment() {
        ChiyoDatabase db = openNoMainThreadRoom("step6a6-bookmark-read-" + UUID.randomUUID());
        ChiyoDatabaseManager manager = ChiyoDatabaseManager.createForTesting(() -> new RoomDatabaseHandle(db));
        try {
            File ownedDir = new File(tempRoot, "att-bookmark");
            assertTrue(ownedDir.mkdirs());
            File missingFile = new File(ownedDir, "deleted_missing_attachment.jpg");
            assertFalse(missingFile.exists());

            DeletedMessage msgA = makeDeleted(ACCOUNT_A, SHARED_SUPERGROUP, 42, "Bookmarked deleted msg A", missingFile.getAbsolutePath());
            DeletedMessageReaction reaction = new DeletedMessageReaction();
            reaction.emoticon = "❤";
            reaction.count = 3;
            reaction.selfSelected = true;
            db.deletedMessageDao().insertWithReactions(msgA, Collections.singletonList(reaction));

            DeletedMessage msgB = makeDeleted(ACCOUNT_B, SHARED_SUPERGROUP, 42, "Account B same msgId", null);
            db.deletedMessageDao().insert(msgB);

            DeletedMessageReadStore readStore = MessageHistoryController.createForTesting(manager, () -> ownedDir, Runnable::run);

            DeletedMessageFull loadedA = readStore.getDeletedMessage(ACCOUNT_A, SHARED_SUPERGROUP, 42);
            assertNotNull(loadedA);
            assertNotNull(loadedA.message);
            assertEquals("Bookmarked deleted msg A", loadedA.message.text);
            assertEquals(missingFile.getAbsolutePath(), loadedA.message.mediaPath);
            assertFalse("Missing attachment file must not cause read failure", new File(loadedA.message.mediaPath).exists());
            assertNotNull(loadedA.reactions);
            assertEquals(1, loadedA.reactions.size());
            assertEquals("❤", loadedA.reactions.get(0).emoticon);

            DeletedMessageFull loadedB = readStore.getDeletedMessage(ACCOUNT_B, SHARED_SUPERGROUP, 42);
            assertNotNull(loadedB);
            assertEquals("Account B same msgId", loadedB.message.text);
            assertNull(readStore.getDeletedMessage(ACCOUNT_A, SHARED_SUPERGROUP, 999));
        } finally {
            manager.close();
        }
    }

    @Test
    public void mergedDialogDeletionClearsBothDialogsForCurrentAccountOnly() {
        ChiyoDatabase db = openNoMainThreadRoom("step6a6-merged-" + UUID.randomUUID());
        ChiyoDatabaseManager manager = ChiyoDatabaseManager.createForTesting(() -> new RoomDatabaseHandle(db));
        try {
            File ownedDir = new File(tempRoot, "att-merged");
            assertTrue(ownedDir.mkdirs());
            MessageHistoryController controller = MessageHistoryController.createForTesting(manager, () -> ownedDir, Runnable::run);

            db.deletedMessageDao().insert(makeDeleted(ACCOUNT_A, SHARED_SUPERGROUP, 100, "A super", null));
            db.deletedMessageDao().insert(makeDeleted(ACCOUNT_A, SHARED_BASIC_GROUP, 50, "A basic", null));
            db.editedMessageDao().insert(makeEdited(ACCOUNT_A, SHARED_SUPERGROUP, 101, "A edit super"));
            db.editedMessageDao().insert(makeEdited(ACCOUNT_A, SHARED_BASIC_GROUP, 51, "A edit basic"));

            db.deletedMessageDao().insert(makeDeleted(ACCOUNT_B, SHARED_SUPERGROUP, 100, "B super", null));
            db.deletedMessageDao().insert(makeDeleted(ACCOUNT_B, SHARED_BASIC_GROUP, 50, "B basic", null));
            db.editedMessageDao().insert(makeEdited(ACCOUNT_B, SHARED_SUPERGROUP, 101, "B edit super"));
            db.editedMessageDao().insert(makeEdited(ACCOUNT_B, SHARED_BASIC_GROUP, 51, "B edit basic"));

            AtomicBoolean result = new AtomicBoolean(false);
            controller.deleteCurrent(ACCOUNT_A, SHARED_SUPERGROUP, SHARED_BASIC_GROUP, result::set);
            assertTrue(result.get());

            assertEquals(0, controller.getDeletedCount(ACCOUNT_A, SHARED_SUPERGROUP));
            assertEquals(0, controller.getDeletedCount(ACCOUNT_A, SHARED_BASIC_GROUP));
            assertFalse(controller.hasAnyRevisions(ACCOUNT_A, SHARED_SUPERGROUP, 101));
            assertFalse(controller.hasAnyRevisions(ACCOUNT_A, SHARED_BASIC_GROUP, 51));

            // Account B remains completely intact across both merged dialogs
            assertEquals(1, controller.getDeletedCount(ACCOUNT_B, SHARED_SUPERGROUP));
            assertEquals(1, controller.getDeletedCount(ACCOUNT_B, SHARED_BASIC_GROUP));
            assertTrue(controller.hasAnyRevisions(ACCOUNT_B, SHARED_SUPERGROUP, 101));
            assertTrue(controller.hasAnyRevisions(ACCOUNT_B, SHARED_BASIC_GROUP, 51));
        } finally {
            manager.close();
        }
    }

    private static void deleteRecursively(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteRecursively(child);
            }
        }
        file.delete();
    }
}
