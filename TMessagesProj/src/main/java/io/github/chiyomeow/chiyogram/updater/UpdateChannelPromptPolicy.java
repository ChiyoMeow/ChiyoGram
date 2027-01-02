package io.github.chiyomeow.chiyogram.updater;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicReference;

import io.github.chiyomeow.chiyogram.core.config.ConfigStore;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;

/**
 * Pure-Java decision policy for ChiyoGram's first-launch update channel selection prompt.
 *
 * <p>Uses two distinct stores with clean ownership boundaries:
 * <ul>
 *   <li>{@code nkmrcfg/AutoUpdateChannel} ({@code GLOBAL + NORMAL}): user's persisted update
 *       channel ({@code 0} manual, {@code 1} stable, {@code 2} beta), backed up and restorable.</li>
 *   <li>{@code chiyo_updater/update_channel_prompt_handled} ({@code DEVICE + DEVICE_ONLY}):
 *       local flag indicating this device has already seen, skipped, or adopted an explicit
 *       channel. Excluded from backups, {@link UpdateCache#clearAll}, and normal settings reset.</li>
 * </ul>
 *
 * <p>Never performs any network calls and fails closed (stays manual) on corrupt values or
 * persistence failures.
 */
public final class UpdateChannelPromptPolicy {

    public enum ChannelPresence {
        /** {@code AutoUpdateChannel} is not present in {@code nkmrcfg}. */
        ABSENT,
        /** {@code AutoUpdateChannel} is present as an {@link Integer} in {0, 1, 2}. */
        VALID,
        /** {@code AutoUpdateChannel} is present with an invalid type or out-of-range integer. */
        CORRUPT
    }

    public static final class ChannelInspection {
        @NonNull
        public final ChannelPresence presence;
        public final int validChannel;

        public ChannelInspection(@NonNull ChannelPresence presence, int validChannel) {
            this.presence = presence;
            this.validChannel = validChannel;
        }

        public boolean sameState(@Nullable ChannelInspection other) {
            if (other == null || this.presence != other.presence) {
                return false;
            }
            return this.presence != ChannelPresence.VALID || this.validChannel == other.validChannel;
        }
    }

    public enum LaunchDecision {
        /** First safe foreground home on a device with no saved channel and unhandled prompt. */
        SHOW_PROMPT,
        /** A valid channel (0/1/2) already exists; adopt silently and backfill handled flag. */
        ADOPT_EXISTING,
        /** A corrupt channel entry exists; treat conservatively as manual OFF without prompting. */
        CORRUPT_STAY_OFF,
        /** Prompt was already handled (skipped or settings reset); stay silent and manual. */
        ALREADY_HANDLED,
        /** Prompt is still pending, but the current UI/process state is not safe to present it. */
        DEFER
    }

    public enum SaveOutcome {
        /** User explicitly chose Stable (1) or Beta (2) and persistence succeeded. */
        SAVED_AUTO_ENABLED,
        /** User explicitly chose Manual-only (0) and persistence succeeded. */
        SAVED_MANUAL,
        /** User explicitly dismissed/skipped without enabling auto-checks. */
        SKIPPED,
        /** An external write (backup import or settings change) already resolved the state. */
        STALE_ABORTED,
        /** Persistence failed; stay conservatively off and perform no update check. */
        WRITE_FAILED
    }

    /**
     * Snapshot of foreground Activity and app state used to decide whether it is safe to show
     * the first-launch sheet without clashing with login, lockscreen, language prompts, deep
     * links, or other overlays.
     */
    public static final class ForegroundContext {
        public final boolean mainProcess;
        public final boolean activityResumed;
        public final boolean activityFinishingOrDestroyed;
        public final boolean loggedIn;
        public final boolean homeScreenVisible;
        public final boolean passcodeLocked;
        public final boolean blockingFlowActive;
        public final boolean deepLinkOrShareActive;
        public final boolean otherOverlayVisible;

        public ForegroundContext(
                boolean mainProcess,
                boolean activityResumed,
                boolean activityFinishingOrDestroyed,
                boolean loggedIn,
                boolean homeScreenVisible,
                boolean passcodeLocked,
                boolean blockingFlowActive,
                boolean deepLinkOrShareActive,
                boolean otherOverlayVisible
        ) {
            this.mainProcess = mainProcess;
            this.activityResumed = activityResumed;
            this.activityFinishingOrDestroyed = activityFinishingOrDestroyed;
            this.loggedIn = loggedIn;
            this.homeScreenVisible = homeScreenVisible;
            this.passcodeLocked = passcodeLocked;
            this.blockingFlowActive = blockingFlowActive;
            this.deepLinkOrShareActive = deepLinkOrShareActive;
            this.otherOverlayVisible = otherOverlayVisible;
        }

        public boolean isSafeToShow() {
            return mainProcess
                    && activityResumed
                    && !activityFinishingOrDestroyed
                    && loggedIn
                    && homeScreenVisible
                    && !passcodeLocked
                    && !blockingFlowActive
                    && !deepLinkOrShareActive
                    && !otherOverlayVisible;
        }
    }

    private static final AtomicReference<Object> ACTIVE_SESSION_TOKEN = new AtomicReference<>(null);

    private UpdateChannelPromptPolicy() {
    }

    /**
     * Inspects {@code AutoUpdateChannel} directly from {@code mainStore} without coercing missing
     * or corrupt entries to {@code 0}, using a lock-free seqlock to prevent read/write tearing
     * across overlapping failing commits and honoring any in-process dirty-memory guard.
     */
    @NonNull
    public static ChannelInspection inspectChannel(@Nullable ConfigStore mainStore) {
        if (mainStore == null) {
            return new ChannelInspection(ChannelPresence.CORRUPT, UpdateConfig.CHANNEL_OFF);
        }
        String storeName = UpdateConfig.safeStoreName(mainStore, ConfigStores.STORE_MAIN);
        return UpdateConfig.readConfirmedChannelWithSeqlock(
                storeName,
                () -> inspectChannelRaw(mainStore)
        );
    }

    /**
     * Inspects {@code AutoUpdateChannel} from a raw preferences map snapshot (for example,
     * captured before a backup import commits) without mutating any store.
     */
    @NonNull
    public static ChannelInspection inspectRawMap(@Nullable Map<String, ?> rawMainStoreMap) {
        if (rawMainStoreMap == null) {
            return new ChannelInspection(ChannelPresence.CORRUPT, UpdateConfig.CHANNEL_OFF);
        }
        if (!rawMainStoreMap.containsKey(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL)) {
            return new ChannelInspection(ChannelPresence.ABSENT, UpdateConfig.CHANNEL_OFF);
        }
        Object raw = rawMainStoreMap.get(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL);
        if (raw instanceof Integer value && UpdateConfig.isValidChannel(value)) {
            return new ChannelInspection(ChannelPresence.VALID, value);
        }
        return new ChannelInspection(ChannelPresence.CORRUPT, UpdateConfig.CHANNEL_OFF);
    }

    @NonNull
    static ChannelInspection inspectChannelRaw(@Nullable ConfigStore mainStore) {
        if (mainStore == null) {
            return new ChannelInspection(ChannelPresence.CORRUPT, UpdateConfig.CHANNEL_OFF);
        }
        try {
            if (!mainStore.contains(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL)) {
                return new ChannelInspection(ChannelPresence.ABSENT, UpdateConfig.CHANNEL_OFF);
            }
            int raw = mainStore.getInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, Integer.MIN_VALUE);
            if (UpdateConfig.isValidChannel(raw)) {
                return new ChannelInspection(ChannelPresence.VALID, raw);
            }
            return new ChannelInspection(ChannelPresence.CORRUPT, UpdateConfig.CHANNEL_OFF);
        } catch (RuntimeException e) {
            return new ChannelInspection(ChannelPresence.CORRUPT, UpdateConfig.CHANNEL_OFF);
        }
    }

    @NonNull
    public static ChannelInspection inspectChannel() {
        return inspectChannel(ConfigStores.main());
    }

    /**
     * Returns whether the first-launch prompt is still undecided and therefore startup auto-update
     * checks must pause (without consuming {@code firstAppUpdateCheck}).
     */
    public static boolean shouldPauseStartupAutoCheck() {
        return shouldPauseStartupAutoCheck(ConfigStores.main(), ConfigStores.updater());
    }

    public static boolean shouldPauseStartupAutoCheck(
            @Nullable ConfigStore mainStore,
            @Nullable ConfigStore updaterStore
    ) {
        // Fast O(1) path for handled devices: avoids touching nkmrcfg on every navigation event.
        if (readHandledSafe(updaterStore)) {
            return false;
        }
        ChannelInspection inspection = inspectChannel(mainStore);
        return inspection.presence == ChannelPresence.ABSENT;
    }

    /**
     * Evaluates whether to show, defer, adopt, or skip the first-launch update channel prompt.
     *
     * <p>Side effects:
     * <ul>
     *   <li>When {@link ChannelPresence#VALID} is discovered on a device where
     *       {@code update_channel_prompt_handled} is not yet set, backfills the local handled
     *       marker (best-effort) so future settings resets do not re-prompt.</li>
     *   <li>Never writes {@code AutoUpdateChannel}, never repairs/overwrites corrupt entries,
     *       and never marks handled on {@link LaunchDecision#DEFER}.</li>
     * </ul>
     */
    @NonNull
    public static LaunchDecision evaluateOnLaunch(@Nullable ForegroundContext context) {
        return evaluateOnLaunch(ConfigStores.main(), ConfigStores.updater(), context);
    }

    @NonNull
    public static LaunchDecision evaluateOnLaunch(
            @Nullable ConfigStore mainStore,
            @Nullable ConfigStore updaterStore,
            @Nullable ForegroundContext context
    ) {
        return evaluateOnLaunch(mainStore, updaterStore, context, null);
    }

    @NonNull
    public static LaunchDecision evaluateOnLaunch(
            @Nullable ConfigStore mainStore,
            @Nullable ConfigStore updaterStore,
            @Nullable ForegroundContext context,
            @Nullable Executor handledBackfillExecutor
    ) {
        ChannelInspection inspection = inspectChannel(mainStore);
        if (inspection.presence == ChannelPresence.VALID) {
            if (!readHandledSafe(updaterStore) && !UpdateConfig.hasInFlightChannelWrite(mainStore)) {
                if (handledBackfillExecutor != null) {
                    handledBackfillExecutor.execute(() ->
                            UpdateConfig.markPromptHandledIfConfirmedChannelValid(mainStore, updaterStore));
                } else {
                    UpdateConfig.markPromptHandledIfConfirmedChannelValid(mainStore, updaterStore);
                }
            }
            return LaunchDecision.ADOPT_EXISTING;
        }
        if (inspection.presence == ChannelPresence.CORRUPT) {
            return LaunchDecision.CORRUPT_STAY_OFF;
        }
        if (readHandledSafe(updaterStore)) {
            return LaunchDecision.ALREADY_HANDLED;
        }
        if (context == null
                || !context.isSafeToShow()
                || isPromptSessionActive()
                || UpdateConfig.hasInFlightChannelWrite(mainStore)) {
            return LaunchDecision.DEFER;
        }
        return LaunchDecision.SHOW_PROMPT;
    }

    /**
     * Persists an explicit user selection from the first-launch prompt ({@code 0}, {@code 1}, or
     * {@code 2}). Re-reads both stores before writing so a concurrent backup restore or settings
     * update cannot be clobbered by a stale prompt sheet.
     *
     * <p>Write order: {@code nkmrcfg/AutoUpdateChannel} first, then
     * {@code chiyo_updater/update_channel_prompt_handled}. If the second write is interrupted,
     * subsequent launches still observe the valid persisted channel and backfill the handled flag
     * via {@link LaunchDecision#ADOPT_EXISTING}.
     */
    @NonNull
    public static SaveOutcome saveExplicitSelection(int selectedChannel) {
        return saveExplicitSelection(ConfigStores.main(), ConfigStores.updater(), selectedChannel);
    }

    @NonNull
    public static SaveOutcome saveExplicitSelection(
            @Nullable ConfigStore mainStore,
            @Nullable ConfigStore updaterStore,
            int selectedChannel
    ) {
        if (!UpdateConfig.isValidChannel(selectedChannel)) {
            throw new IllegalArgumentException("Unsupported update channel: " + selectedChannel);
        }
        synchronized (UpdateConfig.CHANNEL_WRITE_LOCK) {
            ChannelInspection current = inspectChannel(mainStore);
            if (current.presence != ChannelPresence.ABSENT || readHandledSafe(updaterStore)) {
                if (current.presence == ChannelPresence.VALID && !readHandledSafe(updaterStore)) {
                    UpdateConfig.markPromptHandledCommit(updaterStore);
                }
                return SaveOutcome.STALE_ABORTED;
            }
            boolean channelCommitted = UpdateConfig.setChannelCommit(mainStore, selectedChannel);
            if (!channelCommitted) {
                return SaveOutcome.WRITE_FAILED;
            }
            UpdateConfig.markPromptHandledCommit(updaterStore);
            return selectedChannel == UpdateConfig.CHANNEL_OFF
                    ? SaveOutcome.SAVED_MANUAL
                    : SaveOutcome.SAVED_AUTO_ENABLED;
        }
    }

    /**
     * Records an explicit user skip/dismiss ("Not Now", swipe-down, scrim tap, or back press)
     * without writing {@code AutoUpdateChannel}. Does NOT overwrite an externally persisted
     * channel. System-driven Activity destruction or rotation must NOT call this method; those
     * paths should only call {@link #releasePromptSession(Object)}.
     */
    @NonNull
    public static SaveOutcome recordExplicitSkip() {
        return recordExplicitSkip(ConfigStores.main(), ConfigStores.updater());
    }

    @NonNull
    public static SaveOutcome recordExplicitSkip(
            @Nullable ConfigStore mainStore,
            @Nullable ConfigStore updaterStore
    ) {
        synchronized (UpdateConfig.CHANNEL_WRITE_LOCK) {
            ChannelInspection current = inspectChannel(mainStore);
            if (current.presence == ChannelPresence.VALID) {
                if (!readHandledSafe(updaterStore)) {
                    UpdateConfig.markPromptHandledCommit(updaterStore);
                }
                return SaveOutcome.STALE_ABORTED;
            }
            if (current.presence == ChannelPresence.CORRUPT || readHandledSafe(updaterStore)) {
                return SaveOutcome.STALE_ABORTED;
            }
            boolean handledCommitted = UpdateConfig.markPromptHandledCommit(updaterStore);
            return handledCommitted ? SaveOutcome.SKIPPED : SaveOutcome.WRITE_FAILED;
        }
    }

    /**
     * Acquires the single-instance in-memory session token before presenting the first-launch
     * sheet so multiple Activities or rapid foreground transitions cannot stack duplicate sheets.
     */
    public static boolean tryAcquirePromptSession(@NonNull Object sessionToken) {
        return ACTIVE_SESSION_TOKEN.compareAndSet(null, sessionToken);
    }

    /**
     * Releases the active prompt session token if owned by {@code sessionToken}. Never mutates
     * persistent handled state.
     */
    public static void releasePromptSession(@Nullable Object sessionToken) {
        if (sessionToken != null) {
            ACTIVE_SESSION_TOKEN.compareAndSet(sessionToken, null);
        }
    }

    public static boolean isPromptSessionActive() {
        return ACTIVE_SESSION_TOKEN.get() != null;
    }

    static void resetActiveSessionForTesting() {
        ACTIVE_SESSION_TOKEN.set(null);
    }

    private static boolean readHandledSafe(@Nullable ConfigStore updaterStore) {
        return UpdateConfig.isPromptHandled(updaterStore);
    }
}
