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

    public static final int DEFAULT_CORE_POOL_SIZE = 8;
    public static final int DEFAULT_MAX_POOL_SIZE = 16;
    public static final int DEFAULT_QUEUE_CAPACITY = 256;

    private static final class DefaultHolder {
        static final TranslationDispatcher INSTANCE = createDefault();
    }

    private static final AtomicInteger WORKER_SEQ = new AtomicInteger(1);

    private final Executor workerExecutor;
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
        if (workerExecutor == null) {
            throw new IllegalArgumentException("workerExecutor must not be null");
        }
        if (resultExecutor == null) {
            throw new IllegalArgumentException("resultExecutor must not be null");
        }
        if (delayScheduler == null) {
            throw new IllegalArgumentException("delayScheduler must not be null");
        }
        this.workerExecutor = workerExecutor;
        this.resultExecutor = resultExecutor;
        this.delayScheduler = delayScheduler;
        this.accountUserIdResolver = accountUserIdResolver;
    }

    public static TranslationDispatcher getDefault() {
        return DefaultHolder.INSTANCE;
    }

    static ThreadPoolExecutor createBoundedWorkerPool(int coreThreads, int maxThreads, int queueCapacity) {
        ThreadFactory workerFactory = runnable -> {
            Thread thread = new Thread(runnable, "chiyo-translate-worker-" + WORKER_SEQ.getAndIncrement());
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
        ThreadPoolExecutor workerPool = createBoundedWorkerPool(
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
                workerPool.execute(action);
                return () -> {
                };
            }
            ScheduledFuture<?> future = timerPool.schedule(() -> {
                try {
                    workerPool.execute(action);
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

        return new TranslationDispatcher(workerPool, uiExecutor, scheduler, resolver);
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

        executeOnWorkerOrFail(handle, () ->
                runEngineAttempt(engine, effectiveRequest, effectivePolicy, resultMapper, handle, 1));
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

        executeOnWorkerOrFail(handle, () -> {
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

    private void executeOnWorkerOrFail(TranslationTaskHandle handle, Runnable runnable) {
        try {
            workerExecutor.execute(runnable);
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
        for (TranslationTaskHandle handle : toCancel) {
            handle.cancel();
        }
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
        for (TranslationTaskHandle handle : toCancel) {
            handle.cancel();
        }
        return toCancel.size();
    }

    public int cancelAll() {
        List<TranslationTaskHandle> toCancel = new ArrayList<>(activeTasks.values());
        for (TranslationTaskHandle handle : toCancel) {
            handle.cancel();
        }
        return toCancel.size();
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
