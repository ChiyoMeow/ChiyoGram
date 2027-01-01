package io.github.chiyomeow.chiyogram.features.filters;

import androidx.annotation.Nullable;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Multi-account, single-vs-album isolated LRU verdict cache for regex message filtering.
 *
 * <p>Prevents three classes of legacy cache pollution:
 * <ol>
 *     <li>Cross-account contamination when two accounts share the same {@code (dialogId, msgId)}.</li>
 *     <li>Single-message vs grouped-album contamination when {@code NotificationsController} or
 *         {@code DownloadController} queries a single message before {@code ChatActivity} queries
 *         the full album containing a filtered sibling caption.</li>
 *     <li>Stale album verdicts when one sibling message in an album is edited.</li>
 * </ol>
 */
public final class FilterCache {

    public static final int DEFAULT_PER_DIALOG_LIMIT = 1000;

    private record AccountDialogKey(int accountId, long dialogId) {
    }

    private final int perDialogLimit;
    private final ConcurrentHashMap<AccountDialogKey, DialogBucket> buckets = new ConcurrentHashMap<>();

    public FilterCache() {
        this(DEFAULT_PER_DIALOG_LIMIT);
    }

    public FilterCache(int perDialogLimit) {
        if (perDialogLimit <= 0) {
            throw new IllegalArgumentException("perDialogLimit must be positive: " + perDialogLimit);
        }
        this.perDialogLimit = perDialogLimit;
    }

    @Nullable
    public Boolean getSingle(int accountId, long dialogId, int msgId) {
        DialogBucket bucket = buckets.get(new AccountDialogKey(accountId, dialogId));
        return bucket != null ? bucket.getSingle(msgId) : null;
    }

    public void putSingle(int accountId, long dialogId, int msgId, boolean filtered) {
        DialogBucket bucket = buckets.computeIfAbsent(
                new AccountDialogKey(accountId, dialogId), k -> new DialogBucket(perDialogLimit));
        bucket.putSingle(msgId, filtered);
    }

    @Nullable
    public Boolean getAlbum(int accountId, long dialogId, int[] memberMsgIds) {
        int[] normalized = normalizeMemberIds(memberMsgIds);
        if (normalized.length == 0) {
            return null;
        }
        DialogBucket bucket = buckets.get(new AccountDialogKey(accountId, dialogId));
        return bucket != null ? bucket.getAlbum(buildSignature(normalized)) : null;
    }

    public void putAlbum(int accountId, long dialogId, int[] memberMsgIds, boolean filtered) {
        int[] normalized = normalizeMemberIds(memberMsgIds);
        if (normalized.length == 0) {
            return;
        }
        DialogBucket bucket = buckets.computeIfAbsent(
                new AccountDialogKey(accountId, dialogId), k -> new DialogBucket(perDialogLimit));
        bucket.putAlbum(buildSignature(normalized), normalized, filtered);
    }

    /**
     * Evicts the single-message entry for {@code msgId} AND every album verdict that includes
     * {@code msgId} within {@code (accountId, dialogId)}.
     */
    public void invalidateMessage(int accountId, long dialogId, int msgId) {
        DialogBucket bucket = buckets.get(new AccountDialogKey(accountId, dialogId));
        if (bucket != null) {
            bucket.invalidateMessage(msgId);
        }
    }

    /**
     * Evicts single and album verdicts referencing {@code msgId} in {@code dialogId} across all accounts.
     */
    public void invalidateMessageAllAccounts(long dialogId, int msgId) {
        for (Map.Entry<AccountDialogKey, DialogBucket> entry : buckets.entrySet()) {
            if (entry.getKey().dialogId() == dialogId) {
                entry.getValue().invalidateMessage(msgId);
            }
        }
    }

    public void invalidateDialogAllAccounts(long dialogId) {
        buckets.keySet().removeIf(key -> key.dialogId() == dialogId);
    }

    public void clearAccount(int accountId) {
        buckets.keySet().removeIf(key -> key.accountId() == accountId);
    }

    public void clearAll() {
        buckets.clear();
    }

    static int[] normalizeMemberIds(@Nullable int[] memberMsgIds) {
        if (memberMsgIds == null || memberMsgIds.length == 0) {
            return new int[0];
        }
        int[] sorted = Arrays.copyOf(memberMsgIds, memberMsgIds.length);
        Arrays.sort(sorted);
        int uniqueCount = 1;
        for (int i = 1; i < sorted.length; i++) {
            if (sorted[i] != sorted[i - 1]) {
                sorted[uniqueCount++] = sorted[i];
            }
        }
        return uniqueCount == sorted.length ? sorted : Arrays.copyOf(sorted, uniqueCount);
    }

    static String buildSignature(int[] sortedUniqueIds) {
        StringBuilder sb = new StringBuilder(sortedUniqueIds.length * 6);
        for (int i = 0; i < sortedUniqueIds.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(sortedUniqueIds[i]);
        }
        return sb.toString();
    }

    private static final class DialogBucket {
        private final LinkedHashMap<Integer, Boolean> singleEntries;
        private final LinkedHashMap<String, Boolean> albumEntries;
        private final HashMap<String, int[]> membersByAlbum = new HashMap<>();
        private final HashMap<Integer, Set<String>> albumsByMember = new HashMap<>();

        DialogBucket(int limit) {
            this.singleEntries = new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Integer, Boolean> eldest) {
                    return size() > limit;
                }
            };
            this.albumEntries = new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
                    if (size() > limit) {
                        unlinkAlbumLocked(eldest.getKey());
                        return true;
                    }
                    return false;
                }
            };
        }

        @Nullable
        synchronized Boolean getSingle(int msgId) {
            return singleEntries.get(msgId);
        }

        synchronized void putSingle(int msgId, boolean filtered) {
            singleEntries.put(msgId, filtered);
        }

        @Nullable
        synchronized Boolean getAlbum(String signature) {
            return albumEntries.get(signature);
        }

        synchronized void putAlbum(String signature, int[] memberIds, boolean filtered) {
            albumEntries.put(signature, filtered);
            membersByAlbum.put(signature, memberIds);
            for (int memberId : memberIds) {
                albumsByMember.computeIfAbsent(memberId, k -> new HashSet<>()).add(signature);
            }
        }

        synchronized void invalidateMessage(int msgId) {
            singleEntries.remove(msgId);
            Set<String> affectedAlbums = albumsByMember.remove(msgId);
            if (affectedAlbums != null) {
                for (String signature : new HashSet<>(affectedAlbums)) {
                    albumEntries.remove(signature);
                    unlinkAlbumLocked(signature);
                }
            }
        }

        private void unlinkAlbumLocked(String signature) {
            int[] members = membersByAlbum.remove(signature);
            if (members == null) {
                return;
            }
            for (int memberId : members) {
                Set<String> set = albumsByMember.get(memberId);
                if (set != null) {
                    set.remove(signature);
                    if (set.isEmpty()) {
                        albumsByMember.remove(memberId);
                    }
                }
            }
        }
    }
}
