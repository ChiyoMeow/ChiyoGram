package tw.nekomimi.nekogram.helpers;

import static org.telegram.messenger.LocaleController.getString;
import static org.telegram.messenger.TranslateController.UNKNOWN_LANGUAGE;

import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.util.Base64;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.DatePicker;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.FileProvider;

import io.github.chiyomeow.chiyogram.features.history.HistoryMessageMapper;
import io.github.chiyomeow.chiyogram.features.history.LocalFileLocation;
import io.github.chiyomeow.chiyogram.features.privacy.ghostmode.GhostState;

import org.telegram.SQLite.SQLiteCursor;
import org.telegram.SQLite.SQLiteException;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.BaseController;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.ImageLocation;
import org.telegram.messenger.LanguageDetector;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.MediaDataController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessageSuggestionParams;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.SendMessageChatArguments;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.messenger.SharedConfig;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.VideoEditedInfo;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.NativeByteBuffer;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.CheckBoxCell;
import org.telegram.ui.ChatActivity;
import org.telegram.ui.Components.AlertsCreator;
import org.telegram.ui.Components.AnimatedFileDrawable;
import org.telegram.ui.Components.AvatarDrawable;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.Bulletin;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.ColoredImageSpan;
import org.telegram.ui.Components.Forum.ForumUtilities;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.LaunchActivity;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.github.chiyomeow.chiyogram.features.filters.FilterEngine;
import io.github.chiyomeow.chiyogram.features.messages.MessageClipboardHelper;
import io.github.chiyomeow.chiyogram.features.messages.MessageMediaPathResolver;
import tw.nekomimi.nekogram.NekoConfig;
import xyz.nextalone.nagram.NaConfig;

public class MessageHelper extends BaseController {

    private static final MessageHelper[] Instance = new MessageHelper[UserConfig.MAX_ACCOUNT_COUNT];
    private static final CharsetDecoder utf8Decoder = StandardCharsets.UTF_8.newDecoder();

    public MessageHelper(int num) {
        super(num);
    }

    public static MessageHelper getInstance(int num) {
        MessageHelper localInstance = Instance[num];
        if (localInstance == null) {
            synchronized (MessageHelper.class) {
                localInstance = Instance[num];
                if (localInstance == null) {
                    Instance[num] = localInstance = new MessageHelper(num);
                }
            }
        }
        return localInstance;
    }

    private static String getPathToMessage(MessageObject messageObject, int accountId) {
        return MessageMediaPathResolver.resolvePath(messageObject, accountId);
    }

    private static String findBestCachedPhotoFallback(MessageObject messageObject, int accountId) {
        return MessageMediaPathResolver.findBestCachedPhotoFallback(messageObject, accountId);
    }

    public MessageObject getMessageForRepeat(MessageObject selectedObject, MessageObject.GroupedMessages selectedObjectGroup) {
        MessageObject messageObject = null;
        if (selectedObjectGroup != null && !selectedObjectGroup.isDocuments) {
            messageObject = getTargetMessageObjectFromGroup(selectedObjectGroup);
        } else if (!TextUtils.isEmpty(selectedObject.messageOwner.message) || selectedObject.isAnyKindOfSticker()) {
            messageObject = selectedObject;
        }
        return messageObject;
    }

    private MessageObject getTargetMessageObjectFromGroup(MessageObject.GroupedMessages selectedObjectGroup) {
        MessageObject messageObject = null;
        for (MessageObject object : selectedObjectGroup.messages) {
            if (!TextUtils.isEmpty(object.messageOwner.message)) {
                if (messageObject != null) {
                    messageObject = null;
                    break;
                } else {
                    messageObject = object;
                }
            }
        }
        return messageObject;
    }

    public boolean sendMessageAsCopy(MessageObject messageObject, MessageObject.GroupedMessages messageGroup, long targetDialogId, MessageObject replyTo, MessageObject replyToTopMsg, ChatActivity.ReplyQuote quote, boolean notify, int scheduleDate, int mode, String quickReplyShortcut, int quickReplyShortcutId, long payStars, long monoForumPeerId, MessageSuggestionParams suggestionParams) {
        return sendMessageAsCopy(messageObject, messageGroup, targetDialogId, replyTo, replyToTopMsg, quote, notify, scheduleDate, mode, quickReplyShortcut, quickReplyShortcutId, payStars, monoForumPeerId, suggestionParams, false, null);
    }

    public boolean sendMessageAsCopy(MessageObject messageObject, MessageObject.GroupedMessages messageGroup, long targetDialogId, MessageObject replyTo, MessageObject replyToTopMsg, ChatActivity.ReplyQuote quote, boolean notify, int scheduleDate, int mode, String quickReplyShortcut, int quickReplyShortcutId, long payStars, long monoForumPeerId, MessageSuggestionParams suggestionParams, boolean hideCaption) {
        return sendMessageAsCopy(messageObject, messageGroup, targetDialogId, replyTo, replyToTopMsg, quote, notify, scheduleDate, mode, quickReplyShortcut, quickReplyShortcutId, payStars, monoForumPeerId, suggestionParams, hideCaption, null);
    }

    public boolean sendMessageAsCopy(MessageObject messageObject, MessageObject.GroupedMessages messageGroup, long targetDialogId, MessageObject replyTo, MessageObject replyToTopMsg, ChatActivity.ReplyQuote quote, boolean notify, int scheduleDate, int mode, String quickReplyShortcut, int quickReplyShortcutId, long payStars, long monoForumPeerId, MessageSuggestionParams suggestionParams, boolean hideCaption, Map<MessageObject, String> resolvedPaths) {
        if (messageObject == null || messageObject.messageOwner == null) {
            return false;
        }
        if (messageGroup != null && !messageGroup.isDocuments && messageGroup.messages != null && messageGroup.messages.size() > 1) {
            return sendMessagesAsCopy(messageGroup.messages, targetDialogId, replyTo, replyToTopMsg, quote, notify, scheduleDate, mode, quickReplyShortcut, quickReplyShortcutId, payStars, monoForumPeerId, suggestionParams, hideCaption, resolvedPaths);
        }
        SendMessageChatArguments sendMessageChatArguments = createSendMessageChatArguments(quickReplyShortcut, quickReplyShortcutId);
        if ((messageObject.isSticker() || messageObject.isAnimatedSticker()) && messageObject.getDocument() != null) {
            SendMessagesHelper.getInstance(currentAccount).sendSticker(messageObject.getDocument(), null, targetDialogId, null, null, replyTo, replyToTopMsg, null, quote, null, notify, scheduleDate, 0, false, null, sendMessageChatArguments, payStars, monoForumPeerId, suggestionParams);
            return true;
        }
        if (messageObject.isDice()) {
            String diceEmoji = messageObject.getDiceEmoji();
            if (!TextUtils.isEmpty(diceEmoji)) {
                SendMessagesHelper.SendMessageParams params = SendMessagesHelper.SendMessageParams.of(diceEmoji, targetDialogId, replyTo, replyToTopMsg, null, false, null, null, null, notify, scheduleDate, 0, null, false);
                params.sendMessageChatArguments = sendMessageChatArguments;
                params.payStars = payStars;
                params.monoForumPeer = monoForumPeerId;
                params.suggestionParams = suggestionParams;
                SendMessagesHelper.getInstance(currentAccount).sendMessage(params);
                return true;
            }
        }
        if (messageObject.messageOwner.media instanceof TLRPC.TL_messageMediaVenue || messageObject.messageOwner.media instanceof TLRPC.TL_messageMediaGeo) {
            SendMessagesHelper.SendMessageParams params = SendMessagesHelper.SendMessageParams.of(messageObject.messageOwner.media, targetDialogId, replyTo, replyToTopMsg, null, null, notify, scheduleDate, 0);
            params.sendMessageChatArguments = sendMessageChatArguments;
            params.payStars = payStars;
            params.monoForumPeer = monoForumPeerId;
            params.suggestionParams = suggestionParams;
            SendMessagesHelper.getInstance(currentAccount).sendMessage(params);
            return true;
        }
        if (messageObject.messageOwner.media != null && !TextUtils.isEmpty(messageObject.messageOwner.media.phone_number)) {
            TLRPC.User user = new TLRPC.TL_userContact_old2();
            user.phone = messageObject.messageOwner.media.phone_number;
            user.first_name = messageObject.messageOwner.media.first_name;
            user.last_name = messageObject.messageOwner.media.last_name;
            user.id = messageObject.messageOwner.media.user_id;
            SendMessagesHelper.SendMessageParams params = SendMessagesHelper.SendMessageParams.of(user, targetDialogId, replyTo, replyToTopMsg, null, null, notify, scheduleDate, 0);
            params.sendMessageChatArguments = sendMessageChatArguments;
            params.payStars = payStars;
            params.monoForumPeer = monoForumPeerId;
            params.suggestionParams = suggestionParams;
            SendMessagesHelper.getInstance(currentAccount).sendMessage(params);
            return true;
        }
        CharSequence caption = hideCaption ? null : extractCopyText(messageObject, messageGroup);
        ArrayList<TLRPC.MessageEntity> entities = (!hideCaption && caption != null && messageObject.messageOwner.entities != null && !messageObject.messageOwner.entities.isEmpty() && TextUtils.equals(caption, messageObject.messageOwner.message))
                ? new ArrayList<>(messageObject.messageOwner.entities) : null;
        String path = (messageObject.messageOwner.media instanceof TLRPC.TL_messageMediaWebPage)
                ? null
                : resolveMediaPath(messageObject, resolvedPaths);
        if (!TextUtils.isEmpty(path)) {
            if (messageObject.isVoice()) {
                TLRPC.TL_document voiceDoc = buildLocalVoiceDocument(messageObject, path);
                SendMessagesHelper.SendMessageParams params = SendMessagesHelper.SendMessageParams.of(voiceDoc, null, path, targetDialogId, replyTo, replyToTopMsg, caption != null ? caption.toString() : null, entities, null, null, notify, scheduleDate, 0, messageObject.messageOwner.ttl, null, null, false);
                params.sendMessageChatArguments = sendMessageChatArguments;
                params.payStars = payStars;
                params.monoForumPeer = monoForumPeerId;
                params.suggestionParams = suggestionParams;
                params.replyQuote = quote;
                SendMessagesHelper.getInstance(currentAccount).sendMessage(params);
                return true;
            } else if (messageObject.isRoundVideo()) {
                VideoEditedInfo info = messageObject.videoEditedInfo != null ? messageObject.videoEditedInfo : new VideoEditedInfo();
                info.roundVideo = true;
                SendMessagesHelper.prepareSendingVideo(getAccountInstance(), path, info, null, null, targetDialogId, replyTo, replyToTopMsg, null, quote, entities, messageObject.messageOwner.ttl, null, notify, scheduleDate, 0, false, messageObject.hasMediaSpoilers(), caption, sendMessageChatArguments, 0, payStars, monoForumPeerId, suggestionParams, messageObject.messageOwner.invert_media);
                return true;
            } else if (messageObject.isPhoto() || messageObject.isVideo()) {
                ArrayList<SendMessagesHelper.SendingMediaInfo> media = new ArrayList<>();
                media.add(createSendingMediaInfo(messageObject, path, caption, entities));
                SendMessagesHelper.prepareSendingMedia(getAccountInstance(), media, targetDialogId, replyTo, replyToTopMsg, null, quote, false, false, null, notify, scheduleDate, 0, mode, false, null, sendMessageChatArguments, 0, messageObject.messageOwner.invert_media, payStars, monoForumPeerId, suggestionParams);
                return true;
            } else if (messageObject.getDocument() != null) {
                ArrayList<String> paths = new ArrayList<>();
                paths.add(path);
                String mime = messageObject.getDocument().mime_type;
                SendMessagesHelper.prepareSendingDocuments(getAccountInstance(), paths, paths, null, caption != null ? caption.toString() : null, entities, mime, targetDialogId, replyTo, replyToTopMsg, null, quote, null, notify, scheduleDate, 0, null, sendMessageChatArguments, 0, messageObject.messageOwner.invert_media, payStars, monoForumPeerId, suggestionParams);
                return true;
            }
        }
        CharSequence text = extractCopyText(messageObject, messageGroup);
        if (text != null && (messageObject.type == MessageObject.TYPE_TEXT || messageObject.isAnimatedEmoji()) && !TextUtils.isEmpty(text)) {
            ArrayList<TLRPC.MessageEntity> textEntities = (messageObject.messageOwner.entities != null && !messageObject.messageOwner.entities.isEmpty() && TextUtils.equals(text, messageObject.messageOwner.message))
                    ? new ArrayList<>(messageObject.messageOwner.entities) : null;
            TLRPC.WebPage webPage = messageObject.messageOwner.media instanceof TLRPC.TL_messageMediaWebPage ? messageObject.messageOwner.media.webpage : null;
            SendMessagesHelper.SendMessageParams params = SendMessagesHelper.SendMessageParams.of(text.toString(), targetDialogId, replyTo, replyToTopMsg, webPage, webPage != null, textEntities, null, null, notify, scheduleDate, 0, null, false);
            params.sendMessageChatArguments = sendMessageChatArguments;
            params.payStars = payStars;
            params.monoForumPeer = monoForumPeerId;
            params.suggestionParams = suggestionParams;
            params.replyQuote = quote;
            params.invert_media = messageObject.messageOwner.invert_media;
            SendMessagesHelper.getInstance(currentAccount).sendMessage(params);
            return true;
        }
        return false;
    }

    public boolean sendMessagesAsCopy(ArrayList<MessageObject> messages, long targetDialogId, MessageObject replyTo, MessageObject replyToTopMsg, ChatActivity.ReplyQuote quote, boolean notify, int scheduleDate, int mode, String quickReplyShortcut, int quickReplyShortcutId, long payStars, long monoForumPeerId, MessageSuggestionParams suggestionParams) {
        return sendMessagesAsCopy(messages, targetDialogId, replyTo, replyToTopMsg, quote, notify, scheduleDate, mode, quickReplyShortcut, quickReplyShortcutId, payStars, monoForumPeerId, suggestionParams, false, null);
    }

    public boolean sendMessagesAsCopy(ArrayList<MessageObject> messages, long targetDialogId, MessageObject replyTo, MessageObject replyToTopMsg, ChatActivity.ReplyQuote quote, boolean notify, int scheduleDate, int mode, String quickReplyShortcut, int quickReplyShortcutId, long payStars, long monoForumPeerId, MessageSuggestionParams suggestionParams, boolean hideCaption) {
        return sendMessagesAsCopy(messages, targetDialogId, replyTo, replyToTopMsg, quote, notify, scheduleDate, mode, quickReplyShortcut, quickReplyShortcutId, payStars, monoForumPeerId, suggestionParams, hideCaption, null);
    }

    public boolean sendMessagesAsCopy(ArrayList<MessageObject> messages, long targetDialogId, MessageObject replyTo, MessageObject replyToTopMsg, ChatActivity.ReplyQuote quote, boolean notify, int scheduleDate, int mode, String quickReplyShortcut, int quickReplyShortcutId, long payStars, long monoForumPeerId, MessageSuggestionParams suggestionParams, boolean hideCaption, Map<MessageObject, String> resolvedPaths) {
        if (messages == null || messages.isEmpty()) {
            return false;
        }
        if (!canSendMessagesAsCopy(messages)) {
            return false;
        }
        for (int i = 0; i < messages.size(); i++) {
            MessageObject messageObject = messages.get(i);
            if (needsLocalFileForCopy(messageObject) && TextUtils.isEmpty(resolveMediaPath(messageObject, resolvedPaths))) {
                return false;
            }
        }
        boolean sentAny = false;
        long currentGroupId = 0;
        boolean currentInvertMedia = false;
        ArrayList<SendMessagesHelper.SendingMediaInfo> media = null;

        for (int i = 0; i < messages.size(); i++) {
            MessageObject messageObject = messages.get(i);
            boolean batchMedia = messageObject != null && messageObject.messageOwner != null && !(messageObject.messageOwner.media instanceof TLRPC.TL_messageMediaWebPage) && !messageObject.isRoundVideo() && (messageObject.isPhoto() || messageObject.isVideo());
            if (batchMedia) {
                String path = resolveMediaPath(messageObject, resolvedPaths);
                long groupId = messageObject.getGroupIdForUse();
                boolean invertMedia = messageObject.messageOwner.invert_media;
                if (media != null && (groupId == 0 || groupId != currentGroupId || invertMedia != currentInvertMedia)) {
                    flushSendingMedia(media, targetDialogId, replyTo, replyToTopMsg, quote, notify, scheduleDate, mode, quickReplyShortcut, quickReplyShortcutId, currentInvertMedia, payStars, monoForumPeerId, suggestionParams);
                    sentAny = true;
                    media = null;
                }
                if (media == null) {
                    media = new ArrayList<>();
                    currentGroupId = groupId;
                    currentInvertMedia = invertMedia;
                }
                CharSequence caption = hideCaption ? null : extractCopyText(messageObject, null);
                ArrayList<TLRPC.MessageEntity> entities = (!hideCaption && caption != null && messageObject.messageOwner.entities != null && !messageObject.messageOwner.entities.isEmpty() && TextUtils.equals(caption, messageObject.messageOwner.message))
                        ? new ArrayList<>(messageObject.messageOwner.entities) : null;
                media.add(createSendingMediaInfo(messageObject, path, caption, entities));
            } else {
                if (media != null) {
                    flushSendingMedia(media, targetDialogId, replyTo, replyToTopMsg, quote, notify, scheduleDate, mode, quickReplyShortcut, quickReplyShortcutId, currentInvertMedia, payStars, monoForumPeerId, suggestionParams);
                    sentAny = true;
                    media = null;
                    currentGroupId = 0;
                }
                if (sendMessageAsCopy(messageObject, null, targetDialogId, replyTo, replyToTopMsg, quote, notify, scheduleDate, mode, quickReplyShortcut, quickReplyShortcutId, payStars, monoForumPeerId, suggestionParams, hideCaption, resolvedPaths)) {
                    sentAny = true;
                }
            }
        }
        if (media != null) {
            flushSendingMedia(media, targetDialogId, replyTo, replyToTopMsg, quote, notify, scheduleDate, mode, quickReplyShortcut, quickReplyShortcutId, currentInvertMedia, payStars, monoForumPeerId, suggestionParams);
            sentAny = true;
        }
        return sentAny;
    }

    public interface MediaCacheCallback {
        void onReady(Map<MessageObject, String> resolvedPaths);
        void onFailed();
        void onCancelled();
    }

    public boolean needsLocalFileForCopy(MessageObject messageObject) {
        if (messageObject == null || messageObject.messageOwner == null) {
            return false;
        }
        if (messageObject.isSticker() || messageObject.isAnimatedSticker() || messageObject.isAnimatedEmoji() || messageObject.isDice()) {
            return false;
        }
        if (messageObject.messageOwner.media instanceof TLRPC.TL_messageMediaWebPage || messageObject.messageOwner.media instanceof TLRPC.TL_messageMediaGeo || messageObject.messageOwner.media instanceof TLRPC.TL_messageMediaVenue) {
            return false;
        }
        if (messageObject.messageOwner.media != null && !TextUtils.isEmpty(messageObject.messageOwner.media.phone_number)) {
            return false;
        }
        return messageObject.isPhoto() || messageObject.isVideo() || messageObject.isRoundVideo() || messageObject.isVoice() || messageObject.getDocument() != null;
    }

    public ArrayList<MessageObject> findMissingMediaForCopy(ArrayList<MessageObject> messages) {
        ArrayList<MessageObject> missing = new ArrayList<>();
        if (messages == null) {
            return missing;
        }
        for (int i = 0; i < messages.size(); i++) {
            MessageObject msg = messages.get(i);
            if (needsLocalFileForCopy(msg) && TextUtils.isEmpty(getPathToMessage(msg, currentAccount))) {
                missing.add(msg);
            }
        }
        return missing;
    }

    private String resolveMediaPath(MessageObject messageObject, Map<MessageObject, String> resolvedPaths) {
        if (resolvedPaths != null && messageObject != null) {
            String p = resolvedPaths.get(messageObject);
            if (!TextUtils.isEmpty(p)) {
                File f = new File(p);
                if (f.isFile() && f.length() > 0) {
                    return p;
                }
            }
        }
        return getPathToMessage(messageObject, currentAccount);
    }

    public void ensureMediaCachedAndRun(ArrayList<MessageObject> messages, MediaCacheCallback callback) {
        ArrayList<MessageObject> missing = findMissingMediaForCopy(messages);
        if (missing.isEmpty()) {
            callback.onReady(null);
            return;
        }
        AndroidUtilities.runOnUIThread(() -> startMediaCachingDialog(missing, callback));
    }

    private void startMediaCachingDialog(ArrayList<MessageObject> missing, MediaCacheCallback callback) {
        final Map<MessageObject, String> resolvedPaths = new IdentityHashMap<>();
        final HashMap<String, ArrayList<MessageObject>> pendingByFileName = new HashMap<>();
        final HashMap<String, Float> progressByFileName = new HashMap<>();
        final ArrayList<Runnable> startLoads = new ArrayList<>();
        final FileLoader fileLoader = FileLoader.getInstance(currentAccount);

        for (int i = 0; i < missing.size(); i++) {
            final MessageObject msg = missing.get(i);
            String existing = getPathToMessage(msg, currentAccount);
            if (!TextUtils.isEmpty(existing)) {
                resolvedPaths.put(msg, existing);
                continue;
            }
            TLRPC.MessageMedia media = MessageObject.getMedia(msg.messageOwner);
            if (msg.isPhoto() && media instanceof TLRPC.TL_messageMediaPhoto && media.photo != null && media.photo.sizes != null && !media.photo.sizes.isEmpty()) {
                TLRPC.PhotoSize sizeFull = FileLoader.getClosestPhotoSizeWithSize(media.photo.sizes, AndroidUtilities.getPhotoSize(true), false, null, true);
                final ImageLocation imageLocation = ImageLocation.getForPhoto(sizeFull, media.photo);
                if (imageLocation != null && !TextUtils.isEmpty(imageLocation.path)) {
                    File directFile = new File(imageLocation.path);
                    if (directFile.isFile() && directFile.length() > 0) {
                        resolvedPaths.put(msg, directFile.getAbsolutePath());
                        continue;
                    }
                }
                String fileName = (imageLocation != null && imageLocation.location != null)
                        ? FileLoader.getAttachFileName(imageLocation.location, null)
                        : null;
                if (TextUtils.isEmpty(fileName) || fileName.contains("" + Integer.MIN_VALUE) || fileName.startsWith("0_0")) {
                    String fallback = findBestCachedPhotoFallback(msg, currentAccount);
                    if (!TextUtils.isEmpty(fallback)) {
                        resolvedPaths.put(msg, fallback);
                        continue;
                    }
                    callback.onFailed();
                    return;
                }
                final int cacheType = media.ttl_seconds != 0 ? 1 : 0;
                ArrayList<MessageObject> bucket = pendingByFileName.get(fileName);
                if (bucket == null) {
                    bucket = new ArrayList<>();
                    pendingByFileName.put(fileName, bucket);
                    progressByFileName.put(fileName, 0f);
                    startLoads.add(() -> fileLoader.loadFile(imageLocation, msg, null, FileLoader.PRIORITY_HIGH, cacheType));
                }
                bucket.add(msg);
            } else if (msg.getDocument() != null) {
                final TLRPC.Document doc = msg.getDocument();
                if (!TextUtils.isEmpty(doc.localPath)) {
                    File directFile = new File(doc.localPath);
                    if (directFile.isFile() && directFile.length() > 0) {
                        resolvedPaths.put(msg, directFile.getAbsolutePath());
                        continue;
                    }
                }
                String fileName = FileLoader.getAttachFileName(doc);
                if (TextUtils.isEmpty(fileName) || fileName.contains("" + Integer.MIN_VALUE) || fileName.startsWith("0_0")) {
                    callback.onFailed();
                    return;
                }
                final int cacheType = (media != null && media.ttl_seconds != 0) ? 1 : 0;
                ArrayList<MessageObject> bucket = pendingByFileName.get(fileName);
                if (bucket == null) {
                    bucket = new ArrayList<>();
                    pendingByFileName.put(fileName, bucket);
                    progressByFileName.put(fileName, 0f);
                    startLoads.add(() -> fileLoader.loadFile(doc, msg, FileLoader.PRIORITY_HIGH, cacheType));
                }
                bucket.add(msg);
            } else {
                callback.onFailed();
                return;
            }
        }

        if (pendingByFileName.isEmpty()) {
            callback.onReady(resolvedPaths);
            return;
        }

        final int totalFiles = pendingByFileName.size();
        final BaseFragment lastFragment = LaunchActivity.getSafeLastFragment();
        final Context context = lastFragment != null && lastFragment.getParentActivity() != null
                ? lastFragment.getParentActivity()
                : LaunchActivity.instance;
        final Theme.ResourcesProvider resourcesProvider = lastFragment != null ? lastFragment.getResourceProvider() : null;

        final AlertDialog progressDialog;
        if (context != null && AndroidUtilities.isContextSafe(context)) {
            progressDialog = new AlertDialog(context, AlertDialog.ALERT_TYPE_LOADING, resourcesProvider);
            progressDialog.setMessage(totalFiles > 1
                    ? getString(R.string.CachingMedia) + " (0/" + totalFiles + ")"
                    : getString(R.string.CachingMedia));
            progressDialog.setCancelable(true);
            progressDialog.setCanceledOnTouchOutside(false);
        } else {
            progressDialog = null;
        }

        final boolean[] finished = new boolean[]{false};
        final int[] completedFiles = new int[]{0};
        final NotificationCenter.NotificationCenterDelegate[] delegateHolder = new NotificationCenter.NotificationCenterDelegate[1];

        final Runnable cleanup = () -> {
            if (delegateHolder[0] != null) {
                NotificationCenter.getInstance(currentAccount).removeObserver(delegateHolder[0], NotificationCenter.fileLoaded);
                NotificationCenter.getInstance(currentAccount).removeObserver(delegateHolder[0], NotificationCenter.fileLoadProgressChanged);
                NotificationCenter.getInstance(currentAccount).removeObserver(delegateHolder[0], NotificationCenter.fileLoadFailed);
                delegateHolder[0] = null;
            }
            if (progressDialog != null) {
                try {
                    progressDialog.dismiss();
                } catch (Exception ignore) {}
            }
        };

        final Runnable updateDialogProgress = () -> {
            if (progressDialog == null) {
                return;
            }
            float sum = completedFiles[0];
            for (Float p : progressByFileName.values()) {
                if (p != null) {
                    sum += p;
                }
            }
            int pct = Math.max(0, Math.min(100, Math.round((sum / totalFiles) * 100f)));
            progressDialog.setProgress(pct);
            if (totalFiles > 1) {
                progressDialog.setMessage(getString(R.string.CachingMedia) + " (" + completedFiles[0] + "/" + totalFiles + ")");
            }
        };

        final Runnable cancelAll = () -> {
            if (finished[0]) {
                return;
            }
            finished[0] = true;
            for (String fn : new ArrayList<>(pendingByFileName.keySet())) {
                fileLoader.cancelLoadFile(fn);
            }
            pendingByFileName.clear();
            cleanup.run();
            callback.onCancelled();
        };

        delegateHolder[0] = (id, account, args) -> {
            if (finished[0] || args == null || args.length == 0 || !(args[0] instanceof String)) {
                return;
            }
            String fileName = (String) args[0];
            ArrayList<MessageObject> bucket = pendingByFileName.get(fileName);
            if (bucket == null) {
                return;
            }
            if (id == NotificationCenter.fileLoadProgressChanged) {
                if (args.length >= 3 && args[1] instanceof Long && args[2] instanceof Long) {
                    long loaded = (Long) args[1];
                    long total = (Long) args[2];
                    if (total > 0) {
                        progressByFileName.put(fileName, Math.max(0f, Math.min(1f, (float) loaded / (float) total)));
                        updateDialogProgress.run();
                    }
                }
                return;
            }
            if (id == NotificationCenter.fileLoaded) {
                File loadedFile = args.length >= 2 && args[1] instanceof File ? (File) args[1] : null;
                boolean resolvedAll = true;
                for (int i = 0; i < bucket.size(); i++) {
                    MessageObject msg = bucket.get(i);
                    String path = (loadedFile != null && loadedFile.isFile() && loadedFile.length() > 0)
                            ? loadedFile.getAbsolutePath()
                            : getPathToMessage(msg, currentAccount);
                    if (TextUtils.isEmpty(path)) {
                        path = findBestCachedPhotoFallback(msg, currentAccount);
                    }
                    if (!TextUtils.isEmpty(path)) {
                        resolvedPaths.put(msg, path);
                    } else {
                        resolvedAll = false;
                    }
                }
                pendingByFileName.remove(fileName);
                progressByFileName.remove(fileName);
                if (!resolvedAll) {
                    finished[0] = true;
                    for (String fn : new ArrayList<>(pendingByFileName.keySet())) {
                        fileLoader.cancelLoadFile(fn);
                    }
                    pendingByFileName.clear();
                    cleanup.run();
                    callback.onFailed();
                    return;
                }
                completedFiles[0]++;
                updateDialogProgress.run();
                if (pendingByFileName.isEmpty()) {
                    finished[0] = true;
                    cleanup.run();
                    callback.onReady(resolvedPaths);
                }
            } else if (id == NotificationCenter.fileLoadFailed) {
                boolean recoveredAll = true;
                for (int i = 0; i < bucket.size(); i++) {
                    MessageObject msg = bucket.get(i);
                    String fallback = getPathToMessage(msg, currentAccount);
                    if (TextUtils.isEmpty(fallback)) {
                        fallback = findBestCachedPhotoFallback(msg, currentAccount);
                    }
                    if (!TextUtils.isEmpty(fallback)) {
                        resolvedPaths.put(msg, fallback);
                    } else {
                        recoveredAll = false;
                    }
                }
                pendingByFileName.remove(fileName);
                progressByFileName.remove(fileName);
                if (!recoveredAll) {
                    finished[0] = true;
                    for (String fn : new ArrayList<>(pendingByFileName.keySet())) {
                        fileLoader.cancelLoadFile(fn);
                    }
                    pendingByFileName.clear();
                    cleanup.run();
                    callback.onFailed();
                    return;
                }
                completedFiles[0]++;
                updateDialogProgress.run();
                if (pendingByFileName.isEmpty()) {
                    finished[0] = true;
                    cleanup.run();
                    callback.onReady(resolvedPaths);
                }
            }
        };

        NotificationCenter.getInstance(currentAccount).addObserver(delegateHolder[0], NotificationCenter.fileLoaded);
        NotificationCenter.getInstance(currentAccount).addObserver(delegateHolder[0], NotificationCenter.fileLoadProgressChanged);
        NotificationCenter.getInstance(currentAccount).addObserver(delegateHolder[0], NotificationCenter.fileLoadFailed);

        if (progressDialog != null) {
            progressDialog.setNegativeButton(getString(R.string.Cancel), (d, which) -> cancelAll.run());
            progressDialog.setOnCancelListener(d -> cancelAll.run());
            try {
                progressDialog.show();
                progressDialog.setCancelable(true);
            } catch (Exception e) {
                FileLog.e(e);
            }
        }

        for (int i = 0; i < startLoads.size(); i++) {
            startLoads.get(i).run();
        }

        // Re-check synchronously in case any file already finished or became available on disk.
        for (String fn : new ArrayList<>(pendingByFileName.keySet())) {
            if (finished[0]) {
                break;
            }
            ArrayList<MessageObject> bucket = pendingByFileName.get(fn);
            if (bucket == null) {
                continue;
            }
            boolean allReady = true;
            for (int i = 0; i < bucket.size(); i++) {
                String p = getPathToMessage(bucket.get(i), currentAccount);
                if (TextUtils.isEmpty(p)) {
                    allReady = false;
                    break;
                }
                resolvedPaths.put(bucket.get(i), p);
            }
            if (allReady) {
                pendingByFileName.remove(fn);
                progressByFileName.remove(fn);
                completedFiles[0]++;
            }
        }
        if (!finished[0] && pendingByFileName.isEmpty()) {
            finished[0] = true;
            cleanup.run();
            callback.onReady(resolvedPaths);
        } else if (!finished[0]) {
            updateDialogProgress.run();
        }
    }

    public boolean canSendMessageAsCopy(MessageObject messageObject, MessageObject.GroupedMessages messageGroup) {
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

    public boolean canSendMessagesAsCopy(ArrayList<MessageObject> messages) {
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

    private boolean canSendSingleMessageAsCopy(MessageObject messageObject) {
        if (messageObject == null || messageObject.messageOwner == null) {
            return false;
        }
        if (messageObject.isPoll() || messageObject.isTodo() || messageObject.isLiveLocation() || messageObject.isGame() || messageObject.isInvoice() || messageObject.isStoryMedia()) {
            return false;
        }
        if (messageObject.messageOwner.media instanceof TLRPC.TL_messageMediaGeo || messageObject.messageOwner.media instanceof TLRPC.TL_messageMediaVenue) {
            return true;
        }
        if (messageObject.messageOwner.media != null && !TextUtils.isEmpty(messageObject.messageOwner.media.phone_number)) {
            return true;
        }
        return messageObject.type == MessageObject.TYPE_TEXT || messageObject.isAnimatedEmoji() || messageObject.isDice() || messageObject.isSticker() || messageObject.isAnimatedSticker() || messageObject.isPhoto() || messageObject.isVideo() || messageObject.isRoundVideo() || messageObject.isVoice() || messageObject.getDocument() != null || ChatActivity.getMessageCaption(messageObject, null, null) != null;
    }

    private static CharSequence extractCopyText(MessageObject messageObject, MessageObject.GroupedMessages messageGroup) {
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

    private TLRPC.TL_document buildLocalVoiceDocument(MessageObject messageObject, String path) {
        TLRPC.TL_document voiceDoc = new TLRPC.TL_document();
        voiceDoc.file_reference = new byte[0];
        voiceDoc.dc_id = Integer.MIN_VALUE;
        voiceDoc.id = SharedConfig.getLastLocalId();
        voiceDoc.user_id = UserConfig.getInstance(currentAccount).getClientUserId();
        voiceDoc.mime_type = "audio/ogg";
        voiceDoc.date = getConnectionsManager().getCurrentTime();
        File f = new File(path);
        voiceDoc.size = f.exists() ? f.length() : 0;
        SharedConfig.saveConfig();

        TLRPC.TL_documentAttributeAudio attr = new TLRPC.TL_documentAttributeAudio();
        attr.voice = true;
        TLRPC.Document origDoc = messageObject.getDocument();
        if (origDoc != null && origDoc.attributes != null) {
            for (int i = 0; i < origDoc.attributes.size(); i++) {
                TLRPC.DocumentAttribute a = origDoc.attributes.get(i);
                if (a instanceof TLRPC.TL_documentAttributeAudio) {
                    TLRPC.TL_documentAttributeAudio origAttr = (TLRPC.TL_documentAttributeAudio) a;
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

    public boolean shouldRepeatMessagesAsCopy(ArrayList<MessageObject> messages, TLRPC.Chat currentChat) {
        if (getMessagesController().isChatNoForwards(currentChat)) {
            return true;
        }
        if (messages == null) {
            return false;
        }
        for (int i = 0; i < messages.size(); i++) {
            MessageObject message = messages.get(i);
            if (message != null && ((message.messageOwner != null && message.messageOwner.noforwards) || message.isAyuDeleted())) {
                return true;
            }
        }
        return false;
    }

    private SendMessagesHelper.SendingMediaInfo createSendingMediaInfo(MessageObject messageObject, String path, CharSequence caption, ArrayList<TLRPC.MessageEntity> entities) {
        SendMessagesHelper.SendingMediaInfo info = new SendMessagesHelper.SendingMediaInfo();
        info.path = path;
        info.isVideo = messageObject.isVideo();
        info.caption = caption != null ? caption.toString() : null;
        info.entities = entities;
        info.ttl = messageObject.messageOwner.ttl;
        info.hasMediaSpoilers = messageObject.hasMediaSpoilers();
        return info;
    }

    private void flushSendingMedia(ArrayList<SendMessagesHelper.SendingMediaInfo> media, long targetDialogId, MessageObject replyTo, MessageObject replyToTopMsg, ChatActivity.ReplyQuote quote, boolean notify, int scheduleDate, int mode, String quickReplyShortcut, int quickReplyShortcutId, boolean invertMedia, long payStars, long monoForumPeerId, MessageSuggestionParams suggestionParams) {
        if (media == null || media.isEmpty()) {
            return;
        }
        SendMessagesHelper.prepareSendingMedia(getAccountInstance(), media, targetDialogId, replyTo, replyToTopMsg, null, quote, false, media.size() > 1, null, notify, scheduleDate, 0, mode, false, null, createSendMessageChatArguments(quickReplyShortcut, quickReplyShortcutId), 0, invertMedia, payStars, monoForumPeerId, suggestionParams);
    }

    private static SendMessageChatArguments createSendMessageChatArguments(String quickReplyShortcut, int quickReplyShortcutId) {
        SendMessageChatArguments.Builder builder = new SendMessageChatArguments.Builder();
        builder.setQuickReplyShortcut(quickReplyShortcut, quickReplyShortcutId);
        return builder.build();
    }
}
