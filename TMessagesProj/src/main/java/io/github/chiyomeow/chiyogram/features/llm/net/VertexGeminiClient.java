package io.github.chiyomeow.chiyogram.features.llm.net;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import io.github.chiyomeow.chiyogram.features.llm.LlmLogSanitizer;
import io.github.chiyomeow.chiyogram.features.llm.LlmMessage;
import io.github.chiyomeow.chiyogram.features.llm.LlmModelUtil;
import io.github.chiyomeow.chiyogram.features.llm.LlmPresetRegistry;
import okhttp3.OkHttpClient;
import okhttp3.Request;

/**
 * Pure-Java Google Vertex Gemini HTTP client using Gson serialization and {@link LlmTransport}.
 */
public final class VertexGeminiClient {

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    public static final List<String> MODELS = List.of(
            LlmPresetRegistry.DEFAULT_VERTEX_MODEL,
            "gemini-3.1-flash-lite",
            "gemini-2.5-flash-lite",
            "gemini-3.7-flash",
            "gemini-3.6-flash",
            "gemini-3.5-flash",
            "gemini-2.5-flash"
    );

    private VertexGeminiClient() {
    }

    public static LlmResponse<List<String>> getModels() {
        return new LlmResponse<>(MODELS, null, 0, 0);
    }

    public static LlmResponse<String> testGenerateContent(String baseUrl, String apiKey, String model) {
        return testGenerateContent(baseUrl, apiKey, model, null);
    }

    public static LlmResponse<String> testGenerateContent(
            String baseUrl,
            String apiKey,
            String model,
            Consumer<Runnable> cancelRegistrar
    ) {
        return LlmTransport.test(model, (modelName, messages) ->
                generateContent(
                        baseUrl,
                        apiKey,
                        modelName,
                        messages,
                        LlmTransport.TEST_HTTP_CLIENT,
                        null,
                        cancelRegistrar
                ));
    }

    public static LlmResponse<String> generateContent(
            String baseUrl,
            String apiKey,
            String model,
            List<LlmMessage> messages
    ) {
        return generateContent(baseUrl, apiKey, model, messages, LlmTransport.HTTP_CLIENT, null);
    }

    public static LlmResponse<String> generateContent(
            String baseUrl,
            String apiKey,
            String model,
            List<LlmMessage> messages,
            BooleanSupplier preRequestValidator
    ) {
        return generateContent(baseUrl, apiKey, model, messages, LlmTransport.HTTP_CLIENT, preRequestValidator);
    }

    public static LlmResponse<String> generateContent(
            String baseUrl,
            String apiKey,
            String model,
            List<LlmMessage> messages,
            OkHttpClient client
    ) {
        return generateContent(baseUrl, apiKey, model, messages, client, null);
    }

    public static LlmResponse<String> generateContent(
            String baseUrl,
            String apiKey,
            String model,
            List<LlmMessage> messages,
            OkHttpClient client,
            BooleanSupplier preRequestValidator
    ) {
        return generateContent(baseUrl, apiKey, model, messages, client, preRequestValidator, null);
    }

    public static LlmResponse<String> generateContent(
            String baseUrl,
            String apiKey,
            String model,
            List<LlmMessage> messages,
            OkHttpClient client,
            BooleanSupplier preRequestValidator,
            Consumer<Runnable> cancelRegistrar
    ) {
        LlmTransport.Credentials credentials = LlmTransport.prepareCredentials(baseUrl, apiKey);
        if (credentials.isInvalid()) {
            return LlmTransport.error(credentials.error());
        }
        if (preRequestValidator != null && !preRequestValidator.getAsBoolean()) {
            return LlmTransport.error(LlmTransport.STALE_CREDENTIALS_ERROR);
        }
        try {
            return generateContent(
                    credentials,
                    model,
                    buildRequestJson(credentials.baseUrl(), model, messages),
                    client,
                    cancelRegistrar
            );
        } catch (Exception e) {
            return LlmTransport.error(LlmLogSanitizer.sanitizeErrorForLog(e.toString()));
        }
    }

    private static LlmResponse<String> generateContent(
            LlmTransport.Credentials credentials,
            String model,
            String requestJson,
            OkHttpClient client,
            Consumer<Runnable> cancelRegistrar
    ) {
        String modelPath = normalizeModelPath(model);
        String endpoint = credentials.baseUrl() + "/" + modelPath + ":generateContent";

        LlmResponse<String> response = LlmTransport.execute(() -> new Request.Builder()
                .url(endpoint)
                .header("x-goog-api-key", credentials.apiKey())
                .post(LlmTransport.jsonBody(requestJson))
                .build(), client, cancelRegistrar);
        return LlmTransport.parseResponse(
                response,
                body -> {
                    String content = parseFirstCandidateContent(body);
                    return content != null ? content.trim() : null;
                },
                content -> content == null || content.isEmpty(),
                "Empty content"
        );
    }

    public static String buildRequestJson(String baseUrl, String model, List<LlmMessage> messages) {
        JsonArray systemParts = new JsonArray();
        JsonArray contents = new JsonArray();
        if (messages != null) {
            for (LlmMessage message : messages) {
                if (message == null || message.content().isEmpty()) {
                    continue;
                }
                String text = message.content();
                String role = message.role();
                if ("system".equals(role)) {
                    JsonObject part = new JsonObject();
                    part.addProperty("text", text);
                    systemParts.add(part);
                    continue;
                }
                String contentRole = "assistant".equals(role) ? "model" : "user";
                JsonObject lastContent = !contents.isEmpty()
                        ? contents.get(contents.size() - 1).getAsJsonObject()
                        : null;
                if (lastContent != null && contentRole.equals(lastContent.get("role").getAsString())) {
                    JsonObject part = new JsonObject();
                    part.addProperty("text", text);
                    lastContent.getAsJsonArray("parts").add(part);
                } else {
                    JsonObject contentObj = new JsonObject();
                    contentObj.addProperty("role", contentRole);
                    JsonArray parts = new JsonArray();
                    JsonObject part = new JsonObject();
                    part.addProperty("text", text);
                    parts.add(part);
                    contentObj.add("parts", parts);
                    contents.add(contentObj);
                }
            }
        }

        JsonObject requestJson = new JsonObject();
        requestJson.add("contents", contents);
        if (!systemParts.isEmpty()) {
            JsonObject systemInstruction = new JsonObject();
            systemInstruction.add("parts", systemParts);
            requestJson.add("systemInstruction", systemInstruction);
        }
        LlmModelUtil.applyReasoningParameters(requestJson, baseUrl, model);
        return GSON.toJson(requestJson);
    }

    public static String parseFirstCandidateContent(String body) {
        if (body == null || body.trim().isEmpty()) {
            return null;
        }
        try {
            JsonElement root = JsonParser.parseString(body);
            if (!root.isJsonObject()) {
                return null;
            }
            JsonElement candidatesEl = root.getAsJsonObject().get("candidates");
            if (candidatesEl == null || !candidatesEl.isJsonArray()) {
                return null;
            }
            JsonArray candidates = candidatesEl.getAsJsonArray();
            if (candidates.isEmpty() || !candidates.get(0).isJsonObject()) {
                return null;
            }
            JsonElement contentEl = candidates.get(0).getAsJsonObject().get("content");
            if (contentEl == null || !contentEl.isJsonObject()) {
                return null;
            }
            JsonElement partsEl = contentEl.getAsJsonObject().get("parts");
            if (partsEl == null || !partsEl.isJsonArray()) {
                return null;
            }
            JsonArray parts = partsEl.getAsJsonArray();
            StringBuilder text = new StringBuilder();
            for (int i = 0; i < parts.size(); i++) {
                JsonElement partEl = parts.get(i);
                if (partEl == null || !partEl.isJsonObject()) {
                    continue;
                }
                JsonObject part = partEl.getAsJsonObject();
                JsonElement thoughtEl = part.get("thought");
                if (thoughtEl != null && thoughtEl.isJsonPrimitive()
                        && thoughtEl.getAsJsonPrimitive().isBoolean()
                        && thoughtEl.getAsBoolean()) {
                    continue;
                }
                JsonElement valueEl = part.get("text");
                if (valueEl != null && valueEl.isJsonPrimitive()) {
                    String value = valueEl.getAsString();
                    if (!value.isEmpty()) {
                        text.append(value);
                    }
                }
            }
            return text.toString();
        } catch (Exception ignore) {
            return null;
        }
    }

    public static String normalizeModelPath(String model) {
        String modelName = model != null ? model.trim() : "";
        if (modelName.startsWith("publishers/")) {
            return modelName;
        }
        if (modelName.startsWith("models/")) {
            return "publishers/google/" + modelName;
        }
        if (modelName.startsWith("google/")) {
            return "publishers/google/models/" + modelName.substring("google/".length());
        }
        return "publishers/google/models/" + modelName;
    }
}
