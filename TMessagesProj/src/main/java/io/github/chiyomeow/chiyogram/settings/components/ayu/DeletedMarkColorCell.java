package io.github.chiyomeow.chiyogram.settings.components.ayu;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;

import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;

public class DeletedMarkColorCell extends FrameLayout {

    public static final int[] PALETTE = new int[]{
            0,
            0xFFFF1744,
            0xFFD32F2F,
            0xFFD81B60,
            0xFFAB47BC,
            0xFF8E24AA,
            0xFF5E35B1,
            0xFF3949AB,
            0xFF1E88E5,
            0xFF00ACC1,
            0xFF00897B,
            0xFF43A047,
            0xFFFB8C00,
            0xFFF4511E,
    };

    public interface OnColorSelectedListener {
        void onColorSelected(int color);
    }

    private final ColorSwatchView[] swatchViews = new ColorSwatchView[PALETTE.length];
    private int selectedColor;
    private OnColorSelectedListener listener;

    public DeletedMarkColorCell(Context context) {
        super(context);

        HorizontalScrollView scrollView = new HorizontalScrollView(context);
        scrollView.setHorizontalScrollBarEnabled(false);
        scrollView.setOverScrollMode(OVER_SCROLL_NEVER);

        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.HORIZONTAL);
        container.setGravity(Gravity.CENTER_VERTICAL);
        container.setPadding(dp(12), dp(10), dp(12), dp(10));

        for (int i = 0; i < PALETTE.length; i++) {
            final int color = PALETTE[i];
            ColorSwatchView swatch = new ColorSwatchView(context, color);
            swatch.setOnClickListener(v -> {
                setSelectedColor(color);
                if (listener != null) {
                    listener.onColorSelected(color);
                }
            });
            swatchViews[i] = swatch;
            container.addView(swatch, LayoutHelper.createLinear(44, 44, Gravity.CENTER_VERTICAL, 2, 0, 2, 0));
        }

        scrollView.addView(container, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        addView(scrollView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
    }

    public void setSelectedColor(int color) {
        this.selectedColor = color;
        for (ColorSwatchView swatch : swatchViews) {
            if (swatch != null) {
                swatch.setSelectedSwatch(swatch.color == color);
            }
        }
    }

    public void setOnColorSelectedListener(OnColorSelectedListener listener) {
        this.listener = listener;
    }

    private static class ColorSwatchView extends View {
        final int color;
        private boolean selected;
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        ColorSwatchView(Context context, int color) {
            super(context);
            this.color = color;
            ringPaint.setStyle(Paint.Style.STROKE);
            ringPaint.setStrokeWidth(dp(2.5f));
            setBackground(Theme.createSelectorDrawable(Theme.getColor(Theme.key_listSelector), Theme.RIPPLE_MASK_CIRCLE_20DP));
        }

        void setSelectedSwatch(boolean selected) {
            if (this.selected != selected) {
                this.selected = selected;
                invalidate();
            }
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            int displayColor = color == 0 ? 0xFF9EA5AD : color;
            fillPaint.setColor(displayColor);
            if (selected) {
                ringPaint.setColor(displayColor);
                float outerRadius = dp(18.5f);
                float innerRadius = dp(14.5f);
                canvas.drawCircle(cx, cy, outerRadius, ringPaint);
                canvas.drawCircle(cx, cy, innerRadius, fillPaint);
            } else {
                canvas.drawCircle(cx, cy, dp(18f), fillPaint);
            }
        }
    }
}
