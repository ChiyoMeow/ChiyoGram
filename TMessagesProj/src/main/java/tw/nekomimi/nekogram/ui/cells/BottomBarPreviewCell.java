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
import android.text.TextUtils;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ImageReceiver;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AvatarDrawable;
import org.telegram.ui.Components.LayoutHelper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import tw.nekomimi.nekogram.helpers.AvatarRadiusHelper;
import tw.nekomimi.nekogram.helpers.MainTabsHelper;

@SuppressLint("ViewConstructor")
public class BottomBarPreviewCell extends FrameLayout {

    public interface Callback {
        void onTabsChanged();
        void onChatsTabProtected();
    }

    private final CapsuleView capsuleView;

    public BottomBarPreviewCell(Context context, Callback callback) {
        super(context);
        setBackgroundColor(Color.TRANSPARENT);
        setPadding(dp(16), dp(14), dp(16), dp(14));

        capsuleView = new CapsuleView(context, callback);
        addView(capsuleView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 72));
    }

    public void updatePreview() {
        capsuleView.reloadFromConfig();
    }

    private static class CapsuleView extends View {
        private final Callback callback;
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dragHaloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint labelPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();

        private final ImageReceiver profileAvatar = new ImageReceiver(this);
        private final AvatarDrawable profileAvatarDrawable = new AvatarDrawable();

        private List<String> tabKeys = new ArrayList<>();
        private boolean showLabels = true;

        private int touchedIndex = -1;
        private int draggingIndex = -1;
        private float downX;
        private float downY;
        private float dragCenterX;
        private boolean isDragging;
        private final int touchSlop;
        private final Runnable longPressRunnable;

        CapsuleView(Context context, Callback callback) {
            super(context);
            this.callback = callback;
            touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();

            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setStrokeWidth(dp(1));
            labelPaint.setTextSize(dp(11.5f));
            labelPaint.setTypeface(AndroidUtilities.bold());

            int currentAccount = UserConfig.selectedAccount;
            TLRPC.User self = UserConfig.getInstance(currentAccount).getCurrentUser();
            profileAvatar.setCurrentAccount(currentAccount);
            if (self != null) {
                profileAvatarDrawable.setInfo(currentAccount, self);
                profileAvatar.setForUserOrChat(self, profileAvatarDrawable);
            } else {
                profileAvatarDrawable.setInfo(0, "U", null);
                profileAvatar.setImage(null, null, profileAvatarDrawable, null, null, 0);
            }
            profileAvatar.setRoundRadius(AvatarRadiusHelper.getRadiusPx(dp(24), false, 8));

            longPressRunnable = () -> {
                if (touchedIndex >= 0 && touchedIndex < tabKeys.size()) {
                    isDragging = true;
                    draggingIndex = touchedIndex;
                    if (getParent() != null) {
                        getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    performHapticFeedback(HapticFeedbackConstants.LONG_PRESS, HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
                    invalidate();
                }
            };

            reloadFromConfig();
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            profileAvatar.onAttachedToWindow();
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            removeCallbacks(longPressRunnable);
            profileAvatar.onDetachedFromWindow();
        }

        void reloadFromConfig() {
            tabKeys = new ArrayList<>(MainTabsHelper.getOrderedAllTabs());
            showLabels = !MainTabsHelper.isMainTabsHideTitleStyle();
            profileAvatar.setRoundRadius(AvatarRadiusHelper.getRadiusPx(dp(24), false, 8));
            invalidate();
        }

        private float getInnerLeft() {
            return dp(12);
        }

        private float getSlotWidth() {
            int count = Math.max(1, tabKeys.size());
            return (getMeasuredWidth() - dp(24)) / (float) count;
        }

        private int findIndexForX(float x) {
            float slotW = getSlotWidth();
            if (slotW <= 0) return -1;
            int idx = (int) ((x - getInnerLeft()) / slotW);
            if (idx < 0) idx = 0;
            if (idx >= tabKeys.size()) idx = tabKeys.size() - 1;
            return idx;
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
                    float minX = getInnerLeft() + getSlotWidth() / 2f;
                    float maxX = getMeasuredWidth() - getInnerLeft() - getSlotWidth() / 2f;
                    dragCenterX = Math.max(minX, Math.min(maxX, x));
                    int targetIndex = findIndexForX(dragCenterX);
                    if (targetIndex != draggingIndex && targetIndex >= 0 && targetIndex < tabKeys.size()) {
                        Collections.swap(tabKeys, draggingIndex, targetIndex);
                        draggingIndex = targetIndex;
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK, HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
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
                    isDragging = false;
                    draggingIndex = -1;
                    MainTabsHelper.setOrderedAllTabs(tabKeys);
                    invalidate();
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
                        boolean currentlyVisible = MainTabsHelper.isTabVisible(key);
                        MainTabsHelper.setTabVisible(key, !currentlyVisible);
                        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                        invalidate();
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

        private String getTabTitle(String key) {
            return switch (key) {
                case MainTabsHelper.TAB_CHATS -> getString(R.string.MainTabsChats);
                case MainTabsHelper.TAB_CONTACTS -> getString(R.string.MainTabsContacts);
                case MainTabsHelper.TAB_SETTINGS -> getString(R.string.Settings);
                case MainTabsHelper.TAB_PROFILE -> getString(R.string.MainTabsProfile);
                case MainTabsHelper.TAB_CALLS -> getString(R.string.MainTabsCalls);
                default -> "";
            };
        }

        private int getTabIconRes(String key) {
            return switch (key) {
                case MainTabsHelper.TAB_CHATS -> R.drawable.msg_discussion;
                case MainTabsHelper.TAB_CONTACTS -> R.drawable.msg_contacts;
                case MainTabsHelper.TAB_SETTINGS -> R.drawable.msg_settings;
                case MainTabsHelper.TAB_CALLS -> R.drawable.msg_calls;
                default -> 0;
            };
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            int w = getMeasuredWidth();
            int h = getMeasuredHeight();
            if (w <= 0 || h <= 0 || tabKeys.isEmpty()) return;

            int bg = Theme.getColor(Theme.key_windowBackgroundWhite);
            int grayBg = Theme.getColor(Theme.key_windowBackgroundGray);
            int capsuleBg = ColorUtils.blendARGB(bg, grayBg, 0.55f);
            int activeFg = Theme.getColor(Theme.key_windowBackgroundWhiteBlackText);
            int accent = Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4);
            int borderColor = ColorUtils.setAlphaComponent(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText), 40);

            bgPaint.setColor(capsuleBg);
            borderPaint.setColor(borderColor);
            dragHaloPaint.setColor(ColorUtils.setAlphaComponent(accent, 34));

            float radius = h / 2f;
            rect.set(dp(0.5f), dp(0.5f), w - dp(0.5f), h - dp(0.5f));
            canvas.drawRoundRect(rect, radius, radius, bgPaint);
            canvas.drawRoundRect(rect, radius, radius, borderPaint);

            float slotW = getSlotWidth();
            float innerLeft = getInnerLeft();

            // Draw non-dragged tabs first
            for (int i = 0; i < tabKeys.size(); i++) {
                if (isDragging && i == draggingIndex) continue;
                float cx = innerLeft + slotW * (i + 0.5f);
                drawTabItem(canvas, tabKeys.get(i), cx, h / 2f, slotW, activeFg, false);
            }

            // Draw dragged tab on top
            if (isDragging && draggingIndex >= 0 && draggingIndex < tabKeys.size()) {
                drawTabItem(canvas, tabKeys.get(draggingIndex), dragCenterX, h / 2f, slotW, activeFg, true);
            }
        }

        private void drawTabItem(Canvas canvas, String key, float cx, float cy, float slotW, int activeFg, boolean dragging) {
            boolean visible = MainTabsHelper.isTabVisible(key);
            float alpha = visible ? 1.0f : 0.34f;
            int iconSize = dp(24);

            canvas.save();
            if (dragging) {
                float pillW = Math.max(dp(48), slotW - dp(4));
                float pillH = getMeasuredHeight() - dp(12);
                rect.set(cx - pillW / 2f, cy - pillH / 2f, cx + pillW / 2f, cy + pillH / 2f);
                canvas.drawRoundRect(rect, pillH / 2f, pillH / 2f, dragHaloPaint);
                canvas.scale(1.08f, 1.08f, cx, cy);
            }

            float iconCy = showLabels ? (cy - dp(8)) : cy;
            if (MainTabsHelper.TAB_PROFILE.equals(key)) {
                profileAvatar.setImageCoords(cx - iconSize / 2f, iconCy - iconSize / 2f, iconSize, iconSize);
                profileAvatar.setAlpha(alpha);
                profileAvatar.draw(canvas);
            } else {
                int iconRes = getTabIconRes(key);
                Drawable d = iconRes != 0 ? ContextCompat.getDrawable(getContext(), iconRes) : null;
                if (d != null) {
                    d = d.mutate();
                    d.setColorFilter(new PorterDuffColorFilter(ColorUtils.setAlphaComponent(activeFg, (int) (255 * alpha)), PorterDuff.Mode.SRC_IN));
                    int l = Math.round(cx - iconSize / 2f);
                    int t = Math.round(iconCy - iconSize / 2f);
                    d.setBounds(l, t, l + iconSize, t + iconSize);
                    d.draw(canvas);
                }
            }

            if (showLabels) {
                String label = getTabTitle(key);
                labelPaint.setColor(ColorUtils.setAlphaComponent(activeFg, (int) (255 * alpha)));
                CharSequence ellipsized = TextUtils.ellipsize(label, labelPaint, Math.max(dp(20), slotW - dp(6)), TextUtils.TruncateAt.END);
                float tw = labelPaint.measureText(ellipsized, 0, ellipsized.length());
                Paint.FontMetrics fm = labelPaint.getFontMetrics();
                float labelCy = cy + dp(15);
                float baseline = labelCy - (fm.ascent + fm.descent) / 2f;
                canvas.drawText(ellipsized, 0, ellipsized.length(), cx - tw / 2f, baseline, labelPaint);
            }

            canvas.restore();
        }
    }
}
