package io.github.chiyomeow.chiyogram.settings.backup;

import java.util.Map;
import java.util.Set;

import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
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
 * Single authoritative registration entry point for all ChiyoGram domain configuration schemas
 * used by backup export and import, replacing the duplicated 30-line registration lists that
 * previously lived in {@code SettingsBackupHelper}.
 */
public final class BackupConfigRegistry {

    private BackupConfigRegistry() {
    }

    /**
     * Idempotently registers every ChiyoGram domain configuration key and dynamic key rule into
     * {@link ConfigRegistry}. Safe to invoke repeatedly across fresh processes and test resets.
     */
    public static void registerAll() {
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
        LegacyConfigPolicies.registerAll();
    }

    /**
     * Returns the authoritative map of restorable static {@code nkmrcfg} key types derived
     * strictly from {@link ConfigRegistry} (without touching legacy {@code NekoConfig} or
     * {@code NaConfig} type maps).
     */
    public static Map<String, Integer> getRestorableMainConfigTypes() {
        registerAll();
        return ConfigRegistry.getRestorableTypesForStore(ConfigStores.STORE_MAIN);
    }

    public static Set<String> getDeviceSpecificPushKeys() {
        return LegacyConfigPolicies.getDeviceSpecificPushKeys();
    }
}
