package io.github.chiyomeow.chiyogram.settings.components.preview;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.blur3.drawable.BlurredBackgroundDrawable;
import org.telegram.ui.Components.blur3.drawable.color.impl.BlurredBackgroundProviderImpl;
import org.telegram.ui.Components.glass.GlassTabView;
import org.telegram.utils.glass.source.GlassSourceColor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import io.github.chiyomeow.chiyogram.features.appearance.avatars.AvatarRadiusHelper;
import io.github.chiyomeow.chiyogram.features.appearance.navigation.MainTabsHelper;

@SuppressLint("ViewConstructor")
public class BottomBarPreviewCell extends FrameLayout {

    public interface Callback {
        void onTabsChanged();
        void onChatsTabProtected();
        default void onSettingsTabPinned() {}
    }

    private final CapsuleLayout capsuleLayout;

    public BottomBarPreviewCell(Context context, Theme.ResourcesProvider resourcesProvider, Callback callback) {
        super(context);
        setBackgroundColor(Color.TRANSPARENT);
        setClipChildren(false);
        setClipToPadding(false);
        setPadding(dp(12), dp(12), dp(12), dp(12));

        capsuleLayout = new CapsuleLayout(context, resourcesProvider, callback);
        addView(capsuleLayout, LayoutHelper.createFrame(
                LayoutHelper.MATCH_PARENT,
                MainTabsHelper.getMainTabsHeightWithMargins(),
                Gravity.CENTER
        ));
    }

    public void updatePreview() {
        capsuleLayout.reloadFromConfig();
        LayoutParams lp = (LayoutParams) capsuleLayout.getLayoutParams();
        int targetHeight = dp(MainTabsHelper.getMainTabsHeightWithMargins());
        if (lp != null && lp.height != targetHeight) {
            lp.height = targetHeight;
            capsuleLayout.setLayoutParams(lp);
        }
    }

    private static class CapsuleLayout extends FrameLayout {
        private final Callback callback;
        private final Theme.ResourcesProvider resourcesProvider;
        private final GlassSourceColor glassSourceColor;
        private final BlurredBackgroundDrawable glassBackground;
        private final Map<String, GlassTabView> tabViews = new HashMap<>();
        private final GlassTabView contactsTabView;
        private final GlassTabView newsTabView;
        private final Paint dragHaloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF haloRect = new RectF();

        private List<String> tabKeys = new ArrayList<>();
        private int touchedIndex = -1;
        private int draggingIndex = -1;
        private float downX;
        private float downY;
        private float dragCenterX;
        private boolean isDragging;
        private final int touchSlop;
        private final Runnable longPressRunnable;

        CapsuleLayout(Context context, Theme.ResourcesProvider resourcesProvider, Callback callback) {
            super(context);
            this.resourcesProvider = resourcesProvider;
            this.callback = callback;
            this.touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
            setClipChildren(false);
            setClipToPadding(false);

            glassSourceColor = new GlassSourceColor();
            glassSourceColor.setColor(Theme.getColor(Theme.key_windowBackgroundWhite, resourcesProvider));
            glassBackground = new BlurredBackgroundDrawable(glassSourceColor);
            glassBackground.setColorProvider(BlurredBackgroundProviderImpl.mainTabs(resourcesProvider));
            setBackground(glassBackground);

            int currentAccount = UserConfig.selectedAccount;
            tabViews.put(MainTabsHelper.TAB_CHATS, GlassTabView.createMainTab(context, resourcesProvider, GlassTabView.TabAnimation.CHATS, R.string.MainTabsChats));
            contactsTabView = GlassTabView.createMainTab(context, resourcesProvider, GlassTabView.TabAnimation.CONTACTS, R.string.MainTabsContacts);
            newsTabView = GlassTabView.createMainTab(context, resourcesProvider, GlassTabView.TabAnimation.NEWS, R.string.NewsTitle);
            tabViews.put(MainTabsHelper.TAB_CONTACTS, contactsTabView);
            tabViews.put(MainTabsHelper.TAB_SETTINGS, GlassTabView.createMainTab(context, resourcesProvider, GlassTabView.TabAnimation.SETTINGS, R.string.Settings));
            tabViews.put(MainTabsHelper.TAB_PROFILE, GlassTabView.createAvatar(context, resourcesProvider, currentAccount, R.string.MainTabsProfile));
            tabViews.put(MainTabsHelper.TAB_CALLS, GlassTabView.createMainTab(context, resourcesProvider, GlassTabView.TabAnimation.CALLS, R.string.MainTabsCalls));

            for (GlassTabView tabView : tabViews.values()) {
                tabView.setSkipDrawSelector(true);
                addView(tabView);
            }
            newsTabView.setSkipDrawSelector(true);
            newsTabView.setVisibility(View.GONE);
            addView(newsTabView);

            longPressRunnable = () -> {
                if (touchedIndex >= 0 && touchedIndex < tabKeys.size()) {
                    if (MainTabsHelper.TAB_SETTINGS.equals(tabKeys.get(touchedIndex))) {
                        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP, HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
                        touchedIndex = -1;
                        if (callback != null) {
                            callback.onSettingsTabPinned();
                        }
                        return;
                    }
                    isDragging = true;
                    draggingIndex = touchedIndex;
                    if (getParent() != null) {
                        getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS, HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
                    GlassTabView dragged = tabViews.get(tabKeys.get(draggingIndex));
                    if (dragged != null) {
                        dragged.bringToFront();
                        dragged.animate().scaleX(1.08f).scaleY(1.08f).setDuration(140).start();
                    }
                    invalidate();
                }
            };

            reloadFromConfig();
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            removeCallbacks(longPressRunnable);
        }

        void reloadFromConfig() {
            tabKeys = new ArrayList<>(MainTabsHelper.getOrderedAllTabs());
            boolean newsSlotActive = MessagesController.getInstance(UserConfig.selectedAccount).newsFeedAllowed();
            tabViews.put(MainTabsHelper.TAB_CONTACTS, newsSlotActive ? newsTabView : contactsTabView);
            newsTabView.setVisibility(newsSlotActive ? View.VISIBLE : View.GONE);
            contactsTabView.setVisibility(newsSlotActive ? View.GONE : View.VISIBLE);

            boolean compact = MainTabsHelper.isMainTabsHideTitleStyle();
            int margin = MainTabsHelper.getMainTabsMargin();
            int pad = dp(margin + 4);
            setPadding(pad, pad, pad, pad);

            glassSourceColor.setColor(Theme.getColor(Theme.key_windowBackgroundWhite, resourcesProvider));
            glassBackground.setRadius(dp(MainTabsHelper.getMainTabsHeight() / 2f));
            glassBackground.setPadding(dp(margin - 0.334f));
            glassBackground.updateColors();

            for (Map.Entry<String, GlassTabView> entry : tabViews.entrySet()) {
                GlassTabView tab = entry.getValue();
                tab.setMainTabsCompact(compact);
                tab.setAlpha(MainTabsHelper.isTabVisible(entry.getKey()) ? 1f : 0.34f);
                tab.updateColorsLottie();
                if (MainTabsHelper.TAB_PROFILE.equals(entry.getKey()) && tab.getBackupImageView() != null) {
                    tab.getBackupImageView().setRoundRadius(AvatarRadiusHelper.getRadiusDpPx(11, false, 6));
                }
            }
            requestLayout();
            invalidate();
        }

        private float getInnerLeft() {
            return getPaddingLeft();
        }

        private float getSlotWidth() {
            int count = Math.max(1, tabKeys.size());
            return Math.max(1f, (getMeasuredWidth() - getPaddingLeft() - getPaddingRight()) / (float) count);
        }

        private int findIndexForX(float x) {
            float slotW = getSlotWidth();
            int idx = (int) ((x - getInnerLeft()) / slotW);
            if (idx < 0) idx = 0;
            if (idx >= tabKeys.size()) idx = tabKeys.size() - 1;
            return idx;
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int totalWidth = MeasureSpec.getSize(widthMeasureSpec);
            int totalHeight = dp(MainTabsHelper.getMainTabsHeightWithMargins());
            int innerW = Math.max(0, totalWidth - getPaddingLeft() - getPaddingRight());
            int innerH = Math.max(0, totalHeight - getPaddingTop() - getPaddingBottom());
            int count = Math.max(1, tabKeys.size());
            int slotW = innerW / count;

            int childWSpec = MeasureSpec.makeMeasureSpec(slotW, MeasureSpec.EXACTLY);
            int childHSpec = MeasureSpec.makeMeasureSpec(innerH, MeasureSpec.EXACTLY);
            for (GlassTabView tab : tabViews.values()) {
                tab.measure(childWSpec, childHSpec);
            }
            setMeasuredDimension(totalWidth, totalHeight);
        }

        @Override
        protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            int innerLeft = getPaddingLeft();
            int innerTop = getPaddingTop();
            int innerW = Math.max(0, (right - left) - getPaddingLeft() - getPaddingRight());
            int innerH = Math.max(0, (bottom - top) - getPaddingTop() - getPaddingBottom());
            int count = Math.max(1, tabKeys.size());
            float slotW = innerW / (float) count;

            for (int i = 0; i < tabKeys.size(); i++) {
                GlassTabView tab = tabViews.get(tabKeys.get(i));
                if (tab == null) continue;
                int l = Math.round(innerLeft + i * slotW);
                int r = Math.round(innerLeft + (i + 1) * slotW);
                tab.layout(l, innerTop, r, innerTop + innerH);
                if (!isDragging || i != draggingIndex) {
                    tab.setTranslationX(0f);
                }
            }
        }

        @Override
        protected void dispatchDraw(@NonNull Canvas canvas) {
            if (isDragging && draggingIndex >= 0 && draggingIndex < tabKeys.size()) {
                float slotW = getSlotWidth();
                int accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4, resourcesProvider);
                dragHaloPaint.setColor(ColorUtils.setAlphaComponent(accent, 34));
                float pillW = Math.max(dp(46), slotW - dp(4));
                float pillTop = getPaddingTop();
                float pillBottom = getMeasuredHeight() - getPaddingBottom();
                float pillH = Math.max(dp(24), pillBottom - pillTop);
                haloRect.set(dragCenterX - pillW / 2f, pillTop, dragCenterX + pillW / 2f, pillTop + pillH);
                canvas.drawRoundRect(haloRect, pillH / 2f, pillH / 2f, dragHaloPaint);
            }
            super.dispatchDraw(canvas);
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent ev) {
            return true;
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean onTouchEvent(MotionEvent event) {
            int action = event.getActionMasked();
            float x = event.getX();
            float y = event.getY();

            if (action == MotionEvent.ACTION_DOWN) {
                downX = x;
                downY = y;
                dragCenterX = x;
                touchedIndex = findIndexForX(x);
                isDragging = false;
                draggingIndex = -1;
                removeCallbacks(longPressRunnable);
                postDelayed(longPressRunnable, 300);
                return true;
            } else if (action == MotionEvent.ACTION_MOVE) {
                if (isDragging && draggingIndex >= 0 && draggingIndex < tabKeys.size()) {
                    float slotW = getSlotWidth();
                    float minX = getInnerLeft() + slotW / 2f;
                    float maxX = getMeasuredWidth() - getPaddingRight() - slotW / 2f;
                    dragCenterX = Math.max(minX, Math.min(maxX, x));

                    int targetIndex = findIndexForX(dragCenterX);
                    if (targetIndex != draggingIndex && targetIndex >= 0 && targetIndex < tabKeys.size()
                            && !MainTabsHelper.TAB_SETTINGS.equals(tabKeys.get(targetIndex))) {
                        String draggedKey = tabKeys.remove(draggingIndex);
                        tabKeys.add(targetIndex, draggedKey);
                        MainTabsHelper.normalizeSettingsPosition(tabKeys);
                        draggingIndex = tabKeys.indexOf(draggedKey);
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK, HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
                        requestLayout();
                    }

                    GlassTabView dragged = tabViews.get(tabKeys.get(draggingIndex));
                    if (dragged != null) {
                        float baseCenterX = getInnerLeft() + slotW * (draggingIndex + 0.5f);
                        dragged.setTranslationX(dragCenterX - baseCenterX);
                    }
                    invalidate();
                    return true;
                } else if (Math.abs(x - downX) > touchSlop || Math.abs(y - downY) > touchSlop) {
                    removeCallbacks(longPressRunnable);
                    touchedIndex = -1;
                }
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                removeCallbacks(longPressRunnable);
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(false);
                }
                if (isDragging) {
                    GlassTabView dragged = (draggingIndex >= 0 && draggingIndex < tabKeys.size())
                            ? tabViews.get(tabKeys.get(draggingIndex)) : null;
                    isDragging = false;
                    draggingIndex = -1;
                    if (dragged != null) {
                        dragged.animate().translationX(0f).scaleX(1f).scaleY(1f).setDuration(150).start();
                    }
                    MainTabsHelper.setOrderedAllTabs(tabKeys);
                    reloadFromConfig();
                    if (callback != null) {
                        callback.onTabsChanged();
                    }
                } else if (action == MotionEvent.ACTION_UP && touchedIndex >= 0 && touchedIndex < tabKeys.size()) {
                    String key = tabKeys.get(touchedIndex);
                    if (MainTabsHelper.TAB_CHATS.equals(key)) {
                        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                        if (callback != null) {
                            callback.onChatsTabProtected();
                        }
                    } else {
                        boolean newVisible = !MainTabsHelper.isTabVisible(key);
                        MainTabsHelper.setTabVisible(key, newVisible);
                        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                        reloadFromConfig();
                        if (callback != null) {
                            callback.onTabsChanged();
                        }
                    }
                }
                touchedIndex = -1;
                return true;
            }
            return super.onTouchEvent(event);
        }
    }
}
