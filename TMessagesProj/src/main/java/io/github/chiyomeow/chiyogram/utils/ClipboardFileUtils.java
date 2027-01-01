package io.github.chiyomeow.chiyogram.utils;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.net.Uri;

import androidx.annotation.Nullable;
import androidx.core.content.FileProvider;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;

import java.io.File;

/**
 * Shared clipboard file-URI writer backed by the application {@link FileProvider}.
 * Lives in {@code utils} so {@code features/messages}, {@code features/media}, and
 * {@code features/stickers} can share it without cross-feature dependencies.
 */
public final class ClipboardFileUtils {

    private ClipboardFileUtils() {
    }

    public static void copyFileToClipboard(@Nullable File file, @Nullable Runnable onCopied) {
        if (file == null) {
            return;
        }
        try {
            Context context = ApplicationLoader.applicationContext;
            ClipboardManager clipboard = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            Uri uri = FileProvider.getUriForFile(context, ApplicationLoader.getApplicationId() + ".provider", file);
            ClipData clip = ClipData.newUri(context.getContentResolver(), "label", uri);
            clipboard.setPrimaryClip(clip);
            if (onCopied != null) {
                onCopied.run();
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
    }
}
