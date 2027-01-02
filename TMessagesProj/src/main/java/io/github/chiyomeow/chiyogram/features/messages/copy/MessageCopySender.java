package io.github.chiyomeow.chiyogram.features.messages.copy;

import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.AccountInstance;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.SendMessageChatArguments;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.VideoEditedInfo;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;
import org.telegram.tlgen.*;
import org.telegram.ui.ChatActivity;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import io.github.chiyomeow.chiyogram.features.messages.MessageMediaPathResolver;

/**
 * Executes single-message and multi-message copy-sends (albums, photos, videos, round videos,
 * voice notes, documents, stickers, dice, geo/venue, contacts, text/webpages) preserving exact
 * quote, topic, schedule, stars, quick-reply, suggestion, and caption-hiding semantics.
 */
public final class MessageCopySender {

    private MessageCopySender() {
    }

    public static boolean sendMessageAsCopy(
            int account,
            @Nullable MessageObject messageObject,
            @Nullable MessageObject.GroupedMessages messageGroup,
            @NonNull MessageCopyPolicy.CopySendOptions options,
            @Nullable Map<MessageObject, String> resolvedPaths
    ) {
        if (messageObject == null || messageObject.messageOwner == null) {
            return false;
        }
        if (messageGroup != null && !messageGroup.isDocuments
                && messageGroup.messages != null && messageGroup.messages.size() > 1) {
            return sendMessagesAsCopy(account, messageGroup.messages, options, resolvedPaths);
        }

        AccountInstance accountInstance = AccountInstance.getInstance(account);
        SendMessagesHelper sendHelper = SendMessagesHelper.getInstance(account);
        SendMessageChatArguments sendMessageChatArguments =
                createSendMessageChatArguments(options.quickReplyShortcut, options.quickReplyShortcutId);

        if ((messageObject.isSticker() || messageObject.isAnimatedSticker()) && messageObject.getDocument() != null) {
            sendHelper.sendSticker(
                    messageObject.getDocument(), null, options.targetDialogId, null, null,
                    options.replyTo, options.replyToTopMsg, null, options.quote, null,
                    options.notify, options.scheduleDate, 0, false, null,
                    sendMessageChatArguments, options.payStars, options.monoForumPeerId, options.suggestionParams
            );
            return true;
        }

        if (messageObject.isDice()) {
            String diceEmoji = messageObject.getDiceEmoji();
            if (!TextUtils.isEmpty(diceEmoji)) {
                SendMessagesHelper.SendMessageParams params = SendMessagesHelper.SendMessageParams.of(
                        diceEmoji, options.targetDialogId, options.replyTo, options.replyToTopMsg,
                        null, false, null, null, null,
                        options.notify, options.scheduleDate, 0, null, false);
                applyCommonParams(params, sendMessageChatArguments, options, false, false);
                sendHelper.sendMessage(params);
                return true;
            }
        }

        if (messageObject.messageOwner.media instanceof TLRPC.TL_messageMediaVenue
                || messageObject.messageOwner.media instanceof TLRPC.TL_messageMediaGeo) {
            SendMessagesHelper.SendMessageParams params = SendMessagesHelper.SendMessageParams.of(
                    messageObject.messageOwner.media, options.targetDialogId, options.replyTo, options.replyToTopMsg,
                    null, null, options.notify, options.scheduleDate, 0);
            applyCommonParams(params, sendMessageChatArguments, options, false, false);
            sendHelper.sendMessage(params);
            return true;
        }

        if (messageObject.messageOwner.media != null
                && !TextUtils.isEmpty(messageObject.messageOwner.media.phone_number)) {
            TLGen_User user = new TLRPC.TL_userContact_old2();
            user.phone = messageObject.messageOwner.media.phone_number;
            user.first_name = messageObject.messageOwner.media.first_name;
            user.last_name = messageObject.messageOwner.media.last_name;
            user.id = messageObject.messageOwner.media.user_id;
            SendMessagesHelper.SendMessageParams params = SendMessagesHelper.SendMessageParams.of(
                    user, options.targetDialogId, options.replyTo, options.replyToTopMsg,
                    null, null, options.notify, options.scheduleDate, 0);
            applyCommonParams(params, sendMessageChatArguments, options, false, false);
            sendHelper.sendMessage(params);
            return true;
        }

        CharSequence caption = options.hideCaption ? null : extractCopyText(messageObject, messageGroup);
        ArrayList<TLRPC.MessageEntity> entities = (!options.hideCaption
                && caption != null
                && messageObject.messageOwner.entities != null
                && !messageObject.messageOwner.entities.isEmpty()
                && TextUtils.equals(caption, messageObject.messageOwner.message))
                ? new ArrayList<>(messageObject.messageOwner.entities)
                : null;
        String path = (messageObject.messageOwner.media instanceof TLRPC.TL_messageMediaWebPage)
                ? null
                : resolveMediaPath(account, messageObject, resolvedPaths);

        if (!TextUtils.isEmpty(path)) {
            if (messageObject.isVoice()) {
                TLRPC.TL_document voiceDoc = buildLocalVoiceDocument(account, messageObject, path);
                SendMessagesHelper.SendMessageParams params = SendMessagesHelper.SendMessageParams.of(
                        voiceDoc, null, path, options.targetDialogId, options.replyTo, options.replyToTopMsg,
                        caption != null ? caption.toString() : null, entities, null, null,
                        options.notify, options.scheduleDate, 0, messageObject.messageOwner.ttl,
                        null, null, false);
                applyCommonParams(params, sendMessageChatArguments, options, true, false);
                sendHelper.sendMessage(params);
                return true;
            } else if (messageObject.isRoundVideo()) {
                VideoEditedInfo info = messageObject.videoEditedInfo != null
                        ? messageObject.videoEditedInfo
                        : new VideoEditedInfo();
                info.roundVideo = true;
                SendMessagesHelper.prepareSendingVideo(
                        accountInstance, path, info, null, null, options.targetDialogId,
                        options.replyTo, options.replyToTopMsg, null, options.quote, entities,
                        messageObject.messageOwner.ttl, null, options.notify, options.scheduleDate, 0,
                        false, messageObject.hasMediaSpoilers(), caption, sendMessageChatArguments, 0,
                        options.payStars, options.monoForumPeerId, options.suggestionParams,
                        messageObject.messageOwner.invert_media);
                return true;
            } else if (messageObject.isPhoto() || messageObject.isVideo()) {
                ArrayList<SendMessagesHelper.SendingMediaInfo> media = new ArrayList<>();
                media.add(createSendingMediaInfo(messageObject, path, caption, entities));
                SendMessagesHelper.prepareSendingMedia(
                        accountInstance, media, options.targetDialogId, options.replyTo, options.replyToTopMsg,
                        null, options.quote, false, false, null, options.notify, options.scheduleDate, 0,
                        options.mode, false, null, sendMessageChatArguments, 0,
                        messageObject.messageOwner.invert_media, options.payStars,
                        options.monoForumPeerId, options.suggestionParams);
                return true;
            } else if (messageObject.getDocument() != null) {
                ArrayList<String> paths = new ArrayList<>();
                paths.add(path);
                String mime = messageObject.getDocument().mime_type;
                SendMessagesHelper.prepareSendingDocuments(
                        accountInstance, paths, paths, null,
                        caption != null ? caption.toString() : null, entities, mime,
                        options.targetDialogId, options.replyTo, options.replyToTopMsg,
                        null, options.quote, null, options.notify, options.scheduleDate, 0, null,
                        sendMessageChatArguments, 0, messageObject.messageOwner.invert_media,
                        options.payStars, options.monoForumPeerId, options.suggestionParams);
                return true;
            }
        }

        CharSequence text = extractCopyText(messageObject, messageGroup);
        if (text != null && (messageObject.type == MessageObject.TYPE_TEXT || messageObject.isAnimatedEmoji())
                && !TextUtils.isEmpty(text)) {
            ArrayList<TLRPC.MessageEntity> textEntities = (messageObject.messageOwner.entities != null
                    && !messageObject.messageOwner.entities.isEmpty()
                    && TextUtils.equals(text, messageObject.messageOwner.message))
                    ? new ArrayList<>(messageObject.messageOwner.entities)
                    : null;
            TLGen_WebPage webPage = messageObject.messageOwner.media instanceof TLRPC.TL_messageMediaWebPage
                    ? messageObject.messageOwner.media.webpage
                    : null;
            SendMessagesHelper.SendMessageParams params = SendMessagesHelper.SendMessageParams.of(
                    text.toString(), options.targetDialogId, options.replyTo, options.replyToTopMsg,
                    webPage, webPage != null, textEntities, null, null,
                    options.notify, options.scheduleDate, 0, null, false);
            applyCommonParams(params, sendMessageChatArguments, options, true, messageObject.messageOwner.invert_media);
            sendHelper.sendMessage(params);
            return true;
        }
        return false;
    }

    public static boolean sendMessagesAsCopy(
            int account,
            @Nullable ArrayList<MessageObject> messages,
            @NonNull MessageCopyPolicy.CopySendOptions options,
            @Nullable Map<MessageObject, String> resolvedPaths
    ) {
        if (messages == null || messages.isEmpty()) {
            return false;
        }
        if (!MessageCopyPolicy.canSendMessagesAsCopy(messages)) {
            return false;
        }
        for (int i = 0; i < messages.size(); i++) {
            MessageObject messageObject = messages.get(i);
            if (MessageCopyPolicy.needsLocalFileForCopy(messageObject)
                    && TextUtils.isEmpty(resolveMediaPath(account, messageObject, resolvedPaths))) {
                return false;
            }
        }

        List<MessageCopyPolicy.BatchItem<MessageObject>> batchItems = new ArrayList<>(messages.size());
        for (MessageObject messageObject : messages) {
            boolean batchMedia = messageObject != null
                    && messageObject.messageOwner != null
                    && !(messageObject.messageOwner.media instanceof TLRPC.TL_messageMediaWebPage)
                    && !messageObject.isRoundVideo()
                    && (messageObject.isPhoto() || messageObject.isVideo());
            long groupId = batchMedia ? messageObject.getGroupIdForUse() : 0L;
            boolean invertMedia = messageObject != null && messageObject.messageOwner != null
                    && messageObject.messageOwner.invert_media;
            batchItems.add(new MessageCopyPolicy.BatchItem<>(messageObject, batchMedia, groupId, invertMedia));
        }

        List<MessageCopyPolicy.BatchSegment<MessageObject>> segments =
                MessageCopyPolicy.planBatchSegments(batchItems);
        boolean sentAny = false;
        for (MessageCopyPolicy.BatchSegment<MessageObject> segment : segments) {
            if (segment.isMediaBatch) {
                ArrayList<SendMessagesHelper.SendingMediaInfo> media = new ArrayList<>(segment.items.size());
                for (MessageObject messageObject : segment.items) {
                    String path = resolveMediaPath(account, messageObject, resolvedPaths);
                    CharSequence caption = options.hideCaption ? null : extractCopyText(messageObject, null);
                    ArrayList<TLRPC.MessageEntity> entities = (!options.hideCaption
                            && caption != null
                            && messageObject.messageOwner.entities != null
                            && !messageObject.messageOwner.entities.isEmpty()
                            && TextUtils.equals(caption, messageObject.messageOwner.message))
                            ? new ArrayList<>(messageObject.messageOwner.entities)
                            : null;
                    media.add(createSendingMediaInfo(messageObject, path, caption, entities));
                }
                flushSendingMedia(account, media, options, segment.invertMedia);
                sentAny = true;
            } else {
                for (MessageObject messageObject : segment.items) {
                    if (sendMessageAsCopy(account, messageObject, null, options, resolvedPaths)) {
                        sentAny = true;
                    }
                }
            }
        }
        return sentAny;
    }

    private static void applyCommonParams(
            SendMessagesHelper.SendMessageParams params,
            SendMessageChatArguments sendMessageChatArguments,
            MessageCopyPolicy.CopySendOptions options,
            boolean includeQuote,
            boolean invertMedia
    ) {
        params.sendMessageChatArguments = sendMessageChatArguments;
        params.payStars = options.payStars;
        params.monoForumPeer = options.monoForumPeerId;
        params.suggestionParams = options.suggestionParams;
        if (includeQuote) {
            params.replyQuote = options.quote;
        }
        if (invertMedia) {
            params.invert_media = true;
        }
    }

    @Nullable
    private static String resolveMediaPath(
            int account,
            @Nullable MessageObject messageObject,
            @Nullable Map<MessageObject, String> resolvedPaths
    ) {
        if (resolvedPaths != null && messageObject != null) {
            String p = resolvedPaths.get(messageObject);
            if (!TextUtils.isEmpty(p)) {
                File f = new File(p);
                if (f.isFile() && f.length() > 0) {
                    return p;
                }
            }
        }
        return MessageMediaPathResolver.resolvePath(messageObject, account);
    }

    @Nullable
    private static CharSequence extractCopyText(
            @Nullable MessageObject messageObject,
            @Nullable MessageObject.GroupedMessages messageGroup
    ) {
        if (messageObject == null || messageObject.messageOwner == null) {
            return null;
        }
        if (messageGroup == null && !TextUtils.isEmpty(messageObject.messageOwner.message)) {
            return messageObject.messageOwner.message;
        }
        CharSequence caption = ChatActivity.getMessageCaption(messageObject, messageGroup, null);
        if (caption == null && (messageObject.type == MessageObject.TYPE_TEXT || messageObject.isAnimatedEmoji())) {
            caption = ChatActivity.getMessageContent(messageObject, 0, false);
        }
        return caption;
    }

    @NonNull
    private static TLRPC.TL_document buildLocalVoiceDocument(
            int account,
            @NonNull MessageObject messageObject,
            @NonNull String path
    ) {
        TLRPC.TL_document voiceDoc = new TLRPC.TL_document();
        voiceDoc.file_reference = new byte[0];
        voiceDoc.dc_id = Integer.MIN_VALUE;
        voiceDoc.id = SharedConfig.getLastLocalId();
        voiceDoc.user_id = UserConfig.getInstance(account).getClientUserId();
        voiceDoc.mime_type = "audio/ogg";
        voiceDoc.date = ConnectionsManager.getInstance(account).getCurrentTime();
        File f = new File(path);
        voiceDoc.size = f.exists() ? f.length() : 0;
        SharedConfig.saveConfig();

        TLRPC.TL_documentAttributeAudio attr = new TLRPC.TL_documentAttributeAudio();
        attr.voice = true;
        TLRPC.Document origDoc = messageObject.getDocument();
        if (origDoc != null && origDoc.attributes != null) {
            for (int i = 0; i < origDoc.attributes.size(); i++) {
                TLRPC.DocumentAttribute a = origDoc.attributes.get(i);
                if (a instanceof TLRPC.TL_documentAttributeAudio origAttr) {
                    attr.duration = origAttr.duration;
                    attr.waveform = origAttr.waveform;
                    if (attr.waveform != null) {
                        attr.flags |= 4;
                    }
                    break;
                }
            }
        }
        if (attr.waveform == null) {
            attr.waveform = MediaController.getWaveform(path);
            if (attr.waveform != null) {
                attr.flags |= 4;
            }
        }
        voiceDoc.attributes.add(attr);
        return voiceDoc;
    }

    @NonNull
    private static SendMessagesHelper.SendingMediaInfo createSendingMediaInfo(
            @NonNull MessageObject messageObject,
            @Nullable String path,
            @Nullable CharSequence caption,
            @Nullable ArrayList<TLRPC.MessageEntity> entities
    ) {
        SendMessagesHelper.SendingMediaInfo info = new SendMessagesHelper.SendingMediaInfo();
        info.path = path;
        info.isVideo = messageObject.isVideo();
        info.caption = caption != null ? caption.toString() : null;
        info.entities = entities;
        info.ttl = messageObject.messageOwner.ttl;
        info.hasMediaSpoilers = messageObject.hasMediaSpoilers();
        return info;
    }

    private static void flushSendingMedia(
            int account,
            @Nullable ArrayList<SendMessagesHelper.SendingMediaInfo> media,
            @NonNull MessageCopyPolicy.CopySendOptions options,
            boolean invertMedia
    ) {
        if (media == null || media.isEmpty()) {
            return;
        }
        SendMessagesHelper.prepareSendingMedia(
                AccountInstance.getInstance(account),
                media,
                options.targetDialogId,
                options.replyTo,
                options.replyToTopMsg,
                null,
                options.quote,
                false,
                media.size() > 1,
                null,
                options.notify,
                options.scheduleDate,
                0,
                options.mode,
                false,
                null,
                createSendMessageChatArguments(options.quickReplyShortcut, options.quickReplyShortcutId),
                0,
                invertMedia,
                options.payStars,
                options.monoForumPeerId,
                options.suggestionParams
        );
    }

    @NonNull
    public static SendMessageChatArguments createSendMessageChatArguments(
            @Nullable String quickReplyShortcut,
            int quickReplyShortcutId
    ) {
        SendMessageChatArguments.Builder builder = new SendMessageChatArguments.Builder();
        builder.setQuickReplyShortcut(quickReplyShortcut, quickReplyShortcutId);
        return builder.build();
    }
}
