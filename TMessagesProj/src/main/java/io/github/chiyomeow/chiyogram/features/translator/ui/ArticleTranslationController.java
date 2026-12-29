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
import io.github.chiyomeow.chiyogram.features.translator.TranslationTaskContext;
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

        AtomicBoolean terminated = new AtomicBoolean(false);
        AtomicInteger remaining = new AtomicInteger(total);
        AtomicInteger completedCount = new AtomicInteger(0);
        AtomicInteger errorCount = new AtomicInteger(0);
        Semaphore permits = new Semaphore(Math.max(1, maxParallelism));

        batchToken.registerOnCancel(() -> {
            if (terminated.compareAndSet(false, true)) {
                uiExecutor.execute(() -> {
                    if (listener != null) {
                        listener.onCancelled();
                    }
                });
            }
        });

        uiExecutor.execute(() -> {
            if (!batchToken.isCancelled() && !terminated.get() && listener != null) {
                listener.onProgress(0, total);
            }
        });

        if (total == 0) {
            if (terminated.compareAndSet(false, true)) {
                uiExecutor.execute(() -> {
                    if (listener != null) {
                        listener.onCompleted();
                    }
                });
            }
            return batchToken;
        }

        for (String segment : segmentList) {
            workerExecutor.execute(() -> {
                if (batchToken.isCancelled() || terminated.get()) {
                    return;
                }
                if (cachedSnapshot.contains(segment)) {
                    int done = completedCount.incrementAndGet();
                    int left = remaining.decrementAndGet();
                    uiExecutor.execute(() -> {
                        if (!batchToken.isCancelled() && !terminated.get() && listener != null) {
                            listener.onProgress(done, total);
                        }
                    });
                    if (left == 0 && !batchToken.isCancelled() && terminated.compareAndSet(false, true)) {
                        uiExecutor.execute(() -> {
                            if (listener != null) {
                                listener.onCompleted();
                            }
                        });
                    }
                    return;
                }

                boolean acquired = false;
                try {
                    permits.acquire();
                    acquired = true;
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    batchToken.cancel();
                    return;
                }

                try {
                    if (batchToken.isCancelled() || terminated.get()) {
                        return;
                    }
                    String translated = segmentTranslator.translate(segment, batchToken);
                    if (batchToken.isCancelled() || terminated.get()) {
                        return;
                    }
                    int done = completedCount.incrementAndGet();
                    int left = remaining.decrementAndGet();
                    boolean shouldRepaint = (left % REPAINT_BATCH_INTERVAL == 0);
                    uiExecutor.execute(() -> {
                        if (!batchToken.isCancelled() && !terminated.get() && listener != null) {
                            listener.onSegmentTranslated(segment, translated, shouldRepaint);
                            listener.onProgress(done, total);
                        }
                    });
                    if (left == 0 && !batchToken.isCancelled() && terminated.compareAndSet(false, true)) {
                        uiExecutor.execute(() -> {
                            if (listener != null) {
                                listener.onCompleted();
                            }
                        });
                    }
                } catch (TranslationException e) {
                    if (e.isCancelled() || batchToken.isCancelled() || terminated.get()) {
                        return;
                    }
                    if (errorCount.incrementAndGet() > maxErrorsBeforeAbort) {
                        if (terminated.compareAndSet(false, true)) {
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
                    int left = remaining.decrementAndGet();
                    if (left == 0 && !batchToken.isCancelled() && terminated.compareAndSet(false, true)) {
                        uiExecutor.execute(() -> {
                            if (listener != null) {
                                listener.onCompleted();
                            }
                        });
                    }
                } catch (Throwable t) {
                    if (batchToken.isCancelled() || terminated.get()) {
                        return;
                    }
                    if (errorCount.incrementAndGet() > maxErrorsBeforeAbort) {
                        if (terminated.compareAndSet(false, true)) {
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
                    int left = remaining.decrementAndGet();
                    if (left == 0 && !batchToken.isCancelled() && terminated.compareAndSet(false, true)) {
                        uiExecutor.execute(() -> {
                            if (listener != null) {
                                listener.onCompleted();
                            }
                        });
                    }
                } finally {
                    if (acquired) {
                        permits.release();
                    }
                }
            });
        }
        return batchToken;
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

        TranslationCancellationToken token = translateArticleSegments(
                textsToTranslate,
                initialCached,
                (segment, cancelToken) -> ChiyoTranslator.getDefault()
                        .translateArticleSync(targetLocale, segment, taskContext, cancelToken)
                        .translatedText(),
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
