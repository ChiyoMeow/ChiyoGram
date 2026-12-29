package io.github.chiyomeow.chiyogram.features.media.transcribe;

import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Unified per-message operation-identity tracker shared across all transcription routes
 * (third-party AI, on-device local ASR, Telegram cloud, and transcript translation).
 *
 * <p>Every newly started transcription on a message key claims a unique monotonic token that
 * supersedes any prior route on that key. Stale cancellation, failure, or delayed completion
 * callbacks from an earlier route fail {@link #isCurrent(Object, long)} /
 * {@link #releaseIfCurrent(Object, long)} and therefore cannot clear a replacement route's
 * loading state, overwrite storage, or dispatch conflicting UI updates.
 */
public final class TranscribeOperationTracker<K> {

    public enum RouteKind {
        THIRD_PARTY_AI,
        LOCAL_ON_DEVICE,
        TELEGRAM_CLOUD,
        TRANSLATE_TRANSCRIPT
    }

    public record ActiveOperation(long token, int accountId, long expectedUserId, RouteKind routeKind) {
    }

    private final AtomicLong nextToken = new AtomicLong(1L);
    private final ConcurrentHashMap<K, ActiveOperation> activeByKey = new ConcurrentHashMap<>();

    public long claim(K key, int accountId, long expectedUserId, RouteKind routeKind) {
        if (key == null) {
            return 0L;
        }
        long token = nextToken.getAndIncrement();
        activeByKey.put(key, new ActiveOperation(token, accountId, expectedUserId, routeKind));
        return token;
    }

    public boolean isCurrent(K key, long token) {
        if (key == null || token <= 0L) {
            return false;
        }
        ActiveOperation current = activeByKey.get(key);
        return current != null && current.token() == token;
    }

    public boolean isCurrentForOwner(K key, long token, int accountId, long currentActiveUserId) {
        if (key == null || token <= 0L || accountId < 0 || currentActiveUserId <= 0L) {
            return false;
        }
        ActiveOperation current = activeByKey.get(key);
        return current != null
                && current.token() == token
                && current.accountId() == accountId
                && current.expectedUserId() == currentActiveUserId;
    }

    public boolean releaseIfCurrent(K key, long token) {
        if (key == null || token <= 0L) {
            return false;
        }
        final boolean[] removed = new boolean[]{false};
        activeByKey.computeIfPresent(key, (k, existing) -> {
            if (existing.token() == token) {
                removed[0] = true;
                return null;
            }
            return existing;
        });
        return removed[0];
    }

    public void clearKey(K key) {
        if (key != null) {
            activeByKey.remove(key);
        }
    }

    public void clearAccount(int accountId) {
        Iterator<Map.Entry<K, ActiveOperation>> it = activeByKey.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<K, ActiveOperation> entry = it.next();
            ActiveOperation op = entry.getValue();
            if (op != null && op.accountId() == accountId) {
                it.remove();
            }
        }
    }

    public boolean isActive(K key) {
        return key != null && activeByKey.containsKey(key);
    }

    public ActiveOperation getActive(K key) {
        return key != null ? activeByKey.get(key) : null;
    }
}
