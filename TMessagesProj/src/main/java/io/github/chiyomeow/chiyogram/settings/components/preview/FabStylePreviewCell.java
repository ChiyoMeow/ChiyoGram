package io.github.chiyomeow.chiyogram.settings.components.preview;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.core.graphics.ColorUtils;

import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;

import io.github.chiyomeow.chiyogram.features.appearance.avatars.AvatarRadiusHelper;
import io.github.chiyomeow.chiyogram.features.appearance.dialogs.DialogAppearanceConfig;
import io.github.chiyomeow.chiyogram.features.appearance.theme.ThemeConfig;

@SuppressLint("ViewConstructor")
public class FabStylePreviewCell extends LinearLayout {

    private final FabOptionCard circleCard;
    private final FabOptionCard squareCard;
    private boolean needDivider = true;

    public FabStylePreviewCell(Context context, Runnable onStyleChanged) {
        super(context);
        setOrientation(HORIZONTAL);
        setWillNotDraw(false);
        setBackgroundColor(Color.TRANSPARENT);
        setPadding(dp(16), dp(14), dp(16), dp(14));

        circleCard = new FabOptionCard(context, false);
        squareCard = new FabOptionCard(context, true);

        circleCard.setOnClickListener(v -> {
            if (DialogAppearanceConfig.FAB_STYLE_SQUARE.get()) {
                DialogAppearanceConfig.FAB_STYLE_SQUARE.set(false);
                updateSelection();
                if (onStyleChanged != null) onStyleChanged.run();
            }
        });
        squareCard.setOnClickListener(v -> {
            if (!DialogAppearanceConfig.FAB_STYLE_SQUARE.get()) {
                DialogAppearanceConfig.FAB_STYLE_SQUARE.set(true);
                updateSelection();
                if (onStyleChanged != null) onStyleChanged.run();
            }
        });

        LayoutParams leftLp = LayoutHelper.createLinear(0, 102, 1f);
        leftLp.rightMargin = dp(6);
        addView(circleCard, leftLp);

        LayoutParams rightLp = LayoutHelper.createLinear(0, 102, 1f);
        rightLp.leftMargin = dp(6);
        addView(squareCard, rightLp);

        updateSelection();
    }

    public void setNeedDivider(boolean needDivider) {
        this.needDivider = needDivider;
        invalidate();
    }

    public void updateSelection() {
        boolean isSquare = DialogAppearanceConfig.FAB_STYLE_SQUARE.get();
        circleCard.setSelectedStyle(!isSquare);
        squareCard.setSelectedStyle(isSquare);
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        if (needDivider && !ThemeConfig.isHideDividers()) {
            canvas.drawLine(dp(20), getMeasuredHeight() - 1, getMeasuredWidth() - dp(20), getMeasuredHeight() - 1, Theme.dividerPaint);
        }
    }

    private static class FabOptionCard extends View {
        private final boolean squareFab;
        private boolean selected;
        private final Paint cardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint skeletonPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fabPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint iconFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint plusPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();

        FabOptionCard(Context context, boolean squareFab) {
            super(context);
            this.squareFab = squareFab;
            borderPaint.setStyle(Paint.Style.STROKE);
            plusPaint.setStyle(Paint.Style.STROKE);
            plusPaint.setStrokeCap(Paint.Cap.ROUND);
            plusPaint.setStrokeWidth(dp(1.6f));
        }

        void setSelectedStyle(boolean selected) {
            this.selected = selected;
            invalidate();
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            int w = getMeasuredWidth();
            int h = getMeasuredHeight();
            if (w <= 0 || h <= 0) return;

            int bg = Theme.getColor(Theme.key_windowBackgroundWhite);
            int grayBg = Theme.getColor(Theme.key_windowBackgroundGray);
            int accent = Theme.getColor(Theme.key_featuredStickers_addButton);
            int cardColor = ColorUtils.blendARGB(bg, grayBg, 0.50f);
            int skeletonColor = ColorUtils.blendARGB(cardColor, Theme.getColor(Theme.key_windowBackgroundWhiteGrayText), 0.34f);

            cardPaint.setColor(cardColor);
            skeletonPaint.setColor(skeletonColor);
            fabPaint.setColor(accent);
            iconFillPaint.setColor(Color.WHITE);
            plusPaint.setColor(accent);

            float strokeW = selected ? dp(2f) : dp(1f);
            borderPaint.setStrokeWidth(strokeW);
            borderPaint.setColor(selected
                    ? accent
                    : ColorUtils.setAlphaComponent(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText), 38));

            float inset = strokeW / 2f;
            rect.set(inset, inset, w - inset, h - inset);
            canvas.drawRoundRect(rect, dp(16), dp(16), cardPaint);
            canvas.drawRoundRect(rect, dp(16), dp(16), borderPaint);

            // Draw two mini skeleton chat rows
            int avatarSize = dp(24);
            float avatarRadius = AvatarRadiusHelper.getRadiusPx(avatarSize, false, 8);
            float row1Top = dp(18);
            float row2Top = dp(56);
            float left = dp(14);
            float textLeft = left + avatarSize + dp(10);
            float textMaxW = Math.max(dp(24), w - textLeft - dp(18));

            for (int i = 0; i < 2; i++) {
                float top = i == 0 ? row1Top : row2Top;
                rect.set(left, top, left + avatarSize, top + avatarSize);
                canvas.drawRoundRect(rect, avatarRadius, avatarRadius, skeletonPaint);

                float lineW1 = i == 0 ? textMaxW * 0.78f : textMaxW * 0.56f;
                float lineW2 = i == 0 ? textMaxW * 0.94f : textMaxW * 0.48f;
                rect.set(textLeft, top + dp(3), textLeft + lineW1, top + dp(8));
                canvas.drawRoundRect(rect, dp(2.5f), dp(2.5f), skeletonPaint);

                rect.set(textLeft, top + dp(13), textLeft + lineW2, top + dp(17.5f));
                canvas.drawRoundRect(rect, dp(2.25f), dp(2.25f), skeletonPaint);
            }

            // Draw bottom-right FAB
            float fabSize = dp(32);
            float fabRight = w - dp(12);
            float fabBottom = h - dp(12);
            float fabLeft = fabRight - fabSize;
            float fabTop = fabBottom - fabSize;
            float fabRadius = squareFab ? dp(10) : fabSize / 2f;

            rect.set(fabLeft, fabTop, fabRight, fabBottom);
            canvas.drawRoundRect(rect, fabRadius, fabRadius, fabPaint);

            // Inner white chat bubble circle with "+" cutout
            float cx = fabLeft + fabSize / 2f;
            float cy = fabTop + fabSize / 2f;
            canvas.drawCircle(cx, cy, dp(7.2f), iconFillPaint);
            float arm = dp(3.4f);
            canvas.drawLine(cx - arm, cy, cx + arm, cy, plusPaint);
            canvas.drawLine(cx, cy - arm, cx, cy + arm, plusPaint);
        }
    }
}
