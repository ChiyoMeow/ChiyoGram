package io.github.chiyomeow.chiyogram.features.llm.net;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import io.github.chiyomeow.chiyogram.features.llm.LlmConfig;
import io.github.chiyomeow.chiyogram.features.llm.LlmMessage;
import io.github.chiyomeow.chiyogram.features.llm.LlmModelUtil;
import okhttp3.OkHttpClient;
import okhttp3.Request;

/**
 * Pure-Java OpenAI-compatible HTTP client using Gson serialization and {@link LlmTransport}.
 */
public final class OpenAICompatClient {

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private OpenAICompatClient() {
    }

    public static LlmResponse<List<String>> fetchModels(String baseUrl, String apiKey) {
        return fetchModels(baseUrl, apiKey, LlmTransport.HTTP_CLIENT, null);
    }

    public static LlmResponse<List<String>> fetchModels(
            String baseUrl,
            String apiKey,
            Consumer<Runnable> cancelRegistrar
    ) {
        return fetchModels(baseUrl, apiKey, LlmTransport.HTTP_CLIENT, cancelRegistrar);
    }

    public static LlmResponse<List<String>> fetchModels(String baseUrl, String apiKey, OkHttpClient client) {
        return fetchModels(baseUrl, apiKey, client, null);
    }

    public static LlmResponse<List<String>> fetchModels(
            String baseUrl,
            String apiKey,
            OkHttpClient client,
            Consumer<Runnable> cancelRegistrar
    ) {
        LlmTransport.Credentials credentials = LlmTransport.prepareCredentials(baseUrl, apiKey);
        if (credentials.isInvalid()) {
            return LlmTransport.error(credentials.error());
        }
        LlmResponse<String> response = LlmTransport.execute(() -> new Request.Builder()
                .url(credentials.baseUrl() + "/models")
                .header("Authorization", "Bearer " + credentials.apiKey())
                .get()
                .build(), client, cancelRegistrar);
        return LlmTransport.parseResponse(
                response,
                body -> {
                    List<String> models = parseModelIds(body);
                    return isGeminiModelsEndpoint(credentials.baseUrl())
                            ? LlmModelUtil.stripModelsPrefix(models)
                            : models;
                },
                List::isEmpty,
                "No models found"
        );
    }

    public static LlmResponse<String> testChatCompletions(String baseUrl, String apiKey, String model) {
        return testChatCompletions(baseUrl, apiKey, model, null);
    }

    public static LlmResponse<String> testChatCompletions(
            String baseUrl,
            String apiKey,
            String model,
            Consumer<Runnable> cancelRegistrar
    ) {
        return LlmTransport.test(model, (modelName, messages) ->
                chatCompletions(
                        baseUrl,
                        apiKey,
                        modelName,
                        messages,
                        LlmConfig.LLM_TEMPERATURE.get(),
                        LlmTransport.TEST_HTTP_CLIENT,
                        null,
                        cancelRegistrar
                ));
    }

    public static LlmResponse<String> chatCompletions(String baseUrl, String apiKey, String model, List<LlmMessage> messages) {
        return chatCompletions(baseUrl, apiKey, model, messages, LlmConfig.LLM_TEMPERATURE.get(), LlmTransport.HTTP_CLIENT);
    }

    public static LlmResponse<String> chatCompletions(
            String baseUrl,
            String apiKey,
            String model,
            List<LlmMessage> messages,
            Float temperature
    ) {
        return chatCompletions(baseUrl, apiKey, model, messages, temperature, LlmTransport.HTTP_CLIENT, null);
    }

    public static LlmResponse<String> chatCompletions(
            String baseUrl,
            String apiKey,
            String model,
            List<LlmMessage> messages,
            Float temperature,
            BooleanSupplier preRetryValidator
    ) {
        return chatCompletions(baseUrl, apiKey, model, messages, temperature, LlmTransport.HTTP_CLIENT, preRetryValidator);
    }

    public static LlmResponse<String> chatCompletions(
            String baseUrl,
            String apiKey,
            String model,
            List<LlmMessage> messages,
            Float temperature,
            OkHttpClient client
    ) {
        return chatCompletions(baseUrl, apiKey, model, messages, temperature, client, null);
    }

    public static LlmResponse<String> chatCompletions(
            String baseUrl,
            String apiKey,
            String model,
            List<LlmMessage> messages,
            Float temperature,
            OkHttpClient client,
            BooleanSupplier preRetryValidator
    ) {
        return chatCompletions(baseUrl, apiKey, model, messages, temperature, client, preRetryValidator, null);
    }

    public static LlmResponse<String> chatCompletions(
            String baseUrl,
            String apiKey,
            String model,
            List<LlmMessage> messages,
            Float temperature,
            OkHttpClient client,
            BooleanSupplier preRetryValidator,
            Consumer<Runnable> cancelRegistrar
    ) {
        LlmTransport.Credentials credentials = LlmTransport.prepareCredentials(baseUrl, apiKey);
        if (credentials.isInvalid()) {
            return LlmTransport.error(credentials.error());
        }
        return LlmTransport.executeWithOptionalParameters(
                credentials.baseUrl(),
                model,
                preRetryValidator,
                withOptionalParameters -> chatCompletions(
                        credentials,
                        buildRequestJson(credentials.baseUrl(), model, messages, temperature, withOptionalParameters),
                        client,
                        cancelRegistrar
                )
        );
    }

    private static LlmResponse<String> chatCompletions(
            LlmTransport.Credentials credentials,
            String requestJson,
            OkHttpClient client,
            Consumer<Runnable> cancelRegistrar
    ) {
        LlmResponse<String> response = LlmTransport.execute(() -> new Request.Builder()
                .url(credentials.baseUrl() + "/chat/completions")
                .header("Authorization", "Bearer " + credentials.apiKey())
                .post(LlmTransport.jsonBody(requestJson))
                .build(), client, cancelRegistrar);
        return LlmTransport.parseResponse(
                response,
                body -> {
                    String content = parseFirstMessageContent(body);
                    return content != null ? content.trim() : null;
                },
                content -> content == null || content.isEmpty(),
                "Empty content"
        );
    }

    public static String buildRequestJson(
            String baseUrl,
            String model,
            List<LlmMessage> messages,
            Float temperature,
            boolean withOptionalParameters
    ) {
        JsonObject requestJson = new JsonObject();
        requestJson.addProperty("model", model);

        JsonArray messagesArray = new JsonArray();
        if (messages != null) {
            for (LlmMessage msg : messages) {
                if (msg == null) {
                    continue;
                }
                JsonObject obj = new JsonObject();
                obj.addProperty("role", msg.role());
                obj.addProperty("content", msg.content());
                messagesArray.add(obj);
            }
        }
        requestJson.add("messages", messagesArray);

        if (withOptionalParameters) {
            if (temperature != null && LlmModelUtil.supportsTemperature(model)) {
                requestJson.addProperty("temperature", temperature);
            }
            LlmModelUtil.applyReasoningParameters(requestJson, baseUrl, model);
        }
        return GSON.toJson(requestJson);
    }

    public static String parseFirstMessageContent(String body) {
        if (body == null || body.trim().isEmpty()) {
            return null;
        }
        try {
            JsonElement root = JsonParser.parseString(body);
            if (!root.isJsonObject()) {
                return null;
            }
            JsonObject json = root.getAsJsonObject();
            JsonElement choicesEl = json.get("choices");
            if (choicesEl == null || !choicesEl.isJsonArray()) {
                return null;
            }
            JsonArray choices = choicesEl.getAsJsonArray();
            if (choices.isEmpty() || !choices.get(0).isJsonObject()) {
                return null;
            }
            JsonObject first = choices.get(0).getAsJsonObject();
            JsonElement messageEl = first.get("message");
            if (messageEl == null || !messageEl.isJsonObject()) {
                return null;
            }
            JsonElement contentEl = messageEl.getAsJsonObject().get("content");
            if (contentEl == null || contentEl.isJsonNull() || !contentEl.isJsonPrimitive()) {
                return null;
            }
            return contentEl.getAsString();
        } catch (Exception ignore) {
            return null;
        }
    }

    public static List<String> parseModelIds(String body) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        String trimmed = body != null ? body.trim() : "";
        if (trimmed.isEmpty()) {
            return new ArrayList<>();
        }
        JsonElement root = JsonParser.parseString(trimmed);
        if (root.isJsonArray()) {
            extractModelIdsFromArray(root.getAsJsonArray(), out);
        } else if (root.isJsonObject()) {
            JsonObject json = root.getAsJsonObject();
            JsonElement dataEl = json.get("data");
            JsonElement modelsEl = json.get("models");
            if (dataEl != null && dataEl.isJsonArray()) {
                extractModelIdsFromArray(dataEl.getAsJsonArray(), out);
            } else if (modelsEl != null && modelsEl.isJsonArray()) {
                extractModelIdsFromArray(modelsEl.getAsJsonArray(), out);
            } else if (dataEl != null && dataEl.isJsonObject()) {
                JsonElement idEl = dataEl.getAsJsonObject().get("id");
                if (idEl != null && idEl.isJsonPrimitive()) {
                    String id = idEl.getAsString().trim();
                    if (!id.isEmpty()) {
                        out.add(id);
                    }
                }
            }
        }
        return new ArrayList<>(out);
    }

    private static void extractModelIdsFromArray(JsonArray array, LinkedHashSet<String> out) {
        for (int i = 0; i < array.size(); i++) {
            JsonElement item = array.get(i);
            if (item == null || item.isJsonNull()) {
                continue;
            }
            if (item.isJsonObject()) {
                JsonElement idEl = item.getAsJsonObject().get("id");
                if (idEl != null && idEl.isJsonPrimitive()) {
                    String id = idEl.getAsString().trim();
                    if (!id.isEmpty()) {
                        out.add(id);
                    }
                }
            } else if (item.isJsonPrimitive() && item.getAsJsonPrimitive().isString()) {
                String id = item.getAsString().trim();
                if (!id.isEmpty()) {
                    out.add(id);
                }
            }
        }
    }

    private static boolean isGeminiModelsEndpoint(String baseUrl) {
        return baseUrl != null && baseUrl.toLowerCase(Locale.ROOT).contains("generativelanguage.googleapis.com");
    }
}
