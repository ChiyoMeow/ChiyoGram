package tw.nekomimi.nekogram.helpers;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.widget.LinearLayout;

import com.google.gson.JsonObject;

import org.json.JSONException;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.PushListenerController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.CheckBoxCell;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.LaunchActivity;

import java.io.File;
import java.util.Date;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.core.config.CustomApiConfig;
import io.github.chiyomeow.chiyogram.core.process.AppRestartActivity;
import io.github.chiyomeow.chiyogram.core.network.NetworkConfig;
import io.github.chiyomeow.chiyogram.features.appearance.AppearanceConfig;
import io.github.chiyomeow.chiyogram.features.appearance.emoji.EmojiConfig;
import io.github.chiyomeow.chiyogram.features.appearance.peer.LocalPeerAppearanceConfig;
import io.github.chiyomeow.chiyogram.features.bookmarks.BookmarkConfig;
import io.github.chiyomeow.chiyogram.features.bookmarks.BookmarkRepository;
import io.github.chiyomeow.chiyogram.features.experimental.ExperimentalConfig;
import io.github.chiyomeow.chiyogram.features.filters.FilterConfig;
import io.github.chiyomeow.chiyogram.features.filters.FilterEngine;
import io.github.chiyomeow.chiyogram.features.general.GeneralConfig;
import io.github.chiyomeow.chiyogram.features.gestures.GestureConfig;
import io.github.chiyomeow.chiyogram.features.llm.LlmConfig;
import io.github.chiyomeow.chiyogram.features.media.MediaConfig;
import io.github.chiyomeow.chiyogram.features.media.download.DownloadFilterPolicy;
import io.github.chiyomeow.chiyogram.features.media.transcribe.TranscribeClient;
import io.github.chiyomeow.chiyogram.features.media.transcribe.TranscribeConfig;
import io.github.chiyomeow.chiyogram.features.messages.ChatBehaviorConfig;
import io.github.chiyomeow.chiyogram.features.messages.ChatInteractionConfig;
import io.github.chiyomeow.chiyogram.features.messages.LocalNameConfig;
import io.github.chiyomeow.chiyogram.features.messages.LocalNameRepository;
import io.github.chiyomeow.chiyogram.features.messages.MessageBehaviorConfig;
import io.github.chiyomeow.chiyogram.features.messages.PinnedReactionsConfig;
import io.github.chiyomeow.chiyogram.features.messages.menus.ChatMenuConfig;
import io.github.chiyomeow.chiyogram.features.messages.menus.DeleteMenuDefaults;
import io.github.chiyomeow.chiyogram.features.messages.menus.TextStyleConfig;
import io.github.chiyomeow.chiyogram.features.privacy.exclusions.SaveDeletedConfig;
import io.github.chiyomeow.chiyogram.features.privacy.exclusions.SaveDeletedPreferences;
import io.github.chiyomeow.chiyogram.features.privacy.ghostmode.GhostConfig;
import io.github.chiyomeow.chiyogram.features.privacy.ghostmode.GhostModePreferences;
import io.github.chiyomeow.chiyogram.features.privacy.passcode.PasscodeConfig;
import io.github.chiyomeow.chiyogram.features.proxy.ProxyConfig;
import io.github.chiyomeow.chiyogram.features.stickers.StickerDisplayConfig;
import io.github.chiyomeow.chiyogram.features.translator.TranslatorConfig;
import io.github.chiyomeow.chiyogram.settings.backup.LegacyConfigPolicies;
import io.github.chiyomeow.chiyogram.settings.backup.SettingsBackupCodec;
import io.github.chiyomeow.chiyogram.updater.UpdateConfig;
import io.github.chiyomeow.chiyogram.utils.FileUtils;
import io.github.chiyomeow.chiyogram.utils.JsonUtils;
import io.github.chiyomeow.chiyogram.utils.ShareUtils;

import tw.nekomimi.nekogram.NekoConfig;
import io.github.chiyomeow.chiyogram.ui.dialogs.AlertHelper;
import xyz.nextalone.nagram.NaConfig;

public final class SettingsBackupHelper {

    /**
     * Sensitive API keys and tokens require explicit user consent ({@code EXPLICIT_OPT_IN})
     * and are therefore excluded from backup exports by default.
     */
    public static final boolean DEFAULT_INCLUDE_API_KEYS = false;
    private static volatile int lastExportSkippedUnownedV1Bookmarks;

    public static int getLastExportSkippedUnownedV1Bookmarks() {
        return lastExportSkippedUnownedV1Bookmarks;
    }

    public static String backupSettingsJson(boolean isCloud, int indentSpaces) throws JSONException {
        return backupSettingsJson(isCloud, indentSpaces, DEFAULT_INCLUDE_API_KEYS);
    }

    public static String backupSettingsJson(boolean isCloud, int indentSpaces, boolean includeApiKeys) throws JSONException {
        UpdateConfig.register();
        CustomApiConfig.registerAll();
        AppearanceConfig.registerAll();
        TranslatorConfig.registerAll();
        LlmConfig.registerAll();
        MediaConfig.registerAll();
        StickerDisplayConfig.registerAll();
        GestureConfig.registerAll();
        LocalPeerAppearanceConfig.registerAll();
        EmojiConfig.registerAll();
        NetworkConfig.registerAll();
        ProxyConfig.registerAll();
        FilterConfig.registerAll();
        GhostConfig.registerAll();
        PasscodeConfig.registerAll();
        SaveDeletedConfig.registerAll();
        BookmarkConfig.registerAll();
        TranscribeConfig.registerAll();
        DownloadFilterPolicy.registerAll();
        LocalNameConfig.registerAll();
        MessageBehaviorConfig.registerAll();
        ChatBehaviorConfig.registerAll();
        ChatInteractionConfig.registerAll();
        PinnedReactionsConfig.registerAll();
        ChatMenuConfig.registerAll();
        DeleteMenuDefaults.registerAll();
        TextStyleConfig.registerAll();
        GeneralConfig.registerAll();
        ExperimentalConfig.registerAll();
        LegacyConfigPolicies.registerAll();
        lastExportSkippedUnownedV1Bookmarks = BookmarkRepository.prepareLocalBookmarksForBackupExport(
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
        return SettingsBackupCodec.exportSettingsToJson(
                sp -> ApplicationLoader.applicationContext
                        .getSharedPreferences(sp, Activity.MODE_PRIVATE)
                        .getAll(),
                getDeviceSpecificPushKeys(),
                isCloud,
                indentSpaces,
                includeApiKeys
        );
    }

    public static void importSettings(Context context, File settingsFile) {
        AlertHelper.showConfirm(context,
                getString(R.string.ImportSettingsAlert),
                R.drawable.msg_photo_settings_solar,
                getString(R.string.Import),
                true,
                () -> importSettingsConfirmed(context, settingsFile));
    }

    public static void importSettingsConfirmed(Context context, File settingsFile) {
        try {
            JsonObject configJson = JsonUtils.toJsonObject(FileUtils.readUtf8String(settingsFile));
            SettingsBackupCodec.ImportPlan plan = importSettingsInternal(configJson);

            AlertDialog restart = new AlertDialog(context, 0);
            restart.setTitle(getString(R.string.NagramX));
            StringBuilder message = new StringBuilder(getString(R.string.RestartAppToTakeEffect));
            if (plan.customLlmKeyCleared) {
                message.append("\n\n").append(getString(R.string.LlmBackupClearedLocalKeyNotice));
            }
            if (plan.unpairedCustomLlmKeySkipped) {
                message.append("\n\n").append(getString(R.string.LlmBackupSkippedUnpairedKeyNotice));
            }
            if (plan.transcribeOpenAiKeyCleared) {
                message.append("\n\n").append(getString(R.string.TranscribeOpenAiBackupClearedLocalKeyNotice));
            }
            if (plan.unpairedTranscribeOpenAiKeySkipped) {
                message.append("\n\n").append(getString(R.string.TranscribeOpenAiBackupSkippedUnpairedKeyNotice));
            }
            if (plan.ambiguousLegacyBookmarksSkipped) {
                message.append("\n\n").append(getString(R.string.BookmarksBackupSkippedLegacyV1Notice));
            }
            restart.setMessage(message.toString());
            restart.setPositiveButton(getString(R.string.OK), (__, ___) -> AppRestartActivity.triggerRebirth(context, new Intent(context, LaunchActivity.class)));
            restart.show();
        } catch (Exception e) {
            AlertHelper.showSimpleAlert(context, e);
        }
    }

    @SuppressLint("ApplySharedPref")
    public static void importSettings(JsonObject configJson) throws JSONException {
        importSettingsInternal(configJson);
    }

    @SuppressLint("ApplySharedPref")
    private static SettingsBackupCodec.ImportPlan importSettingsInternal(JsonObject configJson) throws JSONException {
        UpdateConfig.register();
        CustomApiConfig.registerAll();
        AppearanceConfig.registerAll();
        TranslatorConfig.registerAll();
        LlmConfig.registerAll();
        MediaConfig.registerAll();
        StickerDisplayConfig.registerAll();
        GestureConfig.registerAll();
        LocalPeerAppearanceConfig.registerAll();
        EmojiConfig.registerAll();
        NetworkConfig.registerAll();
        ProxyConfig.registerAll();
        FilterConfig.registerAll();
        GhostConfig.registerAll();
        PasscodeConfig.registerAll();
        SaveDeletedConfig.registerAll();
        BookmarkConfig.registerAll();
        TranscribeConfig.registerAll();
        DownloadFilterPolicy.registerAll();
        LocalNameConfig.registerAll();
        MessageBehaviorConfig.registerAll();
        ChatBehaviorConfig.registerAll();
        ChatInteractionConfig.registerAll();
        PinnedReactionsConfig.registerAll();
        ChatMenuConfig.registerAll();
        DeleteMenuDefaults.registerAll();
        TextStyleConfig.registerAll();
        GeneralConfig.registerAll();
        ExperimentalConfig.registerAll();
        LegacyConfigPolicies.registerAll();
        Map<String, Integer> configTypes = new HashMap<>();
        try {
            configTypes.putAll(NekoConfig.getConfigTypes());
            configTypes.putAll(NaConfig.INSTANCE.getConfigTypes());
            configTypes.putAll(ConfigRegistry.getRestorableTypesForStore(ConfigStores.STORE_MAIN));
        } catch (Throwable ignore) {
        }
        SettingsBackupCodec.ImportPlan plan = SettingsBackupCodec.planImport(
                configJson,
                configTypes,
                getDeviceSpecificPushKeys(),
                NaConfig.INSTANCE.getPushServiceType().getKey(),
                sp -> ApplicationLoader.applicationContext
                        .getSharedPreferences(sp, Activity.MODE_PRIVATE)
                        .getAll()
        );

        for (Map.Entry<String, Map<String, Object>> storeEntry : plan.decodedByStore.entrySet()) {
            SharedPreferences preferences = ApplicationLoader.applicationContext
                    .getSharedPreferences(storeEntry.getKey(), Activity.MODE_PRIVATE);
            SharedPreferences.Editor editor = preferences.edit();
            Set<String> storeRemovals = plan.keysToRemoveByStore.get(storeEntry.getKey());
            if (storeRemovals != null) {
                for (String removeKey : storeRemovals) {
                    editor.remove(removeKey);
                }
            }
            for (Map.Entry<String, Object> entry : storeEntry.getValue().entrySet()) {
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
            editor.commit();
        }
        LlmConfig.bumpConfigEpoch();
        TranscribeConfig.bumpConfigEpoch();
        TranscribeClient.cancelAll();
        FilterEngine.rebuildCache();
        GhostModePreferences.invalidateCache();
        SaveDeletedPreferences.invalidateCache();
        BookmarkRepository.invalidateCache();
        LocalNameRepository.invalidateCaches();
        PushListenerController.reconcilePushRegistration();
        return plan;
    }

    public static void backupSettings(Context context, Theme.ResourcesProvider resourceProvider) {
        if (context == null) return;

        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle(getString(R.string.BackupSettings));

        LinearLayout linearLayout = new LinearLayout(context);
        linearLayout.setOrientation(LinearLayout.VERTICAL);

        CheckBoxCell checkBoxCell = new CheckBoxCell(context, CheckBoxCell.TYPE_CHECK_BOX_DEFAULT, resourceProvider);
        checkBoxCell.setBackground(Theme.getSelectorDrawable(false));
        checkBoxCell.setText(getString(R.string.ExportSettingsIncludeApiKeys), "", true, false);
        checkBoxCell.setPadding(LocaleController.isRTL ? dp(16) : dp(8), 0, LocaleController.isRTL ? dp(8) : dp(16), 0);
        checkBoxCell.setChecked(DEFAULT_INCLUDE_API_KEYS, false);
        checkBoxCell.setOnClickListener(v -> {
            CheckBoxCell cell = (CheckBoxCell) v;
            cell.setChecked(!cell.isChecked(), true);
        });
        linearLayout.addView(checkBoxCell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));

        builder.setView(linearLayout);
        builder.setPositiveButton(getString(R.string.ExportTheme), (dialog, which) -> {
            boolean includeApiKeys = checkBoxCell.isChecked();
            try {
                File cacheFile = new File(AndroidUtilities.getCacheDir(), new Date() + ".nekox-settings.json");
                FileUtils.writeUtf8String(SettingsBackupHelper.backupSettingsJson(false, 4, includeApiKeys), cacheFile);
                int skippedUnownedV1 = getLastExportSkippedUnownedV1Bookmarks();
                if (skippedUnownedV1 > 0) {
                    AlertHelper.showSimpleAlert(context,
                            LocaleController.formatString(
                                    R.string.BookmarksBackupExportSkippedUnownedV1Notice,
                                    skippedUnownedV1));
                }
                ShareUtils.shareFile(context, cacheFile);
            } catch (Exception e) {
                AlertHelper.showSimpleAlert(context, e);
            }
        });
        builder.setNegativeButton(getString(R.string.Cancel), null);
        builder.show();
    }

    private static Set<String> getDeviceSpecificPushKeys() {
        return LegacyConfigPolicies.getDeviceSpecificPushKeys();
    }
}
