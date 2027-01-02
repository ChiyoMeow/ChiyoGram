package io.github.chiyomeow.chiyogram.utils.text;

import android.text.TextUtils;

import androidx.annotation.Nullable;

import org.telegram.messenger.MessageObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_keyboard;
import org.telegram.tlgen.*;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/**
 * Stateless plain-text extraction helpers for Telegram messages, albums, polls, voice
 * transcriptions, and inline/reply keyboard buttons. Extracted from legacy {@code MessageHelper}
 * to eliminate the circular dependency between {@code features.filters} and {@code MessageHelper}.
 */
public final class MessagePlainTextExtractor {

    /**
     * Pure-JVM representation of a single message text piece inside a grouped album, used to
     * build deterministic, deduplicated album text regardless of which member is selected first.
     */
    public record IndexedText(int messageId, @Nullable CharSequence text) {
    }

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
        return extractSingleMessagePlainText(messageObject);
    }

    /**
     * Extracts deterministic, deduplicated full plain text for a message or grouped album.
     *
     * <p>Each album member is included at most once, ordered stably by message ID, and non-empty
     * texts are joined with {@code '\n'}. This guarantees that evaluating an album yields the
     * exact same text regardless of which member was selected first (e.g. a captioned photo vs an
     * uncaptioned sibling).
     */
    public static CharSequence getMessagePlainTextFull(
            @Nullable MessageObject messageObject,
            @Nullable MessageObject.GroupedMessages messageGroup
    ) {
        if (messageGroup == null || messageGroup.messages == null || messageGroup.messages.isEmpty()) {
            String single = extractSingleMessagePlainText(messageObject);
            return single != null ? single : "";
        }

        List<MessageObject> members = new ArrayList<>(messageGroup.messages.size() + 1);
        Set<Integer> seenIds = new HashSet<>();
        IdentityHashMap<MessageObject, Boolean> seenObjects = new IdentityHashMap<>();

        for (MessageObject groupedMessage : messageGroup.messages) {
            addUniqueMember(members, seenIds, seenObjects, groupedMessage);
        }
        if (messageObject != null) {
            addUniqueMember(members, seenIds, seenObjects, messageObject);
        }

        List<IndexedText> indexed = new ArrayList<>(members.size());
        for (MessageObject member : members) {
            indexed.add(new IndexedText(member.getId(), extractSingleMessagePlainText(member)));
        }
        return normalizeAlbumTexts(indexed, null);
    }

    /**
     * Pure-JVM album text normalizer: deduplicates by non-zero {@code messageId}, sorts stably by
     * {@code messageId}, skips empty entries, and joins distinct member texts with {@code '\n'}.
     */
    public static String normalizeAlbumTexts(
            @Nullable List<IndexedText> groupParts,
            @Nullable IndexedText selectedPart
    ) {
        List<IndexedText> unique = new ArrayList<>();
        Set<Integer> seenNonZeroIds = new HashSet<>();
        if (groupParts != null) {
            for (IndexedText part : groupParts) {
                if (part == null) {
                    continue;
                }
                if (part.messageId() != 0 && !seenNonZeroIds.add(part.messageId())) {
                    continue;
                }
                unique.add(part);
            }
        }
        if (selectedPart != null) {
            if (selectedPart.messageId() == 0 || seenNonZeroIds.add(selectedPart.messageId())) {
                unique.add(selectedPart);
            }
        }

        unique.sort(Comparator.comparingInt(IndexedText::messageId));

        StringBuilder sb = new StringBuilder();
        for (IndexedText part : unique) {
            CharSequence text = part.text();
            if (text == null || text.length() == 0) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(text);
        }
        return sb.toString();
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
            for (TLGen_KeyboardButtonRow row : keyboardMarkup.rows) {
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

    private static void addUniqueMember(
            List<MessageObject> target,
            Set<Integer> seenIds,
            IdentityHashMap<MessageObject, Boolean> seenObjects,
            @Nullable MessageObject candidate
    ) {
        if (candidate == null || seenObjects.containsKey(candidate)) {
            return;
        }
        int id = candidate.getId();
        if (id != 0 && !seenIds.add(id)) {
            return;
        }
        seenObjects.put(candidate, Boolean.TRUE);
        target.add(candidate);
    }

    @Nullable
    private static String extractSingleMessagePlainText(@Nullable MessageObject messageObject) {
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

    private static String formatPollText(TLGen_Poll poll) {
        StringBuilder pollText = new StringBuilder(poll.question.text).append('\n');
        for (TLRPC.PollAnswer answer : poll.answers) {
            pollText.append("\n\uD83D\uDD18 ");
            pollText.append(answer.text.text);
        }
        return pollText.toString();
    }
}
