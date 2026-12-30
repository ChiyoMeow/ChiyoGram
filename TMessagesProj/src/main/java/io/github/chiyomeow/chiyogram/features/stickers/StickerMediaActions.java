package io.github.chiyomeow.chiyogram.features.stickers;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.FileLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLRPC;

import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.Executor;

import io.github.chiyomeow.chiyogram.utils.ClipboardFileUtils;

/**
 * Sticker gallery export and sticker clipboard actions extracted from legacy {@code MessageHelper}.
 */
public final class StickerMediaActions {

    public interface StaticStickerTranscoder {
        boolean transcodeToPng(@NonNull File sourceFile, @NonNull File targetPng) throws Exception;
    }

    public interface GallerySaver {
        void save(@NonNull String path, int mediaType, @Nullable String mimeType);
    }

    private StickerMediaActions() {
    }

    public static void saveStickerToGallery(
            int account,
            @Nullable Context context,
            @Nullable TLRPC.Document document,
            @Nullable Utilities.Callback<Uri> callback
    ) {
        if (context == null || document == null) {
            return;
        }
        File attach = FileLoader.getInstance(account).getPathToAttach(document, true);
        if (attach != null) {
            saveStickerToGallery(context, attach.toString(), MessageObject.isVideoSticker(document), document.mime_type, callback);
        }
    }

    public static void saveStickerToGallery(
            @Nullable Context context,
            @Nullable String path,
            boolean videoSticker,
            @Nullable String mimeType,
            @Nullable Utilities.Callback<Uri> callback
    ) {
        if (context == null || path == null || path.isEmpty()) {
            return;
        }
        File source = new File(path);
        if (!source.isFile()) {
            return;
        }
        executeSaveSticker(
                source,
                videoSticker,
                mimeType,
                Utilities.globalQueue::postRunnable,
                StickerMediaActions::transcodeBitmapToPng,
                (savePath, mediaType, saveMime) ->
                        MediaController.saveFile(savePath, context, mediaType, null, saveMime, callback)
        );
    }

    public static void executeSaveSticker(
            @Nullable File source,
            boolean videoSticker,
            @Nullable String mimeType,
            @NonNull Executor backgroundExecutor,
            @NonNull StaticStickerTranscoder transcoder,
            @NonNull GallerySaver gallerySaver
    ) {
        if (source == null || !source.isFile()) {
            return;
        }
        backgroundExecutor.execute(() -> {
            File pngOutput = null;
            try {
                if (videoSticker) {
                    gallerySaver.save(source.getPath(), 1, mimeType);
                    return;
                }
                pngOutput = resolveStaticStickerPngFile(source);
                boolean ok = transcoder.transcodeToPng(source, pngOutput);
                if (ok && pngOutput.isFile() && pngOutput.length() > 0L) {
                    gallerySaver.save(pngOutput.getPath(), 0, null);
                } else if (pngOutput.exists()) {
                    pngOutput.delete();
                }
            } catch (Exception e) {
                if (pngOutput != null && pngOutput.exists()) {
                    pngOutput.delete();
                }
                FileLog.e(e);
            }
        });
    }

    @NonNull
    public static File resolveStaticStickerPngFile(@NonNull File source) {
        String path = source.getPath();
        return new File(path.endsWith(".webp") ? path.substring(0, path.length() - 5) + ".png" : path + ".png");
    }

    private static boolean transcodeBitmapToPng(@NonNull File sourceFile, @NonNull File targetPng) throws Exception {
        Bitmap image = BitmapFactory.decodeFile(sourceFile.getPath());
        if (image == null) {
            return false;
        }
        try (FileOutputStream stream = new FileOutputStream(targetPng)) {
            return image.compress(Bitmap.CompressFormat.PNG, 100, stream);
        } finally {
            image.recycle();
        }
    }

    public static void addStickerToClipboard(
            int account,
            @Nullable TLRPC.Document document,
            @Nullable Runnable callback
    ) {
        if (document == null || MessageObject.isVideoSticker(document)) {
            return;
        }
        File file = FileLoader.getInstance(account).getPathToAttach(document, true);
        if (file != null && file.exists()) {
            ClipboardFileUtils.copyFileToClipboard(file, callback);
        }
    }
}
