package io.github.chiyomeow.chiyogram.features.translator;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.UserConfig;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Pure-Java asynchronous translation task scheduler and lifecycle coordinator replacing legacy
 * Kotlin coroutine scopes ({@code AppScope.io}) for ChiyoGram translation pipelines.
 *
 * <p>Manages bounded background execution, cancellable retry backoff, scope-level teardown
 * ({@link #cancelScope(String)}), account-level teardown ({@link #cancelAccount(int)}), and
 * delivery-thread account ownership validation (detecting passive logout and slot reuse before
 * committing any result).
 */
public final class TranslationDispatcher {

    @FunctionalInterface
    public interface AccountUserIdResolver {
        long getCurrentUserId(int accountSlot);
    }

    @FunctionalInterface
    public interface ScheduledCancellable {
        void cancel();
    }

    @FunctionalInterface
    public interface DelayScheduler {
        ScheduledCancellable schedule(long delayMillis, Runnable action);
    }

    @FunctionalInterface
    public interface TranslationWork<T> {
        T execute(TranslationTaskContext context, TranslationCancellationToken cancellationToken) throws Exception;
    }

    @FunctionalInterface
    public interface ResultMapper<T> {
        T map(TranslationResult result, TranslationCancellationToken cancellationToken) throws Exception;
    }

    public interface AsyncWorkCallback<T> {
        void onSuccess(T result);

        void onError(TranslationException error);
    }

    @FunctionalInterface
    public interface AsyncTranslationWork<T> {
        void start(
                TranslationTaskContext context,
                TranslationCancellationToken cancellationToken,
                AsyncWorkCallback<T> callback
        ) throws Exception;
    }

    public static final int DEFAULT_ASYNC_CORE_POOL_SIZE = 4;
    public static final int DEFAULT_ASYNC_MAX_POOL_SIZE = 8;
    public static final int DEFAULT_ASYNC_QUEUE_CAPACITY = 256;
    public static final int DEFAULT_CORE_POOL_SIZE = 8;
    public static final int DEFAULT_MAX_POOL_SIZE = 16;
    public static final int DEFAULT_QUEUE_CAPACITY = 128;

    private static final class DefaultHolder {
        static final TranslationDispatcher INSTANCE = createDefault();
    }

    private static final AtomicInteger WORKER_SEQ = new AtomicInteger(1);

    private final Executor asyncDispatchExecutor;
    private final Executor blockingWorkExecutor;
    private final Executor resultExecutor;
    private final DelayScheduler delayScheduler;
    private final AccountUserIdResolver accountUserIdResolver;
    private final AtomicLong taskIdGenerator = new AtomicLong(1L);
    private final ConcurrentHashMap<Long, TranslationTaskHandle> activeTasks = new ConcurrentHashMap<>();

    public TranslationDispatcher(
            Executor workerExecutor,
            Executor resultExecutor,
            DelayScheduler delayScheduler,
            AccountUserIdResolver accountUserIdResolver
    ) {
        this(workerExecutor, workerExecutor, resultExecutor, delayScheduler, accountUserIdResolver);
    }

    public TranslationDispatcher(
            Executor asyncDispatchExecutor,
            Executor blockingWorkExecutor,
            Executor resultExecutor,
            DelayScheduler delayScheduler,
            AccountUserIdResolver accountUserIdResolver
    ) {
        if (asyncDispatchExecutor == null) {
            throw new IllegalArgumentException("asyncDispatchExecutor must not be null");
        }
        if (blockingWorkExecutor == null) {
            throw new IllegalArgumentException("blockingWorkExecutor must not be null");
        }
        if (resultExecutor == null) {
            throw new IllegalArgumentException("resultExecutor must not be null");
        }
        if (delayScheduler == null) {
            throw new IllegalArgumentException("delayScheduler must not be null");
        }
        this.asyncDispatchExecutor = asyncDispatchExecutor;
        this.blockingWorkExecutor = blockingWorkExecutor;
        this.resultExecutor = resultExecutor;
        this.delayScheduler = delayScheduler;
        this.accountUserIdResolver = accountUserIdResolver;
    }

    public static TranslationDispatcher getDefault() {
        return DefaultHolder.INSTANCE;
    }

    public static ThreadPoolExecutor createBoundedWorkerPool(int coreThreads, int maxThreads, int queueCapacity) {
        return createNamedBoundedPool("chiyo-translate-worker-", coreThreads, maxThreads, queueCapacity);
    }

    public static ThreadPoolExecutor createNamedBoundedPool(
            String namePrefix,
            int coreThreads,
            int maxThreads,
            int queueCapacity
    ) {
        String safePrefix = (namePrefix != null && !namePrefix.isEmpty()) ? namePrefix : "chiyo-translate-";
        ThreadFactory workerFactory = runnable -> {
            Thread thread = new Thread(runnable, safePrefix + WORKER_SEQ.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        };
        ThreadPoolExecutor workerPool = new ThreadPoolExecutor(
                coreThreads,
                maxThreads,
                30L,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(queueCapacity),
                workerFactory
        );
        workerPool.allowCoreThreadTimeOut(true);
        return workerPool;
    }

    private static TranslationDispatcher createDefault() {
        ThreadPoolExecutor asyncDispatchPool = createNamedBoundedPool(
                "chiyo-translate-async-",
                DEFAULT_ASYNC_CORE_POOL_SIZE,
                DEFAULT_ASYNC_MAX_POOL_SIZE,
                DEFAULT_ASYNC_QUEUE_CAPACITY
        );
        ThreadPoolExecutor blockingWorkPool = createNamedBoundedPool(
                "chiyo-translate-sync-",
                DEFAULT_CORE_POOL_SIZE,
                DEFAULT_MAX_POOL_SIZE,
                DEFAULT_QUEUE_CAPACITY
        );

        ScheduledThreadPoolExecutor timerPool = new ScheduledThreadPoolExecutor(1, runnable -> {
            Thread thread = new Thread(runnable, "chiyo-translate-timer");
            thread.setDaemon(true);
            return thread;
        });
        timerPool.setRemoveOnCancelPolicy(true);

        DelayScheduler scheduler = (delayMillis, action) -> {
            if (delayMillis <= 0L) {
                asyncDispatchPool.execute(action);
                return () -> {
                };
            }
            ScheduledFuture<?> future = timerPool.schedule(() -> {
                try {
                    asyncDispatchPool.execute(action);
                } catch (RejectedExecutionException overflow) {
                    // Never silently drop a scheduled retry and hang the task handle.
                    action.run();
                }
            }, delayMillis, TimeUnit.MILLISECONDS);
            return () -> future.cancel(false);
        };

        Executor uiExecutor = runnable -> {
            try {
                AndroidUtilities.runOnUIThread(runnable);
            } catch (Throwable ignore) {
                runnable.run();
            }
        };

        AccountUserIdResolver resolver = accountSlot -> {
            if (accountSlot < 0) {
                return TranslationTaskContext.UNBOUND_USER_ID;
            }
            try {
                return UserConfig.getInstance(accountSlot).getClientUserId();
            } catch (Throwable ignore) {
                return TranslationTaskContext.UNBOUND_USER_ID;
            }
        };

        return new TranslationDispatcher(asyncDispatchPool, blockingWorkPool, uiExecutor, scheduler, resolver);
    }

    public int getActiveTaskCount() {
        return activeTasks.size();
    }

    public TranslationTaskHandle submitEngine(
            TranslationEngine engine,
            TranslationRequest request,
            TranslationTaskCallback<TranslationResult> callback
    ) {
        return submitEngine(engine, request, TranslationRetryPolicy.NONE, callback);
    }

    public TranslationTaskHandle submitEngine(
            TranslationEngine engine,
            TranslationRequest request,
            TranslationRetryPolicy retryPolicy,
            TranslationTaskCallback<TranslationResult> callback
    ) {
        return submitEngine(engine, request, retryPolicy, (result, tok) -> result, callback);
    }

    public <T> TranslationTaskHandle submitEngine(
            TranslationEngine engine,
            TranslationRequest request,
            TranslationRetryPolicy retryPolicy,
            ResultMapper<T> resultMapper,
            TranslationTaskCallback<T> callback
    ) {
        if (engine == null) {
            throw new IllegalArgumentException("engine must not be null");
        }
        if (request == null) {
            throw new IllegalArgumentException("request must not be null");
        }
        if (resultMapper == null) {
            throw new IllegalArgumentException("resultMapper must not be null");
        }
        TranslationRetryPolicy effectivePolicy = retryPolicy != null ? retryPolicy : TranslationRetryPolicy.NONE;
        TranslationTaskContext context = request.getTaskContext();
        TranslationCancellationToken taskToken = createLinkedToken(request.getCancellationToken());
        TranslationRequest effectiveRequest = request.withCancellationToken(taskToken);

        TranslationTaskHandle handle = registerHandle(context, taskToken, callback);
        if (taskToken.isCancelled() || !handle.isOwnerValid()) {
            handle.cancel();
            return handle;
        }

        executeOnExecutorOrFail(asyncDispatchExecutor, handle, () ->
                runEngineAttempt(engine, effectiveRequest, effectivePolicy, resultMapper, handle, 1));
        return handle;
    }

    /**
     * Submits a non-blocking asynchronous composition (such as multi-step poll translation) on the
     * dedicated async-dispatch executor so it never consumes or blocks behind synchronous bridge
     * workers.
     */
    public <T> TranslationTaskHandle submitAsync(
            TranslationTaskContext context,
            AsyncTranslationWork<T> work,
            TranslationTaskCallback<T> callback
    ) {
        return submitAsync(context, null, work, callback);
    }

    public <T> TranslationTaskHandle submitAsync(
            TranslationTaskContext context,
            TranslationCancellationToken parentToken,
            AsyncTranslationWork<T> work,
            TranslationTaskCallback<T> callback
    ) {
        if (work == null) {
            throw new IllegalArgumentException("work must not be null");
        }
        TranslationTaskContext safeContext = context != null ? context : TranslationTaskContext.EMPTY;
        TranslationCancellationToken taskToken = createLinkedToken(parentToken);
        TranslationTaskHandle handle = registerHandle(safeContext, taskToken, callback);
        if (taskToken.isCancelled() || !handle.isOwnerValid()) {
            handle.cancel();
            return handle;
        }

        executeOnExecutorOrFail(asyncDispatchExecutor, handle, () -> {
            if (!handle.markRunningIfActive()) {
                return;
            }
            final AtomicBoolean settled = new AtomicBoolean(false);
            try {
                work.start(safeContext, taskToken, new AsyncWorkCallback<T>() {
                    @Override
                    public void onSuccess(T result) {
                        if (!settled.compareAndSet(false, true)) {
                            return;
                        }
                        if (!handle.isActiveAndValid()) {
                            handle.cancel();
                            return;
                        }
                        handle.postSuccess(result);
                    }

                    @Override
                    public void onError(TranslationException error) {
                        if (!settled.compareAndSet(false, true)) {
                            return;
                        }
                        TranslationException safeError = error != null
                                ? error
                                : new TranslationException(TranslationException.ErrorCode.UNKNOWN, "Translation failed");
                        if (safeError.isCancelled() || handle.isCancelled() || !handle.isOwnerValid()) {
                            handle.cancel();
                        } else {
                            handle.postError(safeError);
                        }
                    }
                });
            } catch (TranslationException e) {
                if (!settled.compareAndSet(false, true)) {
                    return;
                }
                if (e.isCancelled() || handle.isCancelled() || !handle.isOwnerValid()) {
                    handle.cancel();
                } else {
                    handle.postError(e);
                }
            } catch (Throwable t) {
                if (!settled.compareAndSet(false, true)) {
                    return;
                }
                if (handle.isCancelled() || !handle.isOwnerValid()) {
                    handle.cancel();
                } else {
                    handle.postError(wrapThrowable(t));
                }
            }
        });
        return handle;
    }

    public <T> TranslationTaskHandle submit(
            TranslationTaskContext context,
            TranslationWork<T> work,
            TranslationTaskCallback<T> callback
    ) {
        return submit(context, null, work, callback);
    }

    public <T> TranslationTaskHandle submit(
            TranslationTaskContext context,
            TranslationCancellationToken parentToken,
            TranslationWork<T> work,
            TranslationTaskCallback<T> callback
    ) {
        if (work == null) {
            throw new IllegalArgumentException("work must not be null");
        }
        TranslationTaskContext safeContext = context != null ? context : TranslationTaskContext.EMPTY;
        TranslationCancellationToken taskToken = createLinkedToken(parentToken);
        TranslationTaskHandle handle = registerHandle(safeContext, taskToken, callback);
        if (taskToken.isCancelled() || !handle.isOwnerValid()) {
            handle.cancel();
            return handle;
        }

        executeOnExecutorOrFail(blockingWorkExecutor, handle, () -> {
            if (!handle.markRunningIfActive()) {
                return;
            }
            try {
                T result = work.execute(safeContext, taskToken);
                if (!handle.isActiveAndValid()) {
                    handle.cancel();
                    return;
                }
                handle.postSuccess(result);
            } catch (TranslationException e) {
                if (e.isCancelled() || handle.isCancelled() || !handle.isOwnerValid()) {
                    handle.cancel();
                } else {
                    handle.postError(e);
                }
            } catch (Throwable t) {
                if (handle.isCancelled() || !handle.isOwnerValid()) {
                    handle.cancel();
                } else {
                    handle.postError(wrapThrowable(t));
                }
            }
        });
        return handle;
    }

    private void executeOnExecutorOrFail(Executor executor, TranslationTaskHandle handle, Runnable runnable) {
        try {
            executor.execute(runnable);
        } catch (RejectedExecutionException rejected) {
            if (handle.isCancelled() || !handle.isOwnerValid()) {
                handle.cancel();
            } else {
                handle.postError(TranslationException.serviceUnavailable(
                        "Translation worker queue is full", 0, false));
            }
        }
    }

    public int cancelScope(String scopeId) {
        if (scopeId == null || scopeId.trim().isEmpty()) {
            return 0;
        }
        String normalized = scopeId.trim();
        List<TranslationTaskHandle> toCancel = new ArrayList<>();
        for (TranslationTaskHandle handle : activeTasks.values()) {
            if (normalized.equals(handle.getContext().getScopeId())) {
                toCancel.add(handle);
            }
        }
        cancelHandles(toCancel);
        return toCancel.size();
    }

    public int cancelAccount(int accountSlot) {
        if (accountSlot < 0) {
            return 0;
        }
        List<TranslationTaskHandle> toCancel = new ArrayList<>();
        for (TranslationTaskHandle handle : activeTasks.values()) {
            if (handle.getContext().getAccountSlot() == accountSlot) {
                toCancel.add(handle);
            }
        }
        cancelHandles(toCancel);
        return toCancel.size();
    }

    public int cancelAll() {
        List<TranslationTaskHandle> toCancel = new ArrayList<>(activeTasks.values());
        cancelHandles(toCancel);
        return toCancel.size();
    }

    private static void cancelHandles(List<TranslationTaskHandle> toCancel) {
        if (toCancel.isEmpty()) {
            return;
        }
        // Two-phase bulk cancellation: mark EVERY handle and token cancelled before firing any
        // cancel listeners so slot-releasing listeners on in-flight tasks never start sibling tasks
        // queued in the exact same cancelled scope/account.
        List<TranslationTaskHandle.CancelEffects> effects = new ArrayList<>(toCancel.size());
        for (TranslationTaskHandle handle : toCancel) {
            effects.add(handle.prepareCancel());
        }
        for (int i = 0; i < toCancel.size(); i++) {
            toCancel.get(i).finishCancel(effects.get(i));
        }
    }

    private <T> void runEngineAttempt(
            TranslationEngine engine,
            TranslationRequest request,
            TranslationRetryPolicy retryPolicy,
            ResultMapper<T> resultMapper,
            TranslationTaskHandle handle,
            int attemptNumber
    ) {
        if (!handle.markRunningIfActive()) {
            return;
        }
        final AtomicBoolean attemptSettled = new AtomicBoolean(false);
        try {
            engine.translateAsync(request, new TranslationCallback() {
                @Override
                public void onSuccess(TranslationResult result) {
                    if (!attemptSettled.compareAndSet(false, true)) {
                        return;
                    }
                    if (!handle.isActiveAndValid()) {
                        handle.cancel();
                        return;
                    }
                    try {
                        T mapped = resultMapper.map(result, request.getCancellationToken());
                        if (!handle.isActiveAndValid()) {
                            handle.cancel();
                            return;
                        }
                        handle.postSuccess(mapped);
                    } catch (TranslationException e) {
                        if (e.isCancelled() || handle.isCancelled() || !handle.isOwnerValid()) {
                            handle.cancel();
                        } else {
                            handle.postError(e);
                        }
                    } catch (Throwable t) {
                        if (handle.isCancelled() || !handle.isOwnerValid()) {
                            handle.cancel();
                        } else {
                            handle.postError(wrapThrowable(t));
                        }
                    }
                }

                @Override
                public void onError(TranslationException error) {
                    if (!attemptSettled.compareAndSet(false, true)) {
                        return;
                    }
                    TranslationException safeError = error != null
                            ? error
                            : new TranslationException(TranslationException.ErrorCode.UNKNOWN, "Translation failed");
                    if (safeError.isCancelled() || handle.isCancelled() || !handle.isOwnerValid()) {
                        handle.cancel();
                        return;
                    }
                    if (retryPolicy.shouldRetry(safeError, attemptNumber)) {
                        scheduleRetry(engine, request, retryPolicy, resultMapper, handle, attemptNumber + 1);
                    } else {
                        handle.postError(safeError);
                    }
                }
            });
        } catch (Throwable t) {
            if (!attemptSettled.compareAndSet(false, true)) {
                return;
            }
            if (handle.isCancelled() || !handle.isOwnerValid()) {
                handle.cancel();
                return;
            }
            TranslationException wrapped = wrapThrowable(t);
            if (retryPolicy.shouldRetry(wrapped, attemptNumber)) {
                scheduleRetry(engine, request, retryPolicy, resultMapper, handle, attemptNumber + 1);
            } else {
                handle.postError(wrapped);
            }
        }
    }

    private <T> void scheduleRetry(
            TranslationEngine engine,
            TranslationRequest request,
            TranslationRetryPolicy retryPolicy,
            ResultMapper<T> resultMapper,
            TranslationTaskHandle handle,
            int nextAttemptNumber
    ) {
        if (!handle.isActiveAndValid()) {
            handle.cancel();
            return;
        }
        long delayMillis = retryPolicy.computeDelayMillis(nextAttemptNumber - 1);
        final AtomicBoolean fired = new AtomicBoolean(false);
        ScheduledCancellable scheduled;
        try {
            scheduled = delayScheduler.schedule(delayMillis, () -> {
                if (!fired.compareAndSet(false, true)) {
                    return;
                }
                if (!handle.isActiveAndValid()) {
                    handle.cancel();
                    return;
                }
                runEngineAttempt(engine, request, retryPolicy, resultMapper, handle, nextAttemptNumber);
            });
        } catch (RejectedExecutionException rejected) {
            if (handle.isCancelled() || !handle.isOwnerValid()) {
                handle.cancel();
            } else {
                handle.postError(TranslationException.serviceUnavailable(
                        "Translation retry queue is full", 0, false));
            }
            return;
        }
        if (scheduled != null) {
            handle.getCancellationToken().registerOnCancel(scheduled::cancel);
        }
    }

    private TranslationTaskHandle registerHandle(
            TranslationTaskContext context,
            TranslationCancellationToken token,
            TranslationTaskCallback<?> callback
    ) {
        long taskId = taskIdGenerator.getAndIncrement();
        TranslationTaskHandle handle = new TranslationTaskHandle(
                taskId,
                context,
                token,
                resultExecutor,
                accountUserIdResolver,
                () -> activeTasks.remove(taskId),
                callback
        );
        activeTasks.put(taskId, handle);
        token.registerOnCancel(handle::cancel);
        return handle;
    }

    private static TranslationCancellationToken createLinkedToken(TranslationCancellationToken parentToken) {
        TranslationCancellationToken child = new TranslationCancellationToken();
        if (parentToken != null && parentToken != TranslationCancellationToken.NONE) {
            if (parentToken.isCancelled()) {
                child.cancel();
            } else {
                parentToken.registerOnCancel(child::cancel);
            }
        }
        return child;
    }

    private static TranslationException wrapThrowable(Throwable t) {
        if (t instanceof TranslationException) {
            return (TranslationException) t;
        }
        if (t instanceof UnsupportedOperationException) {
            return new TranslationException(
                    TranslationException.ErrorCode.UNSUPPORTED_LANGUAGE,
                    t.getMessage() != null ? t.getMessage() : "Unsupported operation",
                    0,
                    false,
                    t
            );
        }
        return new TranslationException(
                TranslationException.ErrorCode.UNKNOWN,
                t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName(),
                0,
                false,
                t
        );
    }
}
