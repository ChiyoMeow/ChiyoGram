package io.github.chiyomeow.chiyogram.features.llm;

import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/**
 * Pure-Java model classification and reasoning-parameter adapter for OpenAI-compatible and
 * Google Vertex Gemini requests (backed by Gson for offline JVM testability).
 */
public final class LlmModelUtil {

    public static final String THINKING_LEVEL_MINIMAL = "MINIMAL";
    public static final String THINKING_LEVEL_LOW = "LOW";

    private static final List<String> NON_TEXT_GENERATION_MODEL_KEYWORDS = Collections.unmodifiableList(Arrays.asList(
            "-live-",
            "-research",
            "-search",
            "antigravity-",
            "aqa",
            "asr-",
            "audio",
            "bge-",
            "chirp-",
            "computer-use",
            "csm-",
            "deepgram",
            "e5-",
            "embed",
            "embedding",
            "flux",
            "gemini-omni",
            "gte-",
            "hailuo",
            "happyhorse",
            "i2v",
            "image",
            "imagen",
            "imagine",
            "kling-v",
            "kokoro-",
            "krea-",
            "lyria",
            "minilm-",
            "minimax-h3",
            "moderation",
            "nano-banana",
            "orpheus-",
            "parakeet-",
            "perplexity",
            "quiverai",
            "r2v",
            "realtime",
            "recraft",
            "rerank",
            "riverflow",
            "robotics",
            "runway",
            "seedance",
            "seedream",
            "sentence-transformers",
            "sora",
            "speech",
            "stt",
            "t2v",
            "transcri",
            "tts",
            "veo-",
            "video",
            "voice",
            "voyage",
            "wan-",
            "whisper",
            "zonos"
    ));

    private LlmModelUtil() {
    }

    public static String getBaseModelName(String model) {
        if (model == null || model.trim().isEmpty()) {
            return "";
        }
        String trimmed = model.trim();
        int slash = trimmed.lastIndexOf('/');
        String base = slash >= 0 ? trimmed.substring(slash + 1) : trimmed;
        return base.toLowerCase(Locale.ROOT);
    }

    public static boolean isTextGenerationModel(String model) {
        if (model == null || model.trim().isEmpty()) {
            return true;
        }
        String normalized = model.trim().toLowerCase(Locale.ROOT);
        for (String keyword : NON_TEXT_GENERATION_MODEL_KEYWORDS) {
            if (normalized.contains(keyword)) {
                return false;
            }
        }
        return true;
    }

    public static boolean isGeminiLegacy(String model) {
        String base = getBaseModelName(model);
        return base.startsWith("gemini-2") || base.startsWith("gemini-3-") || base.startsWith("gemini-3.1");
    }

    public static boolean isDeepSeekV4(String model) {
        return getBaseModelName(model).startsWith("deepseek-v4");
    }

    private static boolean isNonReasoningModel(String model) {
        String base = getBaseModelName(model);
        return (base.startsWith("gpt-5") && (base.contains("instant") || base.contains("chat")))
                || base.contains("non-reasoning");
    }

    public static String getReasoningEffort(String model) {
        String base = getBaseModelName(model);
        if (base.startsWith("gpt-oss")) {
            return "low";
        }
        if (base.startsWith("gpt-5.")) {
            return "none";
        }
        if (base.startsWith("gpt-5")) {
            return "minimal";
        }
        if (base.startsWith("gemini") && base.contains("pro")) {
            return "low";
        }
        if (base.startsWith("gemini") && base.contains("flash-lite") && !isGeminiLegacy(model)) {
            return "minimal";
        }
        if (base.startsWith("gemini") && (base.endsWith("latest") || !isGeminiLegacy(model))) {
            return "low";
        }
        if (base.contains("gemma4") || base.contains("gemma-4")) {
            return "minimal";
        }
        if (base.startsWith("grok-4")) {
            return "low";
        }
        if (base.startsWith("glm-5.3")) {
            return "low";
        }
        if (base.startsWith("muse-spark")) {
            return "minimal";
        }
        return "none";
    }

    public static JsonObject getGeminiThinkingConfig(String model) {
        String base = getBaseModelName(model);
        JsonObject config = new JsonObject();
        if (base.startsWith("gemini-2")) {
            config.addProperty("thinkingBudget", base.contains("pro") ? 128 : 0);
            return config;
        }
        String level;
        if (base.contains("flash-latest")) {
            level = THINKING_LEVEL_LOW;
        } else if (base.startsWith("gemini-3") && (base.contains("pro") || base.startsWith("gemini-3.7"))) {
            level = THINKING_LEVEL_LOW;
        } else if (base.startsWith("gemini-3") || base.contains("gemma4") || base.contains("gemma-4")) {
            level = THINKING_LEVEL_MINIMAL;
        } else {
            level = THINKING_LEVEL_LOW;
        }
        config.addProperty("thinkingLevel", level);
        return config;
    }

    public static void applyReasoningParameters(JsonObject requestJson, String url, String model) {
        if (isNonReasoningModel(model)) {
            return;
        }
        Integer providerPreset = resolvePresetByUrl(url);
        if (providerPreset != null && providerPreset == LlmPresetRegistry.GOOGLE_AGENT_PLATFORM) {
            JsonObject generationConfig = requestJson.has("generationConfig")
                    && requestJson.get("generationConfig").isJsonObject()
                    ? requestJson.getAsJsonObject("generationConfig")
                    : new JsonObject();
            requestJson.add("generationConfig", generationConfig);
            generationConfig.add("thinkingConfig", getGeminiThinkingConfig(model));
            return;
        }
        if (providerPreset != null && applyReasoningParametersRouter(requestJson, providerPreset, model)) {
            return;
        }
        applyReasoningParametersOriginal(requestJson, model);
    }

    private static Integer resolvePresetByUrl(String url) {
        if (url == null) {
            return null;
        }
        if (url.equals(LlmPresetRegistry.getPresetBaseUrl(LlmPresetRegistry.GOOGLE_AI_STUDIO))) {
            return LlmPresetRegistry.GOOGLE_AI_STUDIO;
        }
        if (url.equals(LlmPresetRegistry.getPresetBaseUrl(LlmPresetRegistry.GOOGLE_AGENT_PLATFORM))) {
            return LlmPresetRegistry.GOOGLE_AGENT_PLATFORM;
        }
        if (url.equals(LlmPresetRegistry.getPresetBaseUrl(LlmPresetRegistry.OPENROUTER))) {
            return LlmPresetRegistry.OPENROUTER;
        }
        if (url.equals(LlmPresetRegistry.getPresetBaseUrl(LlmPresetRegistry.VERCEL_AI_GATEWAY))) {
            return LlmPresetRegistry.VERCEL_AI_GATEWAY;
        }
        return null;
    }

    private static void applyReasoningParametersOriginal(JsonObject requestJson, String model) {
        if (isDeepSeekV4(model)) {
            JsonObject thinking = new JsonObject();
            thinking.addProperty("type", "disabled");
            requestJson.add("thinking", thinking);
        } else {
            requestJson.addProperty("reasoning_effort", getReasoningEffort(model));
        }
    }

    private static boolean applyReasoningParametersRouter(JsonObject requestJson, int providerPreset, String model) {
        String provider = getModelProvider(model);
        if (provider == null) {
            return false;
        }
        if (providerPreset == LlmPresetRegistry.OPENROUTER) {
            JsonObject reasoning = new JsonObject();
            reasoning.addProperty("effort", getReasoningEffort(model));
            requestJson.add("reasoning", reasoning);
            return true;
        }
        if (providerPreset == LlmPresetRegistry.VERCEL_AI_GATEWAY) {
            JsonObject gateway = new JsonObject();
            gateway.addProperty("sort", "ttft");
            putProviderOptions(requestJson, "gateway", gateway);

            if ("deepseek".equals(provider) && isDeepSeekV4(model)) {
                JsonObject thinking = new JsonObject();
                thinking.addProperty("type", "disabled");
                JsonObject deepseek = new JsonObject();
                deepseek.add("thinking", thinking);
                putProviderOptions(requestJson, "deepseek", deepseek);
                return true;
            }
            JsonObject reasoning = new JsonObject();
            reasoning.addProperty("effort", getReasoningEffort(model));
            requestJson.add("reasoning", reasoning);
            return true;
        }
        return false;
    }

    private static String getModelProvider(String model) {
        if (model == null || model.trim().isEmpty()) {
            return null;
        }
        String trimmed = model.trim();
        int slash = trimmed.indexOf('/');
        if (slash <= 0) {
            return null;
        }
        return trimmed.substring(0, slash).toLowerCase(Locale.ROOT);
    }

    private static void putProviderOptions(JsonObject requestJson, String provider, JsonObject options) {
        JsonObject providerOptions = requestJson.has("providerOptions")
                && requestJson.get("providerOptions").isJsonObject()
                ? requestJson.getAsJsonObject("providerOptions")
                : new JsonObject();
        requestJson.add("providerOptions", providerOptions);
        providerOptions.add(provider, options);
    }

    public static boolean supportsTemperature(String model) {
        String base = getBaseModelName(model);
        return !base.startsWith("gpt-5") && (!base.startsWith("gemini") || isGeminiLegacy(model));
    }

    public static List<String> stripModelsPrefix(List<String> models) {
        if (models == null || models.isEmpty()) {
            return Collections.emptyList();
        }
        LinkedHashSet<String> out = new LinkedHashSet<>();
        for (String model : models) {
            if (model == null) {
                continue;
            }
            String id = model.trim();
            if (id.startsWith("models/")) {
                id = id.substring("models/".length());
            }
            if (!id.isEmpty()) {
                out.add(id);
            }
        }
        return new ArrayList<>(out);
    }

    public static boolean isOpenRouterFreeModel(String modelId) {
        if (modelId == null || modelId.trim().isEmpty()) {
            return false;
        }
        return modelId.trim().toLowerCase(Locale.ROOT).endsWith(":free");
    }
}
