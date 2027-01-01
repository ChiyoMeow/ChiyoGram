package io.github.chiyomeow.chiyogram.settings.screens;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.LocaleController.getPluralString;
import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.DynamicDrawableSpan;
import android.text.style.ImageSpan;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.BotWebViewVibrationEffect;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.Components.AnimatedEmojiDrawable;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.Premium.PremiumGradient;
import org.telegram.ui.Components.TranslateAlert2;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.RestrictedLanguagesSelectActivity;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;

import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.features.llm.LlmConfig;
import io.github.chiyomeow.chiyogram.features.llm.LlmModelUtil;
import io.github.chiyomeow.chiyogram.features.llm.LlmPresetRegistry;
import io.github.chiyomeow.chiyogram.features.messages.menus.ChatMenuConfig;
import io.github.chiyomeow.chiyogram.features.translator.TranslationLocaleUtils;
import io.github.chiyomeow.chiyogram.features.translator.TranslationProviderCatalog;
import io.github.chiyomeow.chiyogram.features.translator.TranslationProviderId;
import io.github.chiyomeow.chiyogram.features.translator.TranslatorConfig;
import io.github.chiyomeow.chiyogram.settings.base.BaseChiyoSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.components.SettingsDialogs;
import io.github.chiyomeow.chiyogram.settings.components.SettingsItems;
import io.github.chiyomeow.chiyogram.settings.components.translator.LlmModelPickerDialog;
import io.github.chiyomeow.chiyogram.settings.components.translator.LlmTemperatureSeekBarView;
import io.github.chiyomeow.chiyogram.settings.components.translator.TranslatorConfigDialogs;
import io.github.chiyomeow.chiyogram.settings.search.SettingsSearchIndex;
import io.github.chiyomeow.chiyogram.features.translator.ui.TranslationSelectorPopups;

/**
 * Modern Telegram-Core-native Translator Settings screen replacing legacy
 * {@code NekoTranslatorSettingsActivity}. Built on {@link BaseChiyoSettingsActivity},
 * {@code UniversalFragment}, {@code SimpleActionBar}, and {@link UItem}, preserving GUID
 * {@code 13000}, deep-link aliases ({@code translator}, {@code translate}, {@code t}),
 * conditional provider/LLM rows, custom URL key-clear confirmation, and cancellable LLM model
 * discovery/testing.
 */
public class TranslatorSettingsActivity extends BaseChiyoSettingsActivity {

    public static final String SCREEN_KEY = "translator";
    public static final int BASE_GUID = 13000;

    public static final String ROW_TRANSLATE_TO = "TranslateTo";
    public static final String ROW_DO_NOT_TRANSLATE = "DoNotTranslate";
    public static final String ROW_LLM_MODEL_NAME = "LlmModelName";
    public static final String ROW_LLM_TEMPERATURE = "LlmTemperature";

    public static final int[] LLM_PRESET_IDS = new int[]{
            LlmPresetRegistry.CUSTOM,
            LlmPresetRegistry.OPENAI,
            LlmPresetRegistry.GOOGLE_AI_STUDIO,
            LlmPresetRegistry.GOOGLE_AGENT_PLATFORM,
            LlmPresetRegistry.GROQ,
            LlmPresetRegistry.DEEPSEEK,
            LlmPresetRegistry.XAI,
            LlmPresetRegistry.CEREBRAS,
            LlmPresetRegistry.OLLAMA_CLOUD,
            LlmPresetRegistry.OPENROUTER,
            LlmPresetRegistry.VERCEL_AI_GATEWAY,
    };

    private static final String[] CONTEXT_SIZE_LABELS = new String[]{"1", "3", "5", "7", "10"};

    // UI item IDs (decoupled from persistent searchGuidOffset)
    private static final int ID_SHOW_TRANSLATE = 1;
    private static final int ID_TELEGRAM_UI_AUTO_TRANSLATE = 2;
    private static final int ID_KEEP_MARKDOWN = 3;
    private static final int ID_ENABLE_LANGUAGE_DETECTION = 4;

    private static final int ID_TRANSLATION_PROVIDER = 10;
    private static final int ID_TRANSLATOR_MODE = 11;
    private static final int ID_TRANSLATE_TO = 12;
    private static final int ID_DO_NOT_TRANSLATE = 13;
    private static final int ID_PREFERRED_TARGET_LANG = 14;
    private static final int ID_GOOGLE_CLOUD_KEY = 15;
    private static final int ID_DEEPL_KEY = 16;

    private static final int ID_LLM_PROVIDER_PRESET = 20;
    private static final int ID_LLM_MODEL_NAME = 21;
    private static final int ID_LLM_API_KEY = 22;
    private static final int ID_LLM_API_URL = 23;
    private static final int ID_LLM_SYSTEM_PROMPT = 34;
    private static final int ID_LLM_USER_PROMPT = 35;
    private static final int ID_LLM_USE_CONTEXT = 36;
    private static final int ID_LLM_USE_CONTEXT_IN_AUTO = 37;
    private static final int ID_LLM_CONTEXT_SIZE = 38;
    private static final int ID_LLM_TEMPERATURE = 39;

    private static final int ID_ENABLE_SEPARATE_ARTICLE = 40;
    private static final int ID_ARTICLE_PROVIDER = 41;

    private static final int ID_GOOGLE_TRANSLATE_EXP = 45;
    private static final int ID_KEEP_TRANSLATOR_PREFS = 46;
    private static final int ID_ALLOW_CROSS_PROVIDER_FALLBACK = 47;

    public static final SettingsSearchIndex.ScreenDescriptor SEARCH_DESCRIPTOR =
            new SettingsSearchIndex.ScreenDescriptor(
                    SCREEN_KEY,
                    SettingsSearchIndex.aliases("translate", "t"),
                    BASE_GUID,
                    R.drawable.ic_translate,
                    R.string.TranslatorSettings,
                    Arrays.asList(
                            // Section 1: Options
                            new SettingsSearchIndex.RowDescriptor(ChatMenuConfig.KEY_SHOW_TRANSLATE, R.string.ShowTranslateButton, 1),
                            new SettingsSearchIndex.RowDescriptor(TranslatorConfig.KEY_TELEGRAM_UI_AUTO_TRANSLATE, R.string.TelegramUIAutoTranslate, 2),
                            new SettingsSearchIndex.RowDescriptor(TranslatorConfig.KEY_TRANSLATOR_KEEP_MARKDOWN, R.string.TranslatorKeepMarkdown, 3),
                            new SettingsSearchIndex.RowDescriptor(TranslatorConfig.KEY_ENABLE_LANGUAGE_DETECTION, R.string.EnableLanguageDetection, 4),

                            // Section 2: Translation
                            new SettingsSearchIndex.RowDescriptor(TranslatorConfig.KEY_TRANSLATION_PROVIDER, R.string.TranslationProvider, 10),
                            new SettingsSearchIndex.RowDescriptor(TranslatorConfig.KEY_TRANSLATOR_MODE, R.string.TranslatorMode, 11),
                            new SettingsSearchIndex.RowDescriptor(ROW_TRANSLATE_TO, R.string.TransToLang, 12),
                            new SettingsSearchIndex.RowDescriptor(ROW_DO_NOT_TRANSLATE, R.string.DoNotTranslate, 13),
                            new SettingsSearchIndex.RowDescriptor(TranslatorConfig.KEY_PREFERRED_TRANSLATE_TARGET_LANG, R.string.PreferredTranslateTargetLangName, 14),
                            new SettingsSearchIndex.RowDescriptor(
                                    TranslatorConfig.KEY_GOOGLE_CLOUD_TRANSLATE_KEY,
                                    R.string.GoogleCloudTransKey,
                                    15,
                                    TranslatorSettingsActivity::shouldShowGoogleCloudTranslateKeyRow,
                                    TranslatorConfig.KEY_TRANSLATION_PROVIDER
                            ),
                            new SettingsSearchIndex.RowDescriptor(
                                    TranslatorConfig.KEY_DEEPL_TRANSLATE_KEY,
                                    R.string.DeepLTranslateKey,
                                    16,
                                    TranslatorSettingsActivity::shouldShowDeepLTranslateKeyRow,
                                    TranslatorConfig.KEY_TRANSLATION_PROVIDER
                            ),

                            // Section 3: AI Translator
                            new SettingsSearchIndex.RowDescriptor(LlmConfig.LLM_PROVIDER_PRESET.getKey(), R.string.LlmProviderPreset, 20),
                            new SettingsSearchIndex.RowDescriptor(ROW_LLM_MODEL_NAME, R.string.LlmModelName, 21),
                            new SettingsSearchIndex.RowDescriptor(
                                    LlmConfig.KEY_LLM_API_KEY,
                                    R.string.LlmApiKey,
                                    22,
                                    () -> LlmConfig.getActivePreset() == LlmPresetRegistry.CUSTOM,
                                    LlmConfig.LLM_PROVIDER_PRESET.getKey()
                            ),
                            new SettingsSearchIndex.RowDescriptor(
                                    LlmConfig.KEY_LLM_API_URL,
                                    R.string.LlmApiUrl,
                                    23,
                                    () -> LlmConfig.getActivePreset() == LlmPresetRegistry.CUSTOM,
                                    LlmConfig.LLM_PROVIDER_PRESET.getKey()
                            ),
                            presetKeyDescriptor(LlmConfig.LLM_PROVIDER_OPENAI_KEY, LlmPresetRegistry.OPENAI, 24),
                            presetKeyDescriptor(LlmConfig.LLM_PROVIDER_GEMINI_KEY, LlmPresetRegistry.GOOGLE_AI_STUDIO, 25),
                            presetKeyDescriptor(LlmConfig.LLM_PROVIDER_GROQ_KEY, LlmPresetRegistry.GROQ, 26),
                            presetKeyDescriptor(LlmConfig.LLM_PROVIDER_DEEPSEEK_KEY, LlmPresetRegistry.DEEPSEEK, 27),
                            presetKeyDescriptor(LlmConfig.LLM_PROVIDER_XAI_KEY, LlmPresetRegistry.XAI, 28),
                            presetKeyDescriptor(LlmConfig.LLM_PROVIDER_CEREBRAS_KEY, LlmPresetRegistry.CEREBRAS, 29),
                            presetKeyDescriptor(LlmConfig.LLM_PROVIDER_OLLAMA_CLOUD_KEY, LlmPresetRegistry.OLLAMA_CLOUD, 30),
                            presetKeyDescriptor(LlmConfig.LLM_PROVIDER_OPENROUTER_KEY, LlmPresetRegistry.OPENROUTER, 31),
                            presetKeyDescriptor(LlmConfig.LLM_PROVIDER_VERCEL_AI_GATEWAY_KEY, LlmPresetRegistry.VERCEL_AI_GATEWAY, 32),
                            presetKeyDescriptor(LlmConfig.LLM_PROVIDER_VERTEX_KEY, LlmPresetRegistry.GOOGLE_AGENT_PLATFORM, 33),
                            new SettingsSearchIndex.RowDescriptor(LlmConfig.LLM_SYSTEM_PROMPT.getKey(), R.string.LlmSystemPrompt, 34),
                            new SettingsSearchIndex.RowDescriptor(LlmConfig.LLM_USER_PROMPT.getKey(), R.string.LlmUserPrompt, 35),
                            new SettingsSearchIndex.RowDescriptor(LlmConfig.LLM_USE_CONTEXT.getKey(), R.string.LlmUseContext, 36),
                            new SettingsSearchIndex.RowDescriptor(
                                    LlmConfig.LLM_USE_CONTEXT_IN_AUTO_TRANSLATE.getKey(),
                                    R.string.LlmUseContextInAutoTranslate,
                                    37,
                                    LlmConfig.LLM_USE_CONTEXT::get,
                                    LlmConfig.LLM_USE_CONTEXT.getKey()
                            ),
                            new SettingsSearchIndex.RowDescriptor(
                                    LlmConfig.LLM_CONTEXT_SIZE.getKey(),
                                    R.string.LlmContextSize,
                                    38,
                                    LlmConfig.LLM_USE_CONTEXT::get,
                                    LlmConfig.LLM_USE_CONTEXT.getKey()
                            ),
                            new SettingsSearchIndex.RowDescriptor(
                                    ROW_LLM_TEMPERATURE,
                                    R.string.LlmTemperature,
                                    39,
                                    TranslatorSettingsActivity::shouldShowTemperatureRow,
                                    ROW_LLM_MODEL_NAME
                            ),

                            // Section 4: Instant View Article Translation
                            new SettingsSearchIndex.RowDescriptor(TranslatorConfig.KEY_ENABLE_SEPARATE_ARTICLE_TRANSLATOR, R.string.EnableSeparateArticleTranslator, 40),
                            new SettingsSearchIndex.RowDescriptor(
                                    TranslatorConfig.KEY_ARTICLE_TRANSLATION_PROVIDER,
                                    R.string.ArticleTranslationProvider,
                                    41,
                                    TranslatorConfig::isSeparateArticleTranslatorEnabled,
                                    TranslatorConfig.KEY_ENABLE_SEPARATE_ARTICLE_TRANSLATOR
                            ),

                            // Section 5: Experimental
                            new SettingsSearchIndex.RowDescriptor(TranslatorConfig.KEY_GOOGLE_TRANSLATE_EXP, R.string.GoogleTranslateExp, 45),
                            new SettingsSearchIndex.RowDescriptor(TranslatorConfig.KEY_KEEP_TRANSLATOR_PREFERENCES, R.string.KeepTranslatorPreferences, 46),
                            new SettingsSearchIndex.RowDescriptor(TranslatorConfig.KEY_ALLOW_CROSS_PROVIDER_FALLBACK, R.string.AllowCrossProviderTranslationFallback, 47)
                    ),
                    TranslatorSettingsActivity::new
            );

    private static SettingsSearchIndex.RowDescriptor presetKeyDescriptor(
            ConfigKey.StringKey key,
            int presetId,
            int guidOffset
    ) {
        return new SettingsSearchIndex.RowDescriptor(
                key.getKey(),
                R.string.LlmApiKey,
                guidOffset,
                () -> LlmConfig.getActivePreset() == presetId,
                LlmConfig.LLM_PROVIDER_PRESET.getKey()
        );
    }

    private final int initialTranslationProvider;
    private final boolean initialAutoTranslateEnabled;
    @Nullable
    private LlmTemperatureSeekBarView temperatureSeekBarView;
    @Nullable
    private LlmModelPickerDialog.Session activeModelPickerSession;
    @Nullable
    private SpannableString premiumStar;

    public TranslatorSettingsActivity() {
        this.initialTranslationProvider = TranslatorConfig.getDefaultProvider();
        this.initialAutoTranslateEnabled = TranslatorConfig.TELEGRAM_UI_AUTO_TRANSLATE.get();
    }

    // ---- Pure-JVM visibility & fallback policies ----

    public static boolean shouldShowGoogleCloudTranslateKeyRow() {
        return TranslatorConfig.getDefaultProvider() == TranslationProviderId.GOOGLE
                && !TranslatorConfig.GOOGLE_TRANSLATE_EXP.get();
    }

    public static boolean shouldShowDeepLTranslateKeyRow() {
        return TranslatorConfig.getDefaultProvider() == TranslationProviderId.DEEPL;
    }

    public static boolean shouldShowTemperatureRow() {
        int preset = LlmConfig.getActivePreset();
        if (preset == LlmPresetRegistry.GOOGLE_AGENT_PLATFORM) {
            return false;
        }
        String modelName = resolveEffectiveModelSafe(preset);
        return LlmModelUtil.supportsTemperature(modelName);
    }

    /**
     * Restores the previous translation provider (or {@link TranslationProviderId#GOOGLE}) when the
     * user leaves Translator Settings with {@link TranslationProviderId#LLM} selected but no API
     * key configured for the active LLM preset.
     */
    public static int maybeRestoreTranslationProvider(int initialProvider) {
        int current = TranslatorConfig.getDefaultProvider();
        if (current != TranslationProviderId.LLM) {
            return current;
        }
        String rawKeys = LlmConfig.getRawApiKeys(LlmConfig.getActivePreset());
        if (rawKeys != null && !rawKeys.trim().isEmpty()) {
            return current;
        }
        int restored = initialProvider == TranslationProviderId.LLM
                ? TranslationProviderId.GOOGLE
                : initialProvider;
        if (!TranslationProviderId.isSupportedProvider(restored)) {
            restored = TranslationProviderId.GOOGLE;
        }
        TranslatorConfig.setDefaultProvider(restored);
        return restored;
    }

    public static int findPresetIndex(int presetId) {
        for (int i = 0; i < LLM_PRESET_IDS.length; i++) {
            if (LLM_PRESET_IDS[i] == presetId) {
                return i;
            }
        }
        return 0;
    }

    private static String resolveEffectiveModelSafe(int preset) {
        try {
            return LlmConfig.getEffectiveModelName(preset);
        } catch (Throwable ignore) {
            return LlmConfig.getEffectiveModelName(preset, "");
        }
    }

    @Override
    protected CharSequence getTitle() {
        return getString(R.string.TranslatorSettings);
    }

    @Override
    protected String getSettingsPrefix() {
        return SCREEN_KEY;
    }

    @Nullable
    @Override
    protected String resolveHiddenRowFallback(String rowKey) {
        SettingsSearchIndex.RowDescriptor desc = SEARCH_DESCRIPTOR.findRowByKey(rowKey);
        return desc != null ? desc.fallbackRowKey : null;
    }

    /**
     * Defense-in-depth policy governing whether a row on {@link TranslatorSettingsActivity} may be
     * mutated via generic single-row deep-link {@code ?r=...&v=...} import.
     *
     * <p>Blocks {@link LlmConfig#LLM_API_URL} (which requires the dedicated clear-key security
     * confirmation flow in {@link TranslatorConfigDialogs}), {@link #ROW_LLM_MODEL_NAME} and all
     * per-preset model keys (since the single virtual row depends on the currently active preset),
     * and all per-preset LLM API keys.
     */
    public static boolean isDirectLinkImportAllowed(
            @Nullable String rowKey,
            @Nullable ConfigKey<?> configKey
    ) {
        if (configKey == null) {
            return false;
        }
        if (configKey == LlmConfig.LLM_API_URL
                || LlmConfig.KEY_LLM_API_URL.equals(rowKey)
                || ROW_LLM_MODEL_NAME.equals(rowKey)) {
            return false;
        }
        for (int presetId : LLM_PRESET_IDS) {
            if (configKey == LlmConfig.getModelKey(presetId)
                    || configKey == LlmConfig.getApiKeyKey(presetId)) {
                return false;
            }
        }
        return true;
    }

    @Override
    protected boolean canImportConfig(String rowKey, ConfigKey<?> configKey, Object parsedValue) {
        if (!isDirectLinkImportAllowed(rowKey, configKey)) {
            return false;
        }
        if (configKey == TranslatorConfig.TELEGRAM_UI_AUTO_TRANSLATE
                && Boolean.TRUE.equals(parsedValue)
                && TranslatorConfig.getDefaultProvider() == TranslationProviderId.TELEGRAM
                && !UserConfig.getInstance(currentAccount).isPremium()) {
            return false;
        }
        return super.canImportConfig(rowKey, configKey, parsedValue);
    }

    @Override
    protected void onPrepareViews(Context context) {
        temperatureSeekBarView = new LlmTemperatureSeekBarView(context, getResourceProvider());
    }

    @Override
    public void onFragmentDestroy() {
        if (activeModelPickerSession != null) {
            activeModelPickerSession.dismissAndCancel();
            activeModelPickerSession = null;
        }
        maybeRestoreTranslationProvider(initialTranslationProvider);
        super.onFragmentDestroy();
    }

    @Override
    protected void buildItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        // Section 1: Options
        items.add(SettingsItems.header(getString(R.string.TranslatorOptions)));
        addRow(items,
                SettingsItems.toggle(ID_SHOW_TRANSLATE, getString(R.string.ShowTranslateButton), ChatMenuConfig.SHOW_TRANSLATE.get()),
                ChatMenuConfig.KEY_SHOW_TRANSLATE,
                ChatMenuConfig.SHOW_TRANSLATE);
        addRow(items,
                SettingsItems.toggle(ID_TELEGRAM_UI_AUTO_TRANSLATE, getString(R.string.TelegramUIAutoTranslate), TranslatorConfig.TELEGRAM_UI_AUTO_TRANSLATE.get()),
                TranslatorConfig.KEY_TELEGRAM_UI_AUTO_TRANSLATE,
                TranslatorConfig.TELEGRAM_UI_AUTO_TRANSLATE);
        addRow(items,
                SettingsItems.toggle(ID_KEEP_MARKDOWN, getString(R.string.TranslatorKeepMarkdown), TranslatorConfig.TRANSLATOR_KEEP_MARKDOWN.get()),
                TranslatorConfig.KEY_TRANSLATOR_KEEP_MARKDOWN,
                TranslatorConfig.TRANSLATOR_KEEP_MARKDOWN);
        addRow(items,
                SettingsItems.toggleWithSubtitle(
                        ID_ENABLE_LANGUAGE_DETECTION,
                        getString(R.string.EnableLanguageDetection),
                        getString(R.string.EnableLanguageDetectionNotice),
                        TranslatorConfig.ENABLE_LANGUAGE_DETECTION.get()),
                TranslatorConfig.KEY_ENABLE_LANGUAGE_DETECTION,
                TranslatorConfig.ENABLE_LANGUAGE_DETECTION);
        items.add(SettingsItems.shadow(null));

        // Section 2: Translation
        items.add(SettingsItems.header(getString(R.string.Translate)));
        int currentProvider = TranslatorConfig.getDefaultProvider();
        CharSequence providerDisplay = getProviderDisplayValue(currentProvider);
        addRow(items,
                SettingsItems.select(ID_TRANSLATION_PROVIDER, getString(R.string.TranslationProvider), providerDisplay),
                TranslatorConfig.KEY_TRANSLATION_PROVIDER,
                TranslatorConfig.TRANSLATION_PROVIDER);
        addRow(items,
                SettingsItems.select(ID_TRANSLATOR_MODE, getString(R.string.TranslatorMode), getTranslatorModeLabel(TranslatorConfig.TRANSLATOR_MODE.get())),
                TranslatorConfig.KEY_TRANSLATOR_MODE,
                TranslatorConfig.TRANSLATOR_MODE);

        String targetLangCode = TranslatorConfig.TRANSLATE_TO_LANG.get();
        String targetLangDisplay = TranslationLocaleUtils.formatLanguageDisplayName(
                targetLangCode, LocaleController.getInstance().getCurrentLocale());
        addRow(items,
                SettingsItems.textValue(
                        ID_TRANSLATE_TO,
                        getString(R.string.TransToLang),
                        targetLangDisplay != null ? targetLangDisplay : getString(R.string.TranslationTargetApp)),
                ROW_TRANSLATE_TO,
                TranslatorConfig.TRANSLATE_TO_LANG);
        addRow(items,
                SettingsItems.textValue(ID_DO_NOT_TRANSLATE, getString(R.string.DoNotTranslate), getRestrictedLanguages()),
                ROW_DO_NOT_TRANSLATE,
                null);
        String preferredLang = TranslatorConfig.PREFERRED_TRANSLATE_TARGET_LANG.get();
        addRow(items,
                SettingsItems.textValue(
                        ID_PREFERRED_TARGET_LANG,
                        getString(R.string.PreferredTranslateTargetLangName),
                        TextUtils.isEmpty(preferredLang) ? "" : preferredLang),
                TranslatorConfig.KEY_PREFERRED_TRANSLATE_TARGET_LANG,
                TranslatorConfig.PREFERRED_TRANSLATE_TARGET_LANG);

        if (shouldShowGoogleCloudTranslateKeyRow()) {
            addRow(items,
                    SettingsItems.textValue(
                            ID_GOOGLE_CLOUD_KEY,
                            getString(R.string.GoogleCloudTransKey),
                            TranslatorConfigDialogs.formatMaskedKeyValue(
                                    TranslatorConfig.GOOGLE_CLOUD_TRANSLATE_KEY.get(), getString(R.string.None))),
                    TranslatorConfig.KEY_GOOGLE_CLOUD_TRANSLATE_KEY,
                    TranslatorConfig.GOOGLE_CLOUD_TRANSLATE_KEY);
        } else if (shouldShowDeepLTranslateKeyRow()) {
            addRow(items,
                    SettingsItems.textValue(
                            ID_DEEPL_KEY,
                            getString(R.string.DeepLTranslateKey),
                            TranslatorConfigDialogs.formatMaskedKeyValue(
                                    TranslatorConfig.DEEPL_TRANSLATE_KEY.get(), getString(R.string.None))),
                    TranslatorConfig.KEY_DEEPL_TRANSLATE_KEY,
                    TranslatorConfig.DEEPL_TRANSLATE_KEY);
        }
        items.add(SettingsItems.shadow(null));

        // Section 3: AI Translator
        int preset = LlmConfig.getActivePreset();
        items.add(SettingsItems.header(getString(R.string.AITranslatorSettings)));
        addRow(items,
                SettingsItems.select(ID_LLM_PROVIDER_PRESET, getString(R.string.LlmProviderPreset), getPresetDisplayName(preset)),
                LlmConfig.LLM_PROVIDER_PRESET.getKey(),
                LlmConfig.LLM_PROVIDER_PRESET);
        // Pass configKey=null so ROW_LLM_MODEL_NAME remains deep-linkable for navigation/search
        // without exporting or importing a preset-specific model ID into the wrong active preset.
        addRow(items,
                SettingsItems.textValue(ID_LLM_MODEL_NAME, getString(R.string.LlmModelName), resolveEffectiveModelSafe(preset)),
                ROW_LLM_MODEL_NAME,
                null);

        ConfigKey.StringKey activeApiKey = LlmConfig.getApiKeyKey(preset);
        addRow(items,
                SettingsItems.textValue(
                        ID_LLM_API_KEY,
                        getString(R.string.LlmApiKey),
                        TranslatorConfigDialogs.formatMaskedKeyValue(activeApiKey.get(), getString(R.string.None))),
                activeApiKey.getKey(),
                activeApiKey);

        if (preset == LlmPresetRegistry.CUSTOM) {
            String rawUrl = ConfigStores.main().getString(LlmConfig.KEY_LLM_API_URL, null);
            String urlDisplay = (rawUrl == null || rawUrl.trim().isEmpty())
                    ? getString(R.string.LlmApiUrlDefault)
                    : rawUrl;
            // Pass configKey=null so LlmApiUrl remains navigable via deep link while never allowing
            // generic ?v= import to overwrite the endpoint without clearing the paired LlmApiKey.
            addRow(items,
                    SettingsItems.textValue(ID_LLM_API_URL, getString(R.string.LlmApiUrl), urlDisplay),
                    LlmConfig.KEY_LLM_API_URL,
                    null);
        }

        String sysPrompt = LlmConfig.LLM_SYSTEM_PROMPT.get();
        addRow(items,
                SettingsItems.textValue(
                        ID_LLM_SYSTEM_PROMPT,
                        getString(R.string.LlmSystemPrompt),
                        TextUtils.isEmpty(sysPrompt) ? getString(R.string.Default) : sysPrompt),
                LlmConfig.LLM_SYSTEM_PROMPT.getKey(),
                LlmConfig.LLM_SYSTEM_PROMPT);

        String userPrompt = LlmConfig.LLM_USER_PROMPT.get();
        addRow(items,
                SettingsItems.textValue(
                        ID_LLM_USER_PROMPT,
                        getString(R.string.LlmUserPrompt),
                        TextUtils.isEmpty(userPrompt) ? getString(R.string.Default) : userPrompt),
                LlmConfig.LLM_USER_PROMPT.getKey(),
                LlmConfig.LLM_USER_PROMPT);

        boolean useContext = LlmConfig.LLM_USE_CONTEXT.get();
        addRow(items,
                SettingsItems.toggleWithSubtitle(
                        ID_LLM_USE_CONTEXT,
                        getString(R.string.LlmUseContext),
                        getString(R.string.LlmUseContextNotice),
                        useContext),
                LlmConfig.LLM_USE_CONTEXT.getKey(),
                LlmConfig.LLM_USE_CONTEXT);
        if (useContext) {
            addRow(items,
                    SettingsItems.toggleWithSubtitle(
                            ID_LLM_USE_CONTEXT_IN_AUTO,
                            getString(R.string.LlmUseContextInAutoTranslate),
                            getString(R.string.LlmUseContextInAutoTranslateNotice),
                            LlmConfig.LLM_USE_CONTEXT_IN_AUTO_TRANSLATE.get()),
                    LlmConfig.LLM_USE_CONTEXT_IN_AUTO_TRANSLATE.getKey(),
                    LlmConfig.LLM_USE_CONTEXT_IN_AUTO_TRANSLATE);
            int ctxIdx = Math.max(0, Math.min(CONTEXT_SIZE_LABELS.length - 1, LlmConfig.LLM_CONTEXT_SIZE.get()));
            addRow(items,
                    SettingsItems.select(ID_LLM_CONTEXT_SIZE, getString(R.string.LlmContextSize), CONTEXT_SIZE_LABELS[ctxIdx]),
                    LlmConfig.LLM_CONTEXT_SIZE.getKey(),
                    LlmConfig.LLM_CONTEXT_SIZE);
        }

        if (shouldShowTemperatureRow() && temperatureSeekBarView != null) {
            items.add(SettingsItems.header(getString(R.string.LlmTemperature)));
            addRow(items,
                    SettingsItems.custom(ID_LLM_TEMPERATURE, temperatureSeekBarView),
                    ROW_LLM_TEMPERATURE,
                    LlmConfig.LLM_TEMPERATURE);
        }
        items.add(SettingsItems.shadow(null));

        // Section 4: Instant View Article Translation
        items.add(SettingsItems.header(getString(R.string.InstantViewTranslation)));
        boolean separateArticle = TranslatorConfig.isSeparateArticleTranslatorEnabled();
        addRow(items,
                SettingsItems.toggle(ID_ENABLE_SEPARATE_ARTICLE, getString(R.string.EnableSeparateArticleTranslator), separateArticle),
                TranslatorConfig.KEY_ENABLE_SEPARATE_ARTICLE_TRANSLATOR,
                TranslatorConfig.ENABLE_SEPARATE_ARTICLE_TRANSLATOR);
        if (separateArticle) {
            int articleProvider = TranslatorConfig.getArticleTranslationProvider();
            addRow(items,
                    SettingsItems.select(
                            ID_ARTICLE_PROVIDER,
                            getString(R.string.ArticleTranslationProvider),
                            getString(TranslationProviderCatalog.getProviderNameResId(articleProvider))),
                    TranslatorConfig.KEY_ARTICLE_TRANSLATION_PROVIDER,
                    TranslatorConfig.ARTICLE_TRANSLATION_PROVIDER);
        }
        items.add(SettingsItems.shadow(null));

        // Section 5: Experimental
        items.add(SettingsItems.header(getString(R.string.Experimental)));
        addRow(items,
                SettingsItems.toggle(ID_GOOGLE_TRANSLATE_EXP, getString(R.string.GoogleTranslateExp), TranslatorConfig.GOOGLE_TRANSLATE_EXP.get()),
                TranslatorConfig.KEY_GOOGLE_TRANSLATE_EXP,
                TranslatorConfig.GOOGLE_TRANSLATE_EXP);
        addRow(items,
                SettingsItems.toggleWithSubtitle(
                        ID_KEEP_TRANSLATOR_PREFS,
                        getString(R.string.KeepTranslatorPreferences),
                        getString(R.string.KeepTranslatorPreferencesNotice),
                        TranslatorConfig.KEEP_TRANSLATOR_PREFERENCES.get()),
                TranslatorConfig.KEY_KEEP_TRANSLATOR_PREFERENCES,
                TranslatorConfig.KEEP_TRANSLATOR_PREFERENCES);
        addRow(items,
                SettingsItems.toggleWithSubtitle(
                        ID_ALLOW_CROSS_PROVIDER_FALLBACK,
                        getString(R.string.AllowCrossProviderTranslationFallback),
                        getString(R.string.AllowCrossProviderTranslationFallbackNotice),
                        TranslatorConfig.ALLOW_CROSS_PROVIDER_FALLBACK.get()),
                TranslatorConfig.KEY_ALLOW_CROSS_PROVIDER_FALLBACK,
                TranslatorConfig.ALLOW_CROSS_PROVIDER_FALLBACK);
        items.add(SettingsItems.shadow(null));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item == null) {
            return;
        }
        switch (item.id) {
            case ID_SHOW_TRANSLATE:
                ChatMenuConfig.SHOW_TRANSLATE.set(!ChatMenuConfig.SHOW_TRANSLATE.get());
                updateItems(true);
                break;
            case ID_TELEGRAM_UI_AUTO_TRANSLATE: {
                int provider = TranslatorConfig.getDefaultProvider();
                boolean enabled = TranslatorConfig.TELEGRAM_UI_AUTO_TRANSLATE.get();
                boolean isRealPremium = UserConfig.getInstance(currentAccount).isPremium();
                if (provider == TranslationProviderId.TELEGRAM && !enabled && !isRealPremium) {
                    BulletinFactory.of(this)
                            .createSimpleBulletin(R.raw.info, getString(R.string.LoginEmailResetPremiumRequiredTitle))
                            .show();
                    BotWebViewVibrationEffect.APP_ERROR.vibrate();
                    AndroidUtilities.shakeViewSpring(view, -4);
                    return;
                }
                TranslatorConfig.TELEGRAM_UI_AUTO_TRANSLATE.set(!enabled);
                updateItems(true);
                break;
            }
            case ID_KEEP_MARKDOWN:
                TranslatorConfig.TRANSLATOR_KEEP_MARKDOWN.set(!TranslatorConfig.TRANSLATOR_KEEP_MARKDOWN.get());
                updateItems(true);
                break;
            case ID_ENABLE_LANGUAGE_DETECTION:
                TranslatorConfig.ENABLE_LANGUAGE_DETECTION.set(!TranslatorConfig.ENABLE_LANGUAGE_DETECTION.get());
                updateItems(true);
                break;
            case ID_TRANSLATION_PROVIDER:
                TranslationSelectorPopups.showProviderSelect(view, provider -> {
                    TranslatorConfig.setDefaultProvider(provider);
                    if (provider == TranslationProviderId.TELEGRAM) {
                        boolean isRealPremium = UserConfig.getInstance(currentAccount).isPremium();
                        if (initialAutoTranslateEnabled && !isRealPremium) {
                            TranslatorConfig.TELEGRAM_UI_AUTO_TRANSLATE.set(false);
                            BulletinFactory.of(this)
                                    .createSimpleBulletin(R.raw.info, getString(R.string.LoginEmailResetPremiumRequiredTitle))
                                    .show();
                        }
                    } else {
                        TranslatorConfig.TELEGRAM_UI_AUTO_TRANSLATE.set(initialAutoTranslateEnabled);
                    }
                    updateItems(true);
                });
                break;
            case ID_TRANSLATOR_MODE: {
                CharSequence[] options = new CharSequence[]{
                        getString(R.string.TranslatorWithOriginalTextOff),
                        getString(R.string.TranslatorWithOriginalTextManualOnly),
                        getString(R.string.TranslatorWithOriginalTextOn),
                };
                SettingsDialogs.showPopupSelector(view, options, TranslatorConfig.TRANSLATOR_MODE.get(), idx -> {
                    TranslatorConfig.TRANSLATOR_MODE.set(idx);
                    updateItems(true);
                });
                break;
            }
            case ID_TRANSLATE_TO:
                TranslationSelectorPopups.showTargetLangSelect(view, false, locale -> {
                    TranslatorConfig.TRANSLATE_TO_LANG.set(TranslationLocaleUtils.formatLocaleCode(locale));
                    updateItems(true);
                });
                break;
            case ID_DO_NOT_TRANSLATE:
                presentFragment(new RestrictedLanguagesSelectActivity());
                break;
            case ID_PREFERRED_TARGET_LANG:
                SettingsDialogs.showTextInputDialog(
                        getParentActivity(),
                        getString(R.string.PreferredTranslateTargetLangName),
                        TranslatorConfig.PREFERRED_TRANSLATE_TARGET_LANG.get(),
                        getString(R.string.PreferredTranslateTargetLangExample),
                        value -> {
                            TranslatorConfig.PREFERRED_TRANSLATE_TARGET_LANG.set(value != null ? value.trim() : "");
                            updateItems(true);
                        }
                );
                break;
            case ID_GOOGLE_CLOUD_KEY:
                TranslatorConfigDialogs.showConfigDialog(
                        this,
                        TranslatorConfig.GOOGLE_CLOUD_TRANSLATE_KEY,
                        getString(R.string.GoogleCloudTransKey),
                        getString(R.string.GoogleCloudTransKeyNotice),
                        getString(R.string.LlmApiKey),
                        false,
                        false,
                        () -> updateItems(true)
                );
                break;
            case ID_DEEPL_KEY:
                TranslatorConfigDialogs.showConfigDialog(
                        this,
                        TranslatorConfig.DEEPL_TRANSLATE_KEY,
                        getString(R.string.DeepLTranslateKey),
                        getString(R.string.DeepLTranslateKeyNotice),
                        getString(R.string.LlmApiKey),
                        false,
                        false,
                        () -> updateItems(true)
                );
                break;
            case ID_LLM_PROVIDER_PRESET: {
                CharSequence[] names = new CharSequence[LLM_PRESET_IDS.length];
                for (int i = 0; i < LLM_PRESET_IDS.length; i++) {
                    names[i] = getPresetDisplayName(LLM_PRESET_IDS[i]);
                }
                int selectedIndex = findPresetIndex(LlmConfig.getActivePreset());
                SettingsDialogs.showPopupSelector(view, names, selectedIndex, idx -> {
                    if (idx >= 0 && idx < LLM_PRESET_IDS.length) {
                        LlmConfig.setActivePreset(LLM_PRESET_IDS[idx]);
                        updateItems(true);
                    }
                });
                break;
            }
            case ID_LLM_MODEL_NAME:
                if (activeModelPickerSession != null) {
                    activeModelPickerSession.dismissAndCancel();
                }
                activeModelPickerSession = LlmModelPickerDialog.show(this, () -> updateItems(true));
                break;
            case ID_LLM_API_KEY: {
                int preset = LlmConfig.getActivePreset();
                ConfigKey.StringKey apiKey = LlmConfig.getApiKeyKey(preset);
                TranslatorConfigDialogs.showConfigDialog(
                        this,
                        apiKey,
                        getString(R.string.LlmApiKey),
                        getString(R.string.LlmApiKeyNotice),
                        getString(R.string.LlmApiKey),
                        false,
                        false,
                        () -> updateItems(true)
                );
                break;
            }
            case ID_LLM_API_URL:
                TranslatorConfigDialogs.showConfigDialog(
                        this,
                        LlmConfig.LLM_API_URL,
                        getString(R.string.LlmApiUrl),
                        getString(R.string.LlmApiUrlNotice),
                        getString(R.string.LlmApiUrlHint),
                        false,
                        false,
                        () -> updateItems(true)
                );
                break;
            case ID_LLM_SYSTEM_PROMPT:
                TranslatorConfigDialogs.showConfigDialog(
                        this,
                        LlmConfig.LLM_SYSTEM_PROMPT,
                        getString(R.string.LlmSystemPrompt),
                        getString(R.string.LlmSystemPromptNotice) + "\n",
                        getString(R.string.LlmSystemPromptHint),
                        true,
                        false,
                        () -> updateItems(true)
                );
                break;
            case ID_LLM_USER_PROMPT:
                TranslatorConfigDialogs.showConfigDialog(
                        this,
                        LlmConfig.LLM_USER_PROMPT,
                        getString(R.string.LlmUserPrompt),
                        getString(R.string.LlmUserPromptNotice) + "\n",
                        getString(R.string.LlmUserPromptHint),
                        true,
                        true,
                        () -> updateItems(true)
                );
                break;
            case ID_LLM_USE_CONTEXT:
                LlmConfig.LLM_USE_CONTEXT.set(!LlmConfig.LLM_USE_CONTEXT.get());
                updateItems(true);
                break;
            case ID_LLM_USE_CONTEXT_IN_AUTO:
                LlmConfig.LLM_USE_CONTEXT_IN_AUTO_TRANSLATE.set(!LlmConfig.LLM_USE_CONTEXT_IN_AUTO_TRANSLATE.get());
                updateItems(true);
                break;
            case ID_LLM_CONTEXT_SIZE:
                SettingsDialogs.showPopupSelector(view, CONTEXT_SIZE_LABELS, LlmConfig.LLM_CONTEXT_SIZE.get(), idx -> {
                    LlmConfig.LLM_CONTEXT_SIZE.set(idx);
                    updateItems(true);
                });
                break;
            case ID_ENABLE_SEPARATE_ARTICLE:
                TranslatorConfig.setSeparateArticleTranslatorEnabled(!TranslatorConfig.isSeparateArticleTranslatorEnabled());
                updateItems(true);
                break;
            case ID_ARTICLE_PROVIDER:
                TranslationSelectorPopups.showArticleProviderSelect(view, provider -> {
                    TranslatorConfig.setArticleTranslationProvider(provider);
                    updateItems(true);
                });
                break;
            case ID_GOOGLE_TRANSLATE_EXP:
                TranslatorConfig.GOOGLE_TRANSLATE_EXP.set(!TranslatorConfig.GOOGLE_TRANSLATE_EXP.get());
                updateItems(true);
                break;
            case ID_KEEP_TRANSLATOR_PREFS:
                TranslatorConfig.KEEP_TRANSLATOR_PREFERENCES.set(!TranslatorConfig.KEEP_TRANSLATOR_PREFERENCES.get());
                updateItems(true);
                break;
            case ID_ALLOW_CROSS_PROVIDER_FALLBACK:
                TranslatorConfig.setCrossProviderFallbackAllowed(!TranslatorConfig.isCrossProviderFallbackAllowed());
                updateItems(true);
                break;
            default:
                break;
        }
    }

    private CharSequence getProviderDisplayValue(int providerId) {
        String name = getString(TranslationProviderCatalog.getProviderNameResId(providerId));
        if (providerId == TranslationProviderId.TELEGRAM && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return addPremiumStar(name);
        }
        return name;
    }

    @RequiresApi(api = Build.VERSION_CODES.Q)
    private CharSequence addPremiumStar(String text) {
        if (premiumStar == null) {
            premiumStar = new SpannableString("\u2605");
            Drawable drawable = new AnimatedEmojiDrawable.WrapSizeDrawable(
                    PremiumGradient.getInstance().premiumStarMenuDrawable, dp(18), dp(18));
            drawable.setBounds(0, 0, dp(18), dp(18));
            premiumStar.setSpan(new ImageSpan(drawable, DynamicDrawableSpan.ALIGN_CENTER),
                    0, premiumStar.length(), Spanned.SPAN_INCLUSIVE_EXCLUSIVE);
        }
        return new SpannableStringBuilder(text).append(" \u2009").append(premiumStar);
    }

    private static String getTranslatorModeLabel(int mode) {
        switch (mode) {
            case 1:
                return getString(R.string.TranslatorWithOriginalTextManualOnly);
            case 2:
                return getString(R.string.TranslatorWithOriginalTextOn);
            default:
                return getString(R.string.TranslatorWithOriginalTextOff);
        }
    }

    private static String getPresetDisplayName(int preset) {
        switch (preset) {
            case LlmPresetRegistry.OPENAI:
                return "OpenAI";
            case LlmPresetRegistry.GOOGLE_AI_STUDIO:
                return "Google AI Studio";
            case LlmPresetRegistry.GOOGLE_AGENT_PLATFORM:
                return "Google Vertex";
            case LlmPresetRegistry.GROQ:
                return "Groq";
            case LlmPresetRegistry.DEEPSEEK:
                return "DeepSeek";
            case LlmPresetRegistry.XAI:
                return "SpaceXAI";
            case LlmPresetRegistry.CEREBRAS:
                return "Cerebras";
            case LlmPresetRegistry.OLLAMA_CLOUD:
                return "Ollama";
            case LlmPresetRegistry.OPENROUTER:
                return "OpenRouter";
            case LlmPresetRegistry.VERCEL_AI_GATEWAY:
                return "Vercel AI Gateway";
            default:
                return getString(R.string.LlmProviderCustom);
        }
    }

    private String getRestrictedLanguages() {
        HashSet<String> langCodes = RestrictedLanguagesSelectActivity.getRestrictedLanguages();
        if (langCodes.isEmpty()) {
            return "";
        }
        String display = null;
        try {
            if (langCodes.size() < 3) {
                List<String> names = new ArrayList<>();
                for (String lang : langCodes) {
                    String name = TranslateAlert2.languageName(lang, null);
                    if (name != null) {
                        names.add(TranslateAlert2.capitalFirst(name));
                    }
                }
                display = TextUtils.join(", ", names);
            }
        } catch (Exception ignore) {
        }
        if (TextUtils.isEmpty(display)) {
            display = String.format(getPluralString("Languages", langCodes.size()), langCodes.size());
        }
        return display;
    }
}
