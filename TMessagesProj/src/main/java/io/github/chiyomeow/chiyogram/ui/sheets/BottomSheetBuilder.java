package io.github.chiyomeow.chiyogram.ui.sheets;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.content.DialogInterface;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.RadioButtonCell;
import org.telegram.ui.Cells.TextCell;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;

import java.util.ArrayList;
import java.util.LinkedList;
import java.util.List;

/**
 * Pure-Java builder for scrollable Telegram {@link BottomSheet} dialogs supporting
 * headers, action rows, checkboxes/switches, radio groups, text inputs, and action buttons.
 */
public class BottomSheetBuilder {

    @FunctionalInterface
    public interface OnCheckChangeListener {
        void onCheckChanged(TextCheckCell cell, boolean isChecked);
    }

    @FunctionalInterface
    public interface OnCheckItemsChangeListener {
        void onCheckChanged(int index, String text, TextCheckCell cell, boolean isChecked);
    }

    @FunctionalInterface
    public interface CheckValueProvider {
        boolean isChecked(int index);
    }

    @FunctionalInterface
    public interface ValueTextProvider {
        @Nullable
        String getValueText(int index);
    }

    @FunctionalInterface
    public interface OnRadioClickListener {
        void onRadioClick(RadioButtonCell cell);
    }

    @FunctionalInterface
    public interface OnButtonClickListener {
        void onButtonClick(TextView button);
    }

    @FunctionalInterface
    public interface OnItemClickListener {
        void onItemClick(TextCell cell);
    }

    @FunctionalInterface
    public interface OnItemsClickListener {
        void onItemClick(int index, CharSequence text, TextCell cell);
    }

    /**
     * Explicit horizontal button-bar ordering for LTR vs RTL (required because the app manifest
     * declares {@code android:supportsRtl="false"} and Telegram mirrors layouts via
     * {@link LocaleController#isRTL}).
     */
    public enum ActionBarOrder {
        /** LTR: [leading (left=true)] — [spacer] — [trailing (left=false)]. */
        LEADING_LEFT_TRAILING_RIGHT,
        /** RTL: [trailing (left=false)] — [spacer] — [leading (left=true)]. */
        TRAILING_LEFT_LEADING_RIGHT
    }

    public static ActionBarOrder resolveActionBarOrder(boolean isRtl) {
        return isRtl
                ? ActionBarOrder.TRAILING_LEFT_LEADING_RIGHT
                : ActionBarOrder.LEADING_LEFT_TRAILING_RIGHT;
    }

    public static int resolveButtonInsertIndex(int currentCount, boolean isRtl) {
        return isRtl ? 0 : Math.max(0, currentCount);
    }

    private final Context ctx;
    private final int bgColor;
    private final BottomSheet.Builder builder;
    private final LinearLayout rootView;
    private final boolean isRtl;
    private final int rtlGravity;

    @Nullable
    private DialogInterface.OnShowListener onShowListener;
    @Nullable
    private LinearLayout buttonsView;
    @Nullable
    private LinearLayout leadingButtonsView;
    @Nullable
    private LinearLayout trailingButtonsView;
    @Nullable
    private LinkedList<RadioButtonCell> radioButtonGroup;

    public BottomSheetBuilder(Context ctx) {
        this(ctx, true);
    }

    public BottomSheetBuilder(Context ctx, boolean needFocus) {
        this(ctx, needFocus, Theme.getColor(Theme.key_dialogBackground));
    }

    public BottomSheetBuilder(Context ctx, boolean needFocus, int bgColor) {
        this.ctx = ctx;
        this.bgColor = bgColor;
        this.builder = new BottomSheet.Builder(ctx, needFocus);
        this.isRtl = LocaleController.isRTL;
        this.rtlGravity = isRtl ? Gravity.RIGHT : Gravity.LEFT;

        this.rootView = new LinearLayout(ctx);
        this.rootView.setOrientation(LinearLayout.VERTICAL);

        ScrollView scrollView = new ScrollView(ctx);
        scrollView.addView(this.rootView);
        scrollView.setFillViewport(true);
        scrollView.setVerticalScrollBarEnabled(false);

        LinearLayout container = new LinearLayout(ctx);
        container.addView(scrollView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
        ));
        this.builder.setCustomView(container);
    }

    private LinearLayout getButtonsView() {
        if (buttonsView == null) {
            buttonsView = new LinearLayout(ctx);
            buttonsView.setOrientation(LinearLayout.HORIZONTAL);
            buttonsView.setGravity(Gravity.CENTER_VERTICAL);
            buttonsView.setBackgroundColor(bgColor);

            leadingButtonsView = new LinearLayout(ctx);
            leadingButtonsView.setOrientation(LinearLayout.HORIZONTAL);

            trailingButtonsView = new LinearLayout(ctx);
            trailingButtonsView.setOrientation(LinearLayout.HORIZONTAL);

            View spacer = new View(ctx);
            LinearLayout.LayoutParams spacerParams = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
            LinearLayout.LayoutParams groupParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT);

            if (resolveActionBarOrder(isRtl) == ActionBarOrder.TRAILING_LEFT_LEADING_RIGHT) {
                buttonsView.addView(trailingButtonsView, groupParams);
                buttonsView.addView(spacer, spacerParams);
                buttonsView.addView(leadingButtonsView, groupParams);
            } else {
                buttonsView.addView(leadingButtonsView, groupParams);
                buttonsView.addView(spacer, spacerParams);
                buttonsView.addView(trailingButtonsView, groupParams);
            }

            rootView.addView(buttonsView, LayoutHelper.createLinear(
                    LayoutHelper.MATCH_PARENT, 50));
        }
        return buttonsView;
    }

    private LinkedList<RadioButtonCell> getRadioButtonGroup() {
        if (radioButtonGroup == null) {
            radioButtonGroup = new LinkedList<>();
        }
        return radioButtonGroup;
    }

    public SheetHeaderCell addTitle(CharSequence title) {
        return addTitle(title, false, null);
    }

    public SheetHeaderCell addTitle(CharSequence title, boolean bigTitle) {
        return addTitle(title, bigTitle, null);
    }

    public SheetHeaderCell addTitle(CharSequence title, CharSequence subTitle) {
        return addTitle(title, true, subTitle);
    }

    public SheetHeaderCell addTitle(CharSequence title, boolean bigTitle, @Nullable CharSequence subTitle) {
        SheetHeaderCell headerCell = new SheetHeaderCell(ctx, Theme.key_dialogTextBlue2, 23, 15, 0, false, null);
        headerCell.setBigTitle(bigTitle);
        headerCell.setText(title instanceof String ? AndroidUtilities.replaceTags((String) title) : title);
        if (subTitle != null) {
            headerCell.setText2(subTitle);
        }
        LinearLayout.LayoutParams params = LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT);
        params.bottomMargin = dp(8f);
        rootView.addView(headerCell, params);
        return headerCell;
    }

    public TextCheckCell addCheckItem(String text, boolean value, @Nullable OnCheckChangeListener listener) {
        return addCheckItem(text, value, false, null, listener);
    }

    public TextCheckCell addCheckItem(String text, boolean value, boolean isSwitch, @Nullable OnCheckChangeListener listener) {
        return addCheckItem(text, value, isSwitch, null, listener);
    }

    public TextCheckCell addCheckItem(
            String text,
            boolean value,
            boolean isSwitch,
            @Nullable String valueText,
            @Nullable OnCheckChangeListener listener
    ) {
        TextCheckCell checkBoxCell = new TextCheckCell(ctx, 21, !isSwitch);
        checkBoxCell.setBackground(Theme.getSelectorDrawable(false));
        checkBoxCell.setMinimumHeight(dp(50f));

        if (valueText == null) {
            checkBoxCell.setTextAndCheck(text, value, true);
        } else {
            checkBoxCell.setTextAndValueAndCheck(text, valueText, value, true, true);
        }

        rootView.addView(checkBoxCell, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        checkBoxCell.setOnClickListener(v -> {
            boolean target = !checkBoxCell.isChecked();
            checkBoxCell.setChecked(target);
            if (listener != null) {
                listener.onCheckChanged(checkBoxCell, target);
            }
        });

        if (checkBoxCell.checkBox != null) {
            checkBoxCell.checkBox.setOnClickListener(v -> checkBoxCell.performClick());
        } else if (checkBoxCell.checkBoxSquare != null) {
            checkBoxCell.checkBoxSquare.setOnClickListener(v -> checkBoxCell.performClick());
        }

        return checkBoxCell;
    }

    public List<TextCheckCell> addCheckItems(
            String[] text,
            CheckValueProvider value,
            OnCheckItemsChangeListener listener
    ) {
        return addCheckItems(text, value, false, null, listener);
    }

    public List<TextCheckCell> addCheckItems(
            String[] text,
            CheckValueProvider value,
            boolean isSwitch,
            OnCheckItemsChangeListener listener
    ) {
        return addCheckItems(text, value, isSwitch, null, listener);
    }

    public List<TextCheckCell> addCheckItems(
            String[] text,
            CheckValueProvider value,
            boolean isSwitch,
            @Nullable ValueTextProvider valueText,
            OnCheckItemsChangeListener listener
    ) {
        List<TextCheckCell> list = new ArrayList<>();
        if (text == null) {
            return list;
        }
        for (int index = 0; index < text.length; index++) {
            final int i = index;
            final String textI = text[i];
            String subtitle = valueText != null ? valueText.getValueText(i) : null;
            list.add(addCheckItem(textI, value.isChecked(i), isSwitch, subtitle, (cell, isChecked) -> {
                if (listener != null) {
                    listener.onCheckChanged(i, textI, cell, isChecked);
                }
            }));
        }
        return list;
    }

    public void doRadioCheck(RadioButtonCell cell) {
        if (!cell.isChecked()) {
            for (RadioButtonCell item : getRadioButtonGroup()) {
                if (item.isChecked()) {
                    item.setChecked(false, true);
                }
            }
            cell.setChecked(true, true);
        }
    }

    public RadioButtonCell addRadioItem(String text, boolean checked, OnRadioClickListener listener) {
        return addRadioItem(text, checked, null, listener);
    }

    public RadioButtonCell addRadioItem(
            String text,
            boolean checked,
            @Nullable String valueText,
            OnRadioClickListener listener
    ) {
        RadioButtonCell radioCell = new RadioButtonCell(ctx, true);
        radioCell.setBackground(Theme.getSelectorDrawable(false));
        radioCell.setMinimumHeight(dp(50f));
        rootView.addView(radioCell, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        if (valueText == null) {
            radioCell.setTextAndValue(text, true, checked);
        } else {
            radioCell.setTextAndValueAndCheck(text, valueText, true, checked);
        }
        getRadioButtonGroup().add(radioCell);
        radioCell.setOnClickListener(v -> {
            if (listener != null) {
                listener.onRadioClick(radioCell);
            }
        });
        return radioCell;
    }

    public void addCancelItem() {
        addItem(getString(R.string.Cancel), R.drawable.msg_cancel, false, null);
    }

    public void addCancelButton() {
        addCancelButton(true);
    }

    public void addCancelButton(boolean left) {
        addButton(getString(R.string.Cancel), false, left, v -> {});
    }

    public TextView addButton(String text, OnButtonClickListener onClickListener) {
        return addButton(text, false, false, onClickListener);
    }

    public TextView addButton(String text, boolean noAutoDismiss, OnButtonClickListener onClickListener) {
        return addButton(text, noAutoDismiss, false, onClickListener);
    }

    public TextView addButton(
            String text,
            boolean noAutoDismiss,
            boolean left,
            OnButtonClickListener onClickListener
    ) {
        TextView button = new TextView(ctx);
        button.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f);
        button.setTextColor(Theme.getColor(Theme.key_dialogTextBlue4));
        button.setGravity(Gravity.CENTER);
        button.setSingleLine(true);
        button.setEllipsize(TextUtils.TruncateAt.END);
        button.setBackground(Theme.createSelectorDrawable(Theme.getColor(Theme.key_dialogButtonSelector), 0));
        button.setPadding(dp(18f), 0, dp(18f), 0);
        button.setText(text);
        button.setTypeface(AndroidUtilities.getTypeface("fonts/rmedium.ttf"));

        // Ensure non-overlapping horizontal action bar is initialized before attaching to either side.
        getButtonsView();
        LinearLayout targetGroup = left ? leadingButtonsView : trailingButtonsView;
        int insertIndex = resolveButtonInsertIndex(targetGroup.getChildCount(), isRtl);
        targetGroup.addView(
                button,
                insertIndex,
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.MATCH_PARENT
                )
        );

        button.setOnClickListener(v -> {
            if (!noAutoDismiss) {
                dismiss();
            }
            if (onClickListener != null) {
                onClickListener.onButtonClick(button);
            }
        });
        return button;
    }

    public TextCell addItem(CharSequence text, @Nullable OnItemClickListener listener) {
        return addItem(text, 0, false, listener);
    }

    public TextCell addItem(CharSequence text, int icon, @Nullable OnItemClickListener listener) {
        return addItem(text, icon, false, listener);
    }

    public TextCell addItem(CharSequence text, int icon, boolean red, @Nullable OnItemClickListener listener) {
        TextCell cell = new TextCell(ctx);
        cell.setBackground(Theme.getSelectorDrawable(false));
        cell.setTextAndIcon(text, icon, false);
        cell.setOnClickListener(v -> {
            dismiss();
            if (listener != null) {
                listener.onItemClick(cell);
            }
        });
        if (red) {
            cell.setColors(Theme.key_dialogTextRed, Theme.key_dialogTextRed);
            cell.setBackground(Theme.getSelectorDrawable(
                    Theme.multAlpha(Theme.getColor(Theme.key_text_RedRegular), .12f),
                    false
            ));
        }
        rootView.addView(cell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, rtlGravity));
        return cell;
    }

    public List<TextCell> addItems(
            CharSequence[] text,
            @Nullable int[] icons,
            OnItemsClickListener listener
    ) {
        List<TextCell> list = new ArrayList<>();
        if (text == null) {
            return list;
        }
        for (int index = 0; index < text.length; index++) {
            final int i = index;
            final CharSequence textI = text[i];
            if (textI == null) {
                continue;
            }
            int icon = (icons != null && i < icons.length) ? icons[i] : 0;
            list.add(addItem(textI, icon, false, cell -> {
                if (listener != null) {
                    listener.onItemClick(i, textI, cell);
                }
            }));
        }
        return list;
    }

    public EditText addEditText() {
        return addEditText(null);
    }

    public EditText addEditText(@Nullable String hintText) {
        EditTextBoldCursor editText = new EditTextBoldCursor(ctx);
        editText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f);
        editText.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        editText.setHintTextColor(Theme.getColor(Theme.key_dialogTextBlue4));
        editText.setCursorSize(dp(18f));
        editText.setCursorColor(Theme.getColor(Theme.key_chat_TextSelectionCursor));
        editText.setHandlesColor(Theme.getColor(Theme.key_chat_TextSelectionCursor));
        if (hintText != null) {
            editText.setHint(hintText);
            editText.setHintTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteHintText));
        }
        editText.setSingleLine(true);
        editText.setFocusable(true);
        editText.setBackground(null);

        rootView.addView(editText, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, rtlGravity,
                dp(6f), 0, 0, 0));
        return editText;
    }

    public void setTitleMultipleLines(boolean multilines) {
        builder.setTitleMultipleLines(multilines);
    }

    public BottomSheet create() {
        BottomSheet sheet = builder.create();
        if (onShowListener != null) {
            sheet.setOnShowListener(onShowListener);
        }
        return sheet;
    }

    public BottomSheet show() {
        BottomSheet sheet = create();
        sheet.show();
        return sheet;
    }

    public void dismiss() {
        builder.getDismissRunnable().run();
    }

    public BottomSheetBuilder setOnPreDismissListener(@Nullable DialogInterface.OnDismissListener onDismissListener) {
        builder.setOnPreDismissListener(onDismissListener);
        return this;
    }

    public BottomSheetBuilder setOnShowListener(@Nullable DialogInterface.OnShowListener onShowListener) {
        this.onShowListener = onShowListener;
        return this;
    }
}
