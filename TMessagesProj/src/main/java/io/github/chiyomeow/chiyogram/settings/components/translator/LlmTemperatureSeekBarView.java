package io.github.chiyomeow.chiyogram.settings.components.translator;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.text.TextPaint;
import android.view.Gravity;
import android.widget.FrameLayout;

import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.SeekBarView;

import java.util.Locale;

import io.github.chiyomeow.chiyogram.features.llm.LlmConfig;

/**
 * Themed temperature slider ({@code 0.0..2.0}, step {@code 0.1}) used inside
 * {@code TranslatorSettingsActivity}, writing directly to {@link LlmConfig#LLM_TEMPERATURE}.
 */
public final class LlmTemperatureSeekBarView extends FrameLayout {

    public static final int SEPARATORS_COUNT = 21;
    public static final float MAX_TEMPERATURE = 2.0f;

    private final SeekBarView seekBar;
    private final TextPaint textPaint;
    @Nullable
    private final Theme.ResourcesProvider resourcesProvider;

    public LlmTemperatureSeekBarView(Context context, @Nullable Theme.ResourcesProvider resourcesProvider) {
        super(context);
        this.resourcesProvider = resourcesProvider;
        setWillNotDraw(false);

        textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        textPaint.setTextSize(AndroidUtilities.dp(16));

        seekBar = new SeekBarView(context, resourcesProvider);
        seekBar.setReportChanges(true);
        seekBar.setSeparatorsCount(SEPARATORS_COUNT);
        seekBar.setDelegate((stop, progress) -> {
            float value = progressToTemperature(progress);
            LlmConfig.LLM_TEMPERATURE.set(value);
            invalidate();
        });
        seekBar.setProgress(temperatureToProgress(LlmConfig.LLM_TEMPERATURE.get()));
        addView(seekBar, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT, 38, Gravity.LEFT | Gravity.TOP, 9, 5, 43, 11));
    }

    public static float progressToTemperature(float progress) {
        float clamped = Math.max(0f, Math.min(1f, Float.isFinite(progress) ? progress : 0f));
        return Math.round(clamped * 20f) / 10f;
    }

    public static float temperatureToProgress(float temperature) {
        float clamped = Math.max(0f, Math.min(MAX_TEMPERATURE, Float.isFinite(temperature) ? temperature : 0.7f));
        return clamped / MAX_TEMPERATURE;
    }

    public static String formatTemperature(float temperature) {
        return String.format(Locale.US, "%.1f", Math.max(0f, Math.min(MAX_TEMPERATURE, temperature)));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        textPaint.setColor(Theme.getColor(Theme.key_windowBackgroundWhiteValueText, resourcesProvider));
        String text = formatTemperature(LlmConfig.LLM_TEMPERATURE.get());
        canvas.drawText(text, getMeasuredWidth() - AndroidUtilities.dp(39), AndroidUtilities.dp(28), textPaint);
    }

    @SuppressLint("DrawAllocation")
    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(
                MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(AndroidUtilities.dp(54), MeasureSpec.EXACTLY)
        );
        seekBar.setProgress(temperatureToProgress(LlmConfig.LLM_TEMPERATURE.get()));
    }

    @Override
    public void invalidate() {
        super.invalidate();
        if (seekBar != null) {
            seekBar.invalidate();
        }
    }
}
