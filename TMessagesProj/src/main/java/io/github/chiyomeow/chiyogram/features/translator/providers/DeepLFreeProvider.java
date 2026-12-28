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
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;

/**
 * Pure-Java replacement for the legacy external {@code app.nekogram.translator.DeepLTranslator}
 * used when the user has not configured an official DeepL API key.
 *
 * <p>Provides structured error classification (rate-limited, unavailable with API-key guidance,
 * network error, unsupported language, and quiet cancellation) without depending on external
 * closed-protocol translator artifacts.
 */
public final class DeepLFreeProvider implements TranslationEngine {

    public static final String DEFAULT_ENDPOINT = "https://oneshot.kef.free.deepl.com/v1/translate";
    private static final String EXTENSION_ORIGIN = "chrome-extension://cofdbpoegempjloogbagkncekinflcnj";
    private static final String EXTENSION_USER_AGENT =
            "DeepLBrowserExtension/1.94.0 Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
                    + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/150.0.0.0 Safari/537.36";

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final String INSTANCE_ID = UUID.randomUUID().toString();

    private static final Set<String> SUPPORTED_TARGET_LANGUAGES = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "ace", "af", "an", "ar", "as", "ay", "az", "ba", "be", "bg", "bho", "bn", "br", "bs",
            "ca", "ceb", "ckb", "cs", "cy", "da", "de", "de-de", "el", "en", "en-gb", "en-us", "eo",
            "es", "es-419", "et", "eu", "fa", "fi", "fr", "fr-fr", "ga", "gl", "gn", "gom", "gu",
            "ha", "he", "hi", "hr", "ht", "hu", "hy", "id", "ig", "is", "it", "ja", "jv", "ka",
            "kk", "kmr", "ko", "ky", "la", "lb", "lmo", "ln", "lt", "lv", "mai", "mg", "mi", "mk",
            "ml", "mn", "mr", "ms", "mt", "my", "nb", "ne", "nl", "oc", "om", "pa", "pag", "pam",
            "pl", "prs", "ps", "pt", "pt-br", "pt-pt", "qu", "ro", "ru", "sa", "scn", "sk", "sl",
            "sq", "sr", "st", "su", "sv", "sw", "ta", "te", "tg", "th", "tk", "tl", "tn", "tr",
            "ts", "tt", "uk", "ur", "uz", "vi", "wo", "xh", "yi", "yue", "zh", "zh-cn", "zh-tw", "zu"
    )));

    private static final class Holder {
        static final DeepLFreeProvider INSTANCE = new DeepLFreeProvider(ChiyoHttpClient.defaultClient(), DEFAULT_ENDPOINT);
    }

    private final OkHttpClient httpClient;
    private final String endpoint;

    public DeepLFreeProvider(OkHttpClient httpClient, String endpoint) {
        this.httpClient = httpClient != null ? httpClient : ChiyoHttpClient.defaultClient();
        this.endpoint = (endpoint != null && !endpoint.trim().isEmpty()) ? endpoint.trim() : DEFAULT_ENDPOINT;
    }

    public static DeepLFreeProvider getInstance() {
        return Holder.INSTANCE;
    }

    @Override
    public int getProviderId() {
        return TranslationProviderId.DEEPL;
    }

    @Override
    public boolean supportsTargetLanguage(String canonicalTargetLang) {
        if (canonicalTargetLang == null || canonicalTargetLang.trim().isEmpty()) {
            return false;
        }
        String normalized = TranslationLanguageNormalizer.toDeepLFreeTarget(canonicalTargetLang);
        return SUPPORTED_TARGET_LANGUAGES.contains(normalized.toLowerCase(Locale.ROOT));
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
                DeepLFreeProvider::handleHttpResponse,
                DeepLFreeProvider::mapNetworkError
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
                DeepLFreeProvider::handleHttpResponse,
                DeepLFreeProvider::mapNetworkError,
                callback
        );
    }

    private Request buildHttpRequest(TranslationRequest request) throws TranslationException {
        String targetNormalized = TranslationLanguageNormalizer.toDeepLFreeTarget(request.getTargetLanguage());
        if (!supportsTargetLanguage(targetNormalized)) {
            throw TranslationException.unsupportedLanguage(request.getTargetLanguage());
        }
        String sourceNormalized = TranslationLanguageNormalizer.toCanonical(request.getSourceLanguage());
        String wireSource = toWireLanguage(TranslationLanguageNormalizer.AUTO.equals(sourceNormalized)
                ? TranslationLanguageNormalizer.AUTO
                : TranslationLanguageNormalizer.toDeepLFreeTarget(sourceNormalized));
        String wireTarget = toWireLanguage(targetNormalized);

        String requestBodyJson = buildRequestJson(request.getText(), wireSource, wireTarget);
        return new Request.Builder()
                .url(endpoint)
                .header("accept", "*/*")
                .header("accept-language", "en-US,en;q=0.9")
                .header("authorization", "None")
                .header("priority", "u=1, i")
                .header("sec-fetch-dest", "empty")
                .header("sec-fetch-mode", "cors")
                .header("sec-fetch-site", "none")
                .header("sec-fetch-storage-access", "active")
                .header("origin", EXTENSION_ORIGIN)
                .header("user-agent", EXTENSION_USER_AGENT)
                .post(RequestBody.create(requestBodyJson, ChiyoHttpClient.MEDIA_TYPE_JSON))
                .build();
    }

    private static TranslationResult handleHttpResponse(int code, boolean successful, String bodyString)
            throws TranslationException {
        if (code == 429) {
            throw TranslationException.rateLimited(
                    "DeepL free service rate limited (HTTP 429). Please retry later or configure a DeepL API key.",
                    code
            );
        }
        if (code == 401 || code == 403 || code == 456 || code >= 500) {
            throw TranslationException.serviceUnavailable(
                    "DeepL free service is currently unavailable (HTTP " + code
                            + "). You can configure your own DeepL API key in Translator settings.",
                    code,
                    true
            );
        }
        if (!successful) {
            throw TranslationException.serviceUnavailable(
                    "DeepL free request failed (HTTP " + code + ").",
                    code,
                    true
            );
        }
        return parseResponse(bodyString);
    }

    private static TranslationException mapNetworkError(IOException e) {
        return TranslationException.networkError("DeepL free network error: " + e.getMessage(), e);
    }

    public static String buildRequestJson(String text, String wireSource, String wireTarget) {
        JsonObject appInfo = new JsonObject();
        appInfo.addProperty("os", "brex_Windows");
        appInfo.addProperty("os_version", "brex_Chrome_150.0.0.0");
        appInfo.addProperty("app_version", "1.94.0");
        appInfo.addProperty("app_build", "chrome_web_store");
        appInfo.addProperty("instance_id", INSTANCE_ID);

        JsonArray texts = new JsonArray();
        texts.add(text != null ? text : "");

        JsonObject payload = new JsonObject();
        payload.add("text", texts);
        payload.addProperty("target_lang", wireTarget);
        payload.addProperty("source_lang", wireSource);
        payload.addProperty("usage_type", "Translate");
        payload.add("app_information", appInfo);
        return GSON.toJson(payload);
    }

    public static TranslationResult parseResponse(String body) throws TranslationException {
        if (body == null || body.trim().isEmpty()) {
            throw TranslationException.parseError("DeepL free service returned an empty response", null);
        }
        try {
            JsonElement rootEl = JsonParser.parseString(body);
            if (!rootEl.isJsonObject()) {
                throw TranslationException.parseError("DeepL free response is not a JSON object", null);
            }
            JsonObject root = rootEl.getAsJsonObject();
            JsonElement translationsEl = root.get("translations");
            if (translationsEl != null && translationsEl.isJsonArray()) {
                JsonArray translations = translationsEl.getAsJsonArray();
                if (!translations.isEmpty() && translations.get(0).isJsonObject()) {
                    JsonObject first = translations.get(0).getAsJsonObject();
                    JsonElement textEl = first.get("text");
                    if (textEl != null && textEl.isJsonPrimitive()) {
                        JsonElement detectedEl = first.get("detected_source_language");
                        String detectedRaw = (detectedEl != null && detectedEl.isJsonPrimitive())
                                ? detectedEl.getAsString()
                                : null;
                        return new TranslationResult(
                                textEl.getAsString(),
                                fromWireLanguage(detectedRaw),
                                TranslationProviderId.DEEPL
                        );
                    }
                }
            }
            JsonElement titleEl = root.get("title");
            String errorDetail = (titleEl != null && titleEl.isJsonPrimitive())
                    ? titleEl.getAsString()
                    : "Empty DeepL free translation payload";
            throw TranslationException.serviceUnavailable(
                    "DeepL free service unavailable (" + errorDetail
                            + "). Consider configuring a DeepL API key in Translator settings.",
                    0,
                    true
            );
        } catch (TranslationException e) {
            throw e;
        } catch (Exception e) {
            throw TranslationException.parseError("Failed to parse DeepL free response: " + e.getMessage(), e);
        }
    }

    static String toWireLanguage(String code) {
        if (code == null) {
            return null;
        }
        if ("zh-CN".equals(code)) {
            return "zh-Hans";
        }
        if ("zh-TW".equals(code)) {
            return "zh-Hant";
        }
        return code;
    }

    static String fromWireLanguage(String wireCode) {
        if (wireCode == null) {
            return null;
        }
        if ("zh-Hans".equals(wireCode)) {
            return "zh-CN";
        }
        if ("zh-Hant".equals(wireCode)) {
            return "zh-TW";
        }
        return wireCode;
    }
}
