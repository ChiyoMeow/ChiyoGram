package io.github.chiyomeow.chiyogram.features.messages;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.text.TextUtils;

import androidx.annotation.Nullable;
import androidx.core.content.FileProvider;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;

import java.io.File;
import java.io.FileOutputStream;

/**
 * Copies message photos and files to the Android system clipboard using the application
 * {@link FileProvider}.
 */
public final class MessageClipboardHelper {

    private MessageClipboardHelper() {
    }

    public static void copyPhotoToClipboard(
            @Nullable MessageObject selectedObject,
            boolean asSticker,
            @Nullable Runnable onCopied
    ) {
        if (asSticker) {
            copyPhotoAsStickerToClipboard(selectedObject, onCopied);
        } else {
            copyPhotoToClipboard(selectedObject, onCopied);
        }
    }

    public static void copyPhotoToClipboard(
            @Nullable MessageObject selectedObject,
            @Nullable Runnable onCopied
    ) {
        String path = MessageMediaPathResolver.resolvePath(selectedObject);
        if (!TextUtils.isEmpty(path)) {
            File file = new File(path);
            if (file.exists()) {
                copyFileToClipboard(file, onCopied);
            }
        }
    }

    public static void copyPhotoAsStickerToClipboard(
            @Nullable MessageObject selectedObject,
            @Nullable Runnable onCopied
    ) {
        String path = MessageMediaPathResolver.resolvePath(selectedObject);
        try {
            if (!TextUtils.isEmpty(path)) {
                Bitmap image = BitmapFactory.decodeFile(path);
                if (image != null) {
                    File file2 = path.endsWith(".jpg")
                            ? new File(path.replace(".jpg", ".webp"))
                            : new File(path + ".webp");
                    try (FileOutputStream stream = new FileOutputStream(file2)) {
                        if (Build.VERSION.SDK_INT >= 30) {
                            image.compress(Bitmap.CompressFormat.WEBP_LOSSLESS, 100, stream);
                        } else {
                            image.compress(Bitmap.CompressFormat.WEBP, 100, stream);
                        }
                    } finally {
                        image.recycle();
                    }
                    copyFileToClipboard(file2, onCopied);
                }
            }
        } catch (Exception ignored) {
        }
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
