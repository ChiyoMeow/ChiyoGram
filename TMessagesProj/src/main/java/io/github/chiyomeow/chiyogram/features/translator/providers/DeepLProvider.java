package io.github.chiyomeow.chiyogram.features.translator.providers;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.util.Locale;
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
 * Pure-Java replacement for legacy {@code DeepLTranslator.kt} backing provider #7
 * ({@link TranslationProviderId#DEEPL}).
 *
 * <p>Routes to official DeepL v2 Free ({@code :fx}) or Pro API when an API key is configured, and
 * delegates to {@link DeepLFreeProvider} when no key is set. Keyed API failures and cancellations
 * never silently fall back to the free endpoint.
 */
public final class DeepLProvider implements TranslationEngine {

    public static final String FREE_API_ENDPOINT = "https://api-free.deepl.com/v2/translate";
    public static final String PRO_API_ENDPOINT = "https://api.deepl.com/v2/translate";

    private static final class Holder {
        static final DeepLProvider INSTANCE = new DeepLProvider(
                ChiyoHttpClient.defaultClient(),
                DeepLFreeProvider.getInstance(),
                () -> TranslatorConfig.DEEPL_TRANSLATE_KEY.get(),
                FREE_API_ENDPOINT,
                PRO_API_ENDPOINT
        );
    }

    private final OkHttpClient httpClient;
    private final TranslationEngine freeFallbackProvider;
    private final Supplier<String> apiKeySupplier;
    private final String freeApiEndpoint;
    private final String proApiEndpoint;

    public DeepLProvider(
            OkHttpClient httpClient,
            TranslationEngine freeFallbackProvider,
            Supplier<String> apiKeySupplier,
            String freeApiEndpoint,
            String proApiEndpoint
    ) {
        this.httpClient = httpClient != null ? httpClient : ChiyoHttpClient.defaultClient();
        this.freeFallbackProvider = freeFallbackProvider != null ? freeFallbackProvider : DeepLFreeProvider.getInstance();
        this.apiKeySupplier = apiKeySupplier != null ? apiKeySupplier : () -> "";
        this.freeApiEndpoint = (freeApiEndpoint != null && !freeApiEndpoint.trim().isEmpty())
                ? freeApiEndpoint.trim()
                : FREE_API_ENDPOINT;
        this.proApiEndpoint = (proApiEndpoint != null && !proApiEndpoint.trim().isEmpty())
                ? proApiEndpoint.trim()
                : PRO_API_ENDPOINT;
    }

    public static DeepLProvider getInstance() {
        return Holder.INSTANCE;
    }

    @Override
    public int getProviderId() {
        return TranslationProviderId.DEEPL;
    }

    @Override
    public boolean supportsTargetLanguage(String canonicalTargetLang) {
        return canonicalTargetLang != null && !canonicalTargetLang.trim().isEmpty();
    }

    public static String normalizeOfficialTargetLanguage(String to) {
        if (to == null) {
            return "";
        }
        String trimmed = to.trim();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if ("zh-cn".equals(lower) || "zh-hans".equals(lower)) {
            return "ZH-HANS";
        }
        if ("zh-tw".equals(lower) || "zh-hk".equals(lower) || "zh-hant".equals(lower)) {
            return "ZH-HANT";
        }
        return trimmed.toUpperCase(Locale.ROOT);
    }

    public static String normalizeFreeFallbackTargetLanguage(String to) {
        if (to == null) {
            return "";
        }
        String trimmed = to.trim();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if ("zh".equals(lower) || "zh-cn".equals(lower) || "zh-hans".equals(lower)) {
            return "zh-CN";
        }
        if ("zh-tw".equals(lower) || "zh-hk".equals(lower) || "zh-hant".equals(lower)) {
            return "zh-TW";
        }
        return trimmed;
    }

    public String resolveOfficialEndpoint(String apiKey) {
        return (apiKey != null && apiKey.endsWith(":fx")) ? freeApiEndpoint : proApiEndpoint;
    }

    @Override
    public TranslationResult translate(TranslationRequest request) throws TranslationException {
        if (request == null) {
            throw new TranslationException(TranslationException.ErrorCode.UNKNOWN, "Translation request must not be null");
        }
        request.getCancellationToken().throwIfCancelled();
        if (!supportsTargetLanguage(request.getTargetLanguage())) {
            throw TranslationException.unsupportedLanguage(request.getTargetLanguage());
        }

        String apiKey = readApiKey();
        if (apiKey.isEmpty()) {
            return freeFallbackProvider.translate(adaptForFreeFallback(request));
        }

        return ProviderHttpExecutor.executeSync(
                httpClient,
                request.getCancellationToken(),
                () -> buildOfficialRequest(request, apiKey),
                DeepLProvider::handleOfficialResponse,
                DeepLProvider::mapNetworkError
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
        TranslationCancellationToken token = request.getCancellationToken();
        TranslationCallback guarded = TranslationCallback.guarded(callback, token);
        if (token.isCancelled()) {
            return;
        }
        if (!supportsTargetLanguage(request.getTargetLanguage())) {
            guarded.onError(TranslationException.unsupportedLanguage(request.getTargetLanguage()));
            return;
        }

        String apiKey = readApiKey();
        if (apiKey.isEmpty()) {
            freeFallbackProvider.translateAsync(adaptForFreeFallback(request), guarded);
            return;
        }

        ProviderHttpExecutor.executeAsync(
                httpClient,
                token,
                () -> buildOfficialRequest(request, apiKey),
                DeepLProvider::handleOfficialResponse,
                DeepLProvider::mapNetworkError,
                guarded
        );
    }

    private String readApiKey() {
        String raw = apiKeySupplier.get();
        return raw != null ? raw.trim() : "";
    }

    private TranslationRequest adaptForFreeFallback(TranslationRequest request) {
        return new TranslationRequest(
                request.getText(),
                request.getSourceLanguage(),
                normalizeFreeFallbackTargetLanguage(request.getTargetLanguage()),
                request.isHtml(),
                request.getCancellationToken(),
                request.getTaskContext()
        );
    }

    private Request buildOfficialRequest(TranslationRequest request, String apiKey) {
        FormBody.Builder formBuilder = new FormBody.Builder()
                .add("text", request.getText())
                .add("target_lang", normalizeOfficialTargetLanguage(request.getTargetLanguage()));

        String from = request.getSourceLanguage();
        if (from != null && !from.isEmpty() && !TranslationLanguageNormalizer.AUTO.equalsIgnoreCase(from)) {
            formBuilder.add("source_lang", from);
        }
        if (request.isHtml()) {
            formBuilder.add("tag_handling", "html");
        }

        return new Request.Builder()
                .url(resolveOfficialEndpoint(apiKey))
                .header("Authorization", "DeepL-Auth-Key " + apiKey)
                .post(formBuilder.build())
                .build();
    }

    static TranslationResult handleOfficialResponse(int code, boolean successful, String bodyString)
            throws TranslationException {
        if (!successful) {
            if (code == 403) {
                throw TranslationException.invalidApiKey("Invalid DeepL API key (HTTP 403)", 403);
            }
            if (code == 429) {
                throw TranslationException.rateLimited("DeepL API rate limited (HTTP 429). Please retry later.", 429);
            }
            if (code == 456) {
                throw TranslationException.invalidApiKey("DeepL API quota exceeded (HTTP 456)", 456);
            }
            throw TranslationException.serviceUnavailable(
                    "DeepL API request failed: HTTP " + code,
                    code,
                    false
            );
        }
        return parseOfficialResponse(bodyString);
    }

    static TranslationResult parseOfficialResponse(String bodyString) throws TranslationException {
        if (bodyString == null || bodyString.trim().isEmpty()) {
            throw TranslationException.parseError("DeepL API returned an empty response", null);
        }
        try {
            JsonObject root = JsonParser.parseString(bodyString).getAsJsonObject();
            JsonArray translations = root.getAsJsonArray("translations");
            if (translations == null || translations.isEmpty() || !translations.get(0).isJsonObject()) {
                throw TranslationException.parseError("Empty translation result", null);
            }
            JsonObject first = translations.get(0).getAsJsonObject();
            JsonElement textEl = first.get("text");
            if (textEl == null || !textEl.isJsonPrimitive()) {
                throw TranslationException.parseError("DeepL API response missing text", null);
            }
            JsonElement detectedEl = first.get("detected_source_language");
            String detected = (detectedEl != null && detectedEl.isJsonPrimitive())
                    ? detectedEl.getAsString()
                    : null;
            return new TranslationResult(textEl.getAsString(), detected, TranslationProviderId.DEEPL);
        } catch (TranslationException e) {
            throw e;
        } catch (Exception e) {
            throw TranslationException.parseError("DeepL API response parsing failed: " + e.getMessage(), e);
        }
    }

    private static TranslationException mapNetworkError(IOException e) {
        return TranslationException.networkError("DeepL API request failed due to network issue: " + e.getMessage(), e);
    }
}
