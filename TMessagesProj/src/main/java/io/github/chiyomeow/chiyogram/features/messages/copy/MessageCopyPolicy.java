package io.github.chiyomeow.chiyogram.features.messages.copy;

import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessageSuggestionParams;
import org.telegram.messenger.MessagesController;
import org.telegram.tgnet.TLRPC;
import org.telegram.tlgen.*;
import org.telegram.ui.ChatActivity;

import java.util.ArrayList;
import java.util.List;

import io.github.chiyomeow.chiyogram.features.messages.MessageMediaPathResolver;

/**
 * Pure copy-send eligibility rules, repeat-target resolution, album/media batch segmentation,
 * and immutable send parameter carrier extracted from legacy {@code MessageHelper}.
 */
public final class MessageCopyPolicy {

    /**
     * Immutable delivery options shared across single-message and batch copy-send operations.
     */
    public static final class CopySendOptions {
        public final long targetDialogId;
        @Nullable
        public final MessageObject replyTo;
        @Nullable
        public final MessageObject replyToTopMsg;
        @Nullable
        public final ChatActivity.ReplyQuote quote;
        public final boolean notify;
        public final int scheduleDate;
        public final int mode;
        @Nullable
        public final String quickReplyShortcut;
        public final int quickReplyShortcutId;
        public final long payStars;
        public final long monoForumPeerId;
        @Nullable
        public final MessageSuggestionParams suggestionParams;
        public final boolean hideCaption;

        public CopySendOptions(
                long targetDialogId,
                @Nullable MessageObject replyTo,
                @Nullable MessageObject replyToTopMsg,
                @Nullable ChatActivity.ReplyQuote quote,
                boolean notify,
                int scheduleDate,
                int mode,
                @Nullable String quickReplyShortcut,
                int quickReplyShortcutId,
                long payStars,
                long monoForumPeerId,
                @Nullable MessageSuggestionParams suggestionParams,
                boolean hideCaption
        ) {
            this.targetDialogId = targetDialogId;
            this.replyTo = replyTo;
            this.replyToTopMsg = replyToTopMsg;
            this.quote = quote;
            this.notify = notify;
            this.scheduleDate = scheduleDate;
            this.mode = mode;
            this.quickReplyShortcut = quickReplyShortcut;
            this.quickReplyShortcutId = quickReplyShortcutId;
            this.payStars = payStars;
            this.monoForumPeerId = monoForumPeerId;
            this.suggestionParams = suggestionParams;
            this.hideCaption = hideCaption;
        }
    }

    /**
     * Pure-Java batch input descriptor used by {@link #planBatchSegments(List)}.
     */
    public static final class BatchItem<T> {
        public final T payload;
        public final boolean batchablePhotoOrVideo;
        public final long groupId;
        public final boolean invertMedia;

        public BatchItem(T payload, boolean batchablePhotoOrVideo, long groupId, boolean invertMedia) {
            this.payload = payload;
            this.batchablePhotoOrVideo = batchablePhotoOrVideo;
            this.groupId = groupId;
            this.invertMedia = invertMedia;
        }
    }

    /**
     * Output segment emitted by {@link #planBatchSegments(List)}: either a media album/batch
     * flushed together via {@code prepareSendingMedia} or a single standalone message sent in order.
     */
    public static final class BatchSegment<T> {
        public final boolean isMediaBatch;
        public final boolean invertMedia;
        public final List<T> items;

        public BatchSegment(boolean isMediaBatch, boolean invertMedia, @NonNull List<T> items) {
            this.isMediaBatch = isMediaBatch;
            this.invertMedia = invertMedia;
            this.items = new ArrayList<>(items);
        }
    }

    private MessageCopyPolicy() {
    }

    /**
     * Splits a message list into ordered delivery segments preserving exact album grouping,
     * non-album boundaries ({@code groupId == 0}), {@code invertMedia} transitions, and
     * interleaved text/media ordering.
     */
    @NonNull
    public static <T> List<BatchSegment<T>> planBatchSegments(@Nullable List<BatchItem<T>> items) {
        List<BatchSegment<T>> segments = new ArrayList<>();
        if (items == null || items.isEmpty()) {
            return segments;
        }
        long currentGroupId = 0L;
        boolean currentInvertMedia = false;
        List<T> pendingMedia = null;

        for (BatchItem<T> item : items) {
            if (item == null) {
                continue;
            }
            if (item.batchablePhotoOrVideo) {
                if (pendingMedia != null && (item.groupId == 0L
                        || item.groupId != currentGroupId
                        || item.invertMedia != currentInvertMedia)) {
                    segments.add(new BatchSegment<>(true, currentInvertMedia, pendingMedia));
                    pendingMedia = null;
                }
                if (pendingMedia == null) {
                    pendingMedia = new ArrayList<>();
                    currentGroupId = item.groupId;
                    currentInvertMedia = item.invertMedia;
                }
                pendingMedia.add(item.payload);
            } else {
                if (pendingMedia != null) {
                    segments.add(new BatchSegment<>(true, currentInvertMedia, pendingMedia));
                    pendingMedia = null;
                    currentGroupId = 0L;
                }
                List<T> single = new ArrayList<>(1);
                single.add(item.payload);
                segments.add(new BatchSegment<>(false, item.invertMedia, single));
            }
        }
        if (pendingMedia != null) {
            segments.add(new BatchSegment<>(true, currentInvertMedia, pendingMedia));
        }
        return segments;
    }

    public static boolean canSendMessageAsCopy(
            @Nullable MessageObject messageObject,
            @Nullable MessageObject.GroupedMessages messageGroup
    ) {
        if (messageObject == null || messageObject.messageOwner == null) {
            return false;
        }
        if (messageGroup != null && !messageGroup.isDocuments) {
            for (int i = 0; i < messageGroup.messages.size(); i++) {
                if (!canSendSingleMessageAsCopy(messageGroup.messages.get(i))) {
                    return false;
                }
            }
            return true;
        }
        return canSendSingleMessageAsCopy(messageObject);
    }

    public static boolean canSendMessagesAsCopy(@Nullable List<MessageObject> messages) {
        if (messages == null || messages.isEmpty()) {
            return false;
        }
        for (int i = 0; i < messages.size(); i++) {
            if (!canSendSingleMessageAsCopy(messages.get(i))) {
                return false;
            }
        }
        return true;
    }

    public static boolean canSendSingleMessageAsCopy(@Nullable MessageObject messageObject) {
        if (messageObject == null || messageObject.messageOwner == null) {
            return false;
        }
        boolean unsupported = messageObject.isPoll()
                || messageObject.isTodo()
                || messageObject.isLiveLocation()
                || messageObject.isGame()
                || messageObject.isInvoice()
                || messageObject.isStoryMedia();
        boolean isGeoOrVenue = messageObject.messageOwner.media instanceof TLRPC.TL_messageMediaGeo
                || messageObject.messageOwner.media instanceof TLRPC.TL_messageMediaVenue;
        boolean hasPhoneNumber = messageObject.messageOwner.media != null
                && !TextUtils.isEmpty(messageObject.messageOwner.media.phone_number);
        boolean copyableKind = messageObject.type == MessageObject.TYPE_TEXT
                || messageObject.isAnimatedEmoji()
                || messageObject.isDice()
                || messageObject.isSticker()
                || messageObject.isAnimatedSticker()
                || messageObject.isPhoto()
                || messageObject.isVideo()
                || messageObject.isRoundVideo()
                || messageObject.isVoice()
                || messageObject.getDocument() != null
                || ChatActivity.getMessageCaption(messageObject, null, null) != null;
        return isCopyableSingleMessage(unsupported, isGeoOrVenue, hasPhoneNumber, copyableKind);
    }

    public static boolean isCopyableSingleMessage(
            boolean unsupportedType,
            boolean isGeoOrVenue,
            boolean hasPhoneNumber,
            boolean copyableKind
    ) {
        if (unsupportedType) {
            return false;
        }
        return isGeoOrVenue || hasPhoneNumber || copyableKind;
    }

    public static boolean needsLocalFileForCopy(@Nullable MessageObject messageObject) {
        if (messageObject == null || messageObject.messageOwner == null) {
            return false;
        }
        if (messageObject.isSticker()
                || messageObject.isAnimatedSticker()
                || messageObject.isAnimatedEmoji()
                || messageObject.isDice()) {
            return false;
        }
        if (messageObject.messageOwner.media instanceof TLRPC.TL_messageMediaWebPage
                || messageObject.messageOwner.media instanceof TLRPC.TL_messageMediaGeo
                || messageObject.messageOwner.media instanceof TLRPC.TL_messageMediaVenue) {
            return false;
        }
        if (messageObject.messageOwner.media != null
                && !TextUtils.isEmpty(messageObject.messageOwner.media.phone_number)) {
            return false;
        }
        return messageObject.isPhoto()
                || messageObject.isVideo()
                || messageObject.isRoundVideo()
                || messageObject.isVoice()
                || messageObject.getDocument() != null;
    }

    @NonNull
    public static ArrayList<MessageObject> findMissingMediaForCopy(
            int account,
            @Nullable List<MessageObject> messages
    ) {
        ArrayList<MessageObject> missing = new ArrayList<>();
        if (messages == null) {
            return missing;
        }
        for (int i = 0; i < messages.size(); i++) {
            MessageObject msg = messages.get(i);
            if (needsLocalFileForCopy(msg) && TextUtils.isEmpty(MessageMediaPathResolver.resolvePath(msg, account))) {
                missing.add(msg);
            }
        }
        return missing;
    }

    public static boolean shouldRepeatMessagesAsCopy(
            int account,
            @Nullable List<MessageObject> messages,
            @Nullable TLGen_Chat currentChat
    ) {
        if (MessagesController.getInstance(account).isChatNoForwards(currentChat)) {
            return true;
        }
        if (messages == null) {
            return false;
        }
        for (int i = 0; i < messages.size(); i++) {
            MessageObject message = messages.get(i);
            if (message != null && ((message.messageOwner != null && message.messageOwner.noforwards)
                    || message.isAyuDeleted())) {
                return true;
            }
        }
        return false;
    }

    @Nullable
    public static MessageObject getMessageForRepeat(
            @Nullable MessageObject selectedObject,
            @Nullable MessageObject.GroupedMessages selectedObjectGroup
    ) {
        if (selectedObjectGroup != null && !selectedObjectGroup.isDocuments) {
            return getTargetMessageObjectFromGroup(selectedObjectGroup);
        }
        if (selectedObject != null && selectedObject.messageOwner != null
                && (!TextUtils.isEmpty(selectedObject.messageOwner.message) || selectedObject.isAnyKindOfSticker())) {
            return selectedObject;
        }
        return null;
    }

    @Nullable
    private static MessageObject getTargetMessageObjectFromGroup(
            @NonNull MessageObject.GroupedMessages selectedObjectGroup
    ) {
        MessageObject messageObject = null;
        for (MessageObject object : selectedObjectGroup.messages) {
            if (!TextUtils.isEmpty(object.messageOwner.message)) {
                if (messageObject != null) {
                    return null;
                } else {
                    messageObject = object;
                }
            }
        }
        return messageObject;
    }
}
