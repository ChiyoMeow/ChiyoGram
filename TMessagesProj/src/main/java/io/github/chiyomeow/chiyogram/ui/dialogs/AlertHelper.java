package io.github.chiyomeow.chiyogram.ui.dialogs;

import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.R;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.Components.AlertsCreator;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.LaunchActivity;

import java.util.function.Consumer;

import io.github.chiyomeow.chiyogram.ui.sheets.BottomSheetBuilder;

/**
 * Shared Java alert, toast, progress, and confirmation dialog helpers replacing legacy
 * {@code AlertUtil.kt}. Translation-specific error UI lives in
 * {@code features.translator.ui.TranslationErrorDialog}.
 */
public final class AlertHelper {

    private AlertHelper() {
    }

    public static void copyAndAlert(String text) {
        copyAndAlert(text, null);
    }

    public static void copyAndAlert(String text, @Nullable BaseFragment fragment) {
        if (AndroidUtilities.addToClipboard(text)) {
            BulletinFactory.of(fragment).createCopyBulletin(getString(R.string.TextCopied)).show();
        }
    }

    public static void copyLinkAndAlert(String text) {
        copyLinkAndAlert(text, null);
    }

    public static void copyLinkAndAlert(String text, @Nullable BaseFragment fragment) {
        AndroidUtilities.addToClipboard(text);
        BulletinFactory.of(fragment).createCopyBulletin(getString(R.string.LinkCopied)).show();
    }

    public static void call(String number) {
        try {
            Intent intent = new Intent(Intent.ACTION_DIAL, Uri.parse("tel:+" + number));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ApplicationLoader.applicationContext.startActivity(intent);
        } catch (Throwable t) {
            showToast(t);
        }
    }

    public static void showToast(Throwable e) {
        if (e == null) {
            showToast((String) null);
            return;
        }
        String message = e.getMessage();
        showToast(message != null ? message : e.getClass().getSimpleName());
    }

    public static void showToast(@Nullable TLRPC.TL_error e) {
        if (e == null) {
            return;
        }
        showToast(e.code + ": " + e.text);
    }

    public static void showToast(@Nullable String text) {
        AndroidUtilities.runOnUIThread(() -> {
            String displayText = (text != null && !text.trim().isEmpty()) ? text : "喵 !";
            Toast.makeText(
                    ApplicationLoader.applicationContext,
                    displayText,
                    Toast.LENGTH_LONG
            ).show();
        });
    }

    public static void showSimpleAlert(@Nullable Context ctx, Throwable error) {
        String message = error != null && error.getMessage() != null
                ? error.getMessage()
                : (error != null ? error.getClass().getSimpleName() : "");
        showSimpleAlert(ctx, null, message, null);
    }

    public static void showSimpleAlert(@Nullable Context ctx, String text) {
        showSimpleAlert(ctx, null, text, null);
    }

    public static void showSimpleAlert(
            @Nullable Context ctx,
            String text,
            @Nullable Consumer<AlertDialog.Builder> listener
    ) {
        showSimpleAlert(ctx, null, text, listener);
    }

    public static void showSimpleAlert(@Nullable Context ctx, @Nullable String title, String text) {
        showSimpleAlert(ctx, title, text, null);
    }

    public static void showSimpleAlert(
            @Nullable Context ctx,
            @Nullable String title,
            String text,
            @Nullable Consumer<AlertDialog.Builder> listener
    ) {
        AndroidUtilities.runOnUIThread(() -> {
            if (ctx == null) {
                return;
            }
            AlertDialog.Builder builder = new AlertDialog.Builder(ctx);
            builder.setTitle(title != null ? title : getString(R.string.NagramX));
            builder.setMessage(text);
            builder.setPositiveButton(getString(R.string.OK), (dialog, which) -> {
                Runnable dismiss = builder.getDismissRunnable();
                if (dismiss != null) {
                    dismiss.run();
                }
                if (listener != null) {
                    listener.accept(builder);
                }
            });
            builder.show();
        });
    }

    public static void showCopyAlert(Context ctx, String text) {
        AndroidUtilities.runOnUIThread(() -> {
            if (ctx == null) {
                return;
            }
            AlertDialog.Builder builder = new AlertDialog.Builder(ctx);
            builder.setTitle(getString(R.string.Translate));
            builder.setMessage(text);
            builder.setNegativeButton(getString(R.string.Copy), (dialog, which) -> {
                AndroidUtilities.addToClipboard(text);
                if (AndroidUtilities.shouldShowClipboardToast()) {
                    showToast(getString(R.string.TextCopied));
                }
                Runnable dismiss = builder.getDismissRunnable();
                if (dismiss != null) {
                    dismiss.run();
                }
            });
            builder.setPositiveButton(getString(R.string.OK), (dialog, which) -> {
                Runnable dismiss = builder.getDismissRunnable();
                if (dismiss != null) {
                    dismiss.run();
                }
            });
            builder.show();
        });
    }

    public static AlertDialog showProgress(Context ctx) {
        return showProgress(ctx, getString(R.string.Loading));
    }

    public static AlertDialog showProgress(Context ctx, String text) {
        AlertDialog.Builder builder = new AlertDialog.Builder(ctx, AlertDialog.ALERT_TYPE_MESSAGE);
        builder.setMessage(text);
        return builder.create();
    }

    public static void showConfirm(
            Context ctx,
            String title,
            int icon,
            String button,
            boolean red,
            Runnable listener
    ) {
        showConfirm(ctx, title, null, icon, button, red, listener);
    }

    public static void showConfirm(
            Context ctx,
            String title,
            @Nullable String text,
            int icon,
            String button,
            boolean red,
            Runnable listener
    ) {
        AndroidUtilities.runOnUIThread(() -> {
            if (ctx == null) {
                return;
            }
            BottomSheetBuilder builder = new BottomSheetBuilder(ctx);
            if (text != null) {
                builder.addTitle(title, text);
            } else {
                builder.addTitle(title);
            }
            builder.addItem(button, icon, red, (itemView) -> {
                if (listener != null) {
                    listener.run();
                }
            });
            builder.addCancelItem();
            builder.show();
        });
    }

    public static void showErrorDialog(@Nullable Throwable error) {
        if (error == null) {
            return;
        }
        showErrorDialog(error.getLocalizedMessage());
    }

    public static void showErrorDialog(@Nullable String message) {
        BaseFragment fragment = LaunchActivity.getSafeLastFragment();
        if (!BulletinFactory.canShowBulletin(fragment) || message == null) {
            return;
        }
        AndroidUtilities.runOnUIThread(() -> {
            if (message.length() > 45) {
                AlertsCreator.showSimpleAlert(fragment, getString(R.string.ErrorOccurred), message);
            } else {
                BulletinFactory.of(fragment).createSimpleBulletin(R.raw.error, message).show();
            }
        });
    }
}
