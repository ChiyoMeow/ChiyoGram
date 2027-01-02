package io.github.chiyomeow.chiyogram.features.translator;

import org.telegram.tgnet.TLRPC;
import org.telegram.tlgen.*;

import java.util.Arrays;

/**
 * Pure-Java replacement for legacy {@code PollTransUpdates.kt} copying existing translated poll
 * question and option texts onto refreshed poll updates.
 */
public final class PollTranslationUpdater {

    private PollTranslationUpdater() {
    }

    public static void applyPollTranslations(TLRPC.TL_messageMediaPoll sourceMedia, TLGen_Poll targetPoll) {
        if (sourceMedia == null || sourceMedia.poll == null || targetPoll == null) {
            return;
        }
        TLGen_Poll sourcePoll = sourceMedia.poll;
        targetPoll.translatedQuestion = sourcePoll.translatedQuestion;
        if (sourcePoll.answers == null || targetPoll.answers == null) {
            return;
        }
        for (TLRPC.PollAnswer targetAnswer : targetPoll.answers) {
            if (targetAnswer == null) {
                continue;
            }
            TLRPC.PollAnswer matched = findMatchingAnswer(sourcePoll, targetAnswer);
            if (matched != null) {
                targetAnswer.translatedText = matched.translatedText;
            }
        }
    }

    private static TLRPC.PollAnswer findMatchingAnswer(TLGen_Poll sourcePoll, TLRPC.PollAnswer targetAnswer) {
        if (targetAnswer.option != null && targetAnswer.option.length > 0) {
            for (TLRPC.PollAnswer candidate : sourcePoll.answers) {
                if (candidate != null && Arrays.equals(candidate.option, targetAnswer.option)) {
                    return candidate;
                }
            }
        }
        String targetText = (targetAnswer.text != null) ? targetAnswer.text.text : null;
        if (targetText == null) {
            return null;
        }
        for (TLRPC.PollAnswer candidate : sourcePoll.answers) {
            if (candidate != null && candidate.text != null && targetText.equals(candidate.text.text)) {
                return candidate;
            }
        }
        return null;
    }
}
