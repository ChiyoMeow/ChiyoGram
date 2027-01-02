package io.github.chiyomeow.chiyogram.features.translator.messages;

import org.telegram.tgnet.TLRPC;
import org.telegram.tlgen.*;

import java.util.Objects;

import io.github.chiyomeow.chiyogram.features.translator.RichMessageTranslationCache;
import io.github.chiyomeow.chiyogram.features.translator.TranslationProviderId;

/**
 * Pure-Java decision planner for chat message translation batches: determines toggle-to-hide,
 * cache reuse, summary/original translation requirements, and post-edit staleness snapshots.
 */
public final class MessageTranslationPlanner {

    /**
     * Immutable pre-flight snapshot of a message's translatable identity and content captured
     * when a translation task starts. Checked before committing any translation result so edits
     * arriving while a request is in flight never get overwritten by stale translations.
     */
    public record MessageSnapshot(
            long dialogId,
            int messageId,
            String originalText,
            int editDate,
            String summaryText,
            boolean summarizedOpen,
            boolean rich,
            boolean poll
    ) {
        public static MessageSnapshot capture(long dialogId, int messageId, TLRPC.Message owner, boolean isPoll) {
            if (owner == null) {
                return new MessageSnapshot(dialogId, messageId, "", 0, null, false, false, false);
            }
            String summary = (owner.summaryText != null) ? owner.summaryText.text : null;
            return new MessageSnapshot(
                    dialogId,
                    messageId,
                    owner.message != null ? owner.message : "",
                    owner.edit_date,
                    summary,
                    owner.summarizedOpen,
                    owner.rich_message != null,
                    isPoll
            );
        }

        public boolean isContentUnchanged(TLRPC.Message currentOwner) {
            if (currentOwner == null) {
                return false;
            }
            if (currentOwner.edit_date != editDate) {
                return false;
            }
            String currentText = currentOwner.message != null ? currentOwner.message : "";
            if (!Objects.equals(originalText, currentText)) {
                return false;
            }
            String currentSummary = currentOwner.summaryText != null ? currentOwner.summaryText.text : null;
            return Objects.equals(summaryText, currentSummary);
        }
    }

    private MessageTranslationPlanner() {
    }

    public static boolean isRichMessage(TLRPC.Message owner) {
        return owner != null && owner.rich_message != null;
    }

    public static boolean isTranslatedPoll(TLRPC.Message owner, boolean isPoll) {
        if (!isPoll || owner == null || !(owner.media instanceof TLRPC.TL_messageMediaPoll mediaPoll)) {
            return false;
        }
        TLGen_Poll poll = mediaPoll.poll;
        if (poll == null || poll.translatedQuestion == null || poll.translatedQuestion.isEmpty()) {
            return false;
        }
        if (poll.answers == null) {
            return false;
        }
        for (TLRPC.PollAnswer answer : poll.answers) {
            if (answer == null || answer.translatedText == null || answer.translatedText.isEmpty()) {
                return false;
            }
        }
        return true;
    }

    public static boolean matchesCachedLanguage(TLRPC.Message owner, String targetLanguage) {
        if (owner == null || targetLanguage == null) {
            return false;
        }
        if (owner.summarizedOpen) {
            return owner.translatedSummaryText != null
                    && owner.translatedSummaryText.text != null
                    && !owner.translatedSummaryText.text.isEmpty()
                    && targetLanguage.equalsIgnoreCase(owner.translatedSummaryLanguage);
        }
        return targetLanguage.equalsIgnoreCase(owner.translatedToLanguage);
    }

    public static boolean needsSummaryTranslation(
            TLRPC.Message owner,
            boolean canReuseCache,
            String targetLanguage
    ) {
        if (owner == null || !owner.summarizedOpen) {
            return false;
        }
        return !canReuseCache
                || owner.translatedSummaryText == null
                || owner.translatedSummaryText.text == null
                || owner.translatedSummaryText.text.isEmpty()
                || !targetLanguage.equalsIgnoreCase(owner.translatedSummaryLanguage);
    }

    public static boolean needsOriginalTranslation(
            TLRPC.Message owner,
            boolean isPoll,
            boolean canReuseCache,
            String targetLanguage,
            long accountScopeId,
            int effectiveRichProvider,
            String preflightRichVariant,
            boolean canPreApplyRichCache,
            RichMessageTranslationCoordinator richCoordinator
    ) {
        if (owner == null) {
            return false;
        }
        if (!canReuseCache) {
            return true;
        }

        boolean languageMatches = targetLanguage != null && targetLanguage.equalsIgnoreCase(owner.translatedToLanguage);
        if (isRichMessage(owner)) {
            if (!canPreApplyRichCache) {
                return true;
            }
            boolean allowGlobal = RichMessageTranslationCache.allowsGlobalCache(
                    effectiveRichProvider,
                    preflightRichVariant != null && !preflightRichVariant.isEmpty()
            );
            return !RichMessageTranslationCoordinator.isTranslated(owner)
                    || !languageMatches
                    || !richCoordinator.matchesActiveSelection(
                            owner.rich_message, accountScopeId, effectiveRichProvider, preflightRichVariant)
                    || !richCoordinator.hasFullCache(
                            owner.rich_message, accountScopeId, effectiveRichProvider, preflightRichVariant,
                            allowGlobal, targetLanguage);
        }
        if (isPoll) {
            return !isTranslatedPoll(owner, true) || !languageMatches;
        }
        return owner.translatedText == null
                || owner.translatedText.text == null
                || owner.translatedText.text.isEmpty()
                || !languageMatches;
    }

    public static boolean hasTranslatableContent(TLRPC.Message owner, boolean isPoll) {
        if (owner == null) {
            return false;
        }
        if (isRichMessage(owner) && !RichMessageTextCollector.collectPlainTexts(owner.rich_message).isEmpty()) {
            return true;
        }
        if (isPoll) {
            return true;
        }
        return owner.message != null && !owner.message.isEmpty();
    }

    public static boolean needsTranslation(
            TLRPC.Message owner,
            boolean isPoll,
            boolean isTranslating,
            boolean canReuseCache,
            String targetLanguage,
            long accountScopeId,
            int effectiveRichProvider,
            String preflightRichVariant,
            boolean canPreApplyRichCache,
            RichMessageTranslationCoordinator richCoordinator
    ) {
        if (isTranslating || !hasTranslatableContent(owner, isPoll)) {
            return false;
        }
        return needsSummaryTranslation(owner, canReuseCache, targetLanguage)
                || needsOriginalTranslation(
                        owner, isPoll, canReuseCache, targetLanguage, accountScopeId,
                        effectiveRichProvider, preflightRichVariant, canPreApplyRichCache, richCoordinator);
    }

    public static boolean isAlreadyTranslatedForToggle(
            TLRPC.Message owner,
            boolean isMessageTranslatedFlag,
            boolean canReuseCache,
            int effectiveRichProvider,
            RichMessageTranslationCoordinator richCoordinator
    ) {
        if (owner == null) {
            return false;
        }
        if (isRichMessage(owner)) {
            if (!richCoordinator.hasActiveTranslation(owner)) {
                return false;
            }
            if (canReuseCache) {
                return true;
            }
            return richCoordinator.getTranslatedProvider(owner) == effectiveRichProvider;
        }
        return isMessageTranslatedFlag;
    }
}
