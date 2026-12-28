package io.github.chiyomeow.chiyogram.features.translator.ui;

import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.view.View;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.AlertDialog;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import io.github.chiyomeow.chiyogram.features.translator.TranslationProviderId;
import io.github.chiyomeow.chiyogram.features.translator.TranslatorConfig;
import io.github.chiyomeow.chiyogram.ui.dialogs.PopupBuilder;

/**
 * Translation failure dialog allowing the user to retry or switch the default translation
 * provider directly. Split out of legacy {@code AlertUtil.kt} so {@code ui.dialogs.AlertHelper}
 * never depends on {@code features.*}.
 */
public final class TranslationErrorDialog {

    public record ProviderOption(int providerId, int nameResId) {
    }

    private static final List<ProviderOption> SELECTABLE_PROVIDERS = Collections.unmodifiableList(Arrays.asList(
            new ProviderOption(TranslationProviderId.GOOGLE, R.string.ProviderGoogleTranslate),
            new ProviderOption(TranslationProviderId.YANDEX, R.string.ProviderYandexTranslate),
            new ProviderOption(TranslationProviderId.LINGO, R.string.ProviderLingocloud),
            new ProviderOption(TranslationProviderId.MICROSOFT, R.string.ProviderMicrosoftTranslator),
            new ProviderOption(TranslationProviderId.REAL_MICROSOFT, R.string.ProviderRealMicrosoftTranslator),
            new ProviderOption(TranslationProviderId.DEEPL, R.string.ProviderDeepLTranslate),
            new ProviderOption(TranslationProviderId.TELEGRAM, R.string.ProviderTelegramAPI),
            new ProviderOption(TranslationProviderId.TRANSMART, R.string.ProviderTranSmartTranslate),
            new ProviderOption(TranslationProviderId.LLM, R.string.ProviderLLMTranslator)
    ));

    private TranslationErrorDialog() {
    }

    public static List<ProviderOption> getSelectableProviders() {
        return SELECTABLE_PROVIDERS;
    }

    public static void showTransFailedDialog(
            Context ctx,
            boolean noRetry,
            String message,
            Runnable retryRunnable
    ) {
        AndroidUtilities.runOnUIThread(() -> {
            if (ctx == null) {
                return;
            }
            ctx.setTheme(R.style.Theme_TMessages);
            AtomicReference<AlertDialog> reference = new AtomicReference<>();

            AlertDialog.Builder builder = new AlertDialog.Builder(ctx);
            builder.setTitle(getString(R.string.TranslateFailed));
            builder.setMessage(message);

            builder.setNeutralButton(getString(R.string.ChangeTranslateProvider), (dialog, which) -> {
                AlertDialog currentDialog = reference.get();
                if (currentDialog == null) {
                    return;
                }
                View view = currentDialog.getButton(AlertDialog.BUTTON_NEUTRAL);
                PopupBuilder popup = new PopupBuilder(view, true);
                CharSequence[] itemNames = new CharSequence[SELECTABLE_PROVIDERS.size()];
                for (int i = 0; i < SELECTABLE_PROVIDERS.size(); i++) {
                    itemNames[i] = getString(SELECTABLE_PROVIDERS.get(i).nameResId());
                }
                popup.setItems(itemNames, (index, text) -> {
                    currentDialog.dismiss();
                    TranslatorConfig.setDefaultProvider(SELECTABLE_PROVIDERS.get(index).providerId());
                    if (retryRunnable != null) {
                        retryRunnable.run();
                    }
                });
                popup.show();
            });

            if (noRetry) {
                builder.setPositiveButton(getString(R.string.Cancel), (dialog, which) -> {
                    AlertDialog currentDialog = reference.get();
                    if (currentDialog != null) {
                        currentDialog.dismiss();
                    }
                });
            } else {
                builder.setPositiveButton(getString(R.string.Retry), (dialog, which) -> {
                    AlertDialog currentDialog = reference.get();
                    if (currentDialog != null) {
                        currentDialog.dismiss();
                    }
                    if (retryRunnable != null) {
                        retryRunnable.run();
                    }
                });
                builder.setNegativeButton(getString(R.string.Cancel), (dialog, which) -> {
                    AlertDialog currentDialog = reference.get();
                    if (currentDialog != null) {
                        currentDialog.dismiss();
                    }
                });
            }

            AlertDialog created = builder.create();
            created.setDismissDialogByButtons(false);
            reference.set(created);
            created.show();
        });
    }
}
