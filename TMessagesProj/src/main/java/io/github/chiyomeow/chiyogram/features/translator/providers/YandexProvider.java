package io.github.chiyomeow.chiyogram.features.translator.providers;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.util.UUID;

import io.github.chiyomeow.chiyogram.core.network.ChiyoHttpClient;
import io.github.chiyomeow.chiyogram.features.translator.TranslationCallback;
import io.github.chiyomeow.chiyogram.features.translator.TranslationCancellationToken;
import io.github.chiyomeow.chiyogram.features.translator.TranslationEngine;
import io.github.chiyomeow.chiyogram.features.translator.TranslationException;
import io.github.chiyomeow.chiyogram.features.translator.TranslationLanguageNormalizer;
import io.github.chiyomeow.chiyogram.features.translator.TranslationProviderId;
import io.github.chiyomeow.chiyogram.features.translator.TranslationRequest;
import io.github.chiyomeow.chiyogram.features.translator.TranslationResult;
import okhttp3.FormBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;

/**
 * Pure-Java replacement for legacy {@code YandexTranslator.kt} backing provider #3
 * ({@link TranslationProviderId#YANDEX}).
 */
public final class YandexProvider implements TranslationEngine {

    public static final String DEFAULT_ENDPOINT = "https://translate.yandex.net/api/v1/tr.json/translate";
    private static final String USER_AGENT =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 10_0 like Mac OS X) AppleWebKit/602.1.38 "
                    + "(KHTML, like Gecko) Version/10.0 Mobile/14A5297c Safari/602.1";

    private static final class Holder {
        static final YandexProvider INSTANCE =
                new YandexProvider(ChiyoHttpClient.defaultClient(), DEFAULT_ENDPOINT);
    }

    private final OkHttpClient httpClient;
    private final String endpoint;
    private final String instanceUuid = UUID.randomUUID().toString().replace("-", "");

    public YandexProvider(OkHttpClient httpClient, String endpoint) {
        this.httpClient = httpClient != null ? httpClient : ChiyoHttpClient.defaultClient();
        this.endpoint = (endpoint != null && !endpoint.trim().isEmpty()) ? endpoint.trim() : DEFAULT_ENDPOINT;
    }

    public static YandexProvider getInstance() {
        return Holder.INSTANCE;
    }

    @Override
    public int getProviderId() {
        return TranslationProviderId.YANDEX;
    }

    @Override
    public boolean supportsTargetLanguage(String canonicalTargetLang) {
        return canonicalTargetLang != null && !canonicalTargetLang.trim().isEmpty();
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
                YandexProvider::handleHttpResponse,
                YandexProvider::mapNetworkError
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
                YandexProvider::handleHttpResponse,
                YandexProvider::mapNetworkError,
                callback
        );
    }

    private Request buildHttpRequest(TranslationRequest request) throws TranslationException {
        String to = request.getTargetLanguage();
        if (!supportsTargetLanguage(to)) {
            throw TranslationException.unsupportedLanguage(to);
        }
        String from = request.getSourceLanguage();
        String langParam = (from == null || from.isEmpty() || TranslationLanguageNormalizer.AUTO.equalsIgnoreCase(from))
                ? to
                : (from + "-" + to);
        String requestId = UUID.randomUUID().toString().replace("-", "");
        String url = endpoint + "?srv=android&uuid=" + instanceUuid + "&id=" + requestId + "-9-0";

        FormBody body = new FormBody.Builder()
                .add("text", request.getText())
                .add("lang", langParam)
                .build();

        return new Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .post(body)
                .build();
    }

    static TranslationResult handleHttpResponse(int code, boolean successful, String body)
            throws TranslationException {
        if (code == 429) {
            throw TranslationException.rateLimited("Yandex API rate limited (HTTP 429)", code);
        }
        if (!successful) {
            throw TranslationException.serviceUnavailable("Yandex API request failed (HTTP " + code + ")", code, false);
        }
        if (body == null || body.trim().isEmpty()) {
            throw TranslationException.parseError("Yandex API returned an empty response", null);
        }
        try {
            JsonObject root = JsonParser.parseString(body).getAsJsonObject();
            JsonElement codeEl = root.get("code");
            int apiCode = (codeEl != null && codeEl.isJsonPrimitive()) ? codeEl.getAsInt() : -1;
            if (apiCode != 200) {
                if (apiCode == 501) {
                    throw TranslationException.unsupportedLanguage("Yandex unsupported direction (code 501)");
                }
                throw TranslationException.serviceUnavailable("Yandex API error code " + apiCode, apiCode, false);
            }
            JsonArray textArr = root.getAsJsonArray("text");
            if (textArr == null || textArr.isEmpty() || !textArr.get(0).isJsonPrimitive()) {
                throw TranslationException.parseError("Yandex API response missing text[0]", null);
            }
            String detected = null;
            JsonElement langEl = root.get("lang");
            if (langEl != null && langEl.isJsonPrimitive()) {
                String langPair = langEl.getAsString();
                int dash = langPair.indexOf('-');
                if (dash > 0) {
                    detected = langPair.substring(0, dash);
                }
            }
            return new TranslationResult(textArr.get(0).getAsString(), detected, TranslationProviderId.YANDEX);
        } catch (TranslationException e) {
            throw e;
        } catch (Exception e) {
            throw TranslationException.parseError("Yandex API response parsing failed: " + e.getMessage(), e);
        }
    }

    private static TranslationException mapNetworkError(IOException e) {
        return TranslationException.networkError("Yandex API request failed due to network issue: " + e.getMessage(), e);
    }
}
