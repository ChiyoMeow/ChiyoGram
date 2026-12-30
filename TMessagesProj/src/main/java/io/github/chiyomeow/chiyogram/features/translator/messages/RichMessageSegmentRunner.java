package io.github.chiyomeow.chiyogram.features.translator.messages;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import io.github.chiyomeow.chiyogram.features.translator.ChiyoTranslator;
import io.github.chiyomeow.chiyogram.features.translator.TranslationCancellationToken;
import io.github.chiyomeow.chiyogram.features.translator.TranslationException;
import io.github.chiyomeow.chiyogram.features.translator.TranslationProviderId;
import io.github.chiyomeow.chiyogram.features.translator.TranslationResult;
import io.github.chiyomeow.chiyogram.features.translator.TranslationTaskContext;

/**
 * Bounded-parallelism runner for rich-message plain-text segments.
 *
 * <p>Guarantees that EVERY terminal path — including provider-initiated
 * {@link TranslationException#cancelled()}, sibling errors, executor rejections, and external
 * cancellation — propagates cancellation to sibling segments and releases the parent waiter so
 * callers can never block indefinitely.
 */
final class RichMessageSegmentRunner {

    record BatchResult(Map<String, String> translatedSegments, boolean usedGoogleFallback) {
    }

    private RichMessageSegmentRunner() {
    }

    static BatchResult translateSegments(
            ChiyoTranslator translator,
            List<String> pendingTexts,
            Locale targetLocale,
            int effectiveProvider,
            boolean isLlm,
            TranslationTaskContext segmentContext,
            TranslationCancellationToken parentToken,
            Executor segmentExecutor,
            int maxParallelism
    ) throws TranslationException {
        Map<String, String> translatedSegments = new ConcurrentHashMap<>();
        AtomicBoolean usedGoogleFallback = new AtomicBoolean(false);

        if (pendingTexts == null || pendingTexts.isEmpty()) {
            parentToken.throwIfCancelled();
            return new BatchResult(translatedSegments, false);
        }

        if (pendingTexts.size() == 1) {
            String segment = pendingTexts.get(0);
            TranslationResult res = translator.translatePlainSync(
                    targetLocale, segment, effectiveProvider, segmentContext, parentToken
            );
            if (isLlm && res.providerId() != TranslationProviderId.LLM) {
                usedGoogleFallback.set(true);
            }
            translatedSegments.put(segment, res.translatedText());
            return new BatchResult(translatedSegments, usedGoogleFallback.get());
        }

        TranslationCancellationToken subToken = new TranslationCancellationToken();
        parentToken.registerOnCancel(subToken::cancel);

        Semaphore segPermits = new Semaphore(Math.max(1, maxParallelism));
        AtomicInteger remaining = new AtomicInteger(pendingTexts.size());
        AtomicReference<TranslationException> firstError = new AtomicReference<>();
        AtomicBoolean segmentCancelled = new AtomicBoolean(false);
        CountDownLatch doneLatch = new CountDownLatch(1);
        subToken.registerOnCancel(doneLatch::countDown);

        for (String segment : pendingTexts) {
            if (subToken.isCancelled()) {
                break;
            }
            try {
                segmentExecutor.execute(() -> {
                    if (subToken.isCancelled()) {
                        return;
                    }
                    boolean acquired = false;
                    try {
                        acquirePermitCancellable(segPermits, subToken);
                        acquired = true;
                        subToken.throwIfCancelled();
                        TranslationResult res = translator.translatePlainSync(
                                targetLocale, segment, effectiveProvider, segmentContext, subToken
                        );
                        if (isLlm && res.providerId() != TranslationProviderId.LLM) {
                            usedGoogleFallback.set(true);
                        }
                        translatedSegments.put(segment, res.translatedText());
                        if (remaining.decrementAndGet() == 0) {
                            doneLatch.countDown();
                        }
                    } catch (TranslationException e) {
                        if (e.isCancelled()) {
                            // Propagate provider-initiated cancellation (e.g. stale LLM session /
                            // credential revocation) to sibling segments AND the parent task so
                            // doneLatch is always released immediately.
                            segmentCancelled.set(true);
                            subToken.cancel();
                            parentToken.cancel();
                            doneLatch.countDown();
                        } else if (!subToken.isCancelled()) {
                            if (firstError.compareAndSet(null, e)) {
                                subToken.cancel();
                                doneLatch.countDown();
                            }
                        }
                    } catch (Throwable t) {
                        if (!subToken.isCancelled()) {
                            TranslationException wrapped = new TranslationException(
                                    TranslationException.ErrorCode.UNKNOWN,
                                    ChiyoTranslator.formatErrorMessage(t),
                                    0,
                                    false,
                                    t
                            );
                            if (firstError.compareAndSet(null, wrapped)) {
                                subToken.cancel();
                                doneLatch.countDown();
                            }
                        }
                    } finally {
                        if (acquired) {
                            segPermits.release();
                        }
                    }
                });
            } catch (Throwable submissionError) {
                TranslationException wrapped = new TranslationException(
                        TranslationException.ErrorCode.UNKNOWN,
                        ChiyoTranslator.formatErrorMessage(submissionError),
                        0,
                        false,
                        submissionError
                );
                if (firstError.compareAndSet(null, wrapped)) {
                    subToken.cancel();
                    doneLatch.countDown();
                }
                break;
            }
        }

        try {
            doneLatch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            subToken.cancel();
            parentToken.cancel();
            throw TranslationException.cancelled();
        }

        if (segmentCancelled.get() || parentToken.isCancelled()) {
            subToken.cancel();
            throw TranslationException.cancelled();
        }
        TranslationException err = firstError.get();
        if (err != null) {
            throw err;
        }
        if (subToken.isCancelled()) {
            throw TranslationException.cancelled();
        }
        return new BatchResult(translatedSegments, usedGoogleFallback.get());
    }

    static void acquirePermitCancellable(Semaphore semaphore, TranslationCancellationToken token)
            throws TranslationException {
        token.throwIfCancelled();
        if (semaphore.tryAcquire()) {
            return;
        }
        Thread waitingThread = Thread.currentThread();
        AtomicBoolean acquired = new AtomicBoolean(false);
        token.registerOnCancel(() -> {
            if (!acquired.get()) {
                waitingThread.interrupt();
            }
        });
        try {
            semaphore.acquire();
            acquired.set(true);
            if (token.isCancelled()) {
                semaphore.release();
                throw TranslationException.cancelled();
            }
        } catch (InterruptedException e) {
            if (token.isCancelled()) {
                Thread.interrupted();
                throw TranslationException.cancelled();
            }
            Thread.currentThread().interrupt();
            throw TranslationException.cancelled();
        }
    }
}
