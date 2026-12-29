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

    private static final long ENCRYPTED_DIALOG_FLAG = 0x4000000000000000L;
    private static final long ENCRYPTED_SIGN_MASK = 0x8000000000000000L;
    private static final long ENCRYPTED_CHAT_ID_MASK = 0x00000000ffffffffL;

    private static final ConcurrentHashMap<String, Boolean> CACHE = new ConcurrentHashMap<>();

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

    static {
        registerDynamicRules();
    }

    private SaveDeletedPreferences() {
    }

    public static void registerDynamicRules() {
        ConfigRegistry.registerDynamicRule(RULE_LEGACY_SAVE);
        ConfigRegistry.registerDynamicRule(RULE_V2_SAVE);
    }

    public static void invalidateCache() {
        CACHE.clear();
    }

    public static void preloadAsync() {
        Utilities.stageQueue.postRunnable(() -> ConfigStores.main().getAll());
    }

    public static String v2Key(long accountUserId, long dialogId) {
        return EXCLUSION_V2_PREFIX + accountUserId + "_" + dialogId;
    }

    public static boolean isExcluded(int accountId, long dialogId) {
        return isExcludedForDialog(accountId, resolveUserId(accountId), dialogId);
    }

    public static void setExcluded(int accountId, long dialogId, boolean excluded) {
        setExcludedWithLinkedDialog(
                resolveUserId(accountId),
                dialogId,
                resolveLinkedDialogId(accountId, dialogId),
                excluded
        );
    }

    /**
     * Checks whether {@code dialogId} or its migrated counterpart ({@code linkedDialogId}, e.g.
     * pre-migration basic group ↔ upgraded supergroup) is excluded for {@code accountUserId}.
     */
    public static boolean isExcludedWithLinkedDialog(long accountUserId, long dialogId, long linkedDialogId) {
        if (isExcludedForUser(accountUserId, dialogId)) {
            return true;
        }
        return linkedDialogId != 0L && linkedDialogId != dialogId
                && isExcludedForUser(accountUserId, linkedDialogId);
    }

    /**
     * Sets exclusion state for {@code dialogId}, and when clearing ({@code excluded == false})
     * also clears any excluded linked migrated dialog so UI toggle state and persistence stay
     * consistent across pre-migration basic groups and upgraded supergroups.
     */
    public static void setExcludedWithLinkedDialog(
            long accountUserId,
            long dialogId,
            long linkedDialogId,
            boolean excluded
    ) {
        setExcludedForUser(accountUserId, dialogId, excluded);
        if (!excluded && linkedDialogId != 0L && linkedDialogId != dialogId
                && isExcludedForUser(accountUserId, linkedDialogId)) {
            setExcludedForUser(accountUserId, linkedDialogId, false);
        }
    }

    public static boolean isExcludedForDialog(int accountId, long dialogId) {
        return isExcludedForDialog(accountId, resolveUserId(accountId), dialogId);
    }

    public static boolean isExcludedForDialog(int accountId, long accountUserId, long dialogId) {
        return isExcludedWithLinkedDialog(accountUserId, dialogId, resolveLinkedDialogId(accountId, dialogId));
    }

    /**
     * Resolves the paired migrated dialog ID for a basic group or supergroup when known to
     * {@link MessagesController}: basic group → {@code -chat.migrated_to.channel_id},
     * supergroup → {@code -chatFull.migrated_from_chat_id}. Returns {@code 0} if none.
     */
    public static long resolveLinkedDialogId(int accountId, long dialogId) {
        if (dialogId >= 0L || dialogId == Long.MIN_VALUE) {
            return 0L;
        }
        long chatId = -dialogId;
        try {
            MessagesController mc = MessagesController.getInstance(accountId);
            if (mc == null) {
                return 0L;
            }
            TLRPC.Chat chat = mc.getChat(chatId);
            if (chat != null && chat.migrated_to != null && chat.migrated_to.channel_id != 0L) {
                return -chat.migrated_to.channel_id;
            }
            TLRPC.ChatFull full = mc.getChatFull(chatId);
            if (full != null && full.migrated_from_chat_id != 0L) {
                return -full.migrated_from_chat_id;
            }
        } catch (Throwable ignore) {
        }
        return 0L;
    }

    public static List<Long> getExcludedDialogIds(int accountId) {
        return getExcludedDialogIdsForUser(resolveUserId(accountId));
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
        ConfigStore store = ConfigStores.main();
        if (accountUserId > 0L) {
            String v2 = v2Key(accountUserId, dialogId);
            if (store.contains(v2)) {
                boolean value = store.getBoolean(v2, false);
                CACHE.put(cacheKey, value);
                return value;
            }
        }
        boolean legacy = readEffectiveLegacyExclusion(store, accountUserId, dialogId);
        if (accountUserId > 0L) {
            CACHE.put(cacheKey, legacy);
        }
        return legacy;
    }

    public static void setExcludedForUser(long accountUserId, long dialogId, boolean excluded) {
        if (accountUserId <= 0L || dialogId == 0L) {
            return;
        }
        ConfigStore store = ConfigStores.main();
        String v2 = v2Key(accountUserId, dialogId);
        if (excluded) {
            store.putBoolean(v2, true);
        } else {
            if (readRawLegacyExclusion(store, dialogId)) {
                // Keep explicit false in v2 so legacy v1 true does not resurface for this account.
                store.putBoolean(v2, false);
            } else {
                store.remove(v2);
            }
        }
        evictSiblingCacheEntries(accountUserId, dialogId);
        CACHE.put(accountUserId + ":" + dialogId, excluded);
    }

    /**
     * Returns all dialog IDs currently excluded for {@code accountUserId}, combining v2 entries
     * with non-overridden legacy v1 entries.
     */
    public static List<Long> getExcludedDialogIdsForUser(long accountUserId) {
        Map<String, ?> all = ConfigStores.main().getAll();
        if (all == null || all.isEmpty()) {
            return Collections.emptyList();
        }
        String accountV2Prefix = accountUserId > 0L ? (EXCLUSION_V2_PREFIX + accountUserId + "_") : null;
        Map<Long, Boolean> v2Entries = new HashMap<>();
        Set<Long> v2CoveredLegacyIds = new HashSet<>();
        Set<Long> legacyTrueIds = new LinkedHashSet<>();

        for (Map.Entry<String, ?> entry : all.entrySet()) {
            String key = entry.getKey();
            Object val = entry.getValue();
            if (key == null || !(val instanceof Boolean)) {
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
