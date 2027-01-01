package io.github.chiyomeow.chiyogram.features.translator.providers;

import android.content.Context;
import android.content.SharedPreferences;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.telegram.messenger.ApplicationLoader;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.github.chiyomeow.chiyogram.core.network.ChiyoHttpClient;
import io.github.chiyomeow.chiyogram.features.translator.TranslationCallback;
import io.github.chiyomeow.chiyogram.features.translator.TranslationCancellationToken;
import io.github.chiyomeow.chiyogram.features.translator.TranslationEngine;
import io.github.chiyomeow.chiyogram.features.translator.TranslationException;
import io.github.chiyomeow.chiyogram.features.translator.TranslationLanguageNormalizer;
import io.github.chiyomeow.chiyogram.features.translator.TranslationProviderId;
import io.github.chiyomeow.chiyogram.features.translator.TranslationRequest;
import io.github.chiyomeow.chiyogram.features.translator.TranslationResult;
import okhttp3.Call;
import okhttp3.FormBody;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Pure-Java replacement for legacy {@code MicrosoftTranslator.kt} + {@code BingTranslatorRaw.java}
 * backing provider #5 ({@link TranslationProviderId#MICROSOFT}).
 *
 * <p>Kept strictly separate from provider #6 ({@link MicrosoftCognitiveProvider}) because provider
 * #5 uses Bing's web session protocol, {@code auto-detect} source marker, {@code zh-Hans}/{@code zh-Hant}
 * target codes, and a 3,000-character length cap. Never logs Bing tokens, keys, or chat text.
 */
public final class MicrosoftBingProvider implements TranslationEngine {

    public static final String PREF_NAME = "bing_translator_config";
    public static final String DEFAULT_HOST = "www.bing.com";
    public static final int MAX_TEXT_LENGTH = 3000;

    private static final String USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/150.0.0.0 Safari/537.36 Edg/151.0.4129.59";

    private static final Pattern PATTERN_IG = Pattern.compile("IG:\\s*\"([^\"]+)\"");
    private static final Pattern PATTERN_IID = Pattern.compile("data-iid=\"([^\"]+)\"");
    private static final Pattern PATTERN_ABUSE_PARAMS =
            Pattern.compile("params_AbusePreventionHelper\\s*=\\s*(\\[[^\\]]+\\])");

    private static final Set<String> SUPPORTED_TARGET_LANGUAGES = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "af", "sq", "am", "ar", "hy", "az", "bn", "bs", "bg", "ca", "zh-hans", "zh-hant",
            "hr", "cs", "da", "prs", "nl", "en", "et", "fil", "fi", "fr", "de", "el", "gu",
            "ht", "he", "hi", "hu", "is", "id", "iu", "ga", "it", "ja", "kn", "kk", "km",
            "ko", "ku", "lo", "lv", "lt", "mg", "ms", "ml", "mt", "mr", "my", "mi", "ne",
            "nb", "or", "ps", "fa", "pl", "pt", "pt-pt", "pa", "ro", "ru", "sm", "sr-cyrl",
            "sr-latn", "sk", "sl", "es", "sw", "sv", "ta", "te", "th", "to", "tr", "uk",
            "ur", "vi", "cy"
    )));

    public record BingSession(
            String host,
            String ig,
            String iid,
            String key,
            String token,
            long tokenTs,
            long tokenExpiryInterval
    ) {
        public boolean isPopulated() {
            return ig != null && !ig.isEmpty()
                    && iid != null && !iid.isEmpty()
                    && key != null && !key.isEmpty()
                    && token != null && !token.isEmpty();
        }

        public boolean isExpired(long nowMillis) {
            return !isPopulated() || (nowMillis - tokenTs) > tokenExpiryInterval;
        }
    }

    public interface BingSessionStore {
        BingSession load();

        void save(BingSession session);
    }

    private static final class Holder {
        static final MicrosoftBingProvider INSTANCE = new MicrosoftBingProvider(
                ChiyoHttpClient.defaultClient(),
                new SharedPrefsSessionStore(),
                System::currentTimeMillis
        );
    }

    private final OkHttpClient httpClient;
    private final BingSessionStore sessionStore;
    private final LongSupplier clock;
    private final AtomicInteger sfxCounter = new AtomicInteger(0);
    private final Object sessionLock = new Object();
    private volatile BingSession cachedSession;

    public MicrosoftBingProvider(
            OkHttpClient httpClient,
            BingSessionStore sessionStore,
            LongSupplier clock
    ) {
        this.httpClient = httpClient != null ? httpClient : ChiyoHttpClient.defaultClient();
        this.sessionStore = sessionStore != null ? sessionStore : new InMemorySessionStore();
        this.clock = clock != null ? clock : System::currentTimeMillis;
    }

    public static MicrosoftBingProvider getInstance() {
        return Holder.INSTANCE;
    }

    @Override
    public int getProviderId() {
        return TranslationProviderId.MICROSOFT;
    }

    public static String normalizeSourceLanguage(String from) {
        if (from == null || from.trim().isEmpty() || TranslationLanguageNormalizer.AUTO.equalsIgnoreCase(from.trim())) {
            return "auto-detect";
        }
        return from.trim();
    }

    public static String normalizeTargetLanguage(String to) {
        if (to == null) {
            return "";
        }
        String trimmed = to.trim();
        if (trimmed.equalsIgnoreCase("zh")
                || trimmed.equalsIgnoreCase("zh-CN")
                || trimmed.equalsIgnoreCase("zh-Hans")) {
            return "zh-Hans";
        }
        if (trimmed.equalsIgnoreCase("zh-TW")
                || trimmed.equalsIgnoreCase("zh-HK")
                || trimmed.equalsIgnoreCase("zh-Hant")) {
            return "zh-Hant";
        }
        return trimmed;
    }

    @Override
    public boolean supportsTargetLanguage(String canonicalTargetLang) {
        String normalized = normalizeTargetLanguage(canonicalTargetLang);
        return !normalized.isEmpty() && SUPPORTED_TARGET_LANGUAGES.contains(normalized.toLowerCase(Locale.ROOT));
    }

    @Override
    public TranslationResult translate(TranslationRequest request) throws TranslationException {
        if (request == null) {
            throw new TranslationException(TranslationException.ErrorCode.UNKNOWN, "Translation request must not be null");
        }
        TranslationCancellationToken token = request.getCancellationToken();
        token.throwIfCancelled();

        String fromLang = normalizeSourceLanguage(request.getSourceLanguage());
        String toLang = normalizeTargetLanguage(request.getTargetLanguage());
        if (!supportsTargetLanguage(toLang)) {
            throw TranslationException.unsupportedLanguage(request.getTargetLanguage());
        }
        String text = request.getText();
        if (text.length() > MAX_TEXT_LENGTH) {
            throw new TranslationException(
                    TranslationException.ErrorCode.UNKNOWN,
                    "Text length exceeds the limit of " + MAX_TEXT_LENGTH + " characters. text length: " + text.length()
            );
        }

        BingSession session = ensureValidSession(token);
        token.throwIfCancelled();
        return performTranslation(session, fromLang, toLang, text, token);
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
        httpClient.dispatcher().executorService().execute(() -> {
            if (token.isCancelled()) {
                return;
            }
            try {
                TranslationResult result = translate(request);
                guarded.onSuccess(result);
            } catch (TranslationException e) {
                if (e.isCancelled()) {
                    token.cancel();
                } else if (!token.isCancelled()) {
                    guarded.onError(e);
                }
            } catch (Throwable t) {
                if (!token.isCancelled()) {
                    guarded.onError(new TranslationException(
                            TranslationException.ErrorCode.UNKNOWN,
                            t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName(),
                            0,
                            false,
                            t
                    ));
                }
            }
        });
    }

    private BingSession ensureValidSession(TranslationCancellationToken token) throws TranslationException {
        long now = clock.getAsLong();
        BingSession session = cachedSession;
        if (session != null && !session.isExpired(now)) {
            return session;
        }
        synchronized (sessionLock) {
            token.throwIfCancelled();
            now = clock.getAsLong();
            session = cachedSession;
            if (session == null) {
                session = sessionStore.load();
                cachedSession = session;
            }
            if (session != null && !session.isExpired(now)) {
                return session;
            }
            String seedHost = (session != null && session.host() != null && !session.host().trim().isEmpty())
                    ? session.host().trim()
                    : DEFAULT_HOST;
            BingSession fresh = fetchSessionConfig(seedHost, token);
            cachedSession = fresh;
            sfxCounter.set(0);
            sessionStore.save(fresh);
            return fresh;
        }
    }

    private BingSession fetchSessionConfig(String seedHost, TranslationCancellationToken token)
            throws TranslationException {
        token.throwIfCancelled();
        Request request = new Request.Builder()
                .url(translatorPageUrl(seedHost))
                .header("User-Agent", USER_AGENT)
                .get()
                .build();
        Call call = httpClient.newCall(request);
        token.registerOnCancel(call::cancel);
        token.throwIfCancelled();

        try (Response response = call.execute()) {
            token.throwIfCancelled();
            ResponseBody bodyObj = response.body();
            String body = bodyObj != null ? bodyObj.string() : "";
            token.throwIfCancelled();
            if (!response.isSuccessful()) {
                if (response.code() == 429) {
                    throw TranslationException.rateLimited("Bing translator rate limited (HTTP 429)", 429);
                }
                throw TranslationException.serviceUnavailable(
                        "Failed to fetch Bing config: HTTP " + response.code(),
                        response.code(),
                        false
                );
            }
            String resolvedHost = response.request().url().host();
            String ig = extractGroup(body, PATTERN_IG);
            String iid = extractGroup(body, PATTERN_IID);
            String paramsRaw = extractGroup(body, PATTERN_ABUSE_PARAMS);
            JsonArray values = JsonParser.parseString(paramsRaw).getAsJsonArray();
            if (values.size() < 3) {
                throw TranslationException.parseError("Bing abuse prevention payload is incomplete", null);
            }
            String key = values.get(0).getAsString();
            String bingToken = values.get(1).getAsString();
            long tokenTs = Long.parseLong(key);
            long expiry = values.get(2).getAsLong();
            return new BingSession(resolvedHost, ig, iid, key, bingToken, tokenTs, expiry);
        } catch (TranslationException e) {
            throw e;
        } catch (IOException e) {
            if (token.isCancelled()) {
                throw TranslationException.cancelled();
            }
            throw TranslationException.networkError("Bing config fetch failed: " + e.getMessage(), e);
        } catch (Exception e) {
            throw TranslationException.parseError("Failed to parse Bing config: " + e.getMessage(), e);
        }
    }

    private TranslationResult performTranslation(
            BingSession session,
            String fromLang,
            String toLang,
            String text,
            TranslationCancellationToken token
    ) throws TranslationException {
        HttpUrl url = new HttpUrl.Builder()
                .scheme("https")
                .host(session.host())
                .addPathSegment("ttranslatev3")
                .addQueryParameter("isVertical", "1")
                .addQueryParameter("IG", session.ig())
                .addQueryParameter("IID", session.iid())
                .addQueryParameter("SFX", String.valueOf(sfxCounter.incrementAndGet()))
                .addQueryParameter("ref", "TThis")
                .addQueryParameter("edgepdftranslator", "1")
                .build();

        FormBody.Builder formBuilder = new FormBody.Builder()
                .add("fromLang", fromLang)
                .add("to", toLang)
                .add("text", text)
                .add("token", session.token())
                .add("key", session.key())
                .add("tryFetchingGenderDebiasedTranslations", "true");

        Request request = new Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Referer", translatorPageUrl(session.host()))
                .post(formBuilder.build())
                .build();

        Call call = httpClient.newCall(request);
        token.registerOnCancel(call::cancel);
        token.throwIfCancelled();

        try (Response response = call.execute()) {
            token.throwIfCancelled();
            ResponseBody bodyObj = response.body();
            String body = bodyObj != null ? bodyObj.string() : "";
            token.throwIfCancelled();
            if (!response.isSuccessful()) {
                if (response.code() == 429) {
                    throw TranslationException.rateLimited("Bing translation rate limited (HTTP 429)", 429);
                }
                throw TranslationException.serviceUnavailable(
                        "Bing translation failed: HTTP " + response.code(),
                        response.code(),
                        false
                );
            }
            String contentType = response.header("Content-Type");
            if (contentType != null && contentType.toLowerCase(Locale.ROOT).startsWith("application/json")) {
                return parseStandardResponse(body);
            }
            if (response.header("isgenderdebiasedtranslation") != null) {
                formBuilder.add("isGenderDebiasViewPresent", "true");
                return performGenderDebiasedTranslation(session.host(), url, formBuilder.build(), token);
            }
            throw TranslationException.parseError("Unexpected Bing translation response format", null);
        } catch (TranslationException e) {
            throw e;
        } catch (IOException e) {
            if (token.isCancelled()) {
                throw TranslationException.cancelled();
            }
            throw TranslationException.networkError("Bing translation network error: " + e.getMessage(), e);
        }
    }

    private TranslationResult performGenderDebiasedTranslation(
            String host,
            HttpUrl url,
            FormBody body,
            TranslationCancellationToken token
    ) throws TranslationException {
        Request request = new Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Referer", translatorPageUrl(host))
                .post(body)
                .build();
        Call call = httpClient.newCall(request);
        token.registerOnCancel(call::cancel);
        token.throwIfCancelled();

        try (Response response = call.execute()) {
            token.throwIfCancelled();
            ResponseBody bodyObj = response.body();
            String responseBody = bodyObj != null ? bodyObj.string() : "";
            token.throwIfCancelled();
            if (!response.isSuccessful()) {
                throw TranslationException.serviceUnavailable(
                        "Bing gender-debiased translation failed: HTTP " + response.code(),
                        response.code(),
                        false
                );
            }
            JsonObject obj = JsonParser.parseString(responseBody).getAsJsonObject();
            JsonElement textEl = obj.get("masculineTranslation");
            if (textEl == null || !textEl.isJsonPrimitive()) {
                throw TranslationException.parseError("Bing gender-debiased response missing masculineTranslation", null);
            }
            return new TranslationResult(textEl.getAsString(), null, TranslationProviderId.MICROSOFT);
        } catch (TranslationException e) {
            throw e;
        } catch (IOException e) {
            if (token.isCancelled()) {
                throw TranslationException.cancelled();
            }
            throw TranslationException.networkError("Bing gender-debiased network error: " + e.getMessage(), e);
        } catch (Exception e) {
            throw TranslationException.parseError("Failed to parse Bing gender-debiased response", e);
        }
    }

    static TranslationResult parseStandardResponse(String jsonResponse) throws TranslationException {
        if (jsonResponse == null || jsonResponse.trim().isEmpty()) {
            throw TranslationException.parseError("Bing returned an empty response", null);
        }
        try {
            JsonArray root = JsonParser.parseString(jsonResponse).getAsJsonArray();
            if (root.isEmpty() || !root.get(0).isJsonObject()) {
                throw TranslationException.parseError("Bing response array is empty", null);
            }
            JsonObject first = root.get(0).getAsJsonObject();
            String detected = null;
            JsonElement detectedEl = first.get("detectedLanguage");
            if (detectedEl != null && detectedEl.isJsonObject()) {
                JsonElement langEl = detectedEl.getAsJsonObject().get("language");
                if (langEl != null && langEl.isJsonPrimitive()) {
                    detected = langEl.getAsString();
                }
            }
            JsonArray translations = first.getAsJsonArray("translations");
            if (translations == null || translations.isEmpty() || !translations.get(0).isJsonObject()) {
                throw TranslationException.parseError("Bing response missing translations array", null);
            }
            JsonElement textEl = translations.get(0).getAsJsonObject().get("text");
            if (textEl == null || !textEl.isJsonPrimitive()) {
                throw TranslationException.parseError("Bing response missing translated text", null);
            }
            return new TranslationResult(textEl.getAsString(), detected, TranslationProviderId.MICROSOFT);
        } catch (TranslationException e) {
            throw e;
        } catch (Exception e) {
            throw TranslationException.parseError("Failed to parse Bing translation response: " + e.getMessage(), e);
        }
    }

    private static String extractGroup(String text, Pattern pattern) throws TranslationException {
        Matcher matcher = pattern.matcher(text);
        if (matcher.find()) {
            return matcher.group(1);
        }
        throw TranslationException.parseError("Failed to extract Bing config value", null);
    }

    private static String translatorPageUrl(String host) {
        return "https://" + host + "/translator";
    }

    public static final class InMemorySessionStore implements BingSessionStore {
        private volatile BingSession session;

        @Override
        public BingSession load() {
            return session;
        }

        @Override
        public void save(BingSession session) {
            this.session = session;
        }
    }

    private static final class SharedPrefsSessionStore implements BingSessionStore {
        @Override
        public BingSession load() {
            try {
                if (ApplicationLoader.applicationContext == null) {
                    return null;
                }
                SharedPreferences prefs = ApplicationLoader.applicationContext
                        .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
                return new BingSession(
                        prefs.getString("host", DEFAULT_HOST),
                        prefs.getString("ig", null),
                        prefs.getString("iid", null),
                        prefs.getString("key", null),
                        prefs.getString("token", null),
                        prefs.getLong("tokenTs", 0L),
                        prefs.getLong("tokenExpiryInterval", 0L)
                );
            } catch (Throwable ignore) {
                return null;
            }
        }

        @Override
        public void save(BingSession session) {
            if (session == null) {
                return;
            }
            try {
                if (ApplicationLoader.applicationContext == null) {
                    return;
                }
                ApplicationLoader.applicationContext
                        .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                        .edit()
                        .putString("host", session.host())
                        .putString("ig", session.ig())
                        .putString("iid", session.iid())
                        .putString("key", session.key())
                        .putString("token", session.token())
                        .putLong("tokenTs", session.tokenTs())
                        .putLong("tokenExpiryInterval", session.tokenExpiryInterval())
                        .apply();
            } catch (Throwable ignore) {
            }
        }
    }
}
