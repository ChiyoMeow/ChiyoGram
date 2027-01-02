package io.github.chiyomeow.chiyogram.features.privacy.ghostmode;

import java.util.Map;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStore;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import org.telegram.tlgen.*;

/**
 * Authoritative configuration for Ghost Mode switches, lock flags, stealth scheduling,
 * story prompt protection, and silent-by-default sending modes.
 *
 * <p>Preserves exact physical keys in {@code nkmrcfg} while making multi-key toggles and
 * {@code SilentMessageByDefaultMode}/{@code SilentMessageByDefault} updates atomic via
 * {@link ConfigStore#edit(java.util.function.Consumer)}.
 */
public final class GhostConfig {

    public static final int SILENT_SEND_NEVER = 0;
    public static final int SILENT_SEND_IN_GHOST_MODE = 1;
    public static final int SILENT_SEND_ALWAYS = 2;

    public static final int MAX_LOCKED_SWITCHES = 4;

    public static final String KEY_SEND_READ_MESSAGE_PACKETS = "sendReadMessagePackets";
    public static final String KEY_SEND_READ_STORIES_PACKETS = "sendReadStoriesPackets";
    public static final String KEY_SEND_ONLINE_PACKETS = "sendOnlinePackets";
    public static final String KEY_SEND_UPLOAD_PROGRESS = "sendUploadProgress";
    public static final String KEY_SEND_OFFLINE_PACKET_AFTER_ONLINE = "sendOfflinePacketAfterOnline";

    public static final String KEY_SEND_READ_MESSAGE_PACKETS_LOCKED = "sendReadMessagePacketsLocked";
    public static final String KEY_SEND_READ_STORIES_PACKETS_LOCKED = "sendReadStoriesPacketsLocked";
    public static final String KEY_SEND_ONLINE_PACKETS_LOCKED = "sendOnlinePacketsLocked";
    public static final String KEY_SEND_UPLOAD_PROGRESS_LOCKED = "sendUploadProgressLocked";
    public static final String KEY_SEND_OFFLINE_PACKET_AFTER_ONLINE_LOCKED = "sendOfflinePacketAfterOnlineLocked";

    public static final String KEY_MARK_READ_AFTER_SEND = "markReadAfterSend";
    public static final String KEY_SHOW_GHOST_IN_DRAWER = "showGhostInDrawer";
    public static final String KEY_SHOW_GHOST_MODE_STATUS = "showGhostModeStatus";
    public static final String KEY_USE_SCHEDULED_MESSAGES = "UseScheduledMessages";
    public static final String KEY_PROMPT_GHOST_BEFORE_STORY = "PromptGhostBeforeStory";
    public static final String KEY_SILENT_MESSAGE_BY_DEFAULT_MODE = "SilentMessageByDefaultMode";
    public static final String KEY_SILENT_MESSAGE_BY_DEFAULT = "SilentMessageByDefault";

    public static final ConfigKey.BooleanKey SEND_READ_MESSAGE_PACKETS = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN, KEY_SEND_READ_MESSAGE_PACKETS, true, BackupPolicy.NORMAL, ConfigScope.GLOBAL);
    public static final ConfigKey.BooleanKey SEND_READ_STORIES_PACKETS = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN, KEY_SEND_READ_STORIES_PACKETS, true, BackupPolicy.NORMAL, ConfigScope.GLOBAL);
    public static final ConfigKey.BooleanKey SEND_ONLINE_PACKETS = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN, KEY_SEND_ONLINE_PACKETS, true, BackupPolicy.NORMAL, ConfigScope.GLOBAL);
    public static final ConfigKey.BooleanKey SEND_UPLOAD_PROGRESS = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN, KEY_SEND_UPLOAD_PROGRESS, true, BackupPolicy.NORMAL, ConfigScope.GLOBAL);
    public static final ConfigKey.BooleanKey SEND_OFFLINE_PACKET_AFTER_ONLINE = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN, KEY_SEND_OFFLINE_PACKET_AFTER_ONLINE, false, BackupPolicy.NORMAL, ConfigScope.GLOBAL);

    public static final ConfigKey.BooleanKey SEND_READ_MESSAGE_PACKETS_LOCKED = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN, KEY_SEND_READ_MESSAGE_PACKETS_LOCKED, false, BackupPolicy.NORMAL, ConfigScope.GLOBAL);
    public static final ConfigKey.BooleanKey SEND_READ_STORIES_PACKETS_LOCKED = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN, KEY_SEND_READ_STORIES_PACKETS_LOCKED, false, BackupPolicy.NORMAL, ConfigScope.GLOBAL);
    public static final ConfigKey.BooleanKey SEND_ONLINE_PACKETS_LOCKED = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN, KEY_SEND_ONLINE_PACKETS_LOCKED, false, BackupPolicy.NORMAL, ConfigScope.GLOBAL);
    public static final ConfigKey.BooleanKey SEND_UPLOAD_PROGRESS_LOCKED = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN, KEY_SEND_UPLOAD_PROGRESS_LOCKED, false, BackupPolicy.NORMAL, ConfigScope.GLOBAL);
    public static final ConfigKey.BooleanKey SEND_OFFLINE_PACKET_AFTER_ONLINE_LOCKED = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN, KEY_SEND_OFFLINE_PACKET_AFTER_ONLINE_LOCKED, false, BackupPolicy.NORMAL, ConfigScope.GLOBAL);

    public static final ConfigKey.BooleanKey MARK_READ_AFTER_SEND = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN, KEY_MARK_READ_AFTER_SEND, true, BackupPolicy.NORMAL, ConfigScope.GLOBAL);
    public static final ConfigKey.BooleanKey SHOW_GHOST_IN_DRAWER = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN, KEY_SHOW_GHOST_IN_DRAWER, true, BackupPolicy.NORMAL, ConfigScope.GLOBAL);
    public static final ConfigKey.BooleanKey SHOW_GHOST_MODE_STATUS = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN, KEY_SHOW_GHOST_MODE_STATUS, false, BackupPolicy.NORMAL, ConfigScope.GLOBAL);
    public static final ConfigKey.BooleanKey USE_SCHEDULED_MESSAGES = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN, KEY_USE_SCHEDULED_MESSAGES, false, BackupPolicy.NORMAL, ConfigScope.GLOBAL);
    public static final ConfigKey.BooleanKey PROMPT_GHOST_BEFORE_STORY = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN, KEY_PROMPT_GHOST_BEFORE_STORY, false, BackupPolicy.NORMAL, ConfigScope.GLOBAL);
    public static final ConfigKey.IntKey SILENT_MESSAGE_BY_DEFAULT_MODE = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            KEY_SILENT_MESSAGE_BY_DEFAULT_MODE,
            SILENT_SEND_NEVER,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            v -> v >= SILENT_SEND_NEVER && v <= SILENT_SEND_ALWAYS
    );
    public static final ConfigKey.BooleanKey SILENT_MESSAGE_BY_DEFAULT = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN, KEY_SILENT_MESSAGE_BY_DEFAULT, false, BackupPolicy.NORMAL, ConfigScope.GLOBAL);

    public enum CoreSwitch {
        READ_MESSAGE_PACKETS(SEND_READ_MESSAGE_PACKETS, SEND_READ_MESSAGE_PACKETS_LOCKED, false),
        READ_STORIES_PACKETS(SEND_READ_STORIES_PACKETS, SEND_READ_STORIES_PACKETS_LOCKED, false),
        ONLINE_PACKETS(SEND_ONLINE_PACKETS, SEND_ONLINE_PACKETS_LOCKED, false),
        UPLOAD_PROGRESS(SEND_UPLOAD_PROGRESS, SEND_UPLOAD_PROGRESS_LOCKED, false),
        OFFLINE_AFTER_ONLINE(SEND_OFFLINE_PACKET_AFTER_ONLINE, SEND_OFFLINE_PACKET_AFTER_ONLINE_LOCKED, true);

        public final ConfigKey.BooleanKey toggleKey;
        public final ConfigKey.BooleanKey lockedKey;
        /** Raw stored boolean value that represents Ghost Mode being ON for this switch. */
        public final boolean ghostEnabledRawValue;

        CoreSwitch(ConfigKey.BooleanKey toggleKey, ConfigKey.BooleanKey lockedKey, boolean ghostEnabledRawValue) {
            this.toggleKey = toggleKey;
            this.lockedKey = lockedKey;
            this.ghostEnabledRawValue = ghostEnabledRawValue;
        }

        public boolean isInGhostState() {
            return toggleKey.get() == ghostEnabledRawValue;
        }

        public boolean isLocked() {
            return lockedKey.get();
        }
    }

    private static final Object TOGGLE_LOCK = new Object();

    static {
        registerAll();
    }

    private GhostConfig() {
    }

    public static void registerAll() {
        ConfigRegistry.register(SEND_READ_MESSAGE_PACKETS);
        ConfigRegistry.register(SEND_READ_STORIES_PACKETS);
        ConfigRegistry.register(SEND_ONLINE_PACKETS);
        ConfigRegistry.register(SEND_UPLOAD_PROGRESS);
        ConfigRegistry.register(SEND_OFFLINE_PACKET_AFTER_ONLINE);
        ConfigRegistry.register(SEND_READ_MESSAGE_PACKETS_LOCKED);
        ConfigRegistry.register(SEND_READ_STORIES_PACKETS_LOCKED);
        ConfigRegistry.register(SEND_ONLINE_PACKETS_LOCKED);
        ConfigRegistry.register(SEND_UPLOAD_PROGRESS_LOCKED);
        ConfigRegistry.register(SEND_OFFLINE_PACKET_AFTER_ONLINE_LOCKED);
        ConfigRegistry.register(MARK_READ_AFTER_SEND);
        ConfigRegistry.register(SHOW_GHOST_IN_DRAWER);
        ConfigRegistry.register(SHOW_GHOST_MODE_STATUS);
        ConfigRegistry.register(USE_SCHEDULED_MESSAGES);
        ConfigRegistry.register(PROMPT_GHOST_BEFORE_STORY);
        ConfigRegistry.register(SILENT_MESSAGE_BY_DEFAULT_MODE);
        ConfigRegistry.register(SILENT_MESSAGE_BY_DEFAULT);
    }

    /**
     * Migrates legacy {@code SilentMessageByDefault=true} to
     * {@code SilentMessageByDefaultMode=SILENT_SEND_ALWAYS} when the mode key has never been set.
     */
    public static void migrateLegacy() {
        ConfigStore store = ConfigStores.main();
        if (!store.contains(KEY_SILENT_MESSAGE_BY_DEFAULT_MODE)
                && store.getBoolean(KEY_SILENT_MESSAGE_BY_DEFAULT, false)) {
            SILENT_MESSAGE_BY_DEFAULT_MODE.set(SILENT_SEND_ALWAYS);
        }
    }

    /**
     * Returns whether Ghost Mode is currently active.
     *
     * <p>Evaluates all unlocked core switches; if all five switches happen to be locked
     * (for instance, from an externally edited backup), falls back to checking all five
     * switches instead of blindly returning {@code true}.
     */
    public static boolean isGhostModeActive() {
        synchronized (TOGGLE_LOCK) {
            int unlockedCount = 0;
            boolean allUnlockedInGhostState = true;
            boolean allSwitchesInGhostState = true;
            for (CoreSwitch sw : CoreSwitch.values()) {
                boolean inGhostState = sw.isInGhostState();
                if (!inGhostState) {
                    allSwitchesInGhostState = false;
                }
                if (!sw.isLocked()) {
                    unlockedCount++;
                    if (!inGhostState) {
                        allUnlockedInGhostState = false;
                    }
                }
            }
            return unlockedCount > 0 ? allUnlockedInGhostState : allSwitchesInGhostState;
        }
    }

    public static int getSelectedCoreSwitchCount() {
        int count = 0;
        for (CoreSwitch sw : CoreSwitch.values()) {
            if (sw.isInGhostState()) {
                count++;
            }
        }
        return count;
    }

    public static int getLockedCoreSwitchCount() {
        int count = 0;
        for (CoreSwitch sw : CoreSwitch.values()) {
            if (sw.isLocked()) {
                count++;
            }
        }
        return count;
    }

    /**
     * Locks or unlocks one core switch while enforcing {@link #MAX_LOCKED_SWITCHES} (4/5).
     *
     * @return {@code true} if the requested state is now active, {@code false} if locking was
     *         rejected because four switches are already locked.
     */
    public static boolean trySetLocked(CoreSwitch sw, boolean locked) {
        if (sw == null) {
            return false;
        }
        synchronized (TOGGLE_LOCK) {
            boolean currentlyLocked = sw.isLocked();
            if (currentlyLocked == locked) {
                return true;
            }
            if (locked && getLockedCoreSwitchCount() >= MAX_LOCKED_SWITCHES) {
                return false;
            }
            sw.lockedKey.set(locked);
            return true;
        }
    }

    /**
     * Atomically updates every unlocked core Ghost Mode switch in a single store batch commit.
     */
    public static void setGhostMode(boolean enabled) {
        synchronized (TOGGLE_LOCK) {
            ConfigStore store = ConfigStores.main();
            store.edit(editor -> {
                for (CoreSwitch sw : CoreSwitch.values()) {
                    if (!sw.isLocked()) {
                        boolean rawValue = enabled ? sw.ghostEnabledRawValue : !sw.ghostEnabledRawValue;
                        editor.putBoolean(sw.toggleKey.getKey(), rawValue);
                    }
                }
            });
        }
    }

    /**
     * Atomically toggles Ghost Mode and returns the new effective active state.
     */
    public static boolean toggleGhostModeState() {
        synchronized (TOGGLE_LOCK) {
            boolean newState = !isGhostModeActive();
            setGhostMode(newState);
            return newState;
        }
    }

    /**
     * Computes the {@code offline} flag to send in {@code TLMethod_account_updateStatus} right after
     * toggling Ghost Mode to {@code newGhostState}.
     *
     * <ul>
     *     <li>Enabling Ghost Mode ({@code true}) -> {@code offline = true}.</li>
     *     <li>Disabling Ghost Mode ({@code false}) -> {@code offline = false} (go online) unless
     *         {@code sendOnlinePackets} is still disabled (e.g., locked) or
     *         {@code sendOfflinePacketAfterOnline} is still enabled (e.g., locked).</li>
     * </ul>
     */
    public static boolean shouldSendOfflineAfterToggle(boolean newGhostState) {
        if (newGhostState) {
            return true;
        }
        return !SEND_ONLINE_PACKETS.get() || SEND_OFFLINE_PACKET_AFTER_ONLINE.get();
    }

    public static CoreSwitch findCoreSwitchByToggleKey(String key) {
        if (key == null) {
            return null;
        }
        for (CoreSwitch sw : CoreSwitch.values()) {
            if (sw.toggleKey.getKey().equals(key)) {
                return sw;
            }
        }
        return null;
    }

    public static CoreSwitch findCoreSwitchByLockedKey(String key) {
        if (key == null) {
            return null;
        }
        for (CoreSwitch sw : CoreSwitch.values()) {
            if (sw.lockedKey.getKey().equals(key)) {
                return sw;
            }
        }
        return null;
    }

    /**
     * Validates whether a deep link or UI action is allowed to overwrite {@code key}.
     * Prevents locked Ghost Mode switches from being modified and prevents locking all 5 switches.
     */
    public static boolean canModifyKey(String key, Object proposedValue) {
        CoreSwitch toggleSwitch = findCoreSwitchByToggleKey(key);
        if (toggleSwitch != null) {
            return !toggleSwitch.isLocked();
        }
        CoreSwitch lockSwitch = findCoreSwitchByLockedKey(key);
        if (lockSwitch != null && Boolean.TRUE.equals(proposedValue)) {
            return lockSwitch.isLocked() || getLockedCoreSwitchCount() < MAX_LOCKED_SWITCHES;
        }
        return true;
    }

    /**
     * Atomically updates {@code SilentMessageByDefaultMode} and its legacy compatibility flag
     * {@code SilentMessageByDefault}.
     */
    public static void setSilentMessageByDefaultMode(int mode) {
        int clamped = (mode >= SILENT_SEND_NEVER && mode <= SILENT_SEND_ALWAYS) ? mode : SILENT_SEND_NEVER;
        ConfigStores.main().edit(editor -> {
            editor.putInt(KEY_SILENT_MESSAGE_BY_DEFAULT_MODE, clamped);
            editor.putBoolean(KEY_SILENT_MESSAGE_BY_DEFAULT, clamped == SILENT_SEND_ALWAYS);
        });
    }

    /**
     * Evaluates the effective silent-send behavior taking {@link #isGhostModeActive()} into account.
     */
    public static boolean isSilentMessageByDefaultEffective() {
        int mode = SILENT_MESSAGE_BY_DEFAULT_MODE.get();
        if (mode == SILENT_SEND_ALWAYS) {
            return true;
        }
        if (mode == SILENT_SEND_IN_GHOST_MODE) {
            return isGhostModeActive();
        }
        return false;
    }

    /**
     * Reconciles imported backup entries for Ghost Mode lock invariants and
     * {@code SilentMessageByDefaultMode}/{@code SilentMessageByDefault} pairing.
     */
    public static void reconcileImportedPreferences(
            Map<String, Object> importedNeko,
            Map<String, ?> existingNeko
    ) {
        if (importedNeko == null) {
            return;
        }

        // 1. Reconcile SilentMessageByDefaultMode <-> SilentMessageByDefault
        if (importedNeko.containsKey(KEY_SILENT_MESSAGE_BY_DEFAULT_MODE)
                && importedNeko.get(KEY_SILENT_MESSAGE_BY_DEFAULT_MODE) instanceof Integer) {
            int mode = (Integer) importedNeko.get(KEY_SILENT_MESSAGE_BY_DEFAULT_MODE);
            importedNeko.put(KEY_SILENT_MESSAGE_BY_DEFAULT, mode == SILENT_SEND_ALWAYS);
        } else if (importedNeko.containsKey(KEY_SILENT_MESSAGE_BY_DEFAULT)
                && importedNeko.get(KEY_SILENT_MESSAGE_BY_DEFAULT) instanceof Boolean) {
            boolean legacySilent = (Boolean) importedNeko.get(KEY_SILENT_MESSAGE_BY_DEFAULT);
            if (legacySilent) {
                importedNeko.put(KEY_SILENT_MESSAGE_BY_DEFAULT_MODE, SILENT_SEND_ALWAYS);
            } else {
                Object existingMode = existingNeko != null ? existingNeko.get(KEY_SILENT_MESSAGE_BY_DEFAULT_MODE) : null;
                if (!(existingMode instanceof Integer) || ((Integer) existingMode) == SILENT_SEND_ALWAYS) {
                    importedNeko.put(KEY_SILENT_MESSAGE_BY_DEFAULT_MODE, SILENT_SEND_NEVER);
                }
            }
        }

        // 2. Prevent backups from locking all 5 core switches simultaneously (max 4/5).
        int effectiveLocked = 0;
        for (CoreSwitch sw : CoreSwitch.values()) {
            String lockKey = sw.lockedKey.getKey();
            boolean lockedAfterImport;
            if (importedNeko.containsKey(lockKey) && importedNeko.get(lockKey) instanceof Boolean) {
                lockedAfterImport = (Boolean) importedNeko.get(lockKey);
            } else if (existingNeko != null && existingNeko.get(lockKey) instanceof Boolean) {
                lockedAfterImport = (Boolean) existingNeko.get(lockKey);
            } else {
                lockedAfterImport = false;
            }
            if (lockedAfterImport) {
                effectiveLocked++;
            }
        }
        if (effectiveLocked > MAX_LOCKED_SWITCHES) {
            // Release the last imported lock (or OFFLINE_AFTER_ONLINE as fallback) so <= 4 remain locked.
            CoreSwitch[] switches = CoreSwitch.values();
            for (int i = switches.length - 1; i >= 0 && effectiveLocked > MAX_LOCKED_SWITCHES; i--) {
                String lockKey = switches[i].lockedKey.getKey();
                if (Boolean.TRUE.equals(importedNeko.get(lockKey))) {
                    importedNeko.put(lockKey, false);
                    effectiveLocked--;
                }
            }
        }
    }
}
