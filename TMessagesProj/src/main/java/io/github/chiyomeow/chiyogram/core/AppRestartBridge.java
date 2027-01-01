package io.github.chiyomeow.chiyogram.core;

import android.content.Context;
import android.content.Intent;

import androidx.annotation.Nullable;

import org.telegram.ui.LaunchActivity;

import io.github.chiyomeow.chiyogram.core.process.AppRestartActivity;

/**
 * Coordinates cold process restarts for ChiyoGram settings and features, defaulting directly to
 * {@link AppRestartActivity} on the isolated {@code :chiyogram_restart} process while remaining
 * overrideable for tests.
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
        AppRestartActivity.triggerRebirth(context, new Intent(context, LaunchActivity.class));
    }
}
