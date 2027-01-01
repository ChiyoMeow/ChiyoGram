package io.github.chiyomeow.chiyogram.features.translator.providers;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;
import java.util.UUID;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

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
 * Pure-Java replacement for legacy {@code app.nekogram.translator.MicrosoftTranslator}
 * backing provider #6 ({@link TranslationProviderId#REAL_MICROSOFT}).
 *
 * <p>Kept strictly separate from provider #5 ({@link TranslationProviderId#MICROSOFT}, Bing Raw)
 * because their auto-detect markers ({@code null}/empty vs {@code "auto-detect"}) and supported
 * language tables differ.
 */
public final class MicrosoftCognitiveProvider implements TranslationEngine {

    public static final String DEFAULT_HOST_AND_PATH =
            "api.cognitive.microsofttranslator.com/translate?api-version=3.0";

    private static final String SIGNATURE_PREFIX = "MSTranslatorAndroidApp";
    private static final String SIGNATURE_KEY_BASE64 =
            "oik6PdDdMnOXemTbwvMn9de/h9lFnfBaCWbGMMZqqoSaQaqUOqjVGm5NqsmjcBI1x+sS9ugjB55HEJWRiFXYFw";
    private static final String USER_AGENT = "okhttp/4.5.0";

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    private static final Set<String> SUPPORTED_TARGET_LANGUAGES = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "bho", "brx", "hne", "lzh", "doi", "en-gb", "lug", "ikt", "iu-latn", "ks", "gom",
            "mn-cyrl", "mn-mong", "nya", "run", "st", "nso", "tn", "hsb", "dsb", "zh-cn", "zh-tw",
            "da", "uk", "uz", "ur", "nb", "hy", "ig", "ru", "bg", "sd", "si", "tlh-latn", "hr",
            "otq", "is", "gl", "ca", "hu", "af", "kn", "rw", "hi", "id", "gu", "kk", "iu", "tk",
            "tr", "ty", "sr-latn", "sr-cyrl", "or", "cy", "bn", "yua", "ne", "ba", "eu", "he",
            "el", "ku", "kmr", "de", "it", "lv", "cs", "ti", "fj", "sk", "sl", "sw", "pa", "ja",
            "ps", "ln", "ky", "ka", "mi", "to", "fo", "fr", "fr-ca", "pl", "bs", "fa", "te", "ta",
            "th", "ht", "ga", "et", "sv", "zu", "xh", "lt", "yue", "so", "yo", "sn", "ug", "my",
            "ro", "lo", "fi", "mww", "en", "nl", "fil", "sm", "pt", "pt-pt", "bo", "es", "ha",
            "vi", "prs", "mai", "dv", "az", "am", "sq", "ar", "as", "tt", "ko", "mk", "mg", "mr",
            "ml", "ms", "mt", "km"
    )));

    private static final class Holder {
        static final MicrosoftCognitiveProvider INSTANCE =
                new MicrosoftCognitiveProvider(ChiyoHttpClient.defaultClient(), DEFAULT_HOST_AND_PATH);
    }

    private final OkHttpClient httpClient;
    private final String hostAndPath;

    public MicrosoftCognitiveProvider(OkHttpClient httpClient, String hostAndPath) {
        this.httpClient = httpClient != null ? httpClient : ChiyoHttpClient.defaultClient();
        this.hostAndPath = (hostAndPath != null && !hostAndPath.trim().isEmpty())
                ? hostAndPath.trim()
                : DEFAULT_HOST_AND_PATH;
    }

    public static MicrosoftCognitiveProvider getInstance() {
        return Holder.INSTANCE;
    }

    @Override
    public int getProviderId() {
        return TranslationProviderId.REAL_MICROSOFT;
    }

    @Override
    public boolean supportsTargetLanguage(String canonicalTargetLang) {
        if (canonicalTargetLang == null || canonicalTargetLang.trim().isEmpty()) {
            return false;
        }
        String normalized = TranslationLanguageNormalizer.toMicrosoftCognitiveTarget(canonicalTargetLang);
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
                MicrosoftCognitiveProvider::handleHttpResponse,
                MicrosoftCognitiveProvider::mapNetworkError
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
                MicrosoftCognitiveProvider::handleHttpResponse,
                MicrosoftCognitiveProvider::mapNetworkError,
                callback
        );
    }

    private Request buildHttpRequest(TranslationRequest request) throws TranslationException {
        String normalizedTarget = TranslationLanguageNormalizer.toMicrosoftCognitiveTarget(request.getTargetLanguage());
        if (!supportsTargetLanguage(normalizedTarget)) {
            throw TranslationException.unsupportedLanguage(request.getTargetLanguage());
        }
        String normalizedSource = TranslationLanguageNormalizer.toMicrosoftCognitiveSource(request.getSourceLanguage());
        String wireFrom = normalizedSource != null ? toWireLanguage(normalizedSource) : "";
        String wireTo = toWireLanguage(normalizedTarget);

        String urlWithoutScheme = hostAndPath + "&from=" + wireFrom + "&to=" + wireTo;
        String uuid = UUID.randomUUID().toString().replace("-", "");
        String dateHeader = formatGmtDate(System.currentTimeMillis());
        String signatureHeader = computeSignatureHeader(urlWithoutScheme, dateHeader, uuid);

        String requestBodyJson = buildRequestJson(request.getText());
        return new Request.Builder()
                .url("https://" + urlWithoutScheme)
                .header("X-Mt-Signature", signatureHeader)
                .header("User-Agent", USER_AGENT)
                .post(RequestBody.create(requestBodyJson, ChiyoHttpClient.MEDIA_TYPE_JSON))
                .build();
    }

    private static TranslationResult handleHttpResponse(int code, boolean successful, String bodyString)
            throws TranslationException {
        if (code == 429) {
            throw TranslationException.rateLimited("Microsoft Cognitive translator rate limited (HTTP 429)", code);
        }
        if (!successful) {
            String detail = extractErrorMessage(bodyString);
            throw TranslationException.serviceUnavailable(
                    detail != null ? detail : ("Microsoft Cognitive request failed (HTTP " + code + ")"),
                    code,
                    false
            );
        }
        return parseResponse(bodyString);
    }

    private static TranslationException mapNetworkError(IOException e) {
        return TranslationException.networkError("Microsoft Cognitive network error: " + e.getMessage(), e);
    }

    public static String formatGmtDate(long epochMillis) {
        SimpleDateFormat fmt = new SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss", Locale.US);
        fmt.setTimeZone(TimeZone.getTimeZone("GMT"));
        return fmt.format(new Date(epochMillis)).toLowerCase(Locale.US) + "GMT";
    }

    public static String computeSignatureHeader(String urlWithoutScheme, String dateStr, String uuid)
            throws TranslationException {
        try {
            String encodedUrl = URLEncoder.encode(urlWithoutScheme, StandardCharsets.UTF_8);
            String payload = (SIGNATURE_PREFIX + encodedUrl + dateStr + uuid).toLowerCase(Locale.US);
            byte[] keyBytes = Base64.getDecoder().decode(SIGNATURE_KEY_BASE64);
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(keyBytes, "HmacSHA256"));
            byte[] digest = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            String signatureBase64 = Base64.getEncoder().encodeToString(digest);
            return SIGNATURE_PREFIX + "::" + signatureBase64 + "::" + dateStr + "::" + uuid;
        } catch (Exception e) {
            throw new TranslationException(
                    TranslationException.ErrorCode.UNKNOWN,
                    "Failed to sign Microsoft Cognitive request",
                    0,
                    false,
                    e
            );
        }
    }

    public static String buildRequestJson(String text) {
        JsonObject item = new JsonObject();
        item.addProperty("Text", text != null ? text : "");
        JsonArray arr = new JsonArray();
        arr.add(item);
        return GSON.toJson(arr);
    }

    public static TranslationResult parseResponse(String body) throws TranslationException {
        if (body == null || body.trim().isEmpty()) {
            throw TranslationException.parseError("Microsoft Cognitive returned an empty response", null);
        }
        try {
            JsonElement rootEl = JsonParser.parseString(body);
            if (rootEl.isJsonArray()) {
                JsonArray arr = rootEl.getAsJsonArray();
                if (!arr.isEmpty() && arr.get(0).isJsonObject()) {
                    JsonObject first = arr.get(0).getAsJsonObject();
                    String detectedRaw = null;
                    JsonElement detectedEl = first.get("detectedLanguage");
                    if (detectedEl != null && detectedEl.isJsonObject()) {
                        JsonElement langEl = detectedEl.getAsJsonObject().get("language");
                        if (langEl != null && langEl.isJsonPrimitive()) {
                            detectedRaw = langEl.getAsString();
                        }
                    }
                    JsonElement translationsEl = first.get("translations");
                    if (translationsEl != null && translationsEl.isJsonArray()) {
                        JsonArray translations = translationsEl.getAsJsonArray();
                        if (!translations.isEmpty() && translations.get(0).isJsonObject()) {
                            JsonElement textEl = translations.get(0).getAsJsonObject().get("text");
                            if (textEl != null && textEl.isJsonPrimitive()) {
                                return new TranslationResult(
                                        textEl.getAsString(),
                                        fromWireLanguage(detectedRaw),
                                        TranslationProviderId.REAL_MICROSOFT
                                );
                            }
                        }
                    }
                }
            }
            String errMsg = extractErrorMessage(body);
            if (errMsg != null) {
                throw TranslationException.serviceUnavailable(errMsg, 0, false);
            }
            throw TranslationException.parseError("Unexpected Microsoft Cognitive response format", null);
        } catch (TranslationException e) {
            throw e;
        } catch (Exception e) {
            throw TranslationException.parseError("Failed to parse Microsoft Cognitive response: " + e.getMessage(), e);
        }
    }

    private static String extractErrorMessage(String body) {
        if (body == null || body.trim().isEmpty()) {
            return null;
        }
        try {
            JsonElement root = JsonParser.parseString(body);
            if (!root.isJsonObject()) {
                return null;
            }
            JsonObject obj = root.getAsJsonObject();
            JsonElement msg = obj.get("message");
            if (msg != null && msg.isJsonPrimitive()) {
                return msg.getAsString();
            }
            JsonElement err = obj.get("error");
            if (err != null && err.isJsonObject()) {
                JsonElement nestedMsg = err.getAsJsonObject().get("message");
                if (nestedMsg != null && nestedMsg.isJsonPrimitive()) {
                    return nestedMsg.getAsString();
                }
            }
        } catch (Exception ignore) {
        }
        return null;
    }

    static String toWireLanguage(String code) {
        if (code == null) {
            return "";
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
