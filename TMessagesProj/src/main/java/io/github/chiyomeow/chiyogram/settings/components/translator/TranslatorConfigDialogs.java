package io.github.chiyomeow.chiyogram.settings.components.translator;

import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.text.Editable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.style.ClickableSpan;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.messenger.browser.Browser;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.features.llm.LlmConfig;
import io.github.chiyomeow.chiyogram.features.llm.LlmUrlNormalizer;
import io.github.chiyomeow.chiyogram.features.llm.ui.LlmEditTextFactory;
import io.github.chiyomeow.chiyogram.features.translator.TranslatorConfig;
import io.github.chiyomeow.chiyogram.ui.components.InputFeedback;

/**
 * Pure-Java configuration editor dialogs for translator API keys, custom LLM endpoints (with
 * credential-preservation confirmation), and custom system/user prompts with clickable
 * {@code @text}/{@code @toLang} placeholders.
 */
public final class TranslatorConfigDialogs {

    private static final Map<String, String> PROVIDER_KEY_URLS;
    private static final Pattern PLACEHOLDER_PATTERN = Pattern.compile("@(?:text|toLang)", Pattern.CASE_INSENSITIVE);

    static {
        Map<String, String> urls = new HashMap<>();
        urls.put(LlmConfig.LLM_PROVIDER_OPENAI_KEY.getKey(), "https://platform.openai.com/api-keys");
        urls.put(LlmConfig.LLM_PROVIDER_GEMINI_KEY.getKey(), "https://aistudio.google.com/app/apikey");
        urls.put(LlmConfig.LLM_PROVIDER_VERTEX_KEY.getKey(), "https://console.cloud.google.com/agent-platform/studio/settings/api-keys");
        urls.put(LlmConfig.LLM_PROVIDER_GROQ_KEY.getKey(), "https://console.groq.com/keys");
        urls.put(LlmConfig.LLM_PROVIDER_DEEPSEEK_KEY.getKey(), "https://platform.deepseek.com/api_keys");
        urls.put(LlmConfig.LLM_PROVIDER_XAI_KEY.getKey(), "https://console.x.ai");
        urls.put(LlmConfig.LLM_PROVIDER_CEREBRAS_KEY.getKey(), "https://cloud.cerebras.ai");
        urls.put(LlmConfig.LLM_PROVIDER_OLLAMA_CLOUD_KEY.getKey(), "https://ollama.com/settings/keys");
        urls.put(LlmConfig.LLM_PROVIDER_OPENROUTER_KEY.getKey(), "https://openrouter.ai/keys");
        urls.put(LlmConfig.LLM_PROVIDER_VERCEL_AI_GATEWAY_KEY.getKey(), "https://vercel.com/ai-gateway");
        urls.put(TranslatorConfig.KEY_GOOGLE_CLOUD_TRANSLATE_KEY, "https://console.cloud.google.com/apis/credentials");
        urls.put(TranslatorConfig.KEY_DEEPL_TRANSLATE_KEY, "https://www.deepl.com/your-account/keys");
        PROVIDER_KEY_URLS = Collections.unmodifiableMap(urls);
    }

    private TranslatorConfigDialogs() {
    }

    @Nullable
    public static String getProviderKeyUrl(@Nullable String configKey) {
        return configKey != null ? PROVIDER_KEY_URLS.get(configKey) : null;
    }

    /**
     * Masks an API key for row-value display without exposing secret characters.
     */
    public static String formatMaskedKeyValue(@Nullable String rawValue, String emptyPlaceholder) {
        if (rawValue == null || rawValue.trim().isEmpty()) {
            return emptyPlaceholder;
        }
        return "••••••••";
    }

    public static void showConfigDialog(
            BaseFragment fragment,
            ConfigKey.StringKey configKey,
            CharSequence title,
            CharSequence subtitle,
            String hint,
            boolean multiline,
            boolean clickablePlaceholders,
            @Nullable Runnable onSaved
    ) {
        if (fragment == null || configKey == null) {
            return;
        }
        Context context = fragment.getParentActivity();
        if (context == null) {
            return;
        }
        Theme.ResourcesProvider resourcesProvider = fragment.getResourceProvider();

        AlertDialog.Builder builder = new AlertDialog.Builder(context, resourcesProvider);
        builder.setTitle(title);
        builder.setCustomViewOffset(0);

        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.VERTICAL);

        String currentValue = configKey.get();
        if (configKey == LlmConfig.LLM_API_URL) {
            // Preserve raw persisted URL when editing so users see invalid stored URLs they need to fix.
            String rawUrl = ConfigStores.main().getString(LlmConfig.KEY_LLM_API_URL, null);
            if (rawUrl != null) {
                currentValue = rawUrl;
            }
        }
        EditTextBoldCursor editText = multiline
                ? LlmEditTextFactory.createAndSetupMultilineEditText(
                        context, resourcesProvider, currentValue, hint, EditorInfo.IME_ACTION_DONE, true)
                : LlmEditTextFactory.createAndSetupEditText(
                        context, resourcesProvider, currentValue, hint, EditorInfo.IME_ACTION_DONE, true);
        container.addView(editText, LayoutHelper.createLinear(
                LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 24, 0, 24, 0));

        CharSequence enhancedSubtitle = buildEnhancedSubtitle(fragment, configKey.getKey(), subtitle);
        if (clickablePlaceholders) {
            enhancedSubtitle = makePlaceholdersClickable(enhancedSubtitle, editText);
        }
        builder.setMessage(enhancedSubtitle);
        builder.setView(container);
        builder.setNegativeButton(getString(R.string.Cancel), null);
        builder.setPositiveButton(getString(R.string.OK), null);

        AlertDialog dialog = builder.create();
        fragment.showDialog(dialog);

        View okButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (okButton != null) {
            okButton.setOnClickListener(v -> {
                String value = editText.getText() != null ? editText.getText().toString() : "";
                if (configKey == LlmConfig.LLM_API_URL) {
                    if (!LlmUrlNormalizer.isValidBaseUrl(value)) {
                        InputFeedback.showInputError(editText);
                        return;
                    }
                    String existingRawUrl = ConfigStores.main().getString(LlmConfig.KEY_LLM_API_URL, null);
                    String existingKey = LlmConfig.LLM_API_KEY.get();
                    if (LlmConfig.shouldPromptClearCustomKeyOnUrlChange(existingRawUrl, value, existingKey)) {
                        final String targetUrl = value;
                        AlertDialog.Builder confirmBuilder = new AlertDialog.Builder(context, resourcesProvider);
                        confirmBuilder.setTitle(getString(R.string.LlmCustomUrlChangedTitle));
                        confirmBuilder.setMessage(getString(R.string.LlmCustomUrlChangedMessage));
                        confirmBuilder.setPositiveButton(getString(R.string.LlmCustomUrlClearKey), (d2, w2) -> {
                            LlmConfig.updateCustomBaseUrl(targetUrl, true);
                            if (onSaved != null) {
                                onSaved.run();
                            }
                            dialog.dismiss();
                        });
                        confirmBuilder.setNeutralButton(getString(R.string.LlmCustomUrlKeepKey), (d2, w2) -> {
                            LlmConfig.updateCustomBaseUrl(targetUrl, false);
                            if (onSaved != null) {
                                onSaved.run();
                            }
                            dialog.dismiss();
                        });
                        confirmBuilder.setNegativeButton(getString(R.string.Cancel), null);
                        fragment.showDialog(confirmBuilder.create());
                        return;
                    }
                    LlmConfig.updateCustomBaseUrl(value, false);
                } else {
                    String trimmedOrEmpty = value.trim().isEmpty() ? "" : value;
                    configKey.set(trimmedOrEmpty);
                }
                if (onSaved != null) {
                    onSaved.run();
                }
                dialog.dismiss();
            });
        }
    }

    private static CharSequence buildEnhancedSubtitle(
            BaseFragment fragment,
            String configKey,
            CharSequence originalSubtitle
    ) {
        String providerUrl = getProviderKeyUrl(configKey);
        if (providerUrl == null) {
            return originalSubtitle;
        }
        return AndroidUtilities.replaceSingleTag(
                originalSubtitle + "\n**" + getString(R.string.HowToObtain) + "**",
                -1,
                AndroidUtilities.REPLACING_TAG_TYPE_LINKBOLD,
                () -> Browser.openUrl(fragment.getParentActivity(), providerUrl),
                fragment.getResourceProvider()
        );
    }

    private static CharSequence makePlaceholdersClickable(CharSequence subtitle, EditTextBoldCursor editText) {
        SpannableStringBuilder spannable = subtitle instanceof SpannableStringBuilder
                ? (SpannableStringBuilder) subtitle
                : new SpannableStringBuilder(subtitle);
        AndroidUtilities.replaceTags(spannable);

        Matcher matcher = PLACEHOLDER_PATTERN.matcher(spannable);
        while (matcher.find()) {
            String token = matcher.group();
            String placeholder = token.equalsIgnoreCase("@text") ? "@text" : "@toLang";
            spannable.setSpan(new ClickableSpan() {
                @Override
                public void updateDrawState(@NonNull TextPaint ds) {
                    super.updateDrawState(ds);
                    ds.setUnderlineText(false);
                }

                @Override
                public void onClick(@NonNull View widget) {
                    insertTextAtCursor(editText, placeholder);
                }
            }, matcher.start(), matcher.end(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return spannable;
    }

    private static void insertTextAtCursor(EditTextBoldCursor editText, String text) {
        if (editText == null || TextUtils.isEmpty(text)) {
            return;
        }
        try {
            editText.requestFocus();
            AndroidUtilities.showKeyboard(editText);
            Editable editable = editText.getText();
            if (editable == null) {
                return;
            }
            int start = editText.getSelectionStart();
            int end = editText.getSelectionEnd();
            if (start < 0 || end < 0) {
                start = end = editable.length();
            }
            int min = Math.min(start, end);
            int max = Math.max(start, end);
            editable.replace(min, max, text);
            int newCursor = min + text.length();
            editText.setSelection(newCursor, newCursor);
        } catch (Exception ignore) {
        }
    }
}
