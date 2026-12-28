package io.github.chiyomeow.chiyogram.features.translator;

/**
 * Cancellation-aware pure-Java contract for translation provider implementations, supporting
 * both synchronous execution and non-blocking asynchronous HTTP execution.
 */
public interface TranslationEngine {

    int getProviderId();

    boolean supportsTargetLanguage(String canonicalTargetLang);

    TranslationResult translate(TranslationRequest request) throws TranslationException;

    /**
     * Executes the translation asynchronously without blocking the caller thread.
     *
     * <p>Implementations must wire {@link TranslationRequest#getCancellationToken()} directly to
     * any in-flight transport call and wrap {@code callback} with
     * {@link TranslationCallback#guarded(TranslationCallback, TranslationCancellationToken)} so
     * cancellation aborts network I/O promptly and suppresses post-cancel delivery.
     */
    void translateAsync(TranslationRequest request, TranslationCallback callback);
}
