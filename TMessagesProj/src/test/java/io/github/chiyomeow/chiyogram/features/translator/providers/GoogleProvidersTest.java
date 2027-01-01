package io.github.chiyomeow.chiyogram.features.translator.providers;

import org.junit.Test;

import java.io.IOException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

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
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Offline pure-JVM unit tests for Google provider #1 routing ({@link GoogleProvider}),
 * experimental GTX + leaf fallback ({@link GoogleWebProvider}), Cloud v2 ({@link GoogleCloudProvider}),
 * standard App endpoint ({@link GoogleAppProvider}), Chinese newline repair, and URL encoding.
 */
public class GoogleProvidersTest {

    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

    private static String readBody(Request request) throws IOException {
        if (request.body() == null) {
            return "";
        }
        Buffer buffer = new Buffer();
        request.body().writeTo(buffer);
        return buffer.readUtf8();
    }

    @Test
    public void googleProviderPriorityIsExpThenCloudThenStandardApp() throws Exception {
        AtomicBoolean expEnabled = new AtomicBoolean(true);
        AtomicReference<String> cloudKey = new AtomicReference<>("cloud-key-1");
        List<String> routeHits = new ArrayList<>();

        OkHttpClient webClient = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    routeHits.add("web");
                    return new Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(ResponseBody.create("{\"translation\":\"行1\\n\\n行2\\n\\n行3\"}", JSON))
                            .build();
                })
                .build();
        OkHttpClient cloudClient = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    routeHits.add("cloud:" + readBody(chain.request()));
                    return new Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(ResponseBody.create("{\"data\":{\"translations\":[{\"translatedText\":\"云翻译\"}]}}", JSON))
                            .build();
                })
                .build();
        OkHttpClient appClient = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    routeHits.add("app:" + chain.request().url().toString());
                    return new Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(ResponseBody.create(
                                    "{\"sentences\":[{\"trans\":\"第一句\"},{\"trans\":\"第二句\"}],\"src\":\"en\"}",
                                    JSON
                            ))
                            .build();
                })
                .build();
        AtomicInteger fallbackHits = new AtomicInteger(0);
        GoogleFallbackProvider leafFallback = new GoogleFallbackProvider(
                new OkHttpClient.Builder()
                        .addInterceptor(chain -> {
                            fallbackHits.incrementAndGet();
                            return new Response.Builder()
                                    .request(chain.request())
                                    .protocol(Protocol.HTTP_1_1)
                                    .code(200)
                                    .message("OK")
                                    .body(ResponseBody.create("{\"translation\":\"兜底结果\"}", JSON))
                                    .build();
                        })
                        .build(),
                GoogleFallbackProvider.DEFAULT_ENDPOINT,
                new SecureRandom()
        );

        GoogleProvider provider = new GoogleProvider(
                expEnabled::get,
                cloudKey::get,
                new GoogleWebProvider(webClient, GoogleWebProvider.DEFAULT_HOST, leafFallback),
                new GoogleCloudProvider(cloudClient, GoogleCloudProvider.DEFAULT_ENDPOINT, cloudKey::get),
                new GoogleAppProvider(appClient, GoogleAppProvider.DEFAULT_BASE_URL)
        );

        // 1) Exp=true wins even when Cloud key is configured, and repairs Chinese double-newlines!
        TranslationResult r1 = provider.translate(TranslationRequest.of("a\nb\n\nc", "auto", "zh-CN"));
        assertEquals("行1\n行2\n\n行3", r1.translatedText());
        assertEquals(TranslationProviderId.GOOGLE, r1.providerId());
        assertEquals("web", routeHits.get(0));
        assertEquals(0, fallbackHits.get());

        // 2) Exp=false + Cloud key present -> routes to Cloud v2
        expEnabled.set(false);
        TranslationResult r2 = provider.translate(TranslationRequest.of("hello", "en", "zh-CN"));
        assertEquals("云翻译", r2.translatedText());
        assertTrue(routeHits.get(1).startsWith("cloud:"));
        assertTrue(routeHits.get(1).contains("key=cloud-key-1"));
        assertTrue(routeHits.get(1).contains("source=en"));

        // 3) Exp=false + empty Cloud key -> routes to standard App endpoint
        cloudKey.set("  ");
        TranslationResult r3 = provider.translate(TranslationRequest.of("a + b", "auto", "zh-CN"));
        assertEquals("第一句第二句", r3.translatedText());
        assertEquals("en", r3.detectedSourceLanguage());
        assertTrue(routeHits.get(2).startsWith("app:https://translate.google.com/translate_a/single"));
        assertTrue(routeHits.get(2).contains("q=a%20%2B%20b"));
    }

    @Test
    public void googleWebFallsBackToLeafProviderOnHttpErrorButNeverOnCancelOrUnsupportedLang() throws Exception {
        AtomicInteger fallbackHits = new AtomicInteger(0);
        GoogleFallbackProvider leafFallback = new GoogleFallbackProvider(
                new OkHttpClient.Builder()
                        .addInterceptor(chain -> {
                            fallbackHits.incrementAndGet();
                            return new Response.Builder()
                                    .request(chain.request())
                                    .protocol(Protocol.HTTP_1_1)
                                    .code(200)
                                    .message("OK")
                                    .body(ResponseBody.create("{\"translation\":\"leaf-ok\"}", JSON))
                                    .build();
                        })
                        .build(),
                GoogleFallbackProvider.DEFAULT_ENDPOINT,
                new SecureRandom()
        );

        OkHttpClient failingPrimary = new OkHttpClient.Builder()
                .addInterceptor(chain -> new Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(503)
                        .message("Service Unavailable")
                        .body(ResponseBody.create("unavailable", JSON))
                        .build())
                .build();

        GoogleWebProvider web = new GoogleWebProvider(failingPrimary, GoogleWebProvider.DEFAULT_HOST, leafFallback);

        // HTTP 503 falls back once to leaf provider.
        TranslationResult fallbackRes = web.translate(TranslationRequest.of("hello", "auto", "en"));
        assertEquals("leaf-ok", fallbackRes.translatedText());
        assertEquals(1, fallbackHits.get());

        // Unsupported target language does NOT hit leaf fallback.
        try {
            web.translate(TranslationRequest.of("hello", "auto", "not-a-lang"));
            fail("Expected unsupported language");
        } catch (TranslationException e) {
            assertEquals(TranslationException.ErrorCode.UNSUPPORTED_LANGUAGE, e.getErrorCode());
        }
        assertEquals(1, fallbackHits.get());

        // Cancelled token NEVER hits leaf fallback.
        TranslationCancellationToken cancelled = new TranslationCancellationToken();
        cancelled.cancel();
        try {
            web.translate(new TranslationRequest("hello", "auto", "en", false, cancelled));
            fail("Expected cancellation");
        } catch (TranslationException e) {
            assertTrue(e.isCancelled());
        }
        assertEquals(1, fallbackHits.get());
    }

    @Test
    public void encodeURIComponentMatchesLegacyTransUtilsForAsciiAndUtf8() {
        assertNull(GoogleAppProvider.encodeURIComponent(null));
        assertEquals("abcXYZ019-_.~", GoogleAppProvider.encodeURIComponent("abcXYZ019-_.~"));
        assertEquals("hello%20world%21%20%2B%26%3D", GoogleAppProvider.encodeURIComponent("hello world! +&="));
        assertEquals("%E4%BD%A0%E5%A5%BD", GoogleAppProvider.encodeURIComponent("你好"));
    }
}
