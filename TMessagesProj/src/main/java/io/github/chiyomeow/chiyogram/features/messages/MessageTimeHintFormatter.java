package io.github.chiyomeow.chiyogram.features.messages;

import android.graphics.drawable.Drawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.ColoredImageSpan;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.function.IntFunction;

/**
 * Shared message timestamp hint formatter used by both real {@code ChatActivity} bubbles and the
 * chat settings sticker-size preview.
 */
public final class MessageTimeHintFormatter {

    public enum EntryType {
        SENT,
        EDITED,
        FORWARDED
    }

    public record TimeHintEntry(EntryType type, int timestamp, String formattedText) {
    }

    private static Drawable cachedSentDrawable;
    private static SpannableStringBuilder cachedSentSpan;
    private static Drawable cachedEditDrawable;
    private static SpannableStringBuilder cachedEditSpan;
    private static Drawable cachedForwardDrawable;
    private static SpannableStringBuilder cachedForwardSpan;

    private MessageTimeHintFormatter() {
    }

    public static String formatTime(int timestamp) {
        Date date = new Date(timestamp * 1000L);
        return LocaleController.formatString(
                R.string.formatDateAtTime,
                LocaleController.getInstance().getFormatterYear().format(date),
                LocaleController.getInstance().getFormatterDay().format(date)
        );
    }

    /**
     * Pure, JVM-testable time-hint entry builder producing sent, optional edited, and optional
     * forwarded timestamp rows in exact display order.
     */
    public static List<TimeHintEntry> buildEntries(
            int sentDate,
            int editDate,
            int forwardDate,
            IntFunction<String> timeFormatter
    ) {
        IntFunction<String> formatter = timeFormatter != null ? timeFormatter : String::valueOf;
        List<TimeHintEntry> entries = new ArrayList<>(3);
        entries.add(new TimeHintEntry(EntryType.SENT, sentDate, formatter.apply(sentDate)));
        if (editDate != 0) {
            entries.add(new TimeHintEntry(EntryType.EDITED, editDate, formatter.apply(editDate)));
        }
        if (forwardDate != 0) {
            entries.add(new TimeHintEntry(EntryType.FORWARDED, forwardDate, formatter.apply(forwardDate)));
        }
        return Collections.unmodifiableList(entries);
    }

    public static CharSequence getTimeHintText(MessageObject messageObject) {
        if (messageObject == null || messageObject.messageOwner == null) {
            return "";
        }
        int sentDate = messageObject.messageOwner.date;
        int editDate = messageObject.messageOwner.edit_date;
        int forwardDate = messageObject.messageOwner.fwd_from != null
                ? messageObject.messageOwner.fwd_from.date
                : 0;

        List<TimeHintEntry> entries = buildEntries(sentDate, editDate, forwardDate, MessageTimeHintFormatter::formatTime);
        SpannableStringBuilder text = new SpannableStringBuilder();
        for (int i = 0; i < entries.size(); i++) {
            TimeHintEntry entry = entries.get(i);
            if (i > 0) {
                text.append('\n');
            }
            text.append(getIconSpan(entry.type()));
            text.append(' ');
            text.append(entry.formattedText());
        }
        return text;
    }

    private static synchronized SpannableStringBuilder getIconSpan(EntryType type) {
        switch (type) {
            case SENT: {
                Drawable drawable = Theme.chat_timeHintSentDrawable;
                if (cachedSentSpan == null || cachedSentDrawable != drawable) {
                    cachedSentDrawable = drawable;
                    cachedSentSpan = new SpannableStringBuilder("\u200B");
                    cachedSentSpan.setSpan(new ColoredImageSpan(drawable), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                return cachedSentSpan;
            }
            case EDITED: {
                Drawable drawable = Theme.chat_editDrawable;
                if (cachedEditSpan == null || cachedEditDrawable != drawable) {
                    cachedEditDrawable = drawable;
                    cachedEditSpan = new SpannableStringBuilder("\u200B");
                    cachedEditSpan.setSpan(new ColoredImageSpan(drawable), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                return cachedEditSpan;
            }
            case FORWARDED:
            default: {
                Drawable drawable = Theme.chat_timeHintForwardDrawable;
                if (cachedForwardSpan == null || cachedForwardDrawable != drawable) {
                    cachedForwardDrawable = drawable;
                    cachedForwardSpan = new SpannableStringBuilder("\u200B");
                    ColoredImageSpan span = new ColoredImageSpan(drawable);
                    span.setSize(AndroidUtilities.dp(12f));
                    cachedForwardSpan.setSpan(span, 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                return cachedForwardSpan;
            }
        }
    }
}
