package io.github.chiyomeow.chiyogram.features.translator.providers;

import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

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
 * Offline pure-JVM unit tests for {@link YandexProvider} (#3), {@link LingoProvider} (#4),
 * and {@link TranSmartProvider} (#9).
 */
public class YandexLingoTranSmartProvidersTest {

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
    public void yandexProviderEncodesFormParsesResponseAndHandlesNon200ApiCode() throws Exception {
        List<String> bodies = new ArrayList<>();
        OkHttpClient client = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    String body = readBody(chain.request());
                    bodies.add(body);
                    if (body.contains("lang=zz")) {
                        return new Response.Builder()
                                .request(chain.request())
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .body(ResponseBody.create("{\"code\":501,\"message\":\"unsupported\"}", JSON))
                                .build();
                    }
                    return new Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(ResponseBody.create("{\"code\":200,\"lang\":\"en-ru\",\"text\":[\"Привет\"]}", JSON))
                            .build();
                })
                .build();

        YandexProvider yandex = new YandexProvider(client, YandexProvider.DEFAULT_ENDPOINT);
        TranslationResult res = yandex.translate(TranslationRequest.of("Hello", "auto", "ru"));
        assertEquals("Привет", res.translatedText());
        assertEquals("en", res.detectedSourceLanguage());
        assertEquals(TranslationProviderId.YANDEX, res.providerId());
        assertTrue(bodies.get(0).contains("lang=ru"));

        yandex.translate(TranslationRequest.of("Hello", "en", "ru"));
        assertTrue(bodies.get(1).contains("lang=en-ru"));

        try {
            yandex.translate(TranslationRequest.of("Hello", "auto", "zz"));
            fail("Expected code 501 unsupported error");
        } catch (TranslationException e) {
            assertEquals(TranslationException.ErrorCode.UNSUPPORTED_LANGUAGE, e.getErrorCode());
        }
    }

    @Test
    public void lingoProviderSplitsLinesStripsInvalidMarkerAndRejectsUnsupportedTargets() throws Exception {
        List<String> payloads = new ArrayList<>();
        OkHttpClient client = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    payloads.add(readBody(chain.request()));
                    return new Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(ResponseBody.create("{\"target\":[\"第一行\",\"\\ud835\",\"第三行\"]}", JSON))
                            .build();
                })
                .build();

        LingoProvider lingo = new LingoProvider(client, LingoProvider.DEFAULT_ENDPOINT, () -> 123456L);
        assertTrue(lingo.supportsTargetLanguage("zh"));
        assertFalse(lingo.supportsTargetLanguage("de"));

        TranslationResult res = lingo.translate(TranslationRequest.of("Line 1\n\nLine 3", "auto", "zh"));
        assertEquals("第一行\n\n第三行", res.translatedText());
        assertEquals(TranslationProviderId.LINGO, res.providerId());
        assertTrue(payloads.get(0).contains("\"trans_type\":\"auto2zh\""));
        assertTrue(payloads.get(0).contains("\"request_id\":\"123456\""));

        try {
            lingo.translate(TranslationRequest.of("Hello", "auto", "de"));
            fail("Expected unsupported target language");
        } catch (TranslationException e) {
            assertEquals(TranslationException.ErrorCode.UNSUPPORTED_LANGUAGE, e.getErrorCode());
        }
        assertEquals(1, payloads.size());
    }

    @Test
    public void tranSmartProviderPreservesLanguageTableMultilineJoinAndSourceFallback() throws Exception {
        List<String> payloads = new ArrayList<>();
        OkHttpClient client = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    payloads.add(readBody(chain.request()));
                    return new Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(ResponseBody.create("{\"auto_translation\":[\"你好\",\"世界\"]}", JSON))
                            .build();
                })
                .build();

        TranSmartProvider tranSmart = new TranSmartProvider(client, TranSmartProvider.DEFAULT_ENDPOINT);
        assertTrue(tranSmart.supportsTargetLanguage("zh"));
        assertFalse(tranSmart.supportsTargetLanguage("en"));

        TranslationResult res = tranSmart.translate(TranslationRequest.of("Hello\nWorld", "auto", "zh"));
        assertEquals("你好\n世界", res.translatedText());
        assertEquals(TranslationProviderId.TRANSMART, res.providerId());
        assertTrue(payloads.get(0).contains("\"lang\":\"en\"")); // unsupported/auto source defaults to en
        assertTrue(payloads.get(0).contains("\"lang\":\"zh\""));

        tranSmart.translate(TranslationRequest.of("こんにちは", "ja", "zh"));
        assertTrue(payloads.get(1).contains("\"lang\":\"ja\""));

        try {
            tranSmart.translate(TranslationRequest.of("Hello", "auto", "en"));
            fail("Expected unsupported target language");
        } catch (TranslationException e) {
            assertEquals(TranslationException.ErrorCode.UNSUPPORTED_LANGUAGE, e.getErrorCode());
        }
        assertEquals(2, payloads.size());
    }
}
