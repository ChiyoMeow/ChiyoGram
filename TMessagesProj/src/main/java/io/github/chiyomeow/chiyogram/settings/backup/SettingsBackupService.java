package io.github.chiyomeow.chiyogram.settings.backup;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.JsonObject;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.PushListenerController;
import org.telegram.messenger.UserConfig;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.features.bookmarks.BookmarkRepository;
import io.github.chiyomeow.chiyogram.features.filters.FilterEngine;
import io.github.chiyomeow.chiyogram.features.general.PushServiceCoordinator;
import io.github.chiyomeow.chiyogram.features.llm.LlmConfig;
import io.github.chiyomeow.chiyogram.features.media.transcribe.TranscribeClient;
import io.github.chiyomeow.chiyogram.features.media.transcribe.TranscribeConfig;
import io.github.chiyomeow.chiyogram.features.messages.LocalNameRepository;
import io.github.chiyomeow.chiyogram.features.privacy.exclusions.SaveDeletedPreferences;
import io.github.chiyomeow.chiyogram.features.privacy.ghostmode.GhostModePreferences;
import io.github.chiyomeow.chiyogram.updater.UpdateChannelCoordinator;
import io.github.chiyomeow.chiyogram.updater.UpdateChannelPromptPolicy;
import io.github.chiyomeow.chiyogram.updater.UpdateConfig;

/**
 * Pure-Java-testable backup export and import execution service replacing legacy
 * {@code tw.nekomimi.nekogram.helpers.SettingsBackupHelper}.
 *
 * <p>Key guarantees:
 * <ul>
 *   <li>Sensitive API keys require explicit opt-in ({@link #DEFAULT_INCLUDE_API_KEYS} = false).</li>
 *   <li>Derives restorable types strictly from {@link BackupConfigRegistry} (no legacy
 *       {@code NekoConfig.getConfigTypes()} / {@code NaConfig.getConfigTypes()} dependency).</li>
 *   <li>Verifies every {@code SharedPreferences.Editor.commit()} return value and reports exact
 *       committed vs. failed stores instead of silently swallowing partial write failures.</li>
 * </ul>
 */
public final class SettingsBackupService {

    /**
     * Sensitive API keys and tokens require explicit user consent ({@code EXPLICIT_OPT_IN})
     * and are excluded from backup exports by default.
     */
    public static final boolean DEFAULT_INCLUDE_API_KEYS = false;

    public static final class ExportExecutionResult {
        public final String json;
        public final int skippedUnownedV1Bookmarks;

        public ExportExecutionResult(@NonNull String json, int skippedUnownedV1Bookmarks) {
            this.json = Objects.requireNonNull(json, "json");
            this.skippedUnownedV1Bookmarks = Math.max(0, skippedUnownedV1Bookmarks);
        }
    }

    public interface PreferencesBackend {
        @NonNull
        Map<String, ?> readAll(@NonNull String storeName);

        boolean writeStore(
                @NonNull String storeName,
                @Nullable Set<String> keysToRemove,
                @NonNull Map<String, Object> valuesToWrite
        );
    }

    public interface PostImportHooks {
        void onStoresCommitted();

        default void onStoresCommitted(
                @Nullable UpdateChannelPromptPolicy.ChannelInspection mainChannelBefore,
                boolean mainStoreCommitted,
                boolean isFullReset
        ) {
            onStoresCommitted();
        }

        default void onStoresCommitted(
                @Nullable UpdateChannelPromptPolicy.ChannelInspection mainChannelBefore,
                boolean mainStoreCommitted,
                boolean mainChannelKeyWritten,
                boolean isFullReset
        ) {
            onStoresCommitted(mainChannelBefore, mainStoreCommitted, isFullReset);
        }
    }

    public static final class ImportExecutionResult {
        public final SettingsBackupCodec.ImportPlan plan;
        public final List<String> committedStores;
        public final List<String> failedStores;

        public ImportExecutionResult(
                @NonNull SettingsBackupCodec.ImportPlan plan,
                @NonNull List<String> committedStores,
                @NonNull List<String> failedStores
        ) {
            this.plan = Objects.requireNonNull(plan, "plan");
            this.committedStores = Collections.unmodifiableList(new ArrayList<>(committedStores));
            this.failedStores = Collections.unmodifiableList(new ArrayList<>(failedStores));
        }

        public boolean isFullSuccess() {
            return failedStores.isEmpty();
        }

        public boolean hasAnyCommittedChanges() {
            return !committedStores.isEmpty();
        }
    }

    private static final PreferencesBackend ANDROID_BACKEND = new PreferencesBackend() {
        @NonNull
        @Override
        public Map<String, ?> readAll(@NonNull String storeName) {
            Map<String, ?> all = ApplicationLoader.applicationContext
                    .getSharedPreferences(storeName, Activity.MODE_PRIVATE)
                    .getAll();
            return all != null ? all : Collections.emptyMap();
        }

        @SuppressLint("ApplySharedPref")
        @Override
        public boolean writeStore(
                @NonNull String storeName,
                @Nullable Set<String> keysToRemove,
                @NonNull Map<String, Object> valuesToWrite
        ) {
            SharedPreferences preferences = ApplicationLoader.applicationContext
                    .getSharedPreferences(storeName, Activity.MODE_PRIVATE);
            SharedPreferences.Editor editor = preferences.edit();
            if (keysToRemove != null) {
                for (String removeKey : keysToRemove) {
                    editor.remove(removeKey);
                }
            }
            for (Map.Entry<String, Object> entry : valuesToWrite.entrySet()) {
                String key = entry.getKey();
                Object value = entry.getValue();
                if (value instanceof Boolean) {
                    editor.putBoolean(key, (Boolean) value);
                } else if (value instanceof Long) {
                    editor.putLong(key, (Long) value);
                } else if (value instanceof Float) {
                    editor.putFloat(key, (Float) value);
                } else if (value instanceof Integer) {
                    editor.putInt(key, (Integer) value);
                } else if (value instanceof String) {
                    editor.putString(key, (String) value);
                }
            }
            return editor.commit();
        }
    };

    private static final PostImportHooks PRODUCTION_POST_IMPORT_HOOKS = new PostImportHooks() {
        @Override
        public void onStoresCommitted() {
            onStoresCommitted(null, true, false);
        }

        @Override
        public void onStoresCommitted(
                @Nullable UpdateChannelPromptPolicy.ChannelInspection mainChannelBefore,
                boolean mainStoreCommitted,
                boolean isFullReset
        ) {
            onStoresCommitted(mainChannelBefore, mainStoreCommitted, isFullReset, isFullReset);
        }

        @Override
        public void onStoresCommitted(
                @Nullable UpdateChannelPromptPolicy.ChannelInspection mainChannelBefore,
                boolean mainStoreCommitted,
                boolean mainChannelKeyWritten,
                boolean isFullReset
        ) {
            LlmConfig.bumpConfigEpoch();
            TranscribeConfig.bumpConfigEpoch();
            TranscribeClient.cancelAll();
            FilterEngine.rebuildCache();
            GhostModePreferences.invalidateCache();
            SaveDeletedPreferences.invalidateCache();
            BookmarkRepository.invalidateCache();
            LocalNameRepository.invalidateCaches();
            PushListenerController.reconcilePushRegistration();
            if (isFullReset) {
                UpdateChannelCoordinator.reconcileAfterSettingsReset(mainChannelBefore);
            } else {
                UpdateChannelCoordinator.reconcileAfterBackupImport(
                        mainChannelBefore, mainStoreCommitted, mainChannelKeyWritten);
            }
        }
    };

    private SettingsBackupService() {
    }

    public static void invalidateCachesAfterStoreMutation() {
        PRODUCTION_POST_IMPORT_HOOKS.onStoresCommitted();
    }

    public static void invalidateCachesAfterSettingsReset(
            @Nullable UpdateChannelPromptPolicy.ChannelInspection mainChannelBefore
    ) {
        PRODUCTION_POST_IMPORT_HOOKS.onStoresCommitted(mainChannelBefore, true, true);
    }

    public static String exportSettingsJson(boolean isCloud, int indentSpaces) {
        return exportSettings(isCloud, indentSpaces, DEFAULT_INCLUDE_API_KEYS).json;
    }

    public static String exportSettingsJson(boolean isCloud, int indentSpaces, boolean includeApiKeys) {
        return exportSettings(isCloud, indentSpaces, includeApiKeys).json;
    }

    @NonNull
    public static ExportExecutionResult exportSettings(boolean isCloud, int indentSpaces, boolean includeApiKeys) {
        BackupConfigRegistry.registerAll();
        int skippedUnownedV1 = BookmarkRepository.prepareLocalBookmarksForBackupExport(
                slot -> {
                    try {
                        UserConfig uc = UserConfig.getInstance(slot);
                        return (uc != null && uc.isClientActivated()) ? uc.getClientUserId() : 0L;
                    } catch (Throwable ignore) {
                        return 0L;
                    }
                },
                UserConfig.MAX_ACCOUNT_COUNT
        );
        String json = exportSettingsJson(ANDROID_BACKEND, isCloud, indentSpaces, includeApiKeys);
        return new ExportExecutionResult(json, skippedUnownedV1);
    }

    public static String exportSettingsJson(
            @NonNull PreferencesBackend backend,
            boolean isCloud,
            int indentSpaces,
            boolean includeApiKeys
    ) {
        Objects.requireNonNull(backend, "backend");
        BackupConfigRegistry.registerAll();
        return SettingsBackupCodec.exportSettingsToJson(
                storeName -> readStoreForExport(backend, storeName),
                BackupConfigRegistry.getDeviceSpecificPushKeys(),
                isCloud,
                indentSpaces,
                includeApiKeys
        );
    }

    @NonNull
    private static Map<String, ?> readStoreForExport(
            @NonNull PreferencesBackend backend,
            @NonNull String storeName
    ) {
        if (ConfigStores.STORE_MAIN.equals(storeName)) {
            return UpdateConfig.sanitizeMainStoreSnapshotForExport(
                    storeName,
                    () -> backend.readAll(storeName)
            );
        }
        return backend.readAll(storeName);
    }

    @NonNull
    public static ImportExecutionResult importSettings(@NonNull JsonObject configJson) {
        return importSettings(configJson, ANDROID_BACKEND, PRODUCTION_POST_IMPORT_HOOKS);
    }

    @NonNull
    public static ImportExecutionResult importSettings(
            @NonNull JsonObject configJson,
            @NonNull PreferencesBackend backend,
            @Nullable PostImportHooks hooks
    ) {
        Objects.requireNonNull(configJson, "configJson");
        Objects.requireNonNull(backend, "backend");

        UpdateChannelPromptPolicy.ChannelInspection mainChannelBefore =
                UpdateConfig.readConfirmedChannelSnapshotForStoreName(
                        ConfigStores.STORE_MAIN,
                        () -> backend.readAll(ConfigStores.STORE_MAIN)
                );

        Map<String, Integer> configTypes = BackupConfigRegistry.getRestorableMainConfigTypes();
        SettingsBackupCodec.ImportPlan plan = SettingsBackupCodec.planImport(
                configJson,
                configTypes,
                BackupConfigRegistry.getDeviceSpecificPushKeys(),
                PushServiceCoordinator.KEY_PUSH_SERVICE_TYPE,
                backend::readAll
        );

        java.util.LinkedHashSet<String> allStores = new java.util.LinkedHashSet<>();
        allStores.addAll(plan.decodedByStore.keySet());
        allStores.addAll(plan.keysToRemoveByStore.keySet());

        List<String> committed = new ArrayList<>();
        List<String> failed = new ArrayList<>();
        boolean mainChannelKeyTouched = false;
        for (String storeName : allStores) {
            Map<String, Object> values = plan.decodedByStore.get(storeName);
            Map<String, Object> safeValues = values != null ? values : Collections.emptyMap();
            Set<String> storeRemovals = plan.keysToRemoveByStore.get(storeName);
            boolean touchesUpdateChannel = ConfigStores.STORE_MAIN.equals(storeName) && (
                    safeValues.containsKey(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL)
                            || (storeRemovals != null && storeRemovals.contains(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL))
            );
            boolean ok;
            if (touchesUpdateChannel) {
                mainChannelKeyTouched = true;
                UpdateConfig.GuardedChannelWriteResult writeResult =
                        UpdateConfig.executeGuardedMainStoreChannelWrite(
                                storeName,
                                () -> backend.readAll(storeName),
                                () -> backend.writeStore(storeName, storeRemovals, safeValues),
                                before -> rollbackUpdateChannelInBackend(backend, storeName, before)
                        );
                ok = writeResult.committed;
                mainChannelBefore = writeResult.confirmedBefore;
            } else {
                try {
                    ok = backend.writeStore(storeName, storeRemovals, safeValues);
                } catch (RuntimeException e) {
                    ok = false;
                }
            }
            if (ok) {
                committed.add(storeName);
            } else {
                failed.add(storeName);
            }
        }

        if (!committed.isEmpty() && hooks != null) {
            boolean mainCommitted = committed.contains(ConfigStores.STORE_MAIN);
            boolean mainChannelKeyWritten = mainCommitted && mainChannelKeyTouched;
            hooks.onStoresCommitted(
                    mainChannelBefore,
                    mainCommitted,
                    mainChannelKeyWritten,
                    false
            );
        }
        return new ImportExecutionResult(plan, committed, failed);
    }

    private static void rollbackUpdateChannelInBackend(
            @NonNull PreferencesBackend backend,
            @NonNull String storeName,
            @NonNull UpdateChannelPromptPolicy.ChannelInspection confirmedBefore
    ) {
        if (confirmedBefore.presence == UpdateChannelPromptPolicy.ChannelPresence.ABSENT) {
            backend.writeStore(
                    storeName,
                    Collections.singleton(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL),
                    Collections.emptyMap()
            );
        } else if (confirmedBefore.presence == UpdateChannelPromptPolicy.ChannelPresence.VALID) {
            backend.writeStore(
                    storeName,
                    null,
                    Collections.singletonMap(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, confirmedBefore.validChannel)
            );
        }
    }
}
