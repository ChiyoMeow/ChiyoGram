package io.github.chiyomeow.chiyogram.features.bookmarks;

import org.telegram.messenger.UserConfig;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntToLongFunction;

import io.github.chiyomeow.chiyogram.core.config.ConfigStore;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;

/**
 * Pure-Java per-account message bookmark repository replacing legacy {@code BookmarksHelper.kt}.
 *
 * <p>Hardens legacy edge cases:
 * <ul>
 *     <li>Defers v1→v2 migration and NEVER deletes v1 keys while {@code userId == 0}.</li>
 *     <li>Atomically migrates v1 keys via {@link ConfigStore#edit(java.util.function.Consumer)}.</li>
 *     <li>{@link #invalidateCache()} clears BOTH entry caches and {@code MIGRATED_OWNERS} so
 *         settings backup restores take effect immediately.</li>
 *     <li>{@link #clearAllBookmarks(int)} evicts only that account's cached keys.</li>
 *     <li>Rejects batch additions whose total exceeds {@link #MAX_PER_CHAT} without partial writes.</li>
 * </ul>
 */
public final class BookmarkRepository {

    public static final String KEY_PREFIX = BookmarkConfig.KEY_PREFIX;
    public static final String LEGACY_KEY_PREFIX = BookmarkConfig.LEGACY_KEY_PREFIX;
    public static final String ORPHANED_LEGACY_KEY_PREFIX = BookmarkConfig.ORPHANED_LEGACY_KEY_PREFIX;
    public static final String CURRENT_KEY_PREFIX = BookmarkConfig.CURRENT_KEY_PREFIX;
    public static final int MAX_PER_CHAT = 30;

    private static final int[] EMPTY_IDS = new int[0];

    private static final Object MIGRATION_LOCK = new Object();
    private static final ConcurrentHashMap<String, int[]> CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Integer, Long> MIGRATED_OWNERS = new ConcurrentHashMap<>();

    private BookmarkRepository() {
    }

    /**
     * Clears all in-memory bookmark caches AND v1→v2 migration markers so restored backups
     * are immediately visible on next read.
     */
    public static void invalidateCache() {
        synchronized (MIGRATION_LOCK) {
            CACHE.clear();
            MIGRATED_OWNERS.clear();
        }
    }

    /**
     * Called right before {@code accountId} clears its {@link UserConfig} on user-initiated logout,
     * server-forced logout ({@code ConnectionsManager.onLogout}), or {@code SESSION_REVOKE}.
     *
     * <p>If {@code ownerUserId > 0}, migrates any remaining local slot-indexed v1 bookmarks into
     * {@code nax_bookmarks_v2_<ownerUserId>_*} while slot ownership is still known. If ownership
     * cannot be determined ({@code ownerUserId <= 0}), quarantines remaining active v1 keys for
     * that slot under {@link #ORPHANED_LEGACY_KEY_PREFIX} so raw data is preserved without ever
     * letting a future account reusing {@code accountId} claim them.
     */
    public static void onAccountLogout(int accountId, long ownerUserId) {
        synchronized (MIGRATION_LOCK) {
            if (ownerUserId > 0L) {
                ensureMigrated(accountId, ownerUserId);
            } else {
                quarantineUnownedLegacySlotLocked(accountId);
            }
            MIGRATED_OWNERS.remove(accountId);
        }
    }

    /**
     * Prepares local bookmarks right before exporting a settings backup: migrates every slot
     * whose active owner {@code userId > 0} is known into account-bound {@code v2} keys so newly
     * upgraded users who export before opening bookmarks do not lose them, and returns the count
     * of remaining local {@code v1} entries whose slot owner could not be confirmed (kept intact
     * on device and skipped from export).
     */
    public static int prepareLocalBookmarksForBackupExport(
            IntToLongFunction activeSlotOwnerLookup,
            int maxAccountCount
    ) {
        synchronized (MIGRATION_LOCK) {
            if (activeSlotOwnerLookup != null && maxAccountCount > 0) {
                for (int slot = 0; slot < maxAccountCount; slot++) {
                    long userId = activeSlotOwnerLookup.applyAsLong(slot);
                    if (userId > 0L) {
                        ensureMigrated(slot, userId);
                    }
                }
            }
            int remainingUnownedV1 = 0;
            Map<String, ?> all = ConfigStores.main().getAll();
            if (all != null) {
                for (Map.Entry<String, ?> entry : all.entrySet()) {
                    String key = entry.getKey();
                    Object val = entry.getValue();
                    if (BookmarkConfig.matchesBookmarkKey(key, LEGACY_KEY_PREFIX, true)
                            && val instanceof String s
                            && !s.trim().isEmpty()) {
                        remainingUnownedV1++;
                    }
                }
            }
            return remainingUnownedV1;
        }
    }

    private static void quarantineUnownedLegacySlotLocked(int accountId) {
        if (accountId < 0) {
            return;
        }
        String legacyPrefix = LEGACY_KEY_PREFIX + accountId + "_";
        ConfigStore store = ConfigStores.main();
        Map<String, ?> all = store.getAll();
        List<String> legacyKeys = new ArrayList<>();
        if (all != null) {
            for (String key : all.keySet()) {
                if (key != null && key.startsWith(legacyPrefix)) {
                    legacyKeys.add(key);
                }
            }
        }
        if (legacyKeys.isEmpty()) {
            return;
        }
        String orphanPrefix = ORPHANED_LEGACY_KEY_PREFIX + accountId + "_";
        store.edit(editor -> {
            for (String oldKey : legacyKeys) {
                String dialogPart = oldKey.substring(legacyPrefix.length());
                String raw = store.getString(oldKey, null);
                if (!dialogPart.isEmpty() && raw != null && !raw.trim().isEmpty()) {
                    String orphanKey = orphanPrefix + dialogPart;
                    List<Integer> merged = mergeIds(parseIds(store.getString(orphanKey, null)), parseIds(raw));
                    if (!merged.isEmpty()) {
                        editor.putString(orphanKey, joinIds(merged));
                    }
                }
                editor.remove(oldKey);
            }
        });
        for (String oldKey : legacyKeys) {
            CACHE.remove(oldKey);
        }
    }

    public static boolean isBookmarked(int accountId, long dialogId, int messageId) {
        return isBookmarkedForUser(accountId, resolveUserId(accountId), dialogId, messageId);
    }

    public static int[] getBookmarkedMessageIds(int accountId, long dialogId) {
        return getBookmarkedMessageIdsForUser(accountId, resolveUserId(accountId), dialogId);
    }

    public static boolean areAllBookmarked(int accountId, long dialogId, int[] messageIds) {
        return areAllBookmarkedForUser(accountId, resolveUserId(accountId), dialogId, messageIds);
    }

    public static void clearAllBookmarks(int accountId) {
        clearAllBookmarksForUser(accountId, resolveUserId(accountId));
    }

    public static Map<Long, Integer> getBookmarkedDialogsCounts(int accountId) {
        return getBookmarkedDialogsCountsForUser(accountId, resolveUserId(accountId));
    }

    public static BookmarkToggleResult toggleBookmarks(int accountId, long dialogId, int[] messageIds) {
        return toggleBookmarksForUser(accountId, resolveUserId(accountId), dialogId, messageIds);
    }

    public static boolean removeBookmark(int accountId, long dialogId, int messageId) {
        return removeBookmarks(accountId, dialogId, new int[]{messageId});
    }

    public static boolean removeBookmarks(int accountId, long dialogId, int[] messageIds) {
        return removeBookmarksForUser(accountId, resolveUserId(accountId), dialogId, messageIds);
    }

    public static boolean isBookmarkedForUser(int accountId, long userId, long dialogId, int messageId) {
        if (!BookmarkConfig.SHOW_ADD_TO_BOOKMARK.get() || messageId == 0) {
            return false;
        }
        int[] ids = readIdsForAccount(accountId, userId, dialogId);
        for (int id : ids) {
            if (id == messageId) {
                return true;
            }
        }
        return false;
    }

    public static int[] getBookmarkedMessageIdsForUser(int accountId, long userId, long dialogId) {
        return readIdsForAccount(accountId, userId, dialogId).clone();
    }

    public static boolean areAllBookmarkedForUser(int accountId, long userId, long dialogId, int[] messageIds) {
        if (!BookmarkConfig.SHOW_ADD_TO_BOOKMARK.get()) {
            return false;
        }
        List<Integer> ids = normalizeMessageIds(messageIds);
        if (ids.isEmpty()) {
            return false;
        }
        int[] current = readIdsForAccount(accountId, userId, dialogId);
        if (current.length == 0) {
            return false;
        }
        Set<Integer> currentSet = new HashSet<>(current.length * 2);
        for (int id : current) {
            currentSet.add(id);
        }
        for (int id : ids) {
            if (!currentSet.contains(id)) {
                return false;
            }
        }
        return true;
    }

    public static void clearAllBookmarksForUser(int accountId, long userId) {
        if (userId == 0L) {
            // Never delete v1 keys or mutate another slot when account userId is not yet initialized.
            return;
        }
        String legacyPrefix = LEGACY_KEY_PREFIX + accountId + "_";
        String currentPrefix = CURRENT_KEY_PREFIX + userId + "_";
        synchronized (MIGRATION_LOCK) {
            ConfigStore store = ConfigStores.main();
            List<String> toRemove = new ArrayList<>();
            Map<String, ?> all = store.getAll();
            if (all != null) {
                for (String key : all.keySet()) {
                    if (key != null && (key.startsWith(currentPrefix) || key.startsWith(legacyPrefix))) {
                        toRemove.add(key);
                    }
                }
            }
            if (!toRemove.isEmpty()) {
                store.removeAll(toRemove);
            }
            CACHE.keySet().removeIf(k -> k.startsWith(currentPrefix) || k.startsWith(legacyPrefix));
            MIGRATED_OWNERS.remove(accountId);
        }
    }

    public static Map<Long, Integer> getBookmarkedDialogsCountsForUser(int accountId, long userId) {
        Map<Long, Integer> result = new LinkedHashMap<>();
        ConfigStore store = ConfigStores.main();
        Map<String, ?> all = store.getAll();
        if (all == null || all.isEmpty()) {
            return result;
        }

        String prefix;
        if (userId != 0L) {
            ensureMigrated(accountId, userId);
            all = store.getAll();
            prefix = CURRENT_KEY_PREFIX + userId + "_";
        } else {
            // Read-only view of legacy v1 keys while userId is still 0 (no destructive migration).
            prefix = LEGACY_KEY_PREFIX + accountId + "_";
        }

        if (all == null) {
            return result;
        }
        for (String key : all.keySet()) {
            if (key == null || !key.startsWith(prefix)) {
                continue;
            }
            String dialogPart = key.substring(prefix.length());
            long dialogId;
            try {
                dialogId = Long.parseLong(dialogPart);
            } catch (NumberFormatException ignored) {
                continue;
            }
            int[] ids = getIdsByKey(key);
            if (ids.length > 0) {
                result.put(dialogId, ids.length);
            }
        }
        return result;
    }

    public static BookmarkToggleResult toggleBookmarksForUser(
            int accountId,
            long userId,
            long dialogId,
            int[] messageIds
    ) {
        List<Integer> ids = normalizeMessageIds(messageIds);
        if (ids.isEmpty() || userId == 0L) {
            return BookmarkToggleResult.REMOVED;
        }
        synchronized (MIGRATION_LOCK) {
            ensureMigrated(accountId, userId);
            String key = CURRENT_KEY_PREFIX + userId + "_" + dialogId;
            int[] currentArr = getIdsByKey(key);
            List<Integer> current = new ArrayList<>(currentArr.length + ids.size());
            Set<Integer> currentSet = new HashSet<>(currentArr.length * 2 + 4);
            for (int id : currentArr) {
                current.add(id);
                currentSet.add(id);
            }

            boolean allBookmarked = true;
            for (int id : ids) {
                if (!currentSet.contains(id)) {
                    allBookmarked = false;
                    break;
                }
            }
            if (allBookmarked) {
                Set<Integer> toRemove = new HashSet<>(ids);
                boolean removed = current.removeIf(toRemove::contains);
                if (removed) {
                    persist(key, current);
                }
                return BookmarkToggleResult.REMOVED;
            }

            int missingCount = 0;
            for (int id : ids) {
                if (!currentSet.contains(id)) {
                    missingCount++;
                }
            }
            if (current.size() + missingCount > MAX_PER_CHAT) {
                return BookmarkToggleResult.LIMIT_REACHED;
            }

            for (int id : ids) {
                if (currentSet.add(id)) {
                    current.add(id);
                }
            }
            persist(key, current);
            return BookmarkToggleResult.ADDED;
        }
    }

    public static boolean removeBookmarksForUser(
            int accountId,
            long userId,
            long dialogId,
            int[] messageIds
    ) {
        List<Integer> ids = normalizeMessageIds(messageIds);
        if (ids.isEmpty() || userId == 0L) {
            return false;
        }
        synchronized (MIGRATION_LOCK) {
            ensureMigrated(accountId, userId);
            String key = CURRENT_KEY_PREFIX + userId + "_" + dialogId;
            int[] currentArr = getIdsByKey(key);
            if (currentArr.length == 0) {
                return false;
            }
            List<Integer> current = new ArrayList<>(currentArr.length);
            for (int id : currentArr) {
                current.add(id);
            }
            Set<Integer> toRemove = new HashSet<>(ids);
            boolean removed = current.removeIf(toRemove::contains);
            if (removed) {
                persist(key, current);
            }
            return removed;
        }
    }

    private static int[] readIdsForAccount(int accountId, long userId, long dialogId) {
        if (userId == 0L) {
            // Defer migration while userId == 0; read v1 non-destructively.
            return getIdsByKey(LEGACY_KEY_PREFIX + accountId + "_" + dialogId);
        }
        ensureMigrated(accountId, userId);
        return getIdsByKey(CURRENT_KEY_PREFIX + userId + "_" + dialogId);
    }

    private static void ensureMigrated(int accountId, long userId) {
        if (userId == 0L) {
            return;
        }
        Long previous = MIGRATED_OWNERS.get(accountId);
        if (previous != null && previous == userId) {
            return;
        }
        synchronized (MIGRATION_LOCK) {
            Long rechecked = MIGRATED_OWNERS.get(accountId);
            if (rechecked != null && rechecked == userId) {
                return;
            }

            String legacyPrefix = LEGACY_KEY_PREFIX + accountId + "_";
            ConfigStore store = ConfigStores.main();
            Map<String, ?> all = store.getAll();
            List<String> legacyKeys = new ArrayList<>();
            if (all != null) {
                for (String key : all.keySet()) {
                    if (key != null && key.startsWith(legacyPrefix)) {
                        legacyKeys.add(key);
                    }
                }
            }
            if (legacyKeys.isEmpty()) {
                MIGRATED_OWNERS.put(accountId, userId);
                return;
            }

            String currentPrefix = CURRENT_KEY_PREFIX + userId + "_";
            Map<String, int[]> cacheUpdates = new LinkedHashMap<>();
            store.edit(editor -> {
                for (String oldKey : legacyKeys) {
                    String dialogPart = oldKey.substring(legacyPrefix.length());
                    if (dialogPart.isEmpty()) {
                        editor.remove(oldKey);
                        continue;
                    }
                    String newKey = currentPrefix + dialogPart;
                    List<Integer> merged = mergeIds(getIdsByKey(oldKey), getIdsByKey(newKey));
                    if (merged.isEmpty()) {
                        editor.remove(newKey);
                        cacheUpdates.put(newKey, EMPTY_IDS);
                    } else {
                        editor.putString(newKey, joinIds(merged));
                        cacheUpdates.put(newKey, toIntArray(merged));
                    }
                    editor.remove(oldKey);
                }
            });
            for (String oldKey : legacyKeys) {
                CACHE.remove(oldKey);
            }
            CACHE.putAll(cacheUpdates);
            MIGRATED_OWNERS.put(accountId, userId);
        }
    }

    private static List<Integer> mergeIds(int[] legacy, int[] current) {
        if (legacy.length == 0 && current.length == 0) {
            return new ArrayList<>();
        }
        LinkedHashSet<Integer> ordered = new LinkedHashSet<>(legacy.length + current.length);
        for (int id : legacy) {
            if (id != 0) {
                ordered.add(id);
            }
        }
        for (int id : current) {
            if (id == 0) {
                continue;
            }
            ordered.remove(id);
            ordered.add(id);
        }
        List<Integer> merged = new ArrayList<>(ordered);
        if (merged.size() > MAX_PER_CHAT) {
            return new ArrayList<>(merged.subList(merged.size() - MAX_PER_CHAT, merged.size()));
        }
        return merged;
    }

    private static int[] getIdsByKey(String key) {
        return CACHE.computeIfAbsent(key, k -> parseIds(ConfigStores.main().getString(k, null)));
    }

    private static int[] parseIds(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return EMPTY_IDS;
        }
        List<Integer> result = new ArrayList<>(MAX_PER_CHAT);
        Set<Integer> seen = new HashSet<>(MAX_PER_CHAT * 2);
        String[] parts = raw.split(",");
        for (String part : parts) {
            String trimmed = part.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            int id;
            try {
                id = Integer.parseInt(trimmed);
            } catch (NumberFormatException ignored) {
                continue;
            }
            if (id != 0 && seen.add(id)) {
                result.add(id);
            }
        }
        if (result.isEmpty()) {
            return EMPTY_IDS;
        }
        if (result.size() > MAX_PER_CHAT) {
            result = result.subList(result.size() - MAX_PER_CHAT, result.size());
        }
        return toIntArray(result);
    }

    private static List<Integer> normalizeMessageIds(int[] messageIds) {
        List<Integer> result = new ArrayList<>();
        if (messageIds == null || messageIds.length == 0) {
            return result;
        }
        Set<Integer> seen = new HashSet<>(messageIds.length * 2);
        for (int id : messageIds) {
            if (id != 0 && seen.add(id)) {
                result.add(id);
            }
        }
        return result;
    }

    private static void persist(String key, List<Integer> ids) {
        ConfigStore store = ConfigStores.main();
        if (ids.isEmpty()) {
            store.remove(key);
            CACHE.put(key, EMPTY_IDS);
            return;
        }
        LinkedHashSet<Integer> distinct = new LinkedHashSet<>(ids);
        List<Integer> normalized = new ArrayList<>(distinct);
        if (normalized.size() > MAX_PER_CHAT) {
            normalized = normalized.subList(normalized.size() - MAX_PER_CHAT, normalized.size());
        }
        store.putString(key, joinIds(normalized));
        CACHE.put(key, toIntArray(normalized));
    }

    private static String joinIds(List<Integer> ids) {
        StringBuilder sb = new StringBuilder(ids.size() * 6);
        for (int i = 0; i < ids.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(ids.get(i));
        }
        return sb.toString();
    }

    private static int[] toIntArray(List<Integer> list) {
        int[] out = new int[list.size()];
        for (int i = 0; i < list.size(); i++) {
            out[i] = list.get(i);
        }
        return out;
    }

    private static long resolveUserId(int accountId) {
        try {
            return UserConfig.getInstance(accountId).getClientUserId();
        } catch (Throwable ignore) {
            return 0L;
        }
    }
}
