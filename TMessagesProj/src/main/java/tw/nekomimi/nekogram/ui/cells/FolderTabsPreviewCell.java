package tw.nekomimi.nekogram.ui.cells;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.text.TextPaint;
import android.view.View;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;

import java.util.ArrayList;
import java.util.List;

import tw.nekomimi.nekogram.NekoConfig;
import tw.nekomimi.nekogram.NekoXConfig;
import xyz.nextalone.nagram.NaConfig;

@SuppressLint("ViewConstructor")
public class FolderTabsPreviewCell extends FrameLayout {

    private final TabsPreviewView previewView;
    private boolean needDivider = true;

    public FolderTabsPreviewCell(Context context) {
        super(context);
        setWillNotDraw(false);
        setBackgroundColor(Color.TRANSPARENT);
        setPadding(dp(12), dp(12), dp(12), dp(12));

        previewView = new TabsPreviewView(context);
        addView(previewView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 46));
    }

    public void setNeedDivider(boolean needDivider) {
        this.needDivider = needDivider;
        invalidate();
    }

    public void updatePreview() {
        previewView.rebuildTabs();
        previewView.invalidate();
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        if (needDivider && !NaConfig.INSTANCE.getHideDividers().Bool()) {
            canvas.drawLine(dp(20), getMeasuredHeight() - 1, getMeasuredWidth() - dp(20), getMeasuredHeight() - 1, Theme.dividerPaint);
        }
    }

    private static class SampleTab {
        final String title;
        final int count;
        final boolean muted;
        final int iconRes;

        SampleTab(String title, int count, boolean muted, int iconRes) {
            this.title = title;
            this.count = count;
            this.muted = muted;
            this.iconRes = iconRes;
        }
    }

    private static class TabsPreviewView extends View {
        private final Paint containerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint containerBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint activePillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint activeStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint badgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint badgeTextPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final List<SampleTab> tabs = new ArrayList<>();

        TabsPreviewView(Context context) {
            super(context);
            containerBorderPaint.setStyle(Paint.Style.STROKE);
            containerBorderPaint.setStrokeWidth(dp(1));
            activeStrokePaint.setStyle(Paint.Style.STROKE);
            activeStrokePaint.setStrokeWidth(dp(1.2f));
            textPaint.setTextSize(dp(13));
            textPaint.setTypeface(AndroidUtilities.bold());
            badgeTextPaint.setTextSize(dp(11));
            badgeTextPaint.setTypeface(AndroidUtilities.bold());
            rebuildTabs();
        }

        void rebuildTabs() {
            tabs.clear();
            if (!NekoConfig.hideAllTab.Bool()) {
                tabs.add(new SampleTab(getString(R.string.FilterAllChatsShort), 56, false, R.drawable.filter_all));
            }
            tabs.add(new SampleTab(getString(R.string.FilterContacts), 28, true, R.drawable.filter_private));
            tabs.add(new SampleTab(getString(R.string.FilterGroups), 0, false, R.drawable.filter_group));
            tabs.add(new SampleTab(getString(R.string.FilterChannels), 14, true, R.drawable.filter_channels));
            tabs.add(new SampleTab(getString(R.string.FilterBots), 0, false, R.drawable.filter_bots));
        }

        private int getVisibleCount(SampleTab tab) {
            if (tab.count <= 0) return 0;
            int ignoreMode = NaConfig.INSTANCE.getIgnoreUnreadCount().Int();
            if (ignoreMode == NekoConfig.DIALOG_FILTER_EXCLUDE_ALL) return 0;
            if (ignoreMode == NekoConfig.DIALOG_FILTER_EXCLUDE_MUTED && tab.muted) return 0;
            return tab.count;
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            int w = getMeasuredWidth();
            int h = getMeasuredHeight();
            if (w <= 0 || h <= 0 || tabs.isEmpty()) return;

            int bg = Theme.getColor(Theme.key_windowBackgroundWhite);
            int grayBg = Theme.getColor(Theme.key_windowBackgroundGray);
            int pillBg = ColorUtils.blendARGB(bg, grayBg, 0.55f);
            int accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4);
            int inactiveText = Theme.getColor(Theme.key_windowBackgroundWhiteGrayText);
            int mutedBadgeBg = ColorUtils.setAlphaComponent(inactiveText, 95);

            int titleType = NekoConfig.tabsTitleType.Int();
            boolean showIcon = titleType == NekoXConfig.TITLE_TYPE_ICON || titleType == NekoXConfig.TITLE_TYPE_MIX;
            boolean showText = titleType != NekoXConfig.TITLE_TYPE_ICON;
            boolean indicatorStroke = NaConfig.INSTANCE.getFolderTabIndicatorStroke().Bool();

            int iconSize = dp(titleType == NekoXConfig.TITLE_TYPE_ICON ? 19 : 15);
            int badgeH = dp(18);
            float tabPadH = dp(10);
            float tabGap = dp(2);

            float[] tabWidths = new float[tabs.size()];
            float totalTabsW = dp(12); // outer left+right inset
            for (int i = 0; i < tabs.size(); i++) {
                SampleTab tab = tabs.get(i);
                float contentW = 0;
                if (showIcon) {
                    contentW += iconSize;
                }
                if (showText) {
                    if (contentW > 0) contentW += dp(4);
                    contentW += textPaint.measureText(tab.title);
                }
                int count = getVisibleCount(tab);
                if (count > 0) {
                    String cs = String.valueOf(count);
                    float bw = Math.max(badgeH, badgeTextPaint.measureText(cs) + dp(10));
                    contentW += dp(5) + bw;
                }
                tabWidths[i] = contentW + tabPadH * 2;
                totalTabsW += tabWidths[i];
                if (i < tabs.size() - 1) totalTabsW += tabGap;
            }

            float containerW = Math.min(w - dp(4), Math.max(totalTabsW, Math.min(w - dp(12), dp(260))));
            float scale = totalTabsW > containerW ? (containerW - dp(8)) / (totalTabsW - dp(8)) : 1f;
            float containerLeft = (w - containerW) / 2f;
            float containerTop = dp(2);
            float containerBottom = h - dp(2);
            float containerRadius = (containerBottom - containerTop) / 2f;

            containerPaint.setColor(pillBg);
            containerBorderPaint.setColor(ColorUtils.setAlphaComponent(inactiveText, 36));
            rect.set(containerLeft, containerTop, containerLeft + containerW, containerBottom);
            canvas.drawRoundRect(rect, containerRadius, containerRadius, containerPaint);
            canvas.drawRoundRect(rect, containerRadius, containerRadius, containerBorderPaint);

            canvas.save();
            if (scale < 1f) {
                canvas.scale(scale, 1f, w / 2f, h / 2f);
            }

            float startX = (w - totalTabsW) / 2f + dp(6);
            float cy = (containerTop + containerBottom) / 2f;
            Paint.FontMetrics tfm = textPaint.getFontMetrics();
            float textBaseline = cy - (tfm.ascent + tfm.descent) / 2f;
            Paint.FontMetrics bfm = badgeTextPaint.getFontMetrics();
            float badgeBaseline = cy - (bfm.ascent + bfm.descent) / 2f;

            for (int i = 0; i < tabs.size(); i++) {
                SampleTab tab = tabs.get(i);
                boolean active = (i == 0);
                float tw = tabWidths[i];

                if (active) {
                    float pillTop = containerTop + dp(4);
                    float pillBottom = containerBottom - dp(4);
                    float pillRad = (pillBottom - pillTop) / 2f;
                    rect.set(startX, pillTop, startX + tw, pillBottom);
                    activePillPaint.setColor(ColorUtils.setAlphaComponent(accent, 34));
                    canvas.drawRoundRect(rect, pillRad, pillRad, activePillPaint);
                    if (indicatorStroke) {
                        activeStrokePaint.setColor(ColorUtils.setAlphaComponent(accent, 115));
                        canvas.drawRoundRect(rect, pillRad, pillRad, activeStrokePaint);
                    }
                }

                float x = startX + tabPadH;
                int fgColor = active ? accent : inactiveText;

                if (showIcon) {
                    Drawable icon = ContextCompat.getDrawable(getContext(), tab.iconRes);
                    if (icon != null) {
                        icon = icon.mutate();
                        icon.setColorFilter(new PorterDuffColorFilter(fgColor, PorterDuff.Mode.SRC_IN));
                        int il = Math.round(x);
                        int it = Math.round(cy - iconSize / 2f);
                        icon.setBounds(il, it, il + iconSize, it + iconSize);
                        icon.draw(canvas);
                    }
                    x += iconSize + (showText ? dp(4) : 0);
                }

                if (showText) {
                    textPaint.setColor(fgColor);
                    canvas.drawText(tab.title, x, textBaseline, textPaint);
                    x += textPaint.measureText(tab.title);
                }

                int count = getVisibleCount(tab);
                if (count > 0) {
                    x += dp(5);
                    String cs = String.valueOf(count);
                    float bw = Math.max(badgeH, badgeTextPaint.measureText(cs) + dp(10));
                    rect.set(x, cy - badgeH / 2f, x + bw, cy + badgeH / 2f);
                    badgePaint.setColor(active ? accent : mutedBadgeBg);
                    canvas.drawRoundRect(rect, badgeH / 2f, badgeH / 2f, badgePaint);

                    badgeTextPaint.setColor(Color.WHITE);
                    float bTextW = badgeTextPaint.measureText(cs);
                    canvas.drawText(cs, x + (bw - bTextW) / 2f, badgeBaseline, badgeTextPaint);
                }

                startX += tw + tabGap;
            }

            canvas.restore();
        }
    }
}
