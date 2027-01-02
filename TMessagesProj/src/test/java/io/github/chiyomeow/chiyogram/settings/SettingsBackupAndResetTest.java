package io.github.chiyomeow.chiyogram.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.JsonObject;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.features.privacy.passcode.PasscodeConfig;
import io.github.chiyomeow.chiyogram.settings.backup.BackupConfigRegistry;
import io.github.chiyomeow.chiyogram.settings.backup.SettingsBackupCodec;
import io.github.chiyomeow.chiyogram.settings.backup.SettingsBackupService;
import io.github.chiyomeow.chiyogram.settings.backup.SettingsResetController;
import io.github.chiyomeow.chiyogram.updater.UpdateChannelCoordinator;
import io.github.chiyomeow.chiyogram.updater.UpdateChannelPromptPolicy;
import io.github.chiyomeow.chiyogram.updater.UpdateConfig;

/**
 * Step 6C.1 unit tests verifying {@link BackupConfigRegistry}, {@link SettingsBackupService}
 * per-store commit failure reporting & cache invalidation, and {@link SettingsResetController}
 * maintenance/passcode preservation & commit verification.
 */
public class SettingsBackupAndResetTest {

    @Before
    public void setUp() {
        ConfigRegistry.clearForTesting();
        ConfigStores.setFactoryForTesting(ConfigStores.InMemoryConfigStore::new);
    }

    @After
    public void tearDown() {
        ConfigStores.resetForTesting();
        ConfigRegistry.clearForTesting();
    }

    @Test
    public void backupConfigRegistryIsIdempotentAndProducesCompleteRestorableTypeMap() {
        BackupConfigRegistry.registerAll();
        Map<String, Integer> first = BackupConfigRegistry.getRestorableMainConfigTypes();
        // Repeat calls must be idempotent without duplicate registration failures.
        BackupConfigRegistry.registerAll();
        Map<String, Integer> second = BackupConfigRegistry.getRestorableMainConfigTypes();

        assertEquals(first, second);
        assertTrue("Expected > 300 restorable static main keys", first.size() > 300);
        assertEquals(Integer.valueOf(SettingsBackupCodec.TYPE_INT), first.get("CombineMessage"));
        assertEquals(Integer.valueOf(SettingsBackupCodec.TYPE_BOOL), first.get("DisableInAppBrowserGestures"));
        assertEquals(Integer.valueOf(SettingsBackupCodec.TYPE_BOOL), first.get("ignoreContentRestrictions"));
        assertEquals(Integer.valueOf(SettingsBackupCodec.TYPE_BOOL), first.get("minimizedStickerCreator"));
        assertFalse("DEVICE_ONLY cache_path must NOT appear in restorable type map",
                first.containsKey("cache_path"));
        assertFalse("DEVICE_ONLY PendingAttachmentQuarantines must NOT appear in restorable type map",
                first.containsKey("PendingAttachmentQuarantines"));
    }

    @Test
    public void importServiceReportsPartialCommitFailuresAndInvokesHooksOnlyWhenStoresCommitted() {
        JsonObject root = new JsonObject();
        JsonObject neko = new JsonObject();
        neko.addProperty("CombineMessage", 1);
        root.add(ConfigStores.STORE_MAIN, neko);
        JsonObject tgMain = new JsonObject();
        tgMain.addProperty("font_size", 16);
        root.add(ConfigStores.STORE_TG_MAIN, tgMain);

        // Case 1: One store fails commit -> reports partial failure cleanly, still runs hooks for committed store.
        Map<String, Map<String, Object>> written = new LinkedHashMap<>();
        AtomicInteger hookCalls = new AtomicInteger(0);
        SettingsBackupService.ImportExecutionResult partial = SettingsBackupService.importSettings(
                root,
                new SettingsBackupService.PreferencesBackend() {
                    @NonNull
                    @Override
                    public Map<String, ?> readAll(@NonNull String storeName) {
                        return Collections.emptyMap();
                    }

                    @Override
                    public boolean writeStore(
                            @NonNull String storeName,
                            @Nullable Set<String> keysToRemove,
                            @NonNull Map<String, Object> valuesToWrite
                    ) {
                        if (ConfigStores.STORE_TG_MAIN.equals(storeName)) {
                            return false;
                        }
                        written.put(storeName, new LinkedHashMap<>(valuesToWrite));
                        return true;
                    }
                },
                hookCalls::incrementAndGet
        );
        assertFalse(partial.isFullSuccess());
        assertTrue(partial.hasAnyCommittedChanges());
        assertEquals(List.of(ConfigStores.STORE_MAIN), partial.committedStores);
        assertEquals(List.of(ConfigStores.STORE_TG_MAIN), partial.failedStores);
        assertEquals(1, hookCalls.get());
        assertEquals(1, written.get(ConfigStores.STORE_MAIN).get("CombineMessage"));

        // Case 2: All store commits fail -> hooks are NOT invoked!
        AtomicInteger failedHooks = new AtomicInteger(0);
        SettingsBackupService.ImportExecutionResult allFailed = SettingsBackupService.importSettings(
                root,
                new SettingsBackupService.PreferencesBackend() {
                    @NonNull
                    @Override
                    public Map<String, ?> readAll(@NonNull String storeName) {
                        return Collections.emptyMap();
                    }

                    @Override
                    public boolean writeStore(
                            @NonNull String storeName,
                            @Nullable Set<String> keysToRemove,
                            @NonNull Map<String, Object> valuesToWrite
                    ) {
                        return false;
                    }
                },
                failedHooks::incrementAndGet
        );
        assertFalse(allFailed.isFullSuccess());
        assertFalse(allFailed.hasAnyCommittedChanges());
        assertEquals(0, failedHooks.get());
    }

    @Test
    public void resetControllerPreservesMaintenanceAndPasscodeStoresAndReportsCommitFailures() {
        assertFalse("Reset must NEVER touch chiyogram_maintenance",
                SettingsResetController.RESETTABLE_STORES.contains(ConfigStores.STORE_MAINTENANCE));
        assertFalse("Reset must NEVER touch nekopasscode",
                SettingsResetController.RESETTABLE_STORES.contains(PasscodeConfig.STORE_PASSCODE));
        assertEquals(List.of("nekocloud", ConfigStores.STORE_LEGACY_API, ConfigStores.STORE_MAIN),
                SettingsResetController.RESETTABLE_STORES);

        SettingsResetController.ResetResult ok = SettingsResetController.resetAll(store -> true);
        assertTrue(ok.isFullSuccess());
        assertEquals(3, ok.clearedStores.size());

        AtomicInteger resetHooksWhenMainCleared = new AtomicInteger(0);
        SettingsResetController.ResetResult partialFailMainCleared = SettingsResetController.resetAll(
                store -> !ConfigStores.STORE_LEGACY_API.equals(store),
                resetHooksWhenMainCleared::incrementAndGet);
        assertFalse("Failed commit on nekox_config must NOT report reset success", partialFailMainCleared.isFullSuccess());
        assertEquals(1, resetHooksWhenMainCleared.get());

        AtomicInteger resetHooksWhenMainFailed = new AtomicInteger(0);
        SettingsResetController.ResetResult partialFail = SettingsResetController.resetAll(
                store -> !ConfigStores.STORE_MAIN.equals(store),
                resetHooksWhenMainFailed::incrementAndGet);
        assertFalse("Failed commit on nkmrcfg must NOT report reset success", partialFail.isFullSuccess());
        assertEquals(List.of(ConfigStores.STORE_MAIN), partialFail.failedStores);
        assertEquals(List.of("nekocloud", ConfigStores.STORE_LEGACY_API), partialFail.clearedStores);
        assertEquals(0, resetHooksWhenMainFailed.get());

        // Pre-reset migration failure MUST block clearing STORE_MAIN and report it in failedStores.
        AtomicInteger mainClearCalls = new AtomicInteger(0);
        AtomicInteger hooksWhenMigrationFails = new AtomicInteger(0);
        SettingsResetController.ResetResult migrationFailed = SettingsResetController.resetAll(
                store -> {
                    if (ConfigStores.STORE_MAIN.equals(store)) {
                        mainClearCalls.incrementAndGet();
                    }
                    return true;
                },
                hooksWhenMigrationFails::incrementAndGet,
                () -> false
        );
        assertFalse(migrationFailed.isFullSuccess());
        assertEquals(List.of(ConfigStores.STORE_MAIN), migrationFailed.failedStores);
        assertEquals("STORE_MAIN must NOT be cleared when pre-reset migration fails", 0, mainClearCalls.get());
        assertEquals(0, hooksWhenMigrationFails.get());
    }

    @Test
    public void importServicePassesBeforeChannelSnapshotAndMainCommitFlagToPostImportHooks() {
        UpdateConfig.register();
        Map<String, Map<String, Object>> backing = new LinkedHashMap<>();
        Map<String, Object> mainMap = new LinkedHashMap<>();
        mainMap.put(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, UpdateConfig.CHANNEL_BETA);
        backing.put(ConfigStores.STORE_MAIN, mainMap);
        backing.put(ConfigStores.STORE_TG_MAIN, new LinkedHashMap<>());

        // Case A: Theme-only import touching only STORE_TG_MAIN (real Telegram key fons_size) ->
        // mainStoreCommitted == false -> updater NO_OP
        JsonObject themeOnly = new JsonObject();
        JsonObject tgMain = new JsonObject();
        tgMain.addProperty("fons_size", 18);
        themeOnly.add(ConfigStores.STORE_TG_MAIN, tgMain);

        AtomicInteger runtimeReset = new AtomicInteger();
        AtomicInteger runtimeClean = new AtomicInteger();
        UpdateChannelCoordinator.UpdaterRuntime spyRuntime = new UpdateChannelCoordinator.UpdaterRuntime() {
            @Override public void onChannelChanged() { runtimeReset.incrementAndGet(); }
            @Override public void cleanAppUpdate() { runtimeClean.incrementAndGet(); }
        };
        SettingsBackupService.PreferencesBackend memBackend = new SettingsBackupService.PreferencesBackend() {
            @NonNull
            @Override
            public Map<String, ?> readAll(@NonNull String storeName) {
                return backing.getOrDefault(storeName, Collections.emptyMap());
            }

            @Override
            public boolean writeStore(
                    @NonNull String storeName,
                    @Nullable Set<String> keysToRemove,
                    @NonNull Map<String, Object> valuesToWrite
            ) {
                Map<String, Object> target = backing.computeIfAbsent(storeName, k -> new LinkedHashMap<>());
                if (keysToRemove != null) {
                    keysToRemove.forEach(target::remove);
                }
                target.putAll(valuesToWrite);
                if (ConfigStores.STORE_MAIN.equals(storeName)) {
                    Object ch = target.get(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL);
                    if (ch instanceof Integer v) {
                        ConfigStores.main().putInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, v);
                    }
                }
                return true;
            }
        };
        ConfigStores.main().putInt(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, UpdateConfig.CHANNEL_BETA);

        SettingsBackupService.PostImportHooks updaterHook = new SettingsBackupService.PostImportHooks() {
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
                        ConfigStores.main(),
                        ConfigStores.updater(),
                        spyRuntime
                );
            }
        };

        SettingsBackupService.ImportExecutionResult themeRes =
                SettingsBackupService.importSettings(themeOnly, memBackend, updaterHook);
        assertTrue(themeRes.isFullSuccess());
        assertEquals(18, backing.get(ConfigStores.STORE_TG_MAIN).get("fons_size"));
        assertEquals(0, runtimeReset.get());
        assertEquals(0, runtimeClean.get());

        // Case B: Unrelated nkmrcfg import preserving Beta -> Beta -> updater NO_OP
        JsonObject unrelatedMain = new JsonObject();
        JsonObject nekoObj = new JsonObject();
        nekoObj.addProperty("CombineMessage", 1);
        unrelatedMain.add(ConfigStores.STORE_MAIN, nekoObj);
        SettingsBackupService.ImportExecutionResult unrelatedRes =
                SettingsBackupService.importSettings(unrelatedMain, memBackend, updaterHook);
        assertTrue(unrelatedRes.isFullSuccess());
        assertEquals(1, backing.get(ConfigStores.STORE_MAIN).get("CombineMessage"));
        assertEquals(0, runtimeReset.get());
        assertEquals(0, runtimeClean.get());

        // Case C: Real channel change in backup (Beta -> Release) -> onChannelChanged called once
        JsonObject switchChannel = new JsonObject();
        JsonObject nekoSwitch = new JsonObject();
        nekoSwitch.addProperty(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, UpdateConfig.CHANNEL_RELEASE);
        switchChannel.add(ConfigStores.STORE_MAIN, nekoSwitch);
        SettingsBackupService.ImportExecutionResult switchRes =
                SettingsBackupService.importSettings(switchChannel, memBackend, updaterHook);
        assertTrue(switchRes.isFullSuccess());
        assertEquals(UpdateConfig.CHANNEL_RELEASE,
                backing.get(ConfigStores.STORE_MAIN).get(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL));
        assertEquals(1, runtimeReset.get());
        assertEquals(0, runtimeClean.get());
    }
}
