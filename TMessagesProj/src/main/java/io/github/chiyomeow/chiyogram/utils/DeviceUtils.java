package io.github.chiyomeow.chiyogram.utils;

import static android.view.Display.DEFAULT_DISPLAY;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.provider.Settings;
import android.view.Display;

import androidx.annotation.RequiresApi;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.BuildConfig;
import org.telegram.messenger.BuildVars;

import java.util.Locale;

/**
 * Device display, navigation-mode, build-version, and diagnostic log helpers extracted from
 * legacy {@code AndroidUtil}.
 */
public final class DeviceUtils {

    private DeviceUtils() {
    }

    public static void toggleLogs() {
        BuildVars.LOGS_ENABLED = BuildVars.DEBUG_VERSION = !BuildVars.LOGS_ENABLED;
        SharedPreferences sharedPreferences = ApplicationLoader.applicationContext
                .getSharedPreferences("systemConfig", Context.MODE_PRIVATE);
        sharedPreferences.edit().putBoolean("logsEnabled", BuildVars.LOGS_ENABLED).apply();
    }

    @SuppressWarnings("ConstantValue")
    public static String getVersionText() {
        return "ChiyoGram v" + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ") "
                + Build.SUPPORTED_ABIS[0].toLowerCase(Locale.ROOT) + " " + BuildConfig.BUILD_TYPE
                + (BuildVars.LOGS_ENABLED ? " " + BuildConfig.BUILD_TIMESTAMP : "");
    }

    /**
     * Returns {@code true} when Android's 3-button / 2-button / gesture navigation mode is set to
     * full gesture navigation ({@code mode == 2}).
     */
    public static boolean isGestureNavigation(Context context) {
        if (context == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return false;
        }
        try {
            int mode = Settings.Secure.getInt(context.getContentResolver(), "navigation_mode", 0);
            return mode == 2;
        } catch (Throwable ignore) {
            try {
                return isEdgeToEdgeEnabled(context) == 2;
            } catch (Throwable ignored) {
            }
            return false;
        }
    }

    public static int isEdgeToEdgeEnabled(Context context) {
        if (context == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return 0;
        }
        Resources resources = context.getResources();
        int resourceId = resources.getIdentifier("config_navBarInteractionMode", "integer", "android");
        if (resourceId > 0) {
            return resources.getInteger(resourceId);
        }
        return 0;
    }

    public static boolean isScreenHDR() {
        try {
            DisplayManager displayManager = (DisplayManager) ApplicationLoader.applicationContext
                    .getSystemService(Context.DISPLAY_SERVICE);
            Display display = displayManager != null ? displayManager.getDisplay(DEFAULT_DISPLAY) : null;
            return display != null && display.isHdr();
        } catch (Throwable ignore) {
            return false;
        }
    }

    @RequiresApi(34)
    public static boolean hasGainmap(Bitmap bitmap) {
        if (bitmap == null || bitmap.isRecycled()) {
            return false;
        }
        return bitmap.hasGainmap();
    }
}
