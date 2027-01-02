package io.github.chiyomeow.chiyogram.integrations.telegram;

import androidx.annotation.Nullable;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.BuildVars;
import org.telegram.messenger.SharedConfig;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import io.github.chiyomeow.chiyogram.core.config.ConfigStore;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.core.config.CustomApiConfig;
import io.github.chiyomeow.chiyogram.core.network.NetworkConfig;
import io.github.chiyomeow.chiyogram.features.appearance.AppearanceConfig;
import io.github.chiyomeow.chiyogram.features.appearance.emoji.EmojiConfig;
import io.github.chiyomeow.chiyogram.features.appearance.peer.LocalPeerAppearanceConfig;
import io.github.chiyomeow.chiyogram.features.bookmarks.BookmarkConfig;
import io.github.chiyomeow.chiyogram.features.experimental.ExperimentalConfig;
import io.github.chiyomeow.chiyogram.features.filters.FilterConfig;
import io.github.chiyomeow.chiyogram.features.folders.DialogConfig;
import io.github.chiyomeow.chiyogram.features.general.GeneralConfig;
import io.github.chiyomeow.chiyogram.features.gestures.GestureConfig;
import io.github.chiyomeow.chiyogram.features.history.HistoryConfig;
import io.github.chiyomeow.chiyogram.features.llm.LlmConfig;
import io.github.chiyomeow.chiyogram.features.llm.LlmUrlNormalizer;
import io.github.chiyomeow.chiyogram.features.media.MediaConfig;
import io.github.chiyomeow.chiyogram.features.media.download.DownloadFilterPolicy;
import io.github.chiyomeow.chiyogram.features.media.transcribe.TranscribeConfig;
import io.github.chiyomeow.chiyogram.features.messages.ChatBehaviorConfig;
import io.github.chiyomeow.chiyogram.features.messages.ChatInteractionConfig;
import io.github.chiyomeow.chiyogram.features.messages.LocalNameConfig;
import io.github.chiyomeow.chiyogram.features.messages.MessageBehaviorConfig;
import io.github.chiyomeow.chiyogram.features.messages.PinnedReactionsConfig;
import io.github.chiyomeow.chiyogram.features.messages.menus.ChatMenuConfig;
import io.github.chiyomeow.chiyogram.features.messages.menus.DeleteMenuDefaults;
import io.github.chiyomeow.chiyogram.features.messages.menus.TextStyleConfig;
import io.github.chiyomeow.chiyogram.features.privacy.SpyPrivacyConfig;
import io.github.chiyomeow.chiyogram.features.privacy.exclusions.SaveDeletedConfig;
import io.github.chiyomeow.chiyogram.features.privacy.ghostmode.GhostConfig;
import io.github.chiyomeow.chiyogram.features.privacy.passcode.PasscodeConfig;
import io.github.chiyomeow.chiyogram.features.privacy.simbind.SimBindPrivacyPolicy;
import io.github.chiyomeow.chiyogram.features.proxy.ProxyConfig;
import io.github.chiyomeow.chiyogram.features.stickers.StickerDisplayConfig;
import io.github.chiyomeow.chiyogram.features.translator.TranslatorConfig;
import io.github.chiyomeow.chiyogram.updater.UpdateConfig;

/**
 * Single authoritative startup coordinator for ChiyoGram domain configuration registration and
 * one-time legacy upgrade migrations.
 *
 * <p>Lives in {@code integrations/telegram} so {@code core} never depends on {@code features},
 * and cleanly separates idempotent static registration ({@link #registerDomainConfigs()}) from
 * startup migration execution ({@link #initialize()} / {@link #runStartupMigrations}).
 */
public final class ChiyoConfigBootstrap {

    public static final String STORE_TELEGRAM_MAIN_CONFIG = "mainconfig";
    public static final String KEY_TELEGRAM_PHOTO_HIGH_QUALITY_DEFAULT = "photoHighQualityDefault";
    public static final String KEY_LEGACY_SEND_HIGH_QUALITY_PHOTO = "SendHighQualityPhoto";

    private static final Object INIT_LOCK = new Object();
    private static final AtomicBoolean INITIALIZED = new AtomicBoolean(false);

    private ChiyoConfigBootstrap() {
    }

    /**
     * Idempotently registers all ChiyoGram domain configuration keys and dynamic rules with
     * {@link io.github.chiyomeow.chiyogram.core.config.ConfigRegistry}. Safe to invoke from any
     * startup order, background service, or test setup.
     */
    public static void registerDomainConfigs() {
        UpdateConfig.register();
        CustomApiConfig.registerAll();
        AppearanceConfig.registerAll();
        TranslatorConfig.registerAll();
        LlmConfig.registerAll();
        MediaConfig.registerAll();
        StickerDisplayConfig.registerAll();
        GestureConfig.registerAll();
        LocalPeerAppearanceConfig.registerAll();
        EmojiConfig.registerAll();
        NetworkConfig.registerAll();
        ProxyConfig.registerAll();
        FilterConfig.registerAll();
        DialogConfig.registerAll();
        GhostConfig.registerAll();
        PasscodeConfig.registerAll();
        SaveDeletedConfig.registerAll();
        HistoryConfig.registerAll();
        SpyPrivacyConfig.registerAll();
        SimBindPrivacyPolicy.registerAll();
        BookmarkConfig.registerAll();
        TranscribeConfig.registerAll();
        DownloadFilterPolicy.registerAll();
        LocalNameConfig.registerAll();
        MessageBehaviorConfig.registerAll();
        ChatBehaviorConfig.registerAll();
        ChatInteractionConfig.registerAll();
        PinnedReactionsConfig.registerAll();
        ChatMenuConfig.registerAll();
        DeleteMenuDefaults.registerAll();
        TextStyleConfig.registerAll();
        GeneralConfig.registerAll();
        ExperimentalConfig.registerAll();
    }

    /**
     * Runs one-time process startup configuration registration and legacy upgrade migrations once
     * {@link ApplicationLoader#applicationContext} is available. Subsequent calls are strict no-ops.
     */
    public static void initialize() {
        if (INITIALIZED.get()) {
            return;
        }
        synchronized (INIT_LOCK) {
            if (INITIALIZED.get() || ApplicationLoader.applicationContext == null) {
                return;
            }
            boolean highOrAveragePerformance =
                    SharedConfig.getDevicePerformanceClass() != SharedConfig.PERFORMANCE_CLASS_LOW;
            runStartupMigrations(
                    highOrAveragePerformance,
                    BuildVars.LOGS_ENABLED,
                    ConfigStores.get(STORE_TELEGRAM_MAIN_CONFIG),
                    highQuality -> SharedConfig.photoHighQualityDefault = highQuality
            );
            INITIALIZED.set(true);
        }
    }

    /**
     * Pure-JVM testable startup migration pipeline preserving the exact legacy upgrade behavior of
     * {@code NekoConfig.init()} and {@code NaConfig.init()}:
     * <ol>
     *   <li>Idempotent domain config registration.</li>
     *   <li>Domain legacy migrations (appearance, translator, general, media, experimental, ghost).</li>
     *   <li>Cross-store {@code nkmrcfg.SendHighQualityPhoto -> mainconfig.photoHighQualityDefault}
     *       migration (existing target value always takes precedence).</li>
     *   <li>Valid normalized custom LLM API URL write-back (invalid persisted URLs remain
     *       untouched so fail-closed blocking keeps protecting user credentials).</li>
     *   <li>Logs-disabled RPC error display guard ({@link ExperimentalConfig#enforceLogsEnabledGuard}).</li>
     * </ol>
     */
    public static void runStartupMigrations(
            boolean highOrAveragePerformanceDevice,
            boolean logsEnabled,
            @Nullable ConfigStore telegramMainConfigStore,
            @Nullable Consumer<Boolean> sharedConfigPhotoHighQualityApplier
    ) {
        registerDomainConfigs();

        AppearanceConfig.migrateLegacy(highOrAveragePerformanceDevice);
        TranslatorConfig.migrateLegacy();
        GeneralConfig.migrateLegacy();
        MediaConfig.migrateLegacy();
        ExperimentalConfig.migrateLegacy();
        GhostConfig.migrateLegacy();

        ConfigStore mainChiyo = ConfigStores.main();
        if (telegramMainConfigStore != null
                && !telegramMainConfigStore.contains(KEY_TELEGRAM_PHOTO_HIGH_QUALITY_DEFAULT)
                && mainChiyo.contains(KEY_LEGACY_SEND_HIGH_QUALITY_PHOTO)) {
            boolean highQuality = mainChiyo.getBoolean(KEY_LEGACY_SEND_HIGH_QUALITY_PHOTO, true);
            telegramMainConfigStore.edit(editor ->
                    editor.putBoolean(KEY_TELEGRAM_PHOTO_HIGH_QUALITY_DEFAULT, highQuality));
            if (sharedConfigPhotoHighQualityApplier != null) {
                sharedConfigPhotoHighQualityApplier.accept(highQuality);
            }
        }

        String currentLlmApiUrl = LlmConfig.LLM_API_URL.get();
        String normalizedLlmApiUrl = LlmUrlNormalizer.normalizeBaseUrl(currentLlmApiUrl);
        if (!normalizedLlmApiUrl.equals(currentLlmApiUrl)
                && LlmUrlNormalizer.isValidBaseUrl(normalizedLlmApiUrl)) {
            LlmConfig.LLM_API_URL.set(normalizedLlmApiUrl);
        }

        if (!logsEnabled) {
            ExperimentalConfig.enforceLogsEnabledGuard(false);
        }
    }

    public static boolean isInitialized() {
        return INITIALIZED.get();
    }

    public static void resetForTesting() {
        synchronized (INIT_LOCK) {
            INITIALIZED.set(false);
        }
    }
}
