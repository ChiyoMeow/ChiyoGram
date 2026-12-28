package io.github.chiyomeow.chiyogram.ui.components;

import android.view.View;

import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.BotWebViewVibrationEffect;

/**
 * Shared input-validation visual and haptic feedback helpers.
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
}
