package io.github.chiyomeow.chiyogram.features.messages.menus;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;

/**
 * Single authoritative bitmask configuration for default checkboxes in Telegram's delete-message
 * confirmation dialog ({@code DefaultDeleteMenu} in {@code nkmrcfg}).
 *
 * <p>Bit layout (preserved from legacy {@code NaConfig.defaultDeleteMenu*}):
 * <ul>
 *   <li>Bit 3 ({@code 1 << 3 = 8}): Ban user(s) ({@code DeleteBanUsers})</li>
 *   <li>Bit 2 ({@code 1 << 2 = 4}): Report spam ({@code DeleteReportSpam})</li>
 *   <li>Bit 1 ({@code 1 << 1 = 2}): Delete all from user ({@code DeleteAll})</li>
 *   <li>Bit 0 ({@code 1 << 0 = 1}): Do actions in common groups ({@code DoActionsInCommonGroups})</li>
 * </ul>
 *
 * <p>Only {@code DefaultDeleteMenu} is persisted as a single integer; the four individual toggles
 * are stateless bit views over that integer, and all read-modify-write updates preserve unknown
 * high bits outside {@code 0x0F}.
 */
public final class DeleteMenuDefaults {

    public static final String KEY_DEFAULT_DELETE_MENU = "DefaultDeleteMenu";

    public static final int BIT_DO_ACTIONS_IN_COMMON_GROUPS = 0;
    public static final int BIT_DELETE_ALL = 1;
    public static final int BIT_REPORT_SPAM = 2;
    public static final int BIT_BAN_USERS = 3;

    public static final int MASK_DO_ACTIONS_IN_COMMON_GROUPS = 1 << BIT_DO_ACTIONS_IN_COMMON_GROUPS;
    public static final int MASK_DELETE_ALL = 1 << BIT_DELETE_ALL;
    public static final int MASK_REPORT_SPAM = 1 << BIT_REPORT_SPAM;
    public static final int MASK_BAN_USERS = 1 << BIT_BAN_USERS;

    public static final ConfigKey.IntKey DEFAULT_DELETE_MENU = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            KEY_DEFAULT_DELETE_MENU,
            0,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            null
    );

    private static final Object BITMASK_LOCK = new Object();

    static {
        registerAll();
    }

    private DeleteMenuDefaults() {
    }

    public static void registerAll() {
        ConfigRegistry.register(DEFAULT_DELETE_MENU);
    }

    public static int getBitmask() {
        return DEFAULT_DELETE_MENU.get();
    }

    public static void setBitmask(int bitmask) {
        synchronized (BITMASK_LOCK) {
            DEFAULT_DELETE_MENU.set(bitmask);
        }
    }

    public static boolean isFlagEnabled(int mask) {
        return (DEFAULT_DELETE_MENU.get() & mask) != 0;
    }

    public static void setFlagEnabled(int mask, boolean enabled) {
        synchronized (BITMASK_LOCK) {
            int current = DEFAULT_DELETE_MENU.get();
            int updated = enabled ? (current | mask) : (current & ~mask);
            DEFAULT_DELETE_MENU.set(updated);
        }
    }

    public static boolean toggleFlag(int mask) {
        synchronized (BITMASK_LOCK) {
            int current = DEFAULT_DELETE_MENU.get();
            boolean next = (current & mask) == 0;
            int updated = next ? (current | mask) : (current & ~mask);
            DEFAULT_DELETE_MENU.set(updated);
            return next;
        }
    }

    public static boolean isBanUsersEnabled() {
        return isFlagEnabled(MASK_BAN_USERS);
    }

    public static void setBanUsersEnabled(boolean enabled) {
        setFlagEnabled(MASK_BAN_USERS, enabled);
    }

    public static boolean isReportSpamEnabled() {
        return isFlagEnabled(MASK_REPORT_SPAM);
    }

    public static void setReportSpamEnabled(boolean enabled) {
        setFlagEnabled(MASK_REPORT_SPAM, enabled);
    }

    public static boolean isDeleteAllEnabled() {
        return isFlagEnabled(MASK_DELETE_ALL);
    }

    public static void setDeleteAllEnabled(boolean enabled) {
        setFlagEnabled(MASK_DELETE_ALL, enabled);
    }

    public static boolean isDoActionsInCommonGroupsEnabled() {
        return isFlagEnabled(MASK_DO_ACTIONS_IN_COMMON_GROUPS);
    }

    public static void setDoActionsInCommonGroupsEnabled(boolean enabled) {
        setFlagEnabled(MASK_DO_ACTIONS_IN_COMMON_GROUPS, enabled);
    }

    /**
     * Returns the 4-element checkbox defaults expected by {@code AlertsCreator} in exact order:
     * {@code [banUsers, reportSpam, deleteAll, doActionsInCommonGroups]} from one atomic snapshot.
     */
    public static boolean[] getDeleteMenuChecks() {
        int mask = DEFAULT_DELETE_MENU.get();
        return new boolean[]{
                (mask & MASK_BAN_USERS) != 0,
                (mask & MASK_REPORT_SPAM) != 0,
                (mask & MASK_DELETE_ALL) != 0,
                (mask & MASK_DO_ACTIONS_IN_COMMON_GROUPS) != 0
        };
    }
}
