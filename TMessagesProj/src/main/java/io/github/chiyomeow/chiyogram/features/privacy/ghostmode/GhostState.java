package io.github.chiyomeow.chiyogram.features.privacy.ghostmode;

import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * Thread-safe, account-scoped runtime permission state for Ghost Mode read packets,
 * user-initiated message deletions, and temporary selection dismissal.
 *
 * <p>Replaces legacy unsynchronized global {@code AyuState} / {@code AyuStateVariable}:
 * one-shot read permissions are strictly bound to the exact outgoing request identity (or
 * exact {@code (accountId, dialogId, messageId)} for secret TTL content reads) with bounded
 * TTL expiration, explicit revocation, and account-logout cleanup so concurrent requests on
 * {@code stageQueue} or other accounts can never steal a permission.
 */
public final class GhostState {

    private static final long READ_PERMIT_TTL_NANOS = TimeUnit.SECONDS.toNanos(30);
    private static final long DELETE_PERMIT_TTL_NANOS = TimeUnit.SECONDS.toNanos(60);
    private static final long HIDE_SELECTION_TTL_NANOS = TimeUnit.SECONDS.toNanos(15);

    private static final Object LOCK = new Object();

    private static final IdentityHashMap<Object, RequestReadPermit> REQUEST_READ_PERMITS = new IdentityHashMap<>();
    private static final Map<MessageScope, Long> CONTENT_READ_PERMITS = new HashMap<>();
    private static final Map<MessageScope, Long> DELETE_PERMITS = new HashMap<>();
    private static final Map<DialogScope, Long> HIDE_SELECTION_FLAGS = new HashMap<>();

    private GhostState() {
    }

    /**
     * Handle for a request-bound one-shot read permission.
     */
    public static final class ReadPermission {
        public final int accountId;
        public final long dialogId;
        private final Object requestIdentity;

        ReadPermission(int accountId, long dialogId, Object requestIdentity) {
            this.accountId = accountId;
            this.dialogId = dialogId;
            this.requestIdentity = requestIdentity;
        }

        public void revoke() {
            revokeReadPermission(requestIdentity);
        }
    }

    private record RequestReadPermit(int accountId, long dialogId, long expiresAtNanos) {
    }

    private record DialogScope(int accountId, long dialogId) {
    }

    private record MessageScope(int accountId, long dialogId, int messageId) {
    }

    /**
     * Grants a one-shot read-packet permission bound strictly to {@code requestIdentity}
     * on {@code (accountId, dialogId)}.
     */
    public static ReadPermission allowReadRequest(int accountId, long dialogId, Object requestIdentity) {
        Objects.requireNonNull(requestIdentity, "requestIdentity");
        long now = System.nanoTime();
        synchronized (LOCK) {
            pruneExpiredLocked(now);
            REQUEST_READ_PERMITS.put(
                    requestIdentity,
                    new RequestReadPermit(accountId, dialogId, now + READ_PERMIT_TTL_NANOS)
            );
        }
        return new ReadPermission(accountId, dialogId, requestIdentity);
    }

    /**
     * Grants a scoped one-shot content-read permission for {@code (accountId, dialogId, messageId)}
     * when the caller delegates request construction to Telegram's {@code markMessageAsRead2}.
     */
    public static void allowReadMessageContent(int accountId, long dialogId, int messageId) {
        if (messageId == 0) {
            return;
        }
        long now = System.nanoTime();
        synchronized (LOCK) {
            pruneExpiredLocked(now);
            CONTENT_READ_PERMITS.put(
                    new MessageScope(accountId, dialogId, messageId),
                    now + READ_PERMIT_TTL_NANOS
            );
        }
    }

    public static void revokeReadPermission(Object requestIdentity) {
        if (requestIdentity == null) {
            return;
        }
        synchronized (LOCK) {
            REQUEST_READ_PERMITS.remove(requestIdentity);
        }
    }

    public static void revokeAllReadPermissions() {
        synchronized (LOCK) {
            REQUEST_READ_PERMITS.clear();
            CONTENT_READ_PERMITS.clear();
        }
    }

    /**
     * Checks and atomically consumes a one-shot read permission matching {@code requestIdentity}
     * on {@code (accountId, dialogId)}.
     */
    public static boolean consumeReadPermission(int accountId, Long dialogId, Object requestIdentity) {
        if (requestIdentity == null) {
            return false;
        }
        long now = System.nanoTime();
        synchronized (LOCK) {
            pruneExpiredLocked(now);
            RequestReadPermit permit = REQUEST_READ_PERMITS.get(requestIdentity);
            if (permit != null) {
                boolean accountMatch = permit.accountId == accountId;
                boolean dialogMatch = permit.dialogId == 0L || dialogId == null || permit.dialogId == dialogId;
                if (accountMatch && dialogMatch && now <= permit.expiresAtNanos) {
                    REQUEST_READ_PERMITS.remove(requestIdentity);
                    return true;
                }
                if (now > permit.expiresAtNanos) {
                    REQUEST_READ_PERMITS.remove(requestIdentity);
                }
            }

            Collection<Integer> contentIds = extractReadContentMessageIds(requestIdentity);
            if (contentIds != null && !contentIds.isEmpty()) {
                Set<Integer> requiredIds = new LinkedHashSet<>();
                for (Integer msgId : contentIds) {
                    if (msgId == null || msgId == 0) {
                        return false;
                    }
                    requiredIds.add(msgId);
                }
                if (requiredIds.isEmpty()) {
                    return false;
                }
                List<MessageScope> matchedScopes = new ArrayList<>(requiredIds.size());
                Set<MessageScope> chosenScopes = new LinkedHashSet<>(requiredIds.size());
                for (Integer msgId : requiredIds) {
                    if (dialogId != null && dialogId != 0L) {
                        MessageScope exact = new MessageScope(accountId, dialogId, msgId);
                        Long expiry = CONTENT_READ_PERMITS.get(exact);
                        if (expiry == null || now > expiry) {
                            return false;
                        }
                        if (chosenScopes.add(exact)) {
                            matchedScopes.add(exact);
                        }
                    } else {
                        // TL_messages_readMessageContents carries no peer/dialogId on the wire;
                        // require an unexpired permit for EVERY message ID in the batch.
                        MessageScope matched = null;
                        for (Map.Entry<MessageScope, Long> entry : CONTENT_READ_PERMITS.entrySet()) {
                            MessageScope scope = entry.getKey();
                            if (scope.accountId == accountId
                                    && scope.messageId == msgId
                                    && now <= entry.getValue()
                                    && !chosenScopes.contains(scope)) {
                                matched = scope;
                                break;
                            }
                        }
                        if (matched == null) {
                            return false;
                        }
                        chosenScopes.add(matched);
                        matchedScopes.add(matched);
                    }
                }
                for (MessageScope scope : matchedScopes) {
                    CONTENT_READ_PERMITS.remove(scope);
                }
                return true;
            }
            return false;
        }
    }

    public static void markHideSelection(int accountId, long dialogId) {
        long now = System.nanoTime();
        synchronized (LOCK) {
            pruneExpiredLocked(now);
            HIDE_SELECTION_FLAGS.put(new DialogScope(accountId, dialogId), now + HIDE_SELECTION_TTL_NANOS);
        }
    }

    public static boolean consumeHideSelection(int accountId, long dialogId) {
        long now = System.nanoTime();
        synchronized (LOCK) {
            pruneExpiredLocked(now);
            Long expiry = HIDE_SELECTION_FLAGS.remove(new DialogScope(accountId, dialogId));
            return expiry != null && now <= expiry;
        }
    }

    public static void permitDeleteMessage(int accountId, long dialogId, int messageId) {
        long now = System.nanoTime();
        synchronized (LOCK) {
            pruneExpiredLocked(now);
            DELETE_PERMITS.put(new MessageScope(accountId, dialogId, messageId), now + DELETE_PERMIT_TTL_NANOS);
        }
    }

    public static boolean isDeletePermitted(int accountId, long dialogId, int messageId) {
        long now = System.nanoTime();
        synchronized (LOCK) {
            Long expiry = DELETE_PERMITS.get(new MessageScope(accountId, dialogId, messageId));
            if (expiry == null) {
                return false;
            }
            if (now > expiry) {
                DELETE_PERMITS.remove(new MessageScope(accountId, dialogId, messageId));
                return false;
            }
            return true;
        }
    }

    public static void messageDeleted(int accountId, long dialogId, int messageId) {
        synchronized (LOCK) {
            DELETE_PERMITS.remove(new MessageScope(accountId, dialogId, messageId));
        }
    }

    /**
     * Resolves the canonical dialog ID for a message deletion permit or verification when an
     * upgraded supergroup contains pre-migration basic-group messages under {@code mergeDialogId}.
     */
    public static long resolveDeleteDialogId(long primaryDialogId, long mergeDialogId, long messagePeerChatId) {
        if (mergeDialogId != 0L && messagePeerChatId != 0L && messagePeerChatId == -mergeDialogId) {
            return mergeDialogId;
        }
        return primaryDialogId;
    }

    /**
     * Resolves the canonical dialog ID for multi-select / {@code ChatActivity} {@code loadIndex}
     * buckets where the merged bucket holds pre-migration {@code mergeDialogId} messages.
     */
    public static long resolveMergedBucketDialogId(long primaryDialogId, long mergeDialogId, boolean isMergedBucket) {
        return (isMergedBucket && mergeDialogId != 0L) ? mergeDialogId : primaryDialogId;
    }

    /**
     * Purges all ephemeral read, delete, and selection permissions belonging to {@code accountId}.
     * Called on account logout.
     */
    public static void clearAccount(int accountId) {
        synchronized (LOCK) {
            REQUEST_READ_PERMITS.entrySet().removeIf(e -> e.getValue().accountId == accountId);
            CONTENT_READ_PERMITS.keySet().removeIf(k -> k.accountId == accountId);
            DELETE_PERMITS.keySet().removeIf(k -> k.accountId == accountId);
            HIDE_SELECTION_FLAGS.keySet().removeIf(k -> k.accountId == accountId);
        }
    }

    public static void resetForTesting() {
        synchronized (LOCK) {
            REQUEST_READ_PERMITS.clear();
            CONTENT_READ_PERMITS.clear();
            DELETE_PERMITS.clear();
            HIDE_SELECTION_FLAGS.clear();
        }
    }

    private static Collection<Integer> extractReadContentMessageIds(Object requestIdentity) {
        if (requestIdentity instanceof TLRPC.TL_messages_readMessageContents req) {
            return req.id;
        }
        if (requestIdentity instanceof TLRPC.TL_channels_readMessageContents req) {
            return req.id;
        }
        return null;
    }

    private static void pruneExpiredLocked(long now) {
        REQUEST_READ_PERMITS.entrySet().removeIf(e -> now > e.getValue().expiresAtNanos);
        CONTENT_READ_PERMITS.entrySet().removeIf(e -> now > e.getValue());
        DELETE_PERMITS.entrySet().removeIf(e -> now > e.getValue());
        HIDE_SELECTION_FLAGS.entrySet().removeIf(e -> now > e.getValue());
    }
}
