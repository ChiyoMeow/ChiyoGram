package io.github.chiyomeow.chiyogram.features.translator.providers;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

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
 * Pure-Java replacement for legacy {@code TranSmartTranslator.kt} backing provider #9
 * ({@link TranslationProviderId#TRANSMART}).
 */
public final class TranSmartProvider implements TranslationEngine {

    public static final String DEFAULT_ENDPOINT = "https://transmart.qq.com/api/imt";
    private static final String USER_AGENT =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 10_0 like Mac OS X) AppleWebKit/602.1.38 "
                    + "(KHTML, like Gecko) Version/10.0 Mobile/14A5297c Safari/602.1";
    private static final String[] OPERATING_SYSTEMS = new String[]{"Mac OS", "Windows"};

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private static final Set<String> SUPPORTED_TARGET_LANGUAGES = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "ar", "fr", "fil", "lo", "ja", "it", "hi", "id", "vi",
            "de", "km", "ms", "th", "tr", "zh", "ru", "ko", "pt", "es"
    )));

    private static final class Holder {
        static final TranSmartProvider INSTANCE =
                new TranSmartProvider(ChiyoHttpClient.defaultClient(), DEFAULT_ENDPOINT);
    }

    private final OkHttpClient httpClient;
    private final String endpoint;

    public TranSmartProvider(OkHttpClient httpClient, String endpoint) {
        this.httpClient = httpClient != null ? httpClient : ChiyoHttpClient.defaultClient();
        this.endpoint = (endpoint != null && !endpoint.trim().isEmpty()) ? endpoint.trim() : DEFAULT_ENDPOINT;
    }

    public static TranSmartProvider getInstance() {
        return Holder.INSTANCE;
    }

    @Override
    public int getProviderId() {
        return TranslationProviderId.TRANSMART;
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
                TranSmartProvider::handleHttpResponse,
                TranSmartProvider::mapNetworkError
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
                TranSmartProvider::handleHttpResponse,
                TranSmartProvider::mapNetworkError,
                callback
        );
    }

    private Request buildHttpRequest(TranslationRequest request) throws TranslationException {
        String to = request.getTargetLanguage() != null ? request.getTargetLanguage().trim() : "";
        if (!supportsTargetLanguage(to)) {
            throw TranslationException.unsupportedLanguage(request.getTargetLanguage());
        }

        JsonArray textList = new JsonArray();
        for (String line : request.getText().split("\n", -1)) {
            textList.add(line);
        }

        JsonObject header = new JsonObject();
        header.addProperty("client_key", buildClientKey());
        header.addProperty("fn", "auto_translation");
        header.addProperty("session", "");
        header.addProperty("user", "");

        String from = request.getSourceLanguage();
        String sourceLang = (from != null && SUPPORTED_TARGET_LANGUAGES.contains(from.trim().toLowerCase(Locale.ROOT)))
                ? from.trim()
                : "en";
        JsonObject source = new JsonObject();
        source.addProperty("lang", sourceLang);
        source.add("text_list", textList);

        JsonObject target = new JsonObject();
        target.addProperty("lang", to);

        JsonObject payload = new JsonObject();
        payload.add("header", header);
        payload.add("source", source);
        payload.add("target", target);
        payload.addProperty("model_category", "normal");
        payload.addProperty("text_domain", "");
        payload.addProperty("type", "plain");

        return new Request.Builder()
                .url(endpoint)
                .header("User-Agent", USER_AGENT)
                .post(RequestBody.create(GSON.toJson(payload), ChiyoHttpClient.MEDIA_TYPE_JSON))
                .build();
    }

    private static String buildClientKey() {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        int major = random.nextInt(17) + 100;
        int minor = random.nextInt(20);
        int patch = random.nextInt(20);
        String os = OPERATING_SYSTEMS[random.nextInt(OPERATING_SYSTEMS.length)];
        return "browser-chrome-" + major + "." + minor + "." + patch + "-" + os + "-"
                + UUID.randomUUID() + "-" + System.currentTimeMillis();
    }

    static TranslationResult handleHttpResponse(int code, boolean successful, String body)
            throws TranslationException {
        if (code == 429) {
            throw TranslationException.rateLimited("TranSmart API rate limited (HTTP 429)", code);
        }
        if (!successful) {
            throw TranslationException.serviceUnavailable("TranSmart API request failed (HTTP " + code + ")", code, false);
        }
        if (body == null || body.trim().isEmpty()) {
            throw TranslationException.parseError("TranSmart API returned an empty response", null);
        }
        try {
            JsonObject root = JsonParser.parseString(body).getAsJsonObject();
            JsonArray translations = root.getAsJsonArray("auto_translation");
            if (translations == null) {
                throw TranslationException.parseError("TranSmart API response missing 'auto_translation'", null);
            }
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < translations.size(); i++) {
                out.append(translations.get(i).getAsString());
                if (i != translations.size() - 1) {
                    out.append('\n');
                }
            }
            return new TranslationResult(out.toString(), null, TranslationProviderId.TRANSMART);
        } catch (TranslationException e) {
            throw e;
        } catch (Exception e) {
            throw TranslationException.parseError("TranSmart API response parsing failed: " + e.getMessage(), e);
        }
    }

    private static TranslationException mapNetworkError(IOException e) {
        return TranslationException.networkError("TranSmart API request failed due to network issue: " + e.getMessage(), e);
    }
}
