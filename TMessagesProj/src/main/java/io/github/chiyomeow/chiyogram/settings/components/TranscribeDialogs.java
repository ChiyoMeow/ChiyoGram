package io.github.chiyomeow.chiyogram.settings.components;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.LinearLayout;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.BotWebViewVibrationEffect;
import org.telegram.messenger.R;
import org.telegram.messenger.browser.Browser;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;

import io.github.chiyomeow.chiyogram.features.llm.LlmUrlNormalizer;
import io.github.chiyomeow.chiyogram.features.media.transcribe.TranscribeConfig;

/**
 * Credential and prompt configuration dialogs for third-party voice transcription providers.
 *
 * <p>Unlike legacy {@code TranscribeHelper}, Gemini credentials saved here NEVER reverse-write
 * into {@code LlmConfig}, and changing the OpenAI-compatible base URL prompts to clear any
 * previously saved API key before persisting atomically.
 */
public final class TranscribeDialogs {

    private TranscribeDialogs() {
    }

    private static EditTextBoldCursor createAndSetupEditText(
            Context context,
            Theme.ResourcesProvider resourcesProvider,
            String initialText,
            String hintText,
            int imeOptions,
            boolean requestFocus
    ) {
        EditTextBoldCursor editText = new EditTextBoldCursor(context) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(dp(64), View.MeasureSpec.EXACTLY));
            }
        };
        editText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18);
        editText.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
        editText.setHintColor(Theme.getColor(Theme.key_windowBackgroundWhiteHintText, resourcesProvider));
        editText.setHeaderHintColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueHeader, resourcesProvider));
        editText.setSingleLine(true);
        editText.setFocusable(true);
        editText.setTransformHintToHeader(true);
        editText.setLineColors(
                Theme.getColor(Theme.key_windowBackgroundWhiteInputField, resourcesProvider),
                Theme.getColor(Theme.key_windowBackgroundWhiteInputFieldActivated, resourcesProvider),
                Theme.getColor(Theme.key_text_RedRegular, resourcesProvider)
        );
        editText.setBackground(null);
        editText.setPadding(0, 0, 0, 0);
        editText.setText(initialText != null ? initialText : "");
        editText.setHintText(hintText);
        editText.setImeOptions(imeOptions);
        if (requestFocus) {
            editText.requestFocus();
        }
        return editText;
    }

    public static void showCfCredentialsDialog(BaseFragment fragment) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        Theme.ResourcesProvider resourcesProvider = fragment.getResourceProvider();
        Context context = fragment.getParentActivity();
        AlertDialog.Builder builder = new AlertDialog.Builder(context, resourcesProvider);
        builder.setTitle(getString(R.string.CloudflareCredentials));
        builder.setMessage(AndroidUtilities.replaceSingleTag(
                getString(R.string.CloudflareCredentialsDialog),
                -1,
                AndroidUtilities.REPLACING_TAG_TYPE_LINKBOLD,
                () -> {
                    fragment.dismissCurrentDialog();
                    Browser.openUrl(context, "https://developers.cloudflare.com/workers-ai/get-started/rest-api");
                },
                resourcesProvider
        ));
        builder.setCustomViewOffset(0);

        LinearLayout ll = new LinearLayout(context);
        ll.setOrientation(LinearLayout.VERTICAL);

        EditTextBoldCursor editTextAccountId = createAndSetupEditText(
                context,
                resourcesProvider,
                TranscribeConfig.CF_ACCOUNT_ID.get(),
                getString(R.string.CloudflareAccountID),
                EditorInfo.IME_ACTION_NEXT,
                true
        );
        ll.addView(editTextAccountId, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 24, 0, 24, 0));

        EditTextBoldCursor editTextApiToken = createAndSetupEditText(
                context,
                resourcesProvider,
                TranscribeConfig.CF_API_TOKEN.get(),
                getString(R.string.CloudflareAPIToken),
                EditorInfo.IME_ACTION_DONE,
                false
        );
        ll.addView(editTextApiToken, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 24, 0, 24, 0));

        builder.setView(ll);
        builder.setNegativeButton(getString(R.string.Cancel), null);
        builder.setPositiveButton(getString(R.string.OK), null);
        AlertDialog dialog = builder.create();
        fragment.showDialog(dialog);
        View button = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (button != null) {
            button.setOnClickListener(v -> {
                CharSequence accountId = editTextAccountId.getText();
                if (!TextUtils.isEmpty(accountId) && accountId.length() < 32) {
                    AndroidUtilities.shakeViewSpring(editTextAccountId, -6);
                    BotWebViewVibrationEffect.APP_ERROR.vibrate();
                    return;
                }
                CharSequence apiToken = editTextApiToken.getText();
                if (!TextUtils.isEmpty(apiToken) && apiToken.length() < 40) {
                    AndroidUtilities.shakeViewSpring(editTextApiToken, -6);
                    BotWebViewVibrationEffect.APP_ERROR.vibrate();
                    return;
                }
                TranscribeConfig.CF_ACCOUNT_ID.set(accountId == null ? "" : accountId.toString().trim());
                TranscribeConfig.CF_API_TOKEN.set(apiToken == null ? "" : apiToken.toString().trim());
                TranscribeConfig.bumpConfigEpoch();
                dialog.dismiss();
            });
        }
    }

    public static void showGeminiApiKeyDialog(BaseFragment fragment) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        Theme.ResourcesProvider resourcesProvider = fragment.getResourceProvider();
        Context context = fragment.getParentActivity();
        AlertDialog.Builder builder = new AlertDialog.Builder(context, resourcesProvider);
        builder.setTitle(getString(R.string.LlmProviderGeminiKey));
        builder.setMessage(AndroidUtilities.replaceSingleTag(
                getString(R.string.GeminiApiKeyDialog),
                -1,
                AndroidUtilities.REPLACING_TAG_TYPE_LINKBOLD,
                () -> {
                    fragment.dismissCurrentDialog();
                    Browser.openUrl(context, "https://aistudio.google.com/app/apikey");
                },
                resourcesProvider
        ));
        builder.setCustomViewOffset(0);

        LinearLayout ll = new LinearLayout(context);
        ll.setOrientation(LinearLayout.VERTICAL);

        EditTextBoldCursor editTextApiKey = createAndSetupEditText(
                context,
                resourcesProvider,
                TranscribeConfig.GEMINI_API_KEY.get(),
                getString(R.string.LlmApiKey),
                EditorInfo.IME_ACTION_DONE,
                true
        );
        ll.addView(editTextApiKey, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 24, 0, 24, 0));

        EditTextBoldCursor editTextPrompt = createAndSetupEditText(
                context,
                resourcesProvider,
                TranscribeConfig.GEMINI_PROMPT.get(),
                getString(R.string.TranscribeProviderGeminiPrompt),
                EditorInfo.IME_ACTION_DONE,
                false
        );
        ll.addView(editTextPrompt, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 24, 0, 24, 0));

        builder.setView(ll);
        builder.setNegativeButton(getString(R.string.Cancel), null);
        builder.setPositiveButton(getString(R.string.OK), null);
        AlertDialog dialog = builder.create();
        fragment.showDialog(dialog);
        View button = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (button != null) {
            button.setOnClickListener(v -> {
                CharSequence apiKey = editTextApiKey.getText();
                if (!TextUtils.isEmpty(apiKey) && apiKey.length() < 39) {
                    AndroidUtilities.shakeViewSpring(editTextApiKey, -6);
                    BotWebViewVibrationEffect.APP_ERROR.vibrate();
                    return;
                }
                TranscribeConfig.GEMINI_API_KEY.set(apiKey == null ? "" : apiKey.toString().trim());
                CharSequence prompt = editTextPrompt.getText();
                TranscribeConfig.GEMINI_PROMPT.set(prompt == null ? "" : prompt.toString());
                TranscribeConfig.bumpConfigEpoch();
                dialog.dismiss();
            });
        }
    }

    public static void showOpenAiCredentialsDialog(BaseFragment fragment) {
        if (fragment == null || fragment.getParentActivity() == null) {
            return;
        }
        Theme.ResourcesProvider resourcesProvider = fragment.getResourceProvider();
        Context context = fragment.getParentActivity();
        AlertDialog.Builder builder = new AlertDialog.Builder(context, resourcesProvider);
        builder.setTitle(getString(R.string.TranscribeProviderOpenAI));
        builder.setMessage(AndroidUtilities.replaceSingleTag(
                getString(R.string.OpenAiApiCredentialsDialog),
                -1,
                AndroidUtilities.REPLACING_TAG_TYPE_LINKBOLD,
                () -> {
                    fragment.dismissCurrentDialog();
                    Browser.openUrl(context, "https://ai.google.dev/gemini-api/docs/openai#audio-understanding");
                },
                resourcesProvider
        ));
        builder.setCustomViewOffset(0);

        LinearLayout ll = new LinearLayout(context);
        ll.setOrientation(LinearLayout.VERTICAL);

        final String originalBase = TranscribeConfig.OPENAI_API_BASE.get();
        final String originalKey = TranscribeConfig.OPENAI_API_KEY.get();

        EditTextBoldCursor editTextApiBase = createAndSetupEditText(
                context,
                resourcesProvider,
                originalBase,
                getString(R.string.OpenAiApiBaseUrlHint),
                EditorInfo.IME_ACTION_NEXT,
                true
        );
        ll.addView(editTextApiBase, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 24, 0, 24, 0));

        EditTextBoldCursor editTextModel = createAndSetupEditText(
                context,
                resourcesProvider,
                TranscribeConfig.OPENAI_MODEL.get(),
                getString(R.string.LlmModelName),
                EditorInfo.IME_ACTION_NEXT,
                false
        );
        ll.addView(editTextModel, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 24, 0, 24, 0));

        EditTextBoldCursor editTextApiKey = createAndSetupEditText(
                context,
                resourcesProvider,
                originalKey,
                getString(R.string.LlmApiKey),
                EditorInfo.IME_ACTION_DONE,
                false
        );
        ll.addView(editTextApiKey, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 24, 0, 24, 0));

        EditTextBoldCursor editTextPrompt = createAndSetupEditText(
                context,
                resourcesProvider,
                TranscribeConfig.OPENAI_PROMPT.get(),
                getString(R.string.TranscribeProviderGeminiPrompt),
                EditorInfo.IME_ACTION_DONE,
                false
        );
        ll.addView(editTextPrompt, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 24, 0, 24, 0));

        builder.setView(ll);
        builder.setNegativeButton(getString(R.string.Cancel), null);
        builder.setPositiveButton(getString(R.string.OK), null);
        AlertDialog dialog = builder.create();
        fragment.showDialog(dialog);
        View button = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (button != null) {
            button.setOnClickListener(v -> {
                String apiBase = editTextApiBase.getText() == null ? "" : editTextApiBase.getText().toString().trim();
                String model = editTextModel.getText() == null ? "" : editTextModel.getText().toString().trim();
                String apiKey = editTextApiKey.getText() == null ? "" : editTextApiKey.getText().toString().trim();
                String prompt = editTextPrompt.getText() == null ? "" : editTextPrompt.getText().toString();

                if (!LlmUrlNormalizer.isValidBaseUrl(apiBase)) {
                    AndroidUtilities.shakeViewSpring(editTextApiBase, -6);
                    BotWebViewVibrationEffect.APP_ERROR.vibrate();
                    return;
                }

                String trimmedOldKey = originalKey != null ? originalKey.trim() : "";
                if (!trimmedOldKey.isEmpty()
                        && trimmedOldKey.equals(apiKey)
                        && TranscribeConfig.shouldPromptClearOpenAiKeyOnUrlChange(originalBase, apiBase, trimmedOldKey)) {
                    dialog.dismiss();
                    AlertDialog confirm = new AlertDialog.Builder(context, resourcesProvider)
                            .setTitle(getString(R.string.TranscribeOpenAiUrlChangedTitle))
                            .setMessage(getString(R.string.TranscribeOpenAiUrlChangedMessage))
                            .setPositiveButton(getString(R.string.LlmCustomUrlClearKey), (d, w) ->
                                    TranscribeConfig.updateOpenAiCredentials(apiBase, model, "", prompt))
                            .setNegativeButton(getString(R.string.LlmCustomUrlKeepKey), (d, w) ->
                                    TranscribeConfig.updateOpenAiCredentials(apiBase, model, apiKey, prompt))
                            .create();
                    fragment.showDialog(confirm);
                    return;
                }

                TranscribeConfig.updateOpenAiCredentials(apiBase, model, apiKey, prompt);
                dialog.dismiss();
            });
        }
    }
}
