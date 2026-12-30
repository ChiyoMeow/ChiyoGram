package io.github.chiyomeow.chiyogram.features.media;

import static org.telegram.messenger.LocaleController.getString;

import android.graphics.Bitmap;
import android.view.View;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.R;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AnimatedFileDrawable;
import org.telegram.ui.Components.BulletinFactory;

import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.Supplier;

import io.github.chiyomeow.chiyogram.utils.ClipboardFileUtils;

/**
 * Extracts and copies video frames to the Android clipboard, extracted from legacy
 * {@code MessageHelper}.
 */
public final class VideoFrameClipboardHelper {

    public interface FrameWriter {
        boolean writePng(@NonNull File targetFile) throws Exception;
    }

    private VideoFrameClipboardHelper() {
    }

    public static void copyVideoFrameToClipboard(
            @Nullable File videoFile,
            long positionMs,
            @Nullable View bulletinContainer,
            @Nullable Theme.ResourcesProvider resourcesProvider,
            @Nullable Runnable fallbackAction
    ) {
        executeCopyVideoFrame(
                videoFile,
                () -> videoFile != null && videoFile.exists() ? createVideoFrameBitmap(videoFile, positionMs) : null,
                Utilities.globalQueue::postRunnable,
                AndroidUtilities::runOnUIThread,
                bitmap -> saveFrameBitmapToClipboard(bitmap, bulletinContainer, resourcesProvider),
                fallbackAction
        );
    }

    public static <B> void executeCopyVideoFrame(
            @Nullable File videoFile,
            @NonNull Supplier<B> frameExtractor,
            @NonNull Executor backgroundExecutor,
            @NonNull Executor uiExecutor,
            @NonNull Consumer<B> onFrameExtracted,
            @Nullable Runnable fallbackAction
    ) {
        backgroundExecutor.execute(() -> {
            B frame = null;
            if (videoFile != null && videoFile.isFile()) {
                frame = frameExtractor.get();
            }
            if (frame == null) {
                if (fallbackAction != null) {
                    uiExecutor.execute(fallbackAction);
                }
                return;
            }
            onFrameExtracted.accept(frame);
        });
    }

    @Nullable
    public static Bitmap createVideoFrameBitmap(@NonNull File videoFile, long positionMs) {
        Bitmap bitmap = null;
        AnimatedFileDrawable fileDrawable = null;
        try {
            fileDrawable = new AnimatedFileDrawable(videoFile, true, 0, 0, null, null, null, 0, 0, true, null);
            bitmap = fileDrawable.getFrameAtTime(positionMs, true);
        } catch (Exception e) {
            FileLog.e(e);
        } finally {
            if (fileDrawable != null) {
                fileDrawable.recycle();
            }
        }
        if (bitmap == null) {
            bitmap = SendMessagesHelper.createVideoThumbnailAtTime(videoFile.getAbsolutePath(), positionMs * 1000);
        }
        return bitmap;
    }

    public static void saveFrameBitmapToClipboard(
            @Nullable Bitmap bitmap,
            @Nullable View bulletinContainer,
            @Nullable Theme.ResourcesProvider resourcesProvider
    ) {
        if (bitmap == null) {
            return;
        }
        executeSaveFrame(
                () -> FileLoader.getDirectory(FileLoader.MEDIA_DIR_CACHE),
                targetFile -> {
                    try (FileOutputStream fos = new FileOutputStream(targetFile)) {
                        return bitmap.compress(Bitmap.CompressFormat.PNG, 100, fos);
                    }
                },
                () -> {
                    try {
                        bitmap.recycle();
                    } catch (Exception ignore) {
                    }
                },
                Utilities.globalQueue::postRunnable,
                AndroidUtilities::runOnUIThread,
                savedFile -> {
                    Runnable callback = null;
                    if (bulletinContainer instanceof FrameLayout container) {
                        callback = () -> BulletinFactory.of(container, resourcesProvider)
                                .createCopyBulletin(getString(R.string.PhotoCopied))
                                .show();
                    }
                    ClipboardFileUtils.copyFileToClipboard(savedFile, callback);
                }
        );
    }

    public static void executeSaveFrame(
            @NonNull Supplier<File> cacheDirSupplier,
            @NonNull FrameWriter writer,
            @NonNull Runnable recycler,
            @NonNull Executor backgroundExecutor,
            @NonNull Executor uiExecutor,
            @NonNull Consumer<File> onSavedOnUi
    ) {
        backgroundExecutor.execute(() -> {
            File tempFile = null;
            boolean saved = false;
            try {
                File cacheDir = cacheDirSupplier.get();
                if (cacheDir != null) {
                    tempFile = new File(cacheDir, "frame_" + System.currentTimeMillis() + ".png");
                    saved = writer.writePng(tempFile);
                }
            } catch (Exception e) {
                FileLog.e(e);
            } finally {
                recycler.run();
            }
            if (!saved) {
                if (tempFile != null) {
                    try {
                        if (!tempFile.delete()) {
                            tempFile.deleteOnExit();
                        }
                    } catch (Exception ignore) {
                    }
                }
                return;
            }
            final File finalTempFile = tempFile;
            uiExecutor.execute(() -> onSavedOnUi.accept(finalTempFile));
        });
    }
}
