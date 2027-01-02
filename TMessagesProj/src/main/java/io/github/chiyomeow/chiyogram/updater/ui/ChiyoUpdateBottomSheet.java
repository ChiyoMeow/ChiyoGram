package io.github.chiyomeow.chiyogram.updater.ui;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.widget.NestedScrollView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.browser.Browser;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;

import io.github.chiyomeow.chiyogram.updater.GitHubUpdateManager;
import io.github.chiyomeow.chiyogram.updater.UpdateChannelPromptPolicy;
import io.github.chiyomeow.chiyogram.updater.UpdateReleaseInfo;
import java.lang.ref.WeakReference;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.ScaleStateListAnimator;

import io.noties.markwon.AbstractMarkwonPlugin;
import io.noties.markwon.Markwon;
import io.noties.markwon.MarkwonConfiguration;
import io.noties.markwon.ext.strikethrough.StrikethroughPlugin;

public class ChiyoUpdateBottomSheet extends BottomSheet implements GitHubUpdateManager.UpdateStateListener {

    private static WeakReference<ChiyoUpdateBottomSheet> activeSheetRef;

    public static boolean isAnyShowing() {
        ChiyoUpdateBottomSheet active = activeSheetRef != null ? activeSheetRef.get() : null;
        return active != null && active.isShowing();
    }

    public static boolean showIfNoneActive(Context context, UpdateReleaseInfo release) {
        if (context == null || release == null) {
            return false;
        }
        if (isAnyShowing() || UpdateChannelPromptPolicy.isPromptSessionActive()) {
            return false;
        }
        try {
            ChiyoUpdateBottomSheet sheet = new ChiyoUpdateBottomSheet(context, release);
            sheet.show();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private final UpdateReleaseInfo release;
    private final Drawable shadowDrawable;
    private final NestedScrollView scrollView;
    private final LinearLayout linearLayout;
    private final View shadow;
    private final BottomSheetCell actionButton;
    private final TextView errorTextView;

    private AnimatorSet shadowAnimation;
    private int scrollOffsetY;
    private final int[] location = new int[2];

    private class BottomSheetCell extends FrameLayout {

        private final View background;
        private final TextView[] textView = new TextView[2];
        private final boolean hasBackground;
        private AnimatorSet textAnimator;
        private CharSequence currentText;

        public BottomSheetCell(Context context, boolean withoutBackground) {
            super(context);

            hasBackground = !withoutBackground;
            setBackground(null);

            background = new View(context);
            if (hasBackground) {
                background.setBackground(Theme.AdaptiveRipple.filledRectByKey(Theme.key_featuredStickers_addButton, 24));
                background.setDuplicateParentStateEnabled(true);
                ScaleStateListAnimator.apply(this, .02f, 1.2f);
            }
            addView(background, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT, 0, 16, withoutBackground ? 0 : 16, 16, 16));

            for (int a = 0; a < 2; a++) {
                textView[a] = new TextView(context);
                textView[a].setLines(1);
                textView[a].setSingleLine(true);
                textView[a].setEllipsize(TextUtils.TruncateAt.END);
                textView[a].setGravity(Gravity.CENTER);
                if (hasBackground) {
                    textView[a].setTextColor(Theme.getColor(Theme.key_featuredStickers_buttonText));
                    textView[a].setTypeface(AndroidUtilities.bold());
                } else {
                    textView[a].setTextColor(Theme.getColor(Theme.key_featuredStickers_addButton));
                }
                textView[a].setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
                textView[a].setPadding(0, 0, 0, hasBackground ? 0 : AndroidUtilities.dp(13));
                addView(textView[a], LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER));
                if (a == 1) {
                    textView[a].setAlpha(0.0f);
                }
            }
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(AndroidUtilities.dp(hasBackground ? 80 : 50), MeasureSpec.EXACTLY));
        }

        public void cancelAnimation() {
            if (textAnimator != null) {
                AnimatorSet running = textAnimator;
                textAnimator = null;
                running.cancel();
            }
        }

        public void setText(CharSequence text, boolean animated) {
            if (TextUtils.equals(currentText, text)) {
                return;
            }
            CharSequence previousText = currentText;
            currentText = text;
            boolean interrupted = textAnimator != null;
            cancelAnimation();
            if (interrupted && previousText != null) {
                textView[0].setText(previousText);
            }
            if (!animated) {
                textView[0].setText(text);
                textView[0].setAlpha(1.0f);
                textView[0].setTranslationY(0f);
                textView[1].setAlpha(0.0f);
                textView[1].setTranslationY(0f);
            } else {
                textView[0].setAlpha(1.0f);
                textView[0].setTranslationY(0f);
                textView[1].setText(text);
                textView[1].setAlpha(0.0f);
                textView[1].setTranslationY(AndroidUtilities.dp(10));
                AnimatorSet animatorSet = new AnimatorSet();
                textAnimator = animatorSet;
                animatorSet.setDuration(180);
                animatorSet.setInterpolator(CubicBezierInterpolator.EASE_OUT);
                animatorSet.playTogether(
                        ObjectAnimator.ofFloat(textView[0], View.ALPHA, 1.0f, 0.0f),
                        ObjectAnimator.ofFloat(textView[0], View.TRANSLATION_Y, 0, -AndroidUtilities.dp(10)),
                        ObjectAnimator.ofFloat(textView[1], View.ALPHA, 0.0f, 1.0f),
                        ObjectAnimator.ofFloat(textView[1], View.TRANSLATION_Y, AndroidUtilities.dp(10), 0)
                );
                animatorSet.addListener(new AnimatorListenerAdapter() {
                    @Override
                    public void onAnimationEnd(Animator animation) {
                        if (textAnimator != animatorSet) {
                            return;
                        }
                        textAnimator = null;
                        TextView temp = textView[0];
                        textView[0] = textView[1];
                        textView[1] = temp;
                    }
                });
                animatorSet.start();
            }
        }
    }

    public ChiyoUpdateBottomSheet(Context context, UpdateReleaseInfo release) {
        super(context, false);
        this.release = release;
        setCanceledOnTouchOutside(true);

        setApplyTopPadding(false);
        setApplyBottomPadding(false);

        shadowDrawable = context.getResources().getDrawable(R.drawable.sheet_shadow_round).mutate();
        shadowDrawable.setColorFilter(new PorterDuffColorFilter(Theme.getColor(Theme.key_dialogBackground), PorterDuff.Mode.MULTIPLY));

        FrameLayout container = new FrameLayout(context) {
            @Override
            public void setTranslationY(float translationY) {
                super.setTranslationY(translationY);
                updateLayout();
            }

            @Override
            public boolean onInterceptTouchEvent(MotionEvent ev) {
                if (ev.getAction() == MotionEvent.ACTION_DOWN && scrollOffsetY != 0 && ev.getY() < scrollOffsetY) {
                    dismiss();
                    return true;
                }
                return super.onInterceptTouchEvent(ev);
            }

            @Override
            public boolean onTouchEvent(MotionEvent e) {
                return !isDismissed() && super.onTouchEvent(e);
            }

            @Override
            protected void onDraw(Canvas canvas) {
                int top = (int) (scrollOffsetY - backgroundPaddingTop - getTranslationY());
                shadowDrawable.setBounds(0, top, getMeasuredWidth(), getMeasuredHeight());
                shadowDrawable.draw(canvas);
            }
        };
        container.setWillNotDraw(false);
        containerView = container;

        scrollView = new NestedScrollView(context) {

            private boolean ignoreLayout;

            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                int height = MeasureSpec.getSize(heightMeasureSpec);
                measureChildWithMargins(linearLayout, widthMeasureSpec, 0, heightMeasureSpec, 0);
                int contentHeight = linearLayout.getMeasuredHeight();
                int padding = (height / 5 * 2);
                int visiblePart = height - padding;
                if (contentHeight - visiblePart < AndroidUtilities.dp(90) || contentHeight < height / 2 + AndroidUtilities.dp(90)) {
                    padding = height - contentHeight;
                }
                if (padding < 0) {
                    padding = 0;
                }
                if (getPaddingTop() != padding) {
                    ignoreLayout = true;
                    setPadding(0, padding, 0, 0);
                    ignoreLayout = false;
                }
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
            }

            @Override
            protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
                super.onLayout(changed, left, top, right, bottom);
                updateLayout();
            }

            @Override
            public void requestLayout() {
                if (ignoreLayout) {
                    return;
                }
                super.requestLayout();
            }

            @Override
            protected void onScrollChanged(int l, int t, int oldl, int oldt) {
                super.onScrollChanged(l, t, oldl, oldt);
                updateLayout();
            }
        };
        scrollView.setFillViewport(true);
        scrollView.setWillNotDraw(false);
        scrollView.setClipToPadding(false);
        scrollView.setVerticalScrollBarEnabled(false);
        container.addView(scrollView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT, Gravity.LEFT | Gravity.TOP, 0, 0, 0, 130));

        linearLayout = new LinearLayout(context);
        linearLayout.setOrientation(LinearLayout.VERTICAL);
        scrollView.addView(linearLayout, LayoutHelper.createScroll(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.LEFT | Gravity.TOP));

        TextView titleView = new TextView(context);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20);
        titleView.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        titleView.setText(LocaleController.getString(R.string.UpdateTelegram).replace("Telegram", LocaleController.getString(R.string.NagramX)));
        linearLayout.addView(titleView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL, 23, 20, 23, 0));

        TextView subtitleView = new TextView(context);
        subtitleView.setTextColor(Theme.getColor(Theme.key_dialogTextGray3));
        subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        subtitleView.setGravity(Gravity.CENTER_HORIZONTAL | Gravity.TOP);
        subtitleView.setText(buildSubtitle(release));
        linearLayout.addView(subtitleView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL, 23, 4, 23, 2));

        TextView githubLinkView = new TextView(context);
        githubLinkView.setTextColor(Theme.getColor(Theme.key_dialogTextLink));
        githubLinkView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        githubLinkView.setGravity(Gravity.CENTER_HORIZONTAL);
        githubLinkView.setPadding(AndroidUtilities.dp(8), AndroidUtilities.dp(4), AndroidUtilities.dp(8), AndroidUtilities.dp(4));
        githubLinkView.setText(LocaleController.getString(R.string.ChiyoUpdateViewOnGitHub));
        githubLinkView.setOnClickListener(v -> Browser.openUrl(getContext(), release.htmlUrl));
        linearLayout.addView(githubLinkView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL, 23, 0, 23, 6));

        errorTextView = new TextView(context);
        errorTextView.setTextColor(Theme.getColor(Theme.key_text_RedRegular));
        errorTextView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        errorTextView.setGravity(Gravity.CENTER_HORIZONTAL);
        errorTextView.setVisibility(View.GONE);
        linearLayout.addView(errorTextView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL, 23, 2, 23, 6));

        TextView changelogTextView = new TextView(context);
        changelogTextView.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        changelogTextView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        changelogTextView.setMovementMethod(new AndroidUtilities.LinkMovementMethodMy());
        changelogTextView.setLinkTextColor(Theme.getColor(Theme.key_dialogTextLink));
        changelogTextView.setGravity(Gravity.LEFT | Gravity.TOP);
        if (TextUtils.isEmpty(release.releaseNotes)) {
            changelogTextView.setText(AndroidUtilities.replaceTags(LocaleController.getString(R.string.AppUpdateChangelogEmpty)));
        } else {
            Markwon markwon = Markwon.builder(context)
                    .usePlugin(StrikethroughPlugin.create())
                    .usePlugin(new AbstractMarkwonPlugin() {
                        @Override
                        public void configureConfiguration(@NonNull MarkwonConfiguration.Builder builder) {
                            builder.linkResolver((view, link) -> {
                                if (link != null && (link.startsWith("https://") || link.startsWith("http://"))) {
                                    Browser.openUrl(view.getContext(), link);
                                }
                            });
                        }
                    })
                    .build();
            markwon.setMarkdown(changelogTextView, release.releaseNotes);
        }
        linearLayout.addView(changelogTextView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.LEFT | Gravity.TOP, 23, 10, 23, 12));

        FrameLayout.LayoutParams frameLayoutParams = new FrameLayout.LayoutParams(LayoutHelper.MATCH_PARENT, AndroidUtilities.getShadowHeight(), Gravity.BOTTOM | Gravity.LEFT);
        frameLayoutParams.bottomMargin = AndroidUtilities.dp(130);
        shadow = new View(context);
        shadow.setBackgroundColor(Theme.getColor(Theme.key_dialogShadowLine));
        shadow.setAlpha(0.0f);
        shadow.setTag(1);
        container.addView(shadow, frameLayoutParams);

        actionButton = new BottomSheetCell(context, false);
        actionButton.setOnClickListener(v -> handleActionClick());
        container.addView(actionButton, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 50, Gravity.LEFT | Gravity.BOTTOM, 0, 0, 0, 50));

        BottomSheetCell remindLaterButton = new BottomSheetCell(context, true);
        remindLaterButton.setText(LocaleController.getString(R.string.AppUpdateRemindMeLater), false);
        remindLaterButton.setOnClickListener(v -> {
            GitHubUpdateManager.getInstance().dismissUpdatePopup();
            dismiss();
        });
        container.addView(remindLaterButton, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 50, Gravity.LEFT | Gravity.BOTTOM, 0, 0, 0, 0));

        GitHubUpdateManager manager = GitHubUpdateManager.getInstance();
        renderState(
                manager.getState(),
                manager.getDownloadProgress(),
                manager.getLastError(),
                false
        );
        manager.addListener(this);
    }

    private static String buildSubtitle(UpdateReleaseInfo release) {
        String versionLabel = release.versionName + " (" + release.versionCode + ")";
        String base;
        if (release.assetSize > 0L) {
            base = LocaleController.formatString(
                    R.string.AppUpdateVersionAndSize,
                    versionLabel,
                    AndroidUtilities.formatFileSize(release.assetSize)
            );
        } else {
            base = "Version " + versionLabel;
        }
        StringBuilder sb = new StringBuilder(base);
        if (!TextUtils.isEmpty(release.selectedAbi)) {
            sb.append(" • ").append(release.selectedAbi);
        }
        if (release.prerelease) {
            sb.append(" • ").append(LocaleController.getString(R.string.ChiyoUpdatePreRelease));
        }
        return sb.toString();
    }

    private void handleActionClick() {
        GitHubUpdateManager manager = GitHubUpdateManager.getInstance();
        GitHubUpdateManager.State state = manager.getState();
        if (state == GitHubUpdateManager.State.DOWNLOADING) {
            manager.cancelDownload();
        } else if (state == GitHubUpdateManager.State.READY_TO_INSTALL) {
            Activity activity = AndroidUtilities.findActivity(getContext());
            if (activity != null) {
                manager.installUpdate(activity);
            }
        } else if (state != GitHubUpdateManager.State.VERIFYING) {
            manager.startDownload();
        }
    }

    @Override
    public void onUpdateStateChanged(
            GitHubUpdateManager.State state,
            UpdateReleaseInfo currentRelease,
            float downloadProgress,
            long downloadedBytes,
            long totalBytes,
            String errorMessage
    ) {
        if (isDismissed()) {
            return;
        }
        if (currentRelease == null || currentRelease.versionCode != release.versionCode) {
            dismiss();
            return;
        }
        renderState(state, downloadProgress, errorMessage, true);
    }

    private void renderState(GitHubUpdateManager.State state, float progress, String errorMessage, boolean animated) {
        if (state == GitHubUpdateManager.State.ERROR && !TextUtils.isEmpty(errorMessage)) {
            errorTextView.setText(errorMessage);
            errorTextView.setVisibility(View.VISIBLE);
        } else {
            errorTextView.setVisibility(View.GONE);
        }

        if (state == GitHubUpdateManager.State.DOWNLOADING) {
            actionButton.setEnabled(true);
            actionButton.setAlpha(1.0f);
            actionButton.setText(LocaleController.formatString(R.string.AppUpdateDownloading, (int) (progress * 100)), false);
        } else if (state == GitHubUpdateManager.State.VERIFYING) {
            actionButton.setEnabled(false);
            actionButton.setAlpha(0.65f);
            actionButton.setText(LocaleController.getString(R.string.ChiyoUpdateVerifying), animated);
        } else if (state == GitHubUpdateManager.State.READY_TO_INSTALL) {
            actionButton.setEnabled(true);
            actionButton.setAlpha(1.0f);
            actionButton.setText(LocaleController.getString(R.string.AppUpdateNow), animated);
        } else {
            actionButton.setEnabled(true);
            actionButton.setAlpha(1.0f);
            actionButton.setText(LocaleController.getString(R.string.AppUpdateDownloadNow), animated);
        }
    }

    @Override
    public void show() {
        activeSheetRef = new WeakReference<>(this);
        try {
            super.show();
        } catch (Throwable t) {
            if (activeSheetRef != null && activeSheetRef.get() == this) {
                activeSheetRef = null;
            }
            throw t;
        }
    }

    @Override
    public void dismissInternal() {
        if (activeSheetRef != null && activeSheetRef.get() == this) {
            activeSheetRef = null;
        }
        GitHubUpdateManager.getInstance().removeListener(this);
        if (actionButton != null) {
            actionButton.cancelAnimation();
        }
        if (shadowAnimation != null) {
            shadowAnimation.cancel();
            shadowAnimation = null;
        }
        super.dismissInternal();
    }

    private void runShadowAnimation(final boolean show) {
        if (show && shadow.getTag() != null || !show && shadow.getTag() == null) {
            shadow.setTag(show ? null : 1);
            if (show) {
                shadow.setVisibility(View.VISIBLE);
            }
            if (shadowAnimation != null) {
                shadowAnimation.cancel();
            }
            shadowAnimation = new AnimatorSet();
            shadowAnimation.playTogether(ObjectAnimator.ofFloat(shadow, View.ALPHA, show ? 1.0f : 0.0f));
            shadowAnimation.setDuration(150);
            shadowAnimation.addListener(new AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(Animator animation) {
                    if (shadowAnimation != null && shadowAnimation.equals(animation)) {
                        if (!show) {
                            shadow.setVisibility(View.INVISIBLE);
                        }
                        shadowAnimation = null;
                    }
                }

                @Override
                public void onAnimationCancel(Animator animation) {
                    if (shadowAnimation != null && shadowAnimation.equals(animation)) {
                        shadowAnimation = null;
                    }
                }
            });
            shadowAnimation.start();
        }
    }

    private void updateLayout() {
        View child = linearLayout.getChildAt(0);
        if (child == null) {
            return;
        }
        child.getLocationInWindow(location);
        int top = location[1] - AndroidUtilities.dp(24);
        int newOffset = Math.max(top, 0);
        if (location[1] + linearLayout.getMeasuredHeight() <= container.getMeasuredHeight() - AndroidUtilities.dp(113) + containerView.getTranslationY()) {
            runShadowAnimation(false);
        } else {
            runShadowAnimation(true);
        }
        if (scrollOffsetY != newOffset) {
            scrollOffsetY = newOffset;
            scrollView.invalidate();
        }
    }

    @Override
    protected boolean canDismissWithSwipe() {
        return false;
    }
}
