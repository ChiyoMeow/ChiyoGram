package io.github.chiyomeow.chiyogram.features.filters;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.SQLite.SQLiteCursor;
import org.telegram.SQLite.SQLiteException;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.NativeByteBuffer;
import org.telegram.tgnet.TLRPC;
import org.telegram.tlgen.*;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.function.BiFunction;
import java.util.function.LongPredicate;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Filter-aware message checks and Telegram {@code messages_v2} last-unfiltered-message preview
 * queries extracted from legacy {@code MessageHelper}.
 *
 * <p>Preserves exact 20-message scan window, reply-target lookup caching, account isolation,
 * guaranteed cursor/buffer cleanup, and UI-thread callback dispatch.
 */
public final class FilteredMessageLookup {

    public static final int PREVIEW_SCAN_LIMIT = 20;

    public interface FilteredMessageCallback {
        void onLoaded(@Nullable MessageObject result);
    }

    /**
     * Pure-Java candidate descriptor used to test filtering, reply-target caching, and window
     * scanning without Android SQLite or JNI dependencies.
     */
    public static final class CandidateMessage<T> {
        public final T payload;
        public final long fromChatId;
        public final boolean hasReply;
        public final long replyDialogId;
        public final long replyMsgId;
        @Nullable
        public final Long inlineReplyFromChatId;

        public CandidateMessage(
                T payload,
                long fromChatId,
                boolean hasReply,
                long replyDialogId,
                long replyMsgId,
                @Nullable Long inlineReplyFromChatId
        ) {
            this.payload = payload;
            this.fromChatId = fromChatId;
            this.hasReply = hasReply;
            this.replyDialogId = replyDialogId;
            this.replyMsgId = replyMsgId;
            this.inlineReplyFromChatId = inlineReplyFromChatId;
        }
    }

    private FilteredMessageLookup() {
    }

    public static boolean isBlockedUser(int account, long senderId) {
        if (!FilterConfig.IGNORE_BLOCKED.get()) {
            return false;
        }
        return MessagesController.getInstance(account).blockePeers.indexOfKey(senderId) >= 0
                || FilterEngine.isCustomFilteredPeer(senderId);
    }

    public static boolean isBlockedOrFiltered(int account, @Nullable TLRPC.Message message) {
        if (message == null) {
            return false;
        }
        return isBlockedOrFiltered(account, new MessageObject(account, message, false, false));
    }

    public static boolean isBlockedOrFiltered(int account, @Nullable MessageObject message) {
        if (message == null) {
            return false;
        }
        long fromId = message.getFromChatId();
        boolean blocked = isBlockedUser(account, fromId) || FilterEngine.isBlockedChannel(fromId);
        return blocked || FilterEngine.isFiltered(message, null);
    }

    public static void loadLastMessageSkippingFilteredAsync(
            int account,
            long dialogId,
            @Nullable FilteredMessageCallback callback
    ) {
        loadAsync(
                () -> getLastMessageSkippingFiltered(account, dialogId),
                Utilities.globalQueue::postRunnable,
                AndroidUtilities::runOnUIThread,
                callback
        );
    }

    public static void loadAsync(
            @NonNull Supplier<MessageObject> loader,
            @NonNull Executor backgroundExecutor,
            @NonNull Executor uiExecutor,
            @Nullable FilteredMessageCallback callback
    ) {
        Objects.requireNonNull(loader, "loader");
        Objects.requireNonNull(backgroundExecutor, "backgroundExecutor");
        Objects.requireNonNull(uiExecutor, "uiExecutor");
        backgroundExecutor.execute(() -> {
            MessageObject result = loader.get();
            if (callback != null) {
                uiExecutor.execute(() -> callback.onLoaded(result));
            }
        });
    }

    @Nullable
    public static MessageObject getLastMessageSkippingFiltered(int account, long dialogId) {
        SQLiteCursor cursor = null;
        NativeByteBuffer data = null;
        NativeByteBuffer replyData = null;
        try {
            boolean ignoreBlocked = FilterConfig.IGNORE_BLOCKED.get();
            long currentUserId = UserConfig.getInstance(account).clientUserId;
            MessagesStorage storage = MessagesStorage.getInstance(account);
            MessagesController controller = MessagesController.getInstance(account);
            HashMap<Long, HashMap<Long, TLRPC.Message>> replyMessageCache = ignoreBlocked ? new HashMap<>() : null;
            String query = ignoreBlocked
                    ? String.format(Locale.US,
                    "SELECT data,send_state,mid,date,replydata FROM messages_v2 WHERE uid = %d ORDER BY date DESC LIMIT %d,%d",
                    dialogId, 0, PREVIEW_SCAN_LIMIT)
                    : String.format(Locale.US,
                    "SELECT data,send_state,mid,date FROM messages_v2 WHERE uid = %d ORDER BY date DESC LIMIT %d,%d",
                    dialogId, 0, PREVIEW_SCAN_LIMIT);
            cursor = storage.getDatabase().queryFinalized(query);
            while (cursor.next()) {
                data = cursor.byteBufferValue(0);
                if (data == null) {
                    continue;
                }
                TLRPC.Message message = TLRPC.Message.TLdeserialize(data, data.readInt32(false), false);
                if (message == null) {
                    data.reuse();
                    data = null;
                    continue;
                }
                message.send_state = cursor.intValue(1);
                message.id = cursor.intValue(2);
                message.date = cursor.intValue(3);
                message.dialog_id = dialogId;
                message.readAttachPath(data, currentUserId);
                data.reuse();
                data = null;

                if (ignoreBlocked) {
                    long fromId = MessageObject.getFromChatId(message);
                    if (isBlockedUser(account, fromId) || FilterEngine.isBlockedChannel(fromId)) {
                        continue;
                    }
                    if (message.reply_to != null && message.reply_to.reply_to_msg_id != 0) {
                        if (!cursor.isNull(4)) {
                            replyData = cursor.byteBufferValue(4);
                            if (replyData != null) {
                                message.replyMessage = TLRPC.Message.TLdeserialize(
                                        replyData, replyData.readInt32(false), false);
                                if (message.replyMessage != null) {
                                    message.replyMessage.readAttachPath(replyData, currentUserId);
                                }
                                replyData.reuse();
                                replyData = null;
                            }
                        }
                        if (message.replyMessage == null) {
                            long replyDialogId = MessageObject.getReplyToDialogId(message);
                            if (replyDialogId == 0) {
                                replyDialogId = dialogId;
                            }
                            long replyMsgId = message.reply_to.reply_to_msg_id;
                            HashMap<Long, TLRPC.Message> dialogCache =
                                    replyMessageCache.computeIfAbsent(replyDialogId, k -> new HashMap<>());
                            if (dialogCache.containsKey(replyMsgId)) {
                                message.replyMessage = dialogCache.get(replyMsgId);
                            } else {
                                message.replyMessage = queryReplyMessageFromStorage(
                                        storage, currentUserId, replyDialogId, replyMsgId);
                                dialogCache.put(replyMsgId, message.replyMessage);
                            }
                        }
                        if (message.replyMessage != null) {
                            long replyFromId = MessageObject.getFromChatId(message.replyMessage);
                            if (isBlockedUser(account, replyFromId) || FilterEngine.isBlockedChannel(replyFromId)) {
                                continue;
                            }
                        }
                    }
                }

                MessageObject obj = new MessageObject(account, message, false, false);
                if (FilterEngine.isFiltered(obj, null)) {
                    continue;
                }
                if (controller.getUser(obj.getSenderId()) == null) {
                    TLGen_User user = storage.getUser(obj.getSenderId());
                    if (user != null) {
                        controller.putUser(user, true);
                    }
                }
                return obj;
            }
        } catch (SQLiteException e) {
            FileLog.e("RegexFilter, SQLiteException when reading last unfiltered message", e);
        } finally {
            if (replyData != null) {
                replyData.reuse();
            }
            if (data != null) {
                data.reuse();
            }
            if (cursor != null) {
                cursor.dispose();
            }
        }
        return null;
    }

    /**
     * Pure-Java selection engine mirroring {@link #getLastMessageSkippingFiltered(int, long)}
     * (20-message window, blocked sender/reply skipping, per-dialog reply lookup cache, regex
     * filter check) for deterministic JVM verification.
     */
    @Nullable
    public static <T> T selectFirstUnfilteredCandidate(
            @NonNull List<CandidateMessage<T>> candidates,
            boolean ignoreBlocked,
            @NonNull LongPredicate isPeerBlocked,
            @NonNull BiFunction<Long, Long, Long> replySenderLookup,
            @NonNull Predicate<T> isRegexFiltered
    ) {
        Map<Long, Map<Long, Long>> replySenderCache = ignoreBlocked ? new HashMap<>() : null;
        int limit = Math.min(candidates.size(), PREVIEW_SCAN_LIMIT);
        for (int i = 0; i < limit; i++) {
            CandidateMessage<T> candidate = candidates.get(i);
            if (candidate == null) {
                continue;
            }
            if (ignoreBlocked) {
                if (isPeerBlocked.test(candidate.fromChatId)) {
                    continue;
                }
                if (candidate.hasReply && candidate.replyMsgId != 0) {
                    Long replyFrom = candidate.inlineReplyFromChatId;
                    if (replyFrom == null) {
                        Map<Long, Long> dialogCache =
                                replySenderCache.computeIfAbsent(candidate.replyDialogId, k -> new HashMap<>());
                        if (dialogCache.containsKey(candidate.replyMsgId)) {
                            replyFrom = dialogCache.get(candidate.replyMsgId);
                        } else {
                            replyFrom = replySenderLookup.apply(candidate.replyDialogId, candidate.replyMsgId);
                            dialogCache.put(candidate.replyMsgId, replyFrom);
                        }
                    }
                    if (replyFrom != null && isPeerBlocked.test(replyFrom)) {
                        continue;
                    }
                }
            }
            if (isRegexFiltered.test(candidate.payload)) {
                continue;
            }
            return candidate.payload;
        }
        return null;
    }

    @Nullable
    private static TLRPC.Message queryReplyMessageFromStorage(
            MessagesStorage storage,
            long currentUserId,
            long dialogId,
            long msgId
    ) {
        TLRPC.Message message = null;
        SQLiteCursor cursor = null;
        NativeByteBuffer data = null;
        try {
            cursor = storage.getDatabase().queryFinalized(
                    String.format(Locale.US,
                            "SELECT data FROM messages_v2 WHERE uid = %d AND mid = %d LIMIT 1",
                            dialogId, msgId)
            );
            while (cursor.next()) {
                data = cursor.byteBufferValue(0);
                if (data != null) {
                    message = TLRPC.Message.TLdeserialize(data, data.readInt32(false), false);
                    if (message != null) {
                        message.readAttachPath(data, currentUserId);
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
}
