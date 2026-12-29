package io.github.chiyomeow.chiyogram.features.privacy.exclusions;

import android.os.Looper;

import org.telegram.messenger.DialogObject;
import org.telegram.messenger.DispatchQueue2;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStore;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.core.config.ConfigValueType;
import io.github.chiyomeow.chiyogram.features.privacy.ghostmode.GhostModePreferences;

/**
 * Account-isolated deleted-message exclusion preferences and save-eligibility evaluation.
 *
 * <p>Uses versioned {@code saveDeletedExclusion_v2_<userId>_<dialogId>} keys to prevent
 * cross-account leakage and user/group/secret dialog ID collisions, with read-only fallback
 * to legacy {@code saveDeletedExclusion_<absId>} keys and explicit {@code false} v2 overrides.
 */
public final class SaveDeletedPreferences {

    public static final String LEGACY_EXCLUSION_PREFIX = "saveDeletedExclusion_";
    public static final String EXCLUSION_V2_PREFIX = "saveDeletedExclusion_v2_";
    public static final String MIGRATED_TO_V2_PREFIX = "saveDeletedMigratedTo_v2_";
    public static final String MIGRATED_FROM_V2_PREFIX = "saveDeletedMigratedFrom_v2_";

    private static final long ENCRYPTED_DIALOG_FLAG = 0x4000000000000000L;
    private static final long ENCRYPTED_SIGN_MASK = 0x8000000000000000L;
    private static final long ENCRYPTED_CHAT_ID_MASK = 0x00000000ffffffffL;

    private static final Object WRITE_LOCK = new Object();
    private static final AtomicLong CACHE_EPOCH = new AtomicLong(0L);
    private static final ConcurrentHashMap<String, Boolean> CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Long> LINK_CACHE = new ConcurrentHashMap<>();

    private static final ConfigRegistry.DynamicKeyRule RULE_LEGACY_SAVE = new ConfigRegistry.DynamicKeyRule(
            ConfigStores.STORE_MAIN,
            "saveDeletedExclusion",
            key -> GhostModePreferences.matchesNonNegativeLongSuffix(key, LEGACY_EXCLUSION_PREFIX),
            ConfigValueType.BOOLEAN,
            BackupPolicy.NORMAL,
            ConfigScope.USER_DIALOG
    );
    private static final ConfigRegistry.DynamicKeyRule RULE_V2_SAVE = new ConfigRegistry.DynamicKeyRule(
            ConfigStores.STORE_MAIN,
            "saveDeletedExclusionV2",
            key -> GhostModePreferences.matchesVersionedAccountDialogKey(key, EXCLUSION_V2_PREFIX),
            ConfigValueType.BOOLEAN,
            BackupPolicy.NORMAL,
            ConfigScope.USER_DIALOG
    );
    private static final ConfigRegistry.DynamicKeyRule RULE_V2_MIGRATED_TO = new ConfigRegistry.DynamicKeyRule(
            ConfigStores.STORE_MAIN,
            "saveDeletedMigratedToV2",
            key -> GhostModePreferences.matchesVersionedAccountDialogKey(key, MIGRATED_TO_V2_PREFIX),
            ConfigValueType.LONG,
            BackupPolicy.NORMAL,
            ConfigScope.USER_DIALOG
    );
    private static final ConfigRegistry.DynamicKeyRule RULE_V2_MIGRATED_FROM = new ConfigRegistry.DynamicKeyRule(
            ConfigStores.STORE_MAIN,
            "saveDeletedMigratedFromV2",
            key -> GhostModePreferences.matchesVersionedAccountDialogKey(key, MIGRATED_FROM_V2_PREFIX),
            ConfigValueType.LONG,
            BackupPolicy.NORMAL,
            ConfigScope.USER_DIALOG
    );

    static {
        registerDynamicRules();
    }

    private SaveDeletedPreferences() {
    }

    public static void registerDynamicRules() {
        ConfigRegistry.registerDynamicRule(RULE_LEGACY_SAVE);
        ConfigRegistry.registerDynamicRule(RULE_V2_SAVE);
        ConfigRegistry.registerDynamicRule(RULE_V2_MIGRATED_TO);
        ConfigRegistry.registerDynamicRule(RULE_V2_MIGRATED_FROM);
    }

    public static void invalidateCache() {
        synchronized (WRITE_LOCK) {
            CACHE_EPOCH.incrementAndGet();
            CACHE.clear();
            LINK_CACHE.clear();
        }
    }

    public static void preloadAsync() {
        Utilities.stageQueue.postRunnable(() -> ConfigStores.main().getAll());
    }

    public static String v2Key(long accountUserId, long dialogId) {
        return EXCLUSION_V2_PREFIX + accountUserId + "_" + dialogId;
    }

    public static String migratedToKey(long accountUserId, long basicGroupDialogId) {
        return MIGRATED_TO_V2_PREFIX + accountUserId + "_" + basicGroupDialogId;
    }

    public static String migratedFromKey(long accountUserId, long supergroupDialogId) {
        return MIGRATED_FROM_V2_PREFIX + accountUserId + "_" + supergroupDialogId;
    }

    public static boolean isExcluded(int accountId, long dialogId) {
        return isExcludedForDialog(accountId, resolveUserId(accountId), dialogId);
    }

    public static void setExcluded(int accountId, long dialogId, boolean excluded) {
        long accountUserId = resolveUserId(accountId);
        MigratedPair livePair = resolveLiveMigratedPair(accountId, dialogId);
        if (livePair != null) {
            recordMigratedDialogLink(accountUserId, livePair.basicGroupDialogId, livePair.supergroupDialogId);
            long linked = livePair.otherSide(dialogId);
            setExcludedWithLinkedDialog(accountUserId, dialogId, linked, excluded);
            return;
        }
        setExcludedWithLinkedDialog(
                accountUserId,
                dialogId,
                getPersistedLinkedDialogId(accountUserId, dialogId),
                excluded
        );
    }

    /**
     * Records a migrated basic-group ↔ supergroup relationship for {@code accountUserId} without
     * synthesizing new {@code v2} exclusion booleans. Preserving existing exclusion storage ensures
     * passive migration discovery never silently disambiguates or drops legacy {@code v1}
     * exclusions for same-ID users or secret chats; linked exclusion queries inherit either side
     * automatically, and explicit user toggles via {@link #setExcludedWithLinkedDialog} write
     * disambiguated {@code v2} entries.
     */
    public static void recordMigratedDialogLink(
            long accountUserId,
            long basicGroupDialogId,
            long supergroupDialogId
    ) {
        if (!isValidMigratedPair(accountUserId, basicGroupDialogId, supergroupDialogId)) {
            return;
        }
        String basicCacheKey = accountUserId + ":" + basicGroupDialogId;
        String superCacheKey = accountUserId + ":" + supergroupDialogId;
        Long cachedSuper = LINK_CACHE.get(basicCacheKey);
        Long cachedBasic = LINK_CACHE.get(superCacheKey);
        if (cachedSuper != null && cachedSuper == supergroupDialogId
                && cachedBasic != null && cachedBasic == basicGroupDialogId) {
            return;
        }
        synchronized (WRITE_LOCK) {
            ConfigStore store = ConfigStores.main();
            store.edit(editor -> {
                editor.putLong(migratedToKey(accountUserId, basicGroupDialogId), supergroupDialogId);
                editor.putLong(migratedFromKey(accountUserId, supergroupDialogId), basicGroupDialogId);
            });
            CACHE_EPOCH.incrementAndGet();
            LINK_CACHE.put(basicCacheKey, supergroupDialogId);
            LINK_CACHE.put(superCacheKey, basicGroupDialogId);
        }
    }

    /**
     * Passive Telegram Core hook invoked when a migrated basic-group ↔ supergroup pair is seen.
     * Persists the relationship only when relevant to this account's exclusions to avoid bloating
     * preferences with unrelated chats.
     */
    public static void onMigratedDialogDiscovered(
            int accountId,
            long basicGroupDialogId,
            long supergroupDialogId
    ) {
        long accountUserId = resolveUserId(accountId);
        if (!isValidMigratedPair(accountUserId, basicGroupDialogId, supergroupDialogId)) {
            return;
        }
        if (isExcludedForUser(accountUserId, basicGroupDialogId)
                || isExcludedForUser(accountUserId, supergroupDialogId)
                || getPersistedLinkedDialogId(accountUserId, basicGroupDialogId) != 0L
                || getPersistedLinkedDialogId(accountUserId, supergroupDialogId) != 0L) {
            recordMigratedDialogLink(accountUserId, basicGroupDialogId, supergroupDialogId);
        }
    }

    /**
     * Returns the persisted migrated counterpart dialog ID for {@code (accountUserId, dialogId)},
     * or {@code 0} when none has been recorded or the stored relationship is not bidirectionally
     * consistent (e.g. a corrupted one-sided entry).
     */
    public static long getPersistedLinkedDialogId(long accountUserId, long dialogId) {
        if (accountUserId <= 0L || dialogId >= 0L || dialogId == Long.MIN_VALUE) {
            return 0L;
        }
        String cacheKey = accountUserId + ":" + dialogId;
        Long cached = LINK_CACHE.get(cacheKey);
        if (cached != null) {
            return cached;
        }
        long epochBeforeRead = CACHE_EPOCH.get();
        ConfigStore store = ConfigStores.main();
        long found = readVerifiedBidirectionalLink(store, accountUserId, dialogId);
        synchronized (WRITE_LOCK) {
            if (CACHE_EPOCH.get() == epochBeforeRead) {
                LINK_CACHE.put(cacheKey, found);
            }
        }
        return found;
    }

    private static long readVerifiedBidirectionalLink(
            ConfigStore store,
            long accountUserId,
            long dialogId
    ) {
        String toKey = migratedToKey(accountUserId, dialogId);
        String fromKey = migratedFromKey(accountUserId, dialogId);
        boolean hasTo = store.contains(toKey);
        boolean hasFrom = store.contains(fromKey);
        // Reject chained entries where one dialog claims to be both basic group and supergroup.
        if (hasTo && hasFrom) {
            return 0L;
        }
        if (hasTo) {
            long superId = store.getLong(toKey, 0L);
            if (isValidMigratedPair(accountUserId, dialogId, superId)
                    && !store.contains(migratedToKey(accountUserId, superId))
                    && store.contains(migratedFromKey(accountUserId, superId))
                    && store.getLong(migratedFromKey(accountUserId, superId), 0L) == dialogId) {
                return superId;
            }
            return 0L;
        }
        if (hasFrom) {
            long basicId = store.getLong(fromKey, 0L);
            if (isValidMigratedPair(accountUserId, basicId, dialogId)
                    && !store.contains(migratedFromKey(accountUserId, basicId))
                    && store.contains(migratedToKey(accountUserId, basicId))
                    && store.getLong(migratedToKey(accountUserId, basicId), 0L) == dialogId) {
                return basicId;
            }
        }
        return 0L;
    }

    /**
     * Validates migrated-group link keys inside a decoded {@code nkmrcfg} backup map, dropping any
     * malformed, one-sided, conflicting (non-1:1), or chained link entries per account while
     * leaving independent boolean exclusion entries untouched.
     */
    public static void sanitizeMigratedLinksInDecodedStore(Map<String, Object> decodedNeko) {
        if (decodedNeko == null || decodedNeko.isEmpty()) {
            return;
        }
        Map<Long, Map<Long, Long>> toByUser = new HashMap<>();
        Map<Long, Map<Long, Long>> fromByUser = new HashMap<>();
        Set<String> allLinkKeys = new HashSet<>();

        for (Map.Entry<String, Object> entry : decodedNeko.entrySet()) {
            String key = entry.getKey();
            if (key == null) {
                continue;
            }
            boolean isTo = key.startsWith(MIGRATED_TO_V2_PREFIX);
            boolean isFrom = !isTo && key.startsWith(MIGRATED_FROM_V2_PREFIX);
            if (!isTo && !isFrom) {
                continue;
            }
            allLinkKeys.add(key);
            if (!(entry.getValue() instanceof Long targetDialogId)) {
                continue;
            }
            String prefix = isTo ? MIGRATED_TO_V2_PREFIX : MIGRATED_FROM_V2_PREFIX;
            long[] parsed = parseAccountAndDialog(key, prefix);
            if (parsed == null) {
                continue;
            }
            long userId = parsed[0];
            long keyDialogId = parsed[1];
            if (!isValidMigratedPair(userId, keyDialogId, targetDialogId)) {
                continue;
            }
            if (isTo) {
                toByUser.computeIfAbsent(userId, u -> new HashMap<>()).put(keyDialogId, targetDialogId);
            } else {
                fromByUser.computeIfAbsent(userId, u -> new HashMap<>()).put(keyDialogId, targetDialogId);
            }
        }
        if (allLinkKeys.isEmpty()) {
            return;
        }

        Set<String> validKeys = new HashSet<>();
        for (Map.Entry<Long, Map<Long, Long>> userEntry : toByUser.entrySet()) {
            long userId = userEntry.getKey();
            Map<Long, Long> toMap = userEntry.getValue();
            Map<Long, Long> fromMap = fromByUser.get(userId);
            if (fromMap == null || fromMap.isEmpty()) {
                continue;
            }
            Map<Long, Integer> superInCount = new HashMap<>();
            for (Long superId : toMap.values()) {
                superInCount.merge(superId, 1, Integer::sum);
            }
            Map<Long, Integer> basicInCount = new HashMap<>();
            for (Long basicId : fromMap.values()) {
                basicInCount.merge(basicId, 1, Integer::sum);
            }
            for (Map.Entry<Long, Long> pair : toMap.entrySet()) {
                long basicId = pair.getKey();
                long superId = pair.getValue();
                Long reverse = fromMap.get(superId);
                if (reverse == null || reverse != basicId) {
                    continue;
                }
                if (superInCount.getOrDefault(superId, 0) != 1
                        || basicInCount.getOrDefault(basicId, 0) != 1) {
                    continue;
                }
                // Reject chains where either endpoint acts as both a basic group and a supergroup.
                if (fromMap.containsKey(basicId) || toMap.containsKey(superId)) {
                    continue;
                }
                validKeys.add(migratedToKey(userId, basicId));
                validKeys.add(migratedFromKey(userId, superId));
            }
        }

        for (String linkKey : allLinkKeys) {
            if (!validKeys.contains(linkKey)) {
                decodedNeko.remove(linkKey);
            }
        }
    }

    private static long[] parseAccountAndDialog(String key, String prefix) {
        String rest = key.substring(prefix.length());
        int sep = rest.indexOf('_');
        if (sep <= 0 || sep >= rest.length() - 1) {
            return null;
        }
        try {
            long userId = Long.parseLong(rest.substring(0, sep));
            long dialogId = Long.parseLong(rest.substring(sep + 1));
            if (userId <= 0L || dialogId >= 0L || dialogId == Long.MIN_VALUE) {
                return null;
            }
            return new long[]{userId, dialogId};
        } catch (NumberFormatException ignore) {
            return null;
        }
    }

    /**
     * Checks whether {@code dialogId} or its migrated counterpart ({@code linkedDialogId} or a
     * persisted per-account link) is excluded for {@code accountUserId}.
     */
    public static boolean isExcludedWithLinkedDialog(long accountUserId, long dialogId, long linkedDialogId) {
        if (isExcludedForUser(accountUserId, dialogId)) {
            return true;
        }
        if (linkedDialogId != 0L && linkedDialogId != dialogId
                && isExcludedForUser(accountUserId, linkedDialogId)) {
            return true;
        }
        long persistedLinked = getPersistedLinkedDialogId(accountUserId, dialogId);
        return persistedLinked != 0L
                && persistedLinked != dialogId
                && persistedLinked != linkedDialogId
                && isExcludedForUser(accountUserId, persistedLinked);
    }

    /**
     * Atomically sets exclusion state for {@code dialogId} and its migrated counterpart (either
     * {@code linkedDialogId} or any persisted per-account linked dialog), keeping both sides
     * consistent across cold restarts and UI toggles.
     */
    public static void setExcludedWithLinkedDialog(
            long accountUserId,
            long dialogId,
            long linkedDialogId,
            boolean excluded
    ) {
        if (accountUserId <= 0L || dialogId == 0L) {
            return;
        }
        synchronized (WRITE_LOCK) {
            long persistedLinked = getPersistedLinkedDialogId(accountUserId, dialogId);
            long effectiveLinked = (linkedDialogId != 0L && linkedDialogId != dialogId)
                    ? linkedDialogId
                    : persistedLinked;
            ConfigStore store = ConfigStores.main();
            store.edit(editor -> {
                writeExclusionInEditor(store, editor, accountUserId, dialogId, excluded);
                if (effectiveLinked != 0L && effectiveLinked != dialogId) {
                    writeExclusionInEditor(store, editor, accountUserId, effectiveLinked, excluded);
                }
                if (persistedLinked != 0L && persistedLinked != dialogId && persistedLinked != effectiveLinked) {
                    writeExclusionInEditor(store, editor, accountUserId, persistedLinked, excluded);
                }
            });
            CACHE_EPOCH.incrementAndGet();
            evictSiblingCacheEntries(accountUserId, dialogId);
            CACHE.put(accountUserId + ":" + dialogId, excluded);
            if (effectiveLinked != 0L && effectiveLinked != dialogId) {
                evictSiblingCacheEntries(accountUserId, effectiveLinked);
                CACHE.put(accountUserId + ":" + effectiveLinked, excluded);
            }
            if (persistedLinked != 0L && persistedLinked != dialogId && persistedLinked != effectiveLinked) {
                evictSiblingCacheEntries(accountUserId, persistedLinked);
                CACHE.put(accountUserId + ":" + persistedLinked, excluded);
            }
        }
    }

    public static boolean isExcludedForDialog(int accountId, long dialogId) {
        return isExcludedForDialog(accountId, resolveUserId(accountId), dialogId);
    }

    public static boolean isExcludedForDialog(int accountId, long accountUserId, long dialogId) {
        long linkedDialogId = resolveLinkedDialogId(accountId, accountUserId, dialogId);
        return isExcludedWithLinkedDialog(accountUserId, dialogId, linkedDialogId);
    }

    /**
     * Resolves the paired migrated dialog ID for a basic group or supergroup, checking live
     * {@link MessagesController} metadata first (persisting relevant links) and falling back to
     * persisted per-account links for cold-start safety before {@code ChatFull} is loaded.
     */
    public static long resolveLinkedDialogId(int accountId, long dialogId) {
        return resolveLinkedDialogId(accountId, resolveUserId(accountId), dialogId);
    }

    public static long resolveLinkedDialogId(int accountId, long accountUserId, long dialogId) {
        if (dialogId >= 0L || dialogId == Long.MIN_VALUE) {
            return 0L;
        }
        MigratedPair livePair = resolveLiveMigratedPair(accountId, dialogId);
        if (livePair != null) {
            if (isValidMigratedPair(accountUserId, livePair.basicGroupDialogId, livePair.supergroupDialogId)
                    && (isExcludedForUser(accountUserId, livePair.basicGroupDialogId)
                    || isExcludedForUser(accountUserId, livePair.supergroupDialogId))) {
                recordMigratedDialogLink(accountUserId, livePair.basicGroupDialogId, livePair.supergroupDialogId);
            }
            return livePair.otherSide(dialogId);
        }
        return getPersistedLinkedDialogId(accountUserId, dialogId);
    }

    private static MigratedPair resolveLiveMigratedPair(int accountId, long dialogId) {
        if (dialogId >= 0L || dialogId == Long.MIN_VALUE) {
            return null;
        }
        long chatId = -dialogId;
        try {
            MessagesController mc = MessagesController.getInstance(accountId);
            if (mc == null) {
                return null;
            }
            TLRPC.Chat chat = mc.getChat(chatId);
            if (chat != null && chat.migrated_to != null && chat.migrated_to.channel_id != 0L) {
                long supergroupDialogId = -chat.migrated_to.channel_id;
                if (supergroupDialogId != dialogId) {
                    return new MigratedPair(dialogId, supergroupDialogId);
                }
            }
            TLRPC.ChatFull full = mc.getChatFull(chatId);
            if (full != null && full.migrated_from_chat_id != 0L) {
                long basicGroupDialogId = -full.migrated_from_chat_id;
                if (basicGroupDialogId != dialogId) {
                    return new MigratedPair(basicGroupDialogId, dialogId);
                }
            }
        } catch (Throwable ignore) {
        }
        return null;
    }

    private static boolean isValidMigratedPair(
            long accountUserId,
            long basicGroupDialogId,
            long supergroupDialogId
    ) {
        return accountUserId > 0L
                && basicGroupDialogId < 0L
                && supergroupDialogId < 0L
                && basicGroupDialogId != Long.MIN_VALUE
                && supergroupDialogId != Long.MIN_VALUE
                && basicGroupDialogId != supergroupDialogId;
    }

    private static final class MigratedPair {
        final long basicGroupDialogId;
        final long supergroupDialogId;

        MigratedPair(long basicGroupDialogId, long supergroupDialogId) {
            this.basicGroupDialogId = basicGroupDialogId;
            this.supergroupDialogId = supergroupDialogId;
        }

        long otherSide(long dialogId) {
            return dialogId == basicGroupDialogId ? supergroupDialogId : basicGroupDialogId;
        }
    }

    public static List<Long> getExcludedDialogIds(int accountId) {
        List<Long> ids = getExcludedDialogIdsForUser(resolveUserId(accountId));
        if (ids.size() <= 1) {
            return ids;
        }
        Set<Long> idSet = new HashSet<>(ids);
        Set<Long> supersededBasicGroups = null;
        for (Long dialogId : ids) {
            if (dialogId == null || dialogId >= 0L) {
                continue;
            }
            MigratedPair livePair = resolveLiveMigratedPair(accountId, dialogId);
            if (livePair != null
                    && idSet.contains(livePair.basicGroupDialogId)
                    && idSet.contains(livePair.supergroupDialogId)) {
                if (supersededBasicGroups == null) {
                    supersededBasicGroups = new HashSet<>();
                }
                supersededBasicGroups.add(livePair.basicGroupDialogId);
            }
        }
        if (supersededBasicGroups == null || supersededBasicGroups.isEmpty()) {
            return ids;
        }
        ArrayList<Long> deduped = new ArrayList<>(ids.size() - supersededBasicGroups.size());
        for (Long dialogId : ids) {
            if (!supersededBasicGroups.contains(dialogId)) {
                deduped.add(dialogId);
            }
        }
        return deduped;
    }

    public static int getExcludedCount(int accountId) {
        return getExcludedDialogIds(accountId).size();
    }

    public static boolean isExcludedForUser(long accountUserId, long dialogId) {
        if (dialogId == 0L) {
            return false;
        }
        String cacheKey = accountUserId + ":" + dialogId;
        Boolean cached = CACHE.get(cacheKey);
        if (cached != null) {
            return cached;
        }
        long epochBeforeRead = CACHE_EPOCH.get();
        ConfigStore store = ConfigStores.main();
        boolean resolved;
        if (accountUserId > 0L) {
            String v2 = v2Key(accountUserId, dialogId);
            if (store.contains(v2)) {
                resolved = store.getBoolean(v2, false);
                synchronized (WRITE_LOCK) {
                    if (CACHE_EPOCH.get() == epochBeforeRead) {
                        CACHE.put(cacheKey, resolved);
                    }
                }
                return resolved;
            }
        }
        resolved = readEffectiveLegacyExclusion(store, accountUserId, dialogId);
        if (accountUserId > 0L) {
            synchronized (WRITE_LOCK) {
                if (CACHE_EPOCH.get() == epochBeforeRead) {
                    CACHE.put(cacheKey, resolved);
                }
            }
        }
        return resolved;
    }

    public static void setExcludedForUser(long accountUserId, long dialogId, boolean excluded) {
        if (accountUserId <= 0L || dialogId == 0L) {
            return;
        }
        synchronized (WRITE_LOCK) {
            ConfigStore store = ConfigStores.main();
            store.edit(editor -> writeExclusionInEditor(store, editor, accountUserId, dialogId, excluded));
            CACHE_EPOCH.incrementAndGet();
            evictSiblingCacheEntries(accountUserId, dialogId);
            CACHE.put(accountUserId + ":" + dialogId, excluded);
        }
    }

    private static void writeExclusionInEditor(
            ConfigStore store,
            ConfigStore.BatchEditor editor,
            long accountUserId,
            long dialogId,
            boolean excluded
    ) {
        String v2 = v2Key(accountUserId, dialogId);
        if (excluded) {
            editor.putBoolean(v2, true);
        } else {
            if (readRawLegacyExclusion(store, dialogId)) {
                // Keep explicit false in v2 so legacy v1 true does not resurface for this account.
                editor.putBoolean(v2, false);
            } else {
                editor.remove(v2);
            }
        }
    }

    /**
     * Returns all dialog IDs currently excluded for {@code accountUserId}, combining v2 entries
     * with non-overridden legacy v1 entries and deduplicating known migrated basic-group ↔
     * supergroup pairs so the upgraded supergroup is displayed once.
     */
    public static List<Long> getExcludedDialogIdsForUser(long accountUserId) {
        Map<String, ?> all = ConfigStores.main().getAll();
        if (all == null || all.isEmpty()) {
            return Collections.emptyList();
        }
        String accountV2Prefix = accountUserId > 0L ? (EXCLUSION_V2_PREFIX + accountUserId + "_") : null;
        String accountMigratedToPrefix = accountUserId > 0L ? (MIGRATED_TO_V2_PREFIX + accountUserId + "_") : null;
        String accountMigratedFromPrefix = accountUserId > 0L ? (MIGRATED_FROM_V2_PREFIX + accountUserId + "_") : null;
        Map<Long, Boolean> v2Entries = new HashMap<>();
        Set<Long> v2CoveredLegacyIds = new HashSet<>();
        Set<Long> legacyTrueIds = new LinkedHashSet<>();
        Map<Long, Long> rawToByBasic = new HashMap<>();
        Map<Long, Long> rawFromBySuper = new HashMap<>();

        for (Map.Entry<String, ?> entry : all.entrySet()) {
            String key = entry.getKey();
            Object val = entry.getValue();
            if (key == null || val == null) {
                continue;
            }
            if (val instanceof Long linkedId && accountUserId > 0L) {
                if (accountMigratedToPrefix != null && key.startsWith(accountMigratedToPrefix)) {
                    try {
                        long basicId = Long.parseLong(key.substring(accountMigratedToPrefix.length()));
                        if (isValidMigratedPair(accountUserId, basicId, linkedId)) {
                            rawToByBasic.put(basicId, linkedId);
                        }
                    } catch (NumberFormatException ignored) {
                    }
                } else if (accountMigratedFromPrefix != null && key.startsWith(accountMigratedFromPrefix)) {
                    try {
                        long superId = Long.parseLong(key.substring(accountMigratedFromPrefix.length()));
                        if (isValidMigratedPair(accountUserId, linkedId, superId)) {
                            rawFromBySuper.put(superId, linkedId);
                        }
                    } catch (NumberFormatException ignored) {
                    }
                }
                continue;
            }
            if (!(val instanceof Boolean)) {
                continue;
            }
            boolean boolVal = (Boolean) val;
            if (accountV2Prefix != null && key.startsWith(accountV2Prefix)) {
                try {
                    long dialogId = Long.parseLong(key.substring(accountV2Prefix.length()));
                    if (dialogId != 0L) {
                        v2Entries.put(dialogId, boolVal);
                        long absId = safeAbs(dialogId);
                        if (absId > 0L) {
                            v2CoveredLegacyIds.add(absId);
                        }
                        if (isEncryptedDialog(dialogId)) {
                            int encId = (int) (dialogId & ENCRYPTED_CHAT_ID_MASK);
                            if (encId > 0) {
                                v2CoveredLegacyIds.add((long) encId);
                            }
                        }
                    }
                } catch (NumberFormatException ignored) {
                }
            } else if (key.startsWith(LEGACY_EXCLUSION_PREFIX) && !key.startsWith(EXCLUSION_V2_PREFIX)) {
                if (boolVal) {
                    try {
                        long absId = Long.parseLong(key.substring(LEGACY_EXCLUSION_PREFIX.length()));
                        if (absId > 0L) {
                            legacyTrueIds.add(absId);
                        }
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        }

        LinkedHashSet<Long> result = new LinkedHashSet<>();
        for (Map.Entry<Long, Boolean> e : v2Entries.entrySet()) {
            if (Boolean.TRUE.equals(e.getValue())) {
                result.add(e.getKey());
            }
        }
        for (Long absId : legacyTrueIds) {
            if (!v2CoveredLegacyIds.contains(absId)) {
                result.add(absId);
            }
        }
        Map<Long, Integer> superInCount = new HashMap<>();
        for (Long superId : rawToByBasic.values()) {
            superInCount.merge(superId, 1, Integer::sum);
        }
        Map<Long, Integer> basicInCount = new HashMap<>();
        for (Long basicId : rawFromBySuper.values()) {
            basicInCount.merge(basicId, 1, Integer::sum);
        }
        for (Map.Entry<Long, Long> migration : rawToByBasic.entrySet()) {
            long basicId = migration.getKey();
            long superId = migration.getValue();
            Long reverse = rawFromBySuper.get(superId);
            if (reverse == null || reverse != basicId
                    || superInCount.getOrDefault(superId, 0) != 1
                    || basicInCount.getOrDefault(basicId, 0) != 1
                    || rawFromBySuper.containsKey(basicId)
                    || rawToByBasic.containsKey(superId)) {
                continue;
            }
            if (result.contains(superId)) {
                result.remove(basicId);
                long basicAbs = safeAbs(basicId);
                if (basicAbs > 0L && !Boolean.TRUE.equals(v2Entries.get(basicAbs))) {
                    result.remove(basicAbs);
                }
            } else if (result.contains(basicId) && !Boolean.FALSE.equals(v2Entries.get(superId))) {
                // Basic group was explicitly excluded in v2 and later migrated to superId:
                // surface the active upgraded supergroup once instead of the obsolete basic group.
                result.remove(basicId);
                result.add(superId);
            }
        }
        ArrayList<Long> sorted = new ArrayList<>(result);
        Collections.sort(sorted);
        return sorted;
    }

    public static boolean shouldSaveDeletedMessage(int accountId, long dialogId, MessageObject messageObject) {
        if (messageObject != null && messageObject.messageOwner != null && messageObject.messageOwner.from_id != null) {
            return shouldSaveDeletedMessage(accountId, dialogId, messageObject.messageOwner.from_id.user_id);
        }
        return shouldSaveDeletedMessage(accountId, dialogId, 0L);
    }

    public static boolean shouldSaveDeletedMessage(int accountId, long dialogId, long fromUserId) {
        if (!SaveDeletedConfig.ENABLE_SAVE_DELETED_MESSAGES.get()) {
            return false;
        }
        long accountUserId = resolveUserId(accountId);
        if (isExcludedForDialog(accountId, accountUserId, dialogId)) {
            return false;
        }

        if (fromUserId != 0L) {
            if (isExcludedForUser(accountUserId, fromUserId)) {
                return false;
            }
            TLRPC.User fromUser = lookupUserSafely(accountId, fromUserId);
            if (fromUser != null) {
                return !fromUser.bot || SaveDeletedConfig.SAVE_DELETED_MESSAGE_FOR_BOT_USER.get();
            }
        }

        if (DialogObject.isUserDialog(dialogId)) {
            TLRPC.User peerUser = MessagesController.getInstance(accountId).getUser(dialogId);
            if (peerUser != null) {
                return !peerUser.bot || SaveDeletedConfig.SAVE_DELETED_MESSAGE_FOR_BOT.get();
            }
        }
        return true;
    }

    private static TLRPC.User lookupUserSafely(int accountId, long userId) {
        TLRPC.User cached = MessagesController.getInstance(accountId).getUser(userId);
        if (cached != null) {
            return cached;
        }
        MessagesStorage messagesStorage = MessagesStorage.getInstance(accountId);
        DispatchQueue2 storageQueue = messagesStorage.getStorageQueue();
        boolean onMainThread = isMainThread();
        boolean onStorageQueue = Thread.currentThread() == storageQueue;
        if (onStorageQueue) {
            return messagesStorage.getUser(userId);
        }
        if (!shouldBlockForStorageUserLookup(onMainThread, false)) {
            // Never block the Android UI thread waiting on storageQueue with CountDownLatch.
            return null;
        }
        CountDownLatch latch = new CountDownLatch(1);
        TLRPC.User[] holder = new TLRPC.User[]{null};
        storageQueue.postRunnable(() -> {
            try {
                holder[0] = messagesStorage.getUser(userId);
            } finally {
                latch.countDown();
            }
        });
        try {
            latch.await(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return holder[0];
    }

    public static boolean shouldBlockForStorageUserLookup(boolean onMainThread, boolean onStorageQueue) {
        return !onMainThread && !onStorageQueue;
    }

    private static boolean isMainThread() {
        try {
            Looper mainLooper = Looper.getMainLooper();
            return mainLooper != null && Looper.myLooper() == mainLooper;
        } catch (Throwable ignore) {
            return false;
        }
    }

    private static boolean readRawLegacyExclusion(ConfigStore store, long dialogId) {
        if (isEncryptedDialog(dialogId)) {
            int encId = (int) (dialogId & ENCRYPTED_CHAT_ID_MASK);
            if (encId > 0 && store.getBoolean(LEGACY_EXCLUSION_PREFIX + encId, false)) {
                return true;
            }
        }
        long absId = safeAbs(dialogId);
        return absId > 0L && store.getBoolean(LEGACY_EXCLUSION_PREFIX + absId, false);
    }

    /**
     * Evaluates legacy v1 exclusion fallback for {@code (accountUserId, dialogId)} using the
     * exact same superseding invariant as {@link #getExcludedDialogIdsForUser(long)}: once an
     * account has written any v2 entry covering a legacy plain absolute ID (user, group/channel,
     * or encrypted chat with that ID), the ambiguous v1 entry no longer silently applies to
     * sibling dialog types on that account.
     */
    private static boolean readEffectiveLegacyExclusion(ConfigStore store, long accountUserId, long dialogId) {
        if (isEncryptedDialog(dialogId)) {
            long exactLegacy = safeAbs(dialogId);
            if (exactLegacy > 0L && store.getBoolean(LEGACY_EXCLUSION_PREFIX + exactLegacy, false)) {
                return true;
            }
            int encId = (int) (dialogId & ENCRYPTED_CHAT_ID_MASK);
            if (encId > 0 && store.getBoolean(LEGACY_EXCLUSION_PREFIX + encId, false)) {
                return !hasAnyV2ForPlainLegacyId(store, accountUserId, encId);
            }
            return false;
        }
        long absId = safeAbs(dialogId);
        if (absId > 0L && store.getBoolean(LEGACY_EXCLUSION_PREFIX + absId, false)) {
            return !hasAnyV2ForPlainLegacyId(store, accountUserId, absId);
        }
        return false;
    }

    private static boolean hasAnyV2ForPlainLegacyId(ConfigStore store, long accountUserId, long plainAbsId) {
        if (accountUserId <= 0L || plainAbsId <= 0L) {
            return false;
        }
        if (store.contains(v2Key(accountUserId, plainAbsId))
                || store.contains(v2Key(accountUserId, -plainAbsId))) {
            return true;
        }
        if (plainAbsId <= Integer.MAX_VALUE) {
            return store.contains(v2Key(accountUserId, ENCRYPTED_DIALOG_FLAG | plainAbsId));
        }
        return false;
    }

    private static void evictSiblingCacheEntries(long accountUserId, long dialogId) {
        CACHE.remove(accountUserId + ":" + dialogId);
        long absId = legacyLookupId(dialogId);
        if (absId > 0L) {
            CACHE.remove(accountUserId + ":" + absId);
            CACHE.remove(accountUserId + ":" + (-absId));
            if (absId <= Integer.MAX_VALUE) {
                CACHE.remove(accountUserId + ":" + (ENCRYPTED_DIALOG_FLAG | absId));
            }
        }
    }

    private static long legacyLookupId(long dialogId) {
        if (isEncryptedDialog(dialogId)) {
            int encId = (int) (dialogId & ENCRYPTED_CHAT_ID_MASK);
            return encId > 0 ? encId : safeAbs(dialogId);
        }
        return safeAbs(dialogId);
    }

    private static boolean isEncryptedDialog(long dialogId) {
        return (dialogId & ENCRYPTED_DIALOG_FLAG) != 0L && (dialogId & ENCRYPTED_SIGN_MASK) == 0L;
    }

    private static long safeAbs(long value) {
        return value == Long.MIN_VALUE ? -1L : Math.abs(value);
    }

    private static long resolveUserId(int accountId) {
        try {
            return UserConfig.getInstance(accountId).getClientUserId();
        } catch (Throwable ignore) {
            return 0L;
        }
    }
}
