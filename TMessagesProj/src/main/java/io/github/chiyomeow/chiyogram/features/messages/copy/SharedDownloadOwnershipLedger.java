package io.github.chiyomeow.chiyogram.features.messages.copy;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Single-queue, operation-instance-scoped ownership ledger preventing copy-send cancellation from
 * aborting a {@code FileLoadOperation} shared with video streaming, regular downloads, or other
 * copy sessions — regardless of which consumer started first.
 *
 * <p>Intended to be invoked serially on {@code FileLoader}'s {@code fileLoaderQueue} (and
 * additionally {@code synchronized} for safe cross-thread inspection).
 *
 * <p>Key invariants:
 * <ul>
 *   <li>Every entry is bound to an exact {@code operationToken} instance ({@code ==}) so a stale
 *       cancel for an old operation can never cancel a newer operation created for the same
 *       {@code fileName}.</li>
 *   <li>Any non-copy load ({@code loadFile}, {@code startVideoStream}, {@code loadStreamFile})
 *       latches {@code hasExternalConsumer = true} idempotently on that operation instance, avoiding
 *       refcount drift from repeated {@code loadStreamFile} calls during seeking or re-buffering.</li>
 *   <li>When exclusive copy ownership cannot be proven, cancelling a copy consumer returns
 *       {@code false} so the caller detaches only its own observer without touching the live
 *       {@code FileLoadOperation} or {@code loadOperationPathsUI}.</li>
 * </ul>
 */
public final class SharedDownloadOwnershipLedger {

    /**
     * Operation-instance-scoped terminal event listener for copy-send sessions. Callbacks are
     * dispatched ONLY when the exact {@code operationToken} that this consumer attached to
     * finishes, fails, or is cancelled externally — never for a stale/cancelled prior operation.
     */
    public interface CopyLoadListener {
        default void onOperationBound(@NonNull String fileName, @NonNull Object operationToken) {
        }

        void onOperationLoaded(@NonNull String fileName, @NonNull Object operationToken, @Nullable String loadedFilePath);

        void onOperationFailed(@NonNull String fileName, @NonNull Object operationToken, int reason);
    }

    private static final class OperationOwnership {
        final Object operationToken;
        final Set<Object> copyConsumers = Collections.newSetFromMap(new IdentityHashMap<>());
        final Set<Object> copyUiTokens = Collections.newSetFromMap(new IdentityHashMap<>());
        final Map<Object, CopyLoadListener> copyListeners = new IdentityHashMap<>();
        boolean hasExternalConsumer;
        boolean terminal;
        boolean terminalLoaded;
        @Nullable
        String terminalLoadedPath;
        int terminalFailReason;

        OperationOwnership(@NonNull Object operationToken) {
            this.operationToken = operationToken;
        }
    }

    /**
     * Latched terminal outcome of an operation that already completed or failed before its active
     * entry left the lookup map.
     */
    public static final class TerminalOutcome {
        public final boolean loaded;
        @Nullable
        public final String loadedFilePath;
        public final int failReason;

        private TerminalOutcome(boolean loaded, @Nullable String loadedFilePath, int failReason) {
            this.loaded = loaded;
            this.loadedFilePath = loadedFilePath;
            this.failReason = failReason;
        }

        @NonNull
        public static TerminalOutcome loaded(@Nullable String loadedFilePath) {
            return new TerminalOutcome(true, loadedFilePath, 0);
        }

        @NonNull
        public static TerminalOutcome failed(int failReason) {
            return new TerminalOutcome(false, null, failReason);
        }
    }

    /**
     * Outcome returned by {@link #releaseCopyConsumerAndCheckExclusiveCancel}.
     */
    public static final class CancelDecision {
        public final boolean shouldCancelOperation;
        @NonNull
        public final java.util.List<Object> copyUiTokensToRemove;

        private CancelDecision(boolean shouldCancelOperation, @NonNull java.util.List<Object> copyUiTokensToRemove) {
            this.shouldCancelOperation = shouldCancelOperation;
            this.copyUiTokensToRemove = copyUiTokensToRemove;
        }

        public static CancelDecision detachOnly() {
            return new CancelDecision(false, Collections.emptyList());
        }

        public static CancelDecision cancelExclusive(@NonNull java.util.List<Object> copyUiTokensToRemove) {
            return new CancelDecision(true, copyUiTokensToRemove);
        }
    }

    private final Map<String, OperationOwnership> ownershipByFile = new HashMap<>();

    /**
     * Records a copy-session consumer attached to {@code operationToken} for {@code fileName}.
     */
    public synchronized void recordCopyLoad(
            @NonNull String fileName,
            @NonNull Object operationToken,
            @NonNull Object copyConsumerToken,
            @Nullable Object copyUiToken,
            boolean operationAlreadyHasStream
    ) {
        recordCopyLoad(fileName, operationToken, copyConsumerToken, copyUiToken, operationAlreadyHasStream, null);
    }

    /**
     * Records a copy-session consumer and optional operation-bound {@link CopyLoadListener}
     * attached to {@code operationToken} for {@code fileName}. If {@code operationToken} has
     * ALREADY reached a terminal state before being removed, does NOT strand the listener and
     * immediately delivers the latched outcome outside the ledger lock.
     */
    public void recordCopyLoad(
            @NonNull String fileName,
            @NonNull Object operationToken,
            @NonNull Object copyConsumerToken,
            @Nullable Object copyUiToken,
            boolean operationAlreadyHasStream,
            @Nullable CopyLoadListener copyLoadListener
    ) {
        TerminalOutcome alreadyTerminal = recordCopyLoadOrGetTerminalOutcome(
                fileName,
                operationToken,
                copyConsumerToken,
                copyUiToken,
                operationAlreadyHasStream,
                copyLoadListener
        );
        if (alreadyTerminal != null && copyLoadListener != null) {
            copyLoadListener.onOperationBound(fileName, operationToken);
            if (alreadyTerminal.loaded) {
                copyLoadListener.onOperationLoaded(fileName, operationToken, alreadyTerminal.loadedFilePath);
            } else {
                copyLoadListener.onOperationFailed(fileName, operationToken, alreadyTerminal.failReason);
            }
        }
    }

    /**
     * Atomically attaches a copy consumer to {@code operationToken} if still live, or returns the
     * latched {@link TerminalOutcome} if {@code operationToken} has already terminated.
     */
    @Nullable
    public synchronized TerminalOutcome recordCopyLoadOrGetTerminalOutcome(
            @NonNull String fileName,
            @NonNull Object operationToken,
            @NonNull Object copyConsumerToken,
            @Nullable Object copyUiToken,
            boolean operationAlreadyHasStream,
            @Nullable CopyLoadListener copyLoadListener
    ) {
        Objects.requireNonNull(fileName, "fileName");
        Objects.requireNonNull(operationToken, "operationToken");
        Objects.requireNonNull(copyConsumerToken, "copyConsumerToken");

        OperationOwnership entry = getOrCreateForOperationLocked(fileName, operationToken);
        if (entry.terminal) {
            return entry.terminalLoaded
                    ? TerminalOutcome.loaded(entry.terminalLoadedPath)
                    : TerminalOutcome.failed(entry.terminalFailReason);
        }
        entry.copyConsumers.add(copyConsumerToken);
        if (copyUiToken != null) {
            entry.copyUiTokens.add(copyUiToken);
        }
        if (copyLoadListener != null) {
            entry.copyListeners.put(copyConsumerToken, copyLoadListener);
        }
        if (operationAlreadyHasStream) {
            entry.hasExternalConsumer = true;
        }
        return null;
    }

    /**
     * Records that a non-copy consumer (video streaming, regular chat download, image/sticker
     * loader) started or joined {@code operationToken} for {@code fileName}. Idempotent across
     * repeated {@code loadStreamFile} calls.
     */
    public synchronized void recordExternalLoad(
            @NonNull String fileName,
            @NonNull Object operationToken
    ) {
        Objects.requireNonNull(fileName, "fileName");
        Objects.requireNonNull(operationToken, "operationToken");

        OperationOwnership entry = getOrCreateForOperationLocked(fileName, operationToken);
        entry.hasExternalConsumer = true;
    }

    /**
     * Releases {@code copyConsumerToken} when a copy session cancels or aborts and determines
     * whether {@code currentOperationToken} is proven to be exclusively owned by this copy
     * consumer.
     */
    @NonNull
    public synchronized CancelDecision releaseCopyConsumerAndCheckExclusiveCancel(
            @NonNull String fileName,
            @Nullable Object currentOperationToken,
            @NonNull Object copyConsumerToken,
            boolean operationHasActiveStream
    ) {
        Objects.requireNonNull(fileName, "fileName");
        Objects.requireNonNull(copyConsumerToken, "copyConsumerToken");

        OperationOwnership entry = ownershipByFile.get(fileName);
        if (entry == null) {
            return CancelDecision.detachOnly();
        }
        boolean wasCopyConsumer = entry.copyConsumers.remove(copyConsumerToken);
        entry.copyListeners.remove(copyConsumerToken);
        if (operationHasActiveStream) {
            entry.hasExternalConsumer = true;
        }
        if (currentOperationToken == null
                || entry.operationToken != currentOperationToken
                || !wasCopyConsumer
                || !entry.copyConsumers.isEmpty()
                || entry.hasExternalConsumer) {
            return CancelDecision.detachOnly();
        }
        ownershipByFile.remove(fileName);
        return CancelDecision.cancelExclusive(new java.util.ArrayList<>(entry.copyUiTokens));
    }

    /**
     * Releases {@code copyConsumerToken} without cancelling when the copy session completed or
     * reconciled cleanly.
     */
    public synchronized void releaseCopyConsumerWithoutCancel(
            @NonNull String fileName,
            @NonNull Object copyConsumerToken
    ) {
        Objects.requireNonNull(fileName, "fileName");
        Objects.requireNonNull(copyConsumerToken, "copyConsumerToken");

        OperationOwnership entry = ownershipByFile.get(fileName);
        if (entry == null) {
            return;
        }
        entry.copyConsumers.remove(copyConsumerToken);
        entry.copyListeners.remove(copyConsumerToken);
        if (entry.copyConsumers.isEmpty() && !entry.hasExternalConsumer) {
            ownershipByFile.remove(fileName);
        }
    }

    /**
     * Atomically marks {@code operationToken} as successfully completed, latches
     * {@code loadedFilePath} for any late-joining copy consumer before removal, and returns all
     * currently attached copy listeners.
     */
    @NonNull
    public synchronized java.util.List<CopyLoadListener> completeOperationAndTakeListeners(
            @Nullable String fileName,
            @Nullable Object operationToken,
            @Nullable String loadedFilePath
    ) {
        return markTerminalAndTakeListenersLocked(fileName, operationToken, true, loadedFilePath, 0, false);
    }

    /**
     * Atomically marks {@code operationToken} as failed, latches {@code reason} for any
     * late-joining copy consumer before removal, and returns all currently attached copy listeners.
     */
    @NonNull
    public synchronized java.util.List<CopyLoadListener> failOperationAndTakeListeners(
            @Nullable String fileName,
            @Nullable Object operationToken,
            int reason
    ) {
        return markTerminalAndTakeListenersLocked(fileName, operationToken, false, null, reason, false);
    }

    /**
     * Atomically marks {@code operationToken} terminal, removes its active ownership entry, and
     * returns all attached copy listeners — designed for single-queue terminal handling on
     * {@code fileLoaderQueue} alongside {@code loadOperationPaths.remove(fileName, operation)}.
     */
    @NonNull
    public synchronized java.util.List<CopyLoadListener> finishOperationAndRemove(
            @Nullable String fileName,
            @Nullable Object operationToken,
            boolean loaded,
            @Nullable String loadedFilePath,
            int failReason
    ) {
        return markTerminalAndTakeListenersLocked(fileName, operationToken, loaded, loadedFilePath, failReason, true);
    }

    /**
     * Snapshots and detaches all copy listeners bound to the exact {@code operationToken} when it
     * reaches a terminal completion or failure state, latching the entry as terminal so no later
     * attachment can silently hang.
     */
    @NonNull
    public synchronized java.util.List<CopyLoadListener> takeCopyListenersForTerminalOperation(
            @Nullable String fileName,
            @Nullable Object operationToken
    ) {
        return markTerminalAndTakeListenersLocked(fileName, operationToken, false, null, 0, false);
    }

    @NonNull
    private java.util.List<CopyLoadListener> markTerminalAndTakeListenersLocked(
            @Nullable String fileName,
            @Nullable Object operationToken,
            boolean loaded,
            @Nullable String loadedFilePath,
            int failReason,
            boolean removeEntry
    ) {
        if (fileName == null || operationToken == null) {
            return Collections.emptyList();
        }
        OperationOwnership entry = ownershipByFile.get(fileName);
        if (entry == null || entry.operationToken != operationToken) {
            return Collections.emptyList();
        }
        if (entry.terminal) {
            if (removeEntry) {
                ownershipByFile.remove(fileName);
            }
            return Collections.emptyList();
        }
        entry.terminal = true;
        entry.terminalLoaded = loaded;
        entry.terminalLoadedPath = loadedFilePath;
        entry.terminalFailReason = failReason;
        java.util.List<CopyLoadListener> snapshot = entry.copyListeners.isEmpty()
                ? Collections.emptyList()
                : new java.util.ArrayList<>(entry.copyListeners.values());
        entry.copyListeners.clear();
        entry.copyConsumers.clear();
        if (removeEntry) {
            ownershipByFile.remove(fileName);
        }
        return snapshot;
    }

    /**
     * Atomically snapshots all copy listeners bound to {@code removedOperationToken} and removes
     * the ownership entry when {@code removedOperationToken} is cancelled or removed. Ignores stale
     * calls if a newer operation instance already owns {@code fileName}.
     */
    @NonNull
    public synchronized java.util.List<CopyLoadListener> takeCopyListenersAndRemoveOperation(
            @Nullable String fileName,
            @Nullable Object removedOperationToken
    ) {
        return markTerminalAndTakeListenersLocked(fileName, removedOperationToken, false, null, 1, true);
    }

    /**
     * Cleans up ownership tracking when {@code removedOperationToken} leaves
     * {@code loadOperationPaths} (completion, failure, or external cancellation). Ignores stale
     * callbacks if a newer operation instance already owns {@code fileName}.
     */
    public synchronized void onOperationRemoved(
            @Nullable String fileName,
            @Nullable Object removedOperationToken
    ) {
        if (fileName == null || removedOperationToken == null) {
            return;
        }
        OperationOwnership entry = ownershipByFile.get(fileName);
        if (entry != null && entry.operationToken == removedOperationToken) {
            ownershipByFile.remove(fileName);
        }
    }

    public synchronized int getTrackedFileCount() {
        return ownershipByFile.size();
    }

    public synchronized boolean hasExternalConsumer(@NonNull String fileName) {
        OperationOwnership entry = ownershipByFile.get(fileName);
        return entry != null && entry.hasExternalConsumer;
    }

    public synchronized int getCopyConsumerCount(@NonNull String fileName) {
        OperationOwnership entry = ownershipByFile.get(fileName);
        return entry != null ? entry.copyConsumers.size() : 0;
    }

    @NonNull
    private OperationOwnership getOrCreateForOperationLocked(
            @NonNull String fileName,
            @NonNull Object operationToken
    ) {
        OperationOwnership existing = ownershipByFile.get(fileName);
        if (existing != null && existing.operationToken == operationToken) {
            return existing;
        }
        OperationOwnership created = new OperationOwnership(operationToken);
        ownershipByFile.put(fileName, created);
        return created;
    }
}
