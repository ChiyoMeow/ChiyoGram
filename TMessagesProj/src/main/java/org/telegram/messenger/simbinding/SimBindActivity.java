package org.telegram.messenger.simbinding;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.telegram.PhoneFormat.PhoneFormat;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.BuildVars;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.PushListenerController;
import org.telegram.messenger.R;
import org.telegram.messenger.SmsReceiver;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tlgen.*;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.INavigationLayout;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AlertsCreator;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RLottieImageView;
import org.telegram.ui.LaunchActivity;
import org.telegram.ui.LoginActivity;
import org.telegram.ui.SessionsActivity;
import org.telegram.ui.Stories.recorder.ButtonWithCounterView;

import java.util.ArrayList;

import io.github.chiyomeow.chiyogram.features.privacy.simbind.SimBindSupportPolicy;

/**
 * "Verify your SIM" screen of a frozen account. It replaces the whole fragment stack while the account is
 * frozen; the actions allowed to a frozen session open on top of it (code entry, devices).
 *
 * Variants: this device is the bound one (or nothing is bound yet) and has a SIM → Verify; another device is
 * bound → wait for it, with "the SIM is in this phone" for a phone that took over the SIM; no SIM → wait.
 */
public class SimBindActivity extends BaseFragment implements NotificationCenter.NotificationCenterDelegate {

    private RLottieImageView imageView;
    private TextView titleView;
    private TextView textView;
    private ButtonWithCounterView verifyButton;
    private ButtonWithCounterView hereButton;
    private ButtonWithCounterView switchButton;

    private boolean busy;

    @Override
    public boolean onFragmentCreate() {
        getNotificationCenter().addObserver(this, NotificationCenter.simBindStateChanged);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        getNotificationCenter().removeObserver(this, NotificationCenter.simBindStateChanged);
        super.onFragmentDestroy();
    }

    @Override
    public ActionBar createActionBar(Context context) {
        final ActionBar actionBar = super.createActionBar(context);
        actionBar.setAddToContainer(false);
        actionBar.setCastShadows(false);
        return actionBar;
    }

    @Override
    public View createView(Context context) {
        final FrameLayout root = new FrameLayout(context);
        root.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));

        final ScrollView scrollView = new ScrollView(context);
        scrollView.setFillViewport(true);
        root.addView(scrollView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        final LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(dp(32), AndroidUtilities.statusBarHeight + dp(32), dp(32), dp(16));
        scrollView.addView(container, new ScrollView.LayoutParams(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        final LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.CENTER);
        container.addView(layout, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 1f));

        final LinearLayout bottomLayout = new LinearLayout(context);
        bottomLayout.setOrientation(LinearLayout.VERTICAL);
        container.addView(bottomLayout, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 24, 0, 0));

        imageView = new RLottieImageView(context);
        imageView.setAutoRepeat(true);
        imageView.setAnimation(R.raw.utyan_change_number, 160, 160);
        imageView.playAnimation();
        layout.addView(imageView, LayoutHelper.createLinear(160, 160, Gravity.CENTER_HORIZONTAL, 0, 0, 0, 20));

        titleView = new TextView(context);
        titleView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 22);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setGravity(Gravity.CENTER);
        layout.addView(titleView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL, 0, 0, 0, 12));

        textView = new TextView(context);
        textView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText6));
        textView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        textView.setGravity(Gravity.CENTER);
        textView.setLineSpacing(dp(2), 1f);
        layout.addView(textView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL, 0, 0, 0, 28));

        verifyButton = new ButtonWithCounterView(context, null).setRound();
        verifyButton.setText(getString(R.string.SimBindVerify), false);
        verifyButton.setOnClickListener(v -> onVerify());
        layout.addView(verifyButton, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));

        hereButton = addSecondaryButton(bottomLayout, getString(R.string.SimBindHere), this::startBind);
        addSecondaryButton(bottomLayout, getString(R.string.Devices), () -> presentFragment(new SessionsActivity(0)));
        switchButton = addSecondaryButton(bottomLayout, getString(R.string.SimBindSwitchAccount), this::showAccounts);
        addSecondaryButton(bottomLayout, getString(R.string.LogOut), this::confirmLogout)
            .setTextColor(Theme.getColor(Theme.key_text_RedRegular));

        fragmentView = root;
        update();
        return fragmentView;
    }

    private ButtonWithCounterView addSecondaryButton(LinearLayout layout, String text, Runnable onClick) {
        final ButtonWithCounterView button = new ButtonWithCounterView(layout.getContext(), false, null).setRound();
        button.setText(text, false);
        button.setOnClickListener(v -> onClick.run());
        layout.addView(button, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48));
        return button;
    }

    private void update() {
        if (fragmentView == null) {
            return;
        }
        final SimBindController controller = SimBindController.getInstance(currentAccount);
        final boolean hasSim = SimBindController.canBindOnThisDevice();
        final String phone = formatPhone();
        if (controller.isSecondary()) {
            titleView.setText(getString(R.string.SimBindSecondaryTitle));
            textView.setText(AndroidUtilities.replaceTags(LocaleController.formatString(R.string.SimBindSecondaryText, phone)));
            verifyButton.setVisibility(View.GONE);
            hereButton.setVisibility(hasSim ? View.VISIBLE : View.GONE);
        } else if (hasSim) {
            titleView.setText(getString(R.string.SimBindTitle));
            textView.setText(AndroidUtilities.replaceTags(LocaleController.formatString(R.string.SimBindText, phone)));
            verifyButton.setVisibility(View.VISIBLE);
            hereButton.setVisibility(View.GONE);
        } else {
            titleView.setText(getString(R.string.SimBindTitle));
            textView.setText(AndroidUtilities.replaceTags(LocaleController.formatString(R.string.SimBindNoSimText, phone)));
            verifyButton.setVisibility(View.GONE);
            hereButton.setVisibility(View.GONE);
        }
        switchButton.setVisibility(otherAccounts().isEmpty() ? View.GONE : View.VISIBLE);
    }

    private String formatPhone() {
        final TLGen_User user = getUserConfig().getCurrentUser();
        if (user == null || TextUtils.isEmpty(user.phone)) {
            return "";
        }
        return PhoneFormat.getInstance().format("+" + user.phone);
    }

    private void onVerify() {
        if (busy) {
            return;
        }
        final SimBindController controller = SimBindController.getInstance(currentAccount);
        if (!controller.isPrimary()) {
            // nothing bound yet (or the binding is lost): bind this device
            startBind();
            return;
        }
        busy = true;
        verifyButton.setLoading(true);
        controller.verifyNow(result -> {
            busy = false;
            if (verifyButton != null) {
                verifyButton.setLoading(false);
            }
            if (result == SimBindController.VERIFY_NEEDS_BIND) {
                // the server took the fresh report and still wants a binding: the SIM differs from the bound one
                startBind();
            }
        });
    }

    /** Flow A: the code goes by SMS to the account's number and is read with the SMS Retriever. */
    private void startBind() {
        if (busy || getParentActivity() == null) {
            return;
        }
        final TLGen_User user = getUserConfig().getCurrentUser();
        if (user == null || TextUtils.isEmpty(user.phone)) {
            return;
        }
        busy = true;
        verifyButton.setLoading(true);
        startBind(this, () -> {
            busy = false;
            if (verifyButton != null) {
                verifyButton.setLoading(false);
            }
        });
    }

    /** The account is limited: explains it and offers the check (a bound primary) or the binding (any other session). */
    public static Dialog showLimitedAlert(BaseFragment fragment) {
        return showLimitedAlert(fragment, null);
    }

    public static Dialog showLimitedAlert(BaseFragment fragment, Dialog.OnDismissListener onDismissListener) {
        if (fragment.getParentActivity() == null) {
            return null;
        }
        final SimBindController controller = SimBindController.getInstance(fragment.getCurrentAccount());
        final TLGen_User user = UserConfig.getInstance(fragment.getCurrentAccount()).getCurrentUser();
        final String phone = user != null && !TextUtils.isEmpty(user.phone) ? PhoneFormat.getInstance().format("+" + user.phone) : "";
        final Dialog dialog = fragment.showDialog(new AlertDialog.Builder(fragment.getParentActivity())
            .setTitle(getString(R.string.SimBindLimitedTitle))
            .setMessage(AndroidUtilities.replaceTags(LocaleController.formatString(R.string.SimBindLimitedText, phone)))
            .setPositiveButton(getString(R.string.SimBindVerify), (d, w) -> verifyOrBind(fragment))
            .setNegativeButton(getString(R.string.SimBindLater), null)
            .create(), onDismissListener);
        if (dialog != null) {
            controller.onVerifyShown();
        }
        return dialog;
    }

    /**
     * Verify from a notice: a bound primary sends a fresh report first and binds only when the server still wants it
     * after taking that report; any other session binds.
     */
    public static void verifyOrBind(BaseFragment fragment) {
        final SimBindController controller = SimBindController.getInstance(fragment.getCurrentAccount());
        if (!controller.isPrimary()) {
            startBind(fragment, () -> {});
            return;
        }
        controller.verifyNow(result -> {
            if (result == SimBindController.VERIFY_NEEDS_BIND) {
                startBind(fragment, () -> {});
            }
        });
    }

    /**
     * Binds this device: prioritizes native SIM proof (Flow C, requesting {@code READ_PHONE_NUMBERS}
     * first when needed), and only falls back to Flow A automatic SMS when SMS Retriever is
     * genuinely viable on the current backend/build/device.
     */
    public static void startBind(BaseFragment fragment, Runnable done) {
        final int account = fragment.getCurrentAccount();
        final SimBindController controller = SimBindController.getInstance(account);
        final SimBindSupportPolicy.BindCapabilities capabilities = collectBindCapabilities(account, controller);
        final SimBindSupportPolicy.RouteDecision decision = SimBindSupportPolicy.evaluateBindStart(capabilities);

        if (decision.route == SimBindSupportPolicy.BindRoute.TRY_NATIVE) {
            runNativeBindWithFallback(fragment, account, controller, done);
            return;
        }
        if (decision.route == SimBindSupportPolicy.BindRoute.REQUEST_NUMBER_PERMISSION) {
            requestNumberPermissionAndRetryNative(fragment, account, controller, done);
            return;
        }
        if (decision.route == SimBindSupportPolicy.BindRoute.USE_SMS_FLOW_A) {
            startCodeBind(fragment, done);
            return;
        }
        done.run();
        showSmsFallbackUnavailableDialog(fragment, decision.canOfferNativePermissionRetry);
    }

    private static void runNativeBindWithFallback(
            BaseFragment fragment,
            int account,
            SimBindController controller,
            Runnable done
    ) {
        controller.bindNative(result -> {
            SimBindSupportPolicy.NativeBindOutcome outcome =
                    SimBindSupportPolicy.classifyNativeBindResult(result);
            switch (outcome) {
                case SUCCESS -> done.run();
                case STRONG_PRIMARY -> {
                    done.run();
                    AlertsCreator.showSimpleAlert(fragment, getString(R.string.SimBindSecondaryTitle), getString(R.string.SimBindStrongPrimary));
                }
                case FALLBACK_TO_SMS -> {
                    SimBindSupportPolicy.BindCapabilities fallbackCap = collectBindCapabilities(account, controller);
                    SimBindSupportPolicy.RouteDecision fallbackDecision =
                            SimBindSupportPolicy.evaluateAfterNativeFallback(fallbackCap);
                    if (fallbackDecision.route == SimBindSupportPolicy.BindRoute.USE_SMS_FLOW_A) {
                        startCodeBind(fragment, done);
                    } else {
                        done.run();
                        showSmsFallbackUnavailableDialog(fragment, fallbackDecision.canOfferNativePermissionRetry);
                    }
                }
                case NOT_AVAILABLE -> {
                    done.run();
                    AlertsCreator.showSimpleAlert(fragment, getString(R.string.SimBindTitle), getString(R.string.SimBindNotAvailable));
                }
                case RATE_LIMITED -> {
                    done.run();
                    showNativeRateLimitedDialog(fragment, SimBindSupportPolicy.parseFloodWaitSeconds(result));
                }
                case NETWORK_ERROR -> {
                    done.run();
                    showNativeRetryableErrorDialog(
                            fragment,
                            R.string.ChiyoSimBindNetworkErrorTitle,
                            R.string.ChiyoSimBindNetworkErrorMessage
                    );
                }
                case SERVER_ERROR -> {
                    done.run();
                    showNativeRetryableErrorDialog(
                            fragment,
                            R.string.ChiyoSimBindServerErrorTitle,
                            R.string.ChiyoSimBindServerErrorMessage
                    );
                }
            }
        });
    }

    private static void showNativeRateLimitedDialog(BaseFragment fragment, int waitSeconds) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        String message;
        if (waitSeconds > 0) {
            String timeString = waitSeconds < 60
                    ? LocaleController.formatPluralString("Seconds", waitSeconds)
                    : LocaleController.formatPluralString("Minutes", Math.max(1, (waitSeconds + 59) / 60));
            message = LocaleController.formatString("FloodWaitTime", R.string.FloodWaitTime, timeString);
        } else {
            message = getString(R.string.FloodWait);
        }
        AlertsCreator.showSimpleAlert(fragment, getString(R.string.ChiyoSimBindRateLimitedTitle), message);
    }

    private static void showNativeRetryableErrorDialog(
            BaseFragment fragment,
            int titleRes,
            int messageRes
    ) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(fragment.getParentActivity())
                .setTitle(getString(titleRes))
                .setMessage(getString(messageRes))
                .setPositiveButton(getString(R.string.Retry), (d, w) -> {
                    if (fragment instanceof SimBindActivity simBindActivity) {
                        simBindActivity.startBind();
                    } else {
                        startBind(fragment, () -> {});
                    }
                })
                .setNegativeButton(getString(R.string.Cancel), null);
        fragment.showDialog(builder.create());
    }

    private static void requestNumberPermissionAndRetryNative(
            BaseFragment fragment,
            int account,
            SimBindController controller,
            Runnable done
    ) {
        final Activity activity = fragment.getParentActivity();
        if (!(activity instanceof LaunchActivity launchActivity)) {
            SimBindSupportPolicy.RouteDecision fallback =
                    SimBindSupportPolicy.evaluateAfterNativeFallback(collectBindCapabilities(account, controller));
            if (fallback.route == SimBindSupportPolicy.BindRoute.USE_SMS_FLOW_A) {
                startCodeBind(fragment, done);
            } else {
                done.run();
                showSmsFallbackUnavailableDialog(fragment, fallback.canOfferNativePermissionRetry);
            }
            return;
        }
        launchActivity.requestSimBindNumberPermission(account, granted -> {
            if (granted && controller.canTryNative()) {
                runNativeBindWithFallback(fragment, account, controller, done);
                return;
            }
            SimBindSupportPolicy.RouteDecision fallback =
                    SimBindSupportPolicy.evaluateAfterNativeFallback(collectBindCapabilities(account, controller));
            if (fallback.route == SimBindSupportPolicy.BindRoute.USE_SMS_FLOW_A) {
                startCodeBind(fragment, done);
            } else {
                done.run();
                showSmsFallbackUnavailableDialog(fragment, fallback.canOfferNativePermissionRetry);
            }
        });
    }

    public static SimBindSupportPolicy.BindCapabilities collectBindCapabilities(int account, SimBindController controller) {
        final Context context = ApplicationLoader.applicationContext;
        final boolean isTestBackend = ConnectionsManager.getInstance(account).isTestBackend();
        final boolean hasGoogleServices = PushListenerController.getProvider().hasServices();
        return new SimBindSupportPolicy.BindCapabilities(
                isTestBackend,
                controller.isNativeBindConfigEnabled(),
                SimBindController.canBindOnThisDevice(),
                SimBindController.hasNumberPermission(),
                controller.canTryNative(),
                SimBindSupportPolicy.isSmsReceiverRegistered(context),
                hasGoogleServices,
                SimBindSupportPolicy.computeInstalledAppSmsHash(context),
                BuildVars.getSmsHash()
        );
    }

    public static void showSmsFallbackUnavailableDialog(BaseFragment fragment, boolean canOfferNativeRetry) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(fragment.getParentActivity())
                .setTitle(getString(R.string.ChiyoSimBindSmsFallbackUnavailableTitle))
                .setMessage(getString(R.string.ChiyoSimBindSmsFallbackUnavailableMessage))
                .setPositiveButton(getString(R.string.OK), null);
        if (canOfferNativeRetry) {
            builder.setNeutralButton(getString(R.string.ChiyoSimBindRetryNative), (d, w) -> {
                if (fragment instanceof SimBindActivity simBindActivity) {
                    simBindActivity.startBind();
                } else {
                    startBind(fragment, () -> {});
                }
            });
        }
        fragment.showDialog(builder.create());
    }

    /** Flow A: the code goes by SMS to the account's number and is read with the SMS Retriever. */
    /** A new SIM binding SMS from the code screen, which the new screen replaces. */
    public static void requestNewCode(BaseFragment codeScreen) {
        startCodeBind(codeScreen, () -> {}, true);
    }

    private static void startCodeBind(BaseFragment fragment, Runnable done) {
        startCodeBind(fragment, done, false);
    }

    private static void startCodeBind(BaseFragment fragment, Runnable done, boolean replace) {
        final int account = fragment.getCurrentAccount();
        final SimBindController controller = SimBindController.getInstance(account);
        final SimBindSupportPolicy.BindCapabilities capabilities = collectBindCapabilities(account, controller);
        final SimBindSupportPolicy.RouteDecision fallbackDecision =
                SimBindSupportPolicy.evaluateAfterNativeFallback(capabilities);
        if (fallbackDecision.route != SimBindSupportPolicy.BindRoute.USE_SMS_FLOW_A) {
            done.run();
            BaseFragment dialogHost = fragment;
            if (replace) {
                final INavigationLayout layout = fragment.getParentLayout();
                if (layout != null && layout.getFragmentStack().size() >= 2) {
                    dialogHost = layout.getFragmentStack().get(layout.getFragmentStack().size() - 2);
                }
                fragment.finishFragment();
            }
            showSmsFallbackUnavailableDialog(dialogHost, fallbackDecision.canOfferNativePermissionRetry);
            return;
        }
        final TLGen_User user = UserConfig.getInstance(account).getCurrentUser();
        if (user == null || TextUtils.isEmpty(user.phone)) {
            done.run();
            return;
        }
        final TLMethod_account_requestSimBind req = new TLMethod_account_requestSimBind();
        req.settings = new TLGen_CodeSettings();
        final boolean retrieverReady = SimBindSupportPolicy.isSmsRetrieverUsableForProduction(
                capabilities.smsReceiverRegistered,
                capabilities.hasGoogleServices,
                capabilities.installedAppSmsHash,
                capabilities.serverExpectedSmsHash
        );
        req.settings.allow_app_hash = retrieverReady;
        final SharedPreferences preferences = ApplicationLoader.applicationContext.getSharedPreferences("mainconfig", Activity.MODE_PRIVATE);
        if (req.settings.allow_app_hash) {
            preferences.edit().putString("sms_hash", BuildVars.getSmsHash()).apply();
        } else {
            preferences.edit().remove("sms_hash").apply();
        }
        SmsReceiver.lastSubscriptionId = -1;
        SmsReceiver.retrieverStarted = false;
        final Bundle params = new Bundle();
        params.putString("phone", "+" + user.phone);
        params.putString("phoneFormated", user.phone);
        ConnectionsManager.getInstance(account).sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            done.run();
            if (response instanceof TLGen_auth_SentCode_sentCode) {
                final LoginActivity codeScreen = new LoginActivity().simBind(user.phone, params, (TLGen_auth_SentCode_sentCode) response);
                final INavigationLayout layout = fragment.getParentLayout();
                if (replace && layout != null) {
                    // the old screen stops waiting for the SMS when it is destroyed, so it goes before the new one starts
                    fragment.removeSelfFromStack(true);
                    final BaseFragment below = layout.getLastFragment();
                    if (below != null) {
                        below.presentFragment(codeScreen);
                    }
                } else {
                    fragment.presentFragment(codeScreen);
                }
            } else if (error != null) {
                if ("SIM_BIND_NOT_IN_SCOPE".equals(error.text) || "SIM_BIND_MOBILE_REQUIRED".equals(error.text)) {
                    AlertsCreator.showSimpleAlert(fragment, getString(R.string.SimBindTitle), getString(R.string.SimBindNotAvailable));
                } else if (SimBindController.ERROR_STRONG_PRIMARY.equals(error.text)) {
                    AlertsCreator.showSimpleAlert(fragment, getString(R.string.SimBindSecondaryTitle), getString(R.string.SimBindStrongPrimary));
                } else {
                    AlertsCreator.processError(account, error, fragment, req);
                }
            }
        }), ConnectionsManager.RequestFlagFailOnServerErrors);
    }

    private ArrayList<Integer> otherAccounts() {
        final ArrayList<Integer> list = new ArrayList<>();
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (a != currentAccount && UserConfig.getInstance(a).isClientActivated()) {
                list.add(a);
            }
        }
        return list;
    }

    private void showAccounts() {
        final ArrayList<Integer> accounts = otherAccounts();
        if (accounts.isEmpty() || getParentActivity() == null) {
            return;
        }
        final CharSequence[] names = new CharSequence[accounts.size()];
        for (int i = 0; i < names.length; i++) {
            final TLGen_User user = UserConfig.getInstance(accounts.get(i)).getCurrentUser();
            names[i] = user != null ? UserObject.getUserName(user) : "";
        }
        showDialog(new AlertDialog.Builder(getParentActivity())
            .setTitle(getString(R.string.SimBindSwitchAccount))
            .setItems(names, (dialog, which) -> {
                final Activity activity = getParentActivity();
                if (activity instanceof LaunchActivity) {
                    ((LaunchActivity) activity).switchToAccount(accounts.get(which), true);
                }
            })
            .create());
    }

    private void confirmLogout() {
        if (getParentActivity() == null) {
            return;
        }
        final AlertDialog dialog = new AlertDialog.Builder(getParentActivity())
            .setTitle(getString(R.string.LogOut))
            .setMessage(getString(R.string.AreYouSureLogout))
            .setPositiveButton(getString(R.string.LogOut), (d, w) -> getMessagesController().performLogout(1))
            .setNegativeButton(getString(R.string.Cancel), null)
            .create();
        showDialog(dialog);
        final TextView button = (TextView) dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (button != null) {
            button.setTextColor(Theme.getColor(Theme.key_text_RedBold));
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        update();
        SimBindController.getInstance(currentAccount).onVerifyShown();
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.simBindStateChanged) {
            update();
        }
    }

    @Override
    public boolean isSwipeBackEnabled(android.view.MotionEvent event) {
        return false;
    }
}
