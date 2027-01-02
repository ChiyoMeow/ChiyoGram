package io.github.chiyomeow.chiyogram.updater;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;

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

    static final int MAX_SEQLOCK_RETRIES = 64;

    private static final class DirtyChannelGuard {
        final int storeGeneration;
        @NonNull
        final UpdateChannelPromptPolicy.ChannelInspection dirtyObservedRaw;
        @NonNull
        final UpdateChannelPromptPolicy.ChannelInspection confirmedFallback;

        DirtyChannelGuard(
                int storeGeneration,
                @NonNull UpdateChannelPromptPolicy.ChannelInspection dirtyObservedRaw,
                @NonNull UpdateChannelPromptPolicy.ChannelInspection confirmedFallback
        ) {
            this.storeGeneration = storeGeneration;
            this.dirtyObservedRaw = dirtyObservedRaw;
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

    public static final class GuardedChannelWriteResult {
        public final boolean committed;
        @NonNull
        public final UpdateChannelPromptPolicy.ChannelInspection confirmedBefore;

        GuardedChannelWriteResult(
                boolean committed,
                @NonNull UpdateChannelPromptPolicy.ChannelInspection confirmedBefore
        ) {
            this.committed = committed;
            this.confirmedBefore = confirmedBefore;
        }
    }

    private static final Map<String, AtomicLong> CHANNEL_WRITE_SEQS = new ConcurrentHashMap<>();
    private static final Map<String, AtomicLong> HANDLED_WRITE_SEQS = new ConcurrentHashMap<>();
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
        CHANNEL_WRITE_SEQS.clear();
        HANDLED_WRITE_SEQS.clear();
    }

    @NonNull
    private static AtomicLong channelWriteSeq(@NonNull String storeName) {
        return CHANNEL_WRITE_SEQS.computeIfAbsent(storeName, ignored -> new AtomicLong(0L));
    }

    @NonNull
    private static AtomicLong handledWriteSeq(@NonNull String storeName) {
        return HANDLED_WRITE_SEQS.computeIfAbsent(storeName, ignored -> new AtomicLong(0L));
    }

    static void clearDirtyChannelGuard(@Nullable String storeName) {
        if (storeName != null) {
            DIRTY_CHANNEL_GUARDS.remove(storeName);
            channelWriteSeq(storeName).addAndGet(2L);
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
            @Nullable String storeName
    ) {
        if (storeName == null || storeName.isEmpty()) {
            return null;
        }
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

    @Nullable
    private static Boolean peekInFlightConfirmedHandled(@Nullable String storeName) {
        if (storeName == null || storeName.isEmpty()) {
            return null;
        }
        InFlightHandledWrite inFlight = IN_FLIGHT_HANDLED_WRITES.get(storeName);
        if (inFlight == null) {
            return null;
        }
        if (inFlight.storeGeneration != ConfigStores.getStoreGeneration()) {
            IN_FLIGHT_HANDLED_WRITES.remove(storeName, inFlight);
            return null;
        }
        return inFlight.confirmedBefore;
    }

    /**
     * Lock-free seqlock read of the confirmed update channel state for {@code storeName}.
     * Never blocks callers (including Android's UI thread) on disk locks: if a write is in flight,
     * immediately serves its confirmed pre-write snapshot; if a write overlapped the raw store
     * read, retries until a consistent snapshot is observed.
     */
    @NonNull
    static UpdateChannelPromptPolicy.ChannelInspection readConfirmedChannelWithSeqlock(
            @NonNull String storeName,
            @NonNull Supplier<UpdateChannelPromptPolicy.ChannelInspection> rawInspector
    ) {
        AtomicLong seq = channelWriteSeq(storeName);
        for (int attempt = 0; attempt < MAX_SEQLOCK_RETRIES; attempt++) {
            long seqBefore = seq.get();
            if ((seqBefore & 1L) != 0L) {
                UpdateChannelPromptPolicy.ChannelInspection inFlight = peekInFlightConfirmedChannel(storeName);
                if (inFlight != null) {
                    return inFlight;
                }
                continue;
            }
            UpdateChannelPromptPolicy.ChannelInspection raw = rawInspector.get();
            DirtyChannelGuard guard = activeDirtyChannelGuard(storeName);
            UpdateChannelPromptPolicy.ChannelInspection resolved = resolveWithDirtyGuard(guard, raw);
            long seqAfter = seq.get();
            if (seqBefore == seqAfter) {
                pruneStaleDirtyChannelGuardIfMoved(storeName, guard, raw);
                return resolved;
            }
        }
        UpdateChannelPromptPolicy.ChannelInspection inFlight = peekInFlightConfirmedChannel(storeName);
        if (inFlight != null) {
            return inFlight;
        }
        UpdateChannelPromptPolicy.ChannelInspection raw = rawInspector.get();
        return resolveWithDirtyGuard(activeDirtyChannelGuard(storeName), raw);
    }

    @NonNull
    public static UpdateChannelPromptPolicy.ChannelInspection readConfirmedChannelSnapshotForStoreName(
            @NonNull String storeName,
            @NonNull Supplier<Map<String, ?>> rawMapSupplier
    ) {
        Objects.requireNonNull(storeName, "storeName");
        Objects.requireNonNull(rawMapSupplier, "rawMapSupplier");
        return readConfirmedChannelWithSeqlock(
                storeName,
                () -> UpdateChannelPromptPolicy.inspectRawMap(safeReadMap(rawMapSupplier))
        );
    }

    /**
     * Returns a copy of {@code storeName}'s raw preferences map sanitized for settings export so
     * unconfirmed in-flight writes, rolled-back dirty memory values, and corrupt entries are never
     * exported into a backup file. Confirmed valid channels ({@code 0}, {@code 1}, {@code 2}) are
     * preserved; absent or corrupt confirmed states omit {@link #KEY_AUTO_UPDATE_CHANNEL}.
     */
    @NonNull
    public static Map<String, ?> sanitizeMainStoreSnapshotForExport(
            @NonNull String storeName,
            @NonNull Supplier<Map<String, ?>> rawMapSupplier
    ) {
        Objects.requireNonNull(storeName, "storeName");
        Objects.requireNonNull(rawMapSupplier, "rawMapSupplier");
        AtomicLong seq = channelWriteSeq(storeName);
        for (int attempt = 0; attempt < MAX_SEQLOCK_RETRIES; attempt++) {
            long seqBefore = seq.get();
            if ((seqBefore & 1L) != 0L) {
                UpdateChannelPromptPolicy.ChannelInspection inFlight = peekInFlightConfirmedChannel(storeName);
                if (inFlight != null) {
                    Map<String, ?> raw = safeReadMap(rawMapSupplier);
                    return applyConfirmedChannelToExportMap(raw, inFlight);
                }
                continue;
            }
            Map<String, ?> raw = safeReadMap(rawMapSupplier);
            UpdateChannelPromptPolicy.ChannelInspection rawInspection =
                    UpdateChannelPromptPolicy.inspectRawMap(raw);
            DirtyChannelGuard guard = activeDirtyChannelGuard(storeName);
            UpdateChannelPromptPolicy.ChannelInspection confirmed = resolveWithDirtyGuard(guard, rawInspection);
            long seqAfter = seq.get();
            if (seqBefore == seqAfter) {
                pruneStaleDirtyChannelGuardIfMoved(storeName, guard, rawInspection);
                return applyConfirmedChannelToExportMap(raw, confirmed);
            }
        }
        UpdateChannelPromptPolicy.ChannelInspection inFlight = peekInFlightConfirmedChannel(storeName);
        Map<String, ?> raw = safeReadMap(rawMapSupplier);
        UpdateChannelPromptPolicy.ChannelInspection confirmed = inFlight != null
                ? inFlight
                : resolveWithDirtyGuard(activeDirtyChannelGuard(storeName), UpdateChannelPromptPolicy.inspectRawMap(raw));
        return applyConfirmedChannelToExportMap(raw, confirmed);
    }

    @NonNull
    private static Map<String, ?> applyConfirmedChannelToExportMap(
            @NonNull Map<String, ?> rawMap,
            @NonNull UpdateChannelPromptPolicy.ChannelInspection confirmed
    ) {
        LinkedHashMap<String, Object> copy = new LinkedHashMap<>(rawMap);
        if (confirmed.presence == UpdateChannelPromptPolicy.ChannelPresence.VALID) {
            copy.put(KEY_AUTO_UPDATE_CHANNEL, confirmed.validChannel);
        } else {
            copy.remove(KEY_AUTO_UPDATE_CHANNEL);
        }
        return copy;
    }

    @NonNull
    private static Map<String, ?> safeReadMap(@NonNull Supplier<Map<String, ?>> rawMapSupplier) {
        try {
            Map<String, ?> raw = rawMapSupplier.get();
            return raw != null ? raw : Collections.emptyMap();
        } catch (RuntimeException e) {
            return Collections.emptyMap();
        }
    }

    /**
     * Executes a whole-store backup import commit on {@code nkmrcfg} that writes or removes
     * {@link #KEY_AUTO_UPDATE_CHANNEL} under the exact same serialization lock, seqlock,
     * in-flight confirmed snapshot, rollback, and dirty-memory protection used by
     * {@link #setChannelCommit}.
     */
    @NonNull
    public static GuardedChannelWriteResult executeGuardedMainStoreChannelWrite(
            @NonNull String storeName,
            @NonNull Supplier<Map<String, ?>> rawMapSupplier,
            @NonNull BooleanSupplier writeAction,
            @Nullable Consumer<UpdateChannelPromptPolicy.ChannelInspection> rollbackChannelAction
    ) {
        Objects.requireNonNull(storeName, "storeName");
        Objects.requireNonNull(rawMapSupplier, "rawMapSupplier");
        Objects.requireNonNull(writeAction, "writeAction");
        synchronized (CHANNEL_WRITE_LOCK) {
            int generation = ConfigStores.getStoreGeneration();
            UpdateChannelPromptPolicy.ChannelInspection before =
                    resolveWithDirtyGuard(
                            activeDirtyChannelGuard(storeName),
                            UpdateChannelPromptPolicy.inspectRawMap(safeReadMap(rawMapSupplier))
                    );
            InFlightChannelWrite inFlight = new InFlightChannelWrite(generation, before);
            AtomicLong seq = channelWriteSeq(storeName);
            IN_FLIGHT_CHANNEL_WRITES.put(storeName, inFlight);
            seq.incrementAndGet(); // even -> odd
            try {
                boolean committed;
                try {
                    committed = writeAction.getAsBoolean();
                } catch (RuntimeException e) {
                    committed = false;
                }
                if (committed) {
                    DIRTY_CHANNEL_GUARDS.remove(storeName);
                    return new GuardedChannelWriteResult(true, before);
                }

                UpdateChannelPromptPolicy.ChannelInspection afterFailure =
                        UpdateChannelPromptPolicy.inspectRawMap(safeReadMap(rawMapSupplier));
                if (!afterFailure.sameState(before) && rollbackChannelAction != null) {
                    try {
                        rollbackChannelAction.accept(before);
                    } catch (RuntimeException ignore) {
                        // Fall through to raw verification and targeted dirty-memory guard.
                    }
                    afterFailure = UpdateChannelPromptPolicy.inspectRawMap(safeReadMap(rawMapSupplier));
                }

                if (afterFailure.sameState(before)) {
                    DIRTY_CHANNEL_GUARDS.remove(storeName);
                } else {
                    DIRTY_CHANNEL_GUARDS.put(
                            storeName,
                            new DirtyChannelGuard(generation, afterFailure, before)
                    );
                }
                return new GuardedChannelWriteResult(false, before);
            } finally {
                IN_FLIGHT_CHANNEL_WRITES.remove(storeName, inFlight);
                seq.incrementAndGet(); // odd -> even
            }
        }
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
            String storeName = ConfigStores.STORE_MAIN;
            int generation = ConfigStores.getStoreGeneration();
            UpdateChannelPromptPolicy.ChannelInspection before =
                    UpdateChannelPromptPolicy.inspectChannel(ConfigStores.main());
            InFlightChannelWrite inFlight = new InFlightChannelWrite(generation, before);
            AtomicLong seq = channelWriteSeq(storeName);
            IN_FLIGHT_CHANNEL_WRITES.put(storeName, inFlight);
            seq.incrementAndGet();
            try {
                DIRTY_CHANNEL_GUARDS.remove(storeName);
                AUTO_UPDATE_CHANNEL.set(channel);
            } finally {
                IN_FLIGHT_CHANNEL_WRITES.remove(storeName, inFlight);
                seq.incrementAndGet();
            }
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
            AtomicLong seq = channelWriteSeq(storeName);
            IN_FLIGHT_CHANNEL_WRITES.put(storeName, inFlight);
            seq.incrementAndGet(); // even -> odd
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

                rollbackFailedChannelWrite(mainStore, storeName, generation, before);
                return false;
            } finally {
                IN_FLIGHT_CHANNEL_WRITES.remove(storeName, inFlight);
                seq.incrementAndGet(); // odd -> even
            }
        }
    }

    private static void rollbackFailedChannelWrite(
            @NonNull ConfigStore mainStore,
            @NonNull String storeName,
            int storeGeneration,
            @NonNull UpdateChannelPromptPolicy.ChannelInspection before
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
        if (afterRollback.sameState(before)) {
            DIRTY_CHANNEL_GUARDS.remove(storeName);
        } else {
            DIRTY_CHANNEL_GUARDS.put(
                    storeName,
                    new DirtyChannelGuard(storeGeneration, afterRollback, before)
            );
        }
    }

    @Nullable
    private static DirtyChannelGuard activeDirtyChannelGuard(@NonNull String storeName) {
        DirtyChannelGuard guard = DIRTY_CHANNEL_GUARDS.get(storeName);
        if (guard == null) {
            return null;
        }
        if (guard.storeGeneration != ConfigStores.getStoreGeneration()) {
            DIRTY_CHANNEL_GUARDS.remove(storeName, guard);
            return null;
        }
        return guard;
    }

    @NonNull
    private static UpdateChannelPromptPolicy.ChannelInspection resolveWithDirtyGuard(
            @Nullable DirtyChannelGuard guard,
            @NonNull UpdateChannelPromptPolicy.ChannelInspection rawInspection
    ) {
        if (guard != null && rawInspection.sameState(guard.dirtyObservedRaw)) {
            return guard.confirmedFallback;
        }
        return rawInspection;
    }

    private static void pruneStaleDirtyChannelGuardIfMoved(
            @NonNull String storeName,
            @Nullable DirtyChannelGuard guard,
            @NonNull UpdateChannelPromptPolicy.ChannelInspection rawInspection
    ) {
        if (guard != null && !rawInspection.sameState(guard.dirtyObservedRaw)) {
            DIRTY_CHANNEL_GUARDS.remove(storeName, guard);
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
        UpdateChannelPromptPolicy.ChannelInspection inFlight = peekInFlightConfirmedChannel(storeName);
        if (inFlight != null) {
            return inFlight;
        }
        DirtyChannelGuard guard = activeDirtyChannelGuard(storeName);
        UpdateChannelPromptPolicy.ChannelInspection resolved = resolveWithDirtyGuard(guard, rawInspection);
        pruneStaleDirtyChannelGuardIfMoved(storeName, guard, rawInspection);
        return resolved;
    }

    public static boolean isPromptHandled() {
        return isPromptHandled(ConfigStores.updater());
    }

    public static boolean isPromptHandled(@Nullable ConfigStore updaterStore) {
        if (updaterStore == null) {
            return false;
        }
        String storeName = safeStoreName(updaterStore, ConfigStores.STORE_UPDATER);
        AtomicLong seq = handledWriteSeq(storeName);
        for (int attempt = 0; attempt < MAX_SEQLOCK_RETRIES; attempt++) {
            long seqBefore = seq.get();
            if ((seqBefore & 1L) != 0L) {
                Boolean inFlight = peekInFlightConfirmedHandled(storeName);
                if (inFlight != null) {
                    return inFlight;
                }
                continue;
            }
            boolean raw = readPromptHandledRaw(updaterStore);
            DirtyHandledGuard guard = activeDirtyHandledGuard(storeName);
            boolean resolved = (guard != null && raw == guard.dirtyAttemptedValue)
                    ? guard.confirmedFallback
                    : raw;
            long seqAfter = seq.get();
            if (seqBefore == seqAfter) {
                if (guard != null && raw != guard.dirtyAttemptedValue) {
                    DIRTY_HANDLED_GUARDS.remove(storeName, guard);
                }
                return resolved;
            }
        }
        Boolean inFlight = peekInFlightConfirmedHandled(storeName);
        if (inFlight != null) {
            return inFlight;
        }
        boolean raw = readPromptHandledRaw(updaterStore);
        DirtyHandledGuard guard = activeDirtyHandledGuard(storeName);
        return (guard != null && raw == guard.dirtyAttemptedValue) ? guard.confirmedFallback : raw;
    }

    private static boolean readPromptHandledRaw(@NonNull ConfigStore updaterStore) {
        try {
            return updaterStore.getBoolean(KEY_UPDATE_CHANNEL_PROMPT_HANDLED, false);
        } catch (RuntimeException e) {
            return false;
        }
    }

    @Nullable
    private static DirtyHandledGuard activeDirtyHandledGuard(@NonNull String storeName) {
        DirtyHandledGuard guard = DIRTY_HANDLED_GUARDS.get(storeName);
        if (guard == null) {
            return null;
        }
        if (guard.storeGeneration != ConfigStores.getStoreGeneration()) {
            DIRTY_HANDLED_GUARDS.remove(storeName, guard);
            return null;
        }
        return guard;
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
        AtomicLong seq = handledWriteSeq(storeName);
        IN_FLIGHT_HANDLED_WRITES.put(storeName, inFlight);
        seq.incrementAndGet(); // even -> odd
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
                boolean afterRollback = readPromptHandledRaw(updaterStore);
                if (afterRollback) {
                    DIRTY_HANDLED_GUARDS.put(storeName, new DirtyHandledGuard(generation, true, false));
                } else {
                    DIRTY_HANDLED_GUARDS.remove(storeName);
                }
            }
            return false;
        } finally {
            IN_FLIGHT_HANDLED_WRITES.remove(storeName, inFlight);
            seq.incrementAndGet(); // odd -> even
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
    static String safeStoreName(@NonNull ConfigStore store, @NonNull String fallback) {
        try {
            String name = store.getName();
            return (name != null && !name.isEmpty()) ? name : fallback;
        } catch (RuntimeException e) {
            return fallback;
        }
    }
}
