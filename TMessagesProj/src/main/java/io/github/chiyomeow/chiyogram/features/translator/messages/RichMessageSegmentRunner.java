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

    private enum TerminalKind {
        COMPLETED,
        FAILED,
        CANCELLED
    }

    private record TerminalOutcome(TerminalKind kind, TranslationException error) {
        static final TerminalOutcome COMPLETED = new TerminalOutcome(TerminalKind.COMPLETED, null);
        static final TerminalOutcome CANCELLED = new TerminalOutcome(TerminalKind.CANCELLED, null);

        static TerminalOutcome failed(TranslationException error) {
            return new TerminalOutcome(TerminalKind.FAILED, error);
        }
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
        Semaphore segPermits = new Semaphore(Math.max(1, maxParallelism));
        AtomicInteger remaining = new AtomicInteger(pendingTexts.size());
        AtomicReference<TerminalOutcome> terminal = new AtomicReference<>();
        CountDownLatch doneLatch = new CountDownLatch(1);

        // External parent cancellation claims CANCELLED only if no terminal outcome won first,
        // and always aborts sibling segments and wakes the parent waiter.
        parentToken.registerOnCancel(() -> {
            terminal.compareAndSet(null, TerminalOutcome.CANCELLED);
            subToken.cancel();
            doneLatch.countDown();
        });
        subToken.registerOnCancel(doneLatch::countDown);

        for (String segment : pendingTexts) {
            if (terminal.get() != null || subToken.isCancelled()) {
                break;
            }
            try {
                segmentExecutor.execute(() -> {
                    if (terminal.get() != null || subToken.isCancelled()) {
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
                            if (terminal.compareAndSet(null, TerminalOutcome.COMPLETED)) {
                                doneLatch.countDown();
                            }
                        }
                    } catch (TranslationException e) {
                        if (e.isCancelled()) {
                            // Only claim CANCELLED and propagate to parentToken if NO prior
                            // business failure already won the terminal state; siblings reacting
                            // to subToken cancellation after a first real error only clean up!
                            if (terminal.compareAndSet(null, TerminalOutcome.CANCELLED)) {
                                subToken.cancel();
                                parentToken.cancel();
                                doneLatch.countDown();
                            }
                        } else if (terminal.compareAndSet(null, TerminalOutcome.failed(e))) {
                            subToken.cancel();
                            doneLatch.countDown();
                        }
                    } catch (Throwable t) {
                        TranslationException wrapped = new TranslationException(
                                TranslationException.ErrorCode.UNKNOWN,
                                ChiyoTranslator.formatErrorMessage(t),
                                0,
                                false,
                                t
                        );
                        if (terminal.compareAndSet(null, TerminalOutcome.failed(wrapped))) {
                            subToken.cancel();
                            doneLatch.countDown();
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
                if (terminal.compareAndSet(null, TerminalOutcome.failed(wrapped))) {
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
            terminal.compareAndSet(null, TerminalOutcome.CANCELLED);
            subToken.cancel();
            parentToken.cancel();
            throw TranslationException.cancelled();
        }

        TerminalOutcome outcome = terminal.get();
        if (outcome == null) {
            subToken.cancel();
            throw TranslationException.cancelled();
        }
        if (outcome.kind() == TerminalKind.FAILED) {
            subToken.cancel();
            throw outcome.error();
        }
        if (outcome.kind() == TerminalKind.CANCELLED || parentToken.isCancelled()) {
            subToken.cancel();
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
