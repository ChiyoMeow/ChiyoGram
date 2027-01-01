package io.github.chiyomeow.chiyogram.features.translator.providers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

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

public class MicrosoftCognitiveProviderTest {

    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

    @Test
    public void sendsSignedRequestWithEmptyFromForAutoAndMapsChineseWireCodes() throws Exception {
        AtomicReference<Request> capturedReq = new AtomicReference<>();
        AtomicReference<String> capturedBody = new AtomicReference<>();

        OkHttpClient mock = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    Request req = chain.request();
                    capturedReq.set(req);
                    Buffer buf = new Buffer();
                    req.body().writeTo(buf);
                    capturedBody.set(buf.readString(StandardCharsets.UTF_8));
                    return new Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(ResponseBody.create(
                                    "[{\"detectedLanguage\":{\"language\":\"zh-Hant\"},\"translations\":[{\"text\":\"你好\"}]}]",
                                    JSON
                            ))
                            .build();
                })
                .build();

        MicrosoftCognitiveProvider provider = new MicrosoftCognitiveProvider(
                mock, MicrosoftCognitiveProvider.DEFAULT_HOST_AND_PATH);
        TranslationResult res = provider.translate(TranslationRequest.of("Hello", "auto", "zh-CN"));

        assertEquals(TranslationProviderId.REAL_MICROSOFT, res.providerId());
        assertEquals("你好", res.translatedText());
        assertEquals("zh-TW", res.detectedSourceLanguage());

        Request req = capturedReq.get();
        assertEquals(
                "https://api.cognitive.microsofttranslator.com/translate?api-version=3.0&from=&to=zh-Hans",
                req.url().toString()
        );
        assertEquals("okhttp/4.5.0", req.header("User-Agent"));
        String sig = req.header("X-Mt-Signature");
        assertNotNull(sig);
        assertTrue(sig.startsWith("MSTranslatorAndroidApp::"));
        assertEquals(4, sig.split("::").length);
        assertEquals("[{\"Text\":\"Hello\"}]", capturedBody.get());
    }

    @Test
    public void signatureCalculationIsDeterministicAndUsesLowercaseGmtDate() throws Exception {
        String dateStr = MicrosoftCognitiveProvider.formatGmtDate(1_700_000_000_000L);
        assertTrue(dateStr.endsWith("GMT"));
        assertEquals(dateStr.substring(0, dateStr.length() - 3),
                dateStr.substring(0, dateStr.length() - 3).toLowerCase());

        String sigA = MicrosoftCognitiveProvider.computeSignatureHeader(
                "api.cognitive.microsofttranslator.com/translate?api-version=3.0&from=&to=ja",
                dateStr,
                "0123456789abcdef0123456789abcdef"
        );
        String sigB = MicrosoftCognitiveProvider.computeSignatureHeader(
                "api.cognitive.microsofttranslator.com/translate?api-version=3.0&from=&to=ja",
                dateStr,
                "0123456789abcdef0123456789abcdef"
        );
        assertEquals(sigA, sigB);
    }

    @Test
    public void checksSupportedLanguagesAndParsesErrorPayloads() {
        OkHttpClient errClient = new OkHttpClient.Builder()
                .addInterceptor(chain -> new Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(400)
                        .message("Bad Request")
                        .body(ResponseBody.create("{\"message\":\"Invalid request signature\"}", JSON))
                        .build())
                .build();

        MicrosoftCognitiveProvider provider = new MicrosoftCognitiveProvider(
                errClient, MicrosoftCognitiveProvider.DEFAULT_HOST_AND_PATH);

        assertTrue(provider.supportsTargetLanguage("zh-CN"));
        assertTrue(provider.supportsTargetLanguage("zh-TW"));
        assertTrue(provider.supportsTargetLanguage("pt-PT"));
        assertTrue(provider.supportsTargetLanguage("ja"));
        assertFalse(provider.supportsTargetLanguage("xx-unknown"));

        TranslationException unsupported = assertThrows(TranslationException.class,
                () -> provider.translate(TranslationRequest.of("Hi", "auto", "xx-unknown")));
        assertEquals(TranslationException.ErrorCode.UNSUPPORTED_LANGUAGE, unsupported.getErrorCode());

        TranslationException apiErr = assertThrows(TranslationException.class,
                () -> provider.translate(TranslationRequest.of("Hi", "auto", "en")));
        assertEquals(TranslationException.ErrorCode.SERVICE_UNAVAILABLE, apiErr.getErrorCode());
        assertEquals("Invalid request signature", apiErr.getMessage());
    }

    @Test
    public void cancelledTokenAbortsBeforeNetworkCall() {
        AtomicInteger calls = new AtomicInteger(0);
        OkHttpClient counting = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    calls.incrementAndGet();
                    throw new AssertionError("Should not run when cancelled");
                })
                .build();

        TranslationCancellationToken token = new TranslationCancellationToken();
        token.cancel();

        TranslationException ex = assertThrows(TranslationException.class,
                () -> new MicrosoftCognitiveProvider(counting, MicrosoftCognitiveProvider.DEFAULT_HOST_AND_PATH)
                        .translate(new TranslationRequest("Hello", "auto", "en", false, token)));
        assertTrue(ex.isCancelled());
        assertEquals(0, calls.get());
    }
}
