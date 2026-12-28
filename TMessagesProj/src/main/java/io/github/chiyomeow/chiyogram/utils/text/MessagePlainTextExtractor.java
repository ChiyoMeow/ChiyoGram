package io.github.chiyomeow.chiyogram.utils.text;

import android.text.TextUtils;

import androidx.annotation.Nullable;

import org.telegram.messenger.MessageObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_keyboard;

import java.util.ArrayList;

/**
 * Stateless plain-text extraction helpers for Telegram messages, albums, polls, voice
 * transcriptions, and inline/reply keyboard buttons. Extracted from legacy {@code MessageHelper}
 * to eliminate the circular dependency between {@code features.filters} and {@code MessageHelper}.
 */
public final class MessagePlainTextExtractor {

    private MessagePlainTextExtractor() {
    }

    @Nullable
    public static String getMessagePlainText(
            @Nullable MessageObject messageObject,
            @Nullable MessageObject.GroupedMessages messageGroup
    ) {
        if (messageGroup != null) {
            MessageObject captionMessage = messageGroup.findCaptionMessageObject();
            if (captionMessage != null && !TextUtils.isEmpty(captionMessage.caption)) {
                return captionMessage.caption.toString();
            }
        }
        if (messageObject == null || messageObject.messageOwner == null) {
            return null;
        }
        if (messageObject.isPoll()) {
            return formatPollText(((TLRPC.TL_messageMediaPoll) messageObject.messageOwner.media).poll);
        }
        if (!TextUtils.isEmpty(messageObject.getVoiceTranscription())) {
            return messageObject.messageOwner.voiceTranscription;
        }
        return messageObject.messageOwner.message;
    }

    public static CharSequence getMessagePlainTextFull(
            @Nullable MessageObject messageObject,
            @Nullable MessageObject.GroupedMessages messageGroup
    ) {
        StringBuilder text = new StringBuilder();
        if (messageGroup != null && messageGroup.messages != null) {
            for (MessageObject groupedMessage : messageGroup.messages) {
                String groupedText = getMessagePlainText(groupedMessage, null);
                if (groupedText != null) {
                    text.append(groupedText);
                }
            }
        }
        if (messageObject != null && messageObject.messageOwner != null) {
            if (messageObject.isPoll()) {
                text.append(formatPollText(((TLRPC.TL_messageMediaPoll) messageObject.messageOwner.media).poll));
            } else if (!TextUtils.isEmpty(messageObject.getVoiceTranscription())) {
                text.append(messageObject.messageOwner.voiceTranscription);
            } else if (messageObject.messageOwner.message != null) {
                text.append(messageObject.messageOwner.message);
            }
        }
        return text.toString();
    }

    @Nullable
    public static CharSequence getInlineKeyboardText(@Nullable TLRPC.Message message) {
        if (message == null || message.reply_markup == null) {
            return null;
        }
        ArrayList<TL_keyboard.KeyboardButtonProto> buttons = new ArrayList<>();
        if (message.reply_markup instanceof TLRPC.TL_replyInlineMarkup inlineMarkup) {
            for (TL_keyboard.KeyboardInlineButtonRow row : inlineMarkup.rows) {
                buttons.addAll(row.buttons);
            }
        } else if (message.reply_markup instanceof TLRPC.TL_replyKeyboardMarkup keyboardMarkup) {
            for (TL_keyboard.KeyboardButtonRow row : keyboardMarkup.rows) {
                buttons.addAll(row.buttons);
            }
        }
        StringBuilder builder = null;
        for (TL_keyboard.KeyboardButtonProto button : buttons) {
            if (button == null || TextUtils.isEmpty(button.getText())) {
                continue;
            }
            if (builder == null) {
                builder = new StringBuilder();
            } else {
                builder.append('\n');
            }
            builder.append(button.getText());
        }
        return builder;
    }

    private static String formatPollText(TLRPC.Poll poll) {
        StringBuilder pollText = new StringBuilder(poll.question.text).append('\n');
        for (TLRPC.PollAnswer answer : poll.answers) {
            pollText.append("\n\uD83D\uDD18 ");
            pollText.append(answer.text.text);
        }
        return pollText.toString();
    }
}
