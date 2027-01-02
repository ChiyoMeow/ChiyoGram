package io.github.chiyomeow.chiyogram.updater;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import io.github.chiyomeow.chiyogram.core.config.ConfigStore;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;

/**
 * Single authoritative coordinator for all update-channel mutations across ChiyoGram:
 * first-launch onboarding prompt, Chiyo-Settings About screen, Telegram Settings/Profile
 * version menus, deep-link config imports, backup restore, and settings reset.
 *
 * <p>Guarantees:
 * <ul>
 *   <li>Only real effective channel changes invalidate in-flight checks, caches, or downloads.</li>
 *   <li>Switching to {@link UpdateConfig#CHANNEL_OFF} invokes only {@code cleanAppUpdate()};
 *       switching to {@link UpdateConfig#CHANNEL_RELEASE} or {@link UpdateConfig#CHANNEL_BETA}
 *       invokes only {@code onChannelChanged()}. Never invokes both.</li>
 *   <li>Lives strictly in {@code updater} with zero reverse dependency on {@code settings}.</li>
 * </ul>
 */
public final class UpdateChannelCoordinator {

    public interface UpdaterRuntime {
        void onChannelChanged();

        void cleanAppUpdate();
    }

    private static final Executor PERSIST_EXECUTOR = Executors.newSingleThreadExecutor(r -> {
        Thread thread = new Thread(r, "ChiyoUpdateChannelPersist");
        thread.setDaemon(true);
        return thread;
    });

    private static final UpdaterRuntime PRODUCTION_RUNTIME = new UpdaterRuntime() {
        @Override
        public void onChannelChanged() {
            GitHubUpdateManager.getInstance().onChannelChanged();
        }

        @Override
        public void cleanAppUpdate() {
            GitHubUpdateManager.getInstance().cleanAppUpdate();
        }
    };

    public static final class SettingsApplyResult {
        public final boolean committed;
        public final boolean effectiveChannelChanged;
        public final int effectiveChannel;

        public SettingsApplyResult(boolean committed, boolean effectiveChannelChanged, int effectiveChannel) {
            this.committed = committed;
            this.effectiveChannelChanged = effectiveChannelChanged;
            this.effectiveChannel = effectiveChannel;
        }

        /**
         * Returns {@code true} only when a settings pick actually persisted a change to an
         * enabled auto-check channel (Release or Beta), signaling the settings UI that it may
         * immediately run a user-visible check on the newly chosen channel.
         */
        public boolean shouldTriggerImmediateCheck() {
            return committed
                    && effectiveChannelChanged
                    && effectiveChannel != UpdateConfig.CHANNEL_OFF;
        }
    }

    public static final class FirstLaunchResult {
        @NonNull
        public final UpdateChannelPromptPolicy.SaveOutcome outcome;
        public final boolean shouldScheduleOneAutoCheck;

        public FirstLaunchResult(
                @NonNull UpdateChannelPromptPolicy.SaveOutcome outcome,
                boolean shouldScheduleOneAutoCheck
        ) {
            this.outcome = Objects.requireNonNull(outcome, "outcome");
            this.shouldScheduleOneAutoCheck = shouldScheduleOneAutoCheck;
        }
    }

    public enum ReconcileAction {
        /** Effective update channel did not change; runtime checks, caches, and downloads stay intact. */
        NO_OP,
        CLEANED_FOR_OFF,
        RESET_FOR_ENABLED_CHANNEL
    }

    private UpdateChannelCoordinator() {
    }

    /**
     * Applies an explicit channel choice from Settings, About, Profile, or single-key import.
     * Re-selecting the already active valid channel is a no-op that preserves cached releases
     * and in-progress downloads while ensuring the local handled marker is recorded.
     */
    @NonNull
    public static SettingsApplyResult applySettingsChannelChoice(int newChannel) {
        return applySettingsChannelChoice(
                ConfigStores.main(),
                ConfigStores.updater(),
                PRODUCTION_RUNTIME,
                newChannel
        );
    }

    @NonNull
    public static SettingsApplyResult applySettingsChannelChoice(
            @Nullable ConfigStore mainStore,
            @Nullable ConfigStore updaterStore,
            @NonNull UpdaterRuntime runtime,
            int newChannel
    ) {
        Objects.requireNonNull(runtime, "runtime");
        if (!UpdateConfig.isValidChannel(newChannel)) {
            throw new IllegalArgumentException("Unsupported update channel: " + newChannel);
        }

        synchronized (UpdateConfig.CHANNEL_WRITE_LOCK) {
            UpdateChannelPromptPolicy.ChannelInspection previous =
                    UpdateChannelPromptPolicy.inspectChannel(mainStore);
            int previousEffective = previous.presence == UpdateChannelPromptPolicy.ChannelPresence.VALID
                    ? previous.validChannel
                    : UpdateConfig.CHANNEL_OFF;
            boolean needsPersist = previous.presence != UpdateChannelPromptPolicy.ChannelPresence.VALID
                    || previous.validChannel != newChannel;
            boolean effectiveChanged = previous.presence == UpdateChannelPromptPolicy.ChannelPresence.CORRUPT
                    || previousEffective != newChannel;

            if (needsPersist) {
                boolean persisted = UpdateConfig.setChannelCommit(mainStore, newChannel);
                if (!persisted) {
                    return new SettingsApplyResult(false, false, previousEffective);
                }
            }

            if (!UpdateConfig.isPromptHandled(updaterStore)) {
                UpdateConfig.markPromptHandledCommit(updaterStore);
            }

            if (effectiveChanged) {
                if (newChannel == UpdateConfig.CHANNEL_OFF) {
                    runtime.cleanAppUpdate();
                } else {
                    runtime.onChannelChanged();
                }
            }

            return new SettingsApplyResult(true, effectiveChanged, newChannel);
        }
    }

    /**
     * Serializes a settings channel commit off the UI thread and delivers the result via
     * {@code callbackExecutor}.
     */
    public static void applySettingsChannelChoiceAsync(
            int newChannel,
            @NonNull Executor callbackExecutor,
            @Nullable Consumer<SettingsApplyResult> onComplete
    ) {
        applySettingsChannelChoiceAsync(
                ConfigStores.main(),
                ConfigStores.updater(),
                PRODUCTION_RUNTIME,
                PERSIST_EXECUTOR,
                callbackExecutor,
                newChannel,
                onComplete
        );
    }

    static void applySettingsChannelChoiceAsync(
            @Nullable ConfigStore mainStore,
            @Nullable ConfigStore updaterStore,
            @NonNull UpdaterRuntime runtime,
            @NonNull Executor writeExecutor,
            @NonNull Executor callbackExecutor,
            int newChannel,
            @Nullable Consumer<SettingsApplyResult> onComplete
    ) {
        Objects.requireNonNull(writeExecutor, "writeExecutor");
        Objects.requireNonNull(callbackExecutor, "callbackExecutor");
        writeExecutor.execute(() -> {
            SettingsApplyResult result =
                    applySettingsChannelChoice(mainStore, updaterStore, runtime, newChannel);
            if (onComplete != null) {
                callbackExecutor.execute(() -> onComplete.accept(result));
            }
        });
    }

    /**
     * Persists an explicit selection from the first-launch bottom sheet.
     * Only transitions to Stable or Beta reset stale check state and request at most one
     * throttled automatic check after sheet dismissal.
     */
    @NonNull
    public static FirstLaunchResult saveFirstLaunchChoice(int selectedChannel) {
        return saveFirstLaunchChoice(
                ConfigStores.main(),
                ConfigStores.updater(),
                PRODUCTION_RUNTIME,
                selectedChannel
        );
    }

    @NonNull
    public static FirstLaunchResult saveFirstLaunchChoice(
            @Nullable ConfigStore mainStore,
            @Nullable ConfigStore updaterStore,
            @NonNull UpdaterRuntime runtime,
            int selectedChannel
    ) {
        Objects.requireNonNull(runtime, "runtime");
        synchronized (UpdateConfig.CHANNEL_WRITE_LOCK) {
            UpdateChannelPromptPolicy.SaveOutcome outcome =
                    UpdateChannelPromptPolicy.saveExplicitSelection(mainStore, updaterStore, selectedChannel);
            if (outcome == UpdateChannelPromptPolicy.SaveOutcome.SAVED_AUTO_ENABLED) {
                runtime.onChannelChanged();
                return new FirstLaunchResult(outcome, true);
            }
            return new FirstLaunchResult(outcome, false);
        }
    }

    /**
     * Serializes a first-launch prompt selection commit off the UI thread.
     */
    public static void saveFirstLaunchChoiceAsync(
            int selectedChannel,
            @NonNull Executor callbackExecutor,
            @Nullable Consumer<FirstLaunchResult> onComplete
    ) {
        saveFirstLaunchChoiceAsync(
                ConfigStores.main(),
                ConfigStores.updater(),
                PRODUCTION_RUNTIME,
                PERSIST_EXECUTOR,
                callbackExecutor,
                selectedChannel,
                onComplete
        );
    }

    static void saveFirstLaunchChoiceAsync(
            @Nullable ConfigStore mainStore,
            @Nullable ConfigStore updaterStore,
            @NonNull UpdaterRuntime runtime,
            @NonNull Executor writeExecutor,
            @NonNull Executor callbackExecutor,
            int selectedChannel,
            @Nullable Consumer<FirstLaunchResult> onComplete
    ) {
        Objects.requireNonNull(writeExecutor, "writeExecutor");
        Objects.requireNonNull(callbackExecutor, "callbackExecutor");
        writeExecutor.execute(() -> {
            FirstLaunchResult result =
                    saveFirstLaunchChoice(mainStore, updaterStore, runtime, selectedChannel);
            if (onComplete != null) {
                callbackExecutor.execute(() -> onComplete.accept(result));
            }
        });
    }

    /**
     * Records an explicit user skip/dismiss from the first-launch bottom sheet without writing
     * {@code AutoUpdateChannel} or touching updater runtime state.
     */
    @NonNull
    public static FirstLaunchResult recordFirstLaunchSkip() {
        return recordFirstLaunchSkip(ConfigStores.main(), ConfigStores.updater());
    }

    @NonNull
    public static FirstLaunchResult recordFirstLaunchSkip(
            @Nullable ConfigStore mainStore,
            @Nullable ConfigStore updaterStore
    ) {
        UpdateChannelPromptPolicy.SaveOutcome outcome =
                UpdateChannelPromptPolicy.recordExplicitSkip(mainStore, updaterStore);
        return new FirstLaunchResult(outcome, false);
    }

    /**
     * Evaluates first-launch prompt status on the UI thread without blocking on disk locks:
     * any handled-marker backfill for an existing valid channel is dispatched onto the serialized
     * persistence executor after re-verifying the confirmed channel.
     */
    @NonNull
    public static UpdateChannelPromptPolicy.LaunchDecision evaluateOnLaunchForUi(
            @Nullable UpdateChannelPromptPolicy.ForegroundContext context
    ) {
        return evaluateOnLaunchForUi(
                ConfigStores.main(),
                ConfigStores.updater(),
                context,
                PERSIST_EXECUTOR
        );
    }

    @NonNull
    static UpdateChannelPromptPolicy.LaunchDecision evaluateOnLaunchForUi(
            @Nullable ConfigStore mainStore,
            @Nullable ConfigStore updaterStore,
            @Nullable UpdateChannelPromptPolicy.ForegroundContext context,
            @NonNull Executor backfillExecutor
    ) {
        Objects.requireNonNull(backfillExecutor, "backfillExecutor");
        return UpdateChannelPromptPolicy.evaluateOnLaunch(
                mainStore, updaterStore, context, backfillExecutor);
    }

    /**
     * Serializes an explicit swipe/scrim-dismiss skip off the UI thread while keeping
     * {@code sessionToken} active until persistence completes, preventing a concurrent foreground
     * re-evaluation from stacking a duplicate prompt sheet mid-write.
     */
    public static void recordFirstLaunchSkipForSessionAsync(
            @NonNull Object sessionToken,
            @NonNull Executor callbackExecutor,
            @Nullable Consumer<FirstLaunchResult> onComplete
    ) {
        recordFirstLaunchSkipForSessionAsync(
                sessionToken,
                ConfigStores.main(),
                ConfigStores.updater(),
                PERSIST_EXECUTOR,
                callbackExecutor,
                onComplete
        );
    }

    static void recordFirstLaunchSkipForSessionAsync(
            @NonNull Object sessionToken,
            @Nullable ConfigStore mainStore,
            @Nullable ConfigStore updaterStore,
            @NonNull Executor writeExecutor,
            @NonNull Executor callbackExecutor,
            @Nullable Consumer<FirstLaunchResult> onComplete
    ) {
        Objects.requireNonNull(sessionToken, "sessionToken");
        recordFirstLaunchSkipAsync(
                mainStore,
                updaterStore,
                writeExecutor,
                callbackExecutor,
                result -> {
                    UpdateChannelPromptPolicy.releasePromptSession(sessionToken);
                    if (onComplete != null) {
                        onComplete.accept(result);
                    }
                }
        );
    }

    /**
     * Serializes an explicit skip persistence off the UI thread.
     */
    public static void recordFirstLaunchSkipAsync(
            @NonNull Executor callbackExecutor,
            @Nullable Consumer<FirstLaunchResult> onComplete
    ) {
        recordFirstLaunchSkipAsync(
                ConfigStores.main(),
                ConfigStores.updater(),
                PERSIST_EXECUTOR,
                callbackExecutor,
                onComplete
        );
    }

    static void recordFirstLaunchSkipAsync(
            @Nullable ConfigStore mainStore,
            @Nullable ConfigStore updaterStore,
            @NonNull Executor writeExecutor,
            @NonNull Executor callbackExecutor,
            @Nullable Consumer<FirstLaunchResult> onComplete
    ) {
        Objects.requireNonNull(writeExecutor, "writeExecutor");
        Objects.requireNonNull(callbackExecutor, "callbackExecutor");
        writeExecutor.execute(() -> {
            FirstLaunchResult result = recordFirstLaunchSkip(mainStore, updaterStore);
            if (onComplete != null) {
                callbackExecutor.execute(() -> onComplete.accept(result));
            }
        });
    }

    /**
     * Reconciles updater state after a partial or full settings backup import by comparing the
     * effective channel before and after store commit. Unrelated imports and same-channel imports
     * are runtime {@link ReconcileAction#NO_OP}s while still backfilling the local handled marker
     * when a valid channel is present.
     */
    @NonNull
    public static ReconcileAction reconcileAfterBackupImport(
            @Nullable UpdateChannelPromptPolicy.ChannelInspection beforeMain,
            boolean mainStoreCommitted
    ) {
        return reconcileAfterBackupImport(
                beforeMain,
                mainStoreCommitted,
                false,
                ConfigStores.main(),
                ConfigStores.updater(),
                PRODUCTION_RUNTIME
        );
    }

    @NonNull
    public static ReconcileAction reconcileAfterBackupImport(
            @Nullable UpdateChannelPromptPolicy.ChannelInspection beforeMain,
            boolean mainStoreCommitted,
            boolean mainChannelKeyWritten
    ) {
        return reconcileAfterBackupImport(
                beforeMain,
                mainStoreCommitted,
                mainChannelKeyWritten,
                ConfigStores.main(),
                ConfigStores.updater(),
                PRODUCTION_RUNTIME
        );
    }

    @NonNull
    public static ReconcileAction reconcileAfterBackupImport(
            @Nullable UpdateChannelPromptPolicy.ChannelInspection beforeMain,
            boolean mainStoreCommitted,
            @Nullable ConfigStore mainStore,
            @Nullable ConfigStore updaterStore,
            @NonNull UpdaterRuntime runtime
    ) {
        return reconcileAfterBackupImport(
                beforeMain,
                mainStoreCommitted,
                false,
                mainStore,
                updaterStore,
                runtime
        );
    }

    @NonNull
    public static ReconcileAction reconcileAfterBackupImport(
            @Nullable UpdateChannelPromptPolicy.ChannelInspection beforeMain,
            boolean mainStoreCommitted,
            boolean mainChannelKeyWritten,
            @Nullable ConfigStore mainStore,
            @Nullable ConfigStore updaterStore,
            @NonNull UpdaterRuntime runtime
    ) {
        Objects.requireNonNull(runtime, "runtime");
        if (!mainStoreCommitted) {
            return ReconcileAction.NO_OP;
        }
        return reconcileCommittedMainStore(
                beforeMain, mainStore, updaterStore, runtime, true, mainChannelKeyWritten);
    }

    /**
     * Reconciles updater state after a full settings reset ({@code SettingsResetController}).
     * Preserves the device-local prompt-handled marker and only invalidates updater runtime state
     * when the effective channel actually changed (e.g. Release/Beta reset to OFF).
     */
    @NonNull
    public static ReconcileAction reconcileAfterSettingsReset(
            @Nullable UpdateChannelPromptPolicy.ChannelInspection beforeMain
    ) {
        return reconcileAfterSettingsReset(
                beforeMain,
                ConfigStores.main(),
                ConfigStores.updater(),
                PRODUCTION_RUNTIME
        );
    }

    @NonNull
    public static ReconcileAction reconcileAfterSettingsReset(
            @Nullable UpdateChannelPromptPolicy.ChannelInspection beforeMain,
            @Nullable ConfigStore mainStore,
            @Nullable ConfigStore updaterStore,
            @NonNull UpdaterRuntime runtime
    ) {
        Objects.requireNonNull(runtime, "runtime");
        return reconcileCommittedMainStore(beforeMain, mainStore, updaterStore, runtime, false, true);
    }

    /**
     * Reconciles in-memory updater state and local prompt-handled metadata after an external
     * store mutation when the pre-mutation channel is unknown.
     */
    @NonNull
    public static ReconcileAction reconcileAfterExternalStoreChange() {
        return reconcileAfterExternalStoreChange(
                ConfigStores.main(),
                ConfigStores.updater(),
                PRODUCTION_RUNTIME
        );
    }

    @NonNull
    public static ReconcileAction reconcileAfterExternalStoreChange(
            @Nullable ConfigStore mainStore,
            @Nullable ConfigStore updaterStore,
            @NonNull UpdaterRuntime runtime
    ) {
        Objects.requireNonNull(runtime, "runtime");
        return reconcileCommittedMainStore(null, mainStore, updaterStore, runtime, true, false);
    }

    @NonNull
    private static ReconcileAction reconcileCommittedMainStore(
            @Nullable UpdateChannelPromptPolicy.ChannelInspection beforeMain,
            @Nullable ConfigStore mainStore,
            @Nullable ConfigStore updaterStore,
            @NonNull UpdaterRuntime runtime,
            boolean backfillHandledOnValid,
            boolean clearDirtyGuard
    ) {
        synchronized (UpdateConfig.CHANNEL_WRITE_LOCK) {
            if (clearDirtyGuard && mainStore != null) {
                UpdateConfig.clearDirtyChannelGuard(mainStore.getName());
            }
            UpdateChannelPromptPolicy.ChannelInspection after =
                    UpdateChannelPromptPolicy.inspectChannel(mainStore);

            if (backfillHandledOnValid
                    && after.presence == UpdateChannelPromptPolicy.ChannelPresence.VALID
                    && !UpdateConfig.isPromptHandled(updaterStore)) {
                UpdateConfig.markPromptHandledCommit(updaterStore);
            }

            int afterEffective = after.presence == UpdateChannelPromptPolicy.ChannelPresence.VALID
                    ? after.validChannel
                    : UpdateConfig.CHANNEL_OFF;

            if (beforeMain != null && after.presence != UpdateChannelPromptPolicy.ChannelPresence.CORRUPT) {
                int beforeEffective = beforeMain.presence == UpdateChannelPromptPolicy.ChannelPresence.VALID
                        ? beforeMain.validChannel
                        : UpdateConfig.CHANNEL_OFF;
                if (beforeEffective == afterEffective
                        && beforeMain.presence != UpdateChannelPromptPolicy.ChannelPresence.CORRUPT) {
                    return ReconcileAction.NO_OP;
                }
            }

            if (afterEffective == UpdateConfig.CHANNEL_OFF
                    || after.presence == UpdateChannelPromptPolicy.ChannelPresence.CORRUPT) {
                runtime.cleanAppUpdate();
                return ReconcileAction.CLEANED_FOR_OFF;
            }
            runtime.onChannelChanged();
            return ReconcileAction.RESET_FOR_ENABLED_CHANNEL;
        }
    }
}
