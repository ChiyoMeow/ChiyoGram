package io.github.chiyomeow.chiyogram.features.translator.formatting;

import androidx.annotation.Nullable;

import org.telegram.messenger.MessageObject;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.function.UnaryOperator;

import io.github.chiyomeow.chiyogram.features.translator.TranslatorConfig;
import io.github.chiyomeow.chiyogram.utils.text.MessageEntityUtils;

/**
 * Resolves, filters (Markdown preservation policy), and offset-merges {@link TLRPC.MessageEntity}
 * lists for original, translated, appended-translation, summarized, and transcribed message text.
 */
public final class TranslatedEntityMerger {

    private TranslatedEntityMerger() {
    }

    @Nullable
    public static ArrayList<TLRPC.MessageEntity> reparseMessageEntities(
            @Nullable ArrayList<TLRPC.MessageEntity> translatedEntities
    ) {
        return reparseMessageEntities(translatedEntities, TranslatorConfig.TRANSLATOR_KEEP_MARKDOWN.get());
    }

    @Nullable
    public static ArrayList<TLRPC.MessageEntity> reparseMessageEntities(
            @Nullable ArrayList<TLRPC.MessageEntity> translatedEntities,
            boolean keepMarkdown
    ) {
        if (translatedEntities == null) {
            return null;
        }
        if (keepMarkdown) {
            return translatedEntities;
        }
        ArrayList<TLRPC.MessageEntity> entities = new ArrayList<>();
        for (TLRPC.MessageEntity entity : translatedEntities) {
            boolean isMarkdownEntity = entity instanceof TLRPC.TL_messageEntitySpoiler
                    || entity instanceof TLRPC.TL_messageEntityBold
                    || entity instanceof TLRPC.TL_messageEntityItalic
                    || entity instanceof TLRPC.TL_messageEntityCode
                    || entity instanceof TLRPC.TL_messageEntityStrike
                    || entity instanceof TLRPC.TL_messageEntityUnderline;
            if (!isMarkdownEntity) {
                entities.add(entity);
            }
        }
        return entities;
    }

    @Nullable
    public static ArrayList<TLRPC.MessageEntity> getEntitiesForText(
            @Nullable MessageObject messageObject,
            @Nullable CharSequence text,
            boolean summarized
    ) {
        if (messageObject == null || messageObject.messageOwner == null) {
            return null;
        }
        final TLRPC.Message messageOwner = messageObject.messageOwner;
        if (summarized) {
            if (messageObject.translated && messageOwner.translatedSummaryText != null) {
                return mergeAppendTranslatedEntities(
                        messageOwner.summaryText != null ? messageOwner.summaryText.entities : null,
                        messageOwner.translatedSummaryText,
                        text
                );
            } else if (messageOwner.summaryText != null) {
                return messageOwner.summaryText.entities;
            }
            return null;
        }
        if (messageObject.translated) {
            if (messageOwner.voiceTranscriptionOpen) {
                return messageOwner.translatedVoiceTranscription != null
                        ? messageOwner.translatedVoiceTranscription.entities
                        : null;
            } else {
                return messageOwner.translatedText != null
                        ? mergeAppendTranslatedEntities(messageOwner.entities, messageOwner.translatedText, text)
                        : null;
            }
        }
        if (messageOwner.translated && messageOwner.translatedText != null) {
            return mergeAppendTranslatedEntities(messageOwner.entities, messageOwner.translatedText, text);
        }
        return messageOwner.entities;
    }

    @Nullable
    public static ArrayList<TLRPC.MessageEntity> mergeAppendTranslatedEntities(
            @Nullable ArrayList<TLRPC.MessageEntity> baseEntities,
            @Nullable TLRPC.TL_textWithEntities translatedText,
            @Nullable CharSequence fullText
    ) {
        return mergeAppendTranslatedEntities(
                baseEntities,
                translatedText,
                fullText,
                TranslatorConfig.TRANSLATOR_KEEP_MARKDOWN.get(),
                MessageEntityUtils::copyMessageEntity
        );
    }

    @Nullable
    public static ArrayList<TLRPC.MessageEntity> mergeAppendTranslatedEntities(
            @Nullable ArrayList<TLRPC.MessageEntity> baseEntities,
            @Nullable TLRPC.TL_textWithEntities translatedText,
            @Nullable CharSequence fullText,
            boolean keepMarkdown,
            UnaryOperator<TLRPC.MessageEntity> entityCopier
    ) {
        if (fullText == null
                || translatedText == null
                || translatedText.text == null
                || translatedText.text.isEmpty()
                || translatedText.entities == null) {
            return baseEntities;
        }
        final int fullLen = fullText.length();
        final int translatedLen = translatedText.text.length();
        if (translatedLen == 0 || fullLen < translatedLen) {
            return baseEntities;
        }
        final int translatedOffset = fullLen - translatedLen;
        final ArrayList<TLRPC.MessageEntity> translatedEntities =
                reparseMessageEntities(translatedText.entities, keepMarkdown);
        if (translatedEntities == null) {
            return baseEntities;
        }
        if (translatedOffset == 0) {
            return translatedEntities;
        }
        if (!charRegionMatches(fullText, translatedOffset, translatedText.text, 0, translatedLen)) {
            return baseEntities;
        }
        final ArrayList<TLRPC.MessageEntity> merged = new ArrayList<>();
        if (baseEntities != null) {
            merged.addAll(baseEntities);
        }
        for (int i = 0, size = translatedEntities.size(); i < size; i++) {
            final TLRPC.MessageEntity entity = translatedEntities.get(i);
            if (entity == null) {
                continue;
            }
            final TLRPC.MessageEntity copied = entityCopier.apply(entity);
            if (copied == null) {
                continue;
            }
            copied.offset += translatedOffset;
            if (copied.length <= 0 || copied.offset < 0 || copied.offset >= fullLen) {
                continue;
            }
            if (copied.offset + copied.length > fullLen) {
                copied.length = fullLen - copied.offset;
            }
            merged.add(copied);
        }
        return merged;
    }

    private static boolean charRegionMatches(
            CharSequence a,
            int toffset,
            CharSequence b,
            int ooffset,
            int len
    ) {
        if (toffset < 0 || ooffset < 0 || toffset + len > a.length() || ooffset + len > b.length()) {
            return false;
        }
        for (int i = 0; i < len; i++) {
            if (a.charAt(toffset + i) != b.charAt(ooffset + i)) {
                return false;
            }
        }
        return true;
    }
}
