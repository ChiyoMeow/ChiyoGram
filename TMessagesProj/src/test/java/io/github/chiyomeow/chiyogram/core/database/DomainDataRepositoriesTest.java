package io.github.chiyomeow.chiyogram.core.database;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import io.github.chiyomeow.chiyogram.core.database.dao.DeletedMessageDao;
import io.github.chiyomeow.chiyogram.core.database.dao.EditedMessageDao;
import io.github.chiyomeow.chiyogram.core.database.dao.LastSeenDao;
import io.github.chiyomeow.chiyogram.core.database.dao.ReadReceiptDao;
import io.github.chiyomeow.chiyogram.core.database.entities.DeletedMessage;
import io.github.chiyomeow.chiyogram.core.database.entities.DeletedMessageFull;
import io.github.chiyomeow.chiyogram.core.database.entities.DeletedMessageReaction;
import io.github.chiyomeow.chiyogram.core.database.entities.EditedMessage;
import io.github.chiyomeow.chiyogram.core.database.entities.LastSeenEntity;
import io.github.chiyomeow.chiyogram.core.database.entities.ReadReceiptEntity;
import io.github.chiyomeow.chiyogram.features.history.MessageHistoryRepository;
import io.github.chiyomeow.chiyogram.features.privacy.lastseen.LastSeenRepository;
import io.github.chiyomeow.chiyogram.features.privacy.readreceipts.ReadReceiptRepository;

/**
 * Step 6A.5 domain repository regression tests verifying cold start, cache miss, account switch,
 * logout/slot reuse, and delayed write-back across {@link MessageHistoryRepository},
 * {@link ReadReceiptRepository}, and {@link LastSeenRepository}.
 */
public class DomainDataRepositoriesTest {

    @Test
    public void lastSeenColdStartCacheMissAccountSwitchLogoutAndDelayedWriteBack() {
        InMemoryLastSeenDao dao = new InMemoryLastSeenDao();
        AtomicLong nowMillis = new AtomicLong(1_700_000_000_000L);
        int nowSec = (int) (nowMillis.get() / 1000L);

        // Seed one stale row (> 7 days) and one fresh row for cold-start preload
        LastSeenEntity stale = new LastSeenEntity();
        stale.userId = 10L;
        stale.lastSeen = nowSec - (LastSeenRepository.CLEANUP_DAYS + 2) * 86400;
        LastSeenEntity fresh = new LastSeenEntity();
        fresh.userId = 20L;
        fresh.lastSeen = nowSec - 600;
        dao.rows.add(stale);
        dao.rows.add(fresh);

        ChiyoDatabaseManager manager = ChiyoDatabaseManager.createForTesting(() -> new RepoTestHandle(null, null, dao, null));
        List<Runnable> bgQueue = new ArrayList<>();
        List<Runnable> delayedQueue = new ArrayList<>();
        AtomicBoolean enabled = new AtomicBoolean(true);

        LastSeenRepository repo = new LastSeenRepository(
                manager,
                bgQueue::add,
                (task, delayMs) -> delayedQueue.add(task),
                enabled::get,
                nowMillis::get
        );

        // 1) Cold start + cache miss: non-blocking read returns 0 before preload runs!
        assertEquals(0, repo.getLastSeen(20L));
        assertEquals(0, dao.readCalls.get());
        repo.preload();
        assertEquals(1, bgQueue.size());
        bgQueue.remove(0).run();
        assertEquals("Expired >7d record must be pruned on preload", 0, repo.getLastSeen(10L));
        assertEquals("Fresh record must be cached after preload", fresh.lastSeen, repo.getLastSeen(20L));

        // 2) Delayed write-back succeeds when DB generation & epoch stay unchanged
        repo.saveLastSeen(30L, nowSec - 10);
        assertEquals(nowSec - 10, repo.getLastSeen(30L));
        assertEquals(0, dao.upsertCalls.get());
        assertEquals(1, delayedQueue.size());
        delayedQueue.remove(0).run();
        assertEquals(1, dao.upsertCalls.get());
        assertEquals(nowSec - 10, dao.find(30L));

        // 3) Account switch / logout invalidates cache and drops pending delayed write-back!
        repo.saveLastSeen(40L, nowSec - 5);
        assertEquals(1, delayedQueue.size());
        repo.invalidatePendingAndCache(); // simulates switchToAccount / logout / slot reuse
        assertEquals("Cache must be cleared on account switch/logout", 0, repo.getLastSeen(40L));
        delayedQueue.remove(0).run();
        assertEquals("Stale delayed flush MUST NOT write after account switch/logout", 1, dao.upsertCalls.get());
        assertEquals(0, dao.find(40L));

        // 4) DB replacement (import/clean) automatically invalidates pending flush via lifecycle listener!
        repo.saveLastSeen(50L, nowSec - 3);
        assertEquals(1, delayedQueue.size());
        manager.reopen();
        // Close + replace triggers lifecycle invalidation; simulate replace event:
        try {
            manager.replaceDatabase(new ChiyoDatabaseManager.ExclusiveReplacement() {
                @Override public void swapWhileClosed() {}
            }, ChiyoDatabaseManager.LifecycleEvent.REPLACED);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
        assertEquals(0, repo.getLastSeen(50L));
        delayedQueue.remove(0).run();
        assertEquals("Stale delayed flush MUST NOT write into replaced DB", 0, dao.find(50L));
    }

    @Test
    public void readReceiptCacheMissAsyncPrefetchAccountIsolationAndLogoutReuse() {
        InMemoryReadReceiptDao dao = new InMemoryReadReceiptDao();
        long acctA = 1001L;
        long acctB = 2002L;
        long peerDialog = 5555L;
        dao.upsert(receipt(acctA, peerDialog, 10, 20, 1700001111));
        dao.upsert(receipt(acctB, peerDialog, 10, 20, 1700002222));

        ChiyoDatabaseManager manager = ChiyoDatabaseManager.createForTesting(() -> new RepoTestHandle(null, null, null, dao));
        List<Runnable> bgQueue = new ArrayList<>();
        ReadReceiptRepository repo = new ReadReceiptRepository(manager, bgQueue::add, () -> true);

        // 1) Cache miss on UI thread returns 0 immediately without hitting DAO synchronously, and schedules prefetch!
        assertEquals(0, repo.getCachedReadDate(acctA, peerDialog, 15));
        assertEquals("Main-thread lookup MUST NOT hit DAO synchronously", 0, dao.queryCalls.get());
        assertEquals(1, bgQueue.size());
        bgQueue.remove(0).run();
        assertTrue(repo.isDialogWarmed(acctA, peerDialog));
        assertEquals(1700001111, repo.getCachedReadDate(acctA, peerDialog, 15));
        // Account B remains strictly isolated!
        assertFalse(repo.isDialogWarmed(acctB, peerDialog));
        assertEquals(0, repo.getCachedReadDate(acctB, peerDialog, 15));
        bgQueue.remove(0).run();
        assertEquals(1700002222, repo.getCachedReadDate(acctB, peerDialog, 15));

        // 2) Async lookup on cold/unwarmed dialog runs off main thread and populates cache
        long otherPeer = 6666L;
        dao.upsert(receipt(acctA, otherPeer, 1, 5, 1700003333));
        AtomicInteger asyncDate = new AtomicInteger(-1);
        repo.getReadDateAsync(acctA, otherPeer, 3, asyncDate::set);
        assertEquals("Async lookup must not run synchronously on cache miss", -1, asyncDate.get());
        bgQueue.remove(0).run();
        assertEquals(1700003333, asyncDate.get());

        // 3) Logout/slot reuse invalidates ONLY Account A's cache and discards queued writes from Account A!
        repo.saveReadRangeAsync(acctA, peerDialog, 21, 25, 1700004444);
        assertEquals(1, bgQueue.size());
        repo.invalidateAccount(acctA);
        assertFalse(repo.isDialogWarmed(acctA, peerDialog));
        assertTrue("Account B cache must survive Account A logout", repo.isDialogWarmed(acctB, peerDialog));
        bgQueue.remove(0).run();
        assertEquals("Queued write from logged-out Account A MUST NOT execute",
                null, dao.getReadDate(acctA, peerDialog, 23));
    }

    @Test
    public void messageHistoryRepositoryCachesEditedIdsOffMainThreadAndInvalidatesOnLogoutOrDbReplace() {
        InMemoryEditedDao editedDao = new InMemoryEditedDao();
        long acctA = 3001L;
        long acctB = 3002L;
        long dialogId = -1007788L;
        editedDao.insert(edited(acctA, dialogId, 42));
        editedDao.insert(edited(acctB, dialogId, 99));

        ChiyoDatabaseManager manager = ChiyoDatabaseManager.createForTesting(() -> new RepoTestHandle(null, editedDao, null, null));
        List<Runnable> bgQueue = new ArrayList<>();
        MessageHistoryRepository repo = new MessageHistoryRepository(manager, bgQueue::add);

        // Cold start cache miss returns false without touching SQLite synchronously and triggers background prefetch
        assertFalse(repo.hasAnyRevisionsCached(acctA, dialogId, 42));
        assertEquals(0, editedDao.queryCalls.get());
        assertEquals(1, bgQueue.size());
        bgQueue.remove(0).run();

        assertTrue(repo.hasAnyRevisionsCached(acctA, dialogId, 42));
        assertFalse("Account A must not see Account B's edited messages", repo.hasAnyRevisionsCached(acctA, dialogId, 99));

        // Recording a newly edited message makes it immediately visible without SQLite
        repo.recordEditedMessage(acctA, dialogId, 43);
        assertTrue(repo.hasAnyRevisionsCached(acctA, dialogId, 43));

        // Invalidate on Account A logout leaves Account B unaffected
        repo.prefetchEditedMessageIdsAsync(acctB, dialogId);
        bgQueue.remove(0).run();
        repo.invalidateAccount(acctA);
        assertFalse(repo.isEditedDialogWarmed(acctA, dialogId));
        assertTrue(repo.isEditedDialogWarmed(acctB, dialogId));
        assertTrue(repo.hasAnyRevisionsCached(acctB, dialogId, 99));

        // Stale prefetch queued before DB replace must not repopulate cache after replace
        repo.prefetchEditedMessageIdsAsync(acctA, dialogId);
        assertEquals(1, bgQueue.size());
        try {
            manager.replaceDatabase(new ChiyoDatabaseManager.ExclusiveReplacement() {
                @Override public void swapWhileClosed() {}
            }, ChiyoDatabaseManager.LifecycleEvent.REPLACED);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
        bgQueue.remove(0).run();
        assertFalse("Stale prefetch must not repopulate cache after DB replace", repo.isEditedDialogWarmed(acctA, dialogId));
        assertFalse("DB replace must invalidate Account B cache too", repo.isEditedDialogWarmed(acctB, dialogId));
    }

    @Test
    public void clearingOneAccountKeepsOtherAccountsQueuedReceipt() {
        InMemoryReadReceiptDao dao = new InMemoryReadReceiptDao();
        ChiyoDatabaseManager manager = ChiyoDatabaseManager.createForTesting(
                () -> new RepoTestHandle(null, null, null, dao));
        List<Runnable> pending = new ArrayList<>();
        ReadReceiptRepository repo = new ReadReceiptRepository(manager, pending::add, () -> true);
        repo.saveReadRangeAsync(1001L, 5555L, 10, 20, 1700001111);
        repo.saveReadRangeAsync(2002L, 5555L, 10, 20, 1700002222);
        repo.invalidateAccount(1001L);
        pending.forEach(Runnable::run);
        assertEquals(null, dao.getReadDate(1001L, 5555L, 15));
        assertEquals(Integer.valueOf(1700002222), dao.getReadDate(2002L, 5555L, 15));
    }

    @Test
    public void invalidatingOneAccountIsolatesHistoryPrefetchesAndSerializesInFlightWrites() throws Exception {
        // 1) MessageHistoryRepository: invalidating Account A must NOT drop Account B's queued prefetch on shared dialogId!
        InMemoryEditedDao editedDao = new InMemoryEditedDao();
        long acctA = 1001L;
        long acctB = 2002L;
        long sharedDialog = -1009988L;
        editedDao.insert(edited(acctA, sharedDialog, 11));
        editedDao.insert(edited(acctB, sharedDialog, 22));

        ChiyoDatabaseManager historyMgr = ChiyoDatabaseManager.createForTesting(
                () -> new RepoTestHandle(null, editedDao, null, null));
        List<Runnable> historyQueue = new ArrayList<>();
        MessageHistoryRepository historyRepo = new MessageHistoryRepository(historyMgr, historyQueue::add);
        historyRepo.prefetchEditedMessageIdsAsync(acctA, sharedDialog);
        historyRepo.prefetchEditedMessageIdsAsync(acctB, sharedDialog);
        historyRepo.invalidateAccount(acctA);
        historyQueue.forEach(Runnable::run);

        assertFalse("Account A queued prefetch must be discarded on Account A invalidation",
                historyRepo.isEditedDialogWarmed(acctA, sharedDialog));
        assertTrue("Account B queued prefetch MUST survive Account A invalidation",
                historyRepo.isEditedDialogWarmed(acctB, sharedDialog));
        assertTrue(historyRepo.hasAnyRevisionsCached(acctB, sharedDialog, 22));

        // 2) Interleaved in-flight ReadReceipt write for Account A vs concurrent invalidateAccount(A) + delete:
        // per-account serialization ensures invalidation waits for in-flight write to finish before clearing,
        // and any queued post-logout write is strictly dropped (including slot reuse by Account C)!
        CountDownLatch writeEnteredDao = new CountDownLatch(1);
        CountDownLatch allowDaoWriteFinish = new CountDownLatch(1);
        InMemoryReadReceiptDao blockingDao = new InMemoryReadReceiptDao() {
            @Override
            public void upsert(ReadReceiptEntity entity) {
                if (entity.userId == acctA) {
                    writeEnteredDao.countDown();
                    try {
                        allowDaoWriteFinish.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
                super.upsert(entity);
            }
        };
        ChiyoDatabaseManager rrMgr = ChiyoDatabaseManager.createForTesting(
                () -> new RepoTestHandle(null, null, null, blockingDao));
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            ReadReceiptRepository rrRepo = new ReadReceiptRepository(rrMgr, pool::execute, () -> true);
            rrRepo.saveReadRangeAsync(acctA, 5555L, 1, 5, 1700005555);
            assertTrue("In-flight write should enter DAO", writeEnteredDao.await(5, TimeUnit.SECONDS));

            CountDownLatch invalidationDone = new CountDownLatch(1);
            pool.execute(() -> {
                rrRepo.invalidateAccount(acctA);
                blockingDao.deleteByUser(acctA);
                invalidationDone.countDown();
            });
            // Invalidation MUST wait for the in-flight Account A write to exit its per-account lock!
            assertFalse("invalidateAccount must serialize with in-flight same-account write",
                    invalidationDone.await(150, TimeUnit.MILLISECONDS));
            allowDaoWriteFinish.countDown();
            assertTrue("invalidateAccount finishes cleanly once in-flight write exits",
                    invalidationDone.await(5, TimeUnit.SECONDS));

            assertEquals("Cleaned account DB must have zero resurrected rows", 0, blockingDao.countAll(acctA));
            assertEquals("Cleaned account cache must have zero stale entries", 0, rrRepo.getCachedReadDate(acctA, 5555L, 3));

            // Slot reuse by Account C works immediately and cleanly on the same dialogId!
            long acctC = 3003L;
            CountDownLatch writeC = new CountDownLatch(1);
            ReadReceiptRepository rrRepoSync = new ReadReceiptRepository(rrMgr, r -> {
                r.run();
                writeC.countDown();
            }, () -> true);
            rrRepoSync.saveReadRangeAsync(acctC, 5555L, 1, 5, 1700009999);
            assertTrue(writeC.await(5, TimeUnit.SECONDS));
            assertEquals(Integer.valueOf(1700009999), blockingDao.getReadDate(acctC, 5555L, 3));
        } finally {
            pool.shutdownNow();
        }
    }

    private static ReadReceiptEntity receipt(long userId, long dialogId, int min, int max, int date) {
        ReadReceiptEntity r = new ReadReceiptEntity();
        r.userId = userId;
        r.dialogId = dialogId;
        r.minMessageId = min;
        r.maxMessageId = max;
        r.readDate = date;
        return r;
    }

    private static EditedMessage edited(long userId, long dialogId, int msgId) {
        EditedMessage e = new EditedMessage();
        e.userId = userId;
        e.dialogId = dialogId;
        e.messageId = msgId;
        return e;
    }

    private static final class RepoTestHandle implements DatabaseHandle {
        private final DeletedMessageDao deleted;
        private final EditedMessageDao edited;
        private final LastSeenDao lastSeen;
        private final ReadReceiptDao readReceipt;

        RepoTestHandle(DeletedMessageDao d, EditedMessageDao e, LastSeenDao l, ReadReceiptDao r) {
            this.deleted = d;
            this.edited = e;
            this.lastSeen = l;
            this.readReceipt = r;
        }

        @Override public DeletedMessageDao deletedMessageDao() { return deleted; }
        @Override public EditedMessageDao editedMessageDao() { return edited; }
        @Override public LastSeenDao lastSeenDao() { return lastSeen; }
        @Override public ReadReceiptDao readReceiptDao() { return readReceipt; }
        @Override public void runInTransaction(Runnable body) { body.run(); }
        @Override public void checkpointFull() {}
        @Override public void ensureWritable() {}
        @Override public void close() {}
    }

    private static final class InMemoryLastSeenDao implements LastSeenDao {
        final List<LastSeenEntity> rows = new CopyOnWriteArrayList<>();
        final AtomicInteger readCalls = new AtomicInteger(0);
        final AtomicInteger upsertCalls = new AtomicInteger(0);

        @Override
        public List<LastSeenEntity> getAll() {
            readCalls.incrementAndGet();
            return new ArrayList<>(rows);
        }

        @Override
        public int countAll() {
            return rows.size();
        }

        @Override
        public void deleteOlderThan(int cutoff) {
            rows.removeIf(e -> e.lastSeen < cutoff);
        }

        @Override
        public void upsertAll(List<LastSeenEntity> entities) {
            upsertCalls.incrementAndGet();
            for (LastSeenEntity incoming : entities) {
                rows.removeIf(existing -> existing.userId == incoming.userId);
                rows.add(incoming);
            }
        }

        int find(long userId) {
            for (LastSeenEntity e : rows) {
                if (e.userId == userId) return e.lastSeen;
            }
            return 0;
        }
    }

    private static class InMemoryReadReceiptDao implements ReadReceiptDao {
        final List<ReadReceiptEntity> rows = new CopyOnWriteArrayList<>();
        final AtomicInteger queryCalls = new AtomicInteger(0);

        @Override
        public void upsert(ReadReceiptEntity entity) {
            rows.removeIf(r -> r.userId == entity.userId && r.dialogId == entity.dialogId
                    && r.minMessageId == entity.minMessageId && r.maxMessageId == entity.maxMessageId);
            rows.add(entity);
        }

        @Override
        public Integer getReadDate(long userId, long dialogId, int messageId) {
            queryCalls.incrementAndGet();
            int bestSpan = Integer.MAX_VALUE;
            Integer best = null;
            for (ReadReceiptEntity r : rows) {
                if (r.userId == userId && r.dialogId == dialogId
                        && r.minMessageId <= messageId && r.maxMessageId >= messageId) {
                    int span = r.maxMessageId - r.minMessageId;
                    if (best == null || span < bestSpan || (span == bestSpan && r.readDate < best)) {
                        bestSpan = span;
                        best = r.readDate;
                    }
                }
            }
            return best;
        }

        @Override
        public List<ReadReceiptEntity> getByDialog(long userId, long dialogId) {
            queryCalls.incrementAndGet();
            List<ReadReceiptEntity> out = new ArrayList<>();
            for (ReadReceiptEntity r : rows) {
                if (r.userId == userId && r.dialogId == dialogId) {
                    out.add(r);
                }
            }
            return out;
        }

        @Override
        public int countAll(long userId) {
            int c = 0;
            for (ReadReceiptEntity r : rows) if (r.userId == userId) c++;
            return c;
        }

        @Override
        public void deleteByDialog(long userId, long dialogId) {
            rows.removeIf(r -> r.userId == userId && r.dialogId == dialogId);
        }

        @Override
        public void deleteByUser(long userId) {
            rows.removeIf(r -> r.userId == userId);
        }
    }

    private static final class InMemoryEditedDao implements EditedMessageDao {
        final List<EditedMessage> rows = new CopyOnWriteArrayList<>();
        final AtomicInteger queryCalls = new AtomicInteger(0);

        @Override public List<EditedMessage> getAllRevisions(long u, long d, long m) {
            queryCalls.incrementAndGet();
            List<EditedMessage> out = new ArrayList<>();
            for (EditedMessage e : rows) if (e.userId == u && e.dialogId == d && e.messageId == m) out.add(e);
            return out;
        }
        @Override public void updateAttachmentForRevisionsBetweenDates(long u, long d, long m, String o, String n) {}
        @Override public EditedMessage getLastRevision(long u, long d, long m) { return null; }
        @Override public boolean hasAnyRevisions(long u, long d, long m) { return !getAllRevisions(u, d, m).isEmpty(); }
        @Override public List<Integer> getEditedMessageIdsByDialog(long u, long d) {
            queryCalls.incrementAndGet();
            List<Integer> out = new ArrayList<>();
            for (EditedMessage e : rows) if (e.userId == u && e.dialogId == d) out.add(e.messageId);
            return out;
        }
        @Override public List<String> getMediaPathsByDialog(long u, long d) { return Collections.emptyList(); }
        @Override public List<String> getHqThumbPathsByDialog(long u, long d) { return Collections.emptyList(); }
        @Override public List<String> getMediaPathsByUser(long u) { return Collections.emptyList(); }
        @Override public List<String> getHqThumbPathsByUser(long u) { return Collections.emptyList(); }
        @Override public List<String> getMediaPathsByIds(long u, long d, List<Integer> ids) { return Collections.emptyList(); }
        @Override public List<String> getHqThumbPathsByIds(long u, long d, List<Integer> ids) { return Collections.emptyList(); }
        @Override public int countMediaPathReferences(String p) { return 0; }
        @Override public List<String> getReferencedMediaPaths(List<String> p) { return Collections.emptyList(); }
        @Override public List<String> getReferencedHqThumbPaths(List<String> p) { return Collections.emptyList(); }
        @Override public void deleteByDialog(long u, long d) {}
        @Override public void deleteByDialogIdAndMessageIds(long u, long d, List<Integer> ids) {}
        @Override public int deleteByFakeId(long u, long f) { return 0; }
        @Override public void deleteByUser(long u) {}
        @Override public String getMediaPathByFakeId(long u, long f) { return null; }
        @Override public String getHqThumbPathByFakeId(long u, long f) { return null; }
        @Override public void insert(EditedMessage r) { rows.add(r); }
    }
}
