package io.github.chiyomeow.chiyogram.features.translator;

/**
 * Immutable retry policy for {@link TranslationDispatcher#submitEngine} tasks.
 */
public final class TranslationRetryPolicy {

    public static final TranslationRetryPolicy NONE = new TranslationRetryPolicy(1, 0L, 0L);

    private final int maxAttempts;
    private final long initialBackoffMillis;
    private final long maxBackoffMillis;

    public TranslationRetryPolicy(int maxAttempts, long initialBackoffMillis, long maxBackoffMillis) {
        this.maxAttempts = Math.max(1, maxAttempts);
        this.initialBackoffMillis = Math.max(0L, initialBackoffMillis);
        this.maxBackoffMillis = Math.max(this.initialBackoffMillis, maxBackoffMillis);
    }

    public int getMaxAttempts() {
        return maxAttempts;
    }

    public long getInitialBackoffMillis() {
        return initialBackoffMillis;
    }

    public long getMaxBackoffMillis() {
        return maxBackoffMillis;
    }

    public boolean shouldRetry(TranslationException error, int completedAttempts) {
        if (error == null || completedAttempts >= maxAttempts || error.isTerminal()) {
            return false;
        }
        TranslationException.ErrorCode code = error.getErrorCode();
        return code == TranslationException.ErrorCode.NETWORK_ERROR
                || code == TranslationException.ErrorCode.RATE_LIMITED
                || code == TranslationException.ErrorCode.SERVICE_UNAVAILABLE;
    }

    public long computeDelayMillis(int completedAttempts) {
        if (initialBackoffMillis <= 0L) {
            return 0L;
        }
        int shift = Math.min(20, Math.max(0, completedAttempts - 1));
        long scaled = initialBackoffMillis * (1L << shift);
        if (scaled < 0L || scaled > maxBackoffMillis) {
            return maxBackoffMillis;
        }
        return scaled;
    }
}
