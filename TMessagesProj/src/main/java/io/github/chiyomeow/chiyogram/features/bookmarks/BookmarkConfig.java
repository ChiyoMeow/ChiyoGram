package io.github.chiyomeow.chiyogram.features.bookmarks;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.core.config.ConfigValueType;

/**
 * Authoritative configuration and dynamic backup key rules for message bookmarks.
 */
public final class BookmarkConfig {

    public static final String KEY_SHOW_ADD_TO_BOOKMARK = "ShowAddToBookmark";
    public static final String KEY_PREFIX = "nax_bookmarks_";
    public static final String LEGACY_KEY_PREFIX = "nax_bookmarks_v1_";
    public static final String ORPHANED_LEGACY_KEY_PREFIX = "nax_bookmarks_orphaned_v1_";
    public static final String CURRENT_KEY_PREFIX = "nax_bookmarks_v2_";

    public static final ConfigKey.BooleanKey SHOW_ADD_TO_BOOKMARK = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_SHOW_ADD_TO_BOOKMARK,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    /**
     * Slot-indexed v1 bookmark keys ({@code nax_bookmarks_v1_<slot>_<dialogId>}) carry no
     * verifiable Telegram {@code userId} across devices or reinstalls; mark them
     * {@link BackupPolicy#DEVICE_ONLY} so backups only transfer account-bound v2 keys and never
     * misattribute one account's bookmarks to another account reusing the same slot.
     */
    private static final ConfigRegistry.DynamicKeyRule RULE_BOOKMARKS_V1 = new ConfigRegistry.DynamicKeyRule(
            ConfigStores.STORE_MAIN,
            "bookmarksV1",
            key -> matchesBookmarkKey(key, LEGACY_KEY_PREFIX, true),
            ConfigValueType.STRING,
            BackupPolicy.DEVICE_ONLY,
            ConfigScope.USER_DIALOG
    );

    private static final ConfigRegistry.DynamicKeyRule RULE_BOOKMARKS_ORPHANED_V1 = new ConfigRegistry.DynamicKeyRule(
            ConfigStores.STORE_MAIN,
            "bookmarksOrphanedV1",
            key -> matchesBookmarkKey(key, ORPHANED_LEGACY_KEY_PREFIX, true),
            ConfigValueType.STRING,
            BackupPolicy.DEVICE_ONLY,
            ConfigScope.USER_DIALOG
    );

    private static final ConfigRegistry.DynamicKeyRule RULE_BOOKMARKS_V2 = new ConfigRegistry.DynamicKeyRule(
            ConfigStores.STORE_MAIN,
            "bookmarksV2",
            key -> matchesBookmarkKey(key, CURRENT_KEY_PREFIX, false),
            ConfigValueType.STRING,
            BackupPolicy.NORMAL,
            ConfigScope.USER_DIALOG
    );

    static {
        registerAll();
    }

    private BookmarkConfig() {
    }

    public static void registerAll() {
        ConfigRegistry.register(SHOW_ADD_TO_BOOKMARK);
        ConfigRegistry.registerDynamicRule(RULE_BOOKMARKS_V1);
        ConfigRegistry.registerDynamicRule(RULE_BOOKMARKS_ORPHANED_V1);
        ConfigRegistry.registerDynamicRule(RULE_BOOKMARKS_V2);
    }

    public static boolean matchesBookmarkKey(String key, String prefix, boolean requireNonNegativeOwner) {
        if (key == null || !key.startsWith(prefix)) {
            return false;
        }
        String rest = key.substring(prefix.length());
        int separator = rest.indexOf('_');
        if (separator <= 0 || separator >= rest.length() - 1) {
            return false;
        }
        String ownerPart = rest.substring(0, separator);
        String dialogPart = rest.substring(separator + 1);
        boolean ownerValid = requireNonNegativeOwner
                ? isValidNonNegativeLong(ownerPart)
                : isValidSignedLong(ownerPart);
        return ownerValid && isValidSignedLong(dialogPart);
    }

    private static boolean isValidNonNegativeLong(String text) {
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
            return Long.parseLong(text) >= 0L;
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
