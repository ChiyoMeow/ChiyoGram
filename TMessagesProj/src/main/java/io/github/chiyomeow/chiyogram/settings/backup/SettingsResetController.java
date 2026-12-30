package io.github.chiyomeow.chiyogram.settings.backup;

import android.annotation.SuppressLint;
import android.app.Activity;

import androidx.annotation.NonNull;

import org.telegram.messenger.ApplicationLoader;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

import io.github.chiyomeow.chiyogram.core.config.ConfigStores;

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
        return resetAll(ANDROID_CLEARER, SettingsBackupService::invalidateCachesAfterStoreMutation);
    }

    @NonNull
    public static ResetResult resetAll(@NonNull StoreClearer clearer) {
        return resetAll(clearer, null);
    }

    @NonNull
    public static ResetResult resetAll(@NonNull StoreClearer clearer, @androidx.annotation.Nullable PostResetHooks hooks) {
        Objects.requireNonNull(clearer, "clearer");
        List<String> cleared = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        for (String store : RESETTABLE_STORES) {
            boolean ok;
            try {
                ok = clearer.clearStoreSync(store);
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
