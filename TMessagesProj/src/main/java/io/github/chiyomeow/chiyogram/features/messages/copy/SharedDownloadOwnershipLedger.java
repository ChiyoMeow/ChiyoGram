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

        OperationOwnership(@NonNull Object operationToken) {
            this.operationToken = operationToken;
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
     * attached to {@code operationToken} for {@code fileName}.
     */
    public synchronized void recordCopyLoad(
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
     * Snapshots and detaches all copy listeners bound to the exact {@code operationToken} when it
     * reaches a terminal completion or failure state. Returns an empty list if {@code operationToken}
     * is stale or has already been superseded by a newer operation for {@code fileName}.
     */
    @NonNull
    public synchronized java.util.List<CopyLoadListener> takeCopyListenersForTerminalOperation(
            @Nullable String fileName,
            @Nullable Object operationToken
    ) {
        if (fileName == null || operationToken == null) {
            return Collections.emptyList();
        }
        OperationOwnership entry = ownershipByFile.get(fileName);
        if (entry == null || entry.operationToken != operationToken || entry.copyListeners.isEmpty()) {
            return Collections.emptyList();
        }
        java.util.List<CopyLoadListener> snapshot = new java.util.ArrayList<>(entry.copyListeners.values());
        entry.copyListeners.clear();
        entry.copyConsumers.clear();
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
        if (fileName == null || removedOperationToken == null) {
            return Collections.emptyList();
        }
        OperationOwnership entry = ownershipByFile.get(fileName);
        if (entry == null || entry.operationToken != removedOperationToken) {
            return Collections.emptyList();
        }
        ownershipByFile.remove(fileName);
        if (entry.copyListeners.isEmpty()) {
            return Collections.emptyList();
        }
        return new java.util.ArrayList<>(entry.copyListeners.values());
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
