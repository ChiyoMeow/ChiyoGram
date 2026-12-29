package io.github.chiyomeow.chiyogram.ui.components;

import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.BotWebViewVibrationEffect;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.LaunchActivity;

/**
 * Shared input-validation visual and haptic feedback helpers.
 *
 * <p>Callers supply whether haptics are enabled so the shared {@code ui} layer never reads
 * feature configuration directly.
 */
public final class InputFeedback {

    private InputFeedback() {
    }

    public static void showInputError(@Nullable View view) {
        if (view != null) {
            AndroidUtilities.shakeViewSpring(view, -6);
        }
        BotWebViewVibrationEffect.APP_ERROR.vibrate();
    }

    public static void disableHapticFeedback(@Nullable View view) {
        if (view == null) {
            return;
        }
        view.setHapticFeedbackEnabled(false);
        if (view instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                disableHapticFeedback(group.getChildAt(i));
            }
        }
    }

    public static void performHapticFeedback(boolean hapticsEnabled) {
        if (!hapticsEnabled) {
            return;
        }
        try {
            BaseFragment fragment = LaunchActivity.getSafeLastFragment();
            if (fragment != null && fragment.getFragmentView() != null) {
                fragment.getFragmentView().performHapticFeedback(
                        HapticFeedbackConstants.LONG_PRESS,
                        HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING
                );
            }
        } catch (Exception ignored) {
        }
    }
}
