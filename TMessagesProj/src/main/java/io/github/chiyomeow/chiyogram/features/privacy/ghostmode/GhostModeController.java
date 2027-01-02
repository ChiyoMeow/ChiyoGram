package io.github.chiyomeow.chiyogram.features.privacy.ghostmode;

import android.app.Activity;
import android.content.Context;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.RequestDelegate;
import org.telegram.tgnet.TLMethod;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.Vector;
import org.telegram.tgnet.tl.TL_stories;
import org.telegram.tgnet.TLEnumObject;
import org.telegram.tlgen.*;
import org.telegram.ui.ActionBar.AlertDialog;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * Account-aware Ghost Mode controller replacing legacy {@code AyuGhostUtils}.
 *
 * <p>Eliminates hardcoded {@code UserConfig.selectedAccount} lookups, binds every explicit
 * read packet to a request-identity {@link GhostState.ReadPermission}, and synthesizes
 * schema-compatible responses for every blocked RPC (including {@link TLGen_messages_MessageViews}
 * for {@code getMessagesViews} and {@link TLGen_Bool.boolTrue} for typing/story/read requests)
 * so caller callbacks never throw {@link ClassCastException} or leak {@code sendingTypings}.
 */
public final class GhostModeController {

    private static final int OFFLINE_DELAY_MS = 1000;
    private static final int STEALTH_SCHEDULE_TEXT_DELAY_SECONDS = 12;
    private static final int STEALTH_SCHEDULE_MEDIA_DELAY_SECONDS = 20;

    private GhostModeController() {
    }

    public record InterceptResult(boolean blockRequest, RequestDelegate effectiveOnComplete) {

        public static InterceptResult blocked(RequestDelegate originalOnComplete) {
            return new InterceptResult(true, originalOnComplete);
        }

        public static InterceptResult proceed(RequestDelegate effectiveOnComplete) {
            return new InterceptResult(false, effectiveOnComplete);
        }
    }

    public static boolean toggleGhostMode(int account) {
        boolean newState = GhostConfig.toggleGhostModeState();
        performStatusRequest(account, GhostConfig.shouldSendOfflineAfterToggle(newState));
        return newState;
    }

    public static int getStealthScheduleDate(int account, long peer, boolean hasMedia) {
        if (!GhostConfig.USE_SCHEDULED_MESSAGES.get()) {
            return 0;
        }
        if (GhostConfig.SEND_ONLINE_PACKETS.get()) {
            return 0;
        }
        if (UserConfig.isBot(account) || peer == 0L || DialogObject.isEncryptedDialog(peer)) {
            return 0;
        }
        if (peer == UserConfig.getInstance(account).getClientUserId()) {
            return 0;
        }
        if (GhostModePreferences.isTypingExcluded(account, peer)) {
            return 0;
        }
        if (DialogObject.isUserDialog(peer)) {
            TLGen_User target = MessagesController.getInstance(account).getUser(peer);
            if (target != null && (target.bot || target.support || UserObject.isReplyUser(target) || UserObject.isService(target.id))) {
                return 0;
            }
        }
        return ConnectionsManager.getInstance(account).getCurrentTime()
                + (hasMedia ? STEALTH_SCHEDULE_MEDIA_DELAY_SECONDS : STEALTH_SCHEDULE_TEXT_DELAY_SECONDS);
    }

    public static boolean shouldPromptBeforeStory(int account, long targetDialogId, TL_stories.StoryItem storyItem) {
        if (!GhostConfig.PROMPT_GHOST_BEFORE_STORY.get()) {
            return false;
        }
        if (!GhostConfig.SEND_READ_STORIES_PACKETS.get()) {
            return false;
        }
        if (UserConfig.isBot(account)) {
            return false;
        }
        if (storyItem != null && storyItem.out) {
            return false;
        }
        if (targetDialogId == 0L || targetDialogId == UserConfig.getInstance(account).getClientUserId()) {
            return false;
        }
        return !GhostModePreferences.isReadExcluded(account, targetDialogId);
    }

    public static void showStoryGhostPrompt(Context context, int account, Runnable onProceed, Runnable onCancel) {
        Activity activity = AndroidUtilities.findActivity(context);
        if (activity == null || activity.isFinishing()) {
            if (onProceed != null) {
                onProceed.run();
            }
            return;
        }
        AtomicBoolean handled = new AtomicBoolean(false);
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(LocaleController.getString(R.string.PromptGhostBeforeStoryTitle))
                .setMessage(LocaleController.getString(R.string.PromptGhostBeforeStoryAlert))
                .setPositiveButton(LocaleController.getString(R.string.PromptGhostBeforeStoryEnable), (d, w) -> {
                    if (handled.compareAndSet(false, true)) {
                        if (!GhostConfig.isGhostModeActive()) {
                            toggleGhostMode(account);
                        }
                        if (GhostConfig.SEND_READ_STORIES_PACKETS.get()) {
                            GhostConfig.SEND_READ_STORIES_PACKETS.set(false);
                        }
                        NotificationCenter.getInstance(account).postNotificationName(NotificationCenter.mainUserInfoChanged);
                        if (onProceed != null) {
                            onProceed.run();
                        }
                    }
                })
                .setNeutralButton(LocaleController.getString(R.string.PromptGhostBeforeStoryViewAnyway), (d, w) -> {
                    if (handled.compareAndSet(false, true) && onProceed != null) {
                        onProceed.run();
                    }
                })
                .setNegativeButton(LocaleController.getString(R.string.Cancel), (d, w) -> {
                    if (handled.compareAndSet(false, true) && onCancel != null) {
                        onCancel.run();
                    }
                })
                .create();
        dialog.setOnDismissListener(d -> {
            if (handled.compareAndSet(false, true) && onCancel != null) {
                onCancel.run();
            }
        });
        dialog.show();
    }

    public static Long getDialogId(TLGen_InputPeer peer) {
        if (peer == null) {
            return null;
        }
        if (peer.chat_id != 0) {
            return -peer.chat_id;
        }
        if (peer.channel_id != 0) {
            return -peer.channel_id;
        }
        return peer.user_id;
    }

    public static Long getDialogId(TLGen_InputChannel peer) {
        if (peer == null) {
            return null;
        }
        return -peer.channel_id;
    }

    public static Long getDialogId(TLGen_InputEncryptedChat peer) {
        if (peer == null) {
            return null;
        }
        return DialogObject.makeEncryptedDialogId(peer.chat_id);
    }

    public static void markReadOnServer(int account, int messageId, TLGen_InputPeer peer, boolean internal) {
        if (peer == null) {
            return;
        }
        TLMethod<?> req;
        if (peer instanceof TLGen_InputPeer_inputPeerChannel) {
            TLMethod_channels_readHistory request = new TLMethod_channels_readHistory();
            request.channel = MessagesController.getInputChannel(peer);
            request.max_id = messageId;
            req = request;
        } else {
            TLMethod_messages_readHistory request = new TLMethod_messages_readHistory();
            request.peer = peer;
            request.max_id = messageId;
            req = request;
        }

        Long dialogId = getDialogId(peer);
        GhostState.ReadPermission permit = GhostState.allowReadRequest(account, dialogId != null ? dialogId : 0L, req);
        ConnectionsManager.getInstance(account).sendRequest(req, (response, error) -> {
            permit.revoke();
            if (error == null) {
                if (response instanceof TLGen_messages_AffectedMessages res) {
                    MessagesController.getInstance(account).processNewDifferenceParams(-1, res.pts, -1, res.pts_count);
                }
                if (internal) {
                    FileLog.d("GhostMode: Read-after-send request completed.");
                }
                if (GhostConfig.SEND_OFFLINE_PACKET_AFTER_ONLINE.get() && !internal) {
                    Utilities.globalQueue.postRunnable(() -> performStatusRequest(account, true), OFFLINE_DELAY_MS);
                }
            }
        });
    }

    public static void markReadOnServer(MessageObject message, boolean internal) {
        if (message == null || message.messageOwner == null) {
            return;
        }
        int account = message.currentAccount;
        int messageId = message.getId();
        long dialogId = message.getDialogId();
        MessagesController messagesController = MessagesController.getInstance(account);
        ConnectionsManager connectionsManager = ConnectionsManager.getInstance(account);

        TLRPC.EncryptedChat encryptedChat = DialogObject.isEncryptedDialog(dialogId)
                ? messagesController.getEncryptedChat(DialogObject.getEncryptedChatId(dialogId))
                : null;
        TLGen_InputPeer inputPeer = messagesController.getInputPeer(message.messageOwner.peer_id);
        boolean readMessageContents = message.isVoice() || message.isRoundVideo();
        TLMethod<?> req;
        if (inputPeer instanceof TLGen_InputPeer_inputPeerChannel) {
            if (readMessageContents) {
                TLMethod_channels_readMessageContents request = new TLMethod_channels_readMessageContents();
                request.channel = MessagesController.getInputChannel(inputPeer);
                request.id.add(messageId);
                req = request;
            } else {
                TLMethod_channels_readHistory request = new TLMethod_channels_readHistory();
                request.channel = MessagesController.getInputChannel(inputPeer);
                request.max_id = messageId;
                req = request;
            }
        } else if (encryptedChat != null) {
            TLMethod_messages_readEncryptedHistory request = new TLMethod_messages_readEncryptedHistory();
            request.peer = new TLGen_InputEncryptedChat();
            request.peer.chat_id = encryptedChat.id;
            request.peer.access_hash = encryptedChat.access_hash;
            request.max_date = message.messageOwner.date != 0
                    ? message.messageOwner.date
                    : connectionsManager.getCurrentTime();
            req = request;
        } else if (readMessageContents) {
            TLMethod_messages_readMessageContents request = new TLMethod_messages_readMessageContents();
            request.id.add(messageId);
            req = request;
        } else {
            TLMethod_messages_readHistory request = new TLMethod_messages_readHistory();
            request.peer = inputPeer;
            request.max_id = messageId;
            req = request;
        }

        GhostState.ReadPermission permit = GhostState.allowReadRequest(account, dialogId, req);
        connectionsManager.sendRequest(req, (response, error) -> {
            permit.revoke();
            if (error == null) {
                if (response instanceof TLGen_messages_AffectedMessages res) {
                    messagesController.processNewDifferenceParams(-1, res.pts, -1, res.pts_count);
                }
                if (internal) {
                    FileLog.d("GhostMode: Read-after-send request completed.");
                }
                if (GhostConfig.SEND_OFFLINE_PACKET_AFTER_ONLINE.get() && !internal) {
                    Utilities.globalQueue.postRunnable(() -> performStatusRequest(account, true), OFFLINE_DELAY_MS);
                }
            }
        });
    }

    public static void performStatusRequest(int account, boolean offline) {
        TLMethod_account_updateStatus statusRequest = new TLMethod_account_updateStatus();
        statusRequest.offline = offline;
        ConnectionsManager.getInstance(account).sendRequest(statusRequest,
                (response, error) -> FileLog.d("GhostMode: Status request completed."));
    }

    public static InterceptResult interceptRequest(int account, TLObject object, RequestDelegate onCompleteOrig) {
        long accountUserId = resolveAccountUserId(account);
        return evaluateInterception(
                account,
                accountUserId,
                object,
                onCompleteOrig,
                Utilities.stageQueue::postRunnable,
                () -> resolveAccountUserId(account),
                peer -> captureFrozenReadUpperBound(account, peer),
                (peer, frozenMaxMessageId) -> markReadOnServer(account, frozenMaxMessageId, peer, true),
                () -> Utilities.globalQueue.postRunnable(() -> performStatusRequest(account, true), OFFLINE_DELAY_MS)
        );
    }

    private static long resolveAccountUserId(int account) {
        try {
            return UserConfig.getInstance(account).getClientUserId();
        } catch (Throwable ignore) {
            return 0L;
        }
    }

    /**
     * Captures the dialog's visible server message-ID upper bound at send-interception time so
     * incoming messages arriving while the send RPC is in flight are never marked read.
     */
    private static CompletableFuture<Integer> captureFrozenReadUpperBound(int account, TLGen_InputPeer peer) {
        Long targetDialogId = getDialogId(peer);
        if (targetDialogId == null || targetDialogId == 0L) {
            return CompletableFuture.completedFuture(0);
        }
        try {
            TLGen_Dialog dialog = MessagesController.getInstance(account).getDialog(targetDialogId);
            if (dialog != null && dialog.top_message > 0) {
                return CompletableFuture.completedFuture(dialog.top_message);
            }
        } catch (Throwable ignore) {
        }
        CompletableFuture<Integer> future = new CompletableFuture<>();
        try {
            MessagesStorage.getInstance(account).getDialogMaxMessageId(
                    targetDialogId,
                    maxId -> future.complete(Math.max(0, maxId))
            );
        } catch (Throwable ignore) {
            future.complete(0);
        }
        return future;
    }

    /**
     * Pure, JVM-testable Ghost Mode RPC interception engine (legacy convenience overload).
     */
    public static InterceptResult evaluateInterception(
            int account,
            long accountUserId,
            TLObject object,
            RequestDelegate onCompleteOrig,
            Consumer<Runnable> callbackPoster,
            Consumer<TLGen_InputPeer> readAfterSendHandler,
            Runnable offlineAfterSendScheduler
    ) {
        return evaluateInterception(
                account,
                accountUserId,
                object,
                onCompleteOrig,
                callbackPoster,
                () -> accountUserId,
                peer -> CompletableFuture.completedFuture(1),
                readAfterSendHandler != null ? (peer, maxId) -> readAfterSendHandler.accept(peer) : null,
                offlineAfterSendScheduler
        );
    }

    /**
     * Pure, JVM-testable Ghost Mode RPC interception engine with frozen read-after-send upper
     * bound capture and post-send account-owner verification.
     */
    public static InterceptResult evaluateInterception(
            int account,
            long accountUserId,
            TLObject object,
            RequestDelegate onCompleteOrig,
            Consumer<Runnable> callbackPoster,
            LongSupplier currentAccountOwnerLookup,
            Function<TLGen_InputPeer, CompletableFuture<Integer>> readUpperBoundCapturer,
            BiConsumer<TLGen_InputPeer, Integer> readAfterSendHandler,
            Runnable offlineAfterSendScheduler
    ) {
        if (object == null) {
            return InterceptResult.proceed(onCompleteOrig);
        }
        Consumer<Runnable> poster = callbackPoster != null ? callbackPoster : Runnable::run;
        LongSupplier ownerLookup = currentAccountOwnerLookup != null
                ? currentAccountOwnerLookup
                : () -> accountUserId;
        Long dialogId = extractDialogId(object);
        boolean readExcluded = dialogId != null
                && GhostModePreferences.isReadExcludedForUser(accountUserId, dialogId);
        boolean typingExcluded = dialogId != null
                && GhostModePreferences.isTypingExcludedForUser(accountUserId, dialogId);

        // 1. Block typing/upload-action status if disabled (complete callback so sendingTypings never leaks).
        if (!GhostConfig.SEND_UPLOAD_PROGRESS.get() && isTypingRequest(object)) {
            if (!typingExcluded) {
                dispatchSyntheticResponse(object, onCompleteOrig, poster);
                return InterceptResult.blocked(onCompleteOrig);
            }
        }

        // 2. Block message read / view-increment receipts if disabled and not explicitly permitted.
        if (!GhostConfig.SEND_READ_MESSAGE_PACKETS.get() && isReadMessageRequest(object)) {
            if (!GhostState.consumeReadPermission(account, dialogId, object) && !readExcluded) {
                dispatchSyntheticResponse(object, onCompleteOrig, poster);
                return InterceptResult.blocked(onCompleteOrig);
            }
        }

        // 3. Block story read / view-increment requests if disabled.
        if (!GhostConfig.SEND_READ_STORIES_PACKETS.get() && isReadStoriesRequest(object)) {
            if (!readExcluded) {
                dispatchSyntheticResponse(object, onCompleteOrig, poster);
                return InterceptResult.blocked(onCompleteOrig);
            }
        }

        // 4. Force offline status if online status broadcasting is disabled.
        if (!GhostConfig.SEND_ONLINE_PACKETS.get() && object instanceof TLMethod_account_updateStatus updateStatus) {
            updateStatus.offline = true;
        }

        // 5. Mark read after sending ONLY after the send request succeeds, strictly bounded to the
        //    max message ID frozen at send-interception time (never messages arriving mid-flight).
        TLGen_InputPeer readAfterSendPeer = null;
        CompletableFuture<Integer> frozenReadUpperBound = null;
        if (accountUserId > 0L
                && GhostConfig.MARK_READ_AFTER_SEND.get()
                && !GhostConfig.SEND_READ_MESSAGE_PACKETS.get()) {
            TLGen_InputPeer peer = extractPeerFromSendObject(object);
            if (peer != null) {
                Long sendDialogId = getDialogId(peer);
                if (sendDialogId != null
                        && !GhostModePreferences.isReadExcludedForUser(accountUserId, sendDialogId)
                        && readAfterSendHandler != null) {
                    readAfterSendPeer = peer;
                    CompletableFuture<Integer> captured = readUpperBoundCapturer != null
                            ? readUpperBoundCapturer.apply(peer)
                            : CompletableFuture.completedFuture(0);
                    frozenReadUpperBound = captured != null ? captured : CompletableFuture.completedFuture(0);
                }
            }
        }

        // 6. Go offline after sending (for non-excluded peers).
        boolean scheduleOfflineAfterSend = false;
        if (GhostConfig.SEND_OFFLINE_PACKET_AFTER_ONLINE.get() && isMessageSendRequest(object)) {
            TLGen_InputPeer peer = extractPeerFromSendObject(object);
            Long sendDialogId = peer != null ? getDialogId(peer) : null;
            if ((sendDialogId == null || !GhostModePreferences.isTypingExcludedForUser(accountUserId, sendDialogId))
                    && offlineAfterSendScheduler != null) {
                scheduleOfflineAfterSend = true;
            }
        }

        RequestDelegate effectiveOnComplete = onCompleteOrig;
        if (readAfterSendPeer != null || scheduleOfflineAfterSend) {
            final TLGen_InputPeer finalReadAfterSendPeer = readAfterSendPeer;
            final CompletableFuture<Integer> finalFrozenReadUpperBound = frozenReadUpperBound;
            final boolean finalScheduleOffline = scheduleOfflineAfterSend;
            effectiveOnComplete = (response, error) -> {
                if (onCompleteOrig != null) {
                    poster.accept(() -> onCompleteOrig.run(response, error));
                }
                if (error == null && response != null
                        && finalReadAfterSendPeer != null
                        && finalFrozenReadUpperBound != null) {
                    finalFrozenReadUpperBound.thenAccept(frozenMaxId -> {
                        if (frozenMaxId == null || frozenMaxId <= 0) {
                            return;
                        }
                        if (ownerLookup.getAsLong() != accountUserId) {
                            return;
                        }
                        Long sendDialogId = getDialogId(finalReadAfterSendPeer);
                        if (GhostConfig.MARK_READ_AFTER_SEND.get()
                                && !GhostConfig.SEND_READ_MESSAGE_PACKETS.get()
                                && (sendDialogId == null
                                || !GhostModePreferences.isReadExcludedForUser(accountUserId, sendDialogId))) {
                            readAfterSendHandler.accept(finalReadAfterSendPeer, frozenMaxId);
                        }
                    });
                }
                if (finalScheduleOffline && (accountUserId <= 0L || ownerLookup.getAsLong() == accountUserId)) {
                    offlineAfterSendScheduler.run();
                }
            };
        }

        return InterceptResult.proceed(effectiveOnComplete);
    }

    /**
     * Evaluates whether a completed reaction RPC should trigger read-after-send.
     * Returns {@code true} only when the reaction succeeded ({@code response != null && error == null}),
     * Ghost Mode read-blocking + mark-read-after-send are active, and the peer is not read-excluded.
     */
    public static boolean shouldMarkReadAfterReactionSuccess(
            boolean isBot,
            int msgId,
            TLGen_InputPeer peer,
            long accountUserId,
            TLObject response,
            TLRPC.TL_error error
    ) {
        return shouldMarkReadAfterReactionSuccess(
                isBot, msgId, peer, accountUserId, accountUserId, response, error
        );
    }

    public static boolean shouldMarkReadAfterReactionSuccess(
            boolean isBot,
            int msgId,
            TLGen_InputPeer peer,
            long expectedOwnerUserId,
            long currentOwnerUserId,
            TLObject response,
            TLRPC.TL_error error
    ) {
        if (isBot || msgId <= 0 || peer == null || response == null || error != null) {
            return false;
        }
        if (expectedOwnerUserId <= 0L || currentOwnerUserId != expectedOwnerUserId) {
            return false;
        }
        if (!GhostConfig.MARK_READ_AFTER_SEND.get() || GhostConfig.SEND_READ_MESSAGE_PACKETS.get()) {
            return false;
        }
        Long reactionDialogId = getDialogId(peer);
        return reactionDialogId != null
                && !GhostModePreferences.isReadExcludedForUser(expectedOwnerUserId, reactionDialogId);
    }

    /**
     * Builds the schema-compatible synthetic response for a blocked Telegram RPC so every
     * caller callback completes cleanly without {@link ClassCastException} or leaked state.
     */
    public static TLObject buildSyntheticBlockedResponse(TLObject blockedRequest) {
        if (blockedRequest instanceof TLMethod_messages_getMessagesViews) {
            return new TLGen_messages_MessageViews();
        }
        if (blockedRequest instanceof TLMethod_messages_readHistory
                || blockedRequest instanceof TLMethod_messages_readMessageContents) {
            TLGen_messages_AffectedMessages fakeRes = new TLGen_messages_AffectedMessages();
            fakeRes.pts = -1;
            fakeRes.pts_count = 0;
            return fakeRes;
        }
        if (blockedRequest instanceof TLMethod_stories_readStories) {
            return new Vector<>(null);
        }
        // Typing, encrypted/channel/discussion/saved history reads, channel content reads, and story view increments return Bool.
        return new TLEnumObject<>(TLGen_Bool.boolTrue);
    }

    private static void dispatchSyntheticResponse(
            TLObject blockedRequest,
            RequestDelegate onCompleteOrig,
            Consumer<Runnable> poster
    ) {
        if (onCompleteOrig == null) {
            return;
        }
        TLObject synthetic = buildSyntheticBlockedResponse(blockedRequest);
        poster.accept(() -> {
            try {
                onCompleteOrig.run(synthetic, null);
            } catch (Exception e) {
                FileLog.e(e);
            }
        });
    }

    public static Long extractDialogId(TLObject object) {
        if (object instanceof TLMethod_messages_setTyping obj) {
            return getDialogId(obj.peer);
        } else if (object instanceof TLMethod_messages_setEncryptedTyping obj) {
            return getDialogId(obj.peer);
        } else if (object instanceof TLMethod_messages_readHistory obj) {
            return getDialogId(obj.peer);
        } else if (object instanceof TLMethod_messages_readEncryptedHistory obj) {
            return getDialogId(obj.peer);
        } else if (object instanceof TLMethod_messages_readDiscussion obj) {
            return getDialogId(obj.peer);
        } else if (object instanceof TLMethod_messages_readSavedHistory obj) {
            return obj.parent_peer != null ? getDialogId(obj.parent_peer) : getDialogId(obj.peer);
        } else if (object instanceof TLRPC.TL_messages_sendMessage obj) {
            return getDialogId(obj.peer);
        } else if (object instanceof TLRPC.TL_messages_sendMedia obj) {
            return getDialogId(obj.peer);
        } else if (object instanceof TLMethod_messages_sendMultiMedia obj) {
            return getDialogId(obj.peer);
        } else if (object instanceof TLMethod_stories_readStories obj) {
            return getDialogId(obj.peer);
        } else if (object instanceof TLMethod_stories_incrementStoryViews obj) {
            return getDialogId(obj.peer);
        } else if (object instanceof TLMethod_channels_readHistory obj) {
            return getDialogId(obj.channel);
        } else if (object instanceof TLMethod_channels_readMessageContents obj) {
            return getDialogId(obj.channel);
        } else if (object instanceof TLMethod_messages_getMessagesViews obj) {
            return getDialogId(obj.peer);
        }
        return null;
    }

    private static TLGen_InputPeer extractPeerFromSendObject(TLObject object) {
        if (object instanceof TLRPC.TL_messages_sendMessage obj) {
            return obj.peer;
        } else if (object instanceof TLRPC.TL_messages_sendMedia obj) {
            return obj.peer;
        } else if (object instanceof TLMethod_messages_sendMultiMedia obj) {
            return obj.peer;
        }
        return null;
    }

    private static boolean isTypingRequest(TLObject object) {
        return object instanceof TLMethod_messages_setTyping
                || object instanceof TLMethod_messages_setEncryptedTyping;
    }

    private static boolean isReadMessageRequest(TLObject object) {
        return object instanceof TLMethod_messages_readHistory
                || object instanceof TLMethod_messages_readEncryptedHistory
                || object instanceof TLMethod_messages_readDiscussion
                || object instanceof TLMethod_messages_readSavedHistory
                || object instanceof TLMethod_messages_readMessageContents
                || object instanceof TLMethod_channels_readMessageContents
                || object instanceof TLMethod_channels_readHistory
                || (object instanceof TLMethod_messages_getMessagesViews obj && obj.increment);
    }

    private static boolean isReadStoriesRequest(TLObject object) {
        return object instanceof TLMethod_stories_readStories
                || object instanceof TLMethod_stories_incrementStoryViews;
    }

    private static boolean isMessageSendRequest(TLObject object) {
        return object instanceof TLRPC.TL_messages_sendMessage
                || object instanceof TLRPC.TL_messages_sendMedia
                || object instanceof TLMethod_messages_sendMultiMedia;
    }
}
