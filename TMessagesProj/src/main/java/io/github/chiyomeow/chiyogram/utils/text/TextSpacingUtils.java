package io.github.chiyomeow.chiyogram.utils.text;

import androidx.annotation.Nullable;

import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.regex.Pattern;

import ws.vinta.pangu.Pangu;

/**
 * Pure-Java CJK/Latin spacing (Pangu) and string ellipsis helpers replacing legacy {@code StringUtils.kt}.
 */
public final class TextSpacingUtils {

    public record SpacedText(String text, @Nullable ArrayList<TLRPC.MessageEntity> entities) {
    }

    private static final Pangu PANGU = new Pangu();
    private static final Pattern FORMAT_CONTROL_CHARS_PATTERN = Pattern.compile("\\p{Cf}");

    private TextSpacingUtils() {
    }

    /**
     * Strips Unicode format-control characters ({@code \p{Cf}}) from untrusted display strings.
     */
    @Nullable
    public static CharSequence sanitizeFormatControlChars(@Nullable CharSequence input) {
        if (input == null || input.length() == 0) {
            return input;
        }
        return FORMAT_CONTROL_CHARS_PATTERN.matcher(input).replaceAll("");
    }

    /**
     * Truncates {@code text} to approximately {@code maxLength} visual characters, counting
     * narrow glyphs ({@code i}, {@code I}, {@code l}) as half width and appending {@code "..."}.
     */
    public static String ellipsis(String text, int maxLength) {
        int narrowCount = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == 'i' || c == 'I' || c == 'l') {
                narrowCount++;
            }
        }
        int adjustedLength = maxLength + (int) Math.ceil(narrowCount / 2.0);
        if (text.length() > adjustedLength) {
            int cut = Math.max(0, adjustedLength - 3);
            return text.substring(0, cut) + "...";
        }
        return text;
    }

    public static TLRPC.TL_textWithEntities spacingText(TLRPC.TL_textWithEntities message) {
        TLRPC.TL_textWithEntities result = new TLRPC.TL_textWithEntities();
        SpacedText spaced = spacingText(message.text, message.entities);
        result.text = spaced.text();
        result.entities = spaced.entities();
        return result;
    }

    public static boolean canUsePangu(@Nullable String text) {
        if (text == null || text.startsWith("/")) {
            return false;
        }
        String panguText = PANGU.spacingText(text);
        return panguText.length() != text.length();
    }

    public static SpacedText spacingText(
            String text,
            @Nullable ArrayList<TLRPC.MessageEntity> entities
    ) {
        if (text == null || text.startsWith("/")) {
            return new SpacedText(text, entities);
        }
        String panguText = PANGU.spacingText(text);
        if (entities == null || entities.isEmpty() || panguText.length() == text.length()) {
            return new SpacedText(panguText, entities);
        }

        int skip = 0;
        for (int i = 0; i < text.length(); i++) {
            if (i + skip >= panguText.length()) {
                break;
            }
            if (text.charAt(i) == panguText.charAt(i + skip)) {
                continue;
            }
            int insertPos = i + skip;
            for (TLRPC.MessageEntity entity : entities) {
                if (entity.offset >= insertPos) {
                    entity.offset += 1;
                } else if (entity.offset + entity.length >= insertPos) {
                    entity.length += 1;
                }
            }
            skip += 1;
        }

        // Prevent entity bounds from overflowing the spaced text length.
        for (TLRPC.MessageEntity entity : entities) {
            if (entity.offset >= panguText.length()) {
                entity.offset = Math.max(0, panguText.length() - 1);
            }
            if (entity.offset + entity.length > panguText.length()) {
                entity.length = Math.max(0, panguText.length() - entity.offset);
            }
        }

        return new SpacedText(panguText, entities);
    }
}
