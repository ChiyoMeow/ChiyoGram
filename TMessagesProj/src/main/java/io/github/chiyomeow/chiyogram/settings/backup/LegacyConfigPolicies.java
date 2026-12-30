package io.github.chiyomeow.chiyogram.settings.backup;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.core.config.ConfigValueType;
import io.github.chiyomeow.chiyogram.core.config.CustomApiConfig;
import io.github.chiyomeow.chiyogram.core.network.NetworkConfig;
import io.github.chiyomeow.chiyogram.features.appearance.peer.LocalPeerAppearanceConfig;
import io.github.chiyomeow.chiyogram.features.bookmarks.BookmarkConfig;
import io.github.chiyomeow.chiyogram.features.experimental.ExperimentalConfig;
import io.github.chiyomeow.chiyogram.features.folders.DialogConfig;
import io.github.chiyomeow.chiyogram.features.general.GeneralConfig;
import io.github.chiyomeow.chiyogram.features.general.PushServiceCoordinator;
import io.github.chiyomeow.chiyogram.features.history.HistoryConfig;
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
import io.github.chiyomeow.chiyogram.features.privacy.exclusions.SaveDeletedPreferences;
import io.github.chiyomeow.chiyogram.features.privacy.ghostmode.GhostModePreferences;
import io.github.chiyomeow.chiyogram.features.privacy.passcode.PasscodeConfig;
import io.github.chiyomeow.chiyogram.features.stickers.StickerDisplayConfig;
import io.github.chiyomeow.chiyogram.features.translator.TranslatorConfig;

/**
 * Registers explicit {@link BackupPolicy} declarations and typed
 * {@link ConfigRegistry.DynamicKeyRule} definitions for legacy {@code nkmrcfg} and
 * {@code nekox_config} preferences until their owning features migrate into
 * {@code io.github.chiyomeow.chiyogram.features.*}.
 *
 * <p>Exit condition: remove entries as LLM, translator, transcription, UnifiedPush,
 * privacy, bookmarks, messages, and legacy API configs migrate in Phases 3–6.
 */
public final class LegacyConfigPolicies {

    public static final String KEY_PUSH_UNIFIED_SIMPLE = "PushServiceTypeUnifiedSimple";
    public static final String KEY_PUSH_UNIFIED_PRIVATE = "PushServiceTypeUnifiedWebPushPrivateKey";
    public static final String KEY_PUSH_UNIFIED_PUBLIC = "PushServiceTypeUnifiedWebPushPublicKey";
    public static final String KEY_PUSH_UNIFIED_AUTH_SECRET = "PushServiceTypeUnifiedWebPushAuthSecret";

    public static final String PREFIX_GHOST_READ_EXCLUSION = "ghostModeReadExclusion_";
    public static final String PREFIX_GHOST_TYPING_EXCLUSION = "ghostModeTypingExclusion_";
    public static final String PREFIX_SAVE_DELETED_EXCLUSION = "saveDeletedExclusion_";
    public static final String PREFIX_CUSTOM_FORUM_TABS = "customForumTabs_";
    public static final String PREFIX_CHAT_NAME_OVERRIDE = "chatNameOverride_";
    public static final String PREFIX_USER_NAME_OVERRIDE = "userNameOverride_";
    public static final String PREFIX_LOCAL_QUOTE_COLOR = "useLocalQuoteColorData_";
    public static final String PREFIX_LOCAL_EMOJI_STATUS = "useLocalEmojiStatusData_";
    public static final String PREFIX_BOOKMARKS_V1 = "nax_bookmarks_v1_";
    public static final String PREFIX_BOOKMARKS_V2 = "nax_bookmarks_v2_";
    public static final String PREFIX_TRANSLATE_INPUT_LANG = SettingsBackupCodec.TRANSLATE_INPUT_LANG_PREFIX;

    public static final List<String> EXPLICIT_OPT_IN_API_KEYS = Collections.emptyList();

    public static final Set<String> DEVICE_SPECIFIC_PUSH_KEYS = Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(
            KEY_PUSH_UNIFIED_SIMPLE,
            KEY_PUSH_UNIFIED_PRIVATE,
            KEY_PUSH_UNIFIED_PUBLIC,
            KEY_PUSH_UNIFIED_AUTH_SECRET
    )));

    private static final List<ConfigKey<?>> LEGACY_POLICY_KEYS;
    private static final List<ConfigRegistry.DynamicKeyRule> LEGACY_DYNAMIC_RULES;

    static {
        List<ConfigKey<?>> keys = new ArrayList<>();
        for (String key : EXPLICIT_OPT_IN_API_KEYS) {
            keys.add(ConfigKey.stringKey(
                    ConfigStores.STORE_MAIN, key, "", BackupPolicy.EXPLICIT_OPT_IN, ConfigScope.GLOBAL, null));
        }
        for (String key : DEVICE_SPECIFIC_PUSH_KEYS) {
            keys.add(ConfigKey.stringKey(
                    ConfigStores.STORE_MAIN, key, "", BackupPolicy.DEVICE_ONLY, ConfigScope.DEVICE, null));
        }
        // Historical legacy boolean keys kept strictly typed (and distinct from modern keys such as
        // SortByUnread) for backward-compatible settings backup decode/encode during Phase 6C/7.
        keys.add(ConfigKey.booleanKey(ConfigStores.STORE_MAIN, "useCustomEmoji", false, BackupPolicy.NORMAL, ConfigScope.GLOBAL));
        keys.add(ConfigKey.booleanKey(ConfigStores.STORE_MAIN, "sort_by_unread", false, BackupPolicy.NORMAL, ConfigScope.GLOBAL));
        keys.add(ConfigKey.booleanKey(ConfigStores.STORE_MAIN, "sort_by_unmuted", true, BackupPolicy.NORMAL, ConfigScope.GLOBAL));
        keys.add(ConfigKey.booleanKey(ConfigStores.STORE_MAIN, "sort_by_user", true, BackupPolicy.NORMAL, ConfigScope.GLOBAL));
        keys.add(ConfigKey.booleanKey(ConfigStores.STORE_MAIN, "sort_by_contacts", true, BackupPolicy.NORMAL, ConfigScope.GLOBAL));
        LEGACY_POLICY_KEYS = Collections.unmodifiableList(keys);

        LEGACY_DYNAMIC_RULES = Collections.emptyList();
    }

    private LegacyConfigPolicies() {
    }

    /**
     * Idempotently registers all legacy sensitive key policies and typed dynamic key
     * rules with {@link ConfigRegistry}.
     */
    public static void registerAll() {
        CustomApiConfig.registerAll();
        TranslatorConfig.registerAll();
        NetworkConfig.registerAll();
        DialogConfig.registerAll();
        LocalPeerAppearanceConfig.registerAll();
        SaveDeletedConfig.registerAll();
        HistoryConfig.registerAll();
        SpyPrivacyConfig.registerAll();
        PasscodeConfig.registerAll();
        BookmarkConfig.registerAll();
        TranscribeConfig.registerAll();
        MediaConfig.registerAll();
        StickerDisplayConfig.registerAll();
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
        GhostModePreferences.registerDynamicRules();
        SaveDeletedPreferences.registerDynamicRules();
        for (ConfigKey<?> key : LEGACY_POLICY_KEYS) {
            ConfigRegistry.register(key);
        }
        for (ConfigRegistry.DynamicKeyRule rule : LEGACY_DYNAMIC_RULES) {
            ConfigRegistry.registerDynamicRule(rule);
        }
    }

    public static Set<String> getDeviceSpecificPushKeys() {
        return DEVICE_SPECIFIC_PUSH_KEYS;
    }

    static boolean matchesSignedLongSuffix(String key, String prefix) {
        if (key == null || !key.startsWith(prefix)) {
            return false;
        }
        return isValidSignedLong(key.substring(prefix.length()));
    }

    static boolean matchesNonNegativeLongSuffix(String key, String prefix) {
        if (key == null || !key.startsWith(prefix)) {
            return false;
        }
        return isValidNonNegativeLong(key.substring(prefix.length()));
    }

    static boolean matchesBookmarkSuffix(String key, String prefix, boolean requireNonNegativeOwner) {
        if (key == null || !key.startsWith(prefix)) {
            return false;
        }
        String rest = key.substring(prefix.length());
        int separator = rest.indexOf('_');
        if (separator <= 0 || separator >= rest.length() - 1) {
            return false;
        }
        String ownerPart = rest.substring(0, separator);
        String dialogPart = rest.substring(separator + 1);
        boolean ownerValid = requireNonNegativeOwner
                ? isValidNonNegativeLong(ownerPart)
                : isValidSignedLong(ownerPart);
        return ownerValid && isValidSignedLong(dialogPart);
    }

    static boolean isValidSignedLong(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        int start = 0;
        char first = text.charAt(0);
        if (first == '-') {
            if (text.length() == 1) {
                return false;
            }
            start = 1;
        } else if (first == '+') {
            return false;
        }
        for (int i = start; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        try {
            Long.parseLong(text);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    static boolean isValidNonNegativeLong(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        try {
            return Long.parseLong(text) >= 0L;
        } catch (NumberFormatException e) {
            return false;
        }
    }
}
