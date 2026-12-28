package io.github.chiyomeow.chiyogram.settings.components.preview;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;

import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.ActionBarMenu;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.blur3.drawable.BlurredBackgroundDrawable;
import org.telegram.ui.Components.blur3.drawable.color.impl.BlurredBackgroundProviderImpl;
import org.telegram.utils.glass.source.GlassSourceColor;

import io.github.chiyomeow.chiyogram.features.appearance.fonts.TypefaceHelper;
import io.github.chiyomeow.chiyogram.features.appearance.theme.ThemeConfig;

@SuppressLint("ViewConstructor")
public class DialogsHeaderPreviewCell extends FrameLayout {

    private final ActionBar previewActionBar;
    private final GlassSourceColor glassSourceColor;
    private final BlurredBackgroundDrawable glassBackground;
    private final Theme.ResourcesProvider resourcesProvider;
    private boolean needDivider = true;

    public DialogsHeaderPreviewCell(Context context, Theme.ResourcesProvider resourcesProvider, Runnable onHeaderClick) {
        super(context);
        this.resourcesProvider = resourcesProvider;
        setWillNotDraw(false);
        setBackgroundColor(Color.TRANSPARENT);
        setPadding(dp(10), dp(6), dp(10), dp(6));

        glassSourceColor = new GlassSourceColor();
        glassSourceColor.setColor(Theme.getColor(Theme.key_windowBackgroundWhite, resourcesProvider));
        glassBackground = new BlurredBackgroundDrawable(glassSourceColor);
        glassBackground.setColorProvider(BlurredBackgroundProviderImpl.topPanelTabs(resourcesProvider));
        glassBackground.setRadius(dp(16));
        glassBackground.setPadding(dp(6));

        FrameLayout capsule = new FrameLayout(context) {
            @Override
            public boolean onInterceptTouchEvent(MotionEvent ev) {
                return onHeaderClick != null;
            }
        };
        capsule.setBackground(glassBackground);
        capsule.setPadding(dp(6), dp(6), dp(6), dp(6));
        if (onHeaderClick != null) {
            capsule.setOnClickListener(v -> onHeaderClick.run());
        }

        FrameLayout clipContainer = new FrameLayout(context);
        clipContainer.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(16));
            }
        });
        clipContainer.setClipToOutline(true);

        previewActionBar = new ActionBar(context, resourcesProvider);
        previewActionBar.setOccupyStatusBar(false);
        previewActionBar.setAddToContainer(false);
        previewActionBar.setAllowOverlayTitle(false);
        previewActionBar.setBackgroundColor(Color.TRANSPARENT);
        previewActionBar.setSupportsHolidayImage(true);
        ActionBarMenu menu = previewActionBar.createMenu();
        menu.addItem(1, R.drawable.ic_ab_other);

        clipContainer.addView(previewActionBar, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 54, Gravity.CENTER));
        capsule.addView(clipContainer, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 54, Gravity.CENTER));
        addView(capsule, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 66, Gravity.CENTER));

        updatePreview();
    }

    public void setNeedDivider(boolean needDivider) {
        this.needDivider = needDivider;
        invalidate();
    }

    public void updatePreview() {
        glassSourceColor.setColor(Theme.getColor(Theme.key_windowBackgroundWhite, resourcesProvider));
        glassBackground.updateColors();

        previewActionBar.setItemsColor(Theme.getColor(Theme.key_actionBarDefaultIcon, resourcesProvider), false);
        previewActionBar.setTitleColor(Theme.getColor(Theme.key_actionBarDefaultTitle, resourcesProvider));
        previewActionBar.setTitle(TypefaceHelper.getTitleText(UserConfig.selectedAccount));
        previewActionBar.requestLayout();
        previewActionBar.invalidate();
        if (previewActionBar.getTitleTextView() != null) {
            previewActionBar.getTitleTextView().invalidate();
        }
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        if (needDivider && !ThemeConfig.isHideDividers()) {
            canvas.drawLine(dp(20), getMeasuredHeight() - 1, getMeasuredWidth() - dp(20), getMeasuredHeight() - 1, Theme.dividerPaint);
        }
    }
}
