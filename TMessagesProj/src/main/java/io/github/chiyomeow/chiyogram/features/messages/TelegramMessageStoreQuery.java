package io.github.chiyomeow.chiyogram.features.messages;

import androidx.annotation.Nullable;

import org.telegram.SQLite.SQLiteCursor;
import org.telegram.SQLite.SQLiteException;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.NativeByteBuffer;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Direct Telegram {@code messages_v2} SQLite lookup helpers and restricted-edit retention policy
 * extracted from legacy {@code MessageHelper}.
 */
public final class TelegramMessageStoreQuery {

    private TelegramMessageStoreQuery() {
    }

    /**
     * Reads a single message payload from Telegram's local {@code messages_v2} table for the
     * given {@code account}, ensuring both {@link NativeByteBuffer} and {@link SQLiteCursor} are
     * always released.
     */
    @Nullable
    public static TLRPC.Message getMessage(int account, long dialogId, long msgId) {
        TLRPC.Message message = null;
        SQLiteCursor cursor = null;
        NativeByteBuffer data = null;
        try {
            cursor = MessagesStorage.getInstance(account).getDatabase().queryFinalized(
                    String.format(Locale.US,
                            "SELECT data FROM messages_v2 WHERE uid = %d AND mid = %d LIMIT 1",
                            dialogId, msgId)
            );
            while (cursor.next()) {
                data = cursor.byteBufferValue(0);
                if (data != null) {
                    message = TLRPC.Message.TLdeserialize(data, data.readInt32(false), false);
                    if (message != null) {
                        message.readAttachPath(data, UserConfig.getInstance(account).clientUserId);
                    }
                    data.reuse();
                    data = null;
                }
            }
        } catch (Exception e) {
            FileLog.e(e);
        } finally {
            if (data != null) {
                data.reuse();
            }
            if (cursor != null) {
                cursor.dispose();
            }
        }
        return message;
    }

    /**
     * Batch-reads messages by ID from Telegram's local {@code messages_v2} table for the given
     * {@code account}. Returns {@code null} when {@code messageIds} is empty or no rows match.
     */
    @Nullable
    public static ArrayList<TLRPC.Message> getMessages(
            int account,
            long dialogId,
            @Nullable List<Integer> messageIds
    ) {
        if (messageIds == null || messageIds.isEmpty()) {
            return null;
        }
        String ids = joinMessageIds(messageIds);
        if (ids.isEmpty()) {
            return null;
        }
        ArrayList<TLRPC.Message> messages = null;
        SQLiteCursor cursor = null;
        NativeByteBuffer data = null;
        try {
            cursor = MessagesStorage.getInstance(account).getDatabase().queryFinalized(
                    String.format(Locale.US,
                            "SELECT data FROM messages_v2 WHERE uid = %d AND mid IN (%s)",
                            dialogId, ids)
            );
            long clientUserId = UserConfig.getInstance(account).clientUserId;
            while (cursor.next()) {
                data = cursor.byteBufferValue(0);
                if (data != null) {
                    TLRPC.Message message = TLRPC.Message.TLdeserialize(data, data.readInt32(false), false);
                    if (message != null) {
                        message.readAttachPath(data, clientUserId);
                        if (messages == null) {
                            messages = new ArrayList<>();
                        }
                        messages.add(message);
                    }
                    data.reuse();
                    data = null;
                }
            }
        } catch (SQLiteException e) {
            FileLog.e(e);
        } finally {
            if (data != null) {
                data.reuse();
            }
            if (cursor != null) {
                cursor.dispose();
            }
        }
        return messages;
    }

    /**
     * Preserves the existing local message when a server edit attaches new
     * {@code restriction_reason} entries to an unrestricted message.
     */
    public static boolean shouldKeepLocalMessageOnRestrictedEdit(
            @Nullable TLRPC.Message oldMessage,
            @Nullable TLRPC.Message newMessage
    ) {
        if (oldMessage == null || newMessage == null) {
            return false;
        }
        return (oldMessage.restriction_reason == null || oldMessage.restriction_reason.isEmpty())
                && newMessage.restriction_reason != null
                && !newMessage.restriction_reason.isEmpty();
    }

    public static String joinMessageIds(@Nullable List<Integer> messageIds) {
        if (messageIds == null || messageIds.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (Integer id : messageIds) {
            if (id == null) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(id);
        }
        return sb.toString();
    }
}
