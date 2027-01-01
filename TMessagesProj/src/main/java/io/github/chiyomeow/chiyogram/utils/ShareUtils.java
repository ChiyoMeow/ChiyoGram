package io.github.chiyomeow.chiyogram.utils;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import androidx.annotation.Nullable;
import androidx.core.content.FileProvider;

import org.telegram.messenger.BuildConfig;
import org.telegram.ui.LaunchActivity;

import java.io.File;

/**
 * Pure-Java file sharing helper via Telegram's internal share activity, replacing {@code ShareUtil.kt}.
 */
public final class ShareUtils {

    private ShareUtils() {
    }

    public static void shareFile(Context ctx, File fileToShare) {
        shareFile(ctx, fileToShare, "");
    }

    public static void shareFile(Context ctx, File fileToShare, @Nullable String caption) {
        Uri uri = FileProvider.getUriForFile(ctx, BuildConfig.APPLICATION_ID + ".provider", fileToShare);
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        intent.setType("message/rfc822");
        intent.putExtra(Intent.EXTRA_EMAIL, "");
        if (caption != null && !caption.trim().isEmpty()) {
            intent.putExtra(Intent.EXTRA_SUBJECT, caption);
        }
        intent.putExtra(Intent.EXTRA_STREAM, uri);
        intent.setClass(ctx, LaunchActivity.class);
        ctx.startActivity(intent);
    }
}
