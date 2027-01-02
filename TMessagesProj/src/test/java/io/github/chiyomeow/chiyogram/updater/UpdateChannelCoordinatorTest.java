package io.github.chiyomeow.chiyogram.updater;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigStore;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.settings.backup.BackupConfigRegistry;
import io.github.chiyomeow.chiyogram.settings.backup.SettingsBackupService;

/**
 * Unit tests for {@link UpdateChannelCoordinator} verifying single-action runtime invariants,
 * no-op re-selection protection, commit-failure safety, first-launch prompt coordination,
 * and external backup/reset reconciliation.
 */
public class UpdateChannelCoordinatorTest {

    private ConfigStore mainStore;
    private ConfigStore updaterStore;
    private RecordingRuntime runtime;

    @Before
    public void setUp() {
        ConfigStores.setFactoryForTesting(ConfigStores.InMemoryConfigStore::new);
        ConfigRegistry.clearForTesting();
        UpdateConfig.register();
        UpdateCache.register();
        UpdateChannelPromptPolicy.resetActiveSessionForTesting();
        mainStore = ConfigStores.main();
        updaterStore = ConfigStores.updater();
        runtime = new RecordingRuntime();
    }

    @After
    public void tearDown() {
        UpdateChannelPromptPolicy.resetActiveSessionForTesting();
        ConfigRegistry.clearForTesting();
        ConfigStores.resetForTesting();
    }

    @Test
    public void reselectingAlreadyActiveChannelIsNoOpAndNeverClearsCacheOrDownloads() {
        mainStore.putInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, UpdateConfig.CHANNEL_RELEASE);

        UpdateChannelCoordinator.SettingsApplyResult result =
                UpdateChannelCoordinator.applySettingsChannelChoice(
                        mainStore, updaterStore, runtime, UpdateConfig.CHANNEL_RELEASE);

        assertTrue(result.committed);
        assertFalse(result.effectiveChannelChanged);
        assertFalse(result.shouldTriggerImmediateCheck());
        assertEquals(UpdateConfig.CHANNEL_RELEASE, result.effectiveChannel);
        assertEquals(0, runtime.onChannelChangedCalls.get());
        assertEquals(0, runtime.cleanAppUpdateCalls.get());
        assertTrue("Re-confirming an active channel should backfill handled flag",
                UpdateConfig.isPromptHandled(updaterStore));
    }

    @Test
    public void switchingBetweenEnabledChannelsCallsOnlyOnChannelChanged() {
        mainStore.putInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, UpdateConfig.CHANNEL_RELEASE);

        UpdateChannelCoordinator.SettingsApplyResult result =
                UpdateChannelCoordinator.applySettingsChannelChoice(
                        mainStore, updaterStore, runtime, UpdateConfig.CHANNEL_BETA);

        assertTrue(result.committed);
        assertTrue(result.effectiveChannelChanged);
        assertTrue(result.shouldTriggerImmediateCheck());
        assertEquals(UpdateConfig.CHANNEL_BETA, mainStore.getInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, -1));
        assertTrue(UpdateConfig.isPromptHandled(updaterStore));
        assertEquals(1, runtime.onChannelChangedCalls.get());
        assertEquals(0, runtime.cleanAppUpdateCalls.get());
    }

    @Test
    public void switchingFromEnabledToOffCallsOnlyCleanAppUpdate() {
        mainStore.putInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, UpdateConfig.CHANNEL_BETA);

        UpdateChannelCoordinator.SettingsApplyResult result =
                UpdateChannelCoordinator.applySettingsChannelChoice(
                        mainStore, updaterStore, runtime, UpdateConfig.CHANNEL_OFF);

        assertTrue(result.committed);
        assertTrue(result.effectiveChannelChanged);
        assertFalse(result.shouldTriggerImmediateCheck());
        assertEquals(UpdateConfig.CHANNEL_OFF, mainStore.getInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, -1));
        assertTrue(UpdateConfig.isPromptHandled(updaterStore));
        assertEquals(0, runtime.onChannelChangedCalls.get());
        assertEquals(1, runtime.cleanAppUpdateCalls.get());
    }

    @Test
    public void pickingManualFromAbsentWritesExplicitZeroWithoutClearingManualDownloads() {
        UpdateChannelCoordinator.SettingsApplyResult result =
                UpdateChannelCoordinator.applySettingsChannelChoice(
                        mainStore, updaterStore, runtime, UpdateConfig.CHANNEL_OFF);

        assertTrue(result.committed);
        assertFalse(result.effectiveChannelChanged);
        assertFalse(result.shouldTriggerImmediateCheck());
        assertTrue(mainStore.contains(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL));
        assertEquals(UpdateConfig.CHANNEL_OFF, mainStore.getInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, -1));
        assertTrue(UpdateConfig.isPromptHandled(updaterStore));
        assertEquals(0, runtime.onChannelChangedCalls.get());
        assertEquals(0, runtime.cleanAppUpdateCalls.get());
    }

    @Test
    public void repairingCorruptChannelInSettingsTriggersExactlyOneMatchingRuntimeAction() {
        // Corrupt string value repaired to OFF -> cleanAppUpdate only
        ConfigStore corruptToOffStore = new RawObjectStore(
                ConfigStores.STORE_MAIN,
                Collections.singletonMap(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, "broken")
        );
        UpdateChannelCoordinator.SettingsApplyResult offResult =
                UpdateChannelCoordinator.applySettingsChannelChoice(
                        corruptToOffStore, updaterStore, runtime, UpdateConfig.CHANNEL_OFF);
        assertTrue(offResult.committed);
        assertTrue(offResult.effectiveChannelChanged);
        assertFalse(offResult.shouldTriggerImmediateCheck());
        assertEquals(0, runtime.onChannelChangedCalls.get());
        assertEquals(1, runtime.cleanAppUpdateCalls.get());

        // Corrupt out-of-range int repaired to Release -> onChannelChanged only
        runtime.reset();
        mainStore.putInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, 99);
        UpdateChannelCoordinator.SettingsApplyResult relResult =
                UpdateChannelCoordinator.applySettingsChannelChoice(
                        mainStore, updaterStore, runtime, UpdateConfig.CHANNEL_RELEASE);
        assertTrue(relResult.committed);
        assertTrue(relResult.effectiveChannelChanged);
        assertTrue(relResult.shouldTriggerImmediateCheck());
        assertEquals(1, runtime.onChannelChangedCalls.get());
        assertEquals(0, runtime.cleanAppUpdateCalls.get());
    }

    @Test
    public void failedCommitInSettingsNeverMutatesRuntimeOrHandledMarker() {
        ConfigStore failingMain = new FailingCommitStore(ConfigStores.STORE_MAIN);
        UpdateChannelCoordinator.SettingsApplyResult result =
                UpdateChannelCoordinator.applySettingsChannelChoice(
                        failingMain, updaterStore, runtime, UpdateConfig.CHANNEL_RELEASE);

        assertFalse(result.committed);
        assertFalse(result.effectiveChannelChanged);
        assertFalse(result.shouldTriggerImmediateCheck());
        assertEquals(0, runtime.onChannelChangedCalls.get());
        assertEquals(0, runtime.cleanAppUpdateCalls.get());
        assertFalse(UpdateConfig.isPromptHandled(updaterStore));
    }

    @Test
    public void firstLaunchSaveSchedulesOneAutoCheckOnlyForEnabledChannels() {
        // Stable -> onChannelChanged + schedule one auto check
        UpdateChannelCoordinator.FirstLaunchResult stableRes =
                UpdateChannelCoordinator.saveFirstLaunchChoice(
                        mainStore, updaterStore, runtime, UpdateConfig.CHANNEL_RELEASE);
        assertEquals(UpdateChannelPromptPolicy.SaveOutcome.SAVED_AUTO_ENABLED, stableRes.outcome);
        assertTrue(stableRes.shouldScheduleOneAutoCheck);
        assertEquals(1, runtime.onChannelChangedCalls.get());
        assertEquals(0, runtime.cleanAppUpdateCalls.get());

        // Stale retry from duplicate sheet -> aborted, 0 runtime calls, no check
        runtime.reset();
        UpdateChannelCoordinator.FirstLaunchResult staleRes =
                UpdateChannelCoordinator.saveFirstLaunchChoice(
                        mainStore, updaterStore, runtime, UpdateConfig.CHANNEL_BETA);
        assertEquals(UpdateChannelPromptPolicy.SaveOutcome.STALE_ABORTED, staleRes.outcome);
        assertFalse(staleRes.shouldScheduleOneAutoCheck);
        assertEquals(0, runtime.onChannelChangedCalls.get());
        assertEquals(0, runtime.cleanAppUpdateCalls.get());

        // Fresh install + Manual -> 0 runtime calls, no check
        setUp();
        UpdateChannelCoordinator.FirstLaunchResult manualRes =
                UpdateChannelCoordinator.saveFirstLaunchChoice(
                        mainStore, updaterStore, runtime, UpdateConfig.CHANNEL_OFF);
        assertEquals(UpdateChannelPromptPolicy.SaveOutcome.SAVED_MANUAL, manualRes.outcome);
        assertFalse(manualRes.shouldScheduleOneAutoCheck);
        assertEquals(0, runtime.onChannelChangedCalls.get());
        assertEquals(0, runtime.cleanAppUpdateCalls.get());

        // Fresh install + Skip -> 0 runtime calls, no check, key stays absent
        setUp();
        UpdateChannelCoordinator.FirstLaunchResult skipRes =
                UpdateChannelCoordinator.recordFirstLaunchSkip(mainStore, updaterStore);
        assertEquals(UpdateChannelPromptPolicy.SaveOutcome.SKIPPED, skipRes.outcome);
        assertFalse(skipRes.shouldScheduleOneAutoCheck);
        assertFalse(mainStore.contains(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL));
        assertTrue(UpdateConfig.isPromptHandled(updaterStore));
    }

    @Test
    public void reconcileAfterExternalStoreChangeSynchronizesBackupImportAndReset() {
        // 1. Backup restored Beta on fresh device -> backfills handled, calls onChannelChanged only
        mainStore.putInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, UpdateConfig.CHANNEL_BETA);
        assertEquals(UpdateChannelCoordinator.ReconcileAction.RESET_FOR_ENABLED_CHANNEL,
                UpdateChannelCoordinator.reconcileAfterExternalStoreChange(mainStore, updaterStore, runtime));
        assertTrue(UpdateConfig.isPromptHandled(updaterStore));
        assertEquals(1, runtime.onChannelChangedCalls.get());
        assertEquals(0, runtime.cleanAppUpdateCalls.get());

        // 2. Backup restored explicit OFF -> keeps handled, calls cleanAppUpdate only
        runtime.reset();
        mainStore.putInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, UpdateConfig.CHANNEL_OFF);
        assertEquals(UpdateChannelCoordinator.ReconcileAction.CLEANED_FOR_OFF,
                UpdateChannelCoordinator.reconcileAfterExternalStoreChange(mainStore, updaterStore, runtime));
        assertTrue(UpdateConfig.isPromptHandled(updaterStore));
        assertEquals(0, runtime.onChannelChangedCalls.get());
        assertEquals(1, runtime.cleanAppUpdateCalls.get());

        // 3. Settings reset cleared nkmrcfg -> preserves handled marker, calls cleanAppUpdate only
        runtime.reset();
        mainStore.remove(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL);
        assertEquals(UpdateChannelCoordinator.ReconcileAction.CLEANED_FOR_OFF,
                UpdateChannelCoordinator.reconcileAfterExternalStoreChange(mainStore, updaterStore, runtime));
        assertTrue(UpdateConfig.isPromptHandled(updaterStore));
        assertEquals(0, runtime.onChannelChangedCalls.get());
        assertEquals(1, runtime.cleanAppUpdateCalls.get());

        // 4. Backup omitted AutoUpdateChannel on fresh unhandled device -> does NOT prematurely mark handled
        setUp();
        assertEquals(UpdateChannelCoordinator.ReconcileAction.CLEANED_FOR_OFF,
                UpdateChannelCoordinator.reconcileAfterExternalStoreChange(mainStore, updaterStore, runtime));
        assertFalse(UpdateConfig.isPromptHandled(updaterStore));
        assertEquals(0, runtime.onChannelChangedCalls.get());
        assertEquals(1, runtime.cleanAppUpdateCalls.get());
    }

    @Test
    public void memoryBeforeDiskCommitFailureOnFirstLaunchEnableRollsBackAndBlocksAutoChecks() {
        ConfigStore dirtyFailMain = createMemoryBeforeDiskFailureProxy(mainStore, false);

        UpdateChannelCoordinator.FirstLaunchResult result =
                UpdateChannelCoordinator.saveFirstLaunchChoice(
                        dirtyFailMain, updaterStore, runtime, UpdateConfig.CHANNEL_BETA);

        assertEquals(UpdateChannelPromptPolicy.SaveOutcome.WRITE_FAILED, result.outcome);
        assertFalse(result.shouldScheduleOneAutoCheck);
        assertEquals(0, runtime.onChannelChangedCalls.get());
        assertEquals(0, runtime.cleanAppUpdateCalls.get());
        assertEquals(UpdateConfig.CHANNEL_OFF, UpdateConfig.getChannel());
        assertFalse(UpdateConfig.isAutoCheckEnabled());
        assertFalse(UpdateConfig.isPromptHandled(updaterStore));
        assertEquals(UpdateChannelPromptPolicy.LaunchDecision.DEFER,
                UpdateChannelPromptPolicy.evaluateOnLaunch(null));

        // Retry after disk recovers succeeds cleanly.
        UpdateChannelCoordinator.FirstLaunchResult retry =
                UpdateChannelCoordinator.saveFirstLaunchChoice(
                        mainStore, updaterStore, runtime, UpdateConfig.CHANNEL_BETA);
        assertEquals(UpdateChannelPromptPolicy.SaveOutcome.SAVED_AUTO_ENABLED, retry.outcome);
        assertTrue(retry.shouldScheduleOneAutoCheck);
        assertEquals(UpdateConfig.CHANNEL_BETA, UpdateConfig.getChannel());
        assertTrue(UpdateConfig.isAutoCheckEnabled());
        assertEquals(1, runtime.onChannelChangedCalls.get());
    }

    @Test
    public void memoryBeforeDiskCommitFailureWithBrokenRollbackStillGuardsUnconfirmedValue() {
        ConfigStore hostileMain = createMemoryBeforeDiskFailureProxy(mainStore, true);

        UpdateChannelCoordinator.FirstLaunchResult result =
                UpdateChannelCoordinator.saveFirstLaunchChoice(
                        hostileMain, updaterStore, runtime, UpdateConfig.CHANNEL_BETA);

        assertEquals(UpdateChannelPromptPolicy.SaveOutcome.WRITE_FAILED, result.outcome);
        assertFalse(result.shouldScheduleOneAutoCheck);
        assertEquals("Dirty memory must remain masked even if rollback throws",
                UpdateConfig.CHANNEL_OFF, UpdateConfig.getChannel());
        assertFalse(UpdateConfig.isAutoCheckEnabled());
        assertEquals(UpdateChannelPromptPolicy.LaunchDecision.DEFER,
                UpdateChannelPromptPolicy.evaluateOnLaunch(null));

        // Subsequent successful commit clears the guard.
        UpdateChannelCoordinator.FirstLaunchResult retry =
                UpdateChannelCoordinator.saveFirstLaunchChoice(
                        mainStore, updaterStore, runtime, UpdateConfig.CHANNEL_RELEASE);
        assertEquals(UpdateChannelPromptPolicy.SaveOutcome.SAVED_AUTO_ENABLED, retry.outcome);
        assertEquals(UpdateConfig.CHANNEL_RELEASE, UpdateConfig.getChannel());
        assertTrue(UpdateConfig.isAutoCheckEnabled());
    }

    @Test
    public void memoryBeforeDiskCommitFailureOnSettingsSwitchAndDisablePreservesConfirmedChannel() {
        // Switch Release -> Beta fails disk commit after mutating memory
        mainStore.putInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, UpdateConfig.CHANNEL_RELEASE);
        ConfigStore dirtyFailMain = createMemoryBeforeDiskFailureProxy(mainStore, false);

        UpdateChannelCoordinator.SettingsApplyResult switchRes =
                UpdateChannelCoordinator.applySettingsChannelChoice(
                        dirtyFailMain, updaterStore, runtime, UpdateConfig.CHANNEL_BETA);
        assertFalse(switchRes.committed);
        assertFalse(switchRes.effectiveChannelChanged);
        assertFalse(switchRes.shouldTriggerImmediateCheck());
        assertEquals(UpdateConfig.CHANNEL_RELEASE, switchRes.effectiveChannel);
        assertEquals(UpdateConfig.CHANNEL_RELEASE, UpdateConfig.getChannel());
        assertEquals(0, runtime.onChannelChangedCalls.get());
        assertEquals(0, runtime.cleanAppUpdateCalls.get());

        // Disable Beta -> Off fails disk commit after mutating memory
        mainStore.putInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, UpdateConfig.CHANNEL_BETA);
        UpdateChannelCoordinator.SettingsApplyResult disableRes =
                UpdateChannelCoordinator.applySettingsChannelChoice(
                        dirtyFailMain, updaterStore, runtime, UpdateConfig.CHANNEL_OFF);
        assertFalse(disableRes.committed);
        assertFalse(disableRes.effectiveChannelChanged);
        assertEquals(UpdateConfig.CHANNEL_BETA, disableRes.effectiveChannel);
        assertEquals(UpdateConfig.CHANNEL_BETA, UpdateConfig.getChannel());
        assertTrue(UpdateConfig.isAutoCheckEnabled());
        assertEquals(0, runtime.onChannelChangedCalls.get());
        assertEquals(0, runtime.cleanAppUpdateCalls.get());
    }

    @Test
    public void memoryBeforeDiskCommitFailureOnSkipRollsBackHandledMarkerAndAllowsRetry() {
        ConfigStore dirtyFailUpdater = createMemoryBeforeDiskFailureProxy(updaterStore, false);

        UpdateChannelCoordinator.FirstLaunchResult skipRes =
                UpdateChannelCoordinator.recordFirstLaunchSkip(mainStore, dirtyFailUpdater);
        assertEquals(UpdateChannelPromptPolicy.SaveOutcome.WRITE_FAILED, skipRes.outcome);
        assertFalse(skipRes.shouldScheduleOneAutoCheck);
        assertFalse(UpdateConfig.isPromptHandled(updaterStore));
        assertTrue(UpdateChannelPromptPolicy.shouldPauseStartupAutoCheck(mainStore, updaterStore));

        // Async serialized retry succeeds cleanly
        AtomicReference<UpdateChannelCoordinator.FirstLaunchResult> asyncResult = new AtomicReference<>();
        UpdateChannelCoordinator.recordFirstLaunchSkipAsync(
                mainStore, updaterStore, Runnable::run, Runnable::run, asyncResult::set);
        assertEquals(UpdateChannelPromptPolicy.SaveOutcome.SKIPPED, asyncResult.get().outcome);
        assertTrue(UpdateConfig.isPromptHandled(updaterStore));
    }

    @Test
    public void backupImportReconciliationIsNoOpForUnrelatedSameChannelAndPartialFailures() {
        // 1. Theme/unrelated-only import across all 3 channels (0, 1, 2) -> NO_OP, 0 runtime calls
        for (int ch : new int[]{UpdateConfig.CHANNEL_BETA, UpdateConfig.CHANNEL_RELEASE, UpdateConfig.CHANNEL_OFF}) {
            setUp();
            mainStore.putInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, ch);
            updaterStore.putBoolean(UpdateConfig.KEY_UPDATE_CHANNEL_PROMPT_HANDLED, true);
            UpdateChannelPromptPolicy.ChannelInspection before =
                    UpdateChannelPromptPolicy.inspectChannel(mainStore);
            mainStore.putBoolean("OtherAppearanceSetting", true);

            assertEquals(UpdateChannelCoordinator.ReconcileAction.NO_OP,
                    UpdateChannelCoordinator.reconcileAfterBackupImport(
                            before, true, mainStore, updaterStore, runtime));
            assertEquals(0, runtime.onChannelChangedCalls.get());
            assertEquals(0, runtime.cleanAppUpdateCalls.get());
        }

        // 2. Same effective channel (ABSENT -> explicit 0 in backup): NO_OP runtime, STILL backfills handled!
        setUp();
        UpdateChannelPromptPolicy.ChannelInspection beforeAbsent =
                UpdateChannelPromptPolicy.inspectChannel(mainStore);
        mainStore.putInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, UpdateConfig.CHANNEL_OFF);
        assertEquals(UpdateChannelCoordinator.ReconcileAction.NO_OP,
                UpdateChannelCoordinator.reconcileAfterBackupImport(
                        beforeAbsent, true, mainStore, updaterStore, runtime));
        assertTrue("Valid explicit 0 restored from backup must backfill handled marker independently",
                UpdateConfig.isPromptHandled(updaterStore));
        assertEquals(0, runtime.onChannelChangedCalls.get());
        assertEquals(0, runtime.cleanAppUpdateCalls.get());

        // 3. Partial store commit failure (nkmrcfg did NOT commit) -> NO_OP, 0 runtime calls
        setUp();
        mainStore.putInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, UpdateConfig.CHANNEL_BETA);
        UpdateChannelPromptPolicy.ChannelInspection beforeBeta =
                UpdateChannelPromptPolicy.inspectChannel(mainStore);
        assertEquals(UpdateChannelCoordinator.ReconcileAction.NO_OP,
                UpdateChannelCoordinator.reconcileAfterBackupImport(
                        beforeBeta, false, mainStore, updaterStore, runtime));
        assertEquals(0, runtime.onChannelChangedCalls.get());
        assertEquals(0, runtime.cleanAppUpdateCalls.get());
    }

    @Test
    public void backupImportAndFullResetInvalidateRuntimeOnlyOnActualEffectiveChannelChanges() {
        // 4. Real channel switch in backup: Release (1) -> Beta (2) calls onChannelChanged once
        mainStore.putInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, UpdateConfig.CHANNEL_RELEASE);
        UpdateChannelPromptPolicy.ChannelInspection beforeRel =
                UpdateChannelPromptPolicy.inspectChannel(mainStore);
        mainStore.putInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, UpdateConfig.CHANNEL_BETA);
        assertEquals(UpdateChannelCoordinator.ReconcileAction.RESET_FOR_ENABLED_CHANNEL,
                UpdateChannelCoordinator.reconcileAfterBackupImport(
                        beforeRel, true, mainStore, updaterStore, runtime));
        assertEquals(1, runtime.onChannelChangedCalls.get());
        assertEquals(0, runtime.cleanAppUpdateCalls.get());
        assertTrue(UpdateConfig.isPromptHandled(updaterStore));

        // Beta (2) -> Off (0) calls cleanAppUpdate once
        runtime.reset();
        UpdateChannelPromptPolicy.ChannelInspection beforeBeta =
                UpdateChannelPromptPolicy.inspectChannel(mainStore);
        mainStore.putInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, UpdateConfig.CHANNEL_OFF);
        assertEquals(UpdateChannelCoordinator.ReconcileAction.CLEANED_FOR_OFF,
                UpdateChannelCoordinator.reconcileAfterBackupImport(
                        beforeBeta, true, mainStore, updaterStore, runtime));
        assertEquals(0, runtime.onChannelChangedCalls.get());
        assertEquals(1, runtime.cleanAppUpdateCalls.get());

        // 5a. Full settings reset from Beta (2) -> ABSENT (effective 0): cleans once, preserves handled
        setUp();
        mainStore.putInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, UpdateConfig.CHANNEL_BETA);
        updaterStore.putBoolean(UpdateConfig.KEY_UPDATE_CHANNEL_PROMPT_HANDLED, true);
        UpdateChannelPromptPolicy.ChannelInspection beforeResetBeta =
                UpdateChannelPromptPolicy.inspectChannel(mainStore);
        mainStore.remove(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL);
        assertEquals(UpdateChannelCoordinator.ReconcileAction.CLEANED_FOR_OFF,
                UpdateChannelCoordinator.reconcileAfterSettingsReset(
                        beforeResetBeta, mainStore, updaterStore, runtime));
        assertEquals(0, runtime.onChannelChangedCalls.get());
        assertEquals(1, runtime.cleanAppUpdateCalls.get());
        assertTrue("Full settings reset must preserve device-local handled marker",
                UpdateConfig.isPromptHandled(updaterStore));

        // 5b. Full settings reset when already OFF (0) -> ABSENT (effective 0): NO_OP, preserves handled
        setUp();
        mainStore.putInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, UpdateConfig.CHANNEL_OFF);
        updaterStore.putBoolean(UpdateConfig.KEY_UPDATE_CHANNEL_PROMPT_HANDLED, true);
        UpdateChannelPromptPolicy.ChannelInspection beforeResetOff =
                UpdateChannelPromptPolicy.inspectChannel(mainStore);
        mainStore.remove(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL);
        assertEquals(UpdateChannelCoordinator.ReconcileAction.NO_OP,
                UpdateChannelCoordinator.reconcileAfterSettingsReset(
                        beforeResetOff, mainStore, updaterStore, runtime));
        assertEquals(0, runtime.onChannelChangedCalls.get());
        assertEquals(0, runtime.cleanAppUpdateCalls.get());
        assertTrue(UpdateConfig.isPromptHandled(updaterStore));
    }

    @Test
    public void dirtyChannelGuardSurvivesRegisterAndBackupSchemaRegistration() {
        ConfigStore hostileMain = createMemoryBeforeDiskFailureProxy(mainStore, true);

        UpdateChannelCoordinator.FirstLaunchResult result =
                UpdateChannelCoordinator.saveFirstLaunchChoice(
                        hostileMain, updaterStore, runtime, UpdateConfig.CHANNEL_BETA);

        assertEquals(UpdateChannelPromptPolicy.SaveOutcome.WRITE_FAILED, result.outcome);
        assertEquals(UpdateConfig.CHANNEL_OFF, UpdateConfig.getChannel());

        UpdateConfig.register();
        BackupConfigRegistry.getRestorableMainConfigTypes();

        assertEquals("Re-registering configs must never expose an unconfirmed dirty channel",
                UpdateConfig.CHANNEL_OFF, UpdateConfig.getChannel());
        assertFalse(UpdateConfig.isAutoCheckEnabled());
        assertTrue(UpdateChannelPromptPolicy.shouldPauseStartupAutoCheck());
    }

    @Test
    public void corruptOriginalChannelRepairFailureSurvivesRegisterAndBackupSchemaRegistration() {
        mainStore.putInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, Integer.MAX_VALUE);
        ConfigStore dirtyFailMain = createMemoryBeforeDiskFailureProxy(mainStore, false);

        UpdateChannelCoordinator.SettingsApplyResult result =
                UpdateChannelCoordinator.applySettingsChannelChoice(
                        dirtyFailMain, updaterStore, runtime, UpdateConfig.CHANNEL_BETA);

        assertFalse(result.committed);
        assertEquals(UpdateConfig.CHANNEL_OFF, UpdateConfig.getChannel());
        assertEquals(UpdateChannelPromptPolicy.ChannelPresence.CORRUPT,
                UpdateChannelPromptPolicy.inspectChannel(mainStore).presence);

        UpdateConfig.register();
        BackupConfigRegistry.getRestorableMainConfigTypes();

        assertEquals(UpdateConfig.CHANNEL_OFF, UpdateConfig.getChannel());
        assertEquals(UpdateChannelPromptPolicy.ChannelPresence.CORRUPT,
                UpdateChannelPromptPolicy.inspectChannel(mainStore).presence);
        assertFalse(UpdateConfig.isAutoCheckEnabled());
    }

    @Test
    public void concurrentLaunchEvaluationDuringFailingWriteReadsConfirmedSnapshotAndNeverMarksHandled()
            throws Exception {
        UpdateChannelPromptPolicy.ForegroundContext safeHome =
                new UpdateChannelPromptPolicy.ForegroundContext(
                        true, true, false, true, true, false, false, false, false);
        CountDownLatch enteredCommit = new CountDownLatch(1);
        CountDownLatch releaseCommit = new CountDownLatch(1);
        ConfigStore pausedFailingMain = (ConfigStore) Proxy.newProxyInstance(
                ConfigStore.class.getClassLoader(),
                new Class<?>[]{ConfigStore.class},
                (proxy, method, args) -> {
                    Object res = method.invoke(mainStore, args);
                    if ("editCommit".equals(method.getName())) {
                        enteredCommit.countDown();
                        releaseCommit.await(4, TimeUnit.SECONDS);
                        return false;
                    }
                    return res;
                }
        );

        AtomicReference<UpdateChannelCoordinator.FirstLaunchResult> writeResult = new AtomicReference<>();
        Thread writer = new Thread(() -> writeResult.set(
                UpdateChannelCoordinator.saveFirstLaunchChoice(
                        pausedFailingMain, updaterStore, runtime, UpdateConfig.CHANNEL_BETA)));
        writer.start();

        assertTrue("Writer must reach commit pause", enteredCommit.await(4, TimeUnit.SECONDS));

        // While unconfirmed Beta (2) is in memory awaiting disk result, readers must see confirmed OFF (0).
        assertEquals(UpdateConfig.CHANNEL_OFF, UpdateConfig.getChannel());
        assertTrue(UpdateChannelPromptPolicy.shouldPauseStartupAutoCheck());
        assertEquals(UpdateChannelPromptPolicy.LaunchDecision.DEFER,
                UpdateChannelPromptPolicy.evaluateOnLaunch(mainStore, updaterStore, safeHome));

        // Even when evaluateOnLaunch crosses the exact moment the write fails and rolls back,
        // it must defer and never adopt or write handled=true.
        ConfigStore releasingFlags = (ConfigStore) Proxy.newProxyInstance(
                ConfigStore.class.getClassLoader(),
                new Class<?>[]{ConfigStore.class},
                (proxy, method, args) -> {
                    Object res = method.invoke(updaterStore, args);
                    if ("getBoolean".equals(method.getName())) {
                        releaseCommit.countDown();
                    }
                    return res;
                }
        );
        assertEquals(UpdateChannelPromptPolicy.LaunchDecision.DEFER,
                UpdateChannelPromptPolicy.evaluateOnLaunch(mainStore, releasingFlags, null));

        writer.join(4000L);
        assertFalse(writer.isAlive());
        assertEquals(UpdateChannelPromptPolicy.SaveOutcome.WRITE_FAILED, writeResult.get().outcome);
        assertEquals(UpdateConfig.CHANNEL_OFF, UpdateConfig.getChannel());
        assertFalse(UpdateConfig.isPromptHandled(updaterStore));
        assertTrue(UpdateChannelPromptPolicy.shouldPauseStartupAutoCheck());
    }

    @Test
    public void unrelatedMainStoreBackupPreservesDirtyGuardWhileExplicitChannelBackupClearsIt() {
        ConfigStore hostileMain = createMemoryBeforeDiskFailureProxy(mainStore, true);
        UpdateChannelCoordinator.FirstLaunchResult failed =
                UpdateChannelCoordinator.saveFirstLaunchChoice(
                        hostileMain, updaterStore, runtime, UpdateConfig.CHANNEL_BETA);
        assertEquals(UpdateChannelPromptPolicy.SaveOutcome.WRITE_FAILED, failed.outcome);
        assertEquals(UpdateConfig.CHANNEL_OFF, UpdateConfig.getChannel());

        SettingsBackupService.PreferencesBackend liveBackend = new SettingsBackupService.PreferencesBackend() {
            @NonNull
            @Override
            public Map<String, ?> readAll(@NonNull String storeName) {
                return ConfigStores.get(storeName).getAll();
            }

            @Override
            public boolean writeStore(
                    @NonNull String storeName,
                    @Nullable Set<String> keysToRemove,
                    @NonNull Map<String, Object> valuesToWrite
            ) {
                ConfigStore store = ConfigStores.get(storeName);
                if (keysToRemove != null) {
                    keysToRemove.forEach(store::remove);
                }
                for (Map.Entry<String, Object> entry : valuesToWrite.entrySet()) {
                    if (entry.getValue() instanceof Integer v) {
                        store.putInt(entry.getKey(), v);
                    } else if (entry.getValue() instanceof Boolean v) {
                        store.putBoolean(entry.getKey(), v);
                    }
                }
                return true;
            }
        };
        SettingsBackupService.PostImportHooks hook = new SettingsBackupService.PostImportHooks() {
            @Override public void onStoresCommitted() {}
            @Override
            public void onStoresCommitted(
                    @Nullable UpdateChannelPromptPolicy.ChannelInspection mainChannelBefore,
                    boolean mainStoreCommitted,
                    boolean mainChannelKeyWritten,
                    boolean isFullReset
            ) {
                UpdateChannelCoordinator.reconcileAfterBackupImport(
                        mainChannelBefore,
                        mainStoreCommitted,
                        mainChannelKeyWritten,
                        mainStore,
                        updaterStore,
                        runtime
                );
            }
        };

        // Unrelated nkmrcfg import must NOT clear the dirty channel guard.
        JsonObject unrelatedBackup = new JsonObject();
        JsonObject mainObj = new JsonObject();
        mainObj.addProperty("CombineMessage", 1);
        unrelatedBackup.add(ConfigStores.STORE_MAIN, mainObj);

        SettingsBackupService.ImportExecutionResult unrelatedRes =
                SettingsBackupService.importSettings(unrelatedBackup, liveBackend, hook);
        assertTrue(unrelatedRes.isFullSuccess());
        assertEquals(1, mainStore.getInt("CombineMessage", -1));
        assertEquals("Unrelated nkmrcfg backup must not unmask dirty AutoUpdateChannel",
                UpdateConfig.CHANNEL_OFF, UpdateConfig.getChannel());
        assertFalse(UpdateConfig.isPromptHandled(updaterStore));
        assertEquals(0, runtime.onChannelChangedCalls.get());
        assertEquals(0, runtime.cleanAppUpdateCalls.get());

        // Explicit AutoUpdateChannel=2 backup commits the key and legitimately activates Beta.
        JsonObject channelBackup = new JsonObject();
        JsonObject channelObj = new JsonObject();
        channelObj.addProperty(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, UpdateConfig.CHANNEL_BETA);
        channelBackup.add(ConfigStores.STORE_MAIN, channelObj);

        SettingsBackupService.ImportExecutionResult channelRes =
                SettingsBackupService.importSettings(channelBackup, liveBackend, hook);
        assertTrue(channelRes.isFullSuccess());
        assertEquals(UpdateConfig.CHANNEL_BETA, UpdateConfig.getChannel());
        assertTrue(UpdateConfig.isPromptHandled(updaterStore));
        assertEquals(1, runtime.onChannelChangedCalls.get());
        assertEquals(0, runtime.cleanAppUpdateCalls.get());
    }

    @Test
    public void swipeDismissSlowAsyncSkipHoldsPromptSessionTokenUntilCommitCompletes() {
        UpdateChannelPromptPolicy.ForegroundContext safeHome =
                new UpdateChannelPromptPolicy.ForegroundContext(
                        true, true, false, true, true, false, false, false, false);
        Object sessionToken = new Object();
        assertTrue(UpdateChannelPromptPolicy.tryAcquirePromptSession(sessionToken));

        List<Runnable> writeQueue = new ArrayList<>();
        List<Runnable> uiQueue = new ArrayList<>();
        AtomicReference<UpdateChannelCoordinator.FirstLaunchResult> completed = new AtomicReference<>();

        UpdateChannelCoordinator.recordFirstLaunchSkipForSessionAsync(
                sessionToken,
                mainStore,
                updaterStore,
                writeQueue::add,
                uiQueue::add,
                completed::set
        );

        // Window 1: Sheet already dismissed, disk skip still queued -> session held, evaluateOnLaunch DEFERS.
        assertTrue(UpdateChannelPromptPolicy.isPromptSessionActive());
        assertEquals(UpdateChannelPromptPolicy.LaunchDecision.DEFER,
                UpdateChannelPromptPolicy.evaluateOnLaunch(mainStore, updaterStore, safeHome));

        // Window 2: Disk skip finishes on background thread, UI callback not yet drained -> still held & handled.
        assertEquals(1, writeQueue.size());
        writeQueue.remove(0).run();
        assertTrue(UpdateChannelPromptPolicy.isPromptSessionActive());
        assertTrue(UpdateConfig.isPromptHandled(updaterStore));
        assertEquals(UpdateChannelPromptPolicy.LaunchDecision.ALREADY_HANDLED,
                UpdateChannelPromptPolicy.evaluateOnLaunch(mainStore, updaterStore, safeHome));

        // Window 3: UI callback runs -> session released, caller notified, stays ALREADY_HANDLED.
        assertEquals(1, uiQueue.size());
        uiQueue.remove(0).run();
        assertFalse(UpdateChannelPromptPolicy.isPromptSessionActive());
        assertEquals(UpdateChannelPromptPolicy.SaveOutcome.SKIPPED, completed.get().outcome);
        assertEquals(UpdateChannelPromptPolicy.LaunchDecision.ALREADY_HANDLED,
                UpdateChannelPromptPolicy.evaluateOnLaunch(mainStore, updaterStore, safeHome));
    }

    @Test
    public void evaluateOnLaunchForUiBackfillsHandledAsynchronouslyAndReverifiesConfirmedChannel() {
        UpdateChannelPromptPolicy.ForegroundContext safeHome =
                new UpdateChannelPromptPolicy.ForegroundContext(
                        true, true, false, true, true, false, false, false, false);
        List<Runnable> backfillQueue = new ArrayList<>();

        // Case A: Existing valid channel adopts without synchronous disk commit, then backfills on executor.
        mainStore.putInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, UpdateConfig.CHANNEL_RELEASE);
        assertEquals(UpdateChannelPromptPolicy.LaunchDecision.ADOPT_EXISTING,
                UpdateChannelCoordinator.evaluateOnLaunchForUi(mainStore, updaterStore, safeHome, backfillQueue::add));
        assertFalse("UI evaluation must not perform synchronous disk commit on caller thread",
                UpdateConfig.isPromptHandled(updaterStore));
        assertEquals(1, backfillQueue.size());
        backfillQueue.remove(0).run();
        assertTrue(UpdateConfig.isPromptHandled(updaterStore));

        // Case B: If channel disappears before async backfill runs, re-verification refuses to mark handled.
        setUp();
        mainStore.putInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, UpdateConfig.CHANNEL_RELEASE);
        assertEquals(UpdateChannelPromptPolicy.LaunchDecision.ADOPT_EXISTING,
                UpdateChannelCoordinator.evaluateOnLaunchForUi(mainStore, updaterStore, safeHome, backfillQueue::add));
        mainStore.remove(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL);
        assertEquals(1, backfillQueue.size());
        backfillQueue.remove(0).run();
        assertFalse("Async backfill must re-verify confirmed channel before persisting handled=true",
                UpdateConfig.isPromptHandled(updaterStore));
    }

    @Test
    public void failedBackupImportTouchingUpdateChannelRollsBackAndPreservesConfirmedState() throws Exception {
        // Case A: Memory-before-disk failure returning false on OFF -> BETA import
        mainStore.putInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, UpdateConfig.CHANNEL_OFF);
        AtomicInteger channelDuringWrite = new AtomicInteger(-1);
        SettingsBackupService.PreferencesBackend failingMemBackend = new SettingsBackupService.PreferencesBackend() {
            @NonNull
            @Override
            public Map<String, ?> readAll(@NonNull String storeName) {
                return ConfigStores.get(storeName).getAll();
            }

            @Override
            public boolean writeStore(
                    @NonNull String storeName,
                    @Nullable Set<String> keysToRemove,
                    @NonNull Map<String, Object> valuesToWrite
            ) {
                ConfigStore store = ConfigStores.get(storeName);
                if (keysToRemove != null) {
                    keysToRemove.forEach(store::remove);
                }
                for (Map.Entry<String, Object> entry : valuesToWrite.entrySet()) {
                    if (entry.getValue() instanceof Integer v) {
                        store.putInt(entry.getKey(), v);
                    } else if (entry.getValue() instanceof Boolean v) {
                        store.putBoolean(entry.getKey(), v);
                    }
                }
                if (ConfigStores.STORE_MAIN.equals(storeName) && channelDuringWrite.get() == -1) {
                    channelDuringWrite.set(UpdateConfig.getChannel());
                }
                return !ConfigStores.STORE_MAIN.equals(storeName);
            }
        };
        SettingsBackupService.PostImportHooks hook = new SettingsBackupService.PostImportHooks() {
            @Override public void onStoresCommitted() {}
            @Override
            public void onStoresCommitted(
                    @Nullable UpdateChannelPromptPolicy.ChannelInspection before,
                    boolean mainCommitted,
                    boolean mainChannelKeyWritten,
                    boolean isFullReset
            ) {
                UpdateChannelCoordinator.reconcileAfterBackupImport(
                        before, mainCommitted, mainChannelKeyWritten, mainStore, updaterStore, runtime);
            }
        };

        JsonObject offToBeta = new JsonObject();
        JsonObject mainObj = new JsonObject();
        mainObj.addProperty(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, UpdateConfig.CHANNEL_BETA);
        offToBeta.add(ConfigStores.STORE_MAIN, mainObj);

        SettingsBackupService.ImportExecutionResult failRes =
                SettingsBackupService.importSettings(offToBeta, failingMemBackend, hook);
        assertEquals(Collections.singletonList(ConfigStores.STORE_MAIN), failRes.failedStores);
        assertEquals("Reader inside failing import must see confirmed OFF, not speculative BETA",
                UpdateConfig.CHANNEL_OFF, channelDuringWrite.get());
        assertEquals(UpdateConfig.CHANNEL_OFF, UpdateConfig.getChannel());
        assertFalse(UpdateConfig.isAutoCheckEnabled());
        assertEquals(0, runtime.onChannelChangedCalls.get());
        assertEquals(0, runtime.cleanAppUpdateCalls.get());

        // Case B: Backend mutates memory then throws RuntimeException (and throws on rollback too)
        setUp();
        mainStore.putInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, UpdateConfig.CHANNEL_OFF);
        SettingsBackupService.PreferencesBackend throwingBackend = new SettingsBackupService.PreferencesBackend() {
            @NonNull
            @Override
            public Map<String, ?> readAll(@NonNull String storeName) {
                return ConfigStores.get(storeName).getAll();
            }

            @Override
            public boolean writeStore(
                    @NonNull String storeName,
                    @Nullable Set<String> keysToRemove,
                    @NonNull Map<String, Object> valuesToWrite
            ) {
                if (ConfigStores.STORE_MAIN.equals(storeName)) {
                    Object ch = valuesToWrite.get(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL);
                    if (ch instanceof Integer v && v == UpdateConfig.CHANNEL_BETA) {
                        mainStore.putInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, v);
                    }
                    throw new IllegalStateException("Simulated disk I/O crash");
                }
                return true;
            }
        };
        SettingsBackupService.ImportExecutionResult throwRes =
                SettingsBackupService.importSettings(offToBeta, throwingBackend, hook);
        assertEquals(Collections.singletonList(ConfigStores.STORE_MAIN), throwRes.failedStores);
        assertEquals(UpdateConfig.CHANNEL_OFF, UpdateConfig.getChannel());
        assertFalse(UpdateConfig.isAutoCheckEnabled());

        // Case C: Multi-store backup where STORE_TG_MAIN succeeds while STORE_MAIN fails
        setUp();
        mainStore.putInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, UpdateConfig.CHANNEL_OFF);
        channelDuringWrite.set(-1);
        JsonObject multiStore = new JsonObject();
        JsonObject tgObj = new JsonObject();
        tgObj.addProperty("fons_size", 18);
        multiStore.add(ConfigStores.STORE_TG_MAIN, tgObj);
        multiStore.add(ConfigStores.STORE_MAIN, mainObj);

        SettingsBackupService.ImportExecutionResult partialRes =
                SettingsBackupService.importSettings(multiStore, failingMemBackend, hook);
        assertEquals(Collections.singletonList(ConfigStores.STORE_TG_MAIN), partialRes.committedStores);
        assertEquals(Collections.singletonList(ConfigStores.STORE_MAIN), partialRes.failedStores);
        assertEquals(18, ConfigStores.get(ConfigStores.STORE_TG_MAIN).getInt("fons_size", -1));
        assertEquals(UpdateConfig.CHANNEL_OFF, UpdateConfig.getChannel());
        assertFalse(UpdateConfig.isAutoCheckEnabled());
        assertEquals(0, runtime.onChannelChangedCalls.get());
        assertEquals(0, runtime.cleanAppUpdateCalls.get());

        // Case D: Concurrent backup import and settings save serialize cleanly via CHANNEL_WRITE_LOCK
        setUp();
        mainStore.putInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, UpdateConfig.CHANNEL_OFF);
        CountDownLatch importInFlight = new CountDownLatch(1);
        CountDownLatch releaseImport = new CountDownLatch(1);
        SettingsBackupService.PreferencesBackend pausedImportBackend = new SettingsBackupService.PreferencesBackend() {
            @NonNull
            @Override
            public Map<String, ?> readAll(@NonNull String storeName) {
                return ConfigStores.get(storeName).getAll();
            }

            @Override
            public boolean writeStore(
                    @NonNull String storeName,
                    @Nullable Set<String> keysToRemove,
                    @NonNull Map<String, Object> valuesToWrite
            ) {
                ConfigStore store = ConfigStores.get(storeName);
                valuesToWrite.forEach((k, v) -> {
                    if (v instanceof Integer i) store.putInt(k, i);
                });
                importInFlight.countDown();
                try {
                    releaseImport.await(4, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return true;
            }
        };
        Thread importer = new Thread(() -> SettingsBackupService.importSettings(offToBeta, pausedImportBackend, hook));
        importer.start();
        assertTrue(importInFlight.await(4, TimeUnit.SECONDS));

        // While import is in flight, reader sees confirmed OFF; concurrent settings write waits cleanly.
        assertEquals(UpdateConfig.CHANNEL_OFF, UpdateConfig.getChannel());
        AtomicReference<UpdateChannelCoordinator.SettingsApplyResult> settingsRes = new AtomicReference<>();
        Thread settingsWriter = new Thread(() -> settingsRes.set(
                UpdateChannelCoordinator.applySettingsChannelChoice(
                        mainStore, updaterStore, runtime, UpdateConfig.CHANNEL_RELEASE)));
        settingsWriter.start();
        releaseImport.countDown();
        importer.join(4000L);
        settingsWriter.join(4000L);
        assertFalse(importer.isAlive());
        assertFalse(settingsWriter.isAlive());
        assertTrue(settingsRes.get().committed);
        assertEquals(UpdateConfig.CHANNEL_RELEASE, UpdateConfig.getChannel());
    }

    @Test
    public void backupExportUsesConfirmedChannelSnapshotAcrossFailedRepairFailedRollbackAndInFlightWrite()
            throws Exception {
        SettingsBackupService.PreferencesBackend liveBackend = new SettingsBackupService.PreferencesBackend() {
            @NonNull
            @Override
            public Map<String, ?> readAll(@NonNull String storeName) {
                return ConfigStores.get(storeName).getAll();
            }

            @Override
            public boolean writeStore(
                    @NonNull String storeName,
                    @Nullable Set<String> keysToRemove,
                    @NonNull Map<String, Object> valuesToWrite
            ) {
                ConfigStore store = ConfigStores.get(storeName);
                if (keysToRemove != null) keysToRemove.forEach(store::remove);
                valuesToWrite.forEach((k, v) -> {
                    if (v instanceof Integer i) store.putInt(k, i);
                    else if (v instanceof Boolean b) store.putBoolean(k, b);
                });
                return true;
            }
        };

        // Case A: Corrupt Integer.MAX_VALUE + failed repair to Beta -> export omits AutoUpdateChannel;
        // restoring that backup to a fresh environment keeps channel OFF (absent).
        mainStore.putInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, Integer.MAX_VALUE);
        ConfigStore failingRepair = createMemoryBeforeDiskFailureProxy(mainStore, false);
        UpdateChannelCoordinator.SettingsApplyResult repairRes =
                UpdateChannelCoordinator.applySettingsChannelChoice(
                        failingRepair, updaterStore, runtime, UpdateConfig.CHANNEL_BETA);
        assertFalse(repairRes.committed);
        assertEquals(UpdateConfig.CHANNEL_OFF, UpdateConfig.getChannel());

        String exportedAfterCorruptFail = SettingsBackupService.exportSettingsJson(liveBackend, false, 0, false);
        JsonObject parsedCorrupt = JsonParser.parseString(exportedAfterCorruptFail).getAsJsonObject();
        assertFalse("Dirty unconfirmed channel after corrupt repair failure must never be exported",
                parsedCorrupt.has(ConfigStores.STORE_MAIN)
                        && parsedCorrupt.getAsJsonObject(ConfigStores.STORE_MAIN).has(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL));

        setUp();
        SettingsBackupService.ImportExecutionResult freshRestore =
                SettingsBackupService.importSettings(parsedCorrupt, liveBackend, null);
        assertTrue(freshRestore.isFullSuccess());
        assertEquals(UpdateConfig.CHANNEL_OFF, UpdateConfig.getChannel());

        // Case B: Confirmed RELEASE(1) + failed switch to BETA(2) with broken rollback -> export keeps confirmed 1.
        setUp();
        mainStore.putInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, UpdateConfig.CHANNEL_RELEASE);
        ConfigStore hostileRollback = createMemoryBeforeDiskFailureProxy(mainStore, true);
        assertFalse(UpdateChannelCoordinator.applySettingsChannelChoice(
                hostileRollback, updaterStore, runtime, UpdateConfig.CHANNEL_BETA).committed);
        assertEquals(UpdateConfig.CHANNEL_RELEASE, UpdateConfig.getChannel());

        JsonObject parsedAfterHostileFail = JsonParser.parseString(
                SettingsBackupService.exportSettingsJson(liveBackend, false, 0, false)).getAsJsonObject();
        assertEquals(UpdateConfig.CHANNEL_RELEASE,
                parsedAfterHostileFail.getAsJsonObject(ConfigStores.STORE_MAIN)
                        .get(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL).getAsInt());

        // Case C: Concurrent export while setChannelCommit(BETA) is paused mid-write -> exports confirmed OFF(0) without blocking.
        setUp();
        mainStore.putInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, UpdateConfig.CHANNEL_OFF);
        CountDownLatch writePaused = new CountDownLatch(1);
        CountDownLatch releaseWrite = new CountDownLatch(1);
        ConfigStore pausedWriter = (ConfigStore) Proxy.newProxyInstance(
                ConfigStore.class.getClassLoader(),
                new Class<?>[]{ConfigStore.class},
                (proxy, method, args) -> {
                    Object res = method.invoke(mainStore, args);
                    if ("editCommit".equals(method.getName())) {
                        writePaused.countDown();
                        releaseWrite.await(4, TimeUnit.SECONDS);
                        return false;
                    }
                    return res;
                }
        );
        Thread writer = new Thread(() -> UpdateConfig.setChannelCommit(pausedWriter, UpdateConfig.CHANNEL_BETA));
        writer.start();
        assertTrue(writePaused.await(4, TimeUnit.SECONDS));

        JsonObject parsedDuringWrite = JsonParser.parseString(
                SettingsBackupService.exportSettingsJson(liveBackend, false, 0, false)).getAsJsonObject();
        assertEquals("Export during in-flight write must use confirmed OFF(0), not speculative BETA(2)",
                UpdateConfig.CHANNEL_OFF,
                parsedDuringWrite.getAsJsonObject(ConfigStores.STORE_MAIN)
                        .get(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL).getAsInt());
        releaseWrite.countDown();
        writer.join(4000L);
        assertFalse(writer.isAlive());

        // Case D: Confirmed valid channels 0, 1, 2 export faithfully.
        for (int validCh : new int[]{UpdateConfig.CHANNEL_OFF, UpdateConfig.CHANNEL_RELEASE, UpdateConfig.CHANNEL_BETA}) {
            setUp();
            mainStore.putInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, validCh);
            JsonObject exported = JsonParser.parseString(
                    SettingsBackupService.exportSettingsJson(liveBackend, false, 0, false)).getAsJsonObject();
            assertEquals(validCh,
                    exported.getAsJsonObject(ConfigStores.STORE_MAIN)
                            .get(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL).getAsInt());
        }
    }

    @Test
    public void overlappingChannelAndHandledReadsAcrossFailingWritesNeverObserveSpeculativeValues()
            throws Exception {
        // 1. AutoUpdateChannel read starting before write and finishing after rollback
        mainStore.putInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, UpdateConfig.CHANNEL_OFF);
        CountDownLatch chEntered = new CountDownLatch(1);
        CountDownLatch chVisible = new CountDownLatch(1);
        CountDownLatch chSampled = new CountDownLatch(1);
        CountDownLatch chFinished = new CountDownLatch(1);
        ConfigStore chReader = (ConfigStore) Proxy.newProxyInstance(
                ConfigStore.class.getClassLoader(),
                new Class<?>[]{ConfigStore.class},
                (proxy, method, args) -> {
                    if (!"getInt".equals(method.getName())) {
                        return method.invoke(mainStore, args);
                    }
                    chEntered.countDown();
                    assertTrue(chVisible.await(4, TimeUnit.SECONDS));
                    Object sampled = method.invoke(mainStore, args);
                    chSampled.countDown();
                    assertTrue(chFinished.await(4, TimeUnit.SECONDS));
                    return sampled;
                }
        );
        ConfigStore chWriter = (ConfigStore) Proxy.newProxyInstance(
                ConfigStore.class.getClassLoader(),
                new Class<?>[]{ConfigStore.class},
                (proxy, method, args) -> {
                    Object res = method.invoke(mainStore, args);
                    if ("editCommit".equals(method.getName())) {
                        chVisible.countDown();
                        assertTrue(chSampled.await(4, TimeUnit.SECONDS));
                        return false;
                    }
                    return res;
                }
        );
        FutureTask<Integer> pendingChannelRead = new FutureTask<>(() -> UpdateConfig.getChannel(chReader));
        new Thread(pendingChannelRead).start();
        assertTrue(chEntered.await(4, TimeUnit.SECONDS));
        assertFalse(UpdateConfig.setChannelCommit(chWriter, UpdateConfig.CHANNEL_BETA));
        chFinished.countDown();
        assertEquals("Seqlock must retry overlapping read instead of returning speculative BETA",
                Integer.valueOf(UpdateConfig.CHANNEL_OFF), pendingChannelRead.get(4, TimeUnit.SECONDS));
        assertEquals(UpdateConfig.CHANNEL_OFF, UpdateConfig.getChannel());

        // 2. update_channel_prompt_handled read starting before write and finishing after rollback
        setUp();
        CountDownLatch hEntered = new CountDownLatch(1);
        CountDownLatch hVisible = new CountDownLatch(1);
        CountDownLatch hSampled = new CountDownLatch(1);
        CountDownLatch hFinished = new CountDownLatch(1);
        ConfigStore hReader = (ConfigStore) Proxy.newProxyInstance(
                ConfigStore.class.getClassLoader(),
                new Class<?>[]{ConfigStore.class},
                (proxy, method, args) -> {
                    if (!"getBoolean".equals(method.getName())) {
                        return method.invoke(updaterStore, args);
                    }
                    hEntered.countDown();
                    assertTrue(hVisible.await(4, TimeUnit.SECONDS));
                    Object sampled = method.invoke(updaterStore, args);
                    hSampled.countDown();
                    assertTrue(hFinished.await(4, TimeUnit.SECONDS));
                    return sampled;
                }
        );
        ConfigStore hWriter = (ConfigStore) Proxy.newProxyInstance(
                ConfigStore.class.getClassLoader(),
                new Class<?>[]{ConfigStore.class},
                (proxy, method, args) -> {
                    Object res = method.invoke(updaterStore, args);
                    if ("editCommit".equals(method.getName())) {
                        hVisible.countDown();
                        assertTrue(hSampled.await(4, TimeUnit.SECONDS));
                        return false;
                    }
                    return res;
                }
        );
        FutureTask<Boolean> pendingHandledRead = new FutureTask<>(() -> UpdateConfig.isPromptHandled(hReader));
        new Thread(pendingHandledRead).start();
        assertTrue(hEntered.await(4, TimeUnit.SECONDS));
        assertFalse(UpdateConfig.markPromptHandledCommit(hWriter));
        hFinished.countDown();
        assertEquals("Seqlock must retry overlapping handled read instead of returning speculative true",
                Boolean.FALSE, pendingHandledRead.get(4, TimeUnit.SECONDS));
        assertFalse(UpdateConfig.isPromptHandled());
    }

    @Test
    public void upgradeResumePathEvaluatesValidChannelWithNullContextAsynchronouslyWithoutBlockingCallerThread()
            throws Exception {
        mainStore.putInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, UpdateConfig.CHANNEL_RELEASE);
        Thread callerThread = Thread.currentThread();
        AtomicBoolean committedOnCallerThread = new AtomicBoolean(false);
        CountDownLatch committed = new CountDownLatch(1);
        ConfigStore spyUpdater = (ConfigStore) Proxy.newProxyInstance(
                ConfigStore.class.getClassLoader(),
                new Class<?>[]{ConfigStore.class},
                (proxy, method, args) -> {
                    if ("editCommit".equals(method.getName())) {
                        if (Thread.currentThread() == callerThread) {
                            committedOnCallerThread.set(true);
                        }
                        Object res = method.invoke(updaterStore, args);
                        committed.countDown();
                        return res;
                    }
                    return method.invoke(updaterStore, args);
                }
        );

        assertFalse(UpdateChannelPromptPolicy.shouldPauseStartupAutoCheck(mainStore, spyUpdater));
        UpdateChannelPromptPolicy.LaunchDecision decision =
                UpdateChannelCoordinator.evaluateOnLaunchForUi(
                        mainStore,
                        spyUpdater,
                        null,
                        task -> {
                            Thread bg = new Thread(task, "TestAsyncBackfill");
                            bg.start();
                        }
                );
        assertEquals(UpdateChannelPromptPolicy.LaunchDecision.ADOPT_EXISTING, decision);
        assertTrue(committed.await(4, TimeUnit.SECONDS));
        assertFalse("LaunchActivity.onResume backfill must never run editCommit synchronously on UI thread",
                committedOnCallerThread.get());
        assertTrue(UpdateConfig.isPromptHandled(updaterStore));
    }

    private static ConfigStore createMemoryBeforeDiskFailureProxy(ConfigStore real, boolean failRollback) {
        return (ConfigStore) Proxy.newProxyInstance(
                ConfigStore.class.getClassLoader(),
                new Class<?>[]{ConfigStore.class},
                (proxy, method, args) -> {
                    if (failRollback && ("remove".equals(method.getName()) || "putInt".equals(method.getName()))) {
                        throw new RuntimeException("Simulated rollback failure");
                    }
                    Object result = method.invoke(real, args);
                    if ("editCommit".equals(method.getName())) {
                        return false;
                    }
                    return result;
                }
        );
    }

    private static final class RecordingRuntime implements UpdateChannelCoordinator.UpdaterRuntime {
        final AtomicInteger onChannelChangedCalls = new AtomicInteger();
        final AtomicInteger cleanAppUpdateCalls = new AtomicInteger();

        @Override
        public void onChannelChanged() {
            onChannelChangedCalls.incrementAndGet();
        }

        @Override
        public void cleanAppUpdate() {
            cleanAppUpdateCalls.incrementAndGet();
        }

        void reset() {
            onChannelChangedCalls.set(0);
            cleanAppUpdateCalls.set(0);
        }
    }

    private static final class RawObjectStore implements ConfigStore {
        private final String name;
        private final Map<String, Object> data;

        RawObjectStore(String name, Map<String, Object> initial) {
            this.name = name;
            this.data = new LinkedHashMap<>(initial);
        }

        @Override public String getName() { return name; }
        @Override public boolean contains(String key) { return data.containsKey(key); }
        @Override public boolean getBoolean(String key, boolean defaultValue) {
            Object v = data.get(key);
            return v instanceof Boolean ? (Boolean) v : defaultValue;
        }
        @Override public void putBoolean(String key, boolean value) { data.put(key, value); }
        @Override public int getInt(String key, int defaultValue) {
            Object v = data.get(key);
            return v instanceof Integer ? (Integer) v : defaultValue;
        }
        @Override public void putInt(String key, int value) { data.put(key, value); }
        @Override public long getLong(String key, long defaultValue) {
            Object v = data.get(key);
            return v instanceof Long ? (Long) v : defaultValue;
        }
        @Override public void putLong(String key, long value) { data.put(key, value); }
        @Override public float getFloat(String key, float defaultValue) {
            Object v = data.get(key);
            return v instanceof Float ? (Float) v : defaultValue;
        }
        @Override public void putFloat(String key, float value) { data.put(key, value); }
        @Override public String getString(String key, String defaultValue) {
            Object v = data.get(key);
            return v instanceof String ? (String) v : defaultValue;
        }
        @Override public void putString(String key, String value) {
            if (value == null) data.remove(key); else data.put(key, value);
        }
        @Override public void remove(String key) { data.remove(key); }
        @Override public void removeAll(Collection<String> keys) { keys.forEach(data::remove); }
        @Override public Map<String, ?> getAll() { return Collections.unmodifiableMap(new LinkedHashMap<>(data)); }
    }

    private static final class FailingCommitStore implements ConfigStore {
        private final ConfigStores.InMemoryConfigStore delegate;

        FailingCommitStore(String name) {
            this.delegate = new ConfigStores.InMemoryConfigStore(name);
        }

        @Override public String getName() { return delegate.getName(); }
        @Override public boolean contains(String key) { return delegate.contains(key); }
        @Override public boolean getBoolean(String key, boolean defaultValue) { return delegate.getBoolean(key, defaultValue); }
        @Override public void putBoolean(String key, boolean value) { delegate.putBoolean(key, value); }
        @Override public int getInt(String key, int defaultValue) { return delegate.getInt(key, defaultValue); }
        @Override public void putInt(String key, int value) { delegate.putInt(key, value); }
        @Override public long getLong(String key, long defaultValue) { return delegate.getLong(key, defaultValue); }
        @Override public void putLong(String key, long value) { delegate.putLong(key, value); }
        @Override public float getFloat(String key, float defaultValue) { return delegate.getFloat(key, defaultValue); }
        @Override public void putFloat(String key, float value) { delegate.putFloat(key, value); }
        @Override public String getString(String key, String defaultValue) { return delegate.getString(key, defaultValue); }
        @Override public void putString(String key, String value) { delegate.putString(key, value); }
        @Override public void remove(String key) { delegate.remove(key); }
        @Override public void removeAll(Collection<String> keys) { delegate.removeAll(keys); }
        @Override public Map<String, ?> getAll() { return delegate.getAll(); }
        @Override public boolean editCommit(Consumer<BatchEditor> edits) { return false; }
    }
}
