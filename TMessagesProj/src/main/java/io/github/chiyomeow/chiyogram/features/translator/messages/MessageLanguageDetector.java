package io.github.chiyomeow.chiyogram.features.translator.messages;

import static org.telegram.messenger.TranslateController.UNKNOWN_LANGUAGE;

import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LanguageDetector;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesStorage;

/**
 * Triggers on-demand language detection for a message and persists {@code originalLanguage}
 * into the owning account's {@link MessagesStorage}.
 */
public final class MessageLanguageDetector {

    private MessageLanguageDetector() {
    }

    public static void detectLanguageNow(int account, @Nullable MessageObject messageObject) {
        if (messageObject == null || messageObject.messageOwner == null) {
            return;
        }
        final long dialogId = messageObject.getDialogId();
        LanguageDetector.detectLanguage(
                messageObject.messageOwner.message,
                lng -> AndroidUtilities.runOnUIThread(() -> {
                    String detectedLanguage = lng != null ? lng : UNKNOWN_LANGUAGE;
                    messageObject.messageOwner.originalLanguage = detectedLanguage;
                    MessagesStorage.getInstance(account)
                            .updateMessageCustomParams(dialogId, messageObject.messageOwner);
                }),
                err -> AndroidUtilities.runOnUIThread(() -> {
                    messageObject.messageOwner.originalLanguage = UNKNOWN_LANGUAGE;
                    MessagesStorage.getInstance(account)
                            .updateMessageCustomParams(dialogId, messageObject.messageOwner);
                })
        );
    }
}
