package io.github.chiyomeow.chiyogram.features.llm;

import org.telegram.messenger.R;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Canonical registry of ChiyoGram LLM provider preset IDs, base URLs, and default model resources.
 *
 * <p>Preset numeric IDs ({@code 0..10}) are persisted in {@code LlmProviderPreset} and must remain stable.
 */
public final class LlmPresetRegistry {

    public static final int CUSTOM = 0;
    public static final int OPENAI = 1;
    public static final int GOOGLE_AI_STUDIO = 2;
    public static final int GROQ = 3;
    public static final int DEEPSEEK = 4;
    public static final int XAI = 5;
    public static final int CEREBRAS = 6;
    public static final int OLLAMA_CLOUD = 7;
    public static final int OPENROUTER = 8;
    public static final int VERCEL_AI_GATEWAY = 9;
    public static final int GOOGLE_AGENT_PLATFORM = 10;

    public static final String DEFAULT_VERTEX_MODEL = "gemini-3.5-flash-lite";

    private static final Map<Integer, String> PRESET_BASE_URLS;
    private static final Map<Integer, Integer> DEFAULT_MODEL_RES_IDS;

    static {
        Map<Integer, String> urls = new LinkedHashMap<>();
        urls.put(OPENAI, "https://api.openai.com/v1");
        urls.put(GOOGLE_AI_STUDIO, "https://generativelanguage.googleapis.com/v1beta/openai");
        urls.put(GROQ, "https://api.groq.com/openai/v1");
        urls.put(DEEPSEEK, "https://api.deepseek.com/v1");
        urls.put(XAI, "https://api.x.ai/v1");
        urls.put(CEREBRAS, "https://api.cerebras.ai/v1");
        urls.put(OLLAMA_CLOUD, "https://ollama.com/v1");
        urls.put(OPENROUTER, "https://openrouter.ai/api/v1");
        urls.put(VERCEL_AI_GATEWAY, "https://ai-gateway.vercel.sh/v1");
        urls.put(GOOGLE_AGENT_PLATFORM, "https://aiplatform.googleapis.com/v1");
        PRESET_BASE_URLS = Collections.unmodifiableMap(urls);

        Map<Integer, Integer> resIds = new LinkedHashMap<>();
        resIds.put(CUSTOM, R.string.LlmModelNameDefault);
        resIds.put(OPENAI, R.string.LlmProviderOpenAIModel);
        resIds.put(GOOGLE_AI_STUDIO, R.string.LlmProviderGeminiModel);
        resIds.put(GROQ, R.string.LlmProviderGroqModel);
        resIds.put(DEEPSEEK, R.string.LlmProviderDeepSeekModel);
        resIds.put(XAI, R.string.LlmProviderXAIModel);
        resIds.put(CEREBRAS, R.string.LlmProviderCerebrasModel);
        resIds.put(OLLAMA_CLOUD, R.string.LlmProviderOllamaCloudModel);
        resIds.put(OPENROUTER, R.string.LlmProviderOpenRouterModel);
        resIds.put(VERCEL_AI_GATEWAY, R.string.LlmProviderVercelAIGatewayModel);
        DEFAULT_MODEL_RES_IDS = Collections.unmodifiableMap(resIds);
    }

    private LlmPresetRegistry() {
    }

    public static boolean isValidPreset(int preset) {
        return preset >= CUSTOM && preset <= GOOGLE_AGENT_PLATFORM;
    }

    public static String getPresetBaseUrl(int preset) {
        return PRESET_BASE_URLS.get(preset);
    }

    public static int getDefaultModelResId(int preset) {
        Integer resId = DEFAULT_MODEL_RES_IDS.get(preset);
        return resId != null ? resId : R.string.LlmModelNameDefault;
    }
}
