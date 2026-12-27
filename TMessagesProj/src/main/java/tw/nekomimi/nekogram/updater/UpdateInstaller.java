package tw.nekomimi.nekogram.updater;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;

import androidx.core.content.FileProvider;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.ui.Components.AlertsCreator;

import java.io.File;
import java.io.IOException;

import io.github.chiyomeow.chiyogram.updater.UpdateReleaseInfo;
import io.github.chiyomeow.chiyogram.updater.UpdateSecurityPolicy;

public final class UpdateInstaller {

    private static final String UPDATES_SUBDIR = "updates";
    private static final String APK_MIME_TYPE = "application/vnd.android.package-archive";

    private UpdateInstaller() {
    }

    public static File getUpdatesDir(Context context) {
        return new File(context.getCacheDir(), UPDATES_SUBDIR);
    }

    public static File getApkFile(Context context, UpdateReleaseInfo release) {
        String fileName = UpdateSecurityPolicy.canonicalApkFileName(release.versionCode, release.selectedAbi);
        return new File(getUpdatesDir(context), fileName);
    }

    public static File getTempPartFile(Context context, UpdateReleaseInfo release) {
        String fileName = UpdateSecurityPolicy.canonicalApkFileName(release.versionCode, release.selectedAbi) + ".part";
        return new File(getUpdatesDir(context), fileName);
    }

    public static void cleanUpdateDirectory(Context context, File keepFile) {
        if (context == null) {
            return;
        }
        File dir = getUpdatesDir(context);
        if (!dir.exists() || !dir.isDirectory()) {
            return;
        }
        String keepCanonical = null;
        if (keepFile != null) {
            try {
                keepCanonical = keepFile.getCanonicalPath();
            } catch (IOException ignored) {
                keepCanonical = keepFile.getAbsolutePath();
            }
        }
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        for (File child : files) {
            if (child == null) {
                continue;
            }
            if (keepCanonical != null) {
                try {
                    if (keepCanonical.equals(child.getCanonicalPath())) {
                        continue;
                    }
                } catch (IOException ignored) {
                    if (keepCanonical.equals(child.getAbsolutePath())) {
                        continue;
                    }
                }
            }
            deleteRecursively(child);
        }
    }

    public static boolean canRequestPackageInstalls(Context context) {
        if (context == null) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            return context.getPackageManager().canRequestPackageInstalls();
        }
        return true;
    }

    public static boolean launchPackageInstaller(Activity activity, File verifiedApkFile) {
        if (activity == null || activity.isFinishing() || verifiedApkFile == null || !verifiedApkFile.isFile()) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !canRequestPackageInstalls(activity)) {
            AlertsCreator.createApkRestrictedDialog(activity, null).show();
            return false;
        }
        try {
            Uri apkUri = FileProvider.getUriForFile(
                    activity,
                    ApplicationLoader.getApplicationId() + ".provider",
                    verifiedApkFile
            );
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(apkUri, APK_MIME_TYPE);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(intent);
            return true;
        } catch (Exception e) {
            FileLog.e("Failed to launch package installer", e);
            return false;
        }
    }

    @SuppressWarnings("ResultOfMethodCallIgnored")
    private static void deleteRecursively(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) {
                    deleteRecursively(child);
                }
            }
        }
        if (!file.delete()) {
            file.deleteOnExit();
        }
    }
}
