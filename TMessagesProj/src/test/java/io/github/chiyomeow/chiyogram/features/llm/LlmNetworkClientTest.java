package io.github.chiyomeow.chiyogram.features.llm;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import io.github.chiyomeow.chiyogram.features.llm.net.LlmResponse;
import io.github.chiyomeow.chiyogram.features.llm.net.OpenAICompatClient;
import io.github.chiyomeow.chiyogram.features.llm.net.VertexGeminiClient;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;

public class LlmNetworkClientTest {

    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

    private static OkHttpClient mockClient(MockResponder responder) {
        return new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    Request req = chain.request();
                    String reqBody = "";
                    if (req.body() != null) {
                        Buffer buffer = new Buffer();
                        req.body().writeTo(buffer);
                        reqBody = buffer.readString(StandardCharsets.UTF_8);
                    }
                    MockReply reply = responder.respond(req, reqBody);
                    return new Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(reply.code)
                            .message(reply.code == 200 ? "OK" : "ERR")
                            .body(ResponseBody.create(reply.body, JSON))
                            .build();
                })
                .build();
    }

    @FunctionalInterface
    private interface MockResponder {
        MockReply respond(Request request, String body);
    }

    private record MockReply(int code, String body) {
    }

    @Test
    public void openAiBuildRequestAppliesReasoningAndTemperatureRulesCorrectly() {
        List<LlmMessage> msgs = Arrays.asList(
                new LlmMessage("system", "Translate."),
                new LlmMessage("user", "Hello")
        );

        // OpenAI GPT-5: no temperature, reasoning_effort=minimal.
        JsonObject gpt5 = JsonParser.parseString(OpenAICompatClient.buildRequestJson(
                "https://api.openai.com/v1", "gpt-5-mini", msgs, 0.7f, true
        )).getAsJsonObject();
        assertFalse(gpt5.has("temperature"));
        assertEquals("minimal", gpt5.get("reasoning_effort").getAsString());

        // DeepSeek V4: temperature supported, thinking.type=disabled.
        JsonObject ds = JsonParser.parseString(OpenAICompatClient.buildRequestJson(
                "https://api.deepseek.com/v1", "deepseek-v4-chat", msgs, 0.5f, true
        )).getAsJsonObject();
        assertEquals(0.5f, ds.get("temperature").getAsFloat(), 0.0001f);
        assertEquals("disabled", ds.getAsJsonObject("thinking").get("type").getAsString());

        // OpenRouter: reasoning.effort object.
        JsonObject or = JsonParser.parseString(OpenAICompatClient.buildRequestJson(
                LlmPresetRegistry.getPresetBaseUrl(LlmPresetRegistry.OPENROUTER),
                "openai/gpt-5.1", msgs, 0.7f, true
        )).getAsJsonObject();
        assertEquals("none", or.getAsJsonObject("reasoning").get("effort").getAsString());

        // Vercel AI Gateway with deepseek-v4: providerOptions.gateway.sort=ttft + deepseek thinking disabled.
        JsonObject vercel = JsonParser.parseString(OpenAICompatClient.buildRequestJson(
                LlmPresetRegistry.getPresetBaseUrl(LlmPresetRegistry.VERCEL_AI_GATEWAY),
                "deepseek/deepseek-v4", msgs, 0.7f, true
        )).getAsJsonObject();
        JsonObject providerOptions = vercel.getAsJsonObject("providerOptions");
        assertEquals("ttft", providerOptions.getAsJsonObject("gateway").get("sort").getAsString());
        assertEquals("disabled", providerOptions.getAsJsonObject("deepseek")
                .getAsJsonObject("thinking").get("type").getAsString());
    }

    @Test
    public void openAiChatCompletionsRetriesWithoutOptionalParamsOnHttp400() {
        List<String> capturedBodies = new ArrayList<>();
        AtomicInteger callCount = new AtomicInteger(0);
        OkHttpClient client = mockClient((req, body) -> {
            assertEquals("Bearer sk-test-key", req.header("Authorization"));
            assertEquals("https://custom-400-test.example/v1/chat/completions", req.url().toString());
            capturedBodies.add(body);
            if (callCount.incrementAndGet() == 1) {
                return new MockReply(400, "{\"error\":\"unsupported reasoning_effort\"}");
            }
            return new MockReply(200, "{\"choices\":[{\"message\":{\"content\":\"  Bonjour  \"}}]}");
        });

        LlmResponse<String> response = OpenAICompatClient.chatCompletions(
                "https://custom-400-test.example/v1/",
                "sk-test-key",
                "custom-model-400-fallback",
                Collections.singletonList(new LlmMessage("user", "Hello")),
                0.7f,
                client
        );

        assertTrue(response.isSuccess());
        assertEquals("Bonjour", response.data());
        assertEquals(2, capturedBodies.size());
        assertTrue(JsonParser.parseString(capturedBodies.get(0)).getAsJsonObject().has("reasoning_effort"));
        assertFalse(JsonParser.parseString(capturedBodies.get(1)).getAsJsonObject().has("reasoning_effort"));
        assertFalse(JsonParser.parseString(capturedBodies.get(1)).getAsJsonObject().has("temperature"));
    }

    @Test
    public void openAiFetchModelsParsesFormatsAndStripsGeminiPrefix() {
        OkHttpClient geminiClient = mockClient((req, body) -> {
            assertEquals("https://generativelanguage.googleapis.com/v1beta/openai/models", req.url().toString());
            return new MockReply(200, "{\"data\":[{\"id\":\"models/gemini-2.5-flash\"},{\"id\":\"models/gemini-2.5-pro\"}]}");
        });

        LlmResponse<List<String>> res = OpenAICompatClient.fetchModels(
                "https://generativelanguage.googleapis.com/v1beta/openai",
                "AIza-mock-key",
                geminiClient
        );
        assertTrue(res.isSuccess());
        assertEquals(Arrays.asList("gemini-2.5-flash", "gemini-2.5-pro"), res.data());

        assertEquals(Arrays.asList("m1", "m2"), OpenAICompatClient.parseModelIds("[\"m1\",\"m2\"]"));
        assertEquals(Collections.singletonList("single-id"),
                OpenAICompatClient.parseModelIds("{\"data\":{\"id\":\"single-id\"}}"));
    }

    @Test
    public void vertexBuildRequestMergesRolesAndAddsThinkingConfig() {
        List<LlmMessage> msgs = Arrays.asList(
                new LlmMessage("system", "Sys A"),
                new LlmMessage("user", "Context"),
                new LlmMessage("user", "Translate this"),
                new LlmMessage("assistant", "Reply")
        );

        JsonObject json = JsonParser.parseString(VertexGeminiClient.buildRequestJson(
                LlmPresetRegistry.getPresetBaseUrl(LlmPresetRegistry.GOOGLE_AGENT_PLATFORM),
                "gemini-2.5-flash",
                msgs
        )).getAsJsonObject();

        assertEquals("Sys A", json.getAsJsonObject("systemInstruction")
                .getAsJsonArray("parts").get(0).getAsJsonObject().get("text").getAsString());

        JsonArray contents = json.getAsJsonArray("contents");
        assertEquals(2, contents.size());
        assertEquals("user", contents.get(0).getAsJsonObject().get("role").getAsString());
        assertEquals(2, contents.get(0).getAsJsonObject().getAsJsonArray("parts").size());
        assertEquals("model", contents.get(1).getAsJsonObject().get("role").getAsString());

        assertEquals(0, json.getAsJsonObject("generationConfig")
                .getAsJsonObject("thinkingConfig").get("thinkingBudget").getAsInt());

        // Gemini 3.5 uses thinkingLevel = MINIMAL
        JsonObject g3 = JsonParser.parseString(VertexGeminiClient.buildRequestJson(
                LlmPresetRegistry.getPresetBaseUrl(LlmPresetRegistry.GOOGLE_AGENT_PLATFORM),
                "gemini-3.5-flash-lite",
                Collections.singletonList(new LlmMessage("user", "Hi"))
        )).getAsJsonObject();
        assertEquals("MINIMAL", g3.getAsJsonObject("generationConfig")
                .getAsJsonObject("thinkingConfig").get("thinkingLevel").getAsString());
    }

    @Test
    public void vertexGenerateContentSkipsThoughtPartsAndNormalizesModelPath() {
        assertEquals("publishers/google/models/gemini-2.5-flash",
                VertexGeminiClient.normalizeModelPath("gemini-2.5-flash"));
        assertEquals("publishers/google/models/gemini-2.5-flash",
                VertexGeminiClient.normalizeModelPath("google/gemini-2.5-flash"));
        assertEquals("publishers/google/models/gemini-2.5-flash",
                VertexGeminiClient.normalizeModelPath("models/gemini-2.5-flash"));
        assertEquals("publishers/custom/models/m1",
                VertexGeminiClient.normalizeModelPath("publishers/custom/models/m1"));

        OkHttpClient client = mockClient((req, body) -> {
            assertEquals("vertex-secret-key", req.header("x-goog-api-key"));
            assertEquals(
                    "https://aiplatform.googleapis.com/v1/publishers/google/models/gemini-3.5-flash-lite:generateContent",
                    req.url().toString()
            );
            return new MockReply(200,
                    "{\"candidates\":[{\"content\":{\"parts\":["
                            + "{\"text\":\"internal reasoning\",\"thought\":true},"
                            + "{\"text\":\"こんにちは\"},"
                            + "{\"text\":\"世界\"}"
                            + "]}}]}");
        });

        LlmResponse<String> response = VertexGeminiClient.generateContent(
                "https://aiplatform.googleapis.com/v1",
                "vertex-secret-key",
                "gemini-3.5-flash-lite",
                Collections.singletonList(new LlmMessage("user", "Hello world")),
                client
        );

        assertTrue(response.isSuccess());
        assertEquals("こんにちは世界", response.data());
    }

    @Test
    public void transportRejectsInvalidCredentialsAndSanitizesHttpErrors() {
        OkHttpClient failingClient = mockClient((req, body) ->
                new MockReply(401, "Invalid header Authorization: Bearer sk-verysecretkey123456"));

        LlmResponse<String> emptyUrl = OpenAICompatClient.chatCompletions(
                "   ", "sk-key", "gpt-5", Collections.emptyList(), 0.7f, failingClient);
        assertFalse(emptyUrl.isSuccess());
        assertEquals("Empty base URL", emptyUrl.error());

        LlmResponse<String> emptyKey = OpenAICompatClient.chatCompletions(
                "https://api.openai.com/v1", "  ", "gpt-5", Collections.emptyList(), 0.7f, failingClient);
        assertFalse(emptyKey.isSuccess());
        assertEquals(0, emptyKey.httpCode());

        LlmResponse<String> newlineKey = OpenAICompatClient.chatCompletions(
                "https://api.openai.com/v1", "sk-bad\r\nX-Injected: 1", "gpt-5", Collections.emptyList(), 0.7f, failingClient);
        assertFalse(newlineKey.isSuccess());
        assertEquals("Invalid API key", newlineKey.error());

        LlmResponse<String> authError = OpenAICompatClient.chatCompletions(
                "https://api.openai.com/v1", "sk-verysecretkey123456", "gpt-5",
                Collections.singletonList(new LlmMessage("user", "Hi")), 0.7f, failingClient);
        assertFalse(authError.isSuccess());
        assertEquals(401, authError.httpCode());
        assertFalse(authError.error().contains("sk-verysecretkey123456"));
        assertTrue(authError.error().contains("[REDACTED]"));
        assertNull(authError.data());
    }
}
