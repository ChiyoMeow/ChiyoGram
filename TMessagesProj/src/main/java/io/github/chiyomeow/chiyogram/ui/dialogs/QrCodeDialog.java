package io.github.chiyomeow.chiyogram.ui.dialogs;

import static org.telegram.messenger.LocaleController.getString;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.ImageView;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.EncodeHintType;
import com.google.zxing.NotFoundException;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.WriterException;
import com.google.zxing.common.GlobalHistogramBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.R;
import org.telegram.messenger.TelegramQRCodeWriter;
import org.telegram.messenger.browser.Browser;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

import io.github.chiyomeow.chiyogram.ui.sheets.BottomSheetBuilder;

/**
 * Shared QR code display, decoding, link action sheet, and Activity context unwrapping helpers.
 * Extracted from legacy {@code ProxyUtil.kt}.
 */
public final class QrCodeDialog {

    private static final int DEFAULT_QR_SIZE = 768;
    private static final int LEGACY_STORAGE_PERMISSION_MAX_SDK = Build.VERSION_CODES.P;

    private QrCodeDialog() {
    }

    static boolean requiresLegacyWriteStoragePermission(int sdkInt) {
        return sdkInt <= LEGACY_STORAGE_PERMISSION_MAX_SDK;
    }

    static String buildQrFileName(@Nullable String text) {
        int hash = text != null ? text.hashCode() : 0;
        long unsignedHash = hash & 0xFFFFFFFFL;
        return "share_" + unsignedHash + ".jpg";
    }

    public static Activity getOwnerActivity(Context ctx) {
        if (ctx instanceof Activity activity) {
            return activity;
        }
        if (ctx instanceof ContextWrapper wrapper) {
            return getOwnerActivity(wrapper.getBaseContext());
        }
        throw new IllegalStateException("Unable to cast " + ctx.getClass().getName() + " to Activity");
    }

    public static AlertDialog showQrDialog(Context ctx, String text) {
        return showQrDialog(ctx, text, null);
    }

    public static AlertDialog showQrDialog(
            Context ctx,
            String text,
            @Nullable Function<Integer, Bitmap> icon
    ) {
        Bitmap code = createQRCode(text, DEFAULT_QR_SIZE, icon);
        ctx.setTheme(R.style.Theme_TMessages);

        LinearLayout outer = new LinearLayout(ctx);
        outer.setGravity(Gravity.CENTER);
        outer.setBackgroundColor(Color.TRANSPARENT);

        LinearLayout card = new LinearLayout(ctx);
        card.setGravity(Gravity.CENTER);
        card.setBackgroundColor(Color.WHITE);
        int padding = AndroidUtilities.dp(16f);
        card.setPadding(padding, padding, padding, padding);

        int width = AndroidUtilities.dp(260f);
        ImageView imageView = new ImageView(ctx);
        imageView.setImageBitmap(code);
        imageView.setScaleType(ImageView.ScaleType.FIT_XY);
        imageView.setOnLongClickListener(v -> {
            BottomSheetBuilder builder = new BottomSheetBuilder(ctx);
            builder.addItems(
                    new CharSequence[]{
                            getString(R.string.SaveToGallery),
                            getString(R.string.Cancel)
                    },
                    new int[]{
                            R.drawable.msg_gallery,
                            R.drawable.msg_cancel
                    },
                    (index, itemText, cell) -> {
                        if (index != 0) {
                            return;
                        }
                        saveQrCardToGallery(ctx, text, card);
                    }
            );
            builder.show();
            return true;
        });

        card.addView(imageView, new LinearLayout.LayoutParams(width, width));
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        cardParams.gravity = Gravity.CENTER;
        outer.addView(card, cardParams);

        AlertDialog dialog = new AlertDialog.Builder(ctx).setView(outer).create();
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
        }
        return dialog;
    }

    private static void saveQrCardToGallery(Context ctx, String text, View card) {
        if (requiresLegacyWriteStoragePermission(Build.VERSION.SDK_INT)
                && ctx.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            getOwnerActivity(ctx).requestPermissions(
                    new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, 4);
            return;
        }
        Bitmap bitmap = loadBitmapFromView(card);
        if (bitmap == null) {
            AlertHelper.showToast(getString(R.string.ErrorOccurred));
            return;
        }
        String fileName = buildQrFileName(text);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                saveBitmapViaMediaStore(ctx, bitmap, fileName);
            } else {
                saveBitmapLegacyPictures(bitmap, fileName);
            }
            AlertHelper.showToast(getString(R.string.PhotoSavedHint));
        } catch (Throwable t) {
            FileLog.e(t);
            AlertHelper.showToast(t);
        } finally {
            bitmap.recycle();
        }
    }

    private static void saveBitmapViaMediaStore(Context ctx, Bitmap bitmap, String fileName) throws IOException {
        ContentResolver resolver = ctx.getContentResolver();
        ContentValues values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, fileName);
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
        values.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES);
        values.put(MediaStore.Images.Media.IS_PENDING, 1);

        Uri uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
        if (uri == null) {
            throw new IOException("Failed to create MediaStore image entry");
        }
        boolean committed = false;
        try (OutputStream out = resolver.openOutputStream(uri)) {
            if (out == null) {
                throw new IOException("Failed to open MediaStore output stream");
            }
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 100, out)) {
                throw new IOException("Failed to compress QR bitmap");
            }
            ContentValues done = new ContentValues();
            done.put(MediaStore.Images.Media.IS_PENDING, 0);
            resolver.update(uri, done, null, null);
            committed = true;
        } finally {
            if (!committed) {
                try {
                    resolver.delete(uri, null, null);
                } catch (Throwable ignored) {
                }
            }
        }
    }

    @SuppressWarnings("deprecation")
    private static void saveBitmapLegacyPictures(Bitmap bitmap, String fileName) throws IOException {
        File picturesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES);
        if (!picturesDir.exists() && !picturesDir.mkdirs() && !picturesDir.isDirectory()) {
            throw new IOException("Failed to create Pictures directory");
        }
        File saveTo = new File(picturesDir, fileName);
        try (FileOutputStream out = new FileOutputStream(saveTo)) {
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 100, out)) {
                throw new IOException("Failed to compress QR bitmap");
            }
        }
        AndroidUtilities.addMediaToGallery(saveTo.getPath());
    }

    public static Bitmap createQRCode(String text, int size, @Nullable Function<Integer, Bitmap> icon) {
        try {
            Map<EncodeHintType, Object> hints = new HashMap<>();
            hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M);
            return new TelegramQRCodeWriter().encode(
                    text, BarcodeFormat.QR_CODE, size, size, hints, null, null, icon);
        } catch (WriterException e) {
            FileLog.e(e);
            return Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        }
    }

    public static void tryReadQR(Activity ctx, Bitmap bitmap) {
        int[] intArray = new int[bitmap.getWidth() * bitmap.getHeight()];
        bitmap.getPixels(intArray, 0, bitmap.getWidth(), 0, 0, bitmap.getWidth(), bitmap.getHeight());
        RGBLuminanceSource source = new RGBLuminanceSource(bitmap.getWidth(), bitmap.getHeight(), intArray);
        Map<DecodeHintType, Object> hints = Collections.singletonMap(DecodeHintType.TRY_HARDER, Boolean.TRUE);
        QRCodeReader reader = new QRCodeReader();
        try {
            Result result;
            try {
                result = reader.decode(new BinaryBitmap(new GlobalHistogramBinarizer(source)), hints);
            } catch (NotFoundException e) {
                result = reader.decode(new BinaryBitmap(new GlobalHistogramBinarizer(source.invert())), hints);
            }
            showLinkAlert(ctx, result.getText(), true);
        } catch (Throwable ignored) {
            AlertHelper.showToast(getString(R.string.NoQrFound));
        }
    }

    public static void showLinkAlert(Activity ctx, String text) {
        showLinkAlert(ctx, text, true);
    }

    public static void showLinkAlert(Activity ctx, String text, boolean tryInternal) {
        if (tryInternal) {
            try {
                if (Browser.isInternalUrl(text, new boolean[]{false})) {
                    Browser.openUrl(ctx, text);
                    return;
                }
            } catch (Throwable ignored) {
            }
        }

        BottomSheetBuilder builder = new BottomSheetBuilder(ctx);
        builder.addTitle(text);
        builder.addItems(
                new CharSequence[]{
                        getString(R.string.Open),
                        getString(R.string.Copy),
                        getString(R.string.ShareQRCode)
                },
                new int[]{
                        R.drawable.web_browser,
                        R.drawable.msg_copy,
                        R.drawable.msg_qrcode
                },
                (which, itemText, cell) -> {
                    if (which == 0) {
                        Browser.openUrl(ctx, text);
                    } else if (which == 1) {
                        AndroidUtilities.addToClipboard(text);
                        AlertHelper.showToast(getString(R.string.LinkCopied));
                    } else {
                        showQrDialog(ctx, text);
                    }
                }
        );
        builder.show();
    }

    @Nullable
    private static Bitmap loadBitmapFromView(View v) {
        int width = v.getWidth();
        int height = v.getHeight();
        if (width <= 0 || height <= 0) {
            return null;
        }
        Bitmap b = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        v.layout(v.getLeft(), v.getTop(), v.getRight(), v.getBottom());
        v.draw(c);
        return b;
    }
}
