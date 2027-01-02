package io.github.chiyomeow.chiyogram.updater;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStore;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;

/**
 * Authoritative configuration for ChiyoGram's update channel.
 *
 * <p>Backed directly by the legacy key {@code AutoUpdateChannel} in {@code nkmrcfg}
 * so existing user preferences and backups remain 100% compatible.
 * Auto-update checks default to {@link #CHANNEL_OFF} (privacy-first default).
 *
 * <p>Because Android's {@code SharedPreferences.Editor.commit()} updates the in-memory map
 * before disk flush succeeds, failed commits roll back the in-memory store AND install a
 * targeted in-process dirty-memory guard if rollback itself fails, preventing unconfirmed
 * values from activating auto-checks during the current process lifetime.
 */
public final class UpdateConfig {

    public static final int CHANNEL_OFF = 0;
    public static final int CHANNEL_RELEASE = 1;
    public static final int CHANNEL_BETA = 2;

    public static final String KEY_AUTO_UPDATE_CHANNEL = "AutoUpdateChannel";
    public static final String KEY_UPDATE_CHANNEL_PROMPT_HANDLED = "update_channel_prompt_handled";

    /** Serializes read-modify-write and rollback transitions across updater config stores. */
    static final Object CHANNEL_WRITE_LOCK = new Object();

    private static final class DirtyChannelGuard {
        final int storeGeneration;
        final int dirtyAttemptedChannel;
        @NonNull
        final UpdateChannelPromptPolicy.ChannelInspection confirmedFallback;

        DirtyChannelGuard(
                int storeGeneration,
                int dirtyAttemptedChannel,
                @NonNull UpdateChannelPromptPolicy.ChannelInspection confirmedFallback
        ) {
            this.storeGeneration = storeGeneration;
            this.dirtyAttemptedChannel = dirtyAttemptedChannel;
            this.confirmedFallback = confirmedFallback;
        }
    }

    private static final class InFlightChannelWrite {
        final int storeGeneration;
        @NonNull
        final UpdateChannelPromptPolicy.ChannelInspection confirmedBefore;

        InFlightChannelWrite(
                int storeGeneration,
                @NonNull UpdateChannelPromptPolicy.ChannelInspection confirmedBefore
        ) {
            this.storeGeneration = storeGeneration;
            this.confirmedBefore = confirmedBefore;
        }
    }

    private static final class DirtyHandledGuard {
        final int storeGeneration;
        final boolean dirtyAttemptedValue;
        final boolean confirmedFallback;

        DirtyHandledGuard(int storeGeneration, boolean dirtyAttemptedValue, boolean confirmedFallback) {
            this.storeGeneration = storeGeneration;
            this.dirtyAttemptedValue = dirtyAttemptedValue;
            this.confirmedFallback = confirmedFallback;
        }
    }

    private static final class InFlightHandledWrite {
        final int storeGeneration;
        final boolean confirmedBefore;

        InFlightHandledWrite(int storeGeneration, boolean confirmedBefore) {
            this.storeGeneration = storeGeneration;
            this.confirmedBefore = confirmedBefore;
        }
    }

    private static final Map<String, InFlightChannelWrite> IN_FLIGHT_CHANNEL_WRITES = new ConcurrentHashMap<>();
    private static final Map<String, InFlightHandledWrite> IN_FLIGHT_HANDLED_WRITES = new ConcurrentHashMap<>();
    private static final Map<String, DirtyChannelGuard> DIRTY_CHANNEL_GUARDS = new ConcurrentHashMap<>();
    private static final Map<String, DirtyHandledGuard> DIRTY_HANDLED_GUARDS = new ConcurrentHashMap<>();

    public static final ConfigKey.IntKey AUTO_UPDATE_CHANNEL = ConfigRegistry.register(
            ConfigKey.intKey(
                    ConfigStores.STORE_MAIN,
                    KEY_AUTO_UPDATE_CHANNEL,
                    CHANNEL_OFF,
                    BackupPolicy.NORMAL,
                    ConfigScope.GLOBAL,
                    UpdateConfig::isValidChannel
            )
    );

    public static final ConfigKey.BooleanKey UPDATE_CHANNEL_PROMPT_HANDLED = ConfigRegistry.register(
            ConfigKey.booleanKey(
                    ConfigStores.STORE_UPDATER,
                    KEY_UPDATE_CHANNEL_PROMPT_HANDLED,
                    false,
                    BackupPolicy.DEVICE_ONLY,
                    ConfigScope.DEVICE
            )
    );

    private UpdateConfig() {
    }

    /**
     * Ensures updater configuration keys are registered in {@link ConfigRegistry},
     * including after {@link ConfigRegistry#clearForTesting()} or during early backup restore.
     *
     * <p>Strictly performs schema registration only — never clears in-process dirty-memory or
     * in-flight write protection state.
     */
    public static void register() {
        ConfigRegistry.register(AUTO_UPDATE_CHANNEL);
        ConfigRegistry.register(UPDATE_CHANNEL_PROMPT_HANDLED);
    }

    /**
     * Test-only hook to wipe in-process dirty-memory and in-flight write guards explicitly.
     */
    public static void resetRuntimeGuardsForTesting() {
        IN_FLIGHT_CHANNEL_WRITES.clear();
        IN_FLIGHT_HANDLED_WRITES.clear();
        DIRTY_CHANNEL_GUARDS.clear();
        DIRTY_HANDLED_GUARDS.clear();
    }

    static void clearDirtyChannelGuard(@Nullable String storeName) {
        if (storeName != null) {
            DIRTY_CHANNEL_GUARDS.remove(storeName);
        }
    }

    static boolean hasInFlightChannelWrite(@Nullable ConfigStore mainStore) {
        if (mainStore == null) {
            return false;
        }
        String storeName = safeStoreName(mainStore, ConfigStores.STORE_MAIN);
        InFlightChannelWrite inFlight = IN_FLIGHT_CHANNEL_WRITES.get(storeName);
        if (inFlight == null) {
            return false;
        }
        if (inFlight.storeGeneration != ConfigStores.getStoreGeneration()) {
            IN_FLIGHT_CHANNEL_WRITES.remove(storeName, inFlight);
            return false;
        }
        return true;
    }

    @Nullable
    static UpdateChannelPromptPolicy.ChannelInspection peekInFlightConfirmedChannel(
            @Nullable ConfigStore mainStore
    ) {
        if (mainStore == null) {
            return null;
        }
        String storeName = safeStoreName(mainStore, ConfigStores.STORE_MAIN);
        InFlightChannelWrite inFlight = IN_FLIGHT_CHANNEL_WRITES.get(storeName);
        if (inFlight == null) {
            return null;
        }
        if (inFlight.storeGeneration != ConfigStores.getStoreGeneration()) {
            IN_FLIGHT_CHANNEL_WRITES.remove(storeName, inFlight);
            return null;
        }
        return inFlight.confirmedBefore;
    }

    public static boolean isValidChannel(int channel) {
        return channel == CHANNEL_OFF || channel == CHANNEL_RELEASE || channel == CHANNEL_BETA;
    }

    public static int getChannel() {
        return getChannel(ConfigStores.main());
    }

    public static int getChannel(@Nullable ConfigStore mainStore) {
        UpdateChannelPromptPolicy.ChannelInspection inspection =
                UpdateChannelPromptPolicy.inspectChannel(mainStore);
        return inspection.presence == UpdateChannelPromptPolicy.ChannelPresence.VALID
                ? inspection.validChannel
                : CHANNEL_OFF;
    }

    public static void setChannel(int channel) {
        if (!isValidChannel(channel)) {
            throw new IllegalArgumentException("Unsupported update channel: " + channel);
        }
        synchronized (CHANNEL_WRITE_LOCK) {
            clearDirtyChannelGuard(ConfigStores.STORE_MAIN);
            AUTO_UPDATE_CHANNEL.set(channel);
        }
    }

    /**
     * Synchronously persists {@code channel} into {@code nkmrcfg} and returns whether the commit
     * succeeded. On failure, rolls back any memory-before-disk mutation and guards against dirty
     * in-memory reads if rollback also fails.
     */
    public static boolean setChannelCommit(int channel) {
        return setChannelCommit(ConfigStores.main(), channel);
    }

    public static boolean setChannelCommit(@Nullable ConfigStore mainStore, int channel) {
        if (!isValidChannel(channel)) {
            throw new IllegalArgumentException("Unsupported update channel: " + channel);
        }
        if (mainStore == null) {
            return false;
        }
        synchronized (CHANNEL_WRITE_LOCK) {
            String storeName = safeStoreName(mainStore, ConfigStores.STORE_MAIN);
            int generation = ConfigStores.getStoreGeneration();
            UpdateChannelPromptPolicy.ChannelInspection before =
                    UpdateChannelPromptPolicy.inspectChannel(mainStore);
            InFlightChannelWrite inFlight = new InFlightChannelWrite(generation, before);
            IN_FLIGHT_CHANNEL_WRITES.put(storeName, inFlight);
            try {
                boolean committed;
                try {
                    committed = mainStore.editCommit(editor -> editor.putInt(KEY_AUTO_UPDATE_CHANNEL, channel));
                } catch (RuntimeException e) {
                    committed = false;
                }
                if (committed) {
                    DIRTY_CHANNEL_GUARDS.remove(storeName);
                    return true;
                }

                rollbackFailedChannelWrite(mainStore, storeName, generation, before, channel);
                return false;
            } finally {
                IN_FLIGHT_CHANNEL_WRITES.remove(storeName, inFlight);
            }
        }
    }

    private static void rollbackFailedChannelWrite(
            @NonNull ConfigStore mainStore,
            @NonNull String storeName,
            int storeGeneration,
            @NonNull UpdateChannelPromptPolicy.ChannelInspection before,
            int attemptedChannel
    ) {
        try {
            if (before.presence == UpdateChannelPromptPolicy.ChannelPresence.ABSENT) {
                mainStore.remove(KEY_AUTO_UPDATE_CHANNEL);
            } else if (before.presence == UpdateChannelPromptPolicy.ChannelPresence.VALID) {
                mainStore.putInt(KEY_AUTO_UPDATE_CHANNEL, before.validChannel);
            }
        } catch (RuntimeException ignore) {
            // Fall through to raw verification and targeted dirty-memory guard.
        }

        UpdateChannelPromptPolicy.ChannelInspection afterRollback =
                UpdateChannelPromptPolicy.inspectChannelRaw(mainStore);
        boolean rollbackRestoredBefore = afterRollback.presence == before.presence
                && (before.presence != UpdateChannelPromptPolicy.ChannelPresence.VALID
                || afterRollback.validChannel == before.validChannel);
        if (rollbackRestoredBefore) {
            DIRTY_CHANNEL_GUARDS.remove(storeName);
        } else {
            DIRTY_CHANNEL_GUARDS.put(storeName, new DirtyChannelGuard(storeGeneration, attemptedChannel, before));
        }
    }

    @NonNull
    public static UpdateChannelPromptPolicy.ChannelInspection applyDirtyChannelGuardForStoreName(
            @Nullable String storeName,
            @NonNull UpdateChannelPromptPolicy.ChannelInspection rawInspection
    ) {
        if (storeName == null || storeName.isEmpty()) {
            return rawInspection;
        }
        int generation = ConfigStores.getStoreGeneration();
        InFlightChannelWrite inFlight = IN_FLIGHT_CHANNEL_WRITES.get(storeName);
        if (inFlight != null) {
            if (inFlight.storeGeneration == generation) {
                return inFlight.confirmedBefore;
            }
            IN_FLIGHT_CHANNEL_WRITES.remove(storeName, inFlight);
        }
        DirtyChannelGuard guard = DIRTY_CHANNEL_GUARDS.get(storeName);
        if (guard == null) {
            return rawInspection;
        }
        if (guard.storeGeneration != generation) {
            DIRTY_CHANNEL_GUARDS.remove(storeName, guard);
            return rawInspection;
        }
        if (rawInspection.presence == UpdateChannelPromptPolicy.ChannelPresence.VALID
                && rawInspection.validChannel == guard.dirtyAttemptedChannel) {
            return guard.confirmedFallback;
        }
        // External write or reset changed the store away from the failed dirty value.
        DIRTY_CHANNEL_GUARDS.remove(storeName, guard);
        return rawInspection;
    }

    @NonNull
    static UpdateChannelPromptPolicy.ChannelInspection applyDirtyChannelGuard(
            @Nullable ConfigStore mainStore,
            @NonNull UpdateChannelPromptPolicy.ChannelInspection rawInspection
    ) {
        if (mainStore == null) {
            return rawInspection;
        }
        return applyDirtyChannelGuardForStoreName(
                safeStoreName(mainStore, ConfigStores.STORE_MAIN),
                rawInspection
        );
    }

    public static boolean isPromptHandled() {
        return isPromptHandled(ConfigStores.updater());
    }

    public static boolean isPromptHandled(@Nullable ConfigStore updaterStore) {
        if (updaterStore == null) {
            return false;
        }
        String storeName = safeStoreName(updaterStore, ConfigStores.STORE_UPDATER);
        int generation = ConfigStores.getStoreGeneration();
        InFlightHandledWrite inFlight = IN_FLIGHT_HANDLED_WRITES.get(storeName);
        if (inFlight != null) {
            if (inFlight.storeGeneration == generation) {
                return inFlight.confirmedBefore;
            }
            IN_FLIGHT_HANDLED_WRITES.remove(storeName, inFlight);
        }
        boolean raw;
        try {
            raw = updaterStore.getBoolean(KEY_UPDATE_CHANNEL_PROMPT_HANDLED, false);
        } catch (RuntimeException e) {
            return false;
        }
        DirtyHandledGuard guard = DIRTY_HANDLED_GUARDS.get(storeName);
        if (guard != null) {
            if (guard.storeGeneration != generation) {
                DIRTY_HANDLED_GUARDS.remove(storeName, guard);
                return raw;
            }
            if (raw == guard.dirtyAttemptedValue) {
                return guard.confirmedFallback;
            }
            DIRTY_HANDLED_GUARDS.remove(storeName, guard);
        }
        return raw;
    }

    public static boolean markPromptHandledCommit() {
        return markPromptHandledCommit(ConfigStores.updater());
    }

    public static boolean markPromptHandledCommit(@Nullable ConfigStore updaterStore) {
        if (updaterStore == null) {
            return false;
        }
        synchronized (CHANNEL_WRITE_LOCK) {
            return markPromptHandledCommitLocked(updaterStore);
        }
    }

    /**
     * Re-verifies under {@link #CHANNEL_WRITE_LOCK} that {@code mainStore} still holds a confirmed
     * valid update channel before persisting {@code update_channel_prompt_handled=true}. Prevents
     * concurrent speculative or rolled-back channel writes from ever marking the prompt handled.
     */
    static boolean markPromptHandledIfConfirmedChannelValid(
            @Nullable ConfigStore mainStore,
            @Nullable ConfigStore updaterStore
    ) {
        if (mainStore == null || updaterStore == null) {
            return false;
        }
        synchronized (CHANNEL_WRITE_LOCK) {
            if (UpdateChannelPromptPolicy.inspectChannel(mainStore).presence
                    != UpdateChannelPromptPolicy.ChannelPresence.VALID) {
                return false;
            }
            if (isPromptHandled(updaterStore)) {
                return true;
            }
            return markPromptHandledCommitLocked(updaterStore);
        }
    }

    private static boolean markPromptHandledCommitLocked(@NonNull ConfigStore updaterStore) {
        String storeName = safeStoreName(updaterStore, ConfigStores.STORE_UPDATER);
        int generation = ConfigStores.getStoreGeneration();
        boolean before = isPromptHandled(updaterStore);
        InFlightHandledWrite inFlight = new InFlightHandledWrite(generation, before);
        IN_FLIGHT_HANDLED_WRITES.put(storeName, inFlight);
        try {
            boolean committed;
            try {
                committed = updaterStore.editCommit(editor -> editor.putBoolean(KEY_UPDATE_CHANNEL_PROMPT_HANDLED, true));
            } catch (RuntimeException e) {
                committed = false;
            }
            if (committed) {
                DIRTY_HANDLED_GUARDS.remove(storeName);
                return true;
            }

            if (!before) {
                try {
                    updaterStore.remove(KEY_UPDATE_CHANNEL_PROMPT_HANDLED);
                } catch (RuntimeException ignore) {
                }
                boolean afterRollback = false;
                try {
                    afterRollback = updaterStore.getBoolean(KEY_UPDATE_CHANNEL_PROMPT_HANDLED, false);
                } catch (RuntimeException ignore) {
                }
                if (afterRollback) {
                    DIRTY_HANDLED_GUARDS.put(storeName, new DirtyHandledGuard(generation, true, false));
                } else {
                    DIRTY_HANDLED_GUARDS.remove(storeName);
                }
            }
            return false;
        } finally {
            IN_FLIGHT_HANDLED_WRITES.remove(storeName, inFlight);
        }
    }

    public static boolean isAutoCheckEnabled() {
        return getChannel() != CHANNEL_OFF;
    }

    public static boolean includesPrerelease() {
        return getChannel() == CHANNEL_BETA;
    }

    public static boolean isReleaseAllowedForCurrentChannel(UpdateReleaseInfo release) {
        if (release == null) {
            return false;
        }
        return includesPrerelease() || !release.prerelease;
    }

    @NonNull
    private static String safeStoreName(@NonNull ConfigStore store, @NonNull String fallback) {
        try {
            String name = store.getName();
            return (name != null && !name.isEmpty()) ? name : fallback;
        } catch (RuntimeException e) {
            return fallback;
        }
    }
}
