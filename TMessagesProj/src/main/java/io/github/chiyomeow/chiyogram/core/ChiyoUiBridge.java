package io.github.chiyomeow.chiyogram.core;

import android.app.Activity;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.MessageObject;
import org.telegram.messenger.TranslateController;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.BaseFragment;

import java.util.Locale;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Core service-locator bridge allowing shared UI components and feature screens to invoke
 * cross-feature actions (such as opening message details, copying message photos, resolving
 * archived media paths, inline message translation, and reading global UI flags) without
 * introducing forbidden {@code ui -> features}, {@code integrations -> ui}, or cross-feature
 * dependencies.
 */
public final class ChiyoUiBridge {

    @FunctionalInterface
    public interface MessageClipboardHandler {
        void copyPhoto(MessageObject message, boolean asSticker, @Nullable Runnable onCopied);
    }

    public interface InlineTranslationCallbacks {
        boolean isCellStillBound();

        void onPollTranslated(@NonNull TranslateController.PollText poll, @NonNull String normalizedLang);

        void onTextTranslated(
                @NonNull TLRPC.TL_textWithEntities finalText,
                @NonNull String normalizedLang,
                boolean keepOriginal,
                @NonNull String displayText
        );

        void onFailed(boolean unsupported, @NonNull String message, @NonNull Locale resolvedTargetLocale);

        void onCancelled();
    }

    public interface MessageTranslationBridge {
        boolean isLlmDefaultProvider();

        void showTargetLanguageSelector(
                @NonNull View anchorView,
                boolean includeFollowApp,
                boolean supportLanguageDetector,
                @NonNull Consumer<Locale> onSelected
        );

        void translateMessage(
                int accountId,
                @NonNull MessageObject messageObject,
                @Nullable Locale targetLocale,
                @NonNull InlineTranslationCallbacks callbacks
        );

        void showTranslationErrorDialog(
                @NonNull Activity activity,
                boolean unsupported,
                @NonNull String message,
                @Nullable Runnable onRetry
        );
    }

    private static volatile BiFunction<MessageObject, MessageObject.GroupedMessages, BaseFragment> messageDetailsFactory;
    private static volatile MessageClipboardHandler clipboardHandler;
    private static volatile Function<MessageObject, String> mediaPathResolver;
    private static volatile BooleanSupplier vibrationDisabledSupplier = () -> false;
    private static volatile BooleanSupplier solarIconsEnabledSupplier = () -> false;
    private static volatile MessageTranslationBridge translationBridge;

    private ChiyoUiBridge() {
    }

    public static void setMessageDetailsFactory(
            @Nullable BiFunction<MessageObject, MessageObject.GroupedMessages, BaseFragment> factory
    ) {
        messageDetailsFactory = factory;
    }

    @Nullable
    public static BaseFragment createMessageDetails(
            MessageObject messageObject,
            @Nullable MessageObject.GroupedMessages messageGroup
    ) {
        BiFunction<MessageObject, MessageObject.GroupedMessages, BaseFragment> factory = messageDetailsFactory;
        return factory != null ? factory.apply(messageObject, messageGroup) : null;
    }

    public static void setClipboardHandler(@Nullable MessageClipboardHandler handler) {
        clipboardHandler = handler;
    }

    public static void copyMessagePhotoToClipboard(
            MessageObject message,
            boolean asSticker,
            @Nullable Runnable onCopied
    ) {
        MessageClipboardHandler handler = clipboardHandler;
        if (handler != null) {
            handler.copyPhoto(message, asSticker, onCopied);
        }
    }

    public static void setMediaPathResolver(@Nullable Function<MessageObject, String> resolver) {
        mediaPathResolver = resolver;
    }

    @Nullable
    public static String resolveMessageMediaPath(MessageObject message) {
        Function<MessageObject, String> resolver = mediaPathResolver;
        return resolver != null ? resolver.apply(message) : null;
    }

    public static void setVibrationDisabledSupplier(@Nullable BooleanSupplier supplier) {
        vibrationDisabledSupplier = supplier != null ? supplier : () -> false;
    }

    public static boolean isVibrationDisabled() {
        return vibrationDisabledSupplier.getAsBoolean();
    }

    public static void setSolarIconsEnabledSupplier(@Nullable BooleanSupplier supplier) {
        solarIconsEnabledSupplier = supplier != null ? supplier : () -> false;
    }

    public static boolean isSolarIconsEnabled() {
        return solarIconsEnabledSupplier.getAsBoolean();
    }

    public static void setTranslationBridge(@Nullable MessageTranslationBridge bridge) {
        translationBridge = bridge;
    }

    public static boolean isLlmDefaultTranslationProvider() {
        MessageTranslationBridge bridge = translationBridge;
        return bridge != null && bridge.isLlmDefaultProvider();
    }

    public static void showTranslationTargetLanguageSelector(
            @NonNull View anchorView,
            boolean includeFollowApp,
            boolean supportLanguageDetector,
            @NonNull Consumer<Locale> onSelected
    ) {
        MessageTranslationBridge bridge = translationBridge;
        if (bridge != null) {
            bridge.showTargetLanguageSelector(anchorView, includeFollowApp, supportLanguageDetector, onSelected);
        }
    }

    public static boolean translateMessage(
            int accountId,
            @NonNull MessageObject messageObject,
            @Nullable Locale targetLocale,
            @NonNull InlineTranslationCallbacks callbacks
    ) {
        MessageTranslationBridge bridge = translationBridge;
        if (bridge == null) {
            return false;
        }
        bridge.translateMessage(accountId, messageObject, targetLocale, callbacks);
        return true;
    }

    public static void showTranslationErrorDialog(
            @NonNull Activity activity,
            boolean unsupported,
            @NonNull String message,
            @Nullable Runnable onRetry
    ) {
        MessageTranslationBridge bridge = translationBridge;
        if (bridge != null) {
            bridge.showTranslationErrorDialog(activity, unsupported, message, onRetry);
        }
    }
}
