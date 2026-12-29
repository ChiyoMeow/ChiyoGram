package io.github.chiyomeow.chiyogram.features.history;

import java.util.function.IntFunction;
import java.util.function.ToLongFunction;

/**
 * Dialog-scoped lookup for {@code MESSAGES_DELETED_NOTIFICATION} in chats that may hold both a
 * primary dialog ({@code messagesDict[0]}) and a migrated pre-supergroup basic group
 * ({@code messagesDict[1]}).
 *
 * <p>When the delete notification carries an explicit source {@code eventDialogId != 0}, lookup is
 * strictly restricted to the matching dictionary and verified against the message's actual dialog
 * ID so an unloaded legacy basic-group message can never fall back and mis-mark an unrelated
 * supergroup message sharing the same numeric message ID.
 */
public final class DeletedMessageLookup {

    public record Match<T>(T message, long effectiveDialogId) {
    }

    private DeletedMessageLookup() {
    }

    public static boolean shouldHandleNotification(
            long currentDialogId,
            long mergeDialogId,
            boolean isChannel,
            long eventDialogId
    ) {
        if (eventDialogId != 0L) {
            return eventDialogId == currentDialogId
                    || (mergeDialogId != 0L && eventDialogId == mergeDialogId);
        }
        // eventDialogId == 0 originates from non-channel TL_updateDeleteMessages when SQLite
        // could not resolve the source dialog: valid for non-channel chats, or for the non-channel
        // legacy mergeDialogId half of a migrated supergroup.
        return !isChannel || mergeDialogId != 0L;
    }

    public static <T> Match<T> resolveMessage(
            long currentDialogId,
            long mergeDialogId,
            boolean isChannel,
            long eventDialogId,
            int messageId,
            IntFunction<T> primaryDictLookup,
            IntFunction<T> mergedDictLookup,
            ToLongFunction<T> messageDialogIdExtractor
    ) {
        if (!shouldHandleNotification(currentDialogId, mergeDialogId, isChannel, eventDialogId)) {
            return null;
        }
        if (eventDialogId != 0L) {
            boolean isExplicitMerged = mergeDialogId != 0L && eventDialogId == mergeDialogId;
            if (isExplicitMerged) {
                if (mergedDictLookup == null) {
                    return null;
                }
                T candidate = mergedDictLookup.apply(messageId);
                return matchesExpectedDialog(candidate, mergeDialogId, messageDialogIdExtractor)
                        ? new Match<>(candidate, mergeDialogId)
                        : null;
            }
            if (primaryDictLookup == null) {
                return null;
            }
            T candidate = primaryDictLookup.apply(messageId);
            return matchesExpectedDialog(candidate, currentDialogId, messageDialogIdExtractor)
                    ? new Match<>(candidate, currentDialogId)
                    : null;
        }

        // Source dialog is genuinely unknown (eventDialogId == 0, non-channel delete update):
        // never match channel/supergroup primary messages because channel message IDs are
        // independent and always arrive with an explicit channel dialog ID.
        if (!isChannel && primaryDictLookup != null) {
            T candidate = primaryDictLookup.apply(messageId);
            if (matchesExpectedDialog(candidate, currentDialogId, messageDialogIdExtractor)) {
                return new Match<>(candidate, currentDialogId);
            }
        }
        if (mergeDialogId != 0L && mergedDictLookup != null) {
            T candidate = mergedDictLookup.apply(messageId);
            if (matchesExpectedDialog(candidate, mergeDialogId, messageDialogIdExtractor)) {
                return new Match<>(candidate, mergeDialogId);
            }
        }
        return null;
    }

    private static <T> boolean matchesExpectedDialog(
            T candidate,
            long expectedDialogId,
            ToLongFunction<T> messageDialogIdExtractor
    ) {
        if (candidate == null) {
            return false;
        }
        if (messageDialogIdExtractor == null || expectedDialogId == 0L) {
            return true;
        }
        long actualDialogId = messageDialogIdExtractor.applyAsLong(candidate);
        return actualDialogId == 0L || actualDialogId == expectedDialogId;
    }
}
