package io.github.chiyomeow.chiyogram.features.bot;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.graphics.PorterDuff;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.tlgen.*;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.ScaleStateListAnimator;
import org.telegram.ui.Components.StickersAlert;

import java.util.Locale;

/**
 * Local sticker pack URL parsing, preview launcher, and empty-state guidance for bot accounts.
 */
public final class BotStickerHelper {

    public static final String SAMPLE_BOT_STICKER_PACK = "Animals";

    private BotStickerHelper() {
    }

    public static String parseStickerPackShortName(String raw) {
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        String s = raw.trim();
        if (s.startsWith("https://")) {
            s = s.substring(8);
        } else if (s.startsWith("http://")) {
            s = s.substring(7);
        } else if (s.startsWith("tg://addstickers?set=")) {
            s = s.substring("tg://addstickers?set=".length());
        }
        String lower = s.toLowerCase(Locale.US);
        int idx = lower.indexOf("addstickers/");
        if (idx >= 0) {
            s = s.substring(idx + "addstickers/".length());
        }
        int q = s.indexOf('?');
        if (q >= 0) {
            s = s.substring(0, q);
        }
        int h = s.indexOf('#');
        if (h >= 0) {
            s = s.substring(0, h);
        }
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        s = s.trim();
        if (s.isEmpty() || !s.matches("[A-Za-z0-9_]+")) {
            return null;
        }
        return s;
    }

    public static void openStickerPackPreview(Context context, BaseFragment fragment, Theme.ResourcesProvider resourcesProvider, String shortName) {
        if (context == null || shortName == null || shortName.isEmpty()) {
            return;
        }
        TLGen_InputStickerSet_inputStickerSetShortName inputSet = new TLGen_InputStickerSet_inputStickerSetShortName();
        inputSet.short_name = shortName;
        StickersAlert alert = new StickersAlert(context, fragment, inputSet, null, null, resourcesProvider, false);
        alert.show();
    }

    public static void showAddStickerPackDialog(Context context, BaseFragment fragment, Theme.ResourcesProvider resourcesProvider) {
        Context dialogContext = fragment != null && fragment.getParentActivity() != null ? fragment.getParentActivity() : context;
        if (dialogContext == null) {
            return;
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(dialogContext, resourcesProvider);
        builder.setTitle(getString(R.string.BotAddStickerPack));

        LinearLayout layout = new LinearLayout(dialogContext);
        layout.setOrientation(LinearLayout.VERTICAL);

        final EditTextBoldCursor editText = new EditTextBoldCursor(dialogContext) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(dp(52), MeasureSpec.EXACTLY));
            }
        };
        editText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        editText.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
        editText.setHintColor(Theme.getColor(Theme.key_windowBackgroundWhiteHintText, resourcesProvider));
        editText.setHeaderHintColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueHeader, resourcesProvider));
        editText.setHintText(getString(R.string.BotAddStickerPackHint));
        editText.setSingleLine(true);
        editText.setFocusable(true);
        editText.setTransformHintToHeader(true);
        editText.setLineColors(
                Theme.getColor(Theme.key_windowBackgroundWhiteInputField, resourcesProvider),
                Theme.getColor(Theme.key_windowBackgroundWhiteInputFieldActivated, resourcesProvider),
                Theme.getColor(Theme.key_text_RedRegular, resourcesProvider)
        );
        editText.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        editText.setImeOptions(EditorInfo.IME_ACTION_GO);
        editText.setBackground(null);
        editText.setPadding(0, 0, 0, 0);
        layout.addView(editText, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 52, 24, 4, 24, 0));

        TextView noticeView = new TextView(dialogContext);
        noticeView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        noticeView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText, resourcesProvider));
        noticeView.setText(getString(R.string.BotAddStickerPackNotice));
        noticeView.setLineSpacing(dp(2), 1.0f);
        layout.addView(noticeView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 24, 10, 24, 4));

        builder.setView(layout);

        Runnable submit = () -> {
            String raw = editText.getText() != null ? editText.getText().toString() : "";
            String shortName = parseStickerPackShortName(raw);
            if (shortName == null) {
                if (fragment != null) {
                    BulletinFactory.of(fragment).createErrorBulletin(getString(R.string.BotStickerPackInvalid)).show();
                }
                return;
            }
            openStickerPackPreview(dialogContext, fragment, resourcesProvider, shortName);
        };

        builder.setPositiveButton(getString(R.string.OK), (d, w) -> submit.run());
        builder.setNegativeButton(getString(R.string.Cancel), null);
        AlertDialog dialog = builder.create();
        editText.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE) {
                dialog.dismiss();
                submit.run();
                return true;
            }
            return false;
        });
        dialog.setOnShowListener(d -> {
            editText.requestFocus();
            AndroidUtilities.showKeyboard(editText);
        });
        if (fragment != null) {
            fragment.showDialog(dialog);
        } else {
            dialog.show();
        }
    }

    public static View createBotEmptyStickersView(Context context, BaseFragment fragment, Theme.ResourcesProvider resourcesProvider) {
        FrameLayout root = new FrameLayout(context);
        root.setPadding(dp(20), dp(6), dp(20), dp(82));

        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setGravity(Gravity.CENTER_HORIZONTAL);

        ImageView icon = new ImageView(context);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        icon.setImageResource(R.drawable.stickers_empty);
        icon.setColorFilter(Theme.getColor(Theme.key_chat_emojiPanelEmptyText, resourcesProvider), PorterDuff.Mode.MULTIPLY);
        container.addView(icon, LayoutHelper.createLinear(38, 38, Gravity.CENTER_HORIZONTAL, 0, 0, 0, 8));

        TextView title = new TextView(context);
        title.setText(getString(R.string.BotStickersEmptyTitle));
        title.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15.5f);
        title.setTypeface(AndroidUtilities.bold());
        title.setGravity(Gravity.CENTER);
        title.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider));
        container.addView(title, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL, 0, 0, 0, 4));

        TextView subtitle = new TextView(context);
        subtitle.setText(getString(R.string.BotStickersEmptyHint));
        subtitle.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f);
        subtitle.setGravity(Gravity.CENTER);
        subtitle.setLineSpacing(dp(1.5f), 1.0f);
        subtitle.setTextColor(Theme.getColor(Theme.key_chat_emojiPanelEmptyText, resourcesProvider));
        container.addView(subtitle, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL, 6, 0, 6, 12));

        LinearLayout buttonsRow = new LinearLayout(context);
        buttonsRow.setOrientation(LinearLayout.HORIZONTAL);
        buttonsRow.setGravity(Gravity.CENTER);

        TextView addBtn = new TextView(context);
        addBtn.setText(getString(R.string.BotAddStickerPack));
        addBtn.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        addBtn.setTypeface(AndroidUtilities.bold());
        addBtn.setGravity(Gravity.CENTER);
        addBtn.setPadding(dp(16), dp(9), dp(16), dp(9));
        addBtn.setTextColor(Theme.getColor(Theme.key_featuredStickers_buttonText, resourcesProvider));
        addBtn.setBackground(Theme.createSimpleSelectorRoundRectDrawable(
                dp(18),
                Theme.getColor(Theme.key_featuredStickers_addButton, resourcesProvider),
                Theme.getColor(Theme.key_featuredStickers_addButtonPressed, resourcesProvider)
        ));
        ScaleStateListAnimator.apply(addBtn);
        addBtn.setOnClickListener(v -> showAddStickerPackDialog(context, fragment, resourcesProvider));
        buttonsRow.addView(addBtn, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 0, 8, 0));

        TextView sampleBtn = new TextView(context);
        sampleBtn.setText(getString(R.string.BotStickersTrySample));
        sampleBtn.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        sampleBtn.setTypeface(AndroidUtilities.bold());
        sampleBtn.setGravity(Gravity.CENTER);
        sampleBtn.setPadding(dp(16), dp(9), dp(16), dp(9));
        int accent = Theme.getColor(Theme.key_featuredStickers_addButton, resourcesProvider);
        sampleBtn.setTextColor(accent);
        sampleBtn.setBackground(Theme.createSimpleSelectorRoundRectDrawable(
                dp(18),
                Theme.multAlpha(accent, 0.12f),
                Theme.multAlpha(accent, 0.22f)
        ));
        ScaleStateListAnimator.apply(sampleBtn);
        sampleBtn.setOnClickListener(v -> openStickerPackPreview(context, fragment, resourcesProvider, SAMPLE_BOT_STICKER_PACK));
        buttonsRow.addView(sampleBtn, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));

        container.addView(buttonsRow, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL));
        root.addView(container, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER));
        return root;
    }
}
