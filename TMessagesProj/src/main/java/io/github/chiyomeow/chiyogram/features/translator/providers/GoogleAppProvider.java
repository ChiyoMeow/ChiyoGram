package io.github.chiyomeow.chiyogram.features.translator.providers;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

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

/**
 * Pure-Java replacement for legacy {@code GoogleAppTranslator.kt} (standard {@code translate_a/single}
 * endpoint) and {@code TransUtils.encodeURIComponent}.
 */
public final class GoogleAppProvider implements TranslationEngine {

    public static final String DEFAULT_BASE_URL = "https://translate.google.com";
    private static final String USER_AGENT =
            "GoogleTranslate/6.14.0.04.343003216 (Linux; U; Android 10; Redmi K20 Pro)";
    private static final String HEX = "0123456789ABCDEF";

    private static final class Holder {
        static final GoogleAppProvider INSTANCE =
                new GoogleAppProvider(ChiyoHttpClient.defaultClient(), DEFAULT_BASE_URL);
    }

    private final OkHttpClient httpClient;
    private final String baseUrl;

    public GoogleAppProvider(OkHttpClient httpClient, String baseUrl) {
        this.httpClient = httpClient != null ? httpClient : ChiyoHttpClient.defaultClient();
        this.baseUrl = (baseUrl != null && !baseUrl.trim().isEmpty()) ? baseUrl.trim() : DEFAULT_BASE_URL;
    }

    public static GoogleAppProvider getInstance() {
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
                && GoogleCloudProvider.SUPPORTED_TARGET_LANGUAGES.contains(canonicalTargetLang.trim().toLowerCase(Locale.ROOT));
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
                GoogleAppProvider::handleHttpResponse,
                GoogleAppProvider::mapNetworkError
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
                GoogleAppProvider::handleHttpResponse,
                GoogleAppProvider::mapNetworkError,
                callback
        );
    }

    private Request buildHttpRequest(TranslationRequest request) throws TranslationException {
        if (!supportsTargetLanguage(request.getTargetLanguage())) {
            throw TranslationException.unsupportedLanguage(request.getTargetLanguage());
        }
        String url = baseUrl + "/translate_a/single?dj=1"
                + "&q=" + encodeURIComponent(request.getText())
                + "&sl=auto"
                + "&tl=" + encodeURIComponent(request.getTargetLanguage())
                + "&ie=UTF-8&oe=UTF-8&client=at&dt=t&otf=2";
        return new Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .get()
                .build();
    }

    static TranslationResult handleHttpResponse(int code, boolean successful, String body)
            throws TranslationException {
        if (code == 429) {
            throw TranslationException.rateLimited("Google Translate API rate limited (HTTP 429)", code);
        }
        if (!successful) {
            throw TranslationException.serviceUnavailable("HTTP " + code, code, false);
        }
        if (body == null || body.trim().isEmpty()) {
            throw TranslationException.parseError("Google Translate API returned empty response", null);
        }
        try {
            JsonObject root = JsonParser.parseString(body).getAsJsonObject();
            JsonArray sentences = root.getAsJsonArray("sentences");
            if (sentences == null) {
                throw TranslationException.parseError("Google Translate response missing 'sentences'", null);
            }
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < sentences.size(); i++) {
                JsonElement item = sentences.get(i);
                if (item != null && item.isJsonObject()) {
                    JsonElement transEl = item.getAsJsonObject().get("trans");
                    if (transEl != null && transEl.isJsonPrimitive()) {
                        out.append(transEl.getAsString());
                    }
                }
            }
            JsonElement srcEl = root.get("src");
            String detected = (srcEl != null && srcEl.isJsonPrimitive()) ? srcEl.getAsString() : null;
            return new TranslationResult(out.toString(), detected, TranslationProviderId.GOOGLE);
        } catch (TranslationException e) {
            throw e;
        } catch (Exception e) {
            throw TranslationException.parseError("Google Translate API response parsing failed: " + e.getMessage(), e);
        }
    }

    private static TranslationException mapNetworkError(IOException e) {
        return TranslationException.networkError("Google Translate API request failed due to network issue: " + e.getMessage(), e);
    }

    /**
     * UTF-8 percent-encoder matching RFC 3986 unreserved characters ({@code A-Z a-z 0-9 - _ . ~}),
     * replacing legacy {@code TransUtils.encodeURIComponent}.
     */
    public static String encodeURIComponent(String str) {
        if (str == null) {
            return null;
        }
        byte[] bytes = str.getBytes(StandardCharsets.UTF_8);
        StringBuilder builder = new StringBuilder(bytes.length);
        for (byte c : bytes) {
            if (c >= 'a' ? c <= 'z' || c == '~'
                    : c >= 'A' ? c <= 'Z' || c == '_'
                    : c >= '0' ? c <= '9'
                    : c == '-' || c == '.') {
                builder.append((char) c);
            } else {
                builder.append('%')
                        .append(HEX.charAt((c >> 4) & 0xf))
                        .append(HEX.charAt(c & 0xf));
            }
        }
        return builder.toString();
    }
}
