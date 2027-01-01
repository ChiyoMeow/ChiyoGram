package io.github.chiyomeow.chiyogram.features.history;

import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.net.Uri;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.Components.BulletinFactory;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

import io.github.chiyomeow.chiyogram.core.AppRestartBridge;
import io.github.chiyomeow.chiyogram.core.database.ChiyoDatabaseBackupController;
import io.github.chiyomeow.chiyogram.core.database.ChiyoDatabaseManager;
import io.github.chiyomeow.chiyogram.core.database.DatabaseUnavailableException;
import io.github.chiyomeow.chiyogram.utils.FileUtils;

/**
 * High-level UI/settings coordinator for database export, import, reset, and storage statistics,
 * delegating all physical database operations to {@link ChiyoDatabaseManager} and
 * {@link ChiyoDatabaseBackupController}.
 */
public final class HistoryDatabaseActions {

    public static final class DatabaseStats {
        public final int deletedMessagesCount;
        public final int deletedDialogsCount;
        public final int readReceiptsCount;
        public final int lastSeenCount;
        public final long dbSize;
        public final long attachmentsSize;
        public final long totalSize;

        public DatabaseStats(
                int deletedMessagesCount,
                int deletedDialogsCount,
                int readReceiptsCount,
                int lastSeenCount,
                long dbSize,
                long attachmentsSize
        ) {
            this.deletedMessagesCount = deletedMessagesCount;
            this.deletedDialogsCount = deletedDialogsCount;
            this.readReceiptsCount = readReceiptsCount;
            this.lastSeenCount = lastSeenCount;
            this.dbSize = dbSize;
            this.attachmentsSize = attachmentsSize;
            this.totalSize = dbSize + attachmentsSize;
        }
    }

    private static volatile ChiyoDatabaseBackupController backupController;
    private static volatile long lastKnownTotalSize;

    private HistoryDatabaseActions() {
    }

    public static ChiyoDatabaseManager getDatabaseManager() {
        return ChiyoDatabaseManager.initializeDefault(ApplicationLoader.applicationContext);
    }

    public static ChiyoDatabaseBackupController getBackupController() {
        ChiyoDatabaseBackupController current = backupController;
        if (current == null) {
            synchronized (HistoryDatabaseActions.class) {
                current = backupController;
                if (current == null) {
                    current = ChiyoDatabaseBackupController.createProduction(
                            ApplicationLoader.applicationContext, getDatabaseManager());
                    backupController = current;
                }
            }
        }
        return current;
    }

    public static long getLastKnownTotalSize() {
        return lastKnownTotalSize;
    }

    public static boolean cleanAllDatabaseFiles() {
        try {
            getBackupController().cleanAllDatabaseFiles();
            return true;
        } catch (IOException | RuntimeException e) {
            FileLog.e("HistoryDatabaseActions.cleanAllDatabaseFiles", e);
            return false;
        }
    }

    public static void exportDatabaseToFile(File destinationFile) throws IOException {
        getBackupController().exportToFile(destinationFile);
    }

    public static void importDatabase(BaseFragment fragment, File importFile) {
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
                    dismissQuietly(progressDialog);
                    Context context = ApplicationLoader.applicationContext;
                    AppRestartBridge.requestRestart(context);
                });
            } catch (Exception e) {
                FileLog.e(e);
                AndroidUtilities.runOnUIThread(() -> {
                    dismissQuietly(progressDialog);
                    if (fragment.getParentActivity() != null) {
                        BulletinFactory.of(fragment).createSimpleBulletin(R.raw.error, getString(R.string.ErrorOccurred)).show();
                    }
                });
            }
        });
    }

    public static void importDatabase(BaseFragment fragment, Uri sourceUri) {
        if (fragment == null || fragment.getParentActivity() == null || sourceUri == null) {
            return;
        }
        AlertDialog progressDialog = new AlertDialog(fragment.getParentActivity(), AlertDialog.ALERT_TYPE_SPINNER, fragment.getResourceProvider());
        progressDialog.setCanCancel(false);
        progressDialog.show();
        Utilities.globalQueue.postRunnable(() -> {
            try (InputStream in = ApplicationLoader.applicationContext.getContentResolver().openInputStream(sourceUri)) {
                if (in == null) {
                    throw new IOException("Unable to open input stream for database");
                }
                getBackupController().importFromStream(in);
                AndroidUtilities.runOnUIThread(() -> {
                    dismissQuietly(progressDialog);
                    Context context = ApplicationLoader.applicationContext;
                    AppRestartBridge.requestRestart(context);
                });
            } catch (Exception e) {
                FileLog.e(e);
                AndroidUtilities.runOnUIThread(() -> {
                    dismissQuietly(progressDialog);
                    if (fragment.getParentActivity() != null) {
                        BulletinFactory.of(fragment).createSimpleBulletin(R.raw.error, getString(R.string.ErrorOccurred)).show();
                    }
                });
            }
        });
    }

    public static void exportDatabase(BaseFragment fragment, Uri destinationUri) {
        if (fragment == null || fragment.getParentActivity() == null || destinationUri == null) {
            return;
        }
        AlertDialog progressDialog = new AlertDialog(fragment.getParentActivity(), AlertDialog.ALERT_TYPE_SPINNER, fragment.getResourceProvider());
        progressDialog.setCanCancel(false);
        progressDialog.show();
        Utilities.globalQueue.postRunnable(() -> {
            try (OutputStream out = ApplicationLoader.applicationContext.getContentResolver().openOutputStream(destinationUri)) {
                if (out == null) {
                    throw new IOException("Unable to open output stream for database");
                }
                getBackupController().exportToStream(out);
                AndroidUtilities.runOnUIThread(() -> {
                    dismissQuietly(progressDialog);
                    if (fragment.getParentActivity() != null) {
                        BulletinFactory.of(fragment).createSimpleBulletin(R.raw.done, getString(R.string.ExportAyuDBSuccess)).show();
                    }
                });
            } catch (Exception e) {
                FileLog.e(e);
                AndroidUtilities.runOnUIThread(() -> {
                    dismissQuietly(progressDialog);
                    if (fragment.getParentActivity() != null) {
                        BulletinFactory.of(fragment).createSimpleBulletin(R.raw.error, getString(R.string.ErrorOccurred)).show();
                    }
                });
            }
        });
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
            File attachmentsPath = MessageHistoryController.getAttachmentsPath();
            if (attachmentsPath.exists()) {
                size = FileUtils.getDirectorySize(attachmentsPath);
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
        return size;
    }

    public static void loadStats(long userId, Utilities.Callback<DatabaseStats> callback) {
        Utilities.globalQueue.postRunnable(() -> {
            int deletedMessagesCount = 0;
            int deletedDialogsCount = 0;
            int readReceiptsCount = 0;
            int lastSeenCount = 0;
            try {
                int[] counts = getDatabaseManager().read(session -> new int[]{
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
            long dbSize = getDatabaseSize();
            long attachmentsSize = getAttachmentsDirSize();
            lastKnownTotalSize = dbSize + attachmentsSize;
            DatabaseStats stats = new DatabaseStats(
                    deletedMessagesCount, deletedDialogsCount, readReceiptsCount, lastSeenCount,
                    dbSize, attachmentsSize
            );
            if (callback != null) {
                AndroidUtilities.runOnUIThread(() -> callback.run(stats));
            }
        });
    }

    private static void dismissQuietly(AlertDialog dialog) {
        if (dialog == null) {
            return;
        }
        try {
            dialog.dismiss();
        } catch (Throwable ignore) {
        }
    }
}
