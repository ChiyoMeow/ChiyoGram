package io.github.chiyomeow.chiyogram.settings.backup;

import android.annotation.SuppressLint;
import android.app.Activity;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.ApplicationLoader;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.BooleanSupplier;

import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.features.history.MessageHistoryController;
import io.github.chiyomeow.chiyogram.updater.UpdateChannelPromptPolicy;

/**
 * Resets user-resettable ChiyoGram preference stores ({@code nekocloud}, {@code nekox_config},
 * {@code nkmrcfg}) synchronously while preserving device maintenance state
 * ({@link ConfigStores#STORE_MAINTENANCE}), passcode credentials ({@code nekopasscode}),
 * and message history databases ({@code ayu-data}).
 */
public final class SettingsResetController {

    public static final String STORE_LEGACY_CLOUD = "nekocloud";

    public static final List<String> RESETTABLE_STORES = Collections.unmodifiableList(Arrays.asList(
            STORE_LEGACY_CLOUD,
            ConfigStores.STORE_LEGACY_API,
            ConfigStores.STORE_MAIN
    ));

    @FunctionalInterface
    public interface StoreClearer {
        boolean clearStoreSync(@NonNull String storeName);
    }

    public static final class ResetResult {
        public final List<String> clearedStores;
        public final List<String> failedStores;

        public ResetResult(@NonNull List<String> clearedStores, @NonNull List<String> failedStores) {
            this.clearedStores = Collections.unmodifiableList(new ArrayList<>(clearedStores));
            this.failedStores = Collections.unmodifiableList(new ArrayList<>(failedStores));
        }

        public boolean isFullSuccess() {
            return failedStores.isEmpty();
        }
    }

    private static final StoreClearer ANDROID_CLEARER = new StoreClearer() {
        @SuppressLint("ApplySharedPref")
        @Override
        public boolean clearStoreSync(@NonNull String storeName) {
            return ApplicationLoader.applicationContext
                    .getSharedPreferences(storeName, Activity.MODE_PRIVATE)
                    .edit()
                    .clear()
                    .commit();
        }
    };

    private SettingsResetController() {
    }

    @FunctionalInterface
    public interface PostResetHooks {
        void onMainStoreCleared();
    }

    @NonNull
    public static ResetResult resetAll() {
        UpdateChannelPromptPolicy.ChannelInspection mainChannelBefore =
                UpdateChannelPromptPolicy.inspectChannel(ConfigStores.main());
        return resetAll(
                ANDROID_CLEARER,
                () -> SettingsBackupService.invalidateCachesAfterSettingsReset(mainChannelBefore),
                MessageHistoryController::migrateLegacyPendingQuarantinesSync
        );
    }

    @NonNull
    public static ResetResult resetAll(@NonNull StoreClearer clearer) {
        return resetAll(clearer, null, MessageHistoryController::migrateLegacyPendingQuarantinesSync);
    }

    @NonNull
    public static ResetResult resetAll(@NonNull StoreClearer clearer, @Nullable PostResetHooks hooks) {
        return resetAll(clearer, hooks, MessageHistoryController::migrateLegacyPendingQuarantinesSync);
    }

    @NonNull
    public static ResetResult resetAll(
            @NonNull StoreClearer clearer,
            @Nullable PostResetHooks hooks,
            @NonNull BooleanSupplier preMainClearMigrator
    ) {
        Objects.requireNonNull(clearer, "clearer");
        Objects.requireNonNull(preMainClearMigrator, "preMainClearMigrator");
        List<String> cleared = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        for (String store : RESETTABLE_STORES) {
            boolean ok;
            try {
                if (ConfigStores.STORE_MAIN.equals(store)) {
                    // Migrate any legacy Phase 6B.1 quarantine records into chiyogram_maintenance
                    // under the same attachment cleanup write lock BEFORE clearing nkmrcfg.
                    // If migration fails or legacy data is corrupt, keep nkmrcfg intact!
                    ok = MessageHistoryController.runWithAttachmentWriteLock(() ->
                            preMainClearMigrator.getAsBoolean() && clearer.clearStoreSync(store));
                } else {
                    ok = clearer.clearStoreSync(store);
                }
            } catch (RuntimeException e) {
                ok = false;
            }
            if (ok) {
                cleared.add(store);
            } else {
                failed.add(store);
            }
        }
        if (hooks != null && cleared.contains(ConfigStores.STORE_MAIN)) {
            hooks.onMainStoreCleared();
        }
        return new ResetResult(cleared, failed);
    }
}
