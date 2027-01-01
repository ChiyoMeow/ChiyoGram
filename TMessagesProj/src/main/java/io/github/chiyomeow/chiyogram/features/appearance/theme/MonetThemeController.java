package io.github.chiyomeow.chiyogram.features.appearance.theme;

import static org.telegram.ui.Components.Switch.SWITCH_STYLE_MD3;

import android.os.Build;

import androidx.annotation.RequiresApi;

import org.telegram.messenger.NotificationCenter;
import org.telegram.ui.ActionBar.Theme;

import io.github.chiyomeow.chiyogram.ui.theme.MonetColors;

/**
 * Coordinates Monet (Material You) theme policy checks and live system-accent refresh
 * against {@link ThemeConfig} and Telegram's active {@link Theme}.
 */
@RequiresApi(api = Build.VERSION_CODES.S)
public final class MonetThemeController {

    private static int lastMonetColor = 0;

    private MonetThemeController() {
    }

    public static boolean useMonetMd3Colors() {
        return ThemeConfig.getSwitchStyle() == SWITCH_STYLE_MD3
                && Theme.getActiveTheme() != null
                && Theme.getActiveTheme().isMonet();
    }

    /**
     * Refreshes the active Monet theme if the system wallpaper accent color changed.
     * Called from {@code LaunchActivity.onResume()}.
     */
    public static void refreshMonetThemeIfChanged() {
        Theme.ThemeInfo activeTheme = Theme.getActiveTheme();
        if (activeTheme == null || !activeTheme.isMonet()) {
            lastMonetColor = 0;
            return;
        }

        int currentColor = MonetColors.getColor("a1_600");

        if (lastMonetColor == 0) {
            lastMonetColor = currentColor;
            return;
        }

        if (lastMonetColor == currentColor) {
            return;
        }

        boolean isNight = Theme.isCurrentThemeNight();
        Theme.applyTheme(activeTheme, isNight);
        NotificationCenter.getGlobalInstance().postNotificationName(
                NotificationCenter.needSetDayNightTheme, activeTheme, isNight, null, -1
        );

        lastMonetColor = currentColor;
    }
}
