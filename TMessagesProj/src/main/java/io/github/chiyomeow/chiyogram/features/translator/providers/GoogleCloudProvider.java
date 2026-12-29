package io.github.chiyomeow.chiyogram.features.translator.providers;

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
import java.util.function.Supplier;

import io.github.chiyomeow.chiyogram.core.network.ChiyoHttpClient;
import io.github.chiyomeow.chiyogram.features.translator.TranslationCallback;
import io.github.chiyomeow.chiyogram.features.translator.TranslationCancellationToken;
import io.github.chiyomeow.chiyogram.features.translator.TranslationEngine;
import io.github.chiyomeow.chiyogram.features.translator.TranslationException;
import io.github.chiyomeow.chiyogram.features.translator.TranslationLanguageNormalizer;
import io.github.chiyomeow.chiyogram.features.translator.TranslationProviderId;
import io.github.chiyomeow.chiyogram.features.translator.TranslationRequest;
import io.github.chiyomeow.chiyogram.features.translator.TranslationResult;
import io.github.chiyomeow.chiyogram.features.translator.TranslatorConfig;
import okhttp3.FormBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;

/**
 * Pure-Java replacement for legacy {@code GoogleCloudTranslator.kt} (Google Cloud Translation v2).
 */
public final class GoogleCloudProvider implements TranslationEngine {

    public static final String DEFAULT_ENDPOINT = "https://translation.googleapis.com/language/translate/v2";

    static final Set<String> SUPPORTED_TARGET_LANGUAGES = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "sq", "ar", "am", "az", "ga", "et", "eu", "be", "bg", "is", "pl", "bs", "fa",
            "af", "da", "de", "ru", "fr", "tl", "fi", "fy", "km", "ka", "gu", "kk", "ht",
            "ko", "ha", "nl", "ky", "gl", "ca", "cs", "kn", "co", "hr", "ku", "la", "lv",
            "lo", "lt", "lb", "ro", "mg", "mt", "mr", "ml", "ms", "mk", "mi", "mn", "bn",
            "my", "hmn", "xh", "zu", "ne", "no", "pa", "pt", "ps", "ny", "ja", "sv", "sm",
            "sr", "st", "si", "eo", "sk", "sl", "sw", "gd", "ceb", "so", "tg", "te", "ta",
            "th", "tr", "cy", "ur", "uk", "uz", "es", "iw", "el", "haw", "sd", "hu", "sn",
            "hy", "ig", "it", "yi", "hi", "su", "id", "jw", "en", "yo", "vi", "zh-tw", "zh-cn", "zh"
    )));

    private static final class Holder {
        static final GoogleCloudProvider INSTANCE = new GoogleCloudProvider(
                ChiyoHttpClient.defaultClient(),
                DEFAULT_ENDPOINT,
                () -> TranslatorConfig.GOOGLE_CLOUD_TRANSLATE_KEY.get()
        );
    }

    private final OkHttpClient httpClient;
    private final String endpoint;
    private final Supplier<String> apiKeySupplier;

    public GoogleCloudProvider(
            OkHttpClient httpClient,
            String endpoint,
            Supplier<String> apiKeySupplier
    ) {
        this.httpClient = httpClient != null ? httpClient : ChiyoHttpClient.defaultClient();
        this.endpoint = (endpoint != null && !endpoint.trim().isEmpty()) ? endpoint.trim() : DEFAULT_ENDPOINT;
        this.apiKeySupplier = apiKeySupplier != null ? apiKeySupplier : () -> "";
    }

    public static GoogleCloudProvider getInstance() {
        return Holder.INSTANCE;
    }

    @Override
    public int getProviderId() {
        return TranslationProviderId.GOOGLE;
    }

    @Override
    public boolean supportsTargetLanguage(String canonicalTargetLang) {
        return canonicalTargetLang != null
                && !canonicalTargetLang.trim().isEmpty()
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
                GoogleCloudProvider::handleHttpResponse,
                GoogleCloudProvider::mapNetworkError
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
                GoogleCloudProvider::handleHttpResponse,
                GoogleCloudProvider::mapNetworkError,
                callback
        );
    }

    private Request buildHttpRequest(TranslationRequest request) throws TranslationException {
        if (!supportsTargetLanguage(request.getTargetLanguage())) {
            throw TranslationException.unsupportedLanguage(request.getTargetLanguage());
        }
        String rawKey = apiKeySupplier.get();
        String apiKey = rawKey != null ? rawKey.trim() : "";
        if (apiKey.isEmpty()) {
            throw TranslationException.invalidApiKey("Missing Cloud Translate Key", 0);
        }

        FormBody.Builder formBuilder = new FormBody.Builder()
                .add("q", request.getText())
                .add("target", request.getTargetLanguage())
                .add("format", "text")
                .add("key", apiKey);

        String from = request.getSourceLanguage();
        if (from != null && !from.isEmpty() && !TranslationLanguageNormalizer.AUTO.equalsIgnoreCase(from)) {
            formBuilder.add("source", from);
        }

        return new Request.Builder()
                .url(endpoint)
                .post(formBuilder.build())
                .build();
    }

    static TranslationResult handleHttpResponse(int code, boolean successful, String body)
            throws TranslationException {
        if (!successful) {
            if (code == 400 || code == 403) {
                throw TranslationException.invalidApiKey("Google Cloud Translate API rejected request (HTTP " + code + ")", code);
            }
            if (code == 429) {
                throw TranslationException.rateLimited("Google Cloud Translate API rate limited (HTTP 429)", code);
            }
            throw TranslationException.serviceUnavailable("Google Cloud Translate API failed (HTTP " + code + ")", code, false);
        }
        if (body == null || body.trim().isEmpty()) {
            throw TranslationException.parseError("Google Cloud Translate API returned empty response", null);
        }
        try {
            JsonObject root = JsonParser.parseString(body).getAsJsonObject();
            JsonElement dataEl = root.get("data");
            if (dataEl == null || !dataEl.isJsonObject()) {
                throw TranslationException.parseError("Google Cloud Translate response missing 'data'", null);
            }
            JsonArray translations = dataEl.getAsJsonObject().getAsJsonArray("translations");
            if (translations == null || translations.isEmpty() || !translations.get(0).isJsonObject()) {
                throw TranslationException.parseError("Empty translation result", null);
            }
            JsonObject first = translations.get(0).getAsJsonObject();
            JsonElement textEl = first.get("translatedText");
            if (textEl == null || !textEl.isJsonPrimitive()) {
                throw TranslationException.parseError("Google Cloud Translate response missing 'translatedText'", null);
            }
            JsonElement detectedEl = first.get("detectedSourceLanguage");
            String detected = (detectedEl != null && detectedEl.isJsonPrimitive()) ? detectedEl.getAsString() : null;
            return new TranslationResult(textEl.getAsString(), detected, TranslationProviderId.GOOGLE);
        } catch (TranslationException e) {
            throw e;
        } catch (Exception e) {
            throw TranslationException.parseError("Google Cloud Translate API response parsing failed: " + e.getMessage(), e);
        }
    }

    private static TranslationException mapNetworkError(IOException e) {
        return TranslationException.networkError("Google Cloud Translate API request failed due to network issue: " + e.getMessage(), e);
    }
}
