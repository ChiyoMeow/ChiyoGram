package io.github.chiyomeow.chiyogram.features.translator.ui;

import android.content.Context;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.ui.ActionBar.AlertDialog;

import java.util.ArrayList;
import java.util.Locale;
import java.util.function.Consumer;

import org.telegram.tgnet.TLRPC;

import io.github.chiyomeow.chiyogram.features.translator.ChiyoTranslator;
import io.github.chiyomeow.chiyogram.features.translator.TranslationLocaleUtils;
import io.github.chiyomeow.chiyogram.features.translator.TranslationProviderId;
import io.github.chiyomeow.chiyogram.features.translator.TranslationTaskContext;
import io.github.chiyomeow.chiyogram.features.translator.TranslationTaskHandle;
import io.github.chiyomeow.chiyogram.features.translator.TranslatorConfig;
import io.github.chiyomeow.chiyogram.features.translator.formatting.TranslationDisplayPolicy;
import io.github.chiyomeow.chiyogram.ui.dialogs.AlertHelper;

/**
 * Pure-Java replacement for legacy {@code DialogTrans.kt} translating free-form text (such as
 * selected text or profile bios) inside a cancellable progress dialog.
 */
public final class DialogTranslationController {

    private DialogTranslationController() {
    }

    public static TranslationTaskHandle startTrans(Context ctx, String text) {
        return startTrans(ctx, text, TranslatorConfig.TRANSLATE_TO_LANG.get(), TranslationProviderId.AUTO, -1);
    }

    public static TranslationTaskHandle startTrans(Context ctx, String text, String toLang) {
        return startTrans(ctx, text, toLang, TranslationProviderId.AUTO, -1);
    }

    public static TranslationTaskHandle startTrans(Context ctx, String text, String toLang, int provider) {
        return startTrans(ctx, text, toLang, provider, -1);
    }

    public static TranslationTaskHandle startTrans(
            Context ctx,
            String text,
            String toLang,
            int provider,
            int accountSlot
    ) {
        if (ctx == null) {
            return null;
        }
        AlertDialog dialog = AlertHelper.showProgress(ctx);
        Locale targetLocale = (toLang != null && !toLang.trim().isEmpty())
                ? TranslationLocaleUtils.parseLocaleCode(toLang)
                : ChiyoTranslator.resolveDefaultTargetLocale();
        int finalProvider = TranslatorConfig.resolveEffectiveProvider(provider);
        boolean keepOriginal = TranslationDisplayPolicy.shouldKeepOriginalForManualTranslation(
                TranslatorConfig.TRANSLATOR_MODE.get()
        );
        TranslationTaskContext taskContext = accountSlot >= 0
                ? ChiyoTranslator.captureAccountContext(accountSlot)
                : ChiyoTranslator.captureSelectedAccountContext();

        dialog.show();

        TranslationTaskHandle handle = ChiyoTranslator.getDefault().translateText(
                targetLocale,
                text,
                finalProvider,
                taskContext,
                new ChiyoTranslator.TextCallback() {
                    @Override
                    public void onSuccess(String translation) {
                        dismissQuietly(dialog);
                        String displayText = TranslationDisplayPolicy.buildTranslatedDisplayText(
                                text, translation, keepOriginal
                        );
                        AlertHelper.showCopyAlert(ctx, displayText);
                    }

                    @Override
                    public void onFailed(boolean unsupported, String message) {
                        dismissQuietly(dialog);
                        TranslationErrorDialog.showTransFailedDialog(
                                ctx,
                                unsupported,
                                message,
                                () -> startTrans(ctx, text, toLang, finalProvider, accountSlot)
                        );
                    }

                    @Override
                    public void onCancelled() {
                        dismissQuietly(dialog);
                    }
                }
        );

        dialog.setOnCancelListener(d -> {
            if (handle != null) {
                handle.cancel();
            }
        });
        return handle;
    }

    /**
     * Cancellable progress-dialog translation for inline input boxes and caption editors
     * (replacing legacy {@code ChatActivityEnterView}, {@code ChatAttachAlert},
     * {@code PhotoViewer}, {@code EditTextCaption}, and picker {@code translateComment} blocks).
     */
    public static TranslationTaskHandle translateInlineInput(
            Context ctx,
            Locale target,
            String origin,
            int provider,
            String llmContext,
            int accountSlot,
            Consumer<String> onSuccess
    ) {
        if (ctx == null) {
            return null;
        }
        AlertDialog dialog = AlertHelper.showProgress(ctx);
        Locale targetLocale = target != null ? target : ChiyoTranslator.resolveDefaultTargetLocale();
        int finalProvider = TranslatorConfig.resolveEffectiveProvider(provider);
        TranslationTaskContext taskContext = accountSlot >= 0
                ? ChiyoTranslator.captureAccountContext(accountSlot)
                : ChiyoTranslator.captureSelectedAccountContext();

        dialog.show();

        final TranslationTaskHandle handle;
        if (llmContext != null && !llmContext.trim().isEmpty()) {
            handle = ChiyoTranslator.getDefault().translateWithContext(
                    targetLocale,
                    origin,
                    new ArrayList<>(),
                    llmContext,
                    finalProvider,
                    taskContext,
                    new ChiyoTranslator.EntitiesCallback() {
                        @Override
                        public void onSuccess(TLRPC.TL_textWithEntities finalText) {
                            dismissQuietly(dialog);
                            if (onSuccess != null && finalText != null && finalText.text != null) {
                                onSuccess.accept(finalText.text);
                            }
                        }

                        @Override
                        public void onFailed(boolean unsupported, String message) {
                            dismissQuietly(dialog);
                            TranslationErrorDialog.showTransFailedDialog(
                                    ctx,
                                    unsupported,
                                    message,
                                    () -> translateInlineInput(ctx, targetLocale, origin, finalProvider, llmContext, accountSlot, onSuccess)
                            );
                        }

                        @Override
                        public void onCancelled() {
                            dismissQuietly(dialog);
                        }
                    }
            );
        } else {
            handle = ChiyoTranslator.getDefault().translateText(
                    targetLocale,
                    origin,
                    finalProvider,
                    taskContext,
                    new ChiyoTranslator.TextCallback() {
                        @Override
                        public void onSuccess(String translation) {
                            dismissQuietly(dialog);
                            if (onSuccess != null && translation != null) {
                                onSuccess.accept(translation);
                            }
                        }

                        @Override
                        public void onFailed(boolean unsupported, String message) {
                            dismissQuietly(dialog);
                            TranslationErrorDialog.showTransFailedDialog(
                                    ctx,
                                    unsupported,
                                    message,
                                    () -> translateInlineInput(ctx, targetLocale, origin, finalProvider, null, accountSlot, onSuccess)
                            );
                        }

                        @Override
                        public void onCancelled() {
                            dismissQuietly(dialog);
                        }
                    }
            );
        }

        dialog.setOnCancelListener(d -> {
            if (handle != null) {
                handle.cancel();
            }
        });
        return handle;
    }

    /**
     * Cancellable progress-dialog translation displaying raw translated output in a copyable alert
     * (used by {@code TextSelectionHelper}).
     */
    public static TranslationTaskHandle translateToCopyAlert(
            Context ctx,
            Locale target,
            String text,
            int provider,
            int accountSlot
    ) {
        return translateInlineInput(
                ctx,
                target,
                text,
                provider,
                null,
                accountSlot,
                translation -> AlertHelper.showCopyAlert(ctx, translation)
        );
    }

    private static void dismissQuietly(AlertDialog dialog) {
        if (dialog == null) {
            return;
        }
        AndroidUtilities.runOnUIThread(() -> {
            try {
                if (dialog.isShowing()) {
                    dialog.dismiss();
                }
            } catch (Throwable ignore) {
            }
        });
    }
}
