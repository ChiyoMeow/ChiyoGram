package io.github.chiyomeow.chiyogram.features.translator.providers;

import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import io.github.chiyomeow.chiyogram.features.translator.TranslationCancellationToken;
import io.github.chiyomeow.chiyogram.features.translator.TranslationException;
import io.github.chiyomeow.chiyogram.features.translator.TranslationProviderId;
import io.github.chiyomeow.chiyogram.features.translator.TranslationRequest;
import io.github.chiyomeow.chiyogram.features.translator.TranslationResult;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Offline pure-JVM unit tests for provider #5 ({@link MicrosoftBingProvider}), provider #6
 * ({@link MicrosoftCognitiveProvider} distinction), and provider #7 ({@link DeepLProvider}
 * official Free/Pro + {@link DeepLFreeProvider} fallback + error + cancellation semantics).
 */
public class MicrosoftAndDeepLProviderTest {

    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
    private static final MediaType HTML = MediaType.get("text/html; charset=utf-8");

    private static String readBody(Request request) throws IOException {
        if (request.body() == null) {
            return "";
        }
        Buffer buffer = new Buffer();
        request.body().writeTo(buffer);
        return buffer.readUtf8();
    }

    @Test
    public void bingProviderFetchesSessionTranslatesAndHandlesGenderDebias() throws Exception {
        List<Request> requests = new ArrayList<>();
        List<String> bodies = new ArrayList<>();
        AtomicLong clock = new AtomicLong(1_700_000_000_000L);

        OkHttpClient client = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    Request req = chain.request();
                    requests.add(req);
                    bodies.add(readBody(req));
                    if (req.url().encodedPath().equals("/translator")) {
                        String page = "<div data-iid=\"translator.5023\"></div>"
                                + "<script>IG:\"TESTIG123\";"
                                + "var params_AbusePreventionHelper = [1700000000000,\"tok-abc\",3600000];</script>";
                        return new Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .body(ResponseBody.create(page, HTML))
                                .build();
                    }
                    String body = bodies.get(bodies.size() - 1);
                    if (body.contains("isGenderDebiasViewPresent=true")) {
                        return new Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .header("Content-Type", "application/json")
                                .body(ResponseBody.create("{\"masculineTranslation\":\"el doctor\"}", JSON))
                                .build();
                    }
                    if (body.contains("text=doctor")) {
                        return new Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .header("Content-Type", "text/plain")
                                .header("isgenderdebiasedtranslation", "true")
                                .body(ResponseBody.create("gender-needed", MediaType.get("text/plain")))
                                .build();
                    }
                    return new Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .header("Content-Type", "application/json; charset=utf-8")
                            .body(ResponseBody.create(
                                    "[{\"detectedLanguage\":{\"language\":\"en\"},\"translations\":[{\"text\":\"你好\"}]}]",
                                    JSON
                            ))
                            .build();
                })
                .build();

        MicrosoftBingProvider.InMemorySessionStore store = new MicrosoftBingProvider.InMemorySessionStore();
        MicrosoftBingProvider bing = new MicrosoftBingProvider(client, store, clock::get);

        // First call fetches session config then translates with auto-detect + zh-Hans.
        TranslationResult r1 = bing.translate(TranslationRequest.of("hello", "auto", "zh-CN"));
        assertEquals("你好", r1.translatedText());
        assertEquals("en", r1.detectedSourceLanguage());
        assertEquals(TranslationProviderId.MICROSOFT, r1.providerId());
        assertEquals(2, requests.size());
        assertTrue(bodies.get(1).contains("fromLang=auto-detect"));
        assertTrue(bodies.get(1).contains("to=zh-Hans"));

        // Second call reuses cached session (no extra /translator fetch) and follows gender-debias header.
        TranslationResult r2 = bing.translate(TranslationRequest.of("doctor", "en", "es"));
        assertEquals("el doctor", r2.translatedText());
        assertEquals(4, requests.size()); // +2: initial ttranslatev3 + gender-debiased retry
        assertTrue(bodies.get(3).contains("isGenderDebiasViewPresent=true"));

        // Length cap (> 3000 chars) rejected before network.
        String tooLong = "a".repeat(MicrosoftBingProvider.MAX_TEXT_LENGTH + 1);
        try {
            bing.translate(TranslationRequest.of(tooLong, "auto", "en"));
            fail("Expected length error");
        } catch (TranslationException e) {
            assertTrue(e.getMessage().contains("3000"));
        }
        assertEquals(4, requests.size());
    }

    @Test
    public void bingProvider5AndCognitiveProvider6RemainDistinct() {
        assertEquals(TranslationProviderId.MICROSOFT, MicrosoftBingProvider.getInstance().getProviderId());
        assertEquals(TranslationProviderId.REAL_MICROSOFT, MicrosoftCognitiveProvider.getInstance().getProviderId());
        assertEquals("auto-detect", MicrosoftBingProvider.normalizeSourceLanguage("auto"));
        assertEquals("zh-Hans", MicrosoftBingProvider.normalizeTargetLanguage("zh-CN"));
        assertEquals("zh-Hant", MicrosoftBingProvider.normalizeTargetLanguage("zh-TW"));
        assertFalse(MicrosoftBingProvider.getInstance().supportsTargetLanguage("yue"));
        assertTrue(MicrosoftCognitiveProvider.getInstance().supportsTargetLanguage("yue"));
        assertEquals(null, io.github.chiyomeow.chiyogram.features.translator.TranslationLanguageNormalizer.toMicrosoftCognitiveSource("auto"));
    }

    @Test
    public void deepLProviderRoutesKeyedFreeProFallbackErrorsAndCancellation() throws Exception {
        List<Request> officialRequests = new ArrayList<>();
        List<String> officialBodies = new ArrayList<>();
        AtomicInteger freeFallbackCalls = new AtomicInteger(0);

        OkHttpClient officialClient = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    Request req = chain.request();
                    officialRequests.add(req);
                    officialBodies.add(readBody(req));
                    String auth = req.header("Authorization");
                    if ("DeepL-Auth-Key bad-key:fx".equals(auth)) {
                        return new Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(403)
                                .message("Forbidden")
                                .body(ResponseBody.create("{\"message\":\"Wrong auth\"}", JSON))
                                .build();
                    }
                    if ("DeepL-Auth-Key quota-key".equals(auth)) {
                        return new Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(456)
                                .message("Quota Exceeded")
                                .body(ResponseBody.create("", JSON))
                                .build();
                    }
                    if ("DeepL-Auth-Key rate-key".equals(auth)) {
                        return new Response.Builder()
                                .request(req)
                                .protocol(Protocol.HTTP_1_1)
                                .code(429)
                                .message("Too Many Requests")
                                .body(ResponseBody.create("", JSON))
                                .build();
                    }
                    return new Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(ResponseBody.create(
                                    "{\"translations\":[{\"detected_source_language\":\"EN\",\"text\":\"<b>你好</b>\"}]}",
                                    JSON
                            ))
                            .build();
                })
                .build();

        OkHttpClient freeClient = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    freeFallbackCalls.incrementAndGet();
                    return new Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(ResponseBody.create(
                                    "{\"translations\":[{\"detected_source_language\":\"en\",\"text\":\"免费译文\"}]}",
                                    JSON
                            ))
                            .build();
                })
                .build();
        DeepLFreeProvider freeProvider = new DeepLFreeProvider(freeClient, DeepLFreeProvider.DEFAULT_ENDPOINT);

        // 1) Empty key -> delegates to DeepLFreeProvider
        DeepLProvider noKeyDeepL = new DeepLProvider(officialClient, freeProvider, () -> "  ",
                DeepLProvider.FREE_API_ENDPOINT, DeepLProvider.PRO_API_ENDPOINT);
        TranslationResult freeRes = noKeyDeepL.translate(TranslationRequest.of("hello", "auto", "zh-CN"));
        assertEquals("免费译文", freeRes.translatedText());
        assertEquals(1, freeFallbackCalls.get());
        assertEquals(0, officialRequests.size());

        // 2) :fx key -> api-free.deepl.com with tag_handling=html and ZH-HANS
        DeepLProvider fxDeepL = new DeepLProvider(officialClient, freeProvider, () -> "my-key:fx",
                DeepLProvider.FREE_API_ENDPOINT, DeepLProvider.PRO_API_ENDPOINT);
        TranslationResult fxRes = fxDeepL.translate(new TranslationRequest("<b>Hi</b>", "auto", "zh-CN", true, null));
        assertEquals("<b>你好</b>", fxRes.translatedText());
        assertEquals("https://api-free.deepl.com/v2/translate", officialRequests.get(0).url().toString());
        assertEquals("DeepL-Auth-Key my-key:fx", officialRequests.get(0).header("Authorization"));
        assertTrue(officialBodies.get(0).contains("target_lang=ZH-HANS"));
        assertTrue(officialBodies.get(0).contains("tag_handling=html"));

        // 3) Pro key (without :fx) -> api.deepl.com with ZH-HANT and explicit source_lang
        DeepLProvider proDeepL = new DeepLProvider(officialClient, freeProvider, () -> "pro-key-123",
                DeepLProvider.FREE_API_ENDPOINT, DeepLProvider.PRO_API_ENDPOINT);
        proDeepL.translate(new TranslationRequest("Hi", "en", "zh-TW", false, null));
        assertEquals("https://api.deepl.com/v2/translate", officialRequests.get(1).url().toString());
        assertTrue(officialBodies.get(1).contains("target_lang=ZH-HANT"));
        assertTrue(officialBodies.get(1).contains("source_lang=en"));

        // 4) 403 / 456 / 429 never fall back to free provider
        DeepLProvider badKey = new DeepLProvider(officialClient, freeProvider, () -> "bad-key:fx",
                DeepLProvider.FREE_API_ENDPOINT, DeepLProvider.PRO_API_ENDPOINT);
        try {
            badKey.translate(TranslationRequest.of("hi", "auto", "en"));
            fail("Expected 403");
        } catch (TranslationException e) {
            assertEquals(TranslationException.ErrorCode.INVALID_API_KEY, e.getErrorCode());
            assertTrue(e.isTerminal());
            assertTrue(e.shouldPromptApiKey());
        }
        assertEquals(1, freeFallbackCalls.get());

        DeepLProvider quotaKey = new DeepLProvider(officialClient, freeProvider, () -> "quota-key",
                DeepLProvider.FREE_API_ENDPOINT, DeepLProvider.PRO_API_ENDPOINT);
        try {
            quotaKey.translate(TranslationRequest.of("hi", "auto", "en"));
            fail("Expected 456");
        } catch (TranslationException e) {
            assertEquals(456, e.getHttpStatusCode());
            assertTrue(e.isTerminal());
        }

        DeepLProvider rateKey = new DeepLProvider(officialClient, freeProvider, () -> "rate-key",
                DeepLProvider.FREE_API_ENDPOINT, DeepLProvider.PRO_API_ENDPOINT);
        try {
            rateKey.translate(TranslationRequest.of("hi", "auto", "en"));
            fail("Expected 429");
        } catch (TranslationException e) {
            assertEquals(TranslationException.ErrorCode.RATE_LIMITED, e.getErrorCode());
        }

        // 5) Cancelled token aborts before network
        TranslationCancellationToken cancelled = new TranslationCancellationToken();
        cancelled.cancel();
        int requestsBeforeCancel = officialRequests.size();
        try {
            proDeepL.translate(new TranslationRequest("hi", "auto", "en", false, cancelled));
            fail("Expected cancellation");
        } catch (TranslationException e) {
            assertTrue(e.isCancelled());
        }
        assertEquals(requestsBeforeCancel, officialRequests.size());
    }
}
