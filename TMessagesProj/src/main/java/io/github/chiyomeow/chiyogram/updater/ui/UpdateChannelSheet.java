package io.github.chiyomeow.chiyogram.updater.ui;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.app.Activity;
import android.content.Context;
import android.os.Build;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.widget.NestedScrollView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.RadioButtonCell;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.ScaleStateListAnimator;

import io.github.chiyomeow.chiyogram.updater.UpdateChannelCoordinator;
import io.github.chiyomeow.chiyogram.updater.UpdateChannelPromptPolicy;
import io.github.chiyomeow.chiyogram.updater.UpdateConfig;

/**
 * Native Telegram-styled {@link BottomSheet} for choosing ChiyoGram's update channel.
 *
 * <p>Supports two distinct modes while sharing one visual language and one state coordinator:
 * <ol>
 *   <li><b>First-launch onboarding prompt</b> ({@link #createFirstLaunchPrompt}): starts with NO
 *       option pre-selected (even on beta/prerelease builds), keeps "Save Choice" disabled until
 *       the user explicitly picks an option, treats Back/scrim/swipe/"Not Now" as explicit skips,
 *       and separates system-driven lifecycle destruction ({@link #dismissForLifecycleDestroy()})
 *       from user dismissal so rotation or lockscreen interruptions never skip the prompt.</li>
 *   <li><b>Settings channel picker</b> ({@link #createSettingsChannelPicker}): unified selector
 *       reused by About, Telegram Settings, and Profile version menus so every entry point uses
 *       {@link UpdateChannelCoordinator} consistently.</li>
 * </ol>
 */
public final class UpdateChannelSheet extends BottomSheet {

    private static final int SELECTION_NONE = -1;

    private final boolean firstLaunchMode;
    private final Object sessionToken = new Object();
    @Nullable
    private final Runnable onAutoCheckEnabledAfterDismiss;
    @Nullable
    private final Runnable onFinished;

    private boolean sessionAcquired = false;
    private boolean handledByUserAction = false;
    private boolean writeInProgress = false;
    private boolean skipCommitInFlight = false;
    private boolean dismissedForLifecycle = false;
    private boolean scheduleAutoCheckOnDismiss = false;
    private boolean dismissCleanupDone = false;

    private int selectedChannel = SELECTION_NONE;

    private UpdateChannelSheet(
            @NonNull Activity activity,
            boolean firstLaunchMode,
            @Nullable Runnable onAutoCheckEnabledAfterDismiss,
            @Nullable Runnable onChannelChangedUiRefresh,
            @Nullable Runnable onRequestManualCheck,
            @Nullable Runnable onFinished
    ) {
        super(activity, false);
        this.firstLaunchMode = firstLaunchMode;
        this.onAutoCheckEnabledAfterDismiss = onAutoCheckEnabledAfterDismiss;
        this.onFinished = onFinished;

        setCanceledOnTouchOutside(true);
        setCanDismissWithSwipe(true);
        setApplyTopPadding(false);
        setApplyBottomPadding(true);
        fixNavigationBar(Theme.getColor(Theme.key_dialogBackground));

        if (firstLaunchMode) {
            setCustomView(buildFirstLaunchContent(activity));
        } else {
            setCustomView(buildSettingsPickerContent(activity, onChannelChangedUiRefresh, onRequestManualCheck));
        }
    }

    /**
     * Creates a first-launch update channel selection sheet. Call {@link #tryShow()} to acquire
     * the single-instance session guard and present it safely.
     */
    @NonNull
    public static UpdateChannelSheet createFirstLaunchPrompt(
            @NonNull Activity activity,
            @Nullable Runnable onAutoCheckEnabledAfterDismiss,
            @Nullable Runnable onFinished
    ) {
        return new UpdateChannelSheet(
                activity,
                true,
                onAutoCheckEnabledAfterDismiss,
                null,
                null,
                onFinished
        );
    }

    /**
     * Creates the unified settings channel picker shared by About, Telegram Settings, and Profile.
     */
    @NonNull
    public static UpdateChannelSheet createSettingsChannelPicker(
            @NonNull Activity activity,
            @Nullable Runnable onChannelChangedUiRefresh,
            @Nullable Runnable onRequestManualCheck
    ) {
        return new UpdateChannelSheet(
                activity,
                false,
                null,
                onChannelChangedUiRefresh,
                onRequestManualCheck,
                null
        );
    }

    /**
     * Returns the localized display label for a channel constant ({@code 0}, {@code 1}, or
     * {@code 2}), shared by all settings and profile menus.
     */
    @NonNull
    public static String getChannelLabel(int channel) {
        return switch (channel) {
            case UpdateConfig.CHANNEL_RELEASE -> getString(R.string.AutoCheckUpdateRelease);
            case UpdateConfig.CHANNEL_BETA -> getString(R.string.AutoCheckUpdateBeta);
            default -> getString(R.string.AutoCheckUpdateOFF);
        };
    }

    /**
     * Acquires the single-instance prompt session guard, re-verifies persisted state to avoid
     * racing with backup restore or settings changes, and presents the first-launch sheet.
     */
    public boolean tryShow() {
        if (!firstLaunchMode) {
            show();
            return true;
        }
        if (!UpdateChannelPromptPolicy.tryAcquirePromptSession(sessionToken)) {
            return false;
        }
        sessionAcquired = true;
        UpdateChannelPromptPolicy.ChannelInspection inspection = UpdateChannelPromptPolicy.inspectChannel();
        if (inspection.presence != UpdateChannelPromptPolicy.ChannelPresence.ABSENT
                || UpdateConfig.isPromptHandled()) {
            releaseSessionIfOwned();
            return false;
        }
        try {
            show();
            return true;
        } catch (Throwable t) {
            releaseSessionIfOwned();
            return false;
        }
    }

    /**
     * Dismisses the sheet due to Activity destruction, configuration change, or passcode lock
     * WITHOUT recording an explicit user skip.
     */
    public void dismissForLifecycleDestroy() {
        dismissedForLifecycle = true;
        scheduleAutoCheckOnDismiss = false;
        try {
            if (isShowing()) {
                dismiss();
            }
        } catch (Throwable ignore) {
            // Activity window may already be tearing down.
        } finally {
            if (!writeInProgress && !skipCommitInFlight) {
                releaseSessionIfOwned();
            }
        }
    }

    @Override
    public void dismissInternal() {
        super.dismissInternal();
        finalizeDismissOnce();
    }

    private void finalizeDismissOnce() {
        if (dismissCleanupDone) {
            return;
        }
        dismissCleanupDone = true;

        if (firstLaunchMode && !handledByUserAction && !dismissedForLifecycle) {
            if (writeInProgress) {
                // Explicit Save/NotNow commit is already running; keep session held until its
                // callback finishes rather than scheduling a competing skip write.
                return;
            }
            handledByUserAction = true;
            skipCommitInFlight = true;
            // Hold the active prompt session token until the async skip commit settles so a
            // concurrent foreground focus/overlay re-evaluation cannot stack a duplicate sheet
            // in the window between swipe-down dismissal and disk persistence.
            UpdateChannelCoordinator.recordFirstLaunchSkipForSessionAsync(
                    sessionToken,
                    AndroidUtilities::runOnUIThread,
                    result -> {
                        skipCommitInFlight = false;
                        sessionAcquired = false;
                        if (onFinished != null) {
                            onFinished.run();
                        }
                    }
            );
            return;
        }

        if (writeInProgress || skipCommitInFlight) {
            return;
        }

        releaseSessionIfOwned();

        if (firstLaunchMode) {
            boolean shouldTriggerAutoCheck = scheduleAutoCheckOnDismiss && !dismissedForLifecycle;
            scheduleAutoCheckOnDismiss = false;
            if (shouldTriggerAutoCheck && onAutoCheckEnabledAfterDismiss != null) {
                AndroidUtilities.runOnUIThread(onAutoCheckEnabledAfterDismiss);
            }
        }

        if (onFinished != null) {
            onFinished.run();
        }
    }

    private void releaseSessionIfOwned() {
        if (sessionAcquired) {
            sessionAcquired = false;
            UpdateChannelPromptPolicy.releasePromptSession(sessionToken);
        }
    }

    private View buildFirstLaunchContent(@NonNull Context context) {
        final int textGravity = LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT;

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);

        NestedScrollView scrollView = new NestedScrollView(context);
        scrollView.setFillViewport(false);
        scrollView.setVerticalScrollBarEnabled(false);

        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, dp(18), 0, dp(8));
        scrollView.addView(content, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
        ));

        TextView titleView = new TextView(context);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 20);
        titleView.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        titleView.setGravity(textGravity);
        titleView.setText(getString(R.string.ChiyoUpdateChannelPromptTitle));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            titleView.setAccessibilityHeading(true);
        }
        content.addView(titleView, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, textGravity, 24, 0, 24, 8));

        TextView subtitleView = new TextView(context);
        subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        subtitleView.setLineSpacing(dp(2), 1.0f);
        subtitleView.setTextColor(Theme.getColor(Theme.key_dialogTextGray3));
        subtitleView.setGravity(textGravity);
        subtitleView.setText(getString(R.string.ChiyoUpdateChannelPromptSubtitle));
        content.addView(subtitleView, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, textGravity, 24, 0, 24, 12));

        // All three options start strictly unselected (including on prerelease/beta APK builds).
        RadioButtonCell stableCell = createOptionCell(
                context,
                getString(R.string.ChiyoUpdateChannelStableRecommended),
                getString(R.string.ChiyoUpdateChannelStableDescription),
                true,
                false
        );
        RadioButtonCell betaCell = createOptionCell(
                context,
                getString(R.string.AutoCheckUpdateBeta),
                getString(R.string.ChiyoUpdateChannelBetaDescription),
                true,
                false
        );
        RadioButtonCell manualCell = createOptionCell(
                context,
                getString(R.string.ChiyoUpdateChannelManualTitle),
                getString(R.string.ChiyoUpdateChannelManualDescription),
                false,
                false
        );

        content.addView(stableCell, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        content.addView(betaCell, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        content.addView(manualCell, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        root.addView(scrollView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1.0f
        ));

        View divider = new View(context);
        divider.setBackgroundColor(Theme.getColor(Theme.key_dialogShadowLine));
        root.addView(divider, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                AndroidUtilities.getShadowHeight()
        ));

        LinearLayout footer = new LinearLayout(context);
        footer.setOrientation(LinearLayout.VERTICAL);
        footer.setPadding(dp(16), dp(12), dp(16), dp(8));

        TextView errorView = createInlineErrorView(context, textGravity);
        footer.addView(errorView, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, textGravity, 8, 0, 8, 8));

        TextView saveButton = new TextView(context);
        saveButton.setTypeface(AndroidUtilities.bold());
        saveButton.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        saveButton.setGravity(Gravity.CENTER);
        saveButton.setMinimumHeight(dp(48));
        saveButton.setPadding(dp(16), dp(12), dp(16), dp(12));
        saveButton.setTextColor(Theme.getColor(Theme.key_featuredStickers_buttonText));
        saveButton.setBackground(Theme.AdaptiveRipple.filledRectByKey(Theme.key_featuredStickers_addButton, 24));
        saveButton.setText(getString(R.string.ChiyoUpdateChannelSaveChoice));
        saveButton.setEnabled(false);
        saveButton.setAlpha(0.45f);
        ScaleStateListAnimator.apply(saveButton, 0.02f, 1.2f);
        footer.addView(saveButton, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL, 0, 0, 0, 4));

        TextView notNowButton = new TextView(context);
        notNowButton.setTypeface(AndroidUtilities.getTypeface("fonts/rmedium.ttf"));
        notNowButton.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        notNowButton.setGravity(Gravity.CENTER);
        notNowButton.setMinimumHeight(dp(44));
        notNowButton.setPadding(dp(16), dp(10), dp(16), dp(10));
        notNowButton.setTextColor(Theme.getColor(Theme.key_featuredStickers_addButton));
        notNowButton.setBackground(Theme.createRadSelectorDrawable(
                Theme.getColor(Theme.key_dialogButtonSelector), 12, 12));
        notNowButton.setText(getString(R.string.ChiyoUpdateChannelNotNow));
        footer.addView(notNowButton, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL));

        root.addView(footer, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        Runnable updateSelectionUi = () -> {
            stableCell.setChecked(selectedChannel == UpdateConfig.CHANNEL_RELEASE, true);
            betaCell.setChecked(selectedChannel == UpdateConfig.CHANNEL_BETA, true);
            manualCell.setChecked(selectedChannel == UpdateConfig.CHANNEL_OFF, true);
            boolean hasChoice = selectedChannel != SELECTION_NONE && !writeInProgress;
            saveButton.setEnabled(hasChoice);
            saveButton.setAlpha(hasChoice ? 1.0f : 0.45f);
            notNowButton.setEnabled(!writeInProgress);
            stableCell.setEnabled(!writeInProgress);
            betaCell.setEnabled(!writeInProgress);
            manualCell.setEnabled(!writeInProgress);
        };

        stableCell.setOnClickListener(v -> {
            if (writeInProgress) return;
            errorView.setVisibility(View.GONE);
            selectedChannel = UpdateConfig.CHANNEL_RELEASE;
            updateSelectionUi.run();
            v.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_SELECTED);
        });
        betaCell.setOnClickListener(v -> {
            if (writeInProgress) return;
            errorView.setVisibility(View.GONE);
            selectedChannel = UpdateConfig.CHANNEL_BETA;
            updateSelectionUi.run();
            v.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_SELECTED);
        });
        manualCell.setOnClickListener(v -> {
            if (writeInProgress) return;
            errorView.setVisibility(View.GONE);
            selectedChannel = UpdateConfig.CHANNEL_OFF;
            updateSelectionUi.run();
            v.sendAccessibilityEvent(AccessibilityEvent.TYPE_VIEW_SELECTED);
        });

        saveButton.setOnClickListener(v -> {
            if (selectedChannel == SELECTION_NONE || handledByUserAction || writeInProgress) {
                return;
            }
            final int chosen = selectedChannel;
            writeInProgress = true;
            setCancelable(false);
            setCanDismissWithSwipe(false);
            errorView.setVisibility(View.GONE);
            updateSelectionUi.run();
            UpdateChannelCoordinator.saveFirstLaunchChoiceAsync(
                    chosen,
                    AndroidUtilities::runOnUIThread,
                    result -> {
                        writeInProgress = false;
                        if (dismissedForLifecycle || isDismissed()) {
                            releaseSessionIfOwned();
                            if (!dismissedForLifecycle
                                    && result.shouldScheduleOneAutoCheck
                                    && onAutoCheckEnabledAfterDismiss != null) {
                                AndroidUtilities.runOnUIThread(onAutoCheckEnabledAfterDismiss);
                            }
                            if (onFinished != null) {
                                onFinished.run();
                            }
                            return;
                        }
                        if (result.outcome == UpdateChannelPromptPolicy.SaveOutcome.WRITE_FAILED) {
                            setCancelable(true);
                            setCanDismissWithSwipe(true);
                            errorView.setText(getString(R.string.ChiyoUpdateChannelSaveFailed));
                            errorView.setVisibility(View.VISIBLE);
                            updateSelectionUi.run();
                            return;
                        }
                        handledByUserAction = true;
                        scheduleAutoCheckOnDismiss = result.shouldScheduleOneAutoCheck;
                        dismiss();
                    }
            );
        });

        notNowButton.setOnClickListener(v -> {
            if (handledByUserAction || writeInProgress) {
                return;
            }
            writeInProgress = true;
            setCancelable(false);
            setCanDismissWithSwipe(false);
            errorView.setVisibility(View.GONE);
            updateSelectionUi.run();
            UpdateChannelCoordinator.recordFirstLaunchSkipAsync(
                    AndroidUtilities::runOnUIThread,
                    result -> {
                        writeInProgress = false;
                        if (dismissedForLifecycle || isDismissed()) {
                            releaseSessionIfOwned();
                            if (onFinished != null) {
                                onFinished.run();
                            }
                            return;
                        }
                        if (result.outcome == UpdateChannelPromptPolicy.SaveOutcome.WRITE_FAILED) {
                            setCancelable(true);
                            setCanDismissWithSwipe(true);
                            errorView.setText(getString(R.string.ChiyoUpdateChannelSaveFailed));
                            errorView.setVisibility(View.VISIBLE);
                            updateSelectionUi.run();
                            return;
                        }
                        handledByUserAction = true;
                        scheduleAutoCheckOnDismiss = false;
                        dismiss();
                    }
            );
        });

        return root;
    }

    private View buildSettingsPickerContent(
            @NonNull Context context,
            @Nullable Runnable onChannelChangedUiRefresh,
            @Nullable Runnable onRequestManualCheck
    ) {
        final int textGravity = LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT;
        final int currentChannel = UpdateConfig.getChannel();

        NestedScrollView scrollView = new NestedScrollView(context);
        scrollView.setFillViewport(false);
        scrollView.setVerticalScrollBarEnabled(false);

        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, dp(16), 0, dp(10));
        scrollView.addView(content, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
        ));

        TextView titleView = new TextView(context);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18);
        titleView.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        titleView.setGravity(textGravity);
        titleView.setText(getString(R.string.AutoCheckUpdateSwitch));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            titleView.setAccessibilityHeading(true);
        }
        content.addView(titleView, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, textGravity, 24, 0, 24, 8));

        TextView errorView = createInlineErrorView(context, textGravity);
        content.addView(errorView, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, textGravity, 24, 0, 24, 8));

        RadioButtonCell offCell = createOptionCell(
                context,
                getString(R.string.AutoCheckUpdateOFF),
                getString(R.string.ChiyoUpdateChannelManualDescription),
                true,
                currentChannel == UpdateConfig.CHANNEL_OFF
        );
        RadioButtonCell releaseCell = createOptionCell(
                context,
                getString(R.string.AutoCheckUpdateRelease),
                getString(R.string.ChiyoUpdateChannelStableDescription),
                true,
                currentChannel == UpdateConfig.CHANNEL_RELEASE
        );
        RadioButtonCell betaCell = createOptionCell(
                context,
                getString(R.string.AutoCheckUpdateBeta),
                getString(R.string.ChiyoUpdateChannelBetaDescription),
                false,
                currentChannel == UpdateConfig.CHANNEL_BETA
        );

        content.addView(offCell, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        content.addView(releaseCell, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));
        content.addView(betaCell, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        View.OnClickListener pickHandler = v -> {
            if (handledByUserAction || writeInProgress) {
                return;
            }
            writeInProgress = true;
            errorView.setVisibility(View.GONE);
            offCell.setEnabled(false);
            releaseCell.setEnabled(false);
            betaCell.setEnabled(false);

            int targetChannel = (int) v.getTag();
            offCell.setChecked(targetChannel == UpdateConfig.CHANNEL_OFF, true);
            releaseCell.setChecked(targetChannel == UpdateConfig.CHANNEL_RELEASE, true);
            betaCell.setChecked(targetChannel == UpdateConfig.CHANNEL_BETA, true);

            UpdateChannelCoordinator.applySettingsChannelChoiceAsync(
                    targetChannel,
                    AndroidUtilities::runOnUIThread,
                    result -> {
                        writeInProgress = false;
                        if (isDismissed()) {
                            return;
                        }
                        if (!result.committed) {
                            int confirmed = UpdateConfig.getChannel();
                            offCell.setChecked(confirmed == UpdateConfig.CHANNEL_OFF, true);
                            releaseCell.setChecked(confirmed == UpdateConfig.CHANNEL_RELEASE, true);
                            betaCell.setChecked(confirmed == UpdateConfig.CHANNEL_BETA, true);
                            offCell.setEnabled(true);
                            releaseCell.setEnabled(true);
                            betaCell.setEnabled(true);
                            errorView.setText(getString(R.string.ChiyoUpdateChannelSaveFailed));
                            errorView.setVisibility(View.VISIBLE);
                            return;
                        }
                        handledByUserAction = true;
                        if (onChannelChangedUiRefresh != null) {
                            onChannelChangedUiRefresh.run();
                        }
                        long delayMs = result.effectiveChannelChanged ? 180L : 60L;
                        AndroidUtilities.runOnUIThread(() -> {
                            if (isShowing()) {
                                dismiss();
                            }
                            if (result.shouldTriggerImmediateCheck() && onRequestManualCheck != null) {
                                onRequestManualCheck.run();
                            }
                        }, delayMs);
                    }
            );
        };

        offCell.setTag(UpdateConfig.CHANNEL_OFF);
        releaseCell.setTag(UpdateConfig.CHANNEL_RELEASE);
        betaCell.setTag(UpdateConfig.CHANNEL_BETA);

        offCell.setOnClickListener(pickHandler);
        releaseCell.setOnClickListener(pickHandler);
        betaCell.setOnClickListener(pickHandler);

        return scrollView;
    }

    private static TextView createInlineErrorView(@NonNull Context context, int textGravity) {
        TextView errorView = new TextView(context);
        errorView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        errorView.setTextColor(Theme.getColor(Theme.key_text_RedRegular));
        errorView.setGravity(textGravity);
        errorView.setVisibility(View.GONE);
        errorView.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        return errorView;
    }

    private static RadioButtonCell createOptionCell(
            @NonNull Context context,
            @NonNull String title,
            @NonNull String description,
            boolean divider,
            boolean checked
    ) {
        RadioButtonCell cell = new RadioButtonCell(context, true);
        cell.setBackground(Theme.getSelectorDrawable(false));
        cell.setMinimumHeight(dp(56));
        cell.setTextAndValueAndCheck(title, description, divider, checked);
        cell.setContentDescription(TextUtils.isEmpty(description) ? title : (title + ". " + description));
        return cell;
    }
}
