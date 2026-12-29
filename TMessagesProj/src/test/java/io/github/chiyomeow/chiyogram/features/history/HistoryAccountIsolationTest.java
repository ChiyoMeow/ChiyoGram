package io.github.chiyomeow.chiyogram.features.history;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.radolyn.ayugram.database.dao.DeletedMessageDao;
import com.radolyn.ayugram.database.dao.EditedMessageDao;
import com.radolyn.ayugram.database.entities.DeletedMessage;
import com.radolyn.ayugram.database.entities.DeletedMessageFull;
import com.radolyn.ayugram.database.entities.DeletedMessageReaction;
import com.radolyn.ayugram.database.entities.EditedMessage;
import com.radolyn.ayugram.messages.AyuMessagesController;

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
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.github.chiyomeow.chiyogram.utils.FileUtils;

/**
 * Regression tests for Step 5B.pre (P0): verifies that all destructive history DAO queries and
 * {@link AyuMessagesController} deletion paths strictly isolate by {@code userId}, include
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
                "src/main/java/com/radolyn/ayugram/database/dao/DeletedMessageDao.java",
                "src/main/java/com/radolyn/ayugram/database/dao/EditedMessageDao.java",
                "src/main/java/com/radolyn/ayugram/database/dao/ReadReceiptDao.java"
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
                        || methodName.equals("getMediaPathsByDialog")
                        || methodName.equals("getMediaPathsByIds")
                        || methodName.equals("getMediaPathByFakeId")) {
                    mediaAndDialogQueriesChecked++;
                    assertTrue(
                            file.getFileName() + "." + methodName
                                    + " MUST filter by userId: " + sql,
                            normalized.contains("userid = :userid")
                    );
                }
            }
        }
        assertEquals("Expected 7 DELETE queries across DeletedMessageDao, EditedMessageDao, ReadReceiptDao",
                7, deleteQueriesChecked);
        assertEquals("Expected 6 dialog/fakeId media & dialog queries across DeletedMessageDao & EditedMessageDao",
                6, mediaAndDialogQueriesChecked);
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
        InMemoryDeletedDao deletedDao = new InMemoryDeletedDao();
        InMemoryEditedDao editedDao = new InMemoryEditedDao();
        AyuMessagesController controller = AyuMessagesController.createForTesting(deletedDao, editedDao);

        long accountA = 1001L;
        long accountB = 2002L;
        long channelId = -100999888L;
        long mergeGroupId = -555444L;

        File exclusiveA = tempFolder.newFile("exclusive_a.jpg");
        File exclusiveAMerge = tempFolder.newFile("exclusive_a_merge.jpg");
        File exclusiveAEdit = tempFolder.newFile("exclusive_a_edit.jpg");
        File sharedAB = tempFolder.newFile("shared_ab.jpg");
        File exclusiveB = tempFolder.newFile("exclusive_b.jpg");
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

        AtomicBoolean callbackRan = new AtomicBoolean(false);
        controller.deleteCurrent(accountA, channelId, mergeGroupId, () -> callbackRan.set(true));

        assertTrue(callbackRan.get());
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
        InMemoryDeletedDao deletedDao = new InMemoryDeletedDao();
        InMemoryEditedDao editedDao = new InMemoryEditedDao();
        AyuMessagesController controller = AyuMessagesController.createForTesting(deletedDao, editedDao);

        long accountA = 1001L;
        long accountB = 2002L;
        long channelId = -100777L;

        File fileADeleted = tempFolder.newFile("a_del_42.jpg");
        File fileAEdited = tempFolder.newFile("a_edit_42.jpg");
        File fileBShared = tempFolder.newFile("shared_42.jpg");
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
        InMemoryDeletedDao deletedDao = new InMemoryDeletedDao();
        InMemoryEditedDao editedDao = new InMemoryEditedDao();
        AyuMessagesController controller = AyuMessagesController.createForTesting(deletedDao, editedDao);

        long accountA = 1001L;
        long accountB = 2002L;
        long channelId = -100333L;

        File fileB = tempFolder.newFile("rev_b.jpg");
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

    private static DeletedMessage deletedRow(long userId, long dialogId, int msgId, String mediaPath) {
        DeletedMessage m = new DeletedMessage();
        m.userId = userId;
        m.dialogId = dialogId;
        m.messageId = msgId;
        m.mediaPath = mediaPath;
        return m;
    }

    private static EditedMessage editedRow(long fakeId, long userId, long dialogId, int msgId, String mediaPath) {
        EditedMessage e = new EditedMessage();
        e.fakeId = fakeId;
        e.userId = userId;
        e.dialogId = dialogId;
        e.messageId = msgId;
        e.mediaPath = mediaPath;
        return e;
    }

    private static final class InMemoryDeletedDao implements DeletedMessageDao {
        private final List<DeletedMessage> rows = new ArrayList<>();
        private long nextFakeId = 1L;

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
        public int countMediaPathReferences(String mediaPath) {
            int count = 0;
            for (DeletedMessage m : rows) {
                if (mediaPath != null && mediaPath.equals(m.mediaPath)) {
                    count++;
                }
            }
            return count;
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
            return Collections.emptyList();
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
        public boolean exists(long userId, long dialogId, long topicId, int msgId) {
            return getMessage(userId, dialogId, msgId) != null;
        }

        @Override
        public void delete(long userId, long dialogId, int msgId) {
            rows.removeIf(m -> m.userId == userId && m.dialogId == dialogId && m.messageId == msgId);
        }

        @Override
        public void deleteByDialog(long userId, long dialogId) {
            rows.removeIf(m -> m.userId == userId && m.dialogId == dialogId);
        }

        @Override
        public void deleteMessages(long userId, long dialogId, List<Integer> messageIds) {
            rows.removeIf(m -> m.userId == userId && m.dialogId == dialogId && messageIds.contains(m.messageId));
        }

        @Override
        public void updateMediaPathIfEmpty(long userId, long dialogId, int messageId, String newPath) {
        }

        private static DeletedMessageFull wrap(DeletedMessage m) {
            DeletedMessageFull full = new DeletedMessageFull();
            full.message = m;
            full.reactions = Collections.emptyList();
            return full;
        }
    }

    private static final class InMemoryEditedDao implements EditedMessageDao {
        private final List<EditedMessage> rows = new ArrayList<>();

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
        public int countMediaPathReferences(String mediaPath) {
            int count = 0;
            for (EditedMessage e : rows) {
                if (mediaPath != null && mediaPath.equals(e.mediaPath)) {
                    count++;
                }
            }
            return count;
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
        public String getMediaPathByFakeId(long userId, long fakeId) {
            for (EditedMessage e : rows) {
                if (e.userId == userId && e.fakeId == fakeId) {
                    return e.mediaPath;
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
