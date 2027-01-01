package io.github.chiyomeow.chiyogram.settings.components;

import static org.telegram.messenger.LocaleController.getString;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.widget.AppCompatTextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.Emoji;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AnimatedTextView;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.CheckBox2;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalRecyclerView;

import io.github.chiyomeow.chiyogram.features.appearance.emoji.EmojiConfig;
import io.github.chiyomeow.chiyogram.features.appearance.emoji.EmojiPackManager;

/**
 * Settings row displaying either the currently active emoji set summary ({@code selection == false})
 * or a selectable emoji pack item ({@code selection == true}), with a native {@link UItem.UItemFactory}
 * for Telegram Core {@link UniversalRecyclerView} screens.
 */
@SuppressLint("ViewConstructor")
public class EmojiSetCell extends FrameLayout {

    private final TextView textView;
    private final AnimatedTextView valueTextView;
    private final BackupImageView imageView;

    private ImageView optionsButton;
    private CheckBox2 checkBox;

    private EmojiPackManager.EmojiPackBase pack;
    private boolean needDivider;
    private final boolean selection;

    public EmojiSetCell(Context context, boolean selection) {
        super(context);
        this.selection = selection;

        imageView = new BackupImageView(context);
        imageView.setAspectFit(true);
        imageView.setLayerNum(1);
        imageView.getImageReceiver().setRoundRadius(AndroidUtilities.dp(8));
        boolean rtl = selection == LocaleController.isRTL;
        addView(imageView, LayoutHelper.createFrame(
                40, 40,
                (rtl ? Gravity.RIGHT : Gravity.LEFT) | Gravity.TOP,
                rtl ? 0 : !selection ? 21 : 13, 9,
                rtl ? !selection ? 21 : 13 : 0, 0
        ));

        if (selection) {
            optionsButton = new ImageView(context);
            optionsButton.setFocusable(false);
            optionsButton.setScaleType(ImageView.ScaleType.CENTER);
            optionsButton.setColorFilter(new PorterDuffColorFilter(
                    Theme.getColor(Theme.key_featuredStickers_addedIcon), PorterDuff.Mode.MULTIPLY));
            optionsButton.setImageResource(R.drawable.floating_check);
            optionsButton.setVisibility(GONE);
            addView(optionsButton, LayoutHelper.createFrame(
                    40, 40,
                    (LocaleController.isRTL ? Gravity.LEFT : Gravity.RIGHT) | Gravity.TOP,
                    LocaleController.isRTL ? 10 : 0, 9,
                    LocaleController.isRTL ? 0 : 10, 0
            ));
        }

        textView = new AppCompatTextView(context) {
            @Override
            public void setText(CharSequence text, BufferType type) {
                text = Emoji.replaceEmoji(text, getPaint().getFontMetricsInt(), false);
                super.setText(text, type);
            }
        };
        NotificationCenter.listenEmojiLoading(textView);
        textView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        textView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        if (selection) {
            textView.setTypeface(AndroidUtilities.getTypeface(AndroidUtilities.TYPEFACE_ROBOTO_MEDIUM));
        }
        textView.setLines(1);
        textView.setMaxLines(1);
        textView.setSingleLine(true);
        textView.setEllipsize(TextUtils.TruncateAt.END);
        textView.setGravity(LayoutHelper.getAbsoluteGravityStart());
        addView(textView, LayoutHelper.createFrameRelatively(
                LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.START,
                !selection ? 21 : 71, 9, 70, 0));

        valueTextView = new AnimatedTextView(context);
        valueTextView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        valueTextView.setAnimationProperties(.55f, 0, 320, CubicBezierInterpolator.EASE_OUT_QUINT);
        valueTextView.setTextSize(AndroidUtilities.dp(13));
        valueTextView.setGravity(LayoutHelper.getAbsoluteGravityStart());
        addView(valueTextView, LayoutHelper.createFrameRelatively(
                LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.START,
                !selection ? 21 : 71, 25, 70, 0));

        if (selection) {
            checkBox = new CheckBox2(context, 21);
            checkBox.setColor(-1, Theme.key_windowBackgroundWhite, Theme.key_checkboxCheck);
            checkBox.setDrawUnchecked(false);
            checkBox.setDrawBackgroundAsArc(3);
            addView(checkBox, LayoutHelper.createFrameRelatively(24, 24, Gravity.START, 34, 30, 0, 0));
        }
    }

    public void setData(EmojiPackManager.EmojiPackBase emojiPackInfo, boolean animated, boolean divider) {
        needDivider = divider;
        setWillNotDraw(!divider);
        if (selection) {
            textView.setText(emojiPackInfo.getPackName());
            pack = emojiPackInfo;
            if (EmojiPackManager.DEFAULT_PACK_ID.equals(pack.getPackId())) {
                valueTextView.setText(getString(R.string.Default), animated);
            } else {
                valueTextView.setText(getString(R.string.InstalledEmojiSet), animated);
            }
            setPackPreview(pack);
        } else {
            textView.setText(getString(R.string.EmojiSets));
            if (EmojiConfig.isUseSystemEmoji()) {
                valueTextView.setText(EmojiPackManager.getInstance().getSelectedPackName(), animated);
                imageView.setRoundRadius(AndroidUtilities.dp(8));
                imageView.setColorFilter(null);
                imageView.setImageBitmap(EmojiPackManager.getInstance().getSystemEmojiPreview());
            } else if (emojiPackInfo == null) {
                valueTextView.setText(EmojiPackManager.getInstance().getSelectedPackName(), animated);
                setDefaultPreviewIcon();
            } else {
                valueTextView.setText(emojiPackInfo.getPackName(), animated);
                setPackPreview(emojiPackInfo);
            }
        }
    }

    private void setPackPreview(EmojiPackManager.EmojiPackBase pack) {
        if (EmojiPackManager.DEFAULT_PACK_ID.equals(pack.getPackId()) || TextUtils.isEmpty(pack.getPreview())) {
            setDefaultPreviewIcon();
        } else {
            imageView.setRoundRadius(AndroidUtilities.dp(8));
            imageView.setColorFilter(null);
            imageView.setImage(pack.getPreview(), null, null);
        }
    }

    private void setDefaultPreviewIcon() {
        int iconColor = Theme.getColor(Theme.key_windowBackgroundWhiteGrayIcon);
        imageView.setRoundRadius(0);
        imageView.setColorFilter(new PorterDuffColorFilter(iconColor, PorterDuff.Mode.MULTIPLY));
        imageView.setImageResource(R.drawable.msg_emoji_smiles, iconColor);
    }

    public void setChecked(boolean checked, boolean animated) {
        if (optionsButton == null) {
            return;
        }
        if (animated) {
            optionsButton.animate().cancel();
            optionsButton.animate().setListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    if (!checked) {
                        optionsButton.setVisibility(INVISIBLE);
                    }
                }

                @Override
                public void onAnimationStart(Animator animation) {
                    if (checked) {
                        optionsButton.setVisibility(VISIBLE);
                    }
                }
            }).alpha(checked ? 1 : 0).scaleX(checked ? 1 : 0.1f).scaleY(checked ? 1 : 0.1f).setDuration(150).start();
        } else {
            optionsButton.setVisibility(checked ? VISIBLE : INVISIBLE);
            optionsButton.setScaleX(checked ? 1f : 0.1f);
            optionsButton.setScaleY(checked ? 1f : 0.1f);
            optionsButton.setAlpha(checked ? 1f : 0f);
        }
    }

    public void setSelected(boolean selected, boolean animated) {
        if (checkBox != null) {
            checkBox.setChecked(selected, animated);
        }
    }

    public boolean isChecked() {
        return optionsButton != null && optionsButton.getVisibility() == VISIBLE;
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        if (needDivider) {
            canvas.drawLine(
                    LocaleController.isRTL ? 0 : AndroidUtilities.dp(!selection ? 21 : 71),
                    getHeight() - 1,
                    getWidth() - getPaddingRight() - (LocaleController.isRTL ? AndroidUtilities.dp(!selection ? 21 : 71) : 0),
                    getHeight() - 1,
                    Theme.dividerPaint
            );
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(
                MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(AndroidUtilities.dp(58) + (needDivider ? 1 : 0), MeasureSpec.EXACTLY)
        );
    }

    public EmojiPackManager.EmojiPackBase getPack() {
        return pack;
    }

    public static final class Factory extends UItem.UItemFactory<EmojiSetCell> {
        static {
            setup(new Factory());
        }

        @Override
        public EmojiSetCell createView(
                Context context,
                RecyclerListView listView,
                int currentAccount,
                int classGuid,
                Theme.ResourcesProvider resourcesProvider
        ) {
            return new EmojiSetCell(context, true);
        }

        @Override
        public void bindView(
                View view,
                UItem item,
                boolean divider,
                UniversalAdapter adapter,
                UniversalRecyclerView listView
        ) {
            EmojiSetCell cell = (EmojiSetCell) view;
            EmojiPackManager.EmojiPackBase pack = (EmojiPackManager.EmojiPackBase) item.object;
            boolean multiSelected = item.intValue == 1;
            cell.setSelected(multiSelected, false);
            if (pack != null) {
                cell.setChecked(item.checked, false);
                cell.setData(pack, false, divider);
            }
        }

        public static UItem of(
                int id,
                EmojiPackManager.EmojiPackBase pack,
                boolean checked,
                boolean multiSelected
        ) {
            UItem item = UItem.ofFactory(Factory.class);
            item.id = id;
            item.object = pack;
            item.checked = checked;
            item.intValue = multiSelected ? 1 : 0;
            return item;
        }
    }

    /**
     * Clickable summary-row factory ({@code selection == false}) for embedding the active emoji
     * pack entry directly inside modern {@link UniversalRecyclerView} screens such as
     * {@code ChatSettingsActivity}.
     */
    public static final class SummaryFactory extends UItem.UItemFactory<EmojiSetCell> {
        static {
            setup(new SummaryFactory());
        }

        @Override
        public EmojiSetCell createView(
                Context context,
                RecyclerListView listView,
                int currentAccount,
                int classGuid,
                Theme.ResourcesProvider resourcesProvider
        ) {
            return new EmojiSetCell(context, false);
        }

        @Override
        public void bindView(
                View view,
                UItem item,
                boolean divider,
                UniversalAdapter adapter,
                UniversalRecyclerView listView
        ) {
            EmojiSetCell cell = (EmojiSetCell) view;
            EmojiPackManager.EmojiPackBase pack = (EmojiPackManager.EmojiPackBase) item.object;
            if (pack != null) {
                cell.setData(pack, false, divider);
            }
        }

        public static UItem of(int id, EmojiPackManager.EmojiPackBase pack) {
            UItem item = UItem.ofFactory(SummaryFactory.class);
            item.id = id;
            item.object = pack;
            return item;
        }
    }
}
