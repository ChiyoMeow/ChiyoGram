package io.github.chiyomeow.chiyogram.features.translator.formatting;

import org.telegram.tgnet.TLRPC;

/**
 * Pure-Java translation display mode and original+translation formatting policy.
 *
 * <p>Owned here to break the legacy circular dependency between {@code MessageHelper} and
 * {@code MessageTrans.kt}, while keeping display-mode rules and separator formatting strictly
 * character-identical and testable offline without Android {@code TextUtils}.
 */
public final class TranslationDisplayPolicy {

    public static final int MODE_WITH_ORIGINAL_OFF = 0;
    public static final int MODE_WITH_ORIGINAL_MANUAL_ONLY = 1;
    public static final int MODE_WITH_ORIGINAL_ALL = 2;

    public static final String TRANSLATION_SEPARATOR = "\n\n--------\n\n";

    private TranslationDisplayPolicy() {
    }

    public static boolean shouldKeepOriginalForManualTranslation(int translatorMode) {
        return translatorMode == MODE_WITH_ORIGINAL_MANUAL_ONLY
                || translatorMode == MODE_WITH_ORIGINAL_ALL;
    }

    public static boolean shouldKeepOriginalForDisplay(
            int translatorMode,
            boolean manualTranslated,
            boolean autoTranslated
    ) {
        if (translatorMode == MODE_WITH_ORIGINAL_ALL) {
            return manualTranslated || autoTranslated;
        }
        return translatorMode == MODE_WITH_ORIGINAL_MANUAL_ONLY && manualTranslated;
    }

    public static String buildTranslatedDisplayText(
            CharSequence originalText,
            TLRPC.TL_textWithEntities translatedText,
            boolean keepOriginal
    ) {
        return buildTranslatedDisplayText(
                originalText,
                translatedText != null ? translatedText.text : null,
                keepOriginal
        );
    }

    public static String buildTranslatedDisplayText(
            CharSequence originalText,
            String translatedText,
            boolean keepOriginal
    ) {
        if (translatedText == null || translatedText.isEmpty()) {
            return originalText == null ? "" : originalText.toString();
        }
        if (!keepOriginal || originalText == null || originalText.length() == 0) {
            return translatedText;
        }
        return originalText + TRANSLATION_SEPARATOR + translatedText;
    }

    /**
     * Returns {@code true} when {@code message} is empty or consists exclusively of whitespace,
     * mentions ({@code @...}), hashtags ({@code #...}), bot commands ({@code /...}), or URLs
     * ({@code http://}, {@code https://}, {@code ftp://}).
     */
    public static boolean shouldSkipTranslation(String message) {
        if (message == null || message.isEmpty()) {
            return true;
        }
        int len = message.length();
        int wordStart = 0;
        for (int i = 0; i <= len; i++) {
            if (i == len || Character.isWhitespace(message.charAt(i))) {
                if (wordStart < i && !isSkippedWord(message, wordStart, i)) {
                    return false;
                }
                wordStart = i + 1;
            }
        }
        return true;
    }

    private static boolean isSkippedWord(String message, int start, int end) {
        int wordLen = end - start;
        if (wordLen == 0) {
            return true;
        }
        char firstChar = message.charAt(start);
        switch (firstChar) {
            case '@':
            case '#':
            case '/':
                return true;
            case 'h':
                if (wordLen >= 8) {
                    return message.startsWith("http://", start) || message.startsWith("https://", start);
                }
                return wordLen == 7 && message.startsWith("http://", start);
            case 'f':
                return wordLen >= 6 && message.startsWith("ftp://", start);
            default:
                return false;
        }
    }
}
