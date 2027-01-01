package io.github.chiyomeow.chiyogram.core.database;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import io.github.chiyomeow.chiyogram.features.history.MessageHistoryController;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import io.github.chiyomeow.chiyogram.core.database.dao.DeletedMessageDao;
import io.github.chiyomeow.chiyogram.core.database.dao.EditedMessageDao;
import io.github.chiyomeow.chiyogram.core.database.dao.LastSeenDao;
import io.github.chiyomeow.chiyogram.core.database.dao.ReadReceiptDao;
import io.github.chiyomeow.chiyogram.core.database.entities.DeletedMessage;
import io.github.chiyomeow.chiyogram.core.database.entities.DeletedMessageFull;
import io.github.chiyomeow.chiyogram.core.database.entities.DeletedMessageReaction;
import io.github.chiyomeow.chiyogram.core.database.entities.EditedMessage;
import io.github.chiyomeow.chiyogram.utils.FileUtils;

/**
 * Step 6A.3 concurrency & lifecycle tests for {@link ChiyoDatabaseManager}.
 */
public class ChiyoDatabaseManagerTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void closeBlocksNewOperationsAndDrainsInFlightOperationBeforeClosingHandle() throws Exception {
        List<FakeHandle> created = new CopyOnWriteArrayList<>();
        ChiyoDatabaseManager manager = ChiyoDatabaseManager.createForTesting(() -> {
            FakeHandle h = new FakeHandle(created.size() + 1);
            created.add(h);
            return h;
        });

        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            CountDownLatch writerEntered = new CountDownLatch(1);
            CountDownLatch releaseWriter = new CountDownLatch(1);
            AtomicBoolean writerFinishedBeforeClose = new AtomicBoolean(false);

            Future<?> writerFuture = pool.submit(() -> manager.write(session -> {
                writerEntered.countDown();
                awaitQuietly(releaseWriter);
                writerFinishedBeforeClose.set(!created.get(0).closed.get());
                created.get(0).writes.incrementAndGet();
            }));
            assertTrue(writerEntered.await(5, TimeUnit.SECONDS));

            // Start close() on thread B; it MUST wait for the in-flight writer to drain.
            CountDownLatch closeFinished = new CountDownLatch(1);
            Future<?> closeFuture = pool.submit(() -> {
                manager.close();
                closeFinished.countDown();
            });
            assertFalse("close() must wait for in-flight write to finish",
                    closeFinished.await(150, TimeUnit.MILLISECONDS));
            assertFalse("Handle must not be closed while writer is in flight",
                    created.get(0).closed.get());

            // Thread C tries to write AFTER close() requested the fair writeLock -> must queue and fail!
            CountDownLatch lateWriterAttempted = new CountDownLatch(1);
            AtomicReference<Throwable> lateWriterError = new AtomicReference<>();
            Future<?> lateWriterFuture = pool.submit(() -> {
                lateWriterAttempted.countDown();
                try {
                    manager.write(session -> created.get(0).writes.incrementAndGet());
                } catch (Throwable t) {
                    lateWriterError.set(t);
                }
            });
            assertTrue(lateWriterAttempted.await(5, TimeUnit.SECONDS));
            Thread.sleep(80);
            assertFalse("Late writer must not bypass pending close()", lateWriterFuture.isDone());

            // Release in-flight writer -> close() completes -> late writer receives DatabaseUnavailableException.
            releaseWriter.countDown();
            writerFuture.get(5, TimeUnit.SECONDS);
            closeFuture.get(5, TimeUnit.SECONDS);
            lateWriterFuture.get(5, TimeUnit.SECONDS);

            assertTrue("In-flight writer must complete before handle closes", writerFinishedBeforeClose.get());
            assertTrue("Handle must be closed after drain", created.get(0).closed.get());
            assertEquals("Only the pre-close in-flight write should have executed", 1, created.get(0).writes.get());
            assertTrue("Late writer must fail with DatabaseUnavailableException, got: " + lateWriterError.get(),
                    lateWriterError.get() instanceof DatabaseUnavailableException);
            assertFalse(manager.isOpen());
            assertEquals(0L, manager.getGeneration());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    public void replaceDatabaseDrainsInFlightAndRejectsDelayedStaleGenerationCallbacks() throws Exception {
        List<FakeHandle> handles = new CopyOnWriteArrayList<>();
        ChiyoDatabaseManager manager = ChiyoDatabaseManager.createForTesting(() -> {
            FakeHandle h = new FakeHandle(handles.size() + 1);
            handles.add(h);
            return h;
        });

        long gen1 = manager.getGeneration();
        assertTrue(gen1 > 0L);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch readerInFlight = new CountDownLatch(1);
            CountDownLatch releaseReader = new CountDownLatch(1);
            Future<Integer> inFlightRead = pool.submit(() -> manager.read(session -> {
                readerInFlight.countDown();
                awaitQuietly(releaseReader);
                return ((FakeHandle) handles.get(0)).id;
            }));
            assertTrue(readerInFlight.await(5, TimeUnit.SECONDS));

            CountDownLatch swapStarted = new CountDownLatch(1);
            Future<Long> swapFuture = pool.submit(() -> {
                swapStarted.countDown();
                return manager.replaceDatabase(new ChiyoDatabaseManager.ExclusiveReplacement() {
                    @Override
                    public void beforeClose(DatabaseHandle activeHandle) throws IOException {
                        activeHandle.checkpointFull();
                    }

                    @Override
                    public void swapWhileClosed() {
                        assertTrue("Old handle must be closed before swapWhileClosed runs",
                                handles.get(0).closed.get());
                    }
                }, ChiyoDatabaseManager.LifecycleEvent.REPLACED);
            });
            assertTrue(swapStarted.await(5, TimeUnit.SECONDS));
            Thread.sleep(100);
            assertFalse("replaceDatabase must wait until in-flight reader drains", swapFuture.isDone());
            assertFalse(handles.get(0).closed.get());

            releaseReader.countDown();
            assertEquals(Integer.valueOf(1), inFlightRead.get(5, TimeUnit.SECONDS));
            long gen2 = swapFuture.get(5, TimeUnit.SECONDS);

            assertTrue("New generation must be strictly greater than old generation", gen2 > gen1);
            assertEquals(2, handles.size());
            assertTrue(handles.get(0).closed.get());
            assertTrue(handles.get(0).checkpointCalls.get() == 1);
            assertFalse(handles.get(1).closed.get());

            // Stale delayed callbacks captured at gen1 MUST NOT touch the new database!
            assertFalse(manager.writeIfGeneration(gen1, session -> handles.get(1).writes.incrementAndGet()));
            assertFalse(manager.runInTransactionIfGeneration(gen1, session -> handles.get(1).writes.incrementAndGet()));
            assertEquals("stale-fallback", manager.readIfGeneration(gen1, session -> "wrong", "stale-fallback"));
            assertEquals(0, handles.get(1).writes.get());

            // Fresh callback on gen2 succeeds cleanly!
            assertTrue(manager.writeIfGeneration(gen2, session -> handles.get(1).writes.incrementAndGet()));
            assertEquals(1, handles.get(1).writes.get());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    public void replaceDatabaseRollsBackCleanlyOnBeforeCloseSwapOrVerifyFailure() throws Exception {
        AtomicInteger factoryCalls = new AtomicInteger(0);
        AtomicBoolean failNextVerify = new AtomicBoolean(false);
        List<FakeHandle> handles = new CopyOnWriteArrayList<>();

        ChiyoDatabaseManager manager = ChiyoDatabaseManager.createForTesting(() -> {
            int id = factoryCalls.incrementAndGet();
            FakeHandle h = new FakeHandle(id);
            h.failVerify = failNextVerify.getAndSet(false);
            handles.add(h);
            return h;
        });

        long genInitial = manager.getGeneration();

        // 1) Failure in beforeClose (e.g., busy WAL checkpoint) leaves original handle untouched!
        try {
            manager.replaceDatabase(new ChiyoDatabaseManager.ExclusiveReplacement() {
                @Override
                public void beforeClose(DatabaseHandle activeHandle) throws IOException {
                    throw new IOException("checkpoint busy");
                }

                @Override
                public void swapWhileClosed() {
                    fail("swapWhileClosed must not run when beforeClose fails");
                }
            }, ChiyoDatabaseManager.LifecycleEvent.REPLACED);
            fail("Expected IOException");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("checkpoint busy"));
        }
        assertTrue(manager.isOpen());
        assertEquals(genInitial, manager.getGeneration());
        assertFalse(handles.get(0).closed.get());

        // 2) Failure in swapWhileClosed triggers rollbackWhileClosed and reopens original DB with fresh gen!
        AtomicBoolean rollbackRan = new AtomicBoolean(false);
        try {
            manager.replaceDatabase(new ChiyoDatabaseManager.ExclusiveReplacement() {
                @Override
                public void swapWhileClosed() throws IOException {
                    throw new IOException("rename failed: ENOSPC");
                }

                @Override
                public void rollbackWhileClosed() {
                    rollbackRan.set(true);
                }
            }, ChiyoDatabaseManager.LifecycleEvent.REPLACED);
            fail("Expected IOException");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("ENOSPC"));
        }
        assertTrue("rollbackWhileClosed must execute on swap failure", rollbackRan.get());
        assertTrue("Database must be reopened and usable after rollback", manager.isOpen());
        long genAfterSwapRollback = manager.getGeneration();
        assertTrue(genAfterSwapRollback > genInitial);
        assertFalse("Old gen1 callbacks remain invalid after rollback reopen",
                manager.writeIfGeneration(genInitial, s -> fail("must not run")));

        // 3) Failure in verifyReopened closes bad candidate, runs rollbackWhileClosed, and restores DB!
        failNextVerify.set(true);
        AtomicBoolean verifyRollbackRan = new AtomicBoolean(false);
        try {
            manager.replaceDatabase(new ChiyoDatabaseManager.ExclusiveReplacement() {
                @Override
                public void swapWhileClosed() {
                }

                @Override
                public void rollbackWhileClosed() {
                    verifyRollbackRan.set(true);
                }
            }, ChiyoDatabaseManager.LifecycleEvent.REPLACED);
            fail("Expected IOException from verifyReopened");
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("verify failed"));
        }
        assertTrue(verifyRollbackRan.get());
        assertTrue(manager.isOpen());
        assertTrue("Failed candidate handle must have been closed", handles.get(2).closed.get());
        assertFalse("Restored handle must remain open", handles.get(3).closed.get());
        assertTrue(manager.getGeneration() > genAfterSwapRollback);
    }

    @Test
    public void concurrentReadersWritersAndReopensNeverOperateOnClosedHandleAndListenersNeverDeadlock() throws Exception {
        List<FakeHandle> handles = new CopyOnWriteArrayList<>();
        ChiyoDatabaseManager manager = ChiyoDatabaseManager.createForTesting(() -> {
            FakeHandle h = new FakeHandle(handles.size() + 1);
            handles.add(h);
            return h;
        });

        AtomicInteger listenerEvents = new AtomicInteger(0);
        AtomicReference<Throwable> listenerError = new AtomicReference<>();
        manager.addLifecycleListener((event, prevGen, newGen) -> {
            try {
                listenerEvents.incrementAndGet();
                // Calling manager.read() from inside listener must NEVER deadlock!
                if (manager.isOpen()) {
                    manager.read(ChiyoDatabaseSession::getGeneration);
                }
            } catch (Throwable t) {
                listenerError.set(t);
            }
        });

        ExecutorService pool = Executors.newFixedThreadPool(8);
        AtomicBoolean stop = new AtomicBoolean(false);
        AtomicReference<Throwable> workerFailure = new AtomicReference<>();
        List<Future<?>> workers = new ArrayList<>();
        try {
            for (int i = 0; i < 6; i++) {
                workers.add(pool.submit(() -> {
                    while (!stop.get()) {
                        try {
                            long gen = manager.getGeneration();
                            manager.runInTransactionIfGeneration(gen, session -> {
                                assertEquals(gen, session.getGeneration());
                            });
                        } catch (Throwable t) {
                            workerFailure.compareAndSet(null, t);
                            break;
                        }
                    }
                }));
            }

            for (int r = 0; r < 6; r++) {
                manager.reopen();
                Thread.sleep(15);
            }
            stop.set(true);
            for (Future<?> f : workers) {
                f.get(5, TimeUnit.SECONDS);
            }
            assertNullThrowable(workerFailure.get());
            assertNullThrowable(listenerError.get());
            assertEquals(6, listenerEvents.get());
        } finally {
            stop.set(true);
            pool.shutdownNow();
        }
    }

    @Test
    public void queuedControllerDeleteCurrentAbortsSafelyIfDatabaseSwapsBeforeExecution() throws Exception {
        File ownedDir = tempFolder.newFolder("Saved Attachments Lifecycle");
        File survivingFile = new File(ownedDir, "survive_after_swap.jpg");
        FileUtils.writeUtf8String("must-survive", survivingFile);

        AtomicInteger deleteByDialogCalls = new AtomicInteger(0);
        ChiyoDatabaseManager manager = ChiyoDatabaseManager.createForTesting(() -> new FakeHandle(1) {
            @Override
            public DeletedMessageDao deletedMessageDao() {
                return new CountingDeletedDao(deleteByDialogCalls, survivingFile.getAbsolutePath());
            }

            @Override
            public EditedMessageDao editedMessageDao() {
                return new NoOpEditedDao();
            }
        });

        List<Runnable> pendingQueue = new ArrayList<>();
        MessageHistoryController controller = MessageHistoryController.createForTesting(
                manager,
                () -> ownedDir,
                pendingQueue::add
        );

        AtomicReference<Boolean> callbackResult = new AtomicReference<>();
        controller.deleteCurrent(1001L, -100555L, 0L, callbackResult::set);
        assertEquals(1, pendingQueue.size());

        // Simulate database import/clean happening before globalQueue executes the queued deletion!
        manager.reopen();

        pendingQueue.get(0).run();
        assertEquals("Stale deleteCurrent MUST report false after DB swap", Boolean.FALSE, callbackResult.get());
        assertEquals("Stale deleteCurrent MUST NOT delete rows in the new database", 0, deleteByDialogCalls.get());
        assertTrue("Stale deleteCurrent MUST NOT unlink attachment files after DB swap", survivingFile.exists());
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void assertNullThrowable(Throwable t) {
        if (t != null) {
            throw new AssertionError("Unexpected background failure", t);
        }
    }

    private static class FakeHandle implements DatabaseHandle {
        final int id;
        final AtomicBoolean closed = new AtomicBoolean(false);
        final AtomicInteger writes = new AtomicInteger(0);
        final AtomicInteger checkpointCalls = new AtomicInteger(0);
        volatile boolean failVerify;

        FakeHandle(int id) {
            this.id = id;
        }

        @Override
        public DeletedMessageDao deletedMessageDao() {
            return null;
        }

        @Override
        public EditedMessageDao editedMessageDao() {
            return null;
        }

        @Override
        public LastSeenDao lastSeenDao() {
            return null;
        }

        @Override
        public ReadReceiptDao readReceiptDao() {
            return null;
        }

        @Override
        public void runInTransaction(Runnable body) {
            if (closed.get()) {
                throw new IllegalStateException("runInTransaction on closed handle #" + id);
            }
            body.run();
        }

        @Override
        public void checkpointFull() throws IOException {
            if (closed.get()) {
                throw new IOException("checkpoint on closed handle");
            }
            checkpointCalls.incrementAndGet();
        }

        @Override
        public void ensureWritable() throws IOException {
            if (failVerify) {
                throw new IOException("verify failed for handle #" + id);
            }
            if (closed.get()) {
                throw new IOException("handle closed");
            }
        }

        @Override
        public void close() {
            closed.set(true);
        }
    }

    private static final class CountingDeletedDao implements DeletedMessageDao {
        private final AtomicInteger deleteByDialogCalls;
        private final String mediaPath;

        CountingDeletedDao(AtomicInteger deleteByDialogCalls, String mediaPath) {
            this.deleteByDialogCalls = deleteByDialogCalls;
            this.mediaPath = mediaPath;
        }

        @Override public DeletedMessageFull getMessage(long u, long d, int m) { return null; }
        @Override public String getMediaPath(long u, long d, int m) { return mediaPath; }
        @Override public String getHqThumbPath(long u, long d, int m) { return null; }
        @Override public List<Long> getFakeIdsByMessage(long u, long d, int m) { return Collections.emptyList(); }
        @Override public List<Long> getFakeIdsByDialog(long u, long d) { return Collections.emptyList(); }
        @Override public List<Long> getFakeIdsByMessageIds(long u, long d, List<Integer> ids) { return Collections.emptyList(); }
        @Override public List<Long> getFakeIdsByUser(long u) { return Collections.emptyList(); }
        @Override public List<DeletedMessageFull> getMessages(long u, long d, long s, long e, int l) { return Collections.emptyList(); }
        @Override public List<DeletedMessageFull> getTopicMessages(long u, long d, long t, long s, long e, int l) { return Collections.emptyList(); }
        @Override public List<DeletedMessageFull> getThreadMessages(long u, long d, long t, long s, long e, int l) { return Collections.emptyList(); }
        @Override public List<DeletedMessageFull> getMessagesGrouped(long u, long d, long g) { return Collections.emptyList(); }
        @Override public List<DeletedMessageFull> getMessagesGroupedIn(long u, long d, List<Long> g) { return Collections.emptyList(); }
        @Override public List<DeletedMessageFull> getMessagesByDialog(long u, long d) { return Collections.emptyList(); }
        @Override public List<String> getMediaPathsByDialog(long u, long d) { return Collections.singletonList(mediaPath); }
        @Override public List<String> getHqThumbPathsByDialog(long u, long d) { return Collections.emptyList(); }
        @Override public List<String> getMediaPathsByUser(long u) { return Collections.emptyList(); }
        @Override public List<String> getHqThumbPathsByUser(long u) { return Collections.emptyList(); }
        @Override public List<String> getMediaPathsByIds(long u, long d, List<Integer> ids) { return Collections.emptyList(); }
        @Override public List<String> getHqThumbPathsByIds(long u, long d, List<Integer> ids) { return Collections.emptyList(); }
        @Override public int countMediaPathReferences(String p) { return 0; }
        @Override public List<String> getReferencedMediaPaths(List<String> p) { return Collections.emptyList(); }
        @Override public List<String> getReferencedHqThumbPaths(List<String> p) { return Collections.emptyList(); }
        @Override public List<DeletedMessageFull> getLatestMessages(long u, long d, int l) { return Collections.emptyList(); }
        @Override public List<DeletedMessageFull> getOlderMessagesBefore(long u, long d, int b, int l) { return Collections.emptyList(); }
        @Override public List<Integer> getExistingMessageIds(long u, long d, List<Integer> ids) { return Collections.emptyList(); }
        @Override public List<DeletedMessageFull> getMessagesByIds(long u, long d, List<Integer> ids) { return Collections.emptyList(); }
        @Override public long insert(DeletedMessage msg) { return 1L; }
        @Override public void insertReaction(DeletedMessageReaction reaction) {}
        @Override public int countByDialog(long u, long d) { return 0; }
        @Override public int countAll(long u) { return 0; }
        @Override public int countDialogs(long u) { return 0; }
        @Override public int countAllReactions() { return 0; }
        @Override public int countOrphanedReactions() { return 0; }
        @Override public boolean exists(long u, long d, long t, int m) { return false; }
        @Override public void deleteReactionsByParentFakeIds(long u, List<Long> ids) {}
        @Override public void deleteMessageRow(long u, long d, int m) {}
        @Override public void deleteMessageRowsByDialog(long u, long d) { deleteByDialogCalls.incrementAndGet(); }
        @Override public void deleteMessageRowsByIds(long u, long d, List<Integer> ids) {}
        @Override public void deleteMessageRowsByUser(long u) {}
        @Override public void updateMediaPathIfEmpty(long u, long d, int m, String p) {}
    }

    private static final class NoOpEditedDao implements EditedMessageDao {
        @Override public List<EditedMessage> getAllRevisions(long u, long d, long m) { return Collections.emptyList(); }
        @Override public void updateAttachmentForRevisionsBetweenDates(long u, long d, long m, String o, String n) {}
        @Override public EditedMessage getLastRevision(long u, long d, long m) { return null; }
        @Override public boolean hasAnyRevisions(long u, long d, long m) { return false; }
        @Override public List<Integer> getEditedMessageIdsByDialog(long u, long d) { return Collections.emptyList(); }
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
        @Override public void insert(EditedMessage r) {}
    }
}
