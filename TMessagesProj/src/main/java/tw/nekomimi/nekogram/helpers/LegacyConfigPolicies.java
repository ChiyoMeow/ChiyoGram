package tw.nekomimi.nekogram.helpers;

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

/**
 * Registers explicit {@link BackupPolicy} declarations for legacy {@code nkmrcfg} and
 * {@code nekox_config} sensitive/device-local keys until their owning features migrate
 * into {@code io.github.chiyomeow.chiyogram.features.*}.
 *
 * <p>Exit condition: remove entries as LLM, translator, transcription, UnifiedPush,
 * and legacy API configs are migrated to feature-owned config classes in Phases 3–6.
 */
public final class LegacyConfigPolicies {

    public static final String KEY_PUSH_UNIFIED_SIMPLE = "PushServiceTypeUnifiedSimple";
    public static final String KEY_PUSH_UNIFIED_PRIVATE = "PushServiceTypeUnifiedWebPushPrivateKey";
    public static final String KEY_PUSH_UNIFIED_PUBLIC = "PushServiceTypeUnifiedWebPushPublicKey";
    public static final String KEY_PUSH_UNIFIED_AUTH_SECRET = "PushServiceTypeUnifiedWebPushAuthSecret";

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

    static {
        java.util.ArrayList<ConfigKey<?>> keys = new java.util.ArrayList<>();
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
    }

    private LegacyConfigPolicies() {
    }

    /**
     * Idempotently registers all legacy sensitive and device-local key policies with
     * {@link ConfigRegistry}.
     */
    public static void registerAll() {
        for (ConfigKey<?> key : LEGACY_POLICY_KEYS) {
            ConfigRegistry.register(key);
        }
    }

    public static Set<String> getDeviceSpecificPushKeys() {
        return DEVICE_SPECIFIC_PUSH_KEYS;
    }
}
