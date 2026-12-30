package io.github.chiyomeow.chiyogram.features.translator.ui;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.tgnet.tl.TL_iv;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ArticleViewer;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import io.github.chiyomeow.chiyogram.core.network.ChiyoHttpClient;
import io.github.chiyomeow.chiyogram.features.translator.ChiyoTranslator;
import io.github.chiyomeow.chiyogram.features.translator.TranslationCancellationToken;
import io.github.chiyomeow.chiyogram.features.translator.TranslationException;
import io.github.chiyomeow.chiyogram.features.translator.TranslationLocaleUtils;
import io.github.chiyomeow.chiyogram.features.translator.TranslationTaskContext;
import io.github.chiyomeow.chiyogram.features.translator.TranslatorConfig;
import io.github.chiyomeow.chiyogram.ui.dialogs.AlertHelper;

/**
 * Pure-Java replacement for legacy {@code ArticleTrans.kt} coordinating Instant View article
 * translation with bounded parallelism (5 workers), separate article provider routing, UI-thread
 * cache updates, progress reporting, and immediate cancellation propagation.
 */
public final class ArticleTranslationController {

    public static final int DEFAULT_MAX_PARALLELISM = 5;
    public static final int DEFAULT_MAX_ERRORS_BEFORE_ABORT = 3;
    public static final int REPAINT_BATCH_INTERVAL = 10;

    @FunctionalInterface
    public interface SegmentTranslator {
        String translate(String segment, TranslationCancellationToken token) throws TranslationException;
    }

    public interface ArticleProgressListener {
        void onProgress(int completed, int total);

        void onSegmentTranslated(String original, String translated, boolean shouldRepaint);

        void onCompleted();

        void onFailed(boolean unsupported, String errorMessage);

        default void onCancelled() {
        }
    }

    private ArticleTranslationController() {
    }

    public static LinkedHashSet<String> collectArticlePlainTexts(List<?> textBlocks) {
        LinkedHashSet<String> texts = new LinkedHashSet<>();
        if (textBlocks == null) {
            return texts;
        }
        for (Object item : textBlocks) {
            if (item instanceof TL_iv.RichText richText) {
                extractTextPlainLeaves(richText, texts);
            } else if (item instanceof String str && !str.trim().isEmpty()) {
                texts.add(str);
            }
        }
        return texts;
    }

    private static void extractTextPlainLeaves(TL_iv.RichText richText, Set<String> out) {
        if (richText == null) {
            return;
        }
        if (richText instanceof TL_iv.textPlain plain) {
            if (plain.text != null && !plain.text.trim().isEmpty()) {
                out.add(plain.text);
            }
        } else if (richText instanceof TL_iv.textConcat concat) {
            if (concat.texts != null) {
                for (TL_iv.RichText child : concat.texts) {
                    extractTextPlainLeaves(child, out);
                }
            }
        } else if (richText instanceof TL_iv.textBold b) {
            extractTextPlainLeaves(b.text, out);
        } else if (richText instanceof TL_iv.textItalic it) {
            extractTextPlainLeaves(it.text, out);
        } else if (richText instanceof TL_iv.textUnderline u) {
            extractTextPlainLeaves(u.text, out);
        } else if (richText instanceof TL_iv.textStrike s) {
            extractTextPlainLeaves(s.text, out);
        } else if (richText instanceof TL_iv.textFixed f) {
            extractTextPlainLeaves(f.text, out);
        } else if (richText instanceof TL_iv.textUrl url) {
            extractTextPlainLeaves(url.text, out);
        } else if (richText instanceof TL_iv.textEmail email) {
            extractTextPlainLeaves(email.text, out);
        } else if (richText instanceof TL_iv.textPhone phone) {
            extractTextPlainLeaves(phone.text, out);
        } else if (richText instanceof TL_iv.textMarked marked) {
            extractTextPlainLeaves(marked.text, out);
        } else if (richText instanceof TL_iv.textSubscript sub) {
            extractTextPlainLeaves(sub.text, out);
        } else if (richText instanceof TL_iv.textSuperscript sup) {
            extractTextPlainLeaves(sup.text, out);
        } else if (richText instanceof TL_iv.textAnchor anchor) {
            extractTextPlainLeaves(anchor.text, out);
        }
    }

    /**
     * Pure-Java batch coordinator for article segments, completely decoupled from Android UI so
     * bounded concurrency, caching, progress, error-threshold abort, and cancellation are fully
     * testable offline.
     */
    public static TranslationCancellationToken translateArticleSegments(
            Collection<String> segments,
            Set<String> alreadyCachedKeys,
            SegmentTranslator segmentTranslator,
            Executor workerExecutor,
            Executor uiExecutor,
            int maxParallelism,
            int maxErrorsBeforeAbort,
            ArticleProgressListener listener
    ) {
        TranslationCancellationToken batchToken = new TranslationCancellationToken();
        List<String> segmentList = segments != null ? new ArrayList<>(segments) : new ArrayList<>();
        Set<String> cachedSnapshot = alreadyCachedKeys != null ? new HashSet<>(alreadyCachedKeys) : new HashSet<>();
        int total = segmentList.size();

        AtomicBoolean aborted = new AtomicBoolean(false);
        AtomicBoolean terminalClaimed = new AtomicBoolean(false);
        AtomicInteger remainingOnUi = new AtomicInteger(total);
        AtomicInteger completedOnUi = new AtomicInteger(0);
        AtomicInteger errorCount = new AtomicInteger(0);
        Semaphore permits = new Semaphore(Math.max(1, maxParallelism));

        Runnable finishOneOnUi = () -> {
            if (remainingOnUi.decrementAndGet() == 0
                    && !aborted.get()
                    && !batchToken.isCancelled()
                    && terminalClaimed.compareAndSet(false, true)
                    && listener != null) {
                listener.onCompleted();
            }
        };

        batchToken.registerOnCancel(() -> {
            aborted.set(true);
            if (terminalClaimed.compareAndSet(false, true)) {
                uiExecutor.execute(() -> {
                    if (listener != null) {
                        listener.onCancelled();
                    }
                });
            }
        });

        uiExecutor.execute(() -> {
            if (!batchToken.isCancelled() && !aborted.get() && listener != null) {
                listener.onProgress(0, total);
            }
        });

        if (total == 0) {
            uiExecutor.execute(() -> {
                if (!batchToken.isCancelled()
                        && !aborted.get()
                        && terminalClaimed.compareAndSet(false, true)
                        && listener != null) {
                    listener.onCompleted();
                }
            });
            return batchToken;
        }

        for (String segment : segmentList) {
            workerExecutor.execute(() -> {
                if (batchToken.isCancelled() || aborted.get()) {
                    return;
                }
                if (cachedSnapshot.contains(segment)) {
                    uiExecutor.execute(() -> {
                        if (batchToken.isCancelled() || aborted.get()) {
                            return;
                        }
                        int done = completedOnUi.incrementAndGet();
                        if (listener != null) {
                            listener.onProgress(done, total);
                        }
                        finishOneOnUi.run();
                    });
                    return;
                }

                boolean acquired = false;
                try {
                    acquirePermitCancellable(permits, batchToken);
                    acquired = true;
                } catch (TranslationException e) {
                    batchToken.cancel();
                    return;
                }

                try {
                    if (batchToken.isCancelled() || aborted.get()) {
                        return;
                    }
                    String translated = segmentTranslator.translate(segment, batchToken);
                    if (batchToken.isCancelled() || aborted.get()) {
                        return;
                    }
                    uiExecutor.execute(() -> {
                        if (batchToken.isCancelled() || aborted.get()) {
                            return;
                        }
                        int done = completedOnUi.incrementAndGet();
                        boolean shouldRepaint = (done % REPAINT_BATCH_INTERVAL == 0);
                        if (listener != null) {
                            listener.onSegmentTranslated(segment, translated, shouldRepaint);
                            listener.onProgress(done, total);
                        }
                        finishOneOnUi.run();
                    });
                } catch (TranslationException e) {
                    if (e.isCancelled()) {
                        // Propagate provider-initiated cancellation (e.g. stale credentials / logout)
                        // so sibling segments abort and onCancelled() is guaranteed to be delivered.
                        batchToken.cancel();
                        return;
                    }
                    if (batchToken.isCancelled() || aborted.get()) {
                        return;
                    }
                    if (errorCount.incrementAndGet() > maxErrorsBeforeAbort) {
                        if (aborted.compareAndSet(false, true) && terminalClaimed.compareAndSet(false, true)) {
                            batchToken.cancel();
                            boolean unsupported = e.isTerminal();
                            String message = ChiyoTranslator.formatErrorMessage(e);
                            uiExecutor.execute(() -> {
                                if (listener != null) {
                                    listener.onFailed(unsupported, message);
                                }
                            });
                        }
                        return;
                    }
                    uiExecutor.execute(() -> {
                        if (batchToken.isCancelled() || aborted.get()) {
                            return;
                        }
                        finishOneOnUi.run();
                    });
                } catch (Throwable t) {
                    if (batchToken.isCancelled() || aborted.get()) {
                        return;
                    }
                    if (errorCount.incrementAndGet() > maxErrorsBeforeAbort) {
                        if (aborted.compareAndSet(false, true) && terminalClaimed.compareAndSet(false, true)) {
                            batchToken.cancel();
                            boolean unsupported = t instanceof UnsupportedOperationException;
                            String message = ChiyoTranslator.formatErrorMessage(t);
                            uiExecutor.execute(() -> {
                                if (listener != null) {
                                    listener.onFailed(unsupported, message);
                                }
                            });
                        }
                        return;
                    }
                    uiExecutor.execute(() -> {
                        if (batchToken.isCancelled() || aborted.get()) {
                            return;
                        }
                        finishOneOnUi.run();
                    });
                } finally {
                    if (acquired) {
                        permits.release();
                    }
                }
            });
        }
        return batchToken;
    }

    private static void acquirePermitCancellable(Semaphore semaphore, TranslationCancellationToken token)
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

    /**
     * Captures the article translation provider, target locale, and config epoch ONCE at batch
     * start so subsequent segments can never silently re-route to a different provider if the user
     * switches settings mid-article.
     */
    public static SegmentTranslator createPinnedArticleSegmentTranslator(
            ChiyoTranslator translator,
            Locale targetLocale,
            TranslationTaskContext baseContext
    ) {
        Locale pinnedLocale = targetLocale != null ? targetLocale : ChiyoTranslator.resolveDefaultTargetLocale();
        int pinnedProvider = TranslatorConfig.resolveBulkTranslateProvider(TranslatorConfig.resolveArticleProvider());
        TranslationTaskContext pinnedContext = translator.pinContextForProvider(
                baseContext, pinnedProvider, pinnedLocale, null);
        return (segment, cancelToken) -> translator
                .translatePlainSync(pinnedLocale, segment, pinnedProvider, pinnedContext, cancelToken)
                .translatedText();
    }

    public static TranslationCancellationToken translateArticle(ArticleViewer viewer) {
        return translateArticle(viewer, -1);
    }

    public static TranslationCancellationToken translateArticle(ArticleViewer viewer, int accountSlot) {
        if (viewer == null || viewer.parentActivity == null || viewer.pages == null || viewer.pages.length == 0
                || viewer.pages[0] == null || viewer.pages[0].adapter == null) {
            return TranslationCancellationToken.NONE;
        }
        AlertDialog status = AlertHelper.showProgress(viewer.parentActivity);
        status.show();

        ArticleViewer.WebpageAdapter adapter = viewer.pages[0].adapter;
        HashMap<String, String> translatedTextCache = adapter.translatedTextCache;
        LinkedHashSet<String> textsToTranslate = collectArticlePlainTexts(adapter.textBlocks);
        Set<String> initialCached = new HashSet<>(translatedTextCache.keySet());

        Locale targetLocale = ChiyoTranslator.resolveDefaultTargetLocale();
        TranslationTaskContext taskContext = accountSlot >= 0
                ? ChiyoTranslator.captureAccountContext(accountSlot)
                : ChiyoTranslator.captureSelectedAccountContext();
        SegmentTranslator pinnedTranslator = createPinnedArticleSegmentTranslator(
                ChiyoTranslator.getDefault(), targetLocale, taskContext
        );

        TranslationCancellationToken token = translateArticleSegments(
                textsToTranslate,
                initialCached,
                pinnedTranslator,
                ChiyoHttpClient.defaultClient().dispatcher().executorService(),
                AndroidUtilities::runOnUIThread,
                DEFAULT_MAX_PARALLELISM,
                DEFAULT_MAX_ERRORS_BEFORE_ABORT,
                new ArticleProgressListener() {
                    @Override
                    public void onProgress(int completed, int total) {
                        try {
                            if (status.isShowing()) {
                                status.setMessage(completed + " / " + total);
                            }
                        } catch (Throwable ignore) {
                        }
                    }

                    @Override
                    public void onSegmentTranslated(String original, String translated, boolean shouldRepaint) {
                        translatedTextCache.put(original, translated);
                        if (shouldRepaint) {
                            viewer.updatePaintSize();
                        }
                    }

                    @Override
                    public void onCompleted() {
                        viewer.updatePaintSize();
                        dismissQuietly(status);
                    }

                    @Override
                    public void onFailed(boolean unsupported, String errorMessage) {
                        dismissQuietly(status);
                        viewer.updatePaintSize();
                        viewer.updateTranslateButton(false);
                        translatedTextCache.clear();
                        TranslationErrorDialog.showTransFailedDialog(
                                viewer.parentActivity,
                                unsupported,
                                errorMessage,
                                () -> translateArticle(viewer, accountSlot)
                        );
                    }

                    @Override
                    public void onCancelled() {
                        dismissQuietly(status);
                        viewer.updateTranslateButton(false);
                        translatedTextCache.clear();
                        viewer.updatePaintSize();
                    }
                }
        );

        status.setOnCancelListener(d -> token.cancel());
        return token;
    }

    private static void dismissQuietly(AlertDialog dialog) {
        try {
            if (dialog != null && dialog.isShowing()) {
                dialog.dismiss();
            }
        } catch (Throwable ignore) {
        }
    }
}
