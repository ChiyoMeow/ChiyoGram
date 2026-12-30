package io.github.chiyomeow.chiyogram.features.messages.deletion;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MediaDataController;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

import io.github.chiyomeow.chiyogram.features.privacy.ghostmode.GhostState;

/**
 * Searches and batches outgoing user messages across a chat (plus optional forum topic and
 * merged legacy group) into a single undoable {@link DeletionPlan}, scoping {@link GhostState}
 * delete permits strictly to the executing account, dialog, and message IDs.
 */
public final class SelfHistoryDeletionPlanner {

    public static final int SEARCH_PAGE_LIMIT = 100;
    public static final int DELETE_BATCH_SIZE = 100;

    public static final class DialogDeleteBatch {
        public final long dialogId;
        public final ArrayList<Integer> messageIds;

        public DialogDeleteBatch(long dialogId, @NonNull List<Integer> messageIds) {
            this.dialogId = dialogId;
            this.messageIds = new ArrayList<>(messageIds);
        }
    }

    public static final class DeletionPlan {
        public final int account;
        public final List<DialogDeleteBatch> batches;
        public final int totalMessageCount;

        public DeletionPlan(int account, @NonNull List<DialogDeleteBatch> batches, int totalMessageCount) {
            this.account = account;
            this.batches = Collections.unmodifiableList(new ArrayList<>(batches));
            this.totalMessageCount = totalMessageCount;
        }

        public boolean isEmpty() {
            return totalMessageCount <= 0 || batches.isEmpty();
        }
    }

    public interface SearchPageCallback {
        void onResult(@Nullable List<TLRPC.Message> messages, boolean notModified, @Nullable String errorText);
    }

    public interface SearchTransport {
        void searchPage(@NonNull TLRPC.TL_messages_search request, @NonNull SearchPageCallback callback);
    }

    public interface PeerResolver {
        TLRPC.InputPeer getInputPeer(long dialogId);

        boolean isMonoForum(long dialogId);
    }

    public interface BatchDeleter {
        void deleteBatch(long dialogId, @NonNull ArrayList<Integer> messageIds);
    }

    public interface PlanReadyCallback {
        void onPlanReady(int totalCount, @NonNull Runnable executeDelete);
    }

    private SelfHistoryDeletionPlanner() {
    }

    /**
     * Builds a Telegram {@link TLRPC.TL_messages_search} request preserving exact forum topic vs.
     * monoforum peer/flag semantics.
     */
    @NonNull
    public static TLRPC.TL_messages_search buildSearchRequest(
            @NonNull TLRPC.InputPeer peer,
            @Nullable TLRPC.InputPeer fromId,
            int replyMessageId,
            boolean isMonoForum,
            @Nullable TLRPC.InputPeer savedPeerId,
            int offsetId,
            long hash
    ) {
        TLRPC.TL_messages_search req = new TLRPC.TL_messages_search();
        req.peer = peer;
        req.limit = SEARCH_PAGE_LIMIT;
        req.q = "";
        req.offset_id = offsetId;
        req.filter = new TLRPC.TL_inputMessagesFilterEmpty();
        if (!isMonoForum) {
            req.from_id = fromId;
            req.flags |= 1;
        }
        if (replyMessageId != 0) {
            if (isMonoForum) {
                req.saved_peer_id = savedPeerId;
                req.flags |= 4;
            } else {
                req.top_msg_id = replyMessageId;
                req.flags |= 2;
            }
        }
        req.hash = hash;
        return req;
    }

    public static boolean isEligibleOutgoingMessage(@Nullable TLRPC.Message message, int beforeTimestamp) {
        return message != null && message.out && !message.post && message.date < beforeTimestamp;
    }

    public static long calcMessagesHash(@Nullable List<TLRPC.Message> messages) {
        if (messages == null || messages.isEmpty()) {
            return 0L;
        }
        long acc = 0L;
        for (TLRPC.Message message : messages) {
            if (message != null) {
                acc = MediaDataController.calcHash(acc, message.id);
            }
        }
        return acc;
    }

    @NonNull
    public static List<DialogDeleteBatch> chunkIntoBatches(long dialogId, @NonNull List<Integer> messageIds) {
        if (messageIds.isEmpty()) {
            return Collections.emptyList();
        }
        List<DialogDeleteBatch> batches = new ArrayList<>();
        final int n = messageIds.size();
        for (int i = 0; i < n; i += DELETE_BATCH_SIZE) {
            batches.add(new DialogDeleteBatch(dialogId, messageIds.subList(i, Math.min(n, i + DELETE_BATCH_SIZE))));
        }
        return batches;
    }

    /**
     * Executes a collected {@link DeletionPlan}, authorizing {@link GhostState} strictly for the
     * plan's owning {@code account}, each batch's {@code dialogId}, and its exact message IDs.
     */
    public static void executePlan(@NonNull DeletionPlan plan, @NonNull BatchDeleter deleter) {
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(deleter, "deleter");
        for (DialogDeleteBatch batch : plan.batches) {
            for (int msgId : batch.messageIds) {
                GhostState.permitDeleteMessage(plan.account, batch.dialogId, msgId);
            }
            deleter.deleteBatch(batch.dialogId, new ArrayList<>(batch.messageIds));
        }
    }

    /**
     * Collects eligible outgoing messages across {@code dialogId} (and {@code mergeDialogId} when
     * non-zero) synchronously on the calling background thread, returning one unified
     * {@link DeletionPlan}.
     */
    @NonNull
    public static DeletionPlan collectPlan(
            int account,
            long dialogId,
            int replyMessageId,
            long mergeDialogId,
            int beforeTimestamp,
            @Nullable TLRPC.InputPeer fromId,
            @NonNull PeerResolver peerResolver,
            @NonNull SearchTransport transport,
            @Nullable Consumer<String> onSearchError
    ) {
        List<DialogDeleteBatch> allBatches = new ArrayList<>();
        int totalCount = 0;

        List<Integer> primaryIds = collectMessageIdsForDialog(
                dialogId, replyMessageId, beforeTimestamp, fromId, peerResolver, transport, onSearchError);
        if (!primaryIds.isEmpty()) {
            allBatches.addAll(chunkIntoBatches(dialogId, primaryIds));
            totalCount += primaryIds.size();
        }

        if (mergeDialogId != 0L && mergeDialogId != dialogId) {
            List<Integer> mergedIds = collectMessageIdsForDialog(
                    mergeDialogId, 0, beforeTimestamp, fromId, peerResolver, transport, onSearchError);
            if (!mergedIds.isEmpty()) {
                allBatches.addAll(chunkIntoBatches(mergeDialogId, mergedIds));
                totalCount += mergedIds.size();
            }
        }

        return new DeletionPlan(account, allBatches, totalCount);
    }

    @NonNull
    private static List<Integer> collectMessageIdsForDialog(
            long dialogId,
            int replyMessageId,
            int beforeTimestamp,
            @Nullable TLRPC.InputPeer fromId,
            @NonNull PeerResolver peerResolver,
            @NonNull SearchTransport transport,
            @Nullable Consumer<String> onSearchError
    ) {
        ArrayList<Integer> messageIds = new ArrayList<>();
        CountDownLatch latch = new CountDownLatch(1);
        TLRPC.InputPeer peer = peerResolver.getInputPeer(dialogId);
        boolean isMonoForum = peerResolver.isMonoForum(dialogId);
        TLRPC.InputPeer savedPeer = (replyMessageId != 0 && isMonoForum)
                ? peerResolver.getInputPeer(replyMessageId)
                : null;
        paginateSearch(
                latch,
                messageIds,
                peer,
                fromId,
                replyMessageId,
                isMonoForum,
                savedPeer,
                beforeTimestamp,
                Integer.MAX_VALUE,
                0L,
                transport,
                onSearchError
        );
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            FileLog.e(e);
        }
        return messageIds;
    }

    private static void paginateSearch(
            CountDownLatch latch,
            ArrayList<Integer> messageIds,
            TLRPC.InputPeer peer,
            @Nullable TLRPC.InputPeer fromId,
            int replyMessageId,
            boolean isMonoForum,
            @Nullable TLRPC.InputPeer savedPeer,
            int beforeTimestamp,
            int offsetId,
            long hash,
            SearchTransport transport,
            @Nullable Consumer<String> onSearchError
    ) {
        TLRPC.TL_messages_search req = buildSearchRequest(
                peer, fromId, replyMessageId, isMonoForum, savedPeer, offsetId, hash);
        transport.searchPage(req, (messages, notModified, errorText) -> {
            if (errorText != null) {
                if (onSearchError != null) {
                    onSearchError.accept(errorText);
                }
                latch.countDown();
                return;
            }
            if (notModified || messages == null || messages.isEmpty()) {
                latch.countDown();
                return;
            }
            int newOffsetId = offsetId;
            for (TLRPC.Message message : messages) {
                if (message == null) {
                    continue;
                }
                newOffsetId = Math.min(newOffsetId, message.id);
                if (isEligibleOutgoingMessage(message, beforeTimestamp)) {
                    messageIds.add(message.id);
                }
            }
            if (newOffsetId >= offsetId) {
                // Defensive guard against infinite recursion if a malformed response fails to advance offsetId.
                latch.countDown();
                return;
            }
            paginateSearch(
                    latch,
                    messageIds,
                    peer,
                    fromId,
                    replyMessageId,
                    isMonoForum,
                    savedPeer,
                    beforeTimestamp,
                    newOffsetId,
                    calcMessagesHash(messages),
                    transport,
                    onSearchError
            );
        });
    }

    /**
     * Async Telegram production entry point collecting outgoing messages on {@link Utilities#globalQueue}
     * and delivering the unified undoable deletion callback on the UI thread.
     */
    public static void searchAndPlanDeletion(
            int account,
            long dialogId,
            int replyMessageId,
            long mergeDialogId,
            int beforeTimestamp,
            @Nullable Consumer<String> onSearchErrorOnUi,
            @Nullable PlanReadyCallback onPlanReadyOnUi
    ) {
        MessagesController messagesController = MessagesController.getInstance(account);
        MessagesStorage messagesStorage = MessagesStorage.getInstance(account);
        ConnectionsManager connectionsManager = ConnectionsManager.getInstance(account);
        TLRPC.InputPeer fromId = MessagesController.getInputPeer(UserConfig.getInstance(account).getCurrentUser());

        PeerResolver peerResolver = new PeerResolver() {
            @Override
            public TLRPC.InputPeer getInputPeer(long did) {
                return messagesController.getInputPeer(did);
            }

            @Override
            public boolean isMonoForum(long did) {
                return messagesStorage.isMonoForum(DialogObject.getPeerDialogId(messagesController.getInputPeer(did)));
            }
        };

        SearchTransport transport = (req, callback) -> connectionsManager.sendRequest(req, (response, error) -> {
            if (response instanceof TLRPC.messages_Messages res) {
                boolean notModified = response instanceof TLRPC.TL_messages_messagesNotModified;
                callback.onResult(res.messages, notModified, null);
            } else {
                callback.onResult(null, false, error != null ? error.text : "");
            }
        }, ConnectionsManager.RequestFlagFailOnServerErrors);

        BatchDeleter deleter = (did, ids) ->
                messagesController.deleteMessages(ids, null, null, did, 0, true, 0);

        searchAndPlanDeletionAsync(
                account,
                dialogId,
                replyMessageId,
                mergeDialogId,
                beforeTimestamp,
                fromId,
                peerResolver,
                transport,
                deleter,
                Utilities.globalQueue::postRunnable,
                AndroidUtilities::runOnUIThread,
                onSearchErrorOnUi,
                onPlanReadyOnUi
        );
    }

    public static void searchAndPlanDeletionAsync(
            int account,
            long dialogId,
            int replyMessageId,
            long mergeDialogId,
            int beforeTimestamp,
            @Nullable TLRPC.InputPeer fromId,
            @NonNull PeerResolver peerResolver,
            @NonNull SearchTransport transport,
            @NonNull BatchDeleter deleter,
            @NonNull Executor backgroundExecutor,
            @NonNull Executor uiExecutor,
            @Nullable Consumer<String> onSearchErrorOnUi,
            @Nullable PlanReadyCallback onPlanReadyOnUi
    ) {
        backgroundExecutor.execute(() -> {
            Consumer<String> errorBridge = onSearchErrorOnUi == null
                    ? null
                    : err -> {
                        if (err != null && !err.isEmpty()) {
                            uiExecutor.execute(() -> onSearchErrorOnUi.accept(err));
                        }
                    };
            DeletionPlan plan = collectPlan(
                    account,
                    dialogId,
                    replyMessageId,
                    mergeDialogId,
                    beforeTimestamp,
                    fromId,
                    peerResolver,
                    transport,
                    errorBridge
            );
            if (plan.isEmpty()) {
                return;
            }
            Runnable executeDelete = () -> executePlan(plan, deleter);
            if (onPlanReadyOnUi != null) {
                uiExecutor.execute(() -> onPlanReadyOnUi.onPlanReady(plan.totalMessageCount, executeDelete));
            } else {
                uiExecutor.execute(executeDelete);
            }
        });
    }
}
