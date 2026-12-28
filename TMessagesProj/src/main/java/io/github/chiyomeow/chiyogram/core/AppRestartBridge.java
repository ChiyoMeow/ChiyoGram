package io.github.chiyomeow.chiyogram.core;

import android.content.Context;
import android.content.Intent;

import androidx.annotation.Nullable;

import org.telegram.ui.LaunchActivity;

/**
 * Decouples modern ChiyoGram layers (such as {@code settings/*}) from legacy
 * {@code tw.nekomimi.nekogram.helpers.AppRestartHelper} while keeping the
 * {@code AndroidManifest.xml} {@code :nagramx} restart process untouched until Phase 6.
 */
public final class AppRestartBridge {

    @FunctionalInterface
    public interface RestartHandler {
        void restart(Context context);
    }

    private static volatile RestartHandler handler;

    private AppRestartBridge() {
    }

    public static void setHandler(@Nullable RestartHandler restartHandler) {
        handler = restartHandler;
    }

    public static void requestRestart(@Nullable Context context) {
        if (context == null) {
            return;
        }
        RestartHandler current = handler;
        if (current != null) {
            current.restart(context);
            return;
        }
        Intent intent = new Intent(context, LaunchActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        context.startActivity(intent);
    }
}
