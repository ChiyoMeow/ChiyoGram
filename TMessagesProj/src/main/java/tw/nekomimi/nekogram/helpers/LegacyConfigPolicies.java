package tw.nekomimi.nekogram.helpers;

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

    public static final List<String> EXPLICIT_OPT_IN_API_KEYS = Collections.unmodifiableList(Arrays.asList(
            "LlmApiKey",
            "LlmProviderOpenAIKey",
            "LlmProviderGeminiKey",
            "LlmProviderXAIKey",
            "LlmProviderGroqKey",
            "LlmProviderDeepSeekKey",
            "LlmProviderCerebrasKey",
            "LlmProviderOllamaCloudKey",
            "LlmProviderOpenRouterKey",
            "LlmProviderVercelAIGatewayKey",
            "LlmProviderVertexKey",
            "TranscribeProviderCfAccountID",
            "TranscribeProviderCfApiToken",
            "TranscribeProviderGeminiApiKey",
            "TranscribeProviderOpenAiApiKey",
            "DeepLTranslateKey",
            "GoogleCloudTransKey"
    ));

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
        keys.add(ConfigKey.intKey(
                ConfigStores.STORE_LEGACY_API, "custom_api", 0, BackupPolicy.NEVER, ConfigScope.DEVICE, null));
        keys.add(ConfigKey.intKey(
                ConfigStores.STORE_LEGACY_API, "custom_app_id", 0, BackupPolicy.NEVER, ConfigScope.DEVICE, null));
        keys.add(ConfigKey.stringKey(
                ConfigStores.STORE_LEGACY_API, "custom_app_hash", "", BackupPolicy.NEVER, ConfigScope.DEVICE, null));
        LEGACY_POLICY_KEYS = Collections.unmodifiableList(keys);

        LEGACY_DYNAMIC_RULES = Collections.unmodifiableList(Arrays.asList(
                new ConfigRegistry.DynamicKeyRule(
                        ConfigStores.STORE_MAIN,
                        "ghostReadExclusion",
                        k -> matchesNonNegativeLongSuffix(k, PREFIX_GHOST_READ_EXCLUSION),
                        ConfigValueType.BOOLEAN,
                        BackupPolicy.NORMAL,
                        ConfigScope.USER_DIALOG
                ),
                new ConfigRegistry.DynamicKeyRule(
                        ConfigStores.STORE_MAIN,
                        "ghostTypingExclusion",
                        k -> matchesNonNegativeLongSuffix(k, PREFIX_GHOST_TYPING_EXCLUSION),
                        ConfigValueType.BOOLEAN,
                        BackupPolicy.NORMAL,
                        ConfigScope.USER_DIALOG
                ),
                new ConfigRegistry.DynamicKeyRule(
                        ConfigStores.STORE_MAIN,
                        "saveDeletedExclusion",
                        k -> matchesNonNegativeLongSuffix(k, PREFIX_SAVE_DELETED_EXCLUSION),
                        ConfigValueType.BOOLEAN,
                        BackupPolicy.NORMAL,
                        ConfigScope.USER_DIALOG
                ),
                new ConfigRegistry.DynamicKeyRule(
                        ConfigStores.STORE_MAIN,
                        "customForumTabs",
                        k -> matchesSignedLongSuffix(k, PREFIX_CUSTOM_FORUM_TABS),
                        ConfigValueType.BOOLEAN,
                        BackupPolicy.NORMAL,
                        ConfigScope.USER_DIALOG
                ),
                new ConfigRegistry.DynamicKeyRule(
                        ConfigStores.STORE_MAIN,
                        "chatNameOverride",
                        k -> matchesSignedLongSuffix(k, PREFIX_CHAT_NAME_OVERRIDE),
                        ConfigValueType.STRING,
                        BackupPolicy.NORMAL,
                        ConfigScope.USER_DIALOG
                ),
                new ConfigRegistry.DynamicKeyRule(
                        ConfigStores.STORE_MAIN,
                        "userNameOverride",
                        k -> matchesSignedLongSuffix(k, PREFIX_USER_NAME_OVERRIDE),
                        ConfigValueType.STRING,
                        BackupPolicy.NORMAL,
                        ConfigScope.USER_DIALOG
                ),
                new ConfigRegistry.DynamicKeyRule(
                        ConfigStores.STORE_MAIN,
                        "localQuoteColorData",
                        k -> matchesSignedLongSuffix(k, PREFIX_LOCAL_QUOTE_COLOR),
                        ConfigValueType.STRING,
                        BackupPolicy.NORMAL,
                        ConfigScope.USER_ID
                ),
                new ConfigRegistry.DynamicKeyRule(
                        ConfigStores.STORE_MAIN,
                        "localEmojiStatusData",
                        k -> matchesSignedLongSuffix(k, PREFIX_LOCAL_EMOJI_STATUS),
                        ConfigValueType.STRING,
                        BackupPolicy.NORMAL,
                        ConfigScope.USER_ID
                ),
                new ConfigRegistry.DynamicKeyRule(
                        ConfigStores.STORE_MAIN,
                        "bookmarksV1",
                        k -> matchesBookmarkSuffix(k, PREFIX_BOOKMARKS_V1, true),
                        ConfigValueType.STRING,
                        BackupPolicy.NORMAL,
                        ConfigScope.USER_DIALOG
                ),
                new ConfigRegistry.DynamicKeyRule(
                        ConfigStores.STORE_MAIN,
                        "bookmarksV2",
                        k -> matchesBookmarkSuffix(k, PREFIX_BOOKMARKS_V2, false),
                        ConfigValueType.STRING,
                        BackupPolicy.NORMAL,
                        ConfigScope.USER_DIALOG
                ),
                new ConfigRegistry.DynamicKeyRule(
                        ConfigStores.STORE_MAIN,
                        "perChatTranslateInputLang",
                        k -> matchesSignedLongSuffix(k, PREFIX_TRANSLATE_INPUT_LANG),
                        ConfigValueType.STRING,
                        BackupPolicy.NORMAL,
                        ConfigScope.USER_DIALOG
                )
        ));
    }

    private LegacyConfigPolicies() {
    }

    /**
     * Idempotently registers all legacy sensitive key policies and typed dynamic key
     * rules with {@link ConfigRegistry}.
     */
    public static void registerAll() {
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
