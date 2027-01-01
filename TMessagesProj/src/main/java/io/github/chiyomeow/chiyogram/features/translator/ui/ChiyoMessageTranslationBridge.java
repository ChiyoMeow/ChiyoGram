package io.github.chiyomeow.chiyogram.features.translator.ui;

import android.app.Activity;
import android.text.TextUtils;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.MessageObject;
import org.telegram.messenger.TranslateController;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.Locale;
import java.util.function.Consumer;

import io.github.chiyomeow.chiyogram.core.ChiyoUiBridge;
import io.github.chiyomeow.chiyogram.features.translator.ChiyoTranslator;
import io.github.chiyomeow.chiyogram.features.translator.TranslationLocaleUtils;
import io.github.chiyomeow.chiyogram.features.translator.TranslationProviderId;
import io.github.chiyomeow.chiyogram.features.translator.TranslationTaskContext;
import io.github.chiyomeow.chiyogram.features.translator.TranslatorConfig;
import io.github.chiyomeow.chiyogram.features.translator.formatting.TranslationDisplayPolicy;

/**
 * {@link ChiyoUiBridge.MessageTranslationBridge} implementation connecting shared message-list
 * fragments and feature screens to {@link ChiyoTranslator} without direct cross-feature imports.
 */
public final class ChiyoMessageTranslationBridge implements ChiyoUiBridge.MessageTranslationBridge {

    @Override
    public boolean isLlmDefaultProvider() {
        return TranslatorConfig.isLlmDefaultProvider();
    }

    @Override
    public void showTargetLanguageSelector(
            @NonNull View anchorView,
            boolean includeFollowApp,
            boolean supportLanguageDetector,
            @NonNull Consumer<Locale> onSelected
    ) {
        TranslationSelectorPopups.showTargetLangSelect(
                anchorView,
                includeFollowApp,
                supportLanguageDetector,
                onSelected::accept
        );
    }

    @Override
    public void translateMessage(
            int accountId,
            @NonNull MessageObject messageObject,
            @Nullable Locale targetLocale,
            @NonNull ChiyoUiBridge.InlineTranslationCallbacks callbacks
    ) {
        if (messageObject.messageOwner == null) {
            callbacks.onCancelled();
            return;
        }

        final Locale resolvedTargetLocale;
        if (targetLocale == null) {
            String lang = TranslatorConfig.TRANSLATE_TO_LANG.get();
            resolvedTargetLocale = TranslationLocaleUtils.parseLocaleCode(lang == null ? "" : lang);
        } else {
            resolvedTargetLocale = targetLocale;
        }
        final String normalizedLang = TranslationLocaleUtils.formatLocaleCode(resolvedTargetLocale)
                .toLowerCase(Locale.ROOT);
        final TranslationTaskContext taskContext = ChiyoTranslator.captureAccountContext(accountId)
                .toBuilder()
                .dialogId(messageObject.getDialogId())
                .messageId(messageObject.getId())
                .build();

        if (MessageObject.getMedia(messageObject.messageOwner) instanceof TLRPC.TL_messageMediaPoll mediaPoll) {
            final TranslateController.PollText pollText = TranslateController.PollText.fromPoll(mediaPoll);
            ChiyoTranslator.getDefault().translatePoll(
                    resolvedTargetLocale,
                    pollText,
                    taskContext,
                    new ChiyoTranslator.PollCallback() {
                        @Override
                        public void onSuccess(@NonNull TranslateController.PollText poll) {
                            if (!callbacks.isCellStillBound()) {
                                return;
                            }
                            callbacks.onPollTranslated(poll, normalizedLang);
                        }

                        @Override
                        public void onFailed(boolean unsupported, @NonNull String message) {
                            if (!callbacks.isCellStillBound()) {
                                return;
                            }
                            callbacks.onFailed(unsupported, message, resolvedTargetLocale);
                        }

                        @Override
                        public void onCancelled() {
                            if (!callbacks.isCellStillBound()) {
                                return;
                            }
                            callbacks.onCancelled();
                        }
                    }
            );
            return;
        }

        final String originalText = messageObject.messageOwner.message;
        if (TextUtils.isEmpty(originalText)) {
            callbacks.onCancelled();
            return;
        }
        final int mode = TranslatorConfig.TRANSLATOR_MODE.get();
        ArrayList<TLRPC.MessageEntity> entities = messageObject.messageOwner.entities;
        if (entities == null) {
            entities = new ArrayList<>();
        }
        ChiyoTranslator.getDefault().translateEntities(
                resolvedTargetLocale,
                originalText,
                entities,
                TranslationProviderId.AUTO,
                taskContext,
                new ChiyoTranslator.EntitiesCallback() {
                    @Override
                    public void onSuccess(@NonNull TLRPC.TL_textWithEntities finalText) {
                        if (!callbacks.isCellStillBound()) {
                            return;
                        }
                        String translatedText = finalText.text;
                        if (TextUtils.isEmpty(translatedText)) {
                            callbacks.onCancelled();
                            return;
                        }
                        boolean keepOriginal = TranslationDisplayPolicy.shouldKeepOriginalForManualTranslation(mode);
                        String displayText = keepOriginal
                                ? TranslationDisplayPolicy.buildTranslatedDisplayText(originalText, finalText, true)
                                : translatedText;
                        callbacks.onTextTranslated(finalText, normalizedLang, keepOriginal, displayText);
                    }

                    @Override
                    public void onFailed(boolean unsupported, @NonNull String message) {
                        if (!callbacks.isCellStillBound()) {
                            return;
                        }
                        callbacks.onFailed(unsupported, message, resolvedTargetLocale);
                    }

                    @Override
                    public void onCancelled() {
                        if (!callbacks.isCellStillBound()) {
                            return;
                        }
                        callbacks.onCancelled();
                    }
                }
        );
    }

    @Override
    public void showTranslationErrorDialog(
            @NonNull Activity activity,
            boolean unsupported,
            @NonNull String message,
            @Nullable Runnable onRetry
    ) {
        TranslationErrorDialog.showTransFailedDialog(activity, unsupported, message, onRetry);
    }
}
