package io.github.chiyomeow.chiyogram.features.media.transcribe;

import static org.telegram.messenger.LocaleController.getString;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.telegram.messenger.FileLog;
import org.telegram.messenger.R;

import java.io.File;
import java.io.IOException;
import java.util.Base64;
import java.util.Locale;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;

import io.github.chiyomeow.chiyogram.core.network.ChiyoHttpClient;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Privacy-hardened, pure-Java third-party voice transcription client replacing legacy
 * {@code TranscribeHelper}'s networking pipeline.
 *
 * <p>Key guarantees:
 * <ul>
 *     <li>Atomically snapshots provider, endpoint, model, prompt, and key via
 *         {@link TranscribeConfig#captureRequestConfig(String, String)}.</li>
 *     <li>Transmits Gemini API keys exclusively in the {@code x-goog-api-key} header (never in
 *         URL query strings).</li>
 *     <li>Uses explicit Gson {@link JsonObject}/{@link JsonArray} mapping (zero reflection, zero
 *         extra ProGuard rules).</li>
 *     <li>Fails fast with 0 HTTP calls if video audio extraction fails or a custom base URL is
 *         invalid.</li>
 *     <li>Redacts all logs and exceptions: raw HTTP response bodies, API keys, custom URLs, and
 *         audio payloads are never logged or surfaced verbatim in error messages.</li>
 * </ul>
 */
public final class TranscribeClient {

    public static final String DEFAULT_PROMPT = (
            "Your task is to create a detailed, verbatim transcription of the provided audio, formatted like closed captions for the hard of hearing. Follow these instructions strictly:\n\n"
                    + "1.  **Transcribe Speech:** Transcribe all spoken dialogue verbatim. Do NOT include speaker names or labels (like \"Speaker 1:\", \"Person A:\", etc.).\n"
                    + "2.  **Include Sounds:** Include relevant non-speech sounds, actions, and descriptions in square brackets `[]`.\n"
                    + "3.  **Format Sounds:** Place bracketed sound descriptions on their own line when they occur between dialogue segments, or inline within the dialogue when appropriate.\n"
                    + "4.  **Output Only:** Output ONLY the formatted transcription. Do not include any introductory text, explanations, or anything other than the transcription.\n\n"
                    + "**Example Output Format:**\n"
                    + "[footsteps approaching]\n"
                    + "Did you hear that?\n"
                    + "[distant siren wailing]\n"
                    + "Hear what? I didn't hear anything except that siren.\n"
                    + "No, before that. A kind of scraping sound. [chair creaks]\n"
                    + "[sighs] You're probably just imagining things again.\n"
                    + "[knocking on door]\n"
                    + "See! I told you!"
    ).trim();

    private static final String DEFAULT_GEMINI_MODEL_FALLBACK = "gemini-2.5-flash";
    private static final String GEMINI_BASE_HOST = "generativelanguage.googleapis.com";
    private static final String CLOUDFLARE_HOST = "api.cloudflare.com";

    private static final ThreadPoolExecutor EXECUTOR = createExecutor();

    private TranscribeClient() {
    }

    private static ThreadPoolExecutor createExecutor() {
        AtomicInteger counter = new AtomicInteger(1);
        ThreadFactory factory = r -> {
            Thread t = new Thread(r, "chiyogram-transcribe-" + counter.getAndIncrement());
            t.setDaemon(true);
            return t;
        };
        ThreadPoolExecutor executor = new ThreadPoolExecutor(
                2,
                4,
                60L,
                TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(),
                factory
        );
        executor.allowCoreThreadTimeOut(true);
        return executor;
    }

    public static void sendRequest(String path, boolean video, BiConsumer<String, Exception> callback) {
        if (callback == null) {
            return;
        }
        String defaultGeminiModel = resolveDefaultGeminiModel();
        TranscribeRequestConfig config = TranscribeConfig.captureRequestConfig(defaultGeminiModel, DEFAULT_PROMPT);
        String validationError = validateConfigBeforeDispatch(config);
        if (validationError != null) {
            callback.accept(null, new IOException(validationError));
            return;
        }
        if (path == null || path.trim().isEmpty()) {
            callback.accept(null, new IOException("Audio file not found"));
            return;
        }

        final File sourceFile = new File(path);
        EXECUTOR.execute(() -> {
            try {
                String text = executeRequest(
                        sourceFile,
                        video,
                        config,
                        ChiyoHttpClient.transcribeClient(),
                        AudioTrackExtractor::extractWithAndroidMediaApis,
                        null
                );
                callback.accept(text, null);
            } catch (Exception e) {
                logRedactedFailure(config.getEffectiveProvider(), e);
                callback.accept(null, e);
            }
        });
    }

    public static String executeRequest(
            File sourceFile,
            boolean video,
            TranscribeRequestConfig config,
            OkHttpClient client,
            AudioTrackExtractor.ExtractorEngine extractorEngine,
            File tempCacheDir
    ) throws IOException {
        if (config == null) {
            throw new IOException("Transcription configuration is unavailable");
        }
        String validationError = validateConfigBeforeDispatch(config);
        if (validationError != null) {
            throw new IOException(validationError);
        }
        byte[] audioBytes = AudioTrackExtractor.readAudioBytes(sourceFile, video, tempCacheDir, extractorEngine);
        String base64Audio = Base64.getEncoder().encodeToString(audioBytes);

        switch (config.getEffectiveProvider()) {
            case TranscribeConfig.TRANSCRIBE_GEMINI:
                return requestGemini(base64Audio, video, config, client);
            case TranscribeConfig.TRANSCRIBE_OPENAI:
                return requestOpenAiCompatible(base64Audio, config, client);
            case TranscribeConfig.TRANSCRIBE_WORKERSAI:
            default:
                return requestWorkersAi(base64Audio, config, client);
        }
    }

    private static String validateConfigBeforeDispatch(TranscribeRequestConfig config) {
        switch (config.getEffectiveProvider()) {
            case TranscribeConfig.TRANSCRIBE_GEMINI:
                if (config.getGeminiApiKey().isEmpty()) {
                    return safeString(R.string.GeminiApiKeyNotSet, "Gemini API key is not configured");
                }
                return null;
            case TranscribeConfig.TRANSCRIBE_OPENAI:
                if (config.isInvalidCustomBaseUrl()) {
                    return "Invalid OpenAI transcription base URL";
                }
                if (config.getOpenAiApiBase().isEmpty()
                        || config.getOpenAiModel().isEmpty()
                        || config.getOpenAiApiKey().isEmpty()) {
                    return safeString(R.string.OpenAiCredentialsNotSet, "OpenAI transcription credentials are not configured");
                }
                return null;
            case TranscribeConfig.TRANSCRIBE_WORKERSAI:
            default:
                if (config.getCfAccountId().isEmpty() || config.getCfApiToken().isEmpty()) {
                    return safeString(R.string.CloudflareCredentialsNotSet, "Cloudflare credentials are not configured");
                }
                return null;
        }
    }

    private static String requestWorkersAi(
            String base64Audio,
            TranscribeRequestConfig config,
            OkHttpClient client
    ) throws IOException {
        HttpUrl url = new HttpUrl.Builder()
                .scheme("https")
                .host(CLOUDFLARE_HOST)
                .addPathSegment("client")
                .addPathSegment("v4")
                .addPathSegment("accounts")
                .addPathSegment(config.getCfAccountId())
                .addPathSegment("ai")
                .addPathSegment("run")
                .addPathSegment("@cf")
                .addPathSegment("openai")
                .addPathSegment("whisper-large-v3-turbo")
                .build();

        JsonObject payload = new JsonObject();
        payload.addProperty("audio", base64Audio);

        Request request = new Request.Builder()
                .url(url)
                .header("Authorization", "Bearer " + config.getCfApiToken())
                .header("Content-Type", "application/json")
                .post(RequestBody.create(payload.toString(), ChiyoHttpClient.MEDIA_TYPE_JSON))
                .build();

        try (Response response = client.newCall(request).execute()) {
            int code = response.code();
            String body = readBodyString(response);
            if (!response.isSuccessful()) {
                throw new IOException("Workers AI transcription failed (HTTP " + code + ")");
            }
            JsonObject root = parseJsonObject(body, "Workers AI");
            boolean success = root.has("success")
                    && root.get("success").isJsonPrimitive()
                    && root.get("success").getAsBoolean();
            if (success && root.has("result") && root.get("result").isJsonObject()) {
                JsonObject result = root.getAsJsonObject("result");
                String text = getOptionalString(result, "text");
                if (text != null) {
                    return text.trim();
                }
            }
            throw new IOException("Workers AI transcription failed (status=" + code + ")");
        }
    }

    private static String requestGemini(
            String base64Audio,
            boolean video,
            TranscribeRequestConfig config,
            OkHttpClient client
    ) throws IOException {
        String model = config.getGeminiModel().isEmpty()
                ? DEFAULT_GEMINI_MODEL_FALLBACK
                : config.getGeminiModel();
        HttpUrl url = new HttpUrl.Builder()
                .scheme("https")
                .host(GEMINI_BASE_HOST)
                .addPathSegment("v1beta")
                .addPathSegment("models")
                .addPathSegment(model + ":generateContent")
                .build();

        JsonObject textPart = new JsonObject();
        textPart.addProperty("text", config.getGeminiPrompt());

        JsonObject inlineData = new JsonObject();
        inlineData.addProperty("mimeType", video ? "audio/m4a" : "audio/ogg");
        inlineData.addProperty("data", base64Audio);

        JsonObject audioPart = new JsonObject();
        audioPart.add("inlineData", inlineData);

        JsonArray parts = new JsonArray();
        parts.add(textPart);
        parts.add(audioPart);

        JsonObject content = new JsonObject();
        content.add("parts", parts);

        JsonArray contents = new JsonArray();
        contents.add(content);

        JsonObject payload = new JsonObject();
        payload.add("contents", contents);

        Request request = new Request.Builder()
                .url(url)
                .header("x-goog-api-key", config.getGeminiApiKey())
                .header("Content-Type", "application/json")
                .post(RequestBody.create(payload.toString(), ChiyoHttpClient.MEDIA_TYPE_JSON))
                .build();

        try (Response response = client.newCall(request).execute()) {
            int code = response.code();
            String body = readBodyString(response);
            if (!response.isSuccessful()) {
                throw new IOException("Gemini transcription failed (HTTP " + code + ")");
            }
            JsonObject root = parseJsonObject(body, "Gemini");
            JsonArray candidates = getOptionalArray(root, "candidates");
            if (candidates != null && candidates.size() > 0 && candidates.get(0).isJsonObject()) {
                JsonObject first = candidates.get(0).getAsJsonObject();
                JsonObject candidateContent = getOptionalObject(first, "content");
                JsonArray candidateParts = candidateContent != null ? getOptionalArray(candidateContent, "parts") : null;
                if (candidateParts != null) {
                    for (JsonElement element : candidateParts) {
                        if (element != null && element.isJsonObject()) {
                            String text = getOptionalString(element.getAsJsonObject(), "text");
                            if (text != null && !text.trim().isEmpty()) {
                                return text.trim();
                            }
                        }
                    }
                }
                String finishReason = getOptionalString(first, "finishReason");
                if (finishReason != null && !finishReason.isEmpty()) {
                    throw new IOException("Gemini response contained no text (finishReason=" + sanitizeShortToken(finishReason) + ")");
                }
                throw new IOException("Gemini response contained no text");
            }
            JsonObject promptFeedback = getOptionalObject(root, "promptFeedback");
            if (promptFeedback != null) {
                String blockReason = getOptionalString(promptFeedback, "blockReason");
                throw new IOException("Gemini request blocked" + (blockReason != null ? " (" + sanitizeShortToken(blockReason) + ")" : ""));
            }
            throw new IOException("Invalid or empty response from Gemini API");
        }
    }

    private static String requestOpenAiCompatible(
            String base64Audio,
            TranscribeRequestConfig config,
            OkHttpClient client
    ) throws IOException {
        String endpointUrl = config.getOpenAiApiBase() + "/chat/completions";
        HttpUrl parsedUrl = HttpUrl.parse(endpointUrl);
        if (parsedUrl == null) {
            throw new IOException("Invalid OpenAI transcription base URL");
        }

        JsonObject textPart = new JsonObject();
        textPart.addProperty("type", "text");
        textPart.addProperty("text", config.getOpenAiPrompt());

        JsonObject inputAudio = new JsonObject();
        inputAudio.addProperty("data", base64Audio);
        inputAudio.addProperty("format", "wav");

        JsonObject audioPart = new JsonObject();
        audioPart.addProperty("type", "input_audio");
        audioPart.add("input_audio", inputAudio);

        JsonArray contentParts = new JsonArray();
        contentParts.add(textPart);
        contentParts.add(audioPart);

        JsonObject userMessage = new JsonObject();
        userMessage.addProperty("role", "user");
        userMessage.add("content", contentParts);

        JsonArray messages = new JsonArray();
        messages.add(userMessage);

        JsonObject payload = new JsonObject();
        payload.addProperty("model", config.getOpenAiModel());
        if (config.getOpenAiModel().toLowerCase(Locale.ROOT).startsWith("gpt")) {
            JsonArray modalities = new JsonArray();
            modalities.add("text");
            payload.add("modalities", modalities);
        }
        payload.add("messages", messages);

        Request request = new Request.Builder()
                .url(parsedUrl)
                .header("Authorization", "Bearer " + config.getOpenAiApiKey())
                .header("Content-Type", "application/json")
                .post(RequestBody.create(payload.toString(), ChiyoHttpClient.MEDIA_TYPE_JSON))
                .build();

        try (Response response = client.newCall(request).execute()) {
            int code = response.code();
            String body = readBodyString(response);
            if (!response.isSuccessful()) {
                throw new IOException("OpenAI transcription failed (HTTP " + code + ")");
            }
            JsonObject root = parseJsonObject(body, "OpenAI");
            JsonArray choices = getOptionalArray(root, "choices");
            if (choices != null && choices.size() > 0 && choices.get(0).isJsonObject()) {
                JsonObject firstChoice = choices.get(0).getAsJsonObject();
                JsonObject message = getOptionalObject(firstChoice, "message");
                String content = message != null ? getOptionalString(message, "content") : null;
                if (content != null && !content.trim().isEmpty()) {
                    return content.trim();
                }
                String finishReason = getOptionalString(firstChoice, "finishReason");
                if (finishReason != null && !finishReason.isEmpty()) {
                    throw new IOException("OpenAI response contained no text (finishReason=" + sanitizeShortToken(finishReason) + ")");
                }
                throw new IOException("OpenAI response contained no text");
            }
            throw new IOException("Invalid or empty response from OpenAI API");
        }
    }

    private static String readBodyString(Response response) throws IOException {
        ResponseBody body = response.body();
        return body != null ? body.string() : "";
    }

    private static JsonObject parseJsonObject(String raw, String providerLabel) throws IOException {
        if (raw == null || raw.trim().isEmpty()) {
            throw new IOException("Empty response from " + providerLabel + " API");
        }
        try {
            JsonElement element = JsonParser.parseString(raw);
            if (element != null && element.isJsonObject()) {
                return element.getAsJsonObject();
            }
        } catch (RuntimeException ignore) {
        }
        throw new IOException("Malformed JSON response from " + providerLabel + " API");
    }

    private static JsonObject getOptionalObject(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || !obj.get(key).isJsonObject()) {
            return null;
        }
        return obj.getAsJsonObject(key);
    }

    private static JsonArray getOptionalArray(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || !obj.get(key).isJsonArray()) {
            return null;
        }
        return obj.getAsJsonArray(key);
    }

    private static String getOptionalString(JsonObject obj, String key) {
        if (obj == null || !obj.has(key) || !obj.get(key).isJsonPrimitive()) {
            return null;
        }
        try {
            return obj.get(key).getAsString();
        } catch (RuntimeException ignore) {
            return null;
        }
    }

    private static String sanitizeShortToken(String value) {
        if (value == null) {
            return "";
        }
        String trimmed = value.trim();
        if (trimmed.length() > 40) {
            trimmed = trimmed.substring(0, 40);
        }
        return trimmed.replaceAll("[^A-Za-z0-9_.-]", "");
    }

    private static void logRedactedFailure(int provider, Exception e) {
        try {
            FileLog.e("TranscribeClient failed (provider=" + provider + ", type="
                    + (e != null ? e.getClass().getSimpleName() : "unknown") + ")");
        } catch (Throwable ignore) {
        }
    }

    private static String resolveDefaultGeminiModel() {
        try {
            String value = getString(R.string.LlmModelNameDefault);
            if (value != null && !value.trim().isEmpty()) {
                return value.trim();
            }
        } catch (Throwable ignore) {
        }
        return DEFAULT_GEMINI_MODEL_FALLBACK;
    }

    private static String safeString(int resId, String fallback) {
        try {
            String value = getString(resId);
            if (value != null && !value.trim().isEmpty()) {
                return value;
            }
        } catch (Throwable ignore) {
        }
        return fallback;
    }
}
