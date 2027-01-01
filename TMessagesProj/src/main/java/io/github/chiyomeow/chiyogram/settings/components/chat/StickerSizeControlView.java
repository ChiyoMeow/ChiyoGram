package io.github.chiyomeow.chiyogram.settings.components.chat;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.text.TextPaint;
import android.view.Gravity;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.SeekBarView;

import io.github.chiyomeow.chiyogram.features.stickers.StickerDisplayConfig;

/**
 * Combined sticker-size slider ({@code 2..20} with preserved fractional precision) and live
 * {@link StickerSizePreviewView}, supporting RTL layout, theme switches, and clean lifecycle
 * teardown without reflection-based {@code ThemeDescription} field bindings.
 */
@SuppressLint("ViewConstructor")
public class StickerSizeControlView extends FrameLayout {

    private final StickerSizePreviewView previewView;
    private final SeekBarView sizeBar;
    private final TextPaint textPaint;
    private final Theme.ResourcesProvider resourcesProvider;
    @Nullable
    private final Runnable onStickerSizeChanged;

    public StickerSizeControlView(
            Context context,
            BaseFragment fragment,
            @Nullable Runnable onStickerSizeChanged
    ) {
        super(context);
        this.resourcesProvider = fragment.getResourceProvider();
        this.onStickerSizeChanged = onStickerSizeChanged;

        setWillNotDraw(false);

        textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        textPaint.setTextSize(AndroidUtilities.dp(16));

        int start = Math.round(StickerDisplayConfig.MIN_STICKER_SIZE);
        int end = Math.round(StickerDisplayConfig.MAX_STICKER_SIZE);

        sizeBar = new SeekBarView(context, resourcesProvider);
        sizeBar.setReportChanges(true);
        sizeBar.setSeparatorsCount(end - start + 1);
        sizeBar.setDelegate((stop, progress) -> {
            StickerDisplayConfig.setClampedStickerSize(progressToSize(progress));
            refreshPreview();
            if (this.onStickerSizeChanged != null) {
                this.onStickerSizeChanged.run();
            }
        });
        int leftMargin = LocaleController.isRTL ? 43 : 9;
        int rightMargin = LocaleController.isRTL ? 9 : 43;
        addView(sizeBar, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT, 38, Gravity.LEFT | Gravity.TOP, leftMargin, 5, rightMargin, 11));

        previewView = new StickerSizePreviewView(context, fragment);
        addView(previewView, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.LEFT | Gravity.TOP, 0, 53, 0, 0));

        syncFromConfig();
    }

    public static float sizeToProgress(float stickerSize) {
        float clamped = StickerDisplayConfig.clampStickerSize(stickerSize);
        float span = StickerDisplayConfig.MAX_STICKER_SIZE - StickerDisplayConfig.MIN_STICKER_SIZE;
        return (clamped - StickerDisplayConfig.MIN_STICKER_SIZE) / span;
    }

    public static float progressToSize(float progress) {
        float clampedProgress = Float.isFinite(progress) ? Math.max(0f, Math.min(1f, progress)) : 0f;
        float span = StickerDisplayConfig.MAX_STICKER_SIZE - StickerDisplayConfig.MIN_STICKER_SIZE;
        return StickerDisplayConfig.clampStickerSize(
                StickerDisplayConfig.MIN_STICKER_SIZE + span * clampedProgress);
    }

    public void syncFromConfig() {
        sizeBar.setProgress(sizeToProgress(StickerDisplayConfig.STICKER_SIZE.get()));
        refreshPreview();
    }

    public void refreshPreview() {
        super.invalidate();
        if (previewView != null) {
            previewView.invalidate();
        }
        if (sizeBar != null) {
            sizeBar.invalidate();
        }
    }

    public void updateColors() {
        if (previewView != null) {
            previewView.updateColors();
        }
        refreshPreview();
    }

    public void cleanup() {
        if (previewView != null) {
            previewView.cleanup();
        }
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        textPaint.setColor(Theme.getColor(Theme.key_windowBackgroundWhiteValueText, resourcesProvider));
        String label = String.valueOf(Math.round(StickerDisplayConfig.STICKER_SIZE.get()));
        float x = LocaleController.isRTL
                ? AndroidUtilities.dp(16)
                : getMeasuredWidth() - AndroidUtilities.dp(39);
        canvas.drawText(label, x, AndroidUtilities.dp(28), textPaint);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        sizeBar.setProgress(sizeToProgress(StickerDisplayConfig.STICKER_SIZE.get()));
    }

    @Override
    public void invalidate() {
        refreshPreview();
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        cleanup();
    }
}
