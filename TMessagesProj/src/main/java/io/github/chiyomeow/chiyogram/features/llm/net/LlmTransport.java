package io.github.chiyomeow.chiyogram.features.llm.net;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;

import io.github.chiyomeow.chiyogram.core.network.ChiyoHttpClient;
import io.github.chiyomeow.chiyogram.features.llm.LlmLogSanitizer;
import io.github.chiyomeow.chiyogram.features.llm.LlmMessage;
import okhttp3.Call;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Shared HTTP execution, credential validation, and optional-parameter fallback helper
 * for ChiyoGram LLM clients.
 */
public final class LlmTransport {

    public static final String API_KEY_NOT_SET_FALLBACK = "API key not set";
    public static final String STALE_CREDENTIALS_ERROR = "LLM configuration changed before retry";

    static final OkHttpClient HTTP_CLIENT = ChiyoHttpClient.llmClient();
    static final OkHttpClient TEST_HTTP_CLIENT = HTTP_CLIENT.newBuilder()
            .callTimeout(20, TimeUnit.SECONDS)
            .build();

    private static final Set<String> optionalParametersDisabledModels = ConcurrentHashMap.newKeySet();

    /**
     * Strict allowlist of safe, machine-readable LLM API error codes/types that may be surfaced
     * alongside HTTP status codes. Free-form server messages and arbitrary response bodies are
     * never echoed into user-visible {@link LlmResponse#error()} strings.
     */
    private static final Set<String> SAFE_MACHINE_ERROR_CODES = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "invalid_api_key",
            "rate_limit_exceeded",
            "insufficient_quota",
            "model_not_found",
            "context_length_exceeded",
            "invalid_request_error",
            "authentication_error",
            "permission_error",
            "not_found_error",
            "overloaded_error",
            "server_error",
            "api_error",
            "service_unavailable",
            "timeout",
            "content_filter",
            "RESOURCE_EXHAUSTED",
            "PERMISSION_DENIED",
            "UNAUTHENTICATED",
            "INVALID_ARGUMENT",
            "NOT_FOUND",
            "INTERNAL",
            "UNAVAILABLE",
            "DEADLINE_EXCEEDED"
    )));

    private LlmTransport() {
    }

    public record Credentials(String baseUrl, String apiKey, String error) {
        public boolean isInvalid() {
            return error != null;
        }
    }

    @FunctionalInterface
    interface OptionalParametersRequest {
        LlmResponse<String> execute(boolean withOptionalParameters) throws Exception;
    }

    @FunctionalInterface
    interface ResponseParser<T> {
        T parse(String body) throws Exception;
    }

    @FunctionalInterface
    interface TestRequest {
        LlmResponse<String> execute(String model, List<LlmMessage> messages) throws Exception;
    }

    @FunctionalInterface
    interface RequestFactory {
        Request create() throws Exception;
    }

    static Credentials prepareCredentials(String baseUrl, String apiKey) {
        String requestBaseUrl = trimTrailingSlash(baseUrl != null ? baseUrl.trim() : "");
        if (requestBaseUrl.isEmpty()) {
            return new Credentials("", "", "Empty base URL");
        }
        String key = apiKey != null ? apiKey.trim() : "";
        if (key.isEmpty()) {
            return new Credentials(requestBaseUrl, "", resolveApiKeyNotSetMessage());
        }
        if (key.indexOf('\r') >= 0 || key.indexOf('\n') >= 0) {
            return new Credentials(requestBaseUrl, "", "Invalid API key");
        }
        return new Credentials(requestBaseUrl, key, null);
    }

    static LlmResponse<String> execute(RequestFactory requestFactory, OkHttpClient client) {
        return execute(requestFactory, client, null);
    }

    static LlmResponse<String> execute(
            RequestFactory requestFactory,
            OkHttpClient client,
            Consumer<Runnable> cancelRegistrar
    ) {
        long start = System.currentTimeMillis();
        try {
            Call call = client.newCall(requestFactory.create());
            if (cancelRegistrar != null) {
                cancelRegistrar.accept(call::cancel);
            }
            try (Response response = call.execute()) {
                ResponseBody responseBody = response.body();
                String body = responseBody != null ? responseBody.string() : "";
                long duration = System.currentTimeMillis() - start;
                int code = response.code();
                if (!response.isSuccessful()) {
                    return new LlmResponse<>(null, formatHttpError(code, body), duration, code);
                }
                return new LlmResponse<>(body, null, duration, code);
            }
        } catch (Exception e) {
            return new LlmResponse<>(
                    null,
                    LlmLogSanitizer.sanitizeErrorForLog(e.toString()),
                    System.currentTimeMillis() - start,
                    0
            );
        }
    }

    static RequestBody jsonBody(String json) {
        return RequestBody.create(json, ChiyoHttpClient.MEDIA_TYPE_JSON);
    }

    static LlmResponse<String> executeWithOptionalParameters(
            String baseUrl,
            String model,
            OptionalParametersRequest request
    ) {
        return executeWithOptionalParameters(baseUrl, model, null, request);
    }

    static LlmResponse<String> executeWithOptionalParameters(
            String baseUrl,
            String model,
            BooleanSupplier preRetryValidator,
            OptionalParametersRequest request
    ) {
        String key = baseUrl + "|" + (model != null ? model.trim() : "");
        boolean withOptionalParameters = !optionalParametersDisabledModels.contains(key);
        try {
            if (preRetryValidator != null && !preRetryValidator.getAsBoolean()) {
                return error(STALE_CREDENTIALS_ERROR);
            }
            LlmResponse<String> response = request.execute(withOptionalParameters);
            if (!response.isSuccess() && response.httpCode() == 400 && withOptionalParameters) {
                optionalParametersDisabledModels.add(key);
                if (preRetryValidator != null && !preRetryValidator.getAsBoolean()) {
                    return error(STALE_CREDENTIALS_ERROR);
                }
                logDebugSafe(LlmLogSanitizer.formatOptionalParamsFallback(model));
                return request.execute(false);
            }
            return response;
        } catch (Exception e) {
            return error(LlmLogSanitizer.sanitizeErrorForLog(e.toString()));
        }
    }

    static void clearOptionalParametersCacheForTesting() {
        optionalParametersDisabledModels.clear();
    }

    static <T> LlmResponse<T> parseResponse(
            LlmResponse<String> response,
            ResponseParser<T> parser,
            Predicate<T> isEmpty,
            String emptyError
    ) {
        if (!response.isSuccess()) {
            return error(response);
        }
        try {
            T data = parser.parse(response.data());
            if (isEmpty.test(data)) {
                return new LlmResponse<>(
                        null,
                        formatEmptyError(emptyError, response.httpCode()),
                        response.durationMs(),
                        response.httpCode()
                );
            }
            return new LlmResponse<>(data, null, response.durationMs(), response.httpCode());
        } catch (Exception e) {
            return new LlmResponse<>(
                    null,
                    formatParseError(e, response.httpCode()),
                    response.durationMs(),
                    response.httpCode()
            );
        }
    }

    static LlmResponse<String> test(String model, TestRequest request) {
        String modelName = model != null ? model.trim() : "";
        if (modelName.isEmpty()) {
            return error("Model is empty");
        }
        try {
            List<LlmMessage> messages = Collections.singletonList(
                    new LlmMessage("user", "This is a test. Reply with a single word: OK")
            );
            return request.execute(modelName, messages);
        } catch (Exception e) {
            return error(LlmLogSanitizer.sanitizeErrorForLog(e.toString()));
        }
    }

    static <T> LlmResponse<T> error(String error) {
        return new LlmResponse<>(null, error, 0, 0);
    }

    static <T> LlmResponse<T> error(LlmResponse<?> response) {
        return new LlmResponse<>(null, response.error(), response.durationMs(), response.httpCode());
    }

    private static String trimTrailingSlash(String value) {
        int end = value.length();
        while (end > 0 && value.charAt(end - 1) == '/') {
            end--;
        }
        return value.substring(0, end);
    }

    private static String formatEmptyError(String emptyError, int httpCode) {
        String label = emptyError != null ? emptyError.trim() : "Empty response";
        while (label.endsWith(":")) {
            label = label.substring(0, label.length() - 1).trim();
        }
        if (label.isEmpty()) {
            label = "Empty response";
        }
        return httpCode > 0
                ? String.format(Locale.ROOT, "%s (HTTP %d)", label, httpCode)
                : label;
    }

    private static String formatParseError(Exception e, int httpCode) {
        String type = e != null ? e.getClass().getSimpleName() : "UnknownError";
        if (httpCode > 0) {
            return String.format(Locale.ROOT, "Parse error (%s, HTTP %d)", type, httpCode);
        }
        return String.format(Locale.ROOT, "Parse error (%s)", type);
    }

    private static String formatHttpError(int code, String body) {
        String safeCode = extractSafeMachineErrorCode(body);
        if (safeCode != null) {
            return String.format(Locale.ROOT, "HTTP %d (%s)", code, safeCode);
        }
        String category = classifyHttpStatus(code);
        if (category != null) {
            return String.format(Locale.ROOT, "HTTP %d (%s)", code, category);
        }
        return String.format(Locale.ROOT, "HTTP %d", code);
    }

    private static String extractSafeMachineErrorCode(String body) {
        if (body == null || body.trim().isEmpty()) {
            return null;
        }
        try {
            JsonElement rootEl = JsonParser.parseString(body);
            if (!rootEl.isJsonObject()) {
                return null;
            }
            JsonObject root = rootEl.getAsJsonObject();
            JsonElement errorEl = root.get("error");
            if (errorEl != null && errorEl.isJsonObject()) {
                JsonObject errorObj = errorEl.getAsJsonObject();
                String candidate = firstAllowedCode(errorObj, "code", "type", "status");
                if (candidate != null) {
                    return candidate;
                }
            }
            return firstAllowedCode(root, "code", "type", "status");
        } catch (Exception ignore) {
            return null;
        }
    }

    private static String firstAllowedCode(JsonObject obj, String... fields) {
        for (String field : fields) {
            JsonElement el = obj.get(field);
            if (el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isString()) {
                String value = el.getAsString().trim();
                if (SAFE_MACHINE_ERROR_CODES.contains(value)) {
                    return value;
                }
            }
        }
        return null;
    }

    private static String classifyHttpStatus(int code) {
        if (code == 400) {
            return "Bad Request";
        }
        if (code == 401) {
            return "Unauthorized";
        }
        if (code == 403) {
            return "Forbidden";
        }
        if (code == 404) {
            return "Not Found";
        }
        if (code == 408) {
            return "Request Timeout";
        }
        if (code == 429) {
            return "Rate Limited";
        }
        if (code >= 500 && code <= 599) {
            return "Server Error";
        }
        return null;
    }

    private static String resolveApiKeyNotSetMessage() {
        try {
            String localized = LocaleController.getString(R.string.ApiKeyNotSet);
            if (localized != null && !localized.isEmpty()) {
                return localized;
            }
        } catch (Throwable ignore) {
            // Pure JVM unit tests do not initialize Android LocaleController.
        }
        return API_KEY_NOT_SET_FALLBACK;
    }

    private static void logDebugSafe(String message) {
        try {
            FileLog.d(message);
        } catch (Throwable ignore) {
            // Pure JVM unit tests do not initialize Android FileLog.
        }
    }
}
