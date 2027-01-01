package io.github.chiyomeow.chiyogram.features.translator;

import org.junit.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Deterministic pure-JVM unit tests for {@link TranslationDispatcher}, {@link TranslationTaskHandle},
 * and {@link TranslationTaskContext}.
 *
 * <p>Covers pre-start cancel, in-flight cancel, post-HTTP/pre-UI cancel, retries and backoff cancel,
 * scope destruction, account logout, account slot reuse, and foreground account switching without
 * relying on {@code Thread.sleep}.
 */
public class TranslationTaskDispatcherTest {

    private static final class ManualExecutor implements Executor {
        private final Deque<Runnable> queue = new ArrayDeque<>();

        @Override
        public void execute(Runnable command) {
            queue.addLast(command);
        }

        int size() {
            return queue.size();
        }

        boolean runNext() {
            Runnable next = queue.pollFirst();
            if (next == null) {
                return false;
            }
            next.run();
            return true;
        }

        int drainAll() {
            int count = 0;
            while (runNext()) {
                count++;
            }
            return count;
        }
    }

    private static final class ManualDelayScheduler implements TranslationDispatcher.DelayScheduler {
        static final class PendingDelay {
            final long delayMillis;
            final Runnable action;
            boolean cancelled;
            boolean executed;

            PendingDelay(long delayMillis, Runnable action) {
                this.delayMillis = delayMillis;
                this.action = action;
            }

            void fire() {
                if (!cancelled && !executed) {
                    executed = true;
                    action.run();
                }
            }
        }

        final List<PendingDelay> scheduled = new ArrayList<>();

        @Override
        public TranslationDispatcher.ScheduledCancellable schedule(long delayMillis, Runnable action) {
            PendingDelay entry = new PendingDelay(delayMillis, action);
            scheduled.add(entry);
            return () -> entry.cancelled = true;
        }
    }

    private static final class RecordingCallback<T> implements TranslationTaskCallback<T> {
        final List<T> successes = new ArrayList<>();
        final List<TranslationException> errors = new ArrayList<>();
        int cancelledCount;
        int finishedCount;

        @Override
        public void onSuccess(T result) {
            successes.add(result);
        }

        @Override
        public void onError(TranslationException error) {
            errors.add(error);
        }

        @Override
        public void onCancelled() {
            cancelledCount++;
        }

        @Override
        public void onFinished() {
            finishedCount++;
        }
    }

    private static final class ControlledEngine implements TranslationEngine {
        final List<TranslationRequest> receivedRequests = new ArrayList<>();
        final List<TranslationCallback> pendingCallbacks = new ArrayList<>();
        final AtomicInteger transportCancelledCount = new AtomicInteger(0);

        @Override
        public int getProviderId() {
            return TranslationProviderId.GOOGLE;
        }

        @Override
        public boolean supportsTargetLanguage(String canonicalTargetLang) {
            return true;
        }

        @Override
        public TranslationResult translate(TranslationRequest request) {
            return new TranslationResult("sync:" + request.getText(), "en", getProviderId());
        }

        @Override
        public void translateAsync(TranslationRequest request, TranslationCallback callback) {
            receivedRequests.add(request);
            request.getCancellationToken().registerOnCancel(transportCancelledCount::incrementAndGet);
            pendingCallbacks.add(callback);
        }
    }

    @Test
    public void cancelBeforeStartSkipsNetworkAndRunsUiCleanupOnce() {
        ManualExecutor worker = new ManualExecutor();
        ManualExecutor ui = new ManualExecutor();
        ManualDelayScheduler timer = new ManualDelayScheduler();
        TranslationDispatcher dispatcher = new TranslationDispatcher(worker, ui, timer, slot -> 100L);

        ControlledEngine engine = new ControlledEngine();
        RecordingCallback<TranslationResult> callback = new RecordingCallback<>();
        TranslationTaskContext ctx = TranslationTaskContext.builder().account(0, 100L).scopeId("chat:0:1").build();
        TranslationRequest request = new TranslationRequest("hello", "auto", "zh-CN", false, null, ctx);

        TranslationTaskHandle handle = dispatcher.submitEngine(engine, request, callback);
        assertEquals(TranslationTaskHandle.State.PENDING, handle.getState());
        assertEquals(1, dispatcher.getActiveTaskCount());

        // Cancel before worker picks up the task.
        handle.cancel();
        assertTrue(handle.isCancelled());
        assertEquals(0, dispatcher.getActiveTaskCount());

        // Worker drains -> must NOT invoke engine.
        worker.drainAll();
        assertEquals(0, engine.receivedRequests.size());
        assertEquals(0, engine.transportCancelledCount.get());

        // UI drains -> onCancelled + onFinished exactly once.
        ui.drainAll();
        assertTrue(handle.isDone());
        assertEquals(TranslationTaskHandle.State.CANCELLED, handle.getState());
        assertEquals(0, callback.successes.size());
        assertEquals(0, callback.errors.size());
        assertEquals(1, callback.cancelledCount);
        assertEquals(1, callback.finishedCount);
    }

    @Test
    public void cancelInFlightAbortsTransportAndSuppressesLateResponse() {
        ManualExecutor worker = new ManualExecutor();
        ManualExecutor ui = new ManualExecutor();
        ManualDelayScheduler timer = new ManualDelayScheduler();
        TranslationDispatcher dispatcher = new TranslationDispatcher(worker, ui, timer, slot -> 100L);

        ControlledEngine engine = new ControlledEngine();
        RecordingCallback<TranslationResult> callback = new RecordingCallback<>();
        TranslationRequest request = new TranslationRequest("hello", "auto", "zh-CN", false, null,
                TranslationTaskContext.builder().account(0, 100L).build());

        TranslationTaskHandle handle = dispatcher.submitEngine(engine, request, callback);
        worker.drainAll();
        assertEquals(1, engine.receivedRequests.size());
        assertEquals(TranslationTaskHandle.State.RUNNING, handle.getState());

        // Cancel while HTTP call is in flight.
        handle.cancel();
        assertEquals(1, engine.transportCancelledCount.get());
        assertEquals(0, dispatcher.getActiveTaskCount());

        // Even if the transport races and invokes onSuccess afterward, it must be suppressed.
        engine.pendingCallbacks.get(0).onSuccess(new TranslationResult("late", "en", TranslationProviderId.GOOGLE));
        ui.drainAll();

        assertEquals(TranslationTaskHandle.State.CANCELLED, handle.getState());
        assertEquals(0, callback.successes.size());
        assertEquals(0, callback.errors.size());
        assertEquals(1, callback.cancelledCount);
        assertEquals(1, callback.finishedCount);
    }

    @Test
    public void cancelAfterHttpCompletedWhileUiCallbackQueuedSuppressesSuccess() {
        ManualExecutor worker = new ManualExecutor();
        ManualExecutor ui = new ManualExecutor();
        ManualDelayScheduler timer = new ManualDelayScheduler();
        TranslationDispatcher dispatcher = new TranslationDispatcher(worker, ui, timer, slot -> 100L);

        ControlledEngine engine = new ControlledEngine();
        RecordingCallback<TranslationResult> callback = new RecordingCallback<>();
        TranslationRequest request = new TranslationRequest("hello", "auto", "zh-CN", false, null,
                TranslationTaskContext.builder().account(0, 100L).scopeId("chat:0:99").build());

        TranslationTaskHandle handle = dispatcher.submitEngine(engine, request, callback);
        worker.drainAll();

        // HTTP completes and posts delivery runnable onto UI queue.
        engine.pendingCallbacks.get(0).onSuccess(new TranslationResult("你好", "en", TranslationProviderId.GOOGLE));
        assertEquals(1, ui.size());
        // Still tracked in activeTasks until UI delivery commits!
        assertEquals(1, dispatcher.getActiveTaskCount());

        // Page closes before UI thread drains the queued success callback.
        assertEquals(1, dispatcher.cancelScope("chat:0:99"));
        assertEquals(0, dispatcher.getActiveTaskCount());

        ui.drainAll();
        assertEquals(TranslationTaskHandle.State.CANCELLED, handle.getState());
        assertEquals(0, callback.successes.size());
        assertEquals(0, callback.errors.size());
        assertEquals(1, callback.cancelledCount);
        assertEquals(1, callback.finishedCount);
    }

    @Test
    public void retrySucceedsOnTransientFailureAndCancelDuringBackoffStopsFurtherAttempts() {
        ManualExecutor worker = new ManualExecutor();
        ManualExecutor ui = new ManualExecutor();
        ManualDelayScheduler timer = new ManualDelayScheduler();
        TranslationDispatcher dispatcher = new TranslationDispatcher(worker, ui, timer, slot -> 100L);
        TranslationRetryPolicy policy = new TranslationRetryPolicy(3, 500L, 4000L);

        // Case 1: transient failure -> backoff -> second attempt succeeds.
        ControlledEngine engine1 = new ControlledEngine();
        RecordingCallback<TranslationResult> cb1 = new RecordingCallback<>();
        TranslationTaskHandle h1 = dispatcher.submitEngine(engine1,
                TranslationRequest.of("retry me", "auto", "zh-CN"), policy, cb1);
        worker.drainAll();
        assertEquals(1, engine1.receivedRequests.size());

        engine1.pendingCallbacks.get(0).onError(TranslationException.networkError("timeout", null));
        assertEquals(1, timer.scheduled.size());
        assertEquals(500L, timer.scheduled.get(0).delayMillis);
        assertEquals(0, ui.size());

        timer.scheduled.get(0).fire();
        assertEquals(2, engine1.receivedRequests.size());
        engine1.pendingCallbacks.get(1).onSuccess(new TranslationResult("重试成功", "en", TranslationProviderId.GOOGLE));
        ui.drainAll();

        assertEquals(TranslationTaskHandle.State.SUCCEEDED, h1.getState());
        assertEquals(1, cb1.successes.size());
        assertEquals("重试成功", cb1.successes.get(0).translatedText());
        assertEquals(1, cb1.finishedCount);
        assertEquals(0, dispatcher.getActiveTaskCount());

        // Case 2: cancel during retry backoff cancels scheduled timer immediately and blocks retry.
        ControlledEngine engine2 = new ControlledEngine();
        RecordingCallback<TranslationResult> cb2 = new RecordingCallback<>();
        TranslationTaskHandle h2 = dispatcher.submitEngine(engine2,
                TranslationRequest.of("cancel backoff", "auto", "zh-CN"), policy, cb2);
        worker.drainAll();
        engine2.pendingCallbacks.get(0).onError(TranslationException.rateLimited("429", 429));
        assertEquals(2, timer.scheduled.size());
        ManualDelayScheduler.PendingDelay backoff = timer.scheduled.get(1);
        assertFalse(backoff.cancelled);

        h2.cancel();
        assertTrue(backoff.cancelled);
        backoff.fire(); // must be a no-op
        assertEquals(1, engine2.receivedRequests.size());

        ui.drainAll();
        assertEquals(TranslationTaskHandle.State.CANCELLED, h2.getState());
        assertEquals(0, cb2.successes.size());
        assertEquals(0, cb2.errors.size());
        assertEquals(1, cb2.cancelledCount);
        assertEquals(1, cb2.finishedCount);

        // Case 3: terminal error (INVALID_API_KEY) never retries.
        ControlledEngine engine3 = new ControlledEngine();
        RecordingCallback<TranslationResult> cb3 = new RecordingCallback<>();
        TranslationTaskHandle h3 = dispatcher.submitEngine(engine3,
                TranslationRequest.of("bad key", "auto", "zh-CN"), policy, cb3);
        worker.drainAll();
        engine3.pendingCallbacks.get(0).onError(TranslationException.invalidApiKey("403", 403));
        assertEquals(2, timer.scheduled.size()); // no new retry scheduled
        ui.drainAll();

        assertEquals(TranslationTaskHandle.State.FAILED, h3.getState());
        assertEquals(1, cb3.errors.size());
        assertEquals(TranslationException.ErrorCode.INVALID_API_KEY, cb3.errors.get(0).getErrorCode());
        assertEquals(1, cb3.finishedCount);
    }

    @Test
    public void scopeAndAccountCancellationAreIsolated() {
        ManualExecutor worker = new ManualExecutor();
        ManualExecutor ui = new ManualExecutor();
        ManualDelayScheduler timer = new ManualDelayScheduler();
        Map<Integer, Long> accounts = new HashMap<>();
        accounts.put(0, 1001L);
        accounts.put(1, 2002L);
        TranslationDispatcher dispatcher = new TranslationDispatcher(
                worker, ui, timer, slot -> accounts.getOrDefault(slot, 0L));

        ControlledEngine engine = new ControlledEngine();
        RecordingCallback<TranslationResult> cbScopeA = new RecordingCallback<>();
        RecordingCallback<TranslationResult> cbScopeB = new RecordingCallback<>();
        RecordingCallback<TranslationResult> cbAcc1 = new RecordingCallback<>();

        TranslationTaskHandle hA = dispatcher.submitEngine(engine,
                new TranslationRequest("a", "auto", "zh-CN", false, null,
                        TranslationTaskContext.builder().account(0, 1001L).scopeId("chat:0:-1").build()), cbScopeA);
        TranslationTaskHandle hB = dispatcher.submitEngine(engine,
                new TranslationRequest("b", "auto", "zh-CN", false, null,
                        TranslationTaskContext.builder().account(0, 1001L).scopeId("chat:0:-2").build()), cbScopeB);
        TranslationTaskHandle hC = dispatcher.submitEngine(engine,
                new TranslationRequest("c", "auto", "zh-CN", false, null,
                        TranslationTaskContext.builder().account(1, 2002L).scopeId("chat:1:-1").build()), cbAcc1);
        worker.drainAll();

        // Closing chat:0:-1 cancels only hA.
        assertEquals(1, dispatcher.cancelScope("chat:0:-1"));
        assertTrue(hA.isCancelled());
        assertFalse(hB.isCancelled());
        assertFalse(hC.isCancelled());

        // Logging out account 0 cancels hB but leaves account 1's hC running.
        assertEquals(1, dispatcher.cancelAccount(0));
        assertTrue(hB.isCancelled());
        assertFalse(hC.isCancelled());

        // Account 1 completes normally.
        engine.pendingCallbacks.get(2).onSuccess(new TranslationResult("ok-acc1", "en", TranslationProviderId.GOOGLE));
        ui.drainAll();

        assertEquals(1, cbScopeA.cancelledCount);
        assertEquals(1, cbScopeA.finishedCount);
        assertEquals(1, cbScopeB.cancelledCount);
        assertEquals(1, cbScopeB.finishedCount);
        assertEquals(1, cbAcc1.successes.size());
        assertEquals("ok-acc1", cbAcc1.successes.get(0).translatedText());
        assertEquals(1, cbAcc1.finishedCount);
        assertEquals(0, dispatcher.getActiveTaskCount());
    }

    @Test
    public void passiveLogoutAndSlotReuseDropQueuedSuccessOnUiThreadWhileForegroundSwitchStillDelivers() {
        ManualExecutor worker = new ManualExecutor();
        ManualExecutor ui = new ManualExecutor();
        ManualDelayScheduler timer = new ManualDelayScheduler();
        Map<Integer, Long> accounts = new HashMap<>();
        accounts.put(0, 1001L);
        accounts.put(1, 2002L);
        AtomicInteger selectedForegroundSlot = new AtomicInteger(0);
        TranslationDispatcher dispatcher = new TranslationDispatcher(
                worker, ui, timer, slot -> accounts.getOrDefault(slot, 0L));

        ControlledEngine engine = new ControlledEngine();
        RecordingCallback<TranslationResult> cbSlotReuse = new RecordingCallback<>();
        RecordingCallback<TranslationResult> cbLogout = new RecordingCallback<>();
        RecordingCallback<TranslationResult> cbForegroundSwitch = new RecordingCallback<>();

        // Task 1: account 0 (user 1001), HTTP succeeds, then slot 0 is reused by user 9999 before UI drains.
        TranslationTaskHandle hReuse = dispatcher.submitEngine(engine,
                new TranslationRequest("reuse", "auto", "zh-CN", false, null,
                        TranslationTaskContext.builder().account(0, 1001L).dialogId(-10L).messageId(1).build()),
                cbSlotReuse);

        // Task 2: account 1 (user 2002), foreground switches to slot 0 while running; account 1 stays logged in.
        TranslationTaskHandle hSwitch = dispatcher.submitEngine(engine,
                new TranslationRequest("switch", "auto", "zh-CN", false, null,
                        TranslationTaskContext.builder().account(1, 2002L).dialogId(-20L).messageId(2).build()),
                cbForegroundSwitch);

        worker.drainAll();
        selectedForegroundSlot.set(0);

        engine.pendingCallbacks.get(0).onSuccess(new TranslationResult("stale-user-1001", "en", TranslationProviderId.GOOGLE));
        engine.pendingCallbacks.get(1).onSuccess(new TranslationResult("valid-user-2002", "en", TranslationProviderId.GOOGLE));

        // Slot 0 logs out and another user (9999) logs into slot 0 BEFORE UI delivers!
        accounts.put(0, 9999L);

        // Also submit Task 3 bound to old user 1001 after logout -> rejected immediately before worker runs.
        accounts.put(2, 0L);
        TranslationTaskHandle hLogout = dispatcher.submitEngine(engine,
                new TranslationRequest("logged-out", "auto", "zh-CN", false, null,
                        TranslationTaskContext.builder().account(2, 3003L).build()),
                cbLogout);

        worker.drainAll();
        ui.drainAll();

        // Slot reuse dropped stale result cleanly.
        assertEquals(TranslationTaskHandle.State.CANCELLED, hReuse.getState());
        assertEquals(0, cbSlotReuse.successes.size());
        assertEquals(1, cbSlotReuse.cancelledCount);
        assertEquals(1, cbSlotReuse.finishedCount);

        // Passive logout before start never hit network.
        assertEquals(TranslationTaskHandle.State.CANCELLED, hLogout.getState());
        assertEquals(2, engine.receivedRequests.size());
        assertEquals(1, cbLogout.cancelledCount);
        assertEquals(1, cbLogout.finishedCount);

        // Foreground switch did NOT prevent valid pinned account 1 from delivering.
        assertEquals(TranslationTaskHandle.State.SUCCEEDED, hSwitch.getState());
        assertEquals(1, cbForegroundSwitch.successes.size());
        assertEquals("valid-user-2002", cbForegroundSwitch.successes.get(0).translatedText());
        assertEquals(1, cbForegroundSwitch.finishedCount);
        assertEquals(0, selectedForegroundSlot.get());
        assertEquals(0, dispatcher.getActiveTaskCount());
    }

    @Test
    public void genericSubmitPropagatesContextAndCancellationCleanly() {
        ManualExecutor worker = new ManualExecutor();
        ManualExecutor ui = new ManualExecutor();
        ManualDelayScheduler timer = new ManualDelayScheduler();
        TranslationDispatcher dispatcher = new TranslationDispatcher(worker, ui, timer, slot -> 555L);

        AtomicReference<String> seenContext = new AtomicReference<>();
        AtomicBoolean cancelledObserved = new AtomicBoolean(false);
        RecordingCallback<String> callback = new RecordingCallback<>();
        TranslationTaskContext ctx = TranslationTaskContext.builder()
                .account(0, 555L)
                .dialogId(-77L)
                .messageId(42)
                .chatContext("Prior message for disambiguation")
                .build();

        TranslationTaskHandle handle = dispatcher.submit(ctx, (taskCtx, token) -> {
            seenContext.set(taskCtx.getChatContext());
            token.registerOnCancel(() -> cancelledObserved.set(true));
            return "translated:" + taskCtx.getMessageId();
        }, callback);

        worker.drainAll();
        ui.drainAll();

        assertEquals(TranslationTaskHandle.State.SUCCEEDED, handle.getState());
        assertEquals("Prior message for disambiguation", seenContext.get());
        assertFalse(cancelledObserved.get());
        assertEquals(1, callback.successes.size());
        assertEquals("translated:42", callback.successes.get(0));
        assertEquals(1, callback.finishedCount);
        assertNull(TranslationTaskContext.EMPTY.getChatContext());
    }

    @Test
    public void boundedWorkerPoolScalesBeyondCoreAndRejectedTasksDeliverStructuredErrorWithoutLeaking() throws Exception {
        // 1) Bounded pool scales beyond corePoolSize (2 -> 4) when queue (cap=1) fills
        ThreadPoolExecutor pool = TranslationDispatcher.createBoundedWorkerPool(2, 4, 1);
        CountDownLatch releaseBlockers = new CountDownLatch(1);
        CountDownLatch fourRunning = new CountDownLatch(4);
        try {
            for (int i = 0; i < 4; i++) {
                pool.execute(() -> {
                    fourRunning.countDown();
                    try {
                        releaseBlockers.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                });
            }
            // Wait briefly for queue+max scaling (2 core + 1 queued + 1 triggers thread #3, etc.)
            // Submitting 5th guarantees thread #4 starts even if 1 item sits in queue.
            pool.execute(() -> {
                fourRunning.countDown();
                try {
                    releaseBlockers.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            });
            assertTrue("Bounded pool must grow beyond core threads up to maxPoolSize",
                    fourRunning.await(5, TimeUnit.SECONDS));
            assertTrue("Pool size must exceed core=2 (actual=" + pool.getPoolSize() + ")",
                    pool.getPoolSize() > 2);
        } finally {
            releaseBlockers.countDown();
            pool.shutdownNow();
        }

        // 2) RejectedExecutionException delivers SERVICE_UNAVAILABLE error cleanly and unregisters task
        Executor rejectingExecutor = cmd -> {
            throw new RejectedExecutionException("queue full");
        };
        ManualExecutor ui = new ManualExecutor();
        ManualDelayScheduler timer = new ManualDelayScheduler();
        TranslationDispatcher dispatcher = new TranslationDispatcher(rejectingExecutor, ui, timer, slot -> 100L);

        RecordingCallback<TranslationResult> engineCb = new RecordingCallback<>();
        TranslationTaskHandle engineHandle = dispatcher.submitEngine(
                new ControlledEngine(),
                TranslationRequest.of("overflow", "auto", "en"),
                engineCb
        );
        RecordingCallback<String> workCb = new RecordingCallback<>();
        TranslationTaskHandle workHandle = dispatcher.submit(
                TranslationTaskContext.EMPTY,
                (ctx, tok) -> "never",
                workCb
        );

        ui.drainAll();

        assertEquals(TranslationTaskHandle.State.FAILED, engineHandle.getState());
        assertEquals(1, engineCb.errors.size());
        assertEquals(TranslationException.ErrorCode.SERVICE_UNAVAILABLE, engineCb.errors.get(0).getErrorCode());
        assertEquals(1, engineCb.finishedCount);

        assertEquals(TranslationTaskHandle.State.FAILED, workHandle.getState());
        assertEquals(1, workCb.errors.size());
        assertEquals(TranslationException.ErrorCode.SERVICE_UNAVAILABLE, workCb.errors.get(0).getErrorCode());
        assertEquals(1, workCb.finishedCount);
        assertEquals(0, dispatcher.getActiveTaskCount());
    }

    @Test
    public void isolatedAsyncPoolStartsImmediatelyWhileBlockingPoolIsSaturatedAndRecoversAfterRelease() throws Exception {
        ThreadPoolExecutor asyncPool = TranslationDispatcher.createNamedBoundedPool("test-async-", 2, 2, 16);
        ThreadPoolExecutor blockingPool = TranslationDispatcher.createNamedBoundedPool("test-sync-", 2, 2, 1);
        try {
            TranslationDispatcher isolated = new TranslationDispatcher(
                    asyncPool, blockingPool, Runnable::run, (d, a) -> () -> {}, slot -> 1001L
            );

            CountDownLatch twoBlockingStarted = new CountDownLatch(2);
            CountDownLatch releaseBlockers = new CountDownLatch(1);
            CountDownLatch blockersFinished = new CountDownLatch(3);

            // Saturate blocking pool: 2 active + 1 queued = full!
            for (int i = 0; i < 3; i++) {
                isolated.submit(TranslationTaskContext.EMPTY, (ctx, tok) -> {
                    twoBlockingStarted.countDown();
                    releaseBlockers.await(5, TimeUnit.SECONDS);
                    return "sync-ok";
                }, new TranslationTaskCallback<String>() {
                    @Override
                    public void onSuccess(String result) {
                    }

                    @Override
                    public void onError(TranslationException error) {
                    }

                    @Override
                    public void onFinished() {
                        blockersFinished.countDown();
                    }
                });
            }
            assertTrue(twoBlockingStarted.await(5, TimeUnit.SECONDS));

            // 4th blocking task overflows bounded queue -> structured SERVICE_UNAVAILABLE error!
            CountDownLatch overflowDone = new CountDownLatch(1);
            AtomicReference<TranslationException> overflowErr = new AtomicReference<>();
            isolated.submit(TranslationTaskContext.EMPTY, (ctx, tok) -> "overflow",
                    new TranslationTaskCallback<String>() {
                        @Override
                        public void onSuccess(String result) {
                        }

                        @Override
                        public void onError(TranslationException error) {
                            overflowErr.set(error);
                        }

                        @Override
                        public void onFinished() {
                            overflowDone.countDown();
                        }
                    });
            assertTrue(overflowDone.await(5, TimeUnit.SECONDS));
            assertEquals(TranslationException.ErrorCode.SERVICE_UNAVAILABLE, overflowErr.get().getErrorCode());

            // Meanwhile, an unrelated async task on asyncPool MUST start & complete IMMEDIATELY!
            CountDownLatch fastAsyncDone = new CountDownLatch(1);
            AtomicReference<String> fastResult = new AtomicReference<>();
            isolated.submitAsync(TranslationTaskContext.EMPTY, (ctx, tok, cb) -> cb.onSuccess("fast-async"),
                    new TranslationTaskCallback<String>() {
                        @Override
                        public void onSuccess(String result) {
                            fastResult.set(result);
                            fastAsyncDone.countDown();
                        }

                        @Override
                        public void onError(TranslationException error) {
                        }
                    });
            assertTrue("Unrelated async task must run immediately even when blocking pool is saturated",
                    fastAsyncDone.await(2, TimeUnit.SECONDS));
            assertEquals("fast-async", fastResult.get());

            // Release blockers -> blocking pool MUST recover cleanly and execute subsequent tasks!
            releaseBlockers.countDown();
            assertTrue(blockersFinished.await(5, TimeUnit.SECONDS));

            CountDownLatch recoveredDone = new CountDownLatch(1);
            AtomicReference<String> recoveredOut = new AtomicReference<>();
            isolated.submit(TranslationTaskContext.EMPTY, (ctx, tok) -> "recovered",
                    new TranslationTaskCallback<String>() {
                        @Override
                        public void onSuccess(String result) {
                            recoveredOut.set(result);
                            recoveredDone.countDown();
                        }

                        @Override
                        public void onError(TranslationException error) {
                        }
                    });
            assertTrue("Blocking pool must recover cleanly after saturation drains",
                    recoveredDone.await(5, TimeUnit.SECONDS));
            assertEquals("recovered", recoveredOut.get());
            assertEquals(0, isolated.getActiveTaskCount());
        } finally {
            asyncPool.shutdownNow();
            blockingPool.shutdownNow();
        }
    }
}
