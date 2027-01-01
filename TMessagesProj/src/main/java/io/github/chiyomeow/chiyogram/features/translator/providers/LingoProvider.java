package io.github.chiyomeow.chiyogram.features.translator.providers;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.function.LongSupplier;

import io.github.chiyomeow.chiyogram.core.network.ChiyoHttpClient;
import io.github.chiyomeow.chiyogram.features.translator.TranslationCallback;
import io.github.chiyomeow.chiyogram.features.translator.TranslationCancellationToken;
import io.github.chiyomeow.chiyogram.features.translator.TranslationEngine;
import io.github.chiyomeow.chiyogram.features.translator.TranslationException;
import io.github.chiyomeow.chiyogram.features.translator.TranslationProviderId;
import io.github.chiyomeow.chiyogram.features.translator.TranslationRequest;
import io.github.chiyomeow.chiyogram.features.translator.TranslationResult;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;

/**
 * Pure-Java replacement for legacy {@code LingoTranslator.kt} (Caiyun Lingocloud) backing
 * provider #4 ({@link TranslationProviderId#LINGO}).
 *
 * <p>Removes legacy {@code FileLog.d} statements that previously logged plaintext chat queries,
 * request payloads, and translated responses.
 */
public final class LingoProvider implements TranslationEngine {

    public static final String DEFAULT_ENDPOINT = "https://api.interpreter.caiyunai.com/v1/translator";
    private static final String PUBLIC_CLIENT_TOKEN = "token 9sdftiq37bnv410eon2l";
    private static final String USER_AGENT =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 10_0 like Mac OS X) AppleWebKit/602.1.38 "
                    + "(KHTML, like Gecko) Version/10.0 Mobile/14A5297c Safari/602.1";
    private static final String INVALID_SURROGATE_MARKER = "\ud835";

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private static final Set<String> SUPPORTED_TARGET_LANGUAGES = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "zh", "en", "es", "fr", "ja", "ru"
    )));

    private static final class Holder {
        static final LingoProvider INSTANCE = new LingoProvider(
                ChiyoHttpClient.defaultClient(),
                DEFAULT_ENDPOINT,
                () -> System.nanoTime() / 1_000_000L
        );
    }

    private final OkHttpClient httpClient;
    private final String endpoint;
    private final LongSupplier requestIdClock;

    public LingoProvider(OkHttpClient httpClient, String endpoint, LongSupplier requestIdClock) {
        this.httpClient = httpClient != null ? httpClient : ChiyoHttpClient.defaultClient();
        this.endpoint = (endpoint != null && !endpoint.trim().isEmpty()) ? endpoint.trim() : DEFAULT_ENDPOINT;
        this.requestIdClock = requestIdClock != null ? requestIdClock : () -> System.nanoTime() / 1_000_000L;
    }

    public static LingoProvider getInstance() {
        return Holder.INSTANCE;
    }

    @Override
    public int getProviderId() {
        return TranslationProviderId.LINGO;
    }

    @Override
    public boolean supportsTargetLanguage(String canonicalTargetLang) {
        return canonicalTargetLang != null
                && SUPPORTED_TARGET_LANGUAGES.contains(canonicalTargetLang.trim().toLowerCase(Locale.ROOT));
    }

    @Override
    public TranslationResult translate(TranslationRequest request) throws TranslationException {
        if (request == null) {
            throw new TranslationException(TranslationException.ErrorCode.UNKNOWN, "Translation request must not be null");
        }
        return ProviderHttpExecutor.executeSync(
                httpClient,
                request.getCancellationToken(),
                () -> buildHttpRequest(request),
                LingoProvider::handleHttpResponse,
                LingoProvider::mapNetworkError
        );
    }

    @Override
    public void translateAsync(TranslationRequest request, TranslationCallback callback) {
        if (request == null) {
            TranslationCallback.guarded(callback, TranslationCancellationToken.NONE).onError(
                    new TranslationException(TranslationException.ErrorCode.UNKNOWN, "Translation request must not be null")
            );
            return;
        }
        ProviderHttpExecutor.executeAsync(
                httpClient,
                request.getCancellationToken(),
                () -> buildHttpRequest(request),
                LingoProvider::handleHttpResponse,
                LingoProvider::mapNetworkError,
                callback
        );
    }

    private Request buildHttpRequest(TranslationRequest request) throws TranslationException {
        String to = request.getTargetLanguage() != null ? request.getTargetLanguage().trim().toLowerCase(Locale.ROOT) : "";
        if (!SUPPORTED_TARGET_LANGUAGES.contains(to)) {
            throw TranslationException.unsupportedLanguage(request.getTargetLanguage());
        }

        JsonArray sourceArray = new JsonArray();
        String[] lines = request.getText().split("\n", -1);
        for (String line : lines) {
            sourceArray.add(line);
        }

        JsonObject payload = new JsonObject();
        payload.add("source", sourceArray);
        payload.addProperty("trans_type", request.getSourceLanguage() + "2" + to);
        payload.addProperty("request_id", String.valueOf(requestIdClock.getAsLong()));
        payload.addProperty("detect", true);

        return new Request.Builder()
                .url(endpoint)
                .header("X-Authorization", PUBLIC_CLIENT_TOKEN)
                .header("User-Agent", USER_AGENT)
                .post(RequestBody.create(GSON.toJson(payload), ChiyoHttpClient.MEDIA_TYPE_JSON))
                .build();
    }

    static TranslationResult handleHttpResponse(int code, boolean successful, String body)
            throws TranslationException {
        if (code == 429) {
            throw TranslationException.rateLimited("Lingo API rate limited (HTTP 429)", code);
        }
        if (!successful) {
            throw TranslationException.serviceUnavailable("Lingo API request failed (HTTP " + code + ")", code, false);
        }
        if (body == null || body.trim().isEmpty()) {
            throw TranslationException.parseError("Lingo API returned an empty response", null);
        }
        try {
            JsonObject root = JsonParser.parseString(body).getAsJsonObject();
            JsonArray target = root.getAsJsonArray("target");
            if (target == null) {
                throw TranslationException.parseError("Lingo API response missing 'target'", null);
            }
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < target.size(); i++) {
                String line = target.get(i).getAsString();
                if (INVALID_SURROGATE_MARKER.equals(line)) {
                    line = "";
                }
                out.append(line);
                if (i != target.size() - 1) {
                    out.append('\n');
                }
            }
            return new TranslationResult(out.toString(), null, TranslationProviderId.LINGO);
        } catch (TranslationException e) {
            throw e;
        } catch (Exception e) {
            throw TranslationException.parseError("Lingo API response parsing failed: " + e.getMessage(), e);
        }
    }

    private static TranslationException mapNetworkError(IOException e) {
        return TranslationException.networkError("Lingo API request failed due to network issue: " + e.getMessage(), e);
    }
}
