package io.github.chiyomeow.chiyogram.settings.components.preview;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.view.Gravity;
import android.view.MotionEvent;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;

import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.FilterTabsView;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.blur3.drawable.BlurredBackgroundDrawable;
import org.telegram.ui.Components.blur3.drawable.color.impl.BlurredBackgroundProviderImpl;
import org.telegram.utils.glass.source.GlassSourceColor;

import io.github.chiyomeow.chiyogram.features.appearance.dialogs.DialogAppearanceConfig;
import io.github.chiyomeow.chiyogram.features.appearance.theme.ThemeConfig;

@SuppressLint("ViewConstructor")
public class FolderTabsPreviewCell extends FrameLayout {

    private static final int TAB_ALL = Integer.MAX_VALUE;
    private static final int TAB_CONTACTS = 1;
    private static final int TAB_GROUPS = 2;
    private static final int TAB_CHANNELS = 3;
    private static final int TAB_BOTS = 4;

    private final FilterTabsView filterTabsView;
    private final GlassSourceColor glassSourceColor;
    private final BlurredBackgroundDrawable glassBackground;
    private final Theme.ResourcesProvider resourcesProvider;
    private boolean needDivider = true;

    public FolderTabsPreviewCell(Context context, Theme.ResourcesProvider resourcesProvider) {
        super(context);
        this.resourcesProvider = resourcesProvider;
        setWillNotDraw(false);
        setBackgroundColor(Color.TRANSPARENT);
        setPadding(dp(8), dp(6), dp(8), dp(6));

        glassSourceColor = new GlassSourceColor();
        glassSourceColor.setColor(Theme.getColor(Theme.key_windowBackgroundWhite, resourcesProvider));
        glassBackground = new BlurredBackgroundDrawable(glassSourceColor);
        glassBackground.setColorProvider(BlurredBackgroundProviderImpl.topPanelTabs(resourcesProvider));
        glassBackground.setRadius(dp(18));
        glassBackground.setPadding(dp(6.666f));

        filterTabsView = new FilterTabsView(context, resourcesProvider) {
            @Override
            public boolean onInterceptTouchEvent(MotionEvent ev) {
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                return super.onInterceptTouchEvent(ev);
            }
        };
        filterTabsView.setPadding(0, dp(7), 0, dp(7));
        filterTabsView.setBlurredBackground(glassBackground);
        filterTabsView.setDelegate(new FilterTabsView.FilterTabsViewDelegate() {
            @Override
            public void onPageSelected(FilterTabsView.Tab tab, boolean forward) {
            }

            @Override
            public void onPageScrolled(float progress) {
            }

            @Override
            public void onSamePageSelected() {
            }

            @Override
            public int getTabCounter(int tabId) {
                int ignoreMode = DialogAppearanceConfig.getIgnoreUnreadCount();
                if (ignoreMode == DialogAppearanceConfig.UNREAD_EXCLUDE_ALL) {
                    return 0;
                }
                return switch (tabId) {
                    case TAB_ALL -> 56;
                    case TAB_CONTACTS -> ignoreMode == DialogAppearanceConfig.UNREAD_EXCLUDE_MUTED ? 0 : 28;
                    case TAB_CHANNELS -> ignoreMode == DialogAppearanceConfig.UNREAD_EXCLUDE_MUTED ? 0 : 14;
                    default -> 0;
                };
            }

            @Override
            public boolean didSelectTab(FilterTabsView.TabView tabView, boolean selected) {
                // Prevent long-press folder editing/popup in settings preview
                return false;
            }

            @Override
            public boolean isTabMenuVisible() {
                return false;
            }

            @Override
            public void onDeletePressed(int id) {
            }

            @Override
            public void onPageReorder(int fromId, int toId) {
            }

            @Override
            public boolean canPerformActions() {
                return true;
            }
        });

        addView(filterTabsView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER));
        updatePreview();
    }

    public void setNeedDivider(boolean needDivider) {
        this.needDivider = needDivider;
        invalidate();
    }

    public void updatePreview() {
        glassSourceColor.setColor(Theme.getColor(Theme.key_windowBackgroundWhite, resourcesProvider));
        glassBackground.updateColors();

        int previousSelectedId = filterTabsView.getCurrentTabId();
        boolean hideAll = DialogAppearanceConfig.HIDE_ALL_TAB.get();
        if (hideAll && previousSelectedId == TAB_ALL) {
            previousSelectedId = TAB_CONTACTS;
        }

        filterTabsView.removeTabs();
        filterTabsView.resetTabId();

        if (!hideAll) {
            filterTabsView.addTab(TAB_ALL, 0, getString(R.string.FilterAllChatsShort), "\uD83D\uDCAC", null, false, true, false);
        }
        filterTabsView.addTab(TAB_CONTACTS, 1, getString(R.string.FilterContacts), "\uD83D\uDC64", null, false, false, false);
        filterTabsView.addTab(TAB_GROUPS, 2, getString(R.string.FilterGroups), "\uD83D\uDC65", null, false, false, false);
        filterTabsView.addTab(TAB_CHANNELS, 3, getString(R.string.FilterChannels), "\uD83D\uDCE2", null, false, false, false);
        filterTabsView.addTab(TAB_BOTS, 4, getString(R.string.FilterBots), "\uD83E\uDD16", null, false, false, false);

        filterTabsView.finishAddingTabs(false);
        if (previousSelectedId != -1) {
            int pos = -1;
            for (int i = 0; i < filterTabsView.getTabsCount(); i++) {
                FilterTabsView.Tab tab = filterTabsView.getTab(i);
                if (tab != null && tab.id == previousSelectedId) {
                    pos = i;
                    break;
                }
            }
            if (pos >= 0) {
                filterTabsView.selectTabWithId(previousSelectedId, 1f);
            }
        }
        filterTabsView.updateColors();
        filterTabsView.requestLayout();
        filterTabsView.invalidate();
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        if (needDivider && !ThemeConfig.isHideDividers()) {
            canvas.drawLine(dp(20), getMeasuredHeight() - 1, getMeasuredWidth() - dp(20), getMeasuredHeight() - 1, Theme.dividerPaint);
        }
    }
}
