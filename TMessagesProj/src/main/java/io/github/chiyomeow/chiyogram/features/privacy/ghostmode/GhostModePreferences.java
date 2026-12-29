package io.github.chiyomeow.chiyogram.features.privacy.ghostmode;

import org.telegram.messenger.UserConfig;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStore;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.core.config.ConfigValueType;

/**
 * Per-account, signed-dialog-ID Ghost Mode read and typing exclusions.
 *
 * <p>Uses versioned {@code v2_<userId>_<dialogId>} keys so different accounts, positive user IDs,
 * negative group/channel IDs, and encrypted dialog IDs never collide, while falling back to
 * legacy {@code ghostMode*Exclusion_<absId>} keys on read when no v2 entry exists.
 * Writing an explicit {@code false} in v2 overrides any legacy v1 {@code true} entry for that
 * account without mutating v1 for other accounts.
 */
public final class GhostModePreferences {

    public static final String LEGACY_READ_EXCLUSION_PREFIX = "ghostModeReadExclusion_";
    public static final String LEGACY_TYPING_EXCLUSION_PREFIX = "ghostModeTypingExclusion_";
    public static final String READ_EXCLUSION_V2_PREFIX = "ghostModeReadExclusion_v2_";
    public static final String TYPING_EXCLUSION_V2_PREFIX = "ghostModeTypingExclusion_v2_";

    private static final long ENCRYPTED_DIALOG_FLAG = 0x4000000000000000L;
    private static final long ENCRYPTED_SIGN_MASK = 0x8000000000000000L;
    private static final long ENCRYPTED_CHAT_ID_MASK = 0x00000000ffffffffL;

    private static final Object WRITE_LOCK = new Object();
    private static final AtomicLong CACHE_EPOCH = new AtomicLong(0L);
    private static final ConcurrentHashMap<String, Boolean> READ_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Boolean> TYPING_CACHE = new ConcurrentHashMap<>();

    private static final ConfigRegistry.DynamicKeyRule RULE_LEGACY_READ = new ConfigRegistry.DynamicKeyRule(
            ConfigStores.STORE_MAIN,
            "ghostReadExclusion",
            key -> matchesNonNegativeLongSuffix(key, LEGACY_READ_EXCLUSION_PREFIX),
            ConfigValueType.BOOLEAN,
            BackupPolicy.NORMAL,
            ConfigScope.USER_DIALOG
    );
    private static final ConfigRegistry.DynamicKeyRule RULE_LEGACY_TYPING = new ConfigRegistry.DynamicKeyRule(
            ConfigStores.STORE_MAIN,
            "ghostTypingExclusion",
            key -> matchesNonNegativeLongSuffix(key, LEGACY_TYPING_EXCLUSION_PREFIX),
            ConfigValueType.BOOLEAN,
            BackupPolicy.NORMAL,
            ConfigScope.USER_DIALOG
    );
    private static final ConfigRegistry.DynamicKeyRule RULE_V2_READ = new ConfigRegistry.DynamicKeyRule(
            ConfigStores.STORE_MAIN,
            "ghostReadExclusionV2",
            key -> matchesVersionedAccountDialogKey(key, READ_EXCLUSION_V2_PREFIX),
            ConfigValueType.BOOLEAN,
            BackupPolicy.NORMAL,
            ConfigScope.USER_DIALOG
    );
    private static final ConfigRegistry.DynamicKeyRule RULE_V2_TYPING = new ConfigRegistry.DynamicKeyRule(
            ConfigStores.STORE_MAIN,
            "ghostTypingExclusionV2",
            key -> matchesVersionedAccountDialogKey(key, TYPING_EXCLUSION_V2_PREFIX),
            ConfigValueType.BOOLEAN,
            BackupPolicy.NORMAL,
            ConfigScope.USER_DIALOG
    );

    static {
        registerDynamicRules();
    }

    private GhostModePreferences() {
    }

    public static void registerDynamicRules() {
        ConfigRegistry.registerDynamicRule(RULE_LEGACY_READ);
        ConfigRegistry.registerDynamicRule(RULE_LEGACY_TYPING);
        ConfigRegistry.registerDynamicRule(RULE_V2_READ);
        ConfigRegistry.registerDynamicRule(RULE_V2_TYPING);
    }

    public static void invalidateCache() {
        synchronized (WRITE_LOCK) {
            CACHE_EPOCH.incrementAndGet();
            READ_CACHE.clear();
            TYPING_CACHE.clear();
        }
    }

    public static String v2ReadKey(long accountUserId, long dialogId) {
        return READ_EXCLUSION_V2_PREFIX + accountUserId + "_" + dialogId;
    }

    public static String v2TypingKey(long accountUserId, long dialogId) {
        return TYPING_EXCLUSION_V2_PREFIX + accountUserId + "_" + dialogId;
    }

    public static boolean isReadExcluded(int accountId, long dialogId) {
        return isReadExcludedForUser(resolveUserId(accountId), dialogId);
    }

    public static void setReadExcluded(int accountId, long dialogId, boolean excluded) {
        setReadExcludedForUser(resolveUserId(accountId), dialogId, excluded);
    }

    public static boolean isTypingExcluded(int accountId, long dialogId) {
        return isTypingExcludedForUser(resolveUserId(accountId), dialogId);
    }

    public static void setTypingExcluded(int accountId, long dialogId, boolean excluded) {
        setTypingExcludedForUser(resolveUserId(accountId), dialogId, excluded);
    }

    public static boolean isReadExcludedForUser(long accountUserId, long dialogId) {
        if (dialogId == 0L) {
            return false;
        }
        return readExclusion(
                READ_CACHE,
                READ_EXCLUSION_V2_PREFIX,
                LEGACY_READ_EXCLUSION_PREFIX,
                accountUserId,
                dialogId
        );
    }

    public static void setReadExcludedForUser(long accountUserId, long dialogId, boolean excluded) {
        if (accountUserId <= 0L || dialogId == 0L) {
            return;
        }
        writeExclusion(READ_CACHE, READ_EXCLUSION_V2_PREFIX, accountUserId, dialogId, excluded);
    }

    public static boolean isTypingExcludedForUser(long accountUserId, long dialogId) {
        if (dialogId == 0L) {
            return false;
        }
        return readExclusion(
                TYPING_CACHE,
                TYPING_EXCLUSION_V2_PREFIX,
                LEGACY_TYPING_EXCLUSION_PREFIX,
                accountUserId,
                dialogId
        );
    }

    public static void setTypingExcludedForUser(long accountUserId, long dialogId, boolean excluded) {
        if (accountUserId <= 0L || dialogId == 0L) {
            return;
        }
        writeExclusion(TYPING_CACHE, TYPING_EXCLUSION_V2_PREFIX, accountUserId, dialogId, excluded);
    }

    private static boolean readExclusion(
            ConcurrentHashMap<String, Boolean> cache,
            String v2Prefix,
            String legacyPrefix,
            long accountUserId,
            long dialogId
    ) {
        String cacheKey = accountUserId + ":" + dialogId;
        Boolean cached = cache.get(cacheKey);
        if (cached != null) {
            return cached;
        }
        long epochBeforeRead = CACHE_EPOCH.get();
        ConfigStore store = ConfigStores.main();
        boolean resolved;
        if (accountUserId > 0L) {
            String v2Key = v2Prefix + accountUserId + "_" + dialogId;
            if (store.contains(v2Key)) {
                resolved = store.getBoolean(v2Key, false);
                synchronized (WRITE_LOCK) {
                    if (CACHE_EPOCH.get() == epochBeforeRead) {
                        cache.put(cacheKey, resolved);
                    }
                }
                return resolved;
            }
        }
        resolved = readLegacyExclusion(store, legacyPrefix, dialogId);
        if (accountUserId > 0L) {
            synchronized (WRITE_LOCK) {
                if (CACHE_EPOCH.get() == epochBeforeRead) {
                    cache.put(cacheKey, resolved);
                }
            }
        }
        return resolved;
    }

    private static void writeExclusion(
            ConcurrentHashMap<String, Boolean> cache,
            String v2Prefix,
            long accountUserId,
            long dialogId,
            boolean excluded
    ) {
        String v2Key = v2Prefix + accountUserId + "_" + dialogId;
        synchronized (WRITE_LOCK) {
            ConfigStores.main().putBoolean(v2Key, excluded);
            CACHE_EPOCH.incrementAndGet();
            cache.put(accountUserId + ":" + dialogId, excluded);
        }
    }

    static boolean readLegacyExclusion(ConfigStore store, String legacyPrefix, long dialogId) {
        if (isEncryptedDialog(dialogId)) {
            int encId = getEncryptedChatId(dialogId);
            if (encId >= 0 && store.getBoolean(legacyPrefix + encId, false)) {
                return true;
            }
        }
        long absId = safeAbs(dialogId);
        return absId >= 0L && store.getBoolean(legacyPrefix + absId, false);
    }

    static boolean isEncryptedDialog(long dialogId) {
        return (dialogId & ENCRYPTED_DIALOG_FLAG) != 0L && (dialogId & ENCRYPTED_SIGN_MASK) == 0L;
    }

    static int getEncryptedChatId(long dialogId) {
        return (int) (dialogId & ENCRYPTED_CHAT_ID_MASK);
    }

    static long safeAbs(long value) {
        return value == Long.MIN_VALUE ? -1L : Math.abs(value);
    }

    private static long resolveUserId(int accountId) {
        try {
            return UserConfig.getInstance(accountId).getClientUserId();
        } catch (Throwable ignore) {
            return 0L;
        }
    }

    public static boolean matchesVersionedAccountDialogKey(String key, String prefix) {
        if (key == null || !key.startsWith(prefix)) {
            return false;
        }
        String rest = key.substring(prefix.length());
        int sep = rest.indexOf('_');
        if (sep <= 0 || sep >= rest.length() - 1) {
            return false;
        }
        return isValidPositiveLong(rest.substring(0, sep))
                && isValidSignedLong(rest.substring(sep + 1));
    }

    public static boolean matchesNonNegativeLongSuffix(String key, String prefix) {
        if (key == null || !key.startsWith(prefix)) {
            return false;
        }
        String suffix = key.substring(prefix.length());
        if (suffix.isEmpty()) {
            return false;
        }
        for (int i = 0; i < suffix.length(); i++) {
            char c = suffix.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        try {
            return Long.parseLong(suffix) >= 0L;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static boolean isValidPositiveLong(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        try {
            return Long.parseLong(text) > 0L;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static boolean isValidSignedLong(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        int start = 0;
        char first = text.charAt(0);
        if (first == '-') {
            if (text.length() == 1) {
                return false;
            }
            start = 1;
        } else if (first == '+') {
            return false;
        }
        for (int i = start; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        try {
            Long.parseLong(text);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }
}
