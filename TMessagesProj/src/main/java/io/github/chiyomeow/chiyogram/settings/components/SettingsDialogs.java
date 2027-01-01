package io.github.chiyomeow.chiyogram.settings.components;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;

import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.Predicate;

import io.github.chiyomeow.chiyogram.ui.components.InputFeedback;
import io.github.chiyomeow.chiyogram.ui.dialogs.PopupBuilder;

/**
 * Shared selection and text-input dialogs for modern {@code UniversalFragment} settings screens.
 */
public final class SettingsDialogs {

    private SettingsDialogs() {
    }

    public static void showPopupSelector(
            View anchor,
            CharSequence[] options,
            int selectedIndex,
            IntConsumer onSelected
    ) {
        if (anchor == null || options == null || options.length == 0) {
            return;
        }
        PopupBuilder builder = new PopupBuilder(anchor);
        builder.setSelectedIndex(selectedIndex);
        builder.setItems(options, (index, text) -> {
            if (onSelected != null) {
                onSelected.accept(index);
            }
        });
        builder.show();
    }

    public static void showTextInputDialog(
            Context context,
            CharSequence title,
            @Nullable String currentValue,
            @Nullable String hint,
            Consumer<String> onConfirm
    ) {
        if (context == null) {
            return;
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle(title);

        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);

        EditTextBoldCursor editText = new EditTextBoldCursor(context);
        editText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        editText.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        editText.setHintTextColor(Theme.getColor(Theme.key_dialogTextHint));
        editText.setHeaderHintColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueHeader));
        editText.setSingleLine(true);
        editText.setFocusable(true);
        editText.setLineColors(
                Theme.getColor(Theme.key_windowBackgroundWhiteInputField),
                Theme.getColor(Theme.key_windowBackgroundWhiteInputFieldActivated),
                Theme.getColor(Theme.key_text_RedRegular)
        );
        editText.setCursorColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        editText.setCursorSize(dp(20));
        editText.setCursorWidth(1.5f);
        if (hint != null) {
            editText.setHint(hint);
        }
        if (currentValue != null) {
            editText.setText(currentValue);
            editText.setSelection(currentValue.length());
        }
        container.addView(editText, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, 36, Gravity.TOP | Gravity.LEFT, 24, 10, 24, 6));

        builder.setView(container);
        builder.setNegativeButton(getString(R.string.Cancel), null);
        builder.setPositiveButton(getString(R.string.OK), (dialog, which) -> {
            String text = editText.getText() != null ? editText.getText().toString() : "";
            if (onConfirm != null) {
                onConfirm.accept(text);
            }
        });

        AlertDialog dialog = builder.create();
        dialog.setOnShowListener(d -> AndroidUtilities.runOnUIThread(() -> {
            editText.requestFocus();
            AndroidUtilities.showKeyboard(editText);
        }, 100));
        dialog.show();
    }

    public static void showValidatedTextInputDialog(
            Context context,
            CharSequence title,
            @Nullable String currentValue,
            @Nullable String hint,
            Predicate<String> onConfirmOrReject
    ) {
        if (context == null) {
            return;
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle(title);

        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);

        EditTextBoldCursor editText = new EditTextBoldCursor(context);
        editText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        editText.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        editText.setHintTextColor(Theme.getColor(Theme.key_dialogTextHint));
        editText.setHeaderHintColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueHeader));
        editText.setSingleLine(true);
        editText.setFocusable(true);
        editText.setLineColors(
                Theme.getColor(Theme.key_windowBackgroundWhiteInputField),
                Theme.getColor(Theme.key_windowBackgroundWhiteInputFieldActivated),
                Theme.getColor(Theme.key_text_RedRegular)
        );
        editText.setCursorColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        editText.setCursorSize(dp(20));
        editText.setCursorWidth(1.5f);
        if (hint != null) {
            editText.setHint(hint);
        }
        if (currentValue != null) {
            editText.setText(currentValue);
            editText.setSelection(currentValue.length());
        }
        container.addView(editText, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, 36, Gravity.TOP | Gravity.LEFT, 24, 10, 24, 6));

        builder.setView(container);
        builder.setNegativeButton(getString(R.string.Cancel), null);
        builder.setPositiveButton(getString(R.string.OK), null);

        AlertDialog dialog = builder.create();
        dialog.setOnShowListener(d -> AndroidUtilities.runOnUIThread(() -> {
            editText.requestFocus();
            AndroidUtilities.showKeyboard(editText);
        }, 100));
        dialog.show();
        View okButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (okButton != null) {
            okButton.setOnClickListener(v -> {
                String text = editText.getText() != null ? editText.getText().toString() : "";
                if (onConfirmOrReject != null && !onConfirmOrReject.test(text)) {
                    InputFeedback.showInputError(editText);
                    return;
                }
                dialog.dismiss();
            });
        }
    }
}
