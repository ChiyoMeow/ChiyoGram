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
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.system.Os;

import androidx.room.migration.Migration;
import androidx.sqlite.db.SupportSQLiteDatabase;

import com.radolyn.ayugram.messages.AyuMessagesController;

import io.github.chiyomeow.chiyogram.core.database.ChiyoDatabase;
import io.github.chiyomeow.chiyogram.core.database.ChiyoDatabaseConstants;
import io.github.chiyomeow.chiyogram.core.database.ChiyoDatabaseManager;
import io.github.chiyomeow.chiyogram.core.database.ChiyoDatabaseMigrations;
import io.github.chiyomeow.chiyogram.core.database.DatabaseHandle;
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
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.UUID;

import tw.nekomimi.nekogram.helpers.AppRestartHelper;
import io.github.chiyomeow.chiyogram.utils.FileUtils;

public class AyuData {
    private static final String IMPORT_DATABASE = ChiyoDatabaseConstants.IMPORT_DATABASE_NAME;

    public static long dbSize, attachmentsSize, totalSize;

    private static ChiyoDatabaseManager getOrInitManager() {
        return ChiyoDatabaseManager.initializeDefault(ApplicationLoader.applicationContext);
    }

    public static ChiyoDatabaseManager getDatabaseManager() {
        return getOrInitManager();
    }

    public static void create() {
        getOrInitManager().open();
    }

    public static Migration[] getMigrations() {
        return ChiyoDatabaseMigrations.all();
    }

    private static ChiyoDatabase createStagingDatabase(String name) {
        return ChiyoDatabase.builder(ApplicationLoader.applicationContext, name)
                .allowMainThreadQueries()
                .build();
    }

    public static void clean() {
        try {
            getOrInitManager().replaceDatabase(new ChiyoDatabaseManager.ExclusiveReplacement() {
                @Override
                public void swapWhileClosed() {
                    ApplicationLoader.applicationContext.deleteDatabase(ChiyoDatabaseConstants.DATABASE_NAME);
                }
            }, ChiyoDatabaseManager.LifecycleEvent.CLEANED);
        } catch (IOException e) {
            FileLog.e("AyuData.clean", e);
        }
    }

    public static void importAyuDatabase(BaseFragment fragment, File importFile) {
        if (fragment.getParentActivity() == null) {
            return;
        }
        AlertDialog progressDialog = new AlertDialog(fragment.getParentActivity(), AlertDialog.ALERT_TYPE_SPINNER, fragment.getResourceProvider());
        progressDialog.setCanCancel(false);
        progressDialog.show();
        Utilities.globalQueue.postRunnable(() -> {
            try {
                importDatabase(importFile);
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
            File tempFile = new File(AndroidUtilities.getCacheDir(), "ayu-import-" + UUID.randomUUID().toString().replace("-", "") + ".db");
            try {
                try (InputStream in = ApplicationLoader.applicationContext.getContentResolver().openInputStream(sourceUri);
                     OutputStream out = new FileOutputStream(tempFile)) {
                    if (in == null) {
                        throw new IOException("Unable to open input stream for Ayu database");
                    }
                    byte[] buffer = new byte[8 * 1024];
                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        out.write(buffer, 0, read);
                    }
                    out.flush();
                }
                importDatabase(tempFile);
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
            } finally {
                if (tempFile.exists() && !tempFile.delete()) {
                    tempFile.deleteOnExit();
                }
            }
        });
    }

    public static void exportAyuDatabase(BaseFragment fragment, Uri destinationUri) {
        if (fragment == null || fragment.getParentActivity() == null || destinationUri == null) {
            return;
        }
        AlertDialog progressDialog = new AlertDialog(fragment.getParentActivity(), AlertDialog.ALERT_TYPE_SPINNER, fragment.getResourceProvider());
        progressDialog.setCanCancel(false);
        progressDialog.show();
        Utilities.globalQueue.postRunnable(() -> {
            try {
                File dbFile = ApplicationLoader.applicationContext.getDatabasePath(ChiyoDatabaseConstants.DATABASE_NAME);
                checkpointDatabase();
                try (InputStream in = new FileInputStream(dbFile);
                     OutputStream out = ApplicationLoader.applicationContext.getContentResolver().openOutputStream(destinationUri)) {
                    if (out == null) {
                        throw new IOException("Unable to open output stream for Ayu database");
                    }
                    byte[] buffer = new byte[8 * 1024];
                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        out.write(buffer, 0, read);
                    }
                    out.flush();
                }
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

    private static synchronized void importDatabase(File sourceFile) throws Exception {
        if (!sourceFile.isFile()) {
            throw new IOException("Ayu database import file does not exist");
        }

        Context context = ApplicationLoader.applicationContext;
        File importFile = context.getDatabasePath(IMPORT_DATABASE);
        File databaseFile = context.getDatabasePath(ChiyoDatabaseConstants.DATABASE_NAME);

        context.deleteDatabase(IMPORT_DATABASE);

        try {
            if (!AndroidUtilities.copyFile(sourceFile, importFile)) {
                throw new IOException("Failed to stage Ayu database");
            }
            validateImportDatabase(importFile);

            ChiyoDatabase importDatabase = createStagingDatabase(IMPORT_DATABASE);
            try {
                SupportSQLiteDatabase imported = importDatabase.getOpenHelper().getWritableDatabase();
                try (Cursor cursor = imported.query("PRAGMA wal_checkpoint(FULL)")) {
                    if (!cursor.moveToFirst() || cursor.getInt(0) != 0) {
                        throw new IOException("Ayu database checkpoint is busy");
                    }
                }
            } finally {
                importDatabase.close();
            }

            getOrInitManager().replaceDatabase(new ChiyoDatabaseManager.ExclusiveReplacement() {
                @Override
                public void beforeClose(DatabaseHandle activeHandle) throws IOException {
                    if (activeHandle != null) {
                        activeHandle.checkpointFull();
                    }
                }

                @Override
                public void swapWhileClosed() throws IOException {
                    deleteSidecars(databaseFile);
                    try {
                        Os.rename(importFile.getAbsolutePath(), databaseFile.getAbsolutePath());
                    } catch (Exception e) {
                        throw new IOException("Failed to replace Ayu database file", e);
                    }
                }
            }, ChiyoDatabaseManager.LifecycleEvent.REPLACED);
        } finally {
            context.deleteDatabase(IMPORT_DATABASE);
        }
    }

    public static void validateImportDatabaseFile(File importFile) throws IOException {
        validateImportDatabase(importFile);
    }

    private static void validateImportDatabase(File importFile) throws IOException {
        try (SQLiteDatabase imported = SQLiteDatabase.openDatabase(importFile.getAbsolutePath(), null, SQLiteDatabase.OPEN_READONLY)) {
            if (!imported.isDatabaseIntegrityOk()) {
                throw new IOException("Ayu database integrity check failed");
            }
            int version = imported.getVersion();
            if (version < ChiyoDatabaseConstants.MIN_SUPPORTED_VERSION || version > ChiyoDatabaseConstants.VERSION) {
                throw new IOException("Unsupported Ayu database version: " + version);
            }
        }
    }

    private static void deleteSidecars(File databaseFile) throws IOException {
        String[] suffixes = {"-journal", "-shm", "-wal"};
        for (String suffix : suffixes) {
            File sidecar = new File(databaseFile.getAbsolutePath() + suffix);
            if (sidecar.exists() && !sidecar.delete()) {
                throw new IOException("Failed to delete Ayu database sidecar");
            }
        }
    }

    public static void checkpointDatabase() throws IOException {
        getOrInitManager().withExclusiveAccess((activeHandle, activeGeneration) -> activeHandle.checkpointFull());
    }

    public static long getDatabaseSize() {
        long size = 0;
        try {
            File dbFile = ApplicationLoader.applicationContext.getDatabasePath(ChiyoDatabaseConstants.DATABASE_NAME);
            File shmCacheFile = new File(dbFile.getAbsolutePath() + "-shm");
            File walCacheFile = new File(dbFile.getAbsolutePath() + "-wal");
            if (dbFile.exists()) {
                size = dbFile.length();
            }
            if (shmCacheFile.exists()) {
                size += shmCacheFile.length();
            }
            if (walCacheFile.exists()) {
                size += walCacheFile.length();
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
        return size;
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
