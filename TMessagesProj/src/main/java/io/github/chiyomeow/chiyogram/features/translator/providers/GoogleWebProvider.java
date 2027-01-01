package io.github.chiyomeow.chiyogram.features.translator.providers;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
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
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;

/**
 * Pure-Java replacement for legacy {@code GoogleTranslator.kt} (experimental Google GTX path).
 *
 * <p>Falls back strictly once to leaf {@link GoogleFallbackProvider} on transient/HTTP/parse
 * failures, and NEVER falls back when cancelled or when the target language is unsupported.
 */
public final class GoogleWebProvider implements TranslationEngine {

    public static final String DEFAULT_HOST = "translate-pa.googleapis.com";
    private static final String GTX_PUBLIC_CLIENT_KEY = "AIzaSyDLEeFI5OtFBwYBIoK_jj5m32rZK5CkCXA";
    private static final String USER_AGENT =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36";
    private static final Pattern MULTI_NEWLINE = Pattern.compile("\n+");

    private static final Set<String> SUPPORTED_TARGET_LANGUAGES = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "aa", "ab", "ace", "ach", "af", "ak", "alz", "am", "ar", "as", "av", "awa", "ay", "az",
            "ba", "bal", "ban", "bbc", "bci", "be", "bem", "ber", "ber-latn", "bew", "bg", "bho",
            "bik", "bm", "bm-nkoo", "bn", "bo", "br", "bs", "bts", "btx", "bua", "ca", "ce",
            "ceb", "cgg", "ch", "chk", "chm", "ckb", "cnh", "co", "crh", "crh-latn", "crs", "cs",
            "cv", "cy", "da", "de", "din", "doi", "dov", "dv", "dyu", "dz", "ee", "el", "en",
            "eo", "es", "et", "eu", "fa", "fa-af", "ff", "fi", "fj", "fo", "fon", "fr", "fr-ca",
            "fur", "fy", "ga", "gaa", "gd", "gl", "gn", "gom", "gu", "gv", "ha", "haw", "hi",
            "hil", "hmn", "hr", "hrx", "ht", "hu", "hy", "iba", "id", "ig", "ilo", "is", "it",
            "iu", "iu-latn", "iw", "ja", "jam", "jw", "ka", "kac", "kek", "kg", "kha", "kk",
            "kl", "km", "kn", "ko", "kr", "kri", "ktu", "ku", "kv", "ky", "la", "lb", "lg",
            "li", "lij", "lmo", "ln", "lo", "lt", "ltg", "lua", "luo", "lus", "lv", "mad", "mai",
            "mak", "mam", "mfe", "mg", "mh", "mi", "min", "mk", "ml", "mn", "mni-mtei", "mr",
            "ms", "ms-arab", "mt", "mwr", "my", "ndc-zw", "ne", "new", "nhe", "nl", "no", "nr",
            "nso", "nus", "ny", "oc", "om", "or", "os", "pa", "pa-arab", "pag", "pam", "pap",
            "pl", "ps", "pt", "pt-pt", "qu", "rn", "ro", "rom", "ru", "rw", "sa", "sah", "sat",
            "sat-latn", "scn", "sd", "se", "sg", "shn", "si", "sk", "sl", "sm", "sn", "so",
            "sq", "sr", "ss", "st", "su", "sus", "sv", "sw", "szl", "ta", "tcy", "te", "tet",
            "tg", "th", "ti", "tiv", "tk", "tl", "tn", "to", "tpi", "tr", "trp", "ts", "tt",
            "tum", "ty", "tyv", "udm", "ug", "uk", "ur", "uz", "ve", "vec", "vi", "war", "wo",
            "xh", "yi", "yo", "yua", "yue", "zap", "zh", "zh-cn", "zh-tw", "zu"
    )));

    private static final class Holder {
        static final GoogleWebProvider INSTANCE = new GoogleWebProvider(
                ChiyoHttpClient.defaultClient(),
                DEFAULT_HOST,
                GoogleFallbackProvider.getInstance()
        );
    }

    private final OkHttpClient httpClient;
    private final String host;
    private final TranslationEngine terminalFallback;

    public GoogleWebProvider(
            OkHttpClient httpClient,
            String host,
            TranslationEngine terminalFallback
    ) {
        this.httpClient = httpClient != null ? httpClient : ChiyoHttpClient.defaultClient();
        this.host = (host != null && !host.trim().isEmpty()) ? host.trim() : DEFAULT_HOST;
        this.terminalFallback = terminalFallback != null ? terminalFallback : GoogleFallbackProvider.getInstance();
    }

    public static GoogleWebProvider getInstance() {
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
        TranslationCancellationToken token = request.getCancellationToken();
        token.throwIfCancelled();
        if (!supportsTargetLanguage(request.getTargetLanguage())) {
            throw TranslationException.unsupportedLanguage(request.getTargetLanguage());
        }

        try {
            return ProviderHttpExecutor.executeSync(
                    httpClient,
                    token,
                    () -> buildHttpRequest(request),
                    (code, ok, body) -> handleHttpResponse(request, code, ok, body),
                    GoogleWebProvider::mapNetworkError
            );
        } catch (TranslationException e) {
            if (token.isCancelled() || e.isCancelled() || e.isTerminal()) {
                throw e;
            }
            return terminalFallback.translate(request);
        }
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

        ProviderHttpExecutor.executeAsync(
                httpClient,
                token,
                () -> buildHttpRequest(request),
                (code, ok, body) -> handleHttpResponse(request, code, ok, body),
                GoogleWebProvider::mapNetworkError,
                new TranslationCallback() {
                    @Override
                    public void onSuccess(TranslationResult result) {
                        guarded.onSuccess(result);
                    }

                    @Override
                    public void onError(TranslationException error) {
                        if (token.isCancelled() || error == null || error.isCancelled() || error.isTerminal()) {
                            guarded.onError(error);
                            return;
                        }
                        terminalFallback.translateAsync(request, guarded);
                    }
                }
        );
    }

    private Request buildHttpRequest(TranslationRequest request) {
        String from = request.getSourceLanguage();
        String sourceParam = (from == null || from.isEmpty() || TranslationLanguageNormalizer.AUTO.equalsIgnoreCase(from))
                ? TranslationLanguageNormalizer.AUTO
                : from;
        HttpUrl url = new HttpUrl.Builder()
                .scheme("https")
                .host(host)
                .addPathSegments("v1/translate")
                .addQueryParameter("params.client", "gtx")
                .addQueryParameter("query.source_language", sourceParam)
                .addQueryParameter("query.target_language", request.getTargetLanguage())
                .addQueryParameter("query.display_language", "en-US")
                .addQueryParameter("data_types", "TRANSLATION")
                .addQueryParameter("key", GTX_PUBLIC_CLIENT_KEY)
                .addQueryParameter("query.text", request.getText())
                .build();

        return new Request.Builder()
                .url(url)
                .get()
                .header("Accept", "*/*")
                .header("Accept-Language", "en-US,en;q=0.9")
                .header("User-Agent", USER_AGENT)
                .build();
    }

    private static TranslationResult handleHttpResponse(
            TranslationRequest request,
            int code,
            boolean successful,
            String body
    ) throws TranslationException {
        if (code == 429) {
            throw TranslationException.rateLimited("Google GTX API rate limited (HTTP 429)", code);
        }
        if (!successful) {
            throw TranslationException.serviceUnavailable("HTTP " + code, code, false);
        }
        try {
            JsonObject json = JsonParser.parseString(body).getAsJsonObject();
            JsonElement translationEl = json.get("translation");
            if (translationEl == null || !translationEl.isJsonPrimitive()) {
                throw TranslationException.parseError("Google API response missing 'translation' field", null);
            }
            String translated = translationEl.getAsString();
            if (request.getTargetLanguage().toLowerCase(Locale.ROOT).startsWith("zh")) {
                translated = fixChineseNewlines(request.getText(), translated);
            }
            JsonElement sourceEl = json.get("sourceLanguage");
            String detected = (sourceEl != null && sourceEl.isJsonPrimitive()) ? sourceEl.getAsString() : null;
            return new TranslationResult(translated, detected, TranslationProviderId.GOOGLE);
        } catch (TranslationException e) {
            throw e;
        } catch (Exception e) {
            throw TranslationException.parseError("Google API response parsing failed: " + e.getMessage(), e);
        }
    }

    private static TranslationException mapNetworkError(IOException e) {
        return TranslationException.networkError("Google API request failed due to network issue: " + e.getMessage(), e);
    }

    /**
     * Fixes Google GTX bug for Chinese where single {@code \n} becomes {@code \n\n} by replaying
     * the original text's consecutive newline break counts onto the translated segments.
     */
    public static String fixChineseNewlines(String original, String translated) {
        if (original == null || translated == null) {
            return translated != null ? translated : "";
        }
        List<Integer> originalPattern = new ArrayList<>();
        int i = 0;
        while (i < original.length()) {
            if (original.charAt(i) == '\n') {
                int count = 0;
                while (i < original.length() && original.charAt(i) == '\n') {
                    count++;
                    i++;
                }
                originalPattern.add(count);
            } else {
                i++;
            }
        }
        if (originalPattern.isEmpty()) {
            return translated;
        }
        String[] parts = MULTI_NEWLINE.split(translated, -1);
        if (parts.length <= 1) {
            return translated;
        }
        StringBuilder result = new StringBuilder(translated.length());
        for (int j = 0; j < parts.length; j++) {
            result.append(parts[j]);
            if (j < parts.length - 1 && j < originalPattern.size()) {
                int newlines = originalPattern.get(j);
                for (int k = 0; k < newlines; k++) {
                    result.append('\n');
                }
            }
        }
        return result.toString();
    }
}
