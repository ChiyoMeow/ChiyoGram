package io.github.chiyomeow.chiyogram.updater.ui;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AnimatedTextView;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.MediaActionDrawable;
import org.telegram.ui.Components.RadialProgress2;
import org.telegram.ui.IUpdateLayout;

import io.github.chiyomeow.chiyogram.updater.GitHubUpdateManager;
import io.github.chiyomeow.chiyogram.updater.UpdateReleaseInfo;

public class ChiyoUpdateLayout extends IUpdateLayout {

    private FrameLayout updateLayout;
    private RadialProgress2 updateLayoutIcon;
    private AnimatedTextView updateTextView;
    private AnimatedTextView.AnimatedTextDrawable updateSizeTextView;

    private final Activity activity;
    private final ViewGroup sideMenuContainer;

    public ChiyoUpdateLayout(Activity activity, ViewGroup sideMenuContainer) {
        super(activity, sideMenuContainer);
        this.activity = activity;
        this.sideMenuContainer = sideMenuContainer;
    }

    @Override
    public void updateFileProgress(Object[] args) {
        if (updateTextView == null || updateLayoutIcon == null) {
            return;
        }
        GitHubUpdateManager manager = GitHubUpdateManager.getInstance();
        if (!manager.hasAvailableUpdate()) {
            return;
        }
        GitHubUpdateManager.State state = manager.getState();
        if (state == GitHubUpdateManager.State.DOWNLOADING) {
            float progress = manager.getDownloadProgress();
            updateLayoutIcon.setProgress(progress, true);
            updateTextView.setText(LocaleController.formatString(R.string.AppUpdateDownloading, (int) (progress * 100)));
        } else if (state == GitHubUpdateManager.State.VERIFYING) {
            updateLayoutIcon.setProgress(1.0f, true);
            updateTextView.setText(LocaleController.getString(R.string.ChiyoUpdateVerifying));
        }
    }

    @Override
    public void createUpdateUI(int currentAccount) {
        if (sideMenuContainer == null || updateLayout != null) {
            return;
        }
        updateLayout = new FrameLayout(activity);
        updateLayout.setVisibility(View.INVISIBLE);
        updateLayout.setTranslationY(dp(44));
        updateLayout.setBackground(Theme.getSelectorDrawable(0x40ffffff, false));
        sideMenuContainer.addView(updateLayout, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 44, Gravity.LEFT | Gravity.BOTTOM));
        updateLayout.setOnClickListener(v -> {
            GitHubUpdateManager manager = GitHubUpdateManager.getInstance();
            UpdateReleaseInfo release = manager.getCurrentUpdate();
            if (release == null || !manager.hasAvailableUpdate()) {
                return;
            }
            GitHubUpdateManager.State state = manager.getState();
            if (state == GitHubUpdateManager.State.DOWNLOADING) {
                manager.cancelDownload();
                updateAppUpdateViews(currentAccount, true);
            } else if (state == GitHubUpdateManager.State.READY_TO_INSTALL) {
                manager.installUpdate(activity);
            } else if (state != GitHubUpdateManager.State.VERIFYING) {
                if (activity != null && !activity.isFinishing()) {
                    ChiyoUpdateBottomSheet.showIfNoneActive(activity, release);
                }
            }
        });

        updateTextView = new AnimatedTextView(activity, true, true, true) {
            @Override
            protected void onDraw(Canvas canvas) {
                updateSizeTextView.setBounds(0, 0, getMeasuredWidth() - dp(20), getMeasuredHeight());
                updateSizeTextView.draw(canvas);

                canvas.save();
                canvas.translate(dp(15), 0);
                super.onDraw(canvas);
                canvas.translate((getMeasuredWidth() - width()) / 2f - dp(30), dp(11));
                updateLayoutIcon.draw(canvas);
                canvas.restore();
            }

            @Override
            protected boolean verifyDrawable(@NonNull Drawable who) {
                return super.verifyDrawable(who) || who == updateSizeTextView;
            }
        };
        updateTextView.setTextSize(dp(15));
        updateTextView.setTypeface(AndroidUtilities.bold());
        updateTextView.setTextColor(0xffffffff);
        updateTextView.setGravity(Gravity.CENTER);
        updateLayout.addView(updateTextView, LayoutHelper.createFrameMatchParent());
        updateTextView.setText(
                LocaleController.getString(R.string.AppUpdate).replace("Telegram", LocaleController.getString(R.string.NagramX)),
                false
        );

        updateLayoutIcon = new RadialProgress2(updateTextView);
        int themeColor = Theme.getColor(Theme.getActiveTheme().isMonetNight() ? Theme.key_featuredStickers_unread : Theme.key_featuredStickers_addButton);
        updateLayoutIcon.setColors(0xffffffff, 0xffffffff, themeColor, themeColor);
        updateLayoutIcon.setProgressRect(0, 0, dp(22), dp(22));
        updateLayoutIcon.setCircleRadius(dp(11));
        updateLayoutIcon.setAsMini();

        updateSizeTextView = new AnimatedTextView.AnimatedTextDrawable(true, true, true);
        updateSizeTextView.setCallback(updateTextView);
        updateSizeTextView.setTextSize(dp(14));
        updateSizeTextView.setTypeface(AndroidUtilities.bold());
        updateSizeTextView.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        updateSizeTextView.setTextColor(0xccffffff);
    }

    @Override
    public void updateAppUpdateViews(int currentAccount, boolean animated) {
        if (sideMenuContainer == null) {
            return;
        }
        GitHubUpdateManager manager = GitHubUpdateManager.getInstance();
        UpdateReleaseInfo release = manager.getCurrentUpdate();
        if (release != null && manager.hasAvailableUpdate()) {
            createUpdateUI(currentAccount);

            boolean showSize;
            GitHubUpdateManager.State state = manager.getState();
            if (state == GitHubUpdateManager.State.READY_TO_INSTALL) {
                updateLayoutIcon.setIcon(MediaActionDrawable.ICON_UPDATE, true, animated);
                setUpdateText(LocaleController.getString(R.string.AppUpdateNow), animated);
                showSize = false;
            } else if (state == GitHubUpdateManager.State.DOWNLOADING) {
                float progress = manager.getDownloadProgress();
                updateLayoutIcon.setIcon(MediaActionDrawable.ICON_CANCEL, true, animated);
                updateLayoutIcon.setProgress(progress, animated);
                setUpdateText(LocaleController.formatString(R.string.AppUpdateDownloading, (int) (progress * 100)), animated);
                showSize = false;
            } else if (state == GitHubUpdateManager.State.VERIFYING) {
                updateLayoutIcon.setIcon(MediaActionDrawable.ICON_UPDATE, true, animated);
                setUpdateText(LocaleController.getString(R.string.ChiyoUpdateVerifying), animated);
                showSize = false;
            } else {
                updateLayoutIcon.setIcon(MediaActionDrawable.ICON_DOWNLOAD, true, animated);
                setUpdateText(
                        LocaleController.getString(R.string.AppUpdate).replace("Telegram", LocaleController.getString(R.string.NagramX)),
                        animated
                );
                showSize = release.assetSize > 0L;
            }

            updateSizeTextView.setText(showSize ? AndroidUtilities.formatFileSize(release.assetSize) : null, animated);

            if (updateLayout.getTag() != null) {
                return;
            }
            updateLayout.setVisibility(View.VISIBLE);
            updateLayout.setTag(1);
            if (animated) {
                updateLayout.animate().translationY(0).setInterpolator(CubicBezierInterpolator.EASE_OUT).setListener(null).setDuration(180).start();
            } else {
                updateLayout.setTranslationY(0);
            }
        } else {
            if (updateLayout == null || updateLayout.getTag() == null) {
                return;
            }
            updateLayout.setTag(null);
            if (animated) {
                updateLayout.animate().translationY(dp(44)).setInterpolator(CubicBezierInterpolator.EASE_OUT).setListener(new AnimatorListenerAdapter() {
                    @Override
                    public void onAnimationEnd(Animator animation) {
                        if (updateLayout.getTag() == null) {
                            updateLayout.setVisibility(View.GONE);
                        }
                    }
                }).setDuration(180).start();
            } else {
                updateLayout.setTranslationY(dp(44));
                updateLayout.setVisibility(View.GONE);
            }
        }
    }

    private void setUpdateText(String text, boolean animate) {
        if (updateTextView != null) {
            updateTextView.setText(text, animate);
        }
    }
}
