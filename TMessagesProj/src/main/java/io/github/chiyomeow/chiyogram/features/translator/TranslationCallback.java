package io.github.chiyomeow.chiyogram.features.translator;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Asynchronous callback for translation requests, with a single-shot cancellation-aware guard.
 */
public interface TranslationCallback {

    void onSuccess(TranslationResult result);

    void onError(TranslationException error);

    /**
     * Wraps a {@link TranslationCallback} so it is invoked at most once and never invoked
     * after {@code cancellationToken} has been cancelled.
     */
    static TranslationCallback guarded(TranslationCallback delegate, TranslationCancellationToken cancellationToken) {
        return new GuardedCallback(delegate, cancellationToken);
    }

    final class GuardedCallback implements TranslationCallback {
        private final TranslationCallback delegate;
        private final TranslationCancellationToken cancellationToken;
        private final AtomicBoolean completed = new AtomicBoolean(false);

        private GuardedCallback(TranslationCallback delegate, TranslationCancellationToken cancellationToken) {
            this.delegate = delegate;
            this.cancellationToken = cancellationToken != null ? cancellationToken : TranslationCancellationToken.NONE;
        }

        @Override
        public void onSuccess(TranslationResult result) {
            if (delegate == null || cancellationToken.isCancelled()) {
                return;
            }
            if (completed.compareAndSet(false, true) && !cancellationToken.isCancelled()) {
                delegate.onSuccess(result);
            }
        }

        @Override
        public void onError(TranslationException error) {
            if (error != null && error.isCancelled()) {
                cancellationToken.cancel();
                return;
            }
            if (delegate == null || cancellationToken.isCancelled()) {
                return;
            }
            if (completed.compareAndSet(false, true) && !cancellationToken.isCancelled()) {
                delegate.onError(error);
            }
        }
    }
}
