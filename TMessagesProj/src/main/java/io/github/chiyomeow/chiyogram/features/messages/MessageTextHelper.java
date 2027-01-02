package io.github.chiyomeow.chiyogram.features.messages;

import android.text.Spannable;
import android.text.SpannableStringBuilder;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MediaDataController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.NotificationCenter;
import org.telegram.tgnet.TLRPC;
import org.telegram.tlgen.*;
import org.telegram.ui.ChatActivity;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.function.BiFunction;
import java.util.function.LongFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Message text presentation, Zalgo sanitization, forwarded-date formatting, Markdown detection,
 * dice eligibility, and message content refresh helpers extracted from legacy {@code MessageHelper}.
 */
public final class MessageTextHelper {

    private static final Pattern ZALGO_PATTERN = Pattern.compile("\\p{M}{4}");
    private static final Pattern ZALGO_CLEANUP = Pattern.compile("\\p{M}+");

    private MessageTextHelper() {
    }

    public static void resetMessageContent(int account, long dialogId, @Nullable MessageObject messageObject) {
        if (messageObject == null) {
            return;
        }
        TLRPC.Message message = messageObject.messageOwner;
        MessageObject obj = new MessageObject(account, message, true, true);
        ArrayList<MessageObject> arrayList = new ArrayList<>();
        arrayList.add(obj);
        NotificationCenter.getInstance(account).postNotificationName(
                NotificationCenter.replaceMessagesObjects, dialogId, arrayList, false, true);
    }

    public static void resetMessageContent(
            int account,
            long dialogId,
            @Nullable ArrayList<MessageObject> messageObjects
    ) {
        if (messageObjects == null) {
            return;
        }
        ArrayList<MessageObject> arrayList = new ArrayList<>();
        for (MessageObject messageObject : messageObjects) {
            MessageObject obj = new MessageObject(account, messageObject.messageOwner, true, true);
            arrayList.add(obj);
        }
        NotificationCenter.getInstance(account).postNotificationName(
                NotificationCenter.replaceMessagesObjects, dialogId, arrayList, false);
    }

    @Nullable
    public static String showForwardDate(@Nullable MessageObject obj, @Nullable String orig) {
        long date = obj != null && obj.messageOwner != null && obj.messageOwner.fwd_from != null
                ? obj.messageOwner.fwd_from.date
                : 0L;
        boolean enabled = ChatBehaviorConfig.DATE_OF_FORWARDED_MSG.get();
        return formatForwardDate(
                enabled,
                date,
                orig,
                LocaleController::formatDate,
                ts -> LocaleController.getInstance().getFormatterDay().format(new Date(ts * 1000L))
        );
    }

    @Nullable
    public static String formatForwardDate(
            boolean enabled,
            long forwardDateSeconds,
            @Nullable String orig,
            @NonNull LongFunction<String> dayFormatter,
            @NonNull LongFunction<String> timeFormatter
    ) {
        if (!enabled || forwardDateSeconds == 0L) {
            return orig;
        }
        String day = dayFormatter.apply(forwardDateSeconds);
        String time = timeFormatter.apply(forwardDateSeconds);
        if (day != null && day.equals(time)) {
            return orig + " · " + day;
        }
        return orig + " · " + day + ' ' + time;
    }

    @NonNull
    public static String zalgoFilter(@Nullable String text) {
        CharSequence res = zalgoFilter((CharSequence) text);
        return res == null ? "" : res.toString();
    }

    @NonNull
    public static CharSequence zalgoFilter(@Nullable CharSequence text) {
        return zalgoFilter(text, ChatBehaviorConfig.ZALGO_FILTER.get());
    }

    @NonNull
    public static CharSequence zalgoFilter(@Nullable CharSequence text, boolean enabled) {
        if (text == null || text.length() == 0) {
            return "";
        }
        if (!enabled) {
            return text;
        }
        if (text.length() < 4 || text.length() > 2048) {
            return text;
        }
        if (!ZALGO_PATTERN.matcher(text).find()) {
            return text;
        }

        if (!(text instanceof Spannable)) {
            return ZALGO_CLEANUP.matcher(text).replaceAll("");
        }

        SpannableStringBuilder ssb = new SpannableStringBuilder(text);
        Matcher matcher = ZALGO_CLEANUP.matcher(ssb);
        List<int[]> ranges = new ArrayList<>();
        while (matcher.find()) {
            ranges.add(new int[]{matcher.start(), matcher.end()});
        }
        for (int i = ranges.size() - 1; i >= 0; i--) {
            int[] range = ranges.get(i);
            ssb.delete(range[0], range[1]);
        }
        return ssb;
    }

    /**
     * Checks whether {@code text} parses into at least one Telegram Markdown entity using the
     * caller's explicit {@code account} (never reading mutable global {@code UserConfig.selectedAccount}).
     */
    public static boolean containsMarkdown(int account, @Nullable CharSequence text) {
        if (text == null || text.length() == 0) {
            return false;
        }
        CharSequence newText = AndroidUtilities.getTrimmedString(text);
        CharSequence[] message = new CharSequence[]{AndroidUtilities.getTrimmedString(newText)};
        return containsMarkdown(
                account,
                message,
                (acc, msgArr) -> MediaDataController.getInstance(acc).getEntities(msgArr, true)
        );
    }

    public static boolean containsMarkdown(
            int account,
            @NonNull CharSequence[] messageBuffer,
            @NonNull BiFunction<Integer, CharSequence[], List<?>> entityExtractor
    ) {
        List<?> entities = entityExtractor.apply(account, messageBuffer);
        return entities != null && !entities.isEmpty();
    }

    public static boolean canSendAsDice(
            @Nullable String text,
            @Nullable ChatActivity parentFragment,
            long dialogId
    ) {
        if (text == null || parentFragment == null) {
            return false;
        }
        boolean canSendGames = true;
        if (DialogObject.isChatDialog(dialogId)) {
            TLGen_Chat chat = parentFragment.getMessagesController().getChat(-dialogId);
            canSendGames = ChatObject.canSendStickers(chat);
        }
        return canSendAsDice(text, canSendGames, parentFragment.getMessagesController().diceEmojies);
    }

    public static boolean canSendAsDice(
            @Nullable String text,
            boolean canSendGames,
            @Nullable Collection<String> diceEmojis
    ) {
        if (!canSendGames || text == null || diceEmojis == null) {
            return false;
        }
        // noinspection UnnecessaryUnicodeEscape
        return diceEmojis.contains(text.replace("\ufe0f", ""));
    }
}
