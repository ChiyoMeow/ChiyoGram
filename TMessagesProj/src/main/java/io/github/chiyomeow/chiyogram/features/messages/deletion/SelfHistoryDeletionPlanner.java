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
import org.telegram.tlgen.*;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import io.github.chiyomeow.chiyogram.features.privacy.ghostmode.GhostState;

/**
 * Searches and batches outgoing user messages across a chat (plus optional forum topic and
 * merged legacy group) into a single undoable {@link DeletionPlan}, scoping {@link GhostState}
 * delete permits strictly to the executing account, dialog, and message IDs.
 *
 * <p>Key guarantees:
 * <ul>
 *   <li>Fully asynchronous pagination chaining without blocking {@link Utilities#globalQueue}
 *       on an unbounded {@link CountDownLatch}.</li>
 *   <li>All-or-nothing completeness: any search error, stalled pagination cursor, interruption,
 *       cancellation, or page-limit overflow aborts the entire plan (including merged-group
 *       batches) so partial deletions are never armed.</li>
 *   <li>Deterministic per-dialog message ID deduplication.</li>
 * </ul>
 */
public final class SelfHistoryDeletionPlanner {

    public static final int SEARCH_PAGE_LIMIT = 100;
    public static final int DELETE_BATCH_SIZE = 100;
    public static final int MAX_SEARCH_PAGES_PER_DIALOG = 10_000;
    private static final long SYNC_COLLECT_TIMEOUT_SECONDS = 60L;

    public enum PlanStatus {
        COMPLETED,
        FAILED,
        CANCELLED
    }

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
        public final PlanStatus status;
        @Nullable
        public final String errorMessage;

        public DeletionPlan(int account, @NonNull List<DialogDeleteBatch> batches, int totalMessageCount) {
            this(account, batches, totalMessageCount, PlanStatus.COMPLETED, null);
        }

        public DeletionPlan(
                int account,
                @NonNull List<DialogDeleteBatch> batches,
                int totalMessageCount,
                @NonNull PlanStatus status,
                @Nullable String errorMessage
        ) {
            this.account = account;
            this.batches = Collections.unmodifiableList(new ArrayList<>(batches));
            this.totalMessageCount = Math.max(0, totalMessageCount);
            this.status = Objects.requireNonNull(status, "status");
            this.errorMessage = errorMessage;
        }

        @NonNull
        public static DeletionPlan failed(int account, @Nullable String errorMessage) {
            return new DeletionPlan(account, Collections.emptyList(), 0, PlanStatus.FAILED, errorMessage);
        }

        @NonNull
        public static DeletionPlan cancelled(int account) {
            return new DeletionPlan(account, Collections.emptyList(), 0, PlanStatus.CANCELLED, null);
        }

        public boolean isEmpty() {
            return totalMessageCount <= 0 || batches.isEmpty();
        }

        public boolean isExecutable() {
            return status == PlanStatus.COMPLETED && !isEmpty();
        }
    }

    public interface SearchPageCallback {
        void onResult(@Nullable List<TLRPC.Message> messages, boolean notModified, @Nullable String errorText);
    }

    public interface SearchTransport {
        void searchPage(@NonNull TLMethod_messages_search request, @NonNull SearchPageCallback callback);
    }

    public interface PeerResolver {
        TLGen_InputPeer getInputPeer(long dialogId);

        boolean isMonoForum(long dialogId);
    }

    public interface BatchDeleter {
        void deleteBatch(long dialogId, @NonNull ArrayList<Integer> messageIds);
    }

    public interface PlanReadyCallback {
        void onPlanReady(int totalCount, @NonNull Runnable executeDelete);
    }

    private static final class DialogSearchTarget {
        final long dialogId;
        final int replyMessageId;

        DialogSearchTarget(long dialogId, int replyMessageId) {
            this.dialogId = dialogId;
            this.replyMessageId = replyMessageId;
        }
    }

    private SelfHistoryDeletionPlanner() {
    }

    /**
     * Builds a Telegram {@link TLMethod_messages_search} request preserving exact forum topic vs.
     * monoforum peer/flag semantics.
     */
    @NonNull
    public static TLMethod_messages_search buildSearchRequest(
            @NonNull TLGen_InputPeer peer,
            @Nullable TLGen_InputPeer fromId,
            int replyMessageId,
            boolean isMonoForum,
            @Nullable TLGen_InputPeer savedPeerId,
            int offsetId,
            long hash
    ) {
        TLMethod_messages_search req = new TLMethod_messages_search();
        req.peer = peer;
        req.limit = SEARCH_PAGE_LIMIT;
        req.q = "";
        req.offset_id = offsetId;
        req.filter = new TLGen_MessagesFilter_inputMessagesFilterEmpty();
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
     * Executes a completed {@link DeletionPlan}, authorizing {@link GhostState} strictly for the
     * plan's owning {@code account}, each batch's {@code dialogId}, and its exact message IDs.
     * Non-completed or empty plans are strictly no-ops.
     */
    public static void executePlan(@NonNull DeletionPlan plan, @NonNull BatchDeleter deleter) {
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(deleter, "deleter");
        if (!plan.isExecutable()) {
            return;
        }
        for (DialogDeleteBatch batch : plan.batches) {
            for (int msgId : batch.messageIds) {
                GhostState.permitDeleteMessage(plan.account, batch.dialogId, msgId);
            }
            deleter.deleteBatch(batch.dialogId, new ArrayList<>(batch.messageIds));
        }
    }

    /**
     * Synchronously collects a complete {@link DeletionPlan} (primarily for JVM tests). Fails
     * closed (empty non-executable {@link PlanStatus#FAILED} plan) on any error, stalled cursor,
     * interruption, or timeout.
     */
    @NonNull
    public static DeletionPlan collectPlan(
            int account,
            long dialogId,
            int replyMessageId,
            long mergeDialogId,
            int beforeTimestamp,
            @Nullable TLGen_InputPeer fromId,
            @NonNull PeerResolver peerResolver,
            @NonNull SearchTransport transport,
            @Nullable Consumer<String> onSearchError
    ) {
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<DeletionPlan> resultRef = new AtomicReference<>();
        collectPlanAsync(
                account,
                dialogId,
                replyMessageId,
                mergeDialogId,
                beforeTimestamp,
                fromId,
                peerResolver,
                transport,
                () -> true,
                plan -> {
                    if (plan.status == PlanStatus.FAILED && onSearchError != null && plan.errorMessage != null) {
                        onSearchError.accept(plan.errorMessage);
                    }
                    resultRef.set(plan);
                    latch.countDown();
                }
        );
        try {
            if (!latch.await(SYNC_COLLECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                return DeletionPlan.failed(account, "TIMEOUT");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            FileLog.e(e);
            return DeletionPlan.failed(account, "INTERRUPTED");
        }
        DeletionPlan plan = resultRef.get();
        return plan != null ? plan : DeletionPlan.failed(account, "INCOMPLETE");
    }

    /**
     * Non-blocking asynchronous plan collector chaining primary dialog and optional merged dialog
     * pagination sequentially without holding any worker thread in {@code await()}.
     */
    public static void collectPlanAsync(
            int account,
            long dialogId,
            int replyMessageId,
            long mergeDialogId,
            int beforeTimestamp,
            @Nullable TLGen_InputPeer fromId,
            @NonNull PeerResolver peerResolver,
            @NonNull SearchTransport transport,
            @NonNull BooleanSupplier stillValid,
            @NonNull Consumer<DeletionPlan> onFinished
    ) {
        Objects.requireNonNull(peerResolver, "peerResolver");
        Objects.requireNonNull(transport, "transport");
        Objects.requireNonNull(stillValid, "stillValid");
        Objects.requireNonNull(onFinished, "onFinished");

        List<DialogSearchTarget> targets = new ArrayList<>(2);
        targets.add(new DialogSearchTarget(dialogId, replyMessageId));
        if (mergeDialogId != 0L && mergeDialogId != dialogId) {
            targets.add(new DialogSearchTarget(mergeDialogId, 0));
        }

        AtomicBoolean settled = new AtomicBoolean(false);
        List<DialogDeleteBatch> allBatches = new ArrayList<>();
        int[] totalCount = new int[]{0};

        Consumer<DeletionPlan> finishOnce = plan -> {
            if (settled.compareAndSet(false, true)) {
                onFinished.accept(plan);
            }
        };

        collectTargetAtIndex(
                account,
                targets,
                0,
                beforeTimestamp,
                fromId,
                peerResolver,
                transport,
                stillValid,
                settled,
                allBatches,
                totalCount,
                finishOnce
        );
    }

    private static void collectTargetAtIndex(
            int account,
            List<DialogSearchTarget> targets,
            int index,
            int beforeTimestamp,
            @Nullable TLGen_InputPeer fromId,
            PeerResolver peerResolver,
            SearchTransport transport,
            BooleanSupplier stillValid,
            AtomicBoolean settled,
            List<DialogDeleteBatch> allBatches,
            int[] totalCount,
            Consumer<DeletionPlan> finishOnce
    ) {
        if (settled.get()) {
            return;
        }
        if (!stillValid.getAsBoolean()) {
            finishOnce.accept(DeletionPlan.cancelled(account));
            return;
        }
        if (index >= targets.size()) {
            finishOnce.accept(new DeletionPlan(account, allBatches, totalCount[0], PlanStatus.COMPLETED, null));
            return;
        }

        DialogSearchTarget target = targets.get(index);
        TLGen_InputPeer peer = peerResolver.getInputPeer(target.dialogId);
        if (peer == null) {
            finishOnce.accept(DeletionPlan.failed(account, "MISSING_PEER"));
            return;
        }
        boolean isMonoForum = peerResolver.isMonoForum(target.dialogId);
        TLGen_InputPeer savedPeer = (target.replyMessageId != 0 && isMonoForum)
                ? peerResolver.getInputPeer(target.replyMessageId)
                : null;

        Set<Integer> dialogMessageIds = new LinkedHashSet<>();
        paginateDialogAsync(
                account,
                target,
                peer,
                fromId,
                isMonoForum,
                savedPeer,
                beforeTimestamp,
                Integer.MAX_VALUE,
                0L,
                0,
                dialogMessageIds,
                transport,
                stillValid,
                settled,
                () -> {
                    if (!dialogMessageIds.isEmpty()) {
                        ArrayList<Integer> orderedIds = new ArrayList<>(dialogMessageIds);
                        allBatches.addAll(chunkIntoBatches(target.dialogId, orderedIds));
                        totalCount[0] += orderedIds.size();
                    }
                    collectTargetAtIndex(
                            account,
                            targets,
                            index + 1,
                            beforeTimestamp,
                            fromId,
                            peerResolver,
                            transport,
                            stillValid,
                            settled,
                            allBatches,
                            totalCount,
                            finishOnce
                    );
                },
                finishOnce
        );
    }

    private static void paginateDialogAsync(
            int account,
            DialogSearchTarget target,
            TLGen_InputPeer peer,
            @Nullable TLGen_InputPeer fromId,
            boolean isMonoForum,
            @Nullable TLGen_InputPeer savedPeer,
            int beforeTimestamp,
            int offsetId,
            long hash,
            int pageIndex,
            Set<Integer> dialogMessageIds,
            SearchTransport transport,
            BooleanSupplier stillValid,
            AtomicBoolean settled,
            Runnable onDialogCompleted,
            Consumer<DeletionPlan> finishOnce
    ) {
        if (settled.get()) {
            return;
        }
        if (!stillValid.getAsBoolean()) {
            finishOnce.accept(DeletionPlan.cancelled(account));
            return;
        }
        if (pageIndex >= MAX_SEARCH_PAGES_PER_DIALOG) {
            finishOnce.accept(DeletionPlan.failed(account, "PAGINATION_LIMIT_EXCEEDED"));
            return;
        }

        TLMethod_messages_search req = buildSearchRequest(
                peer, fromId, target.replyMessageId, isMonoForum, savedPeer, offsetId, hash);
        AtomicBoolean pageHandled = new AtomicBoolean(false);
        try {
            transport.searchPage(req, (messages, notModified, errorText) -> {
                if (!pageHandled.compareAndSet(false, true) || settled.get()) {
                    return;
                }
                if (!stillValid.getAsBoolean()) {
                    finishOnce.accept(DeletionPlan.cancelled(account));
                    return;
                }
                if (errorText != null) {
                    finishOnce.accept(DeletionPlan.failed(account, errorText));
                    return;
                }
                if (notModified || messages == null || messages.isEmpty()) {
                    onDialogCompleted.run();
                    return;
                }

                int newOffsetId = offsetId;
                List<Integer> pageEligible = new ArrayList<>();
                for (TLRPC.Message message : messages) {
                    if (message == null) {
                        continue;
                    }
                    newOffsetId = Math.min(newOffsetId, message.id);
                    if (isEligibleOutgoingMessage(message, beforeTimestamp)) {
                        pageEligible.add(message.id);
                    }
                }
                if (newOffsetId >= offsetId) {
                    // Server failed to advance pagination cursor: abort whole plan so partial or
                    // duplicated deletions are never armed.
                    finishOnce.accept(DeletionPlan.failed(account, "STALLED_OFFSET"));
                    return;
                }
                dialogMessageIds.addAll(pageEligible);
                paginateDialogAsync(
                        account,
                        target,
                        peer,
                        fromId,
                        isMonoForum,
                        savedPeer,
                        beforeTimestamp,
                        newOffsetId,
                        calcMessagesHash(messages),
                        pageIndex + 1,
                        dialogMessageIds,
                        transport,
                        stillValid,
                        settled,
                        onDialogCompleted,
                        finishOnce
                );
            });
        } catch (RuntimeException e) {
            FileLog.e(e);
            finishOnce.accept(DeletionPlan.failed(account, e.getMessage() != null ? e.getMessage() : "SEARCH_FAILED"));
        }
    }

    /**
     * Async Telegram production entry point starting search on {@link Utilities#globalQueue}
     * without blocking the queue thread and delivering the unified undoable deletion callback on
     * the UI thread only when all dialogs complete cleanly and {@code stillValid} remains true.
     */
    public static void searchAndPlanDeletion(
            int account,
            long dialogId,
            int replyMessageId,
            long mergeDialogId,
            int beforeTimestamp,
            @Nullable BooleanSupplier stillValid,
            @Nullable Consumer<String> onSearchErrorOnUi,
            @Nullable PlanReadyCallback onPlanReadyOnUi
    ) {
        MessagesController messagesController = MessagesController.getInstance(account);
        MessagesStorage messagesStorage = MessagesStorage.getInstance(account);
        ConnectionsManager connectionsManager = ConnectionsManager.getInstance(account);
        UserConfig initialUserConfig = UserConfig.getInstance(account);
        final long expectedUserId = initialUserConfig.getClientUserId();
        if (expectedUserId == 0L || !initialUserConfig.isClientActivated()) {
            return;
        }
        TLGen_InputPeer fromId = MessagesController.getInputPeer(initialUserConfig.getCurrentUser());

        BooleanSupplier effectiveStillValid = () -> {
            UserConfig current = UserConfig.getInstance(account);
            if (!current.isClientActivated() || current.getClientUserId() != expectedUserId) {
                return false;
            }
            return stillValid == null || stillValid.getAsBoolean();
        };

        PeerResolver peerResolver = new PeerResolver() {
            @Override
            public TLGen_InputPeer getInputPeer(long did) {
                return messagesController.getInputPeer(did);
            }

            @Override
            public boolean isMonoForum(long did) {
                return messagesStorage.isMonoForum(DialogObject.getPeerDialogId(messagesController.getInputPeer(did)));
            }
        };

        SearchTransport transport = (req, callback) -> connectionsManager.sendRequest(req, (response, error) -> {
            if (response instanceof TLGen_messages_Messages res) {
                boolean notModified = response instanceof TLGen_messages_Messages_messagesNotModified;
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
                effectiveStillValid,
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
            @Nullable TLGen_InputPeer fromId,
            @NonNull PeerResolver peerResolver,
            @NonNull SearchTransport transport,
            @NonNull BatchDeleter deleter,
            @NonNull Executor backgroundExecutor,
            @NonNull Executor uiExecutor,
            @Nullable Consumer<String> onSearchErrorOnUi,
            @Nullable PlanReadyCallback onPlanReadyOnUi
    ) {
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
                backgroundExecutor,
                uiExecutor,
                () -> true,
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
            @Nullable TLGen_InputPeer fromId,
            @NonNull PeerResolver peerResolver,
            @NonNull SearchTransport transport,
            @NonNull BatchDeleter deleter,
            @NonNull Executor backgroundExecutor,
            @NonNull Executor uiExecutor,
            @NonNull BooleanSupplier stillValid,
            @Nullable Consumer<String> onSearchErrorOnUi,
            @Nullable PlanReadyCallback onPlanReadyOnUi
    ) {
        backgroundExecutor.execute(() -> collectPlanAsync(
                account,
                dialogId,
                replyMessageId,
                mergeDialogId,
                beforeTimestamp,
                fromId,
                peerResolver,
                transport,
                stillValid,
                plan -> uiExecutor.execute(() -> {
                    if (!stillValid.getAsBoolean()) {
                        return;
                    }
                    if (plan.status == PlanStatus.FAILED) {
                        if (onSearchErrorOnUi != null && plan.errorMessage != null && !plan.errorMessage.isEmpty()) {
                            onSearchErrorOnUi.accept(plan.errorMessage);
                        }
                        return;
                    }
                    if (!plan.isExecutable()) {
                        return;
                    }
                    // Single-shot guard + final validity/account-ownership check right before
                    // granting any GhostState deletion permit or invoking BatchDeleter.
                    AtomicBoolean executed = new AtomicBoolean(false);
                    Runnable executeDelete = () -> {
                        if (!executed.compareAndSet(false, true)) {
                            return;
                        }
                        if (!stillValid.getAsBoolean()) {
                            return;
                        }
                        executePlan(plan, deleter);
                    };
                    if (onPlanReadyOnUi != null) {
                        onPlanReadyOnUi.onPlanReady(plan.totalMessageCount, executeDelete);
                    } else {
                        executeDelete.run();
                    }
                })
        ));
    }
}
