package io.github.chiyomeow.chiyogram.features.translator.providers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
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

public class GoogleFallbackProviderTest {

    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

    @Test
    public void shortTextUsesGetWithRequiredHeadersAndParsesTranslation() throws Exception {
        AtomicReference<Request> captured = new AtomicReference<>();
        OkHttpClient mock = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    Request req = chain.request();
                    captured.set(req);
                    return new Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(ResponseBody.create(
                                    "{\"translation\":\"こんにちは\",\"sourceLanguage\":\"en\"}",
                                    JSON
                            ))
                            .build();
                })
                .build();

        GoogleFallbackProvider provider = new GoogleFallbackProvider(
                mock, GoogleFallbackProvider.DEFAULT_ENDPOINT, new SecureRandom());
        TranslationResult result = provider.translate(TranslationRequest.of("Hello", "auto", "ja"));

        assertEquals(TranslationProviderId.GOOGLE, result.providerId());
        assertEquals("こんにちは", result.translatedText());
        assertEquals("en", result.detectedSourceLanguage());

        Request sent = captured.get();
        assertEquals("GET", sent.method());
        assertTrue(sent.url().toString().contains("query.text=Hello"));
        assertTrue(sent.url().toString().contains("query.target_language=ja"));
        assertTrue(sent.url().toString().contains("params.request_token="));
        assertEquals("com.google.android.apps.translate", sent.header("x-android-package"));
    }

    @Test
    public void longMultiByteTextUsesPostWithMethodOverrideHeader() throws Exception {
        StringBuilder longText = new StringBuilder();
        for (int i = 0; i < 2000; i++) {
            longText.append("你好世界");
        }
        AtomicReference<Request> captured = new AtomicReference<>();
        AtomicReference<String> capturedBody = new AtomicReference<>();

        OkHttpClient mock = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    Request req = chain.request();
                    captured.set(req);
                    Buffer buf = new Buffer();
                    req.body().writeTo(buf);
                    capturedBody.set(buf.readString(StandardCharsets.UTF_8));
                    return new Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(ResponseBody.create("{\"translation\":\"Hello world\",\"sourceLanguage\":\"zh-CN\"}", JSON))
                            .build();
                })
                .build();

        GoogleFallbackProvider provider = new GoogleFallbackProvider(
                mock, GoogleFallbackProvider.DEFAULT_ENDPOINT, new SecureRandom());
        TranslationResult res = provider.translate(TranslationRequest.of(longText.toString(), "auto", "en"));

        assertEquals("Hello world", res.translatedText());
        assertEquals("POST", captured.get().method());
        assertEquals("GET", captured.get().header("x-http-method-override"));
        assertTrue(capturedBody.get().startsWith("query.text="));
    }

    @Test
    public void requestTokenHasDeterministicUnsignedFormat() throws Exception {
        String tokenA = GoogleFallbackProvider.computeRequestToken("Hello ChiyoGram", 123456);
        String tokenB = GoogleFallbackProvider.computeRequestToken("Hello ChiyoGram", 123456);
        assertEquals(tokenA, tokenB);

        String[] parts = tokenA.split("\\.");
        assertEquals(2, parts.length);
        long first = Long.parseLong(parts[0]);
        assertTrue(first >= 0 && first < 1_000_000L);
        assertTrue(Long.parseLong(parts[1]) >= 0L);
    }

    @Test
    public void handlesRateLimitStructuredErrorAndCancellation() {
        OkHttpClient errClient = new OkHttpClient.Builder()
                .addInterceptor(chain -> new Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(ResponseBody.create("{\"error\":{\"message\":\"Quota exceeded\"}}", JSON))
                        .build())
                .build();

        GoogleFallbackProvider provider = new GoogleFallbackProvider(
                errClient, GoogleFallbackProvider.DEFAULT_ENDPOINT, new SecureRandom());
        TranslationException err = assertThrows(TranslationException.class,
                () -> provider.translate(TranslationRequest.of("Hi", "auto", "fr")));
        assertEquals(TranslationException.ErrorCode.SERVICE_UNAVAILABLE, err.getErrorCode());
        assertEquals("Quota exceeded", err.getMessage());

        AtomicInteger calls = new AtomicInteger(0);
        OkHttpClient counting = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    calls.incrementAndGet();
                    throw new AssertionError("Should not run when cancelled");
                })
                .build();
        TranslationCancellationToken cancel = new TranslationCancellationToken();
        cancel.cancel();
        TranslationException cancelled = assertThrows(TranslationException.class,
                () -> new GoogleFallbackProvider(counting, GoogleFallbackProvider.DEFAULT_ENDPOINT, new SecureRandom())
                        .translate(new TranslationRequest("Hi", "auto", "fr", false, cancel)));
        assertTrue(cancelled.isCancelled());
        assertEquals(0, calls.get());
    }
}
