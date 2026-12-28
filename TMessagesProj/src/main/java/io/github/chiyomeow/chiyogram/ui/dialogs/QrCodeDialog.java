package io.github.chiyomeow.chiyogram.ui.dialogs;

import static org.telegram.messenger.LocaleController.getString;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.Environment;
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

    private QrCodeDialog() {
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
                        if (ctx.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                                != PackageManager.PERMISSION_GRANTED) {
                            getOwnerActivity(ctx).requestPermissions(
                                    new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, 4);
                            return;
                        }
                        File saveTo = new File(
                                Environment.getExternalStorageDirectory(),
                                Environment.DIRECTORY_PICTURES + "/share_" + text.hashCode() + ".jpg"
                        );
                        File parent = saveTo.getParentFile();
                        if (parent != null) {
                            parent.mkdirs();
                        }
                        try {
                            saveTo.createNewFile();
                            try (FileOutputStream out = new FileOutputStream(saveTo)) {
                                loadBitmapFromView(card).compress(Bitmap.CompressFormat.JPEG, 100, out);
                            }
                            AndroidUtilities.addMediaToGallery(saveTo.getPath());
                            AlertHelper.showToast(getString(R.string.PhotoSavedHint));
                        } catch (Throwable t) {
                            FileLog.e(t);
                            AlertHelper.showToast(t);
                        }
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

    private static Bitmap loadBitmapFromView(View v) {
        Bitmap b = Bitmap.createBitmap(v.getWidth(), v.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        v.layout(v.getLeft(), v.getTop(), v.getRight(), v.getBottom());
        v.draw(c);
        return b;
    }
}
