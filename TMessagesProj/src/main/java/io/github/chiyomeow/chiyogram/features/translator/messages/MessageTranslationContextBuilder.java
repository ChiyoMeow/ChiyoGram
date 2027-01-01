package io.github.chiyomeow.chiyogram.features.translator.messages;

import org.telegram.messenger.ChatObject;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.MessageObject;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import io.github.chiyomeow.chiyogram.features.llm.LlmConfig;
import io.github.chiyomeow.chiyogram.features.translator.TranslationProviderId;
import io.github.chiyomeow.chiyogram.features.translator.TranslatorConfig;
import io.github.chiyomeow.chiyogram.features.translator.formatting.TranslationDisplayPolicy;
import io.github.chiyomeow.chiyogram.utils.text.MessagePlainTextExtractor;

/**
 * Pure-Java LLM conversation context builder replacing legacy {@code MessageTrans.kt:buildLlmContext},
 * {@code TranslateController.buildLlmAutoTranslateContext}, and
 * {@code ChatActivityEnterView.buildInputTranslationContext}.
 *
 * <p>Strictly scoped to the target message's own dialog and reply chain, excluding deleted
 * anti-recall messages and broadcast-channel sibling context.
 */
public final class MessageTranslationContextBuilder {

    public record ContextEntry(long dialogId, int messageId, String plainText, boolean ayuDeleted) {
    }

    private MessageTranslationContextBuilder() {
    }

    public static boolean shouldUseManualLlmContext(int effectiveProviderId) {
        return effectiveProviderId == TranslationProviderId.LLM && LlmConfig.LLM_USE_CONTEXT.get();
    }

    public static boolean shouldUseAutoLlmContext() {
        return LlmConfig.LLM_USE_CONTEXT.get()
                && LlmConfig.LLM_USE_CONTEXT_IN_AUTO_TRANSLATE.get()
                && TranslatorConfig.getDefaultProvider() == TranslationProviderId.LLM;
    }

    public static String buildManualContext(
            int currentAccount,
            TLRPC.Chat currentChat,
            List<MessageObject> loadedMessages,
            MessageObject targetMessage
    ) {
        if (targetMessage == null) {
            return null;
        }
        int maxMessages = LlmConfig.getContextMessageLimit();
        if (maxMessages <= 0) {
            return null;
        }

        List<ContextEntry> replyChainNewestFirst = new ArrayList<>();
        MessageObject reply = targetMessage.replyMessageObject;
        boolean hasDirectReply = reply != null;
        while (reply != null && replyChainNewestFirst.size() < maxMessages * 2) {
            replyChainNewestFirst.add(toContextEntry(reply));
            reply = reply.replyMessageObject;
        }

        boolean isBroadcastChannel = currentChat != null && ChatObject.isChannelAndNotMegaGroup(currentChat);
        List<ContextEntry> olderSurroundingNewestFirst = new ArrayList<>();
        if (!isBroadcastChannel && loadedMessages != null && !loadedMessages.isEmpty()) {
            int index = findMessageIndex(loadedMessages, targetMessage);
            if (index >= 0) {
                for (int i = index + 1; i < loadedMessages.size() && olderSurroundingNewestFirst.size() < maxMessages * 2; i++) {
                    MessageObject candidate = loadedMessages.get(i);
                    if (candidate != null) {
                        olderSurroundingNewestFirst.add(toContextEntry(candidate));
                    }
                }
            }
        }

        String dialogTitle = "";
        try {
            String name = DialogObject.getName(currentAccount, targetMessage.getDialogId());
            dialogTitle = name != null ? name.trim() : "";
        } catch (Throwable ignore) {
        }

        return buildManualContextFromEntries(
                dialogTitle,
                hasDirectReply,
                replyChainNewestFirst,
                olderSurroundingNewestFirst,
                maxMessages
        );
    }

    /**
     * Pure-JVM core builder for manual chat LLM context.
     *
     * @param replyChainNewestFirst       direct reply first, walking backward to older replies
     * @param olderSurroundingNewestFirst messages immediately preceding the target (newest first,
     *                                    matching Telegram's reversed {@code chatAdapter.messages} list)
     */
    public static String buildManualContextFromEntries(
            String dialogTitle,
            boolean hasDirectReply,
            List<ContextEntry> replyChainNewestFirst,
            List<ContextEntry> olderSurroundingNewestFirst,
            int maxMessages
    ) {
        if (maxMessages <= 0) {
            return null;
        }

        Set<String> seen = new HashSet<>(maxMessages * 2);
        List<String> replyTexts = new ArrayList<>();
        boolean isDirectReplyIncluded = false;

        if (replyChainNewestFirst != null) {
            for (int i = 0; i < replyChainNewestFirst.size() && replyTexts.size() < maxMessages; i++) {
                ContextEntry entry = replyChainNewestFirst.get(i);
                if (entry == null) {
                    continue;
                }
                String key = entry.dialogId() + ":" + entry.messageId();
                if (!seen.add(key)) {
                    continue;
                }
                String usable = extractUsableText(entry.plainText());
                if (usable != null) {
                    replyTexts.add(usable);
                    if (i == 0) {
                        isDirectReplyIncluded = true;
                    }
                }
            }
        }
        if (!replyTexts.isEmpty()) {
            Collections.reverse(replyTexts); // oldest -> newest
        }

        List<String> contextTexts = new ArrayList<>();
        int remaining = maxMessages - replyTexts.size();
        if (remaining > 0 && olderSurroundingNewestFirst != null) {
            for (ContextEntry entry : olderSurroundingNewestFirst) {
                if (contextTexts.size() >= remaining) {
                    break;
                }
                if (entry == null || entry.ayuDeleted()) {
                    continue;
                }
                String key = entry.dialogId() + ":" + entry.messageId();
                if (!seen.add(key)) {
                    continue;
                }
                String usable = extractUsableText(entry.plainText());
                if (usable != null) {
                    contextTexts.add(usable);
                }
            }
        }
        if (!contextTexts.isEmpty()) {
            Collections.reverse(contextTexts); // oldest -> newest
        }

        if (replyTexts.isEmpty() && contextTexts.isEmpty()) {
            return null;
        }

        StringBuilder sb = new StringBuilder();
        String trimmedTitle = dialogTitle != null ? dialogTitle.trim() : "";
        if (!trimmedTitle.isEmpty()) {
            sb.append("Chat: ").append(trimmedTitle).append("\n\n");
        }

        if (!replyTexts.isEmpty()) {
            sb.append("Reply chain (oldest \u2192 newest):\n");
            for (int i = 0; i < replyTexts.size(); i++) {
                sb.append('R').append(i + 1).append(": ").append(replyTexts.get(i)).append('\n');
            }
            if (isDirectReplyIncluded) {
                sb.append("\nMessage to translate replies to: R").append(replyTexts.size()).append('\n');
            } else if (hasDirectReply) {
                sb.append("\nMessage to translate is a reply, but the replied message text is unavailable.\n");
            }
            sb.append('\n');
        }

        if (!contextTexts.isEmpty()) {
            sb.append("Other context messages (chronological):\n");
            for (int i = 0; i < contextTexts.size(); i++) {
                sb.append('C').append(i + 1).append(": ").append(contextTexts.get(i)).append('\n');
            }
        }

        String out = sb.toString().trim();
        return out.isEmpty() ? null : out;
    }

    public static String buildAutoTranslateContext(int currentAccount, MessageObject message) {
        if (message == null || !shouldUseAutoLlmContext()) {
            return null;
        }
        int maxMessages = LlmConfig.getContextMessageLimit();
        if (maxMessages <= 0) {
            return null;
        }
        List<String> replyTextsNewestFirst = new ArrayList<>();
        MessageObject reply = message.replyMessageObject;
        while (reply != null && replyTextsNewestFirst.size() < maxMessages) {
            String text = reply.messageOwner != null ? reply.messageOwner.message : null;
            String usable = extractUsableText(text);
            if (usable != null) {
                replyTextsNewestFirst.add(usable);
            }
            reply = reply.replyMessageObject;
        }
        String dialogTitle = "";
        try {
            String name = DialogObject.getName(currentAccount, message.getDialogId());
            dialogTitle = name != null ? name.trim() : "";
        } catch (Throwable ignore) {
        }
        return buildAutoTranslateContextFromReplies(dialogTitle, replyTextsNewestFirst, maxMessages);
    }

    public static String buildAutoTranslateContextFromReplies(
            String dialogTitle,
            List<String> replyTextsNewestFirst,
            int maxMessages
    ) {
        if (maxMessages <= 0 || replyTextsNewestFirst == null || replyTextsNewestFirst.isEmpty()) {
            return null;
        }
        List<String> texts = new ArrayList<>(Math.min(maxMessages, replyTextsNewestFirst.size()));
        for (String raw : replyTextsNewestFirst) {
            if (texts.size() >= maxMessages) {
                break;
            }
            String usable = extractUsableText(raw);
            if (usable != null) {
                texts.add(usable);
            }
        }
        if (texts.isEmpty()) {
            return null;
        }
        Collections.reverse(texts);
        StringBuilder sb = new StringBuilder();
        String trimmedTitle = dialogTitle != null ? dialogTitle.trim() : "";
        if (!trimmedTitle.isEmpty()) {
            sb.append("Chat: ").append(trimmedTitle).append("\n\nMessages:\n\n");
        }
        for (int i = 0; i < texts.size(); i++) {
            if (i > 0) {
                sb.append("\n\n");
            }
            sb.append(texts.get(i));
        }
        return sb.toString();
    }

    public static String buildInputReplyContext(String dialogTitle, String replyText, int requestedProvider) {
        if (!LlmConfig.LLM_USE_CONTEXT.get()) {
            return null;
        }
        int effectiveProvider = TranslatorConfig.resolveEffectiveProvider(requestedProvider);
        if (effectiveProvider != TranslationProviderId.LLM) {
            return null;
        }
        if (replyText == null || replyText.trim().isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        String trimmedTitle = dialogTitle != null ? dialogTitle.trim() : "";
        if (!trimmedTitle.isEmpty()) {
            sb.append("Chat: ").append(trimmedTitle).append("\n\n");
        }
        sb.append("Replying to message:\n").append(replyText.trim());
        return sb.toString();
    }

    private static ContextEntry toContextEntry(MessageObject message) {
        String plain = MessagePlainTextExtractor.getMessagePlainText(message, null);
        return new ContextEntry(
                message.getDialogId(),
                message.getId(),
                plain,
                message.isAyuDeleted()
        );
    }

    private static int findMessageIndex(List<MessageObject> messages, MessageObject target) {
        int exact = messages.indexOf(target);
        if (exact >= 0) {
            return exact;
        }
        long dialogId = target.getDialogId();
        int id = target.getId();
        for (int i = 0; i < messages.size(); i++) {
            MessageObject candidate = messages.get(i);
            if (candidate != null && candidate.getDialogId() == dialogId && candidate.getId() == id) {
                return i;
            }
        }
        return -1;
    }

    private static String extractUsableText(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || TranslationDisplayPolicy.shouldSkipTranslation(trimmed)) {
            return null;
        }
        return trimmed;
    }
}
