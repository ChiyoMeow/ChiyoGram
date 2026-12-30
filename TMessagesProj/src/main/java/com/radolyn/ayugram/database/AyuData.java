/*
 * This is the source code of AyuGram for Android.
 *
 * We do not and cannot prevent the use of our code,
 * but be respectful and credit the original author.
 *
 * Copyright @Radolyn, 2023
 */

package com.radolyn.ayugram.database;

import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import androidx.room.migration.Migration;

import com.radolyn.ayugram.messages.AyuMessagesController;

import io.github.chiyomeow.chiyogram.core.database.ChiyoDatabaseBackupController;
import io.github.chiyomeow.chiyogram.core.database.ChiyoDatabaseManager;
import io.github.chiyomeow.chiyogram.core.database.ChiyoDatabaseMigrations;
import io.github.chiyomeow.chiyogram.core.database.DatabaseUnavailableException;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.LaunchActivity;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

import io.github.chiyomeow.chiyogram.utils.FileUtils;
import tw.nekomimi.nekogram.helpers.AppRestartHelper;

/**
 * Legacy-side facade bridging UI backup/export/stats actions to {@link ChiyoDatabaseManager} and
 * {@link ChiyoDatabaseBackupController}.
 */
public class AyuData {
    public static long dbSize, attachmentsSize, totalSize;

    private static volatile ChiyoDatabaseBackupController backupController;

    private static ChiyoDatabaseManager getOrInitManager() {
        return ChiyoDatabaseManager.initializeDefault(ApplicationLoader.applicationContext);
    }

    public static ChiyoDatabaseManager getDatabaseManager() {
        return getOrInitManager();
    }

    public static ChiyoDatabaseBackupController getBackupController() {
        ChiyoDatabaseBackupController current = backupController;
        if (current == null) {
            synchronized (AyuData.class) {
                current = backupController;
                if (current == null) {
                    current = ChiyoDatabaseBackupController.createProduction(
                            ApplicationLoader.applicationContext, getOrInitManager());
                    backupController = current;
                }
            }
        }
        return current;
    }

    public static void create() {
        getOrInitManager().open();
    }

    public static Migration[] getMigrations() {
        return ChiyoDatabaseMigrations.all();
    }

    public static void clean() {
        try {
            getBackupController().cleanAllDatabaseFiles();
        } catch (IOException e) {
            FileLog.e("AyuData.clean", e);
        }
    }

    public static void importAyuDatabase(BaseFragment fragment, File importFile) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        AlertDialog progressDialog = new AlertDialog(fragment.getParentActivity(), AlertDialog.ALERT_TYPE_SPINNER, fragment.getResourceProvider());
        progressDialog.setCanCancel(false);
        progressDialog.show();
        Utilities.globalQueue.postRunnable(() -> {
            try {
                getBackupController().importFromFile(importFile);
                AndroidUtilities.runOnUIThread(() -> {
                    Context context = ApplicationLoader.applicationContext;
                    AppRestartHelper.triggerRebirth(context, new Intent(context, LaunchActivity.class));
                });
            } catch (Exception e) {
                FileLog.e(e);
                AndroidUtilities.runOnUIThread(() -> {
                    progressDialog.dismiss();
                    if (fragment.getParentActivity() != null) {
                        BulletinFactory.of(fragment).createSimpleBulletin(R.raw.error, getString(R.string.ErrorOccurred)).show();
                    }
                });
            }
        });
    }

    public static void importAyuDatabase(BaseFragment fragment, Uri sourceUri) {
        if (fragment == null || fragment.getParentActivity() == null || sourceUri == null) {
            return;
        }
        AlertDialog progressDialog = new AlertDialog(fragment.getParentActivity(), AlertDialog.ALERT_TYPE_SPINNER, fragment.getResourceProvider());
        progressDialog.setCanCancel(false);
        progressDialog.show();
        Utilities.globalQueue.postRunnable(() -> {
            try (InputStream in = ApplicationLoader.applicationContext.getContentResolver().openInputStream(sourceUri)) {
                if (in == null) {
                    throw new IOException("Unable to open input stream for Ayu database");
                }
                getBackupController().importFromStream(in);
                AndroidUtilities.runOnUIThread(() -> {
                    Context context = ApplicationLoader.applicationContext;
                    AppRestartHelper.triggerRebirth(context, new Intent(context, LaunchActivity.class));
                });
            } catch (Exception e) {
                FileLog.e(e);
                AndroidUtilities.runOnUIThread(() -> {
                    progressDialog.dismiss();
                    if (fragment.getParentActivity() != null) {
                        BulletinFactory.of(fragment).createSimpleBulletin(R.raw.error, getString(R.string.ErrorOccurred)).show();
                    }
                });
            }
        });
    }

    public static void exportAyuDatabaseToFile(File destinationFile) throws IOException {
        getBackupController().exportToFile(destinationFile);
    }

    public static void exportAyuDatabase(BaseFragment fragment, Uri destinationUri) {
        if (fragment == null || fragment.getParentActivity() == null || destinationUri == null) {
            return;
        }
        AlertDialog progressDialog = new AlertDialog(fragment.getParentActivity(), AlertDialog.ALERT_TYPE_SPINNER, fragment.getResourceProvider());
        progressDialog.setCanCancel(false);
        progressDialog.show();
        Utilities.globalQueue.postRunnable(() -> {
            try (OutputStream out = ApplicationLoader.applicationContext.getContentResolver().openOutputStream(destinationUri)) {
                if (out == null) {
                    throw new IOException("Unable to open output stream for Ayu database");
                }
                getBackupController().exportToStream(out);
                AndroidUtilities.runOnUIThread(() -> {
                    progressDialog.dismiss();
                    if (fragment.getParentActivity() != null) {
                        BulletinFactory.of(fragment).createSimpleBulletin(R.raw.done, getString(R.string.ExportAyuDBSuccess)).show();
                    }
                });
            } catch (Exception e) {
                FileLog.e(e);
                AndroidUtilities.runOnUIThread(() -> {
                    progressDialog.dismiss();
                    if (fragment.getParentActivity() != null) {
                        BulletinFactory.of(fragment).createSimpleBulletin(R.raw.error, getString(R.string.ErrorOccurred)).show();
                    }
                });
            }
        });
    }

    public static void validateImportDatabaseFile(File importFile) throws IOException {
        ChiyoDatabaseBackupController.validateSqliteDatabaseFile(importFile);
    }

    public static void checkpointDatabase() throws IOException {
        getOrInitManager().withExclusiveAccess((activeHandle, activeGeneration) -> activeHandle.checkpointFull());
    }

    public static long getDatabaseSize() {
        try {
            return getBackupController().getDatabaseSizeBytes();
        } catch (Exception e) {
            FileLog.e(e);
            return 0L;
        }
    }

    public static long getAttachmentsDirSize() {
        long size = 0;
        try {
            File attachmentsPath = AyuMessagesController.getAttachmentsPath();
            if (attachmentsPath.exists()) {
                size = FileUtils.getDirectorySize(attachmentsPath);
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
        return size;
    }

    public static class AyuStats {
        public final int deletedMessagesCount;
        public final int deletedDialogsCount;
        public final int readReceiptsCount;
        public final int lastSeenCount;
        public final long dbSize;
        public final long attachmentsSize;
        public final long totalSize;

        public AyuStats(int deletedMessagesCount, int deletedDialogsCount, int readReceiptsCount, int lastSeenCount, long dbSize, long attachmentsSize) {
            this.deletedMessagesCount = deletedMessagesCount;
            this.deletedDialogsCount = deletedDialogsCount;
            this.readReceiptsCount = readReceiptsCount;
            this.lastSeenCount = lastSeenCount;
            this.dbSize = dbSize;
            this.attachmentsSize = attachmentsSize;
            this.totalSize = dbSize + attachmentsSize;
        }
    }

    public static void loadStats(long userId, Utilities.Callback<AyuStats> callback) {
        Utilities.globalQueue.postRunnable(() -> {
            int deletedMessagesCount = 0;
            int deletedDialogsCount = 0;
            int readReceiptsCount = 0;
            int lastSeenCount = 0;
            try {
                int[] counts = getOrInitManager().read(session -> new int[]{
                        session.deletedMessageDao().countAll(userId),
                        session.deletedMessageDao().countDialogs(userId),
                        session.readReceiptDao().countAll(userId),
                        session.lastSeenDao().countAll()
                });
                deletedMessagesCount = counts[0];
                deletedDialogsCount = counts[1];
                readReceiptsCount = counts[2];
                lastSeenCount = counts[3];
            } catch (DatabaseUnavailableException ignored) {
            } catch (Exception e) {
                FileLog.e(e);
            }
            dbSize = getDatabaseSize();
            attachmentsSize = getAttachmentsDirSize();
            totalSize = dbSize + attachmentsSize;
            AyuStats stats = new AyuStats(deletedMessagesCount, deletedDialogsCount, readReceiptsCount, lastSeenCount, dbSize, attachmentsSize);
            if (callback != null) {
                AndroidUtilities.runOnUIThread(() -> callback.run(stats));
            }
        });
    }
}
