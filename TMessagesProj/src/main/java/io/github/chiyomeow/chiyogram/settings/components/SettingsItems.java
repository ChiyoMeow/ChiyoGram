package io.github.chiyomeow.chiyogram.settings.components;

import android.view.View;

import androidx.annotation.Nullable;

import org.telegram.ui.Components.UItem;

/**
 * Thin factory helpers mapping common ChiyoGram settings row patterns directly onto
 * Telegram Core {@link UItem}s without introducing a parallel widget abstraction.
 */
public final class SettingsItems {

    private SettingsItems() {
    }

    public static UItem header(CharSequence title) {
        return UItem.asHeader(title);
    }

    public static UItem shadow(@Nullable CharSequence infoText) {
        return UItem.asShadow(infoText);
    }

    public static UItem toggle(int id, CharSequence title, boolean checked) {
        return UItem.asCheck(id, title).setChecked(checked);
    }

    public static UItem toggleWithSubtitle(int id, CharSequence title, CharSequence subtitle, boolean checked) {
        return UItem.asButtonCheck(id, title, subtitle).setChecked(checked);
    }

    public static UItem select(int id, CharSequence title, CharSequence currentValue) {
        return UItem.asButton(id, title, currentValue);
    }

    public static UItem textValue(int id, CharSequence title, @Nullable CharSequence value) {
        return value == null ? UItem.asButton(id, title) : UItem.asButton(id, title, value);
    }

    public static UItem action(int id, int iconResId, CharSequence title) {
        return UItem.asButton(id, iconResId, title);
    }

    public static UItem custom(int id, View view) {
        return UItem.asCustom(id, view);
    }

    public static UItem customShadow(int id, View view) {
        return UItem.asCustomShadow(id, view);
    }
}
