package io.github.chiyomeow.chiyogram.features.translator;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.UserConfig;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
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

    private static TranslationDispatcher createDefault() {
        ThreadFactory workerFactory = runnable -> {
            Thread thread = new Thread(runnable, "chiyo-translate-worker-" + WORKER_SEQ.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        };
        ThreadPoolExecutor workerPool = new ThreadPoolExecutor(
                4,
                8,
                30L,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(),
                workerFactory
        );
        workerPool.allowCoreThreadTimeOut(true);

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
            ScheduledFuture<?> future = timerPool.schedule(() -> workerPool.execute(action), delayMillis, TimeUnit.MILLISECONDS);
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
        if (engine == null) {
            throw new IllegalArgumentException("engine must not be null");
        }
        if (request == null) {
            throw new IllegalArgumentException("request must not be null");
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

        workerExecutor.execute(() -> runEngineAttempt(engine, effectiveRequest, effectivePolicy, handle, 1));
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

        workerExecutor.execute(() -> {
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

    private void runEngineAttempt(
            TranslationEngine engine,
            TranslationRequest request,
            TranslationRetryPolicy retryPolicy,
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
                    handle.postSuccess(result);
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
                        scheduleRetry(engine, request, retryPolicy, handle, attemptNumber + 1);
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
                scheduleRetry(engine, request, retryPolicy, handle, attemptNumber + 1);
            } else {
                handle.postError(wrapped);
            }
        }
    }

    private void scheduleRetry(
            TranslationEngine engine,
            TranslationRequest request,
            TranslationRetryPolicy retryPolicy,
            TranslationTaskHandle handle,
            int nextAttemptNumber
    ) {
        if (!handle.isActiveAndValid()) {
            handle.cancel();
            return;
        }
        long delayMillis = retryPolicy.computeDelayMillis(nextAttemptNumber - 1);
        final AtomicBoolean fired = new AtomicBoolean(false);
        ScheduledCancellable scheduled = delayScheduler.schedule(delayMillis, () -> {
            if (!fired.compareAndSet(false, true)) {
                return;
            }
            if (!handle.isActiveAndValid()) {
                handle.cancel();
                return;
            }
            runEngineAttempt(engine, request, retryPolicy, handle, nextAttemptNumber);
        });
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
