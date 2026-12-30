package io.github.chiyomeow.chiyogram.features.general.ui;

import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.text.InputType;
import android.text.TextUtils;
import android.view.View;
import android.widget.EditText;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.FileLog;
import org.telegram.messenger.PushListenerController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;

import java.util.concurrent.atomic.AtomicInteger;

import io.github.chiyomeow.chiyogram.core.config.CustomApiConfig;
import io.github.chiyomeow.chiyogram.core.process.AppRestartActivity;
import io.github.chiyomeow.chiyogram.features.general.PushServiceCoordinator;
import io.github.chiyomeow.chiyogram.ui.components.InputFeedback;
import io.github.chiyomeow.chiyogram.ui.sheets.BottomSheetBuilder;

/**
 * Bottom sheet allowing users on the login screen to configure or clear custom Telegram API
 * credentials ({@link CustomApiConfig}), coordinating push registration and prompting restart.
 */
public final class CustomApiSheet {

    private CustomApiSheet() {
    }

    public static void show(@NonNull BaseFragment fragment) {
        show(fragment, () -> AppRestartActivity.triggerRebirth(fragment.getContext()));
    }

    public static void show(@NonNull BaseFragment fragment, @Nullable Runnable onRestartRequested) {
        final Context context = fragment.getContext();
        if (context == null) {
            return;
        }

        AtomicInteger useApiType = new AtomicInteger(-1);
        BottomSheetBuilder builder = new BottomSheetBuilder(context);
        EditText[] inputs = new EditText[2];

        boolean customSelected = CustomApiConfig.isCustomApiSelected();

        builder.addTitle(getString(R.string.CustomApi), true, getString(R.string.UseCustomApiNotice));

        builder.addRadioItem(getString(R.string.CustomApiNo), !customSelected, cell -> {
            useApiType.set(CustomApiConfig.API_TYPE_DEFAULT);
            builder.doRadioCheck(cell);
            for (EditText input : inputs) {
                input.setVisibility(View.GONE);
            }
        });

        builder.addRadioItem(getString(R.string.CustomApiInput), customSelected, cell -> {
            useApiType.set(CustomApiConfig.API_TYPE_CUSTOM);
            builder.doRadioCheck(cell);
            for (EditText input : inputs) {
                input.setVisibility(View.VISIBLE);
            }
        });

        inputs[0] = builder.addEditText("App ID");
        inputs[0].setInputType(InputType.TYPE_CLASS_NUMBER);
        int storedAppId = CustomApiConfig.getStoredCustomAppId();
        if (storedAppId != 0) {
            inputs[0].setText(String.valueOf(storedAppId));
        }

        inputs[1] = builder.addEditText("App Hash");
        String storedAppHash = CustomApiConfig.getStoredCustomAppHash();
        if (!TextUtils.isEmpty(storedAppHash)) {
            inputs[1].setText(storedAppHash);
        }

        if (!customSelected) {
            for (EditText input : inputs) {
                input.setVisibility(View.GONE);
            }
        }

        builder.addCancelButton();
        builder.addButton(getString(R.string.Set), true, it -> {
            int targetType = useApiType.get();
            if (targetType == -1) {
                targetType = CustomApiConfig.isCustomApiSelected()
                        ? CustomApiConfig.API_TYPE_CUSTOM
                        : CustomApiConfig.API_TYPE_DEFAULT;
            }

            if (targetType == CustomApiConfig.API_TYPE_CUSTOM) {
                String appIdStr = inputs[0].getText().toString().trim();
                String appHashStr = inputs[1].getText().toString().trim();

                boolean isAppIdEmpty = appIdStr.isEmpty();
                boolean isAppHashEmpty = appHashStr.isEmpty();

                if (isAppIdEmpty && isAppHashEmpty) {
                    PushServiceCoordinator.setPushService(true);
                    PushListenerController.reconcilePushRegistration();
                    CustomApiConfig.resetToDefault();
                    promptRestart(context, onRestartRequested);
                    return;
                }

                if (isAppIdEmpty) {
                    InputFeedback.showInputError(inputs[0]);
                    return;
                }
                int parsedAppId;
                try {
                    parsedAppId = Integer.parseInt(appIdStr);
                    if (!CustomApiConfig.isValidCustomAppId(parsedAppId)) {
                        InputFeedback.showInputError(inputs[0]);
                        return;
                    }
                } catch (NumberFormatException e) {
                    InputFeedback.showInputError(inputs[0]);
                    FileLog.e(e);
                    return;
                }

                if (!CustomApiConfig.isValidCustomAppHash(appHashStr)) {
                    InputFeedback.showInputError(inputs[1]);
                    return;
                }

                CustomApiConfig.setCustomApi(parsedAppId, appHashStr);
                PushServiceCoordinator.setPushService(false);
            } else {
                PushServiceCoordinator.setPushService(true);
                CustomApiConfig.resetToDefault();
            }

            PushListenerController.reconcilePushRegistration();
            promptRestart(context, onRestartRequested);
        });
        builder.show();
    }

    private static void promptRestart(@NonNull Context context, @Nullable Runnable onRestartRequested) {
        AlertDialog restart = new AlertDialog(context, 0);
        restart.setTitle(getString(R.string.NagramX));
        restart.setMessage(getString(R.string.RestartAppToTakeEffect));
        restart.setPositiveButton(getString(R.string.OK), (dialog, which) -> {
            if (onRestartRequested != null) {
                onRestartRequested.run();
            }
        });
        restart.show();
    }
}
