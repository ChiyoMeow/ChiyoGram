package tw.nekomimi.nekogram.ui.cells;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.SnowflakesEffect;

import tw.nekomimi.nekogram.NekoConfig;
import tw.nekomimi.nekogram.helpers.TypefaceHelper;
import xyz.nextalone.nagram.NaConfig;

@SuppressLint("ViewConstructor")
public class DialogsHeaderPreviewCell extends FrameLayout {

    private final PreviewBarView previewBar;
    private boolean needDivider = true;

    public DialogsHeaderPreviewCell(Context context, Runnable onHeaderClick) {
        super(context);
        setWillNotDraw(false);
        setBackgroundColor(Color.TRANSPARENT);
        setPadding(dp(16), dp(12), dp(16), dp(12));

        previewBar = new PreviewBarView(context);
        if (onHeaderClick != null) {
            previewBar.setOnClickListener(v -> onHeaderClick.run());
        }
        addView(previewBar, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 54));
    }

    public void setNeedDivider(boolean needDivider) {
        this.needDivider = needDivider;
        invalidate();
    }

    public void updatePreview() {
        previewBar.updateState();
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        if (needDivider && !NaConfig.INSTANCE.getHideDividers().Bool()) {
            canvas.drawLine(dp(20), getMeasuredHeight() - 1, getMeasuredWidth() - dp(20), getMeasuredHeight() - 1, Theme.dividerPaint);
        }
    }

    private static class PreviewBarView extends View {
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint titlePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final Path clipPath = new Path();
        private final Drawable moreDrawable;
        private SnowflakesEffect snowflakesEffect;
        private String titleText = "";
        private boolean centered;
        private boolean showSnow;

        PreviewBarView(Context context) {
            super(context);
            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setStrokeWidth(dp(1));
            titlePaint.setTextSize(dp(20));
            titlePaint.setTypeface(AndroidUtilities.bold());
            Drawable d = ContextCompat.getDrawable(context, R.drawable.ic_ab_other);
            moreDrawable = d != null ? d.mutate() : null;
            updateState();
        }

        void updateState() {
            CharSequence seq = TypefaceHelper.getTitleText(UserConfig.selectedAccount);
            titleText = seq != null ? seq.toString().trim() : "ChiyoGram";
            if (titleText.isEmpty()) {
                titleText = "ChiyoGram";
            }
            int centerType = NaConfig.INSTANCE.getCenterActionBarTitleType().Int();
            centered = NaConfig.INSTANCE.getCenterActionBarTitle().Bool() && (centerType == 1 || centerType == 3);
            showSnow = NaConfig.INSTANCE.getForceSnowEffect().Bool() || NekoConfig.actionBarDecoration.Int() == 1;
            if (showSnow && snowflakesEffect == null) {
                snowflakesEffect = new SnowflakesEffect(0);
            } else if (!showSnow) {
                snowflakesEffect = null;
            }
            invalidate();
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            int w = getMeasuredWidth();
            int h = getMeasuredHeight();
            if (w <= 0 || h <= 0) return;

            int bg = Theme.getColor(Theme.key_windowBackgroundWhite);
            int grayBg = Theme.getColor(Theme.key_windowBackgroundGray);
            int cardColor = ColorUtils.blendARGB(bg, grayBg, 0.55f);
            int accentColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlueHeader);
            int iconColor = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText);

            bgPaint.setColor(cardColor);
            borderPaint.setColor(ColorUtils.setAlphaComponent(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText), 38));
            titlePaint.setColor(accentColor);

            float radius = dp(16);
            rect.set(dp(0.5f), dp(0.5f), w - dp(0.5f), h - dp(0.5f));
            canvas.drawRoundRect(rect, radius, radius, bgPaint);

            if (showSnow && snowflakesEffect != null) {
                canvas.save();
                clipPath.rewind();
                clipPath.addRoundRect(rect, radius, radius, Path.Direction.CW);
                canvas.clipPath(clipPath);
                snowflakesEffect.setForcedColor(ColorUtils.setAlphaComponent(accentColor, 140));
                snowflakesEffect.onDraw(this, canvas);
                canvas.restore();
            }

            canvas.drawRoundRect(rect, radius, radius, borderPaint);

            float maxTextWidth = Math.max(dp(40), w - dp(centered ? 96 : 68));
            CharSequence ellipsized = TextUtils.ellipsize(titleText, titlePaint, maxTextWidth, TextUtils.TruncateAt.END);
            float textWidth = titlePaint.measureText(ellipsized, 0, ellipsized.length());
            Paint.FontMetrics fm = titlePaint.getFontMetrics();
            float baseline = (h - fm.ascent - fm.descent) / 2f;
            float textX = centered ? (w - textWidth) / 2f : dp(18);
            canvas.drawText(ellipsized, 0, ellipsized.length(), textX, baseline, titlePaint);

            if (moreDrawable != null) {
                int iconSize = dp(22);
                int right = w - dp(14);
                int top = (h - iconSize) / 2;
                moreDrawable.setColorFilter(new PorterDuffColorFilter(iconColor, PorterDuff.Mode.SRC_IN));
                moreDrawable.setBounds(right - iconSize, top, right, top + iconSize);
                moreDrawable.draw(canvas);
            }
        }
    }
}
