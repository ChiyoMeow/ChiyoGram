package io.github.chiyomeow.chiyogram.settings.components.preview;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.SeekBarView;

import io.github.chiyomeow.chiyogram.features.appearance.avatars.AvatarConfig;
import io.github.chiyomeow.chiyogram.features.appearance.avatars.AvatarRadiusHelper;
import io.github.chiyomeow.chiyogram.features.appearance.theme.ThemeConfig;

@SuppressLint("ViewConstructor")
public class AvatarRadiusPreviewCell extends LinearLayout {

    private final TextView titleView;
    private final TextView badgeView;
    private final TextView squarerLabel;
    private final TextView rounderLabel;
    private final SeekBarView seekBar;
    private final PreviewCardView previewCard;
    private final Runnable onRadiusChanged;
    private boolean needDivider = true;

    public AvatarRadiusPreviewCell(Context context, Runnable onRadiusChanged) {
        super(context);
        this.onRadiusChanged = onRadiusChanged;
        setOrientation(VERTICAL);
        setWillNotDraw(false);
        setBackgroundColor(Color.TRANSPARENT);

        LinearLayout headerRow = new LinearLayout(context);
        headerRow.setOrientation(HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        addView(headerRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 20, 14, 20, 4));

        titleView = new TextView(context);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setText(getString(R.string.AvatarRadius));
        headerRow.addView(titleView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));

        badgeView = new TextView(context);
        badgeView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        badgeView.setTypeface(AndroidUtilities.bold());
        badgeView.setPadding(dp(8), dp(2), dp(8), dp(2));
        headerRow.addView(badgeView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 8, 0, 0, 0));

        FrameLayout labelsRow = new FrameLayout(context);
        addView(labelsRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 20, 6, 20, 0));

        squarerLabel = new TextView(context);
        squarerLabel.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        squarerLabel.setText(getString(R.string.AvatarRadiusSquarer));
        labelsRow.addView(squarerLabel, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.LEFT | Gravity.CENTER_VERTICAL));

        rounderLabel = new TextView(context);
        rounderLabel.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        rounderLabel.setText(getString(R.string.AvatarRadiusRounder));
        labelsRow.addView(rounderLabel, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.RIGHT | Gravity.CENTER_VERTICAL));

        seekBar = new SeekBarView(context);
        seekBar.setReportChanges(true);
        seekBar.setSeparatorsCount(AvatarRadiusHelper.MAX_RADIUS_DP + 1);
        seekBar.setDelegate((stop, progress) -> {
            int newRadius = Math.round(progress * AvatarRadiusHelper.MAX_RADIUS_DP);
            int current = AvatarRadiusHelper.getConfiguredRadiusDp();
            if (newRadius != current) {
                AvatarConfig.setAvatarRadiusDp(newRadius);
                updateVisualState();
                if (this.onRadiusChanged != null) {
                    this.onRadiusChanged.run();
                }
            }
        });
        addView(seekBar, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 38, 8, 2, 8, 4));

        previewCard = new PreviewCardView(context);
        addView(previewCard, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 82, 16, 4, 16, 14));

        updateVisualState();
    }

    public void setNeedDivider(boolean needDivider) {
        this.needDivider = needDivider;
        invalidate();
    }

    public void updateVisualState() {
        int radius = AvatarRadiusHelper.getConfiguredRadiusDp();
        int accentColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlueHeader);
        int grayText = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText);

        titleView.setTextColor(accentColor);
        badgeView.setTextColor(accentColor);
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setCornerRadius(dp(6));
        badgeBg.setColor(ColorUtils.setAlphaComponent(accentColor, 32));
        badgeView.setBackground(badgeBg);

        if (radius >= AvatarRadiusHelper.MAX_RADIUS_DP) {
            badgeView.setText(getString(R.string.AvatarRadiusRounder));
        } else if (radius <= AvatarRadiusHelper.MIN_RADIUS_DP) {
            badgeView.setText(getString(R.string.AvatarRadiusSquarer));
        } else {
            badgeView.setText(radius + "dp");
        }

        squarerLabel.setTextColor(radius <= AvatarRadiusHelper.MIN_RADIUS_DP ? accentColor : grayText);
        rounderLabel.setTextColor(radius >= AvatarRadiusHelper.MAX_RADIUS_DP ? accentColor : grayText);

        float targetProgress = radius / (float) AvatarRadiusHelper.MAX_RADIUS_DP;
        if (Math.abs(seekBar.getProgress() - targetProgress) > 0.001f) {
            seekBar.setProgress(targetProgress);
        }
        previewCard.invalidate();
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        if (needDivider && !ThemeConfig.isHideDividers()) {
            canvas.drawLine(dp(20), getMeasuredHeight() - 1, getMeasuredWidth() - dp(20), getMeasuredHeight() - 1, Theme.dividerPaint);
        }
    }

    private static class PreviewCardView extends View {
        private final Paint cardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint avatarPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint skeletonPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint onlineRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint onlineDotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();

        PreviewCardView(Context context) {
            super(context);
            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setStrokeWidth(dp(1));
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            int w = getMeasuredWidth();
            int h = getMeasuredHeight();
            if (w <= 0 || h <= 0) return;

            int bg = Theme.getColor(Theme.key_windowBackgroundWhite);
            int grayBg = Theme.getColor(Theme.key_windowBackgroundGray);
            int cardColor = ColorUtils.blendARGB(bg, grayBg, 0.55f);
            int skeletonColor = ColorUtils.blendARGB(cardColor, Theme.getColor(Theme.key_windowBackgroundWhiteGrayText), 0.32f);

            cardPaint.setColor(cardColor);
            borderPaint.setColor(ColorUtils.setAlphaComponent(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText), 36));
            avatarPaint.setColor(ColorUtils.blendARGB(cardColor, Theme.getColor(Theme.key_windowBackgroundWhiteGrayText), 0.36f));
            skeletonPaint.setColor(skeletonColor);
            onlineRingPaint.setColor(cardColor);
            onlineDotPaint.setColor(0xFF42C753);

            rect.set(dp(0.5f), dp(0.5f), w - dp(0.5f), h - dp(0.5f));
            canvas.drawRoundRect(rect, dp(14), dp(14), cardPaint);
            canvas.drawRoundRect(rect, dp(14), dp(14), borderPaint);

            int avatarSize = dp(52);
            float avatarLeft = dp(14);
            float avatarTop = (h - avatarSize) / 2f;
            float avatarRadius = AvatarRadiusHelper.getRadiusPx(avatarSize, false, 16);

            rect.set(avatarLeft, avatarTop, avatarLeft + avatarSize, avatarTop + avatarSize);
            canvas.drawRoundRect(rect, avatarRadius, avatarRadius, avatarPaint);

            // Green online status dot at bottom-right of avatar
            float dotCx = avatarLeft + avatarSize - dp(6);
            float dotCy = avatarTop + avatarSize - dp(6);
            canvas.drawCircle(dotCx, dotCy, dp(7.5f), onlineRingPaint);
            canvas.drawCircle(dotCx, dotCy, dp(5.5f), onlineDotPaint);

            // Skeleton lines
            float textLeft = avatarLeft + avatarSize + dp(14);
            float textRight = w - dp(16);
            float availW = Math.max(dp(40), textRight - textLeft);

            // Title bar
            float line1Top = avatarTop + dp(4);
            rect.set(textLeft, line1Top, textLeft + availW * 0.52f, line1Top + dp(7));
            canvas.drawRoundRect(rect, dp(3.5f), dp(3.5f), skeletonPaint);

            // Time pill on top right
            float timeW = Math.min(dp(40), availW * 0.2f);
            rect.set(textRight - timeW, line1Top, textRight, line1Top + dp(7));
            canvas.drawRoundRect(rect, dp(3.5f), dp(3.5f), skeletonPaint);

            // Message line 1
            float line2Top = line1Top + dp(17);
            rect.set(textLeft, line2Top, textLeft + availW * 0.72f, line2Top + dp(6.5f));
            canvas.drawRoundRect(rect, dp(3.25f), dp(3.25f), skeletonPaint);

            // Message line 2
            float line3Top = line2Top + dp(14);
            rect.set(textLeft, line3Top, textLeft + availW * 0.48f, line3Top + dp(6.5f));
            canvas.drawRoundRect(rect, dp(3.25f), dp(3.25f), skeletonPaint);
        }
    }
}
