package io.github.chiyomeow.chiyogram.features.translator.providers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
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

public class DeepLFreeProviderTest {

    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

    @Test
    public void translatesSuccessfullyWithWireChineseMappingAndReverseDetection() throws Exception {
        AtomicReference<Request> capturedRequest = new AtomicReference<>();
        AtomicReference<String> capturedBody = new AtomicReference<>();

        OkHttpClient mock = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    Request req = chain.request();
                    capturedRequest.set(req);
                    Buffer buf = new Buffer();
                    req.body().writeTo(buf);
                    capturedBody.set(buf.readString(StandardCharsets.UTF_8));
                    return new Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(ResponseBody.create(
                                    "{\"translations\":[{\"detected_source_language\":\"zh-Hant\",\"text\":\"你好世界\"}]}",
                                    JSON
                            ))
                            .build();
                })
                .build();

        DeepLFreeProvider provider = new DeepLFreeProvider(mock, DeepLFreeProvider.DEFAULT_ENDPOINT);
        TranslationResult result = provider.translate(TranslationRequest.of("Hello world", "auto", "zh-CN"));

        assertEquals(TranslationProviderId.DEEPL, result.providerId());
        assertEquals("你好世界", result.translatedText());
        assertEquals("zh-TW", result.detectedSourceLanguage());

        assertEquals("None", capturedRequest.get().header("authorization"));
        JsonObject sent = JsonParser.parseString(capturedBody.get()).getAsJsonObject();
        assertEquals("zh-Hans", sent.get("target_lang").getAsString());
        assertEquals("auto", sent.get("source_lang").getAsString());
        assertEquals("Translate", sent.get("usage_type").getAsString());
        assertEquals("Hello world", sent.getAsJsonArray("text").get(0).getAsString());
    }

    @Test
    public void classifiesRateLimitAndUnavailableWithApiKeyGuidance() {
        OkHttpClient rateLimitedClient = new OkHttpClient.Builder()
                .addInterceptor(chain -> new Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(429)
                        .message("Too Many Requests")
                        .body(ResponseBody.create("{\"title\":\"Too Many Requests\"}", JSON))
                        .build())
                .build();

        DeepLFreeProvider rateLimited = new DeepLFreeProvider(rateLimitedClient, DeepLFreeProvider.DEFAULT_ENDPOINT);
        TranslationException rlEx = assertThrows(TranslationException.class,
                () -> rateLimited.translate(TranslationRequest.of("Hello", "auto", "ja")));
        assertEquals(TranslationException.ErrorCode.RATE_LIMITED, rlEx.getErrorCode());
        assertEquals(429, rlEx.getHttpStatusCode());

        OkHttpClient unavailableClient = new OkHttpClient.Builder()
                .addInterceptor(chain -> new Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(503)
                        .message("Service Unavailable")
                        .body(ResponseBody.create("{\"title\":\"Unavailable\"}", JSON))
                        .build())
                .build();

        DeepLFreeProvider unavailable = new DeepLFreeProvider(unavailableClient, DeepLFreeProvider.DEFAULT_ENDPOINT);
        TranslationException unavailEx = assertThrows(TranslationException.class,
                () -> unavailable.translate(TranslationRequest.of("Hello", "auto", "ja")));
        assertEquals(TranslationException.ErrorCode.SERVICE_UNAVAILABLE, unavailEx.getErrorCode());
        assertTrue(unavailEx.shouldPromptApiKey());
    }

    @Test
    public void handlesNetworkErrorsAndUnsupportedLanguages() {
        OkHttpClient ioFailClient = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    throw new IOException("connect timed out");
                })
                .build();

        DeepLFreeProvider provider = new DeepLFreeProvider(ioFailClient, DeepLFreeProvider.DEFAULT_ENDPOINT);

        TranslationException unsupported = assertThrows(TranslationException.class,
                () -> provider.translate(TranslationRequest.of("Hi", "auto", "xx-unsupported")));
        assertEquals(TranslationException.ErrorCode.UNSUPPORTED_LANGUAGE, unsupported.getErrorCode());
        assertTrue(unsupported.isTerminal());

        TranslationException net = assertThrows(TranslationException.class,
                () -> provider.translate(TranslationRequest.of("Hi", "auto", "en")));
        assertEquals(TranslationException.ErrorCode.NETWORK_ERROR, net.getErrorCode());
        assertFalse(net.isCancelled());
    }

    @Test
    public void cancelledTokenPreventsNetworkRequestCompletely() {
        AtomicInteger networkCalls = new AtomicInteger(0);
        OkHttpClient countingClient = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    networkCalls.incrementAndGet();
                    throw new AssertionError("Network must not be called when cancelled");
                })
                .build();

        DeepLFreeProvider provider = new DeepLFreeProvider(countingClient, DeepLFreeProvider.DEFAULT_ENDPOINT);
        TranslationCancellationToken token = new TranslationCancellationToken();
        token.cancel();

        TranslationException ex = assertThrows(TranslationException.class,
                () -> provider.translate(new TranslationRequest("Hello", "auto", "en", false, token)));
        assertTrue(ex.isCancelled());
        assertEquals(0, networkCalls.get());
    }
}
