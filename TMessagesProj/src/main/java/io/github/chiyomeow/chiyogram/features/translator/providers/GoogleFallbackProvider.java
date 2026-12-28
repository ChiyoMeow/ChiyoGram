package io.github.chiyomeow.chiyogram.features.translator.providers;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;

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
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;

/**
 * Pure-Java replacement for legacy {@code app.nekogram.translator.GoogleAppTranslator}
 * used strictly as a leaf fallback by {@code GoogleTranslator} when experimental GTX fails.
 *
 * <p>This provider talks directly to the {@code translate-pa.googleapis.com} app endpoint and
 * never delegates back to outer Google routing, preventing recursive fallback loops.
 */
public final class GoogleFallbackProvider implements TranslationEngine {

    public static final String DEFAULT_ENDPOINT = "https://translate-pa.googleapis.com/v1/translate?";

    private static final MediaType MEDIA_TYPE_FORM = MediaType.get("application/x-www-form-urlencoded");
    private static final String USER_AGENT =
            "GoogleTranslate/10.25.51.941482215.4-release (Linux; U; Android 16; Pixel 10 Pro)";
    private static final String APP_API_KEY = "AIzaSyB3hNT9hc3jh2EfvcW6Q7PcYg3F6pPlzso";
    private static final String ANDROID_PACKAGE = "com.google.android.apps.translate";
    private static final String ANDROID_CERT = "24bb24c05e47e0aefa68a58a766179d9b613a600";

    private static final byte[] TOKEN_HMAC_KEY = new byte[]{
            30, 99, 85, 13, -4, -80, -46, -45,
            93, -108, 25, 101, 7, -18, 49, 36,
            -5, -1, -127, -36, -22, -97, -98, 47,
            34, -45, -128, -89, 14, 109, 30, 101
    };

    private static final class Holder {
        static final GoogleFallbackProvider INSTANCE =
                new GoogleFallbackProvider(ChiyoHttpClient.defaultClient(), DEFAULT_ENDPOINT, new SecureRandom());
    }

    private final OkHttpClient httpClient;
    private final String endpoint;
    private final SecureRandom random;

    public GoogleFallbackProvider(OkHttpClient httpClient, String endpoint, SecureRandom random) {
        this.httpClient = httpClient != null ? httpClient : ChiyoHttpClient.defaultClient();
        this.endpoint = (endpoint != null && !endpoint.trim().isEmpty()) ? endpoint.trim() : DEFAULT_ENDPOINT;
        this.random = random != null ? random : new SecureRandom();
    }

    public static GoogleFallbackProvider getInstance() {
        return Holder.INSTANCE;
    }

    @Override
    public int getProviderId() {
        return TranslationProviderId.GOOGLE;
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
                GoogleFallbackProvider::handleHttpResponse,
                GoogleFallbackProvider::mapNetworkError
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
                GoogleFallbackProvider::handleHttpResponse,
                GoogleFallbackProvider::mapNetworkError,
                callback
        );
    }

    private Request buildHttpRequest(TranslationRequest request) throws TranslationException {
        String targetLang = TranslationLanguageNormalizer.toGoogleTarget(request.getTargetLanguage());
        if (targetLang.isEmpty() || TranslationLanguageNormalizer.AUTO.equals(targetLang)) {
            throw TranslationException.unsupportedLanguage(request.getTargetLanguage());
        }
        String sourceLang = TranslationLanguageNormalizer.toGoogleSource(request.getSourceLanguage());
        String text = request.getText();
        String requestToken = computeRequestToken(text, random.nextInt());

        String params = "query.source_language=" + sourceLang
                + "&query.target_language=" + targetLang
                + "&query.display_language=" + targetLang
                + "&params.client=at&data_types=16&data_types=1&data_types=10&data_types=21"
                + "&data_types=6&data_types=7&data_types=5&data_types=17&data_types=12"
                + "&data_types=8&data_types=26"
                + "&params.request_token=" + requestToken;

        boolean usePost = text.length() > 1200 && text.getBytes(StandardCharsets.UTF_8).length > 5000;
        String encodedQueryText = "query.text=" + URLEncoder.encode(text, StandardCharsets.UTF_8);

        String url = endpoint + (usePost ? params : (encodedQueryText + "&" + params));
        Request.Builder requestBuilder = new Request.Builder()
                .url(url)
                .header("user-agent", USER_AGENT)
                .header("x-goog-api-key", APP_API_KEY)
                .header("x-android-package", ANDROID_PACKAGE)
                .header("x-android-cert", ANDROID_CERT)
                .header("priority", "u=1, i");

        if (usePost) {
            requestBuilder
                    .header("x-http-method-override", "GET")
                    .post(RequestBody.create(encodedQueryText, MEDIA_TYPE_FORM));
        } else {
            requestBuilder.get();
        }
        return requestBuilder.build();
    }

    private static TranslationResult handleHttpResponse(int code, boolean successful, String bodyString)
            throws TranslationException {
        if (code == 429) {
            throw TranslationException.rateLimited("Google fallback endpoint rate limited (HTTP 429)", code);
        }
        if (!successful) {
            throw TranslationException.serviceUnavailable(
                    "Google fallback request failed (HTTP " + code + ")",
                    code,
                    false
            );
        }
        return parseResponse(bodyString);
    }

    private static TranslationException mapNetworkError(IOException e) {
        return TranslationException.networkError("Google fallback network error: " + e.getMessage(), e);
    }

    public static String computeRequestToken(String text, int initialSeed) throws TranslationException {
        int seed = initialSeed;
        byte[] bytes = (text != null ? text : "").getBytes(StandardCharsets.UTF_8);
        for (byte b : bytes) {
            seed += (b & 0xFF);
            seed += (seed << 10);
            seed ^= (seed >>> 6);
        }
        int mixed = seed + (seed << 3);
        mixed ^= (mixed >>> 11);

        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(TOKEN_HMAC_KEY, "HmacSHA256"));
            String seedUnsigned = toUnsignedDecimal(seed);
            byte[] digest = mac.doFinal(seedUnsigned.getBytes(StandardCharsets.US_ASCII));
            int le = ((digest[3] & 0xFF) << 24)
                    | ((digest[2] & 0xFF) << 16)
                    | ((digest[1] & 0xFF) << 8)
                    | (digest[0] & 0xFF);
            int xored = le ^ (mixed + (mixed << 15));
            int firstPart = (int) (Integer.toUnsignedLong(xored) % 1_000_000L);
            return toUnsignedDecimal(firstPart) + "." + toUnsignedDecimal(seed ^ firstPart);
        } catch (Exception e) {
            throw new TranslationException(
                    TranslationException.ErrorCode.UNKNOWN,
                    "Failed to compute Google fallback request token",
                    0,
                    false,
                    e
            );
        }
    }

    public static TranslationResult parseResponse(String body) throws TranslationException {
        if (body == null || body.trim().isEmpty()) {
            throw TranslationException.parseError("Google fallback returned an empty response", null);
        }
        try {
            JsonElement rootEl = JsonParser.parseString(body);
            if (!rootEl.isJsonObject()) {
                throw TranslationException.parseError("Google fallback response is not a JSON object", null);
            }
            JsonObject root = rootEl.getAsJsonObject();
            JsonElement translationEl = root.get("translation");
            if (translationEl != null && translationEl.isJsonPrimitive()) {
                JsonElement sourceEl = root.get("sourceLanguage");
                String detected = (sourceEl != null && sourceEl.isJsonPrimitive())
                        ? sourceEl.getAsString()
                        : null;
                return new TranslationResult(
                        translationEl.getAsString(),
                        detected,
                        TranslationProviderId.GOOGLE
                );
            }
            JsonElement errorEl = root.get("error");
            if (errorEl != null && errorEl.isJsonObject()) {
                JsonElement msgEl = errorEl.getAsJsonObject().get("message");
                if (msgEl != null && msgEl.isJsonPrimitive()) {
                    throw TranslationException.serviceUnavailable(msgEl.getAsString(), 0, false);
                }
            }
            throw TranslationException.parseError("Google fallback response missing translation field", null);
        } catch (TranslationException e) {
            throw e;
        } catch (Exception e) {
            throw TranslationException.parseError("Failed to parse Google fallback response: " + e.getMessage(), e);
        }
    }

    private static String toUnsignedDecimal(int value) {
        return Long.toString(Integer.toUnsignedLong(value), 10);
    }
}
