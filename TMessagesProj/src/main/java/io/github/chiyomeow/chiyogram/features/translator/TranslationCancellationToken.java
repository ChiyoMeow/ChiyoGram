package io.github.chiyomeow.chiyogram.features.translator;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Cooperative cancellation token for ChiyoGram translation requests.
 *
 * <p>Listeners registered after cancellation execute immediately so in-flight HTTP calls
 * abort promptly without retrying, falling back, or delivering stale callbacks.
 */
public final class TranslationCancellationToken {

    public static final TranslationCancellationToken NONE = new TranslationCancellationToken(false);

    private final boolean cancellable;
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private final Object lock = new Object();
    private List<Runnable> listeners;

    public TranslationCancellationToken() {
        this(true);
    }

    private TranslationCancellationToken(boolean cancellable) {
        this.cancellable = cancellable;
    }

    public boolean isCancelled() {
        return cancellable && cancelled.get();
    }

    public void cancel() {
        invokeCancelListeners(markCancelledAndDrainListeners());
    }

    /**
     * Atomically transitions this token to cancelled and drains its registered listeners without
     * invoking them yet. Used by {@link TranslationDispatcher} bulk cancellation so every token in
     * a cancelled scope/account is marked cancelled BEFORE any listener runs (preventing a
     * cancelled task's slot-release listener from starting a sibling task in the same scope).
     */
    List<Runnable> markCancelledAndDrainListeners() {
        if (!cancellable || !cancelled.compareAndSet(false, true)) {
            return null;
        }
        synchronized (lock) {
            List<Runnable> toRun = listeners;
            listeners = null;
            return toRun;
        }
    }

    static void invokeCancelListeners(List<Runnable> toRun) {
        if (toRun == null) {
            return;
        }
        for (Runnable listener : toRun) {
            try {
                listener.run();
            } catch (Throwable ignore) {
                // Best-effort cancellation cleanup must never mask cancellation itself.
            }
        }
    }

    public void registerOnCancel(Runnable onCancel) {
        if (!cancellable || onCancel == null) {
            return;
        }
        boolean runImmediately;
        synchronized (lock) {
            if (cancelled.get()) {
                runImmediately = true;
            } else {
                if (listeners == null) {
                    listeners = new ArrayList<>(2);
                }
                listeners.add(onCancel);
                runImmediately = false;
            }
        }
        if (runImmediately) {
            try {
                onCancel.run();
            } catch (Throwable ignore) {
            }
        }
    }

    public void throwIfCancelled() throws TranslationException {
        if (isCancelled()) {
            throw TranslationException.cancelled();
        }
    }
}
