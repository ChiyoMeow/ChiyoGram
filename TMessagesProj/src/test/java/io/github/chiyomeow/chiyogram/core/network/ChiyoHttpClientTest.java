package io.github.chiyomeow.chiyogram.core.network;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;

import org.junit.Test;

import java.nio.charset.StandardCharsets;

import okhttp3.OkHttpClient;
import tw.nekomimi.nekogram.utils.HttpClient;

public class ChiyoHttpClientTest {

    @Test
    public void timeoutProfilesMatchLegacyContracts() {
        OkHttpClient def = ChiyoHttpClient.defaultClient();
        assertEquals(15_000, def.connectTimeoutMillis());
        assertEquals(0, def.readTimeoutMillis());
        assertEquals(10_000, def.writeTimeoutMillis());
        assertEquals(30_000, def.callTimeoutMillis());

        OkHttpClient llm = ChiyoHttpClient.llmClient();
        assertEquals(15_000, llm.connectTimeoutMillis());
        assertEquals(0, llm.readTimeoutMillis());
        assertEquals(10_000, llm.writeTimeoutMillis());
        assertEquals(40_000, llm.callTimeoutMillis());

        OkHttpClient transcribe = ChiyoHttpClient.transcribeClient();
        assertEquals(15_000, transcribe.connectTimeoutMillis());
        assertEquals(0, transcribe.readTimeoutMillis());
        assertEquals(0, transcribe.writeTimeoutMillis());
        assertEquals(60_000, transcribe.callTimeoutMillis());
    }

    @Test
    public void clientsShareConnectionPoolAndDispatcher() {
        OkHttpClient def = ChiyoHttpClient.defaultClient();
        OkHttpClient llm = ChiyoHttpClient.llmClient();
        OkHttpClient transcribe = ChiyoHttpClient.transcribeClient();

        assertSame(def.connectionPool(), llm.connectionPool());
        assertSame(def.connectionPool(), transcribe.connectionPool());
        assertSame(def.dispatcher(), llm.dispatcher());
        assertSame(def.dispatcher(), transcribe.dispatcher());
    }

    @Test
    public void legacyHttpClientDelegatesToChiyoHttpClient() {
        assertSame(ChiyoHttpClient.MEDIA_TYPE_JSON, HttpClient.MEDIA_TYPE_JSON);
        assertEquals("application", ChiyoHttpClient.MEDIA_TYPE_JSON.type());
        assertEquals("json", ChiyoHttpClient.MEDIA_TYPE_JSON.subtype());
        assertNotNull(ChiyoHttpClient.MEDIA_TYPE_JSON.charset());
        assertEquals(StandardCharsets.UTF_8, ChiyoHttpClient.MEDIA_TYPE_JSON.charset());

        assertSame(ChiyoHttpClient.defaultClient(), HttpClient.INSTANCE.getInstance());
        assertSame(ChiyoHttpClient.llmClient(), HttpClient.INSTANCE.getLlmInstance());
        assertSame(ChiyoHttpClient.transcribeClient(), HttpClient.INSTANCE.getTranscribeInstance());
    }
}
