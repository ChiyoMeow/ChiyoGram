package io.github.chiyomeow.chiyogram.settings.backup;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.text.TextUtils;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.JsonObject;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.CheckBoxCell;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.LaunchActivity;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Date;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.chiyomeow.chiyogram.core.process.AppRestartActivity;
import io.github.chiyomeow.chiyogram.ui.dialogs.AlertHelper;
import io.github.chiyomeow.chiyogram.ui.sheets.BottomSheetBuilder;
import io.github.chiyomeow.chiyogram.utils.FileUtils;
import io.github.chiyomeow.chiyogram.utils.JsonUtils;
import io.github.chiyomeow.chiyogram.utils.ShareUtils;

/**
 * UI dialog flows for settings export, import (from chat attachment or SAF document URI),
 * and reset backed by {@link SettingsBackupService} and {@link SettingsResetController}.
 */
public final class SettingsBackupDialogs {

    private SettingsBackupDialogs() {
    }

    public static void showBackupDialog(
            @Nullable Context context,
            @Nullable Theme.ResourcesProvider resourceProvider
    ) {
        if (context == null) {
            return;
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(context, resourceProvider);
        builder.setTitle(getString(R.string.BackupSettings));

        LinearLayout linearLayout = new LinearLayout(context);
        linearLayout.setOrientation(LinearLayout.VERTICAL);

        CheckBoxCell checkBoxCell = new CheckBoxCell(context, CheckBoxCell.TYPE_CHECK_BOX_DEFAULT, resourceProvider);
        checkBoxCell.setBackground(Theme.getSelectorDrawable(false));
        checkBoxCell.setText(getString(R.string.ExportSettingsIncludeApiKeys), "", true, false);
        checkBoxCell.setPadding(LocaleController.isRTL ? dp(16) : dp(8), 0, LocaleController.isRTL ? dp(8) : dp(16), 0);
        checkBoxCell.setChecked(SettingsBackupService.DEFAULT_INCLUDE_API_KEYS, false);
        checkBoxCell.setOnClickListener(v -> {
            CheckBoxCell cell = (CheckBoxCell) v;
            cell.setChecked(!cell.isChecked(), true);
        });
        linearLayout.addView(checkBoxCell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));

        builder.setView(linearLayout);
        builder.setPositiveButton(getString(R.string.ExportTheme), (dialog, which) -> {
            final boolean includeApiKeys = checkBoxCell.isChecked();
            Utilities.globalQueue.postRunnable(() -> {
                File createdFile = null;
                try {
                    SettingsBackupService.ExportExecutionResult exportResult =
                            SettingsBackupService.exportSettings(false, 4, includeApiKeys);
                    File target = new File(AndroidUtilities.getCacheDir(), new Date() + ".nekox-settings.json");
                    createdFile = target;
                    FileUtils.writeUtf8String(exportResult.json, target);
                    final File shareTarget = target;
                    final int skippedUnownedV1 = exportResult.skippedUnownedV1Bookmarks;
                    AndroidUtilities.runOnUIThread(() -> {
                        if (skippedUnownedV1 > 0) {
                            AlertHelper.showSimpleAlert(context,
                                    LocaleController.formatString(
                                            R.string.BookmarksBackupExportSkippedUnownedV1Notice,
                                            skippedUnownedV1));
                        }
                        ShareUtils.shareFile(context, shareTarget);
                    });
                } catch (Exception e) {
                    if (createdFile != null) {
                        createdFile.delete();
                    }
                    AndroidUtilities.runOnUIThread(() -> AlertHelper.showSimpleAlert(context, e));
                }
            });
        });
        builder.setNegativeButton(getString(R.string.Cancel), null);
        builder.show();
    }

    /**
     * Imports settings from a SAF {@link Uri} by staging into a uniquely named cache copy on a
     * background thread and automatically deleting that cache copy once dismissed or consumed.
     */
    public static void importSettingsFromUri(@Nullable Context context, @Nullable Uri uri) {
        if (context == null || uri == null) {
            return;
        }
        Utilities.globalQueue.postRunnable(() -> {
            File cacheDir = AndroidUtilities.getCacheDir();
            String tempName = UUID.randomUUID().toString().replace("-", "") + ".nekox-settings.json";
            File stagedFile = new File(cacheDir, tempName);
            boolean copied = false;
            try (InputStream inputStream = ApplicationLoader.applicationContext
                    .getContentResolver().openInputStream(uri)) {
                if (inputStream == null) {
                    throw new java.io.IOException("Unable to open selected settings file");
                }
                try (OutputStream outputStream = new FileOutputStream(stagedFile)) {
                    byte[] buffer = new byte[4 * 1024];
                    int read;
                    while ((read = inputStream.read(buffer)) != -1) {
                        outputStream.write(buffer, 0, read);
                    }
                    outputStream.flush();
                }
                copied = true;
            } catch (Exception e) {
                stagedFile.delete();
                AndroidUtilities.runOnUIThread(() -> AlertHelper.showSimpleAlert(context, e));
                return;
            }
            if (copied) {
                AndroidUtilities.runOnUIThread(() -> showImportConfirmDialog(context, stagedFile, true));
            }
        });
    }

    public static void showImportConfirmDialog(@Nullable Context context, @Nullable File settingsFile) {
        showImportConfirmDialog(context, settingsFile, false);
    }

    private static void showImportConfirmDialog(
            @Nullable Context context,
            @Nullable File settingsFile,
            boolean deleteOwnedTempFile
    ) {
        if (context == null || settingsFile == null) {
            return;
        }
        AtomicBoolean confirmed = new AtomicBoolean(false);
        BottomSheetBuilder builder = new BottomSheetBuilder(context);
        builder.addTitle(getString(R.string.ImportSettingsAlert));
        builder.addItem(getString(R.string.Import), R.drawable.msg_photo_settings_solar, true, itemView -> {
            confirmed.set(true);
            importSettingsConfirmed(context, settingsFile, deleteOwnedTempFile);
        });
        builder.addCancelItem();
        org.telegram.ui.ActionBar.BottomSheet sheet = builder.create();
        if (deleteOwnedTempFile) {
            sheet.setOnDismissListener(dialog -> {
                if (!confirmed.get()) {
                    Utilities.globalQueue.postRunnable(settingsFile::delete);
                }
            });
        }
        sheet.show();
    }

    public static void importSettingsConfirmed(@Nullable Context context, @Nullable File settingsFile) {
        importSettingsConfirmed(context, settingsFile, false);
    }

    private static void importSettingsConfirmed(
            @Nullable Context context,
            @Nullable File settingsFile,
            boolean deleteOwnedTempFile
    ) {
        if (context == null || settingsFile == null) {
            return;
        }
        Utilities.globalQueue.postRunnable(() -> {
            try {
                JsonObject configJson = JsonUtils.toJsonObject(FileUtils.readUtf8String(settingsFile));
                SettingsBackupService.ImportExecutionResult result = SettingsBackupService.importSettings(configJson);
                AndroidUtilities.runOnUIThread(() -> {
                    if (!result.isFullSuccess()) {
                        StringBuilder err = new StringBuilder(getString(R.string.ErrorOccurred));
                        err.append("\n").append(formatStoreFailureDetails(result.committedStores, result.failedStores));
                        AlertHelper.showSimpleAlert(context, err.toString());
                        return;
                    }
                    SettingsBackupCodec.ImportPlan plan = result.plan;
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
                    restart.setPositiveButton(getString(R.string.OK), (__, ___) ->
                            AppRestartActivity.triggerRebirth(context, new Intent(context, LaunchActivity.class)));
                    restart.show();
                });
            } catch (Exception e) {
                AndroidUtilities.runOnUIThread(() -> AlertHelper.showSimpleAlert(context, e));
            } finally {
                if (deleteOwnedTempFile) {
                    settingsFile.delete();
                }
            }
        });
    }

    public static void showResetConfirmDialog(@Nullable Activity activity) {
        if (activity == null) {
            return;
        }
        AlertHelper.showConfirm(activity,
                getString(R.string.ResetSettingsAlert),
                R.drawable.msg_reset,
                getString(R.string.Reset),
                true,
                () -> Utilities.globalQueue.postRunnable(() -> {
                    SettingsResetController.ResetResult result = SettingsResetController.resetAll();
                    AndroidUtilities.runOnUIThread(() -> {
                        if (!result.isFullSuccess()) {
                            String err = getString(R.string.ErrorOccurred) + "\n"
                                    + formatStoreFailureDetails(result.clearedStores, result.failedStores);
                            AlertHelper.showSimpleAlert(activity, err);
                            return;
                        }
                        AppRestartActivity.triggerRebirth(activity, new Intent(activity, LaunchActivity.class));
                    });
                }));
    }

    @NonNull
    static String formatStoreFailureDetails(
            @NonNull java.util.List<String> succeededStores,
            @NonNull java.util.List<String> failedStores
    ) {
        StringBuilder sb = new StringBuilder();
        sb.append("Failed: ").append(TextUtils.join(", ", failedStores));
        if (!succeededStores.isEmpty()) {
            sb.append("\nApplied: ").append(TextUtils.join(", ", succeededStores));
        }
        return sb.toString();
    }
}
