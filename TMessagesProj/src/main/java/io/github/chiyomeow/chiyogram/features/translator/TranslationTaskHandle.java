package io.github.chiyomeow.chiyogram.features.translator;

import java.util.List;
import java.util.concurrent.Executor;

/**
 * Cancellable handle representing one task scheduled on {@link TranslationDispatcher}.
 *
 * <p>All terminal state transitions commit strictly on the dispatcher's result executor so
 * cancellations, scope teardowns, account logouts, or slot reuses occurring after network I/O
 * finishes (while delivery is still queued for the UI thread) deterministically suppress
 * {@code onSuccess}/{@code onError} and run {@code onCancelled} + {@code onFinished} once.
 */
public final class TranslationTaskHandle {

    public enum State {
        PENDING,
        RUNNING,
        SUCCEEDED,
        FAILED,
        CANCELLED
    }

    private final long taskId;
    private final TranslationTaskContext context;
    private final TranslationCancellationToken cancellationToken;
    private final Executor resultExecutor;
    private final TranslationDispatcher.AccountUserIdResolver accountUserIdResolver;
    private final Runnable onUnregister;
    private final TranslationTaskCallback<?> callback;

    private final Object stateLock = new Object();
    private State state = State.PENDING;
    private boolean cancelRequested = false;
    private boolean cancelDeliveryScheduled = false;
    private boolean terminated = false;
    private boolean unregistered = false;

    TranslationTaskHandle(
            long taskId,
            TranslationTaskContext context,
            TranslationCancellationToken cancellationToken,
            Executor resultExecutor,
            TranslationDispatcher.AccountUserIdResolver accountUserIdResolver,
            Runnable onUnregister,
            TranslationTaskCallback<?> callback
    ) {
        this.taskId = taskId;
        this.context = context != null ? context : TranslationTaskContext.EMPTY;
        this.cancellationToken = cancellationToken != null ? cancellationToken : new TranslationCancellationToken();
        this.resultExecutor = resultExecutor;
        this.accountUserIdResolver = accountUserIdResolver;
        this.onUnregister = onUnregister;
        this.callback = callback;
    }

    public long getTaskId() {
        return taskId;
    }

    public TranslationTaskContext getContext() {
        return context;
    }

    public TranslationCancellationToken getCancellationToken() {
        return cancellationToken;
    }

    public State getState() {
        synchronized (stateLock) {
            if (terminated) {
                return state;
            }
            if (cancelRequested) {
                return State.CANCELLED;
            }
            return state;
        }
    }

    public boolean isCancelled() {
        synchronized (stateLock) {
            return cancelRequested || state == State.CANCELLED || cancellationToken.isCancelled();
        }
    }

    public boolean isDone() {
        synchronized (stateLock) {
            return terminated;
        }
    }

    public boolean isOwnerValid() {
        if (!context.hasPinnedAccountOwner()) {
            return true;
        }
        if (accountUserIdResolver == null) {
            return true;
        }
        long currentUserId = accountUserIdResolver.getCurrentUserId(context.getAccountSlot());
        return currentUserId > 0L && currentUserId == context.getAccountUserId();
    }

    public boolean isActiveAndValid() {
        return !isCancelled() && !isDone() && isOwnerValid();
    }

    record CancelEffects(
            boolean shouldUnregister,
            boolean shouldScheduleDelivery,
            List<Runnable> tokenListeners
    ) {
        static final CancelEffects NONE = new CancelEffects(false, false, null);
    }

    public void cancel() {
        finishCancel(prepareCancel());
    }

    CancelEffects prepareCancel() {
        boolean shouldScheduleDelivery = false;
        boolean shouldUnregister = false;
        synchronized (stateLock) {
            if (terminated) {
                return CancelEffects.NONE;
            }
            cancelRequested = true;
            if (!unregistered) {
                unregistered = true;
                shouldUnregister = true;
            }
            if (!cancelDeliveryScheduled) {
                cancelDeliveryScheduled = true;
                shouldScheduleDelivery = true;
            }
        }
        List<Runnable> tokenListeners = cancellationToken.markCancelledAndDrainListeners();
        return new CancelEffects(shouldUnregister, shouldScheduleDelivery, tokenListeners);
    }

    void finishCancel(CancelEffects effects) {
        if (effects == null) {
            return;
        }
        if (effects.shouldUnregister() && onUnregister != null) {
            onUnregister.run();
        }
        TranslationCancellationToken.invokeCancelListeners(effects.tokenListeners());
        if (effects.shouldScheduleDelivery()) {
            resultExecutor.execute(this::deliverCancelledOnResultThread);
        }
    }

    boolean markRunningIfActive() {
        synchronized (stateLock) {
            if (terminated || cancelRequested || cancellationToken.isCancelled()) {
                return false;
            }
            if (state == State.PENDING) {
                state = State.RUNNING;
            }
        }
        if (!isOwnerValid()) {
            cancel();
            return false;
        }
        return true;
    }

    @SuppressWarnings("unchecked")
    <T> void postSuccess(T result) {
        synchronized (stateLock) {
            if (terminated || cancelRequested || cancellationToken.isCancelled()) {
                return;
            }
        }
        if (!isOwnerValid()) {
            cancel();
            return;
        }
        resultExecutor.execute(() -> deliverSuccessOnResultThread((TranslationTaskCallback<T>) callback, result));
    }

    void postError(TranslationException error) {
        TranslationException safeError = error != null
                ? error
                : new TranslationException(TranslationException.ErrorCode.UNKNOWN, "Translation failed");
        if (safeError.isCancelled()) {
            cancel();
            return;
        }
        synchronized (stateLock) {
            if (terminated || cancelRequested || cancellationToken.isCancelled()) {
                return;
            }
        }
        if (!isOwnerValid()) {
            cancel();
            return;
        }
        resultExecutor.execute(() -> deliverErrorOnResultThread(safeError));
    }

    private <T> void deliverSuccessOnResultThread(TranslationTaskCallback<T> typedCallback, T result) {
        boolean deliverAsCancelled;
        boolean shouldUnregister = false;
        boolean ownerValid = isOwnerValid();
        synchronized (stateLock) {
            if (terminated) {
                return;
            }
            deliverAsCancelled = cancelRequested || cancellationToken.isCancelled() || !ownerValid;
            if (deliverAsCancelled) {
                cancelRequested = true;
                state = State.CANCELLED;
            } else {
                state = State.SUCCEEDED;
            }
            terminated = true;
            if (!unregistered) {
                unregistered = true;
                shouldUnregister = true;
            }
        }
        if (shouldUnregister && onUnregister != null) {
            onUnregister.run();
        }
        if (deliverAsCancelled) {
            cancellationToken.cancel();
            invokeCancelledAndFinished(callback);
        } else {
            invokeSuccessAndFinished(typedCallback, result);
        }
    }

    private void deliverErrorOnResultThread(TranslationException error) {
        boolean deliverAsCancelled;
        boolean shouldUnregister = false;
        boolean ownerValid = isOwnerValid();
        synchronized (stateLock) {
            if (terminated) {
                return;
            }
            deliverAsCancelled = cancelRequested || cancellationToken.isCancelled() || !ownerValid || error.isCancelled();
            if (deliverAsCancelled) {
                cancelRequested = true;
                state = State.CANCELLED;
            } else {
                state = State.FAILED;
            }
            terminated = true;
            if (!unregistered) {
                unregistered = true;
                shouldUnregister = true;
            }
        }
        if (shouldUnregister && onUnregister != null) {
            onUnregister.run();
        }
        if (deliverAsCancelled) {
            cancellationToken.cancel();
            invokeCancelledAndFinished(callback);
        } else {
            invokeErrorAndFinished(callback, error);
        }
    }

    private void deliverCancelledOnResultThread() {
        boolean shouldUnregister = false;
        synchronized (stateLock) {
            if (terminated) {
                return;
            }
            cancelRequested = true;
            state = State.CANCELLED;
            terminated = true;
            if (!unregistered) {
                unregistered = true;
                shouldUnregister = true;
            }
        }
        if (shouldUnregister && onUnregister != null) {
            onUnregister.run();
        }
        cancellationToken.cancel();
        invokeCancelledAndFinished(callback);
    }

    private static <T> void invokeSuccessAndFinished(TranslationTaskCallback<T> cb, T result) {
        if (cb == null) {
            return;
        }
        try {
            cb.onSuccess(result);
        } finally {
            cb.onFinished();
        }
    }

    private static void invokeErrorAndFinished(TranslationTaskCallback<?> cb, TranslationException error) {
        if (cb == null) {
            return;
        }
        try {
            cb.onError(error);
        } finally {
            cb.onFinished();
        }
    }

    private static void invokeCancelledAndFinished(TranslationTaskCallback<?> cb) {
        if (cb == null) {
            return;
        }
        try {
            cb.onCancelled();
        } finally {
            cb.onFinished();
        }
    }
}
