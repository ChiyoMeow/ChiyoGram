package io.github.chiyomeow.chiyogram.features.media.transcribe;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import okio.Buffer;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.features.llm.GeminiCredentialSource;
import io.github.chiyomeow.chiyogram.features.llm.LlmConfig;
import io.github.chiyomeow.chiyogram.settings.backup.LegacyConfigPolicies;
import io.github.chiyomeow.chiyogram.settings.backup.SettingsBackupCodec;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import org.telegram.ui.Components.TranscribeButton;

public class TranscribePrivacyAndClientTest {

    @Rule
    public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    private ConfigStores.InMemoryConfigStore mainStore;

    @Before
    public void setUp() {
        mainStore = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAIN);
        ConfigStores.setFactoryForTesting(name -> ConfigStores.STORE_MAIN.equals(name)
                ? mainStore
                : new ConfigStores.InMemoryConfigStore(name));
        LlmConfig.registerAll();
        TranscribeConfig.registerAll();
        LegacyConfigPolicies.registerAll();
    }

    @After
    public void tearDown() {
        ConfigStores.resetForTesting();
    }

    @Test
    public void localTranscriptionNeverFallsBackToThirdPartyWhenModelMissing() {
        assertEquals(
                TranscribeRoutingPolicy.Route.LOCAL_NEEDS_MODEL,
                TranscribeRoutingPolicy.resolveRoute(false, true, true, true)
        );
        assertEquals(
                TranscribeRoutingPolicy.Route.LOCAL_RUN,
                TranscribeRoutingPolicy.resolveRoute(false, true, false, true)
        );
    }

    @Test
    public void secretChatNeverUploadsToThirdPartyOrTelegramCloud() {
        assertEquals(
                TranscribeRoutingPolicy.Route.SECRET_BLOCKED,
                TranscribeRoutingPolicy.resolveRoute(true, false, false, true)
        );
        assertEquals(
                TranscribeRoutingPolicy.Route.SECRET_BLOCKED,
                TranscribeRoutingPolicy.resolveRoute(true, false, false, false)
        );
        assertEquals(
                TranscribeRoutingPolicy.Route.LOCAL_RUN,
                TranscribeRoutingPolicy.resolveRoute(true, true, false, true)
        );
        assertEquals(
                TranscribeRoutingPolicy.Route.LOCAL_NEEDS_MODEL,
                TranscribeRoutingPolicy.resolveRoute(true, true, true, true)
        );
    }

    @Test
    public void nonSecretNonLocalUsesThirdPartyOnlyWhenEnabled() {
        assertEquals(
                TranscribeRoutingPolicy.Route.THIRD_PARTY_AI,
                TranscribeRoutingPolicy.resolveRoute(false, false, false, true)
        );
        assertEquals(
                TranscribeRoutingPolicy.Route.TELEGRAM_CLOUD,
                TranscribeRoutingPolicy.resolveRoute(false, false, false, false)
        );
    }

    @Test
    public void aiRetryMenuAndButtonGuardSecretAndLocalMessages() {
        assertFalse(TranscribeRoutingPolicy.shouldOfferAiRetry(true, false, true));
        assertFalse(TranscribeRoutingPolicy.shouldOfferAiRetry(false, true, true));
        assertFalse(TranscribeRoutingPolicy.shouldOfferAiRetry(false, false, false));
        assertTrue(TranscribeRoutingPolicy.shouldOfferAiRetry(false, false, true));

        assertFalse(TranscribeRoutingPolicy.canShowThirdPartyTranscribeButton(true, true));
        assertTrue(TranscribeRoutingPolicy.canShowThirdPartyTranscribeButton(false, true));
        assertFalse(TranscribeRoutingPolicy.canShowThirdPartyTranscribeButton(false, false));
    }

    @Test
    public void transcribeSecretKeysAreExplicitOptInAndExcludedFromDefaultExport() {
        assertEquals(BackupPolicy.EXPLICIT_OPT_IN,
                ConfigRegistry.findBackupPolicy(ConfigStores.STORE_MAIN, TranscribeConfig.KEY_CF_ACCOUNT_ID));
        assertEquals(BackupPolicy.EXPLICIT_OPT_IN,
                ConfigRegistry.findBackupPolicy(ConfigStores.STORE_MAIN, TranscribeConfig.KEY_CF_API_TOKEN));
        assertEquals(BackupPolicy.EXPLICIT_OPT_IN,
                ConfigRegistry.findBackupPolicy(ConfigStores.STORE_MAIN, TranscribeConfig.KEY_GEMINI_API_KEY));
        assertEquals(BackupPolicy.EXPLICIT_OPT_IN,
                ConfigRegistry.findBackupPolicy(ConfigStores.STORE_MAIN, TranscribeConfig.KEY_OPENAI_API_KEY));

        TranscribeConfig.CF_ACCOUNT_ID.set("cf-acct-0123456789012345678901234567");
        TranscribeConfig.CF_API_TOKEN.set("cf-token-012345678901234567890123456789012345");
        TranscribeConfig.GEMINI_API_KEY.set("AIzaFakeTranscribeKey01234567890123456789");
        TranscribeConfig.OPENAI_API_BASE.set("https://api.example.com/v1");
        TranscribeConfig.OPENAI_API_KEY.set("sk-transcribe-secret");

        String defaultExport = SettingsBackupCodec.exportSettingsToJson(
                s -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(s) ? mainStore.getAll() : Collections.emptyMap(),
                Collections.emptySet(), false, 0, false);
        JsonObject neko = JsonParser.parseString(defaultExport)
                .getAsJsonObject()
                .getAsJsonObject(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertFalse(neko.has(TranscribeConfig.KEY_CF_ACCOUNT_ID));
        assertFalse(neko.has(TranscribeConfig.KEY_CF_API_TOKEN));
        assertFalse(neko.has(TranscribeConfig.KEY_GEMINI_API_KEY));
        assertFalse(neko.has(TranscribeConfig.KEY_OPENAI_API_KEY));
        assertEquals("https://api.example.com/v1", neko.get(TranscribeConfig.KEY_OPENAI_API_BASE).getAsString());
    }

    @Test
    public void readOnlyGeminiFallbackUsesLlmKeyWithoutMutatingLlmConfig() {
        LlmConfig.LLM_PROVIDER_GEMINI_KEY.set("AIzaFromLlmFirstKey01234567890123456789,AIzaSecond");
        assertEquals("AIzaFromLlmFirstKey01234567890123456789",
                GeminiCredentialSource.getFallbackGeminiApiKey());

        TranscribeRequestConfig snapshot = TranscribeConfig.captureRequestConfig("gemini-2.5-flash", "default-prompt");
        assertEquals(TranscribeConfig.TRANSCRIBE_GEMINI, snapshot.getEffectiveProvider());
        assertEquals("AIzaFromLlmFirstKey01234567890123456789", snapshot.getGeminiApiKey());

        // Setting a dedicated transcription Gemini key overrides fallback without changing LlmConfig.
        LlmConfig.LLM_PROVIDER_GEMINI_KEY.set("");
        TranscribeConfig.GEMINI_API_KEY.set("AIzaDedicatedTranscribe01234567890123456");
        assertEquals("", LlmConfig.LLM_PROVIDER_GEMINI_KEY.get());
        TranscribeRequestConfig snapshot2 = TranscribeConfig.captureRequestConfig("gemini-2.5-flash", "default-prompt");
        assertEquals("AIzaDedicatedTranscribe01234567890123456", snapshot2.getGeminiApiKey());
    }

    @Test
    public void invalidPersistedOpenAiBaseUrlIsFlaggedInSnapshotAndBlocksBackupKeyExport() {
        mainStore.putString(TranscribeConfig.KEY_OPENAI_API_BASE, "https://user:pass@evil.example/v1?api_key=leak");
        mainStore.putString(TranscribeConfig.KEY_OPENAI_API_KEY, "sk-must-not-export");
        mainStore.putString(TranscribeConfig.KEY_OPENAI_MODEL, "gpt-4o-audio");
        TranscribeConfig.PROVIDER.set(TranscribeConfig.TRANSCRIBE_OPENAI);

        TranscribeRequestConfig snapshot = TranscribeConfig.captureRequestConfig("gemini", "prompt");
        assertTrue(snapshot.isInvalidCustomBaseUrl());
        assertEquals("", snapshot.getOpenAiApiBase());

        // Export strips credentials/sensitive query params from URL cleanly.
        String exported = SettingsBackupCodec.exportSettingsToJson(
                s -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(s) ? mainStore.getAll() : Collections.emptyMap(),
                Collections.emptySet(), false, 0, true);
        JsonObject neko = JsonParser.parseString(exported)
                .getAsJsonObject()
                .getAsJsonObject(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertEquals("https://evil.example/v1", neko.get(TranscribeConfig.KEY_OPENAI_API_BASE).getAsString());

        // Corrupted/unparseable base URL prevents exporting both URL and paired API key.
        mainStore.putString(TranscribeConfig.KEY_OPENAI_API_BASE, "http://[invalid-host");
        String corruptedExport = SettingsBackupCodec.exportSettingsToJson(
                s -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(s) ? mainStore.getAll() : Collections.emptyMap(),
                Collections.emptySet(), false, 0, true);
        JsonObject corruptedNeko = JsonParser.parseString(corruptedExport)
                .getAsJsonObject()
                .getAsJsonObject(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertFalse(corruptedNeko.has(TranscribeConfig.KEY_OPENAI_API_BASE));
        assertFalse(corruptedNeko.has(TranscribeConfig.KEY_OPENAI_API_KEY));
    }

    @Test
    public void backupRestoreBidirectionalPairingProtectsOpenAiTranscribeKey() {
        // Direction 1: Device has endpoint A + key A; backup changes endpoint to B without key -> clears key A.
        mainStore.putString(TranscribeConfig.KEY_OPENAI_API_BASE, "https://endpoint-a.example/v1");
        mainStore.putString(TranscribeConfig.KEY_OPENAI_API_KEY, "sk-key-a");

        JsonObject backupNewUrlOnly = JsonParser.parseString(
                "{\"nkmrcfg\":{\"TranscribeProviderOpenAiApiBase\":\"https://endpoint-b.example/v1\"}}"
        ).getAsJsonObject();
        SettingsBackupCodec.ImportPlan plan1 = SettingsBackupCodec.planImport(
                backupNewUrlOnly,
                Collections.emptyMap(),
                Collections.emptySet(),
                null,
                s -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(s) ? mainStore.getAll() : Collections.emptyMap()
        );
        assertTrue(plan1.transcribeOpenAiKeyCleared);
        assertFalse(plan1.unpairedTranscribeOpenAiKeySkipped);
        assertTrue(plan1.keysToRemoveByStore.get(SettingsBackupCodec.STORE_NEKO_CONFIG)
                .contains(TranscribeConfig.KEY_OPENAI_API_KEY));

        // Direction 2: Backup carries key B WITHOUT base URL while device has endpoint A -> skips key B.
        JsonObject backupKeyOnly = JsonParser.parseString(
                "{\"nkmrcfg\":{\"TranscribeProviderOpenAiApiKey\":\"sk-key-b\"}}"
        ).getAsJsonObject();
        SettingsBackupCodec.ImportPlan plan2 = SettingsBackupCodec.planImport(
                backupKeyOnly,
                Collections.emptyMap(),
                Collections.emptySet(),
                null,
                s -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(s) ? mainStore.getAll() : Collections.emptyMap()
        );
        assertTrue(plan2.unpairedTranscribeOpenAiKeySkipped);
        assertFalse(plan2.decodedByStore.get(SettingsBackupCodec.STORE_NEKO_CONFIG)
                .containsKey(TranscribeConfig.KEY_OPENAI_API_KEY));

        // Direction 3: Backup carries BOTH valid endpoint B and key B -> accepts both cleanly.
        JsonObject backupPaired = JsonParser.parseString(
                "{\"nkmrcfg\":{\"TranscribeProviderOpenAiApiBase\":\"https://endpoint-b.example/v1\","
                        + "\"TranscribeProviderOpenAiApiKey\":\"sk-key-b\"}}"
        ).getAsJsonObject();
        SettingsBackupCodec.ImportPlan plan3 = SettingsBackupCodec.planImport(
                backupPaired,
                Collections.emptyMap(),
                Collections.emptySet(),
                null,
                s -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(s) ? mainStore.getAll() : Collections.emptyMap()
        );
        assertFalse(plan3.transcribeOpenAiKeyCleared);
        assertFalse(plan3.unpairedTranscribeOpenAiKeySkipped);
        Map<String, Object> neko3 = plan3.decodedByStore.get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertNotNull(neko3);
        assertEquals("https://endpoint-b.example/v1", neko3.get(TranscribeConfig.KEY_OPENAI_API_BASE));
        assertEquals("sk-key-b", neko3.get(TranscribeConfig.KEY_OPENAI_API_KEY));
    }

    @Test
    public void manualOpenAiUrlChangeDetectionPromptsOnlyWhenEndpointChangesWithSavedKey() {
        assertTrue(TranscribeConfig.shouldPromptClearOpenAiKeyOnUrlChange(
                "https://old.example/v1", "https://new.example/v1", "sk-saved"));
        assertFalse(TranscribeConfig.shouldPromptClearOpenAiKeyOnUrlChange(
                "https://same.example/v1/", "https://same.example/v1/chat/completions", "sk-saved"));
        assertFalse(TranscribeConfig.shouldPromptClearOpenAiKeyOnUrlChange(
                "https://old.example/v1", "https://new.example/v1", ""));
    }

    @Test
    public void audioExtractorDeletesTempFileOnSuccessAndWritesIsolatedFromSourceDir() throws Exception {
        File sourceDir = temporaryFolder.newFolder("media");
        File cacheDir = temporaryFolder.newFolder("cache");
        File videoFile = new File(sourceDir, "round_video.mp4");
        Files.write(videoFile.toPath(), "fake-video-bytes".getBytes(StandardCharsets.UTF_8));

        final File[] capturedTempFile = new File[1];
        byte[] extracted = AudioTrackExtractor.readAudioBytes(videoFile, true, cacheDir, (in, out) -> {
            capturedTempFile[0] = out;
            assertTrue("Temp file must reside under cache dir",
                    out.getAbsolutePath().startsWith(cacheDir.getAbsolutePath()));
            Files.write(out.toPath(), "extracted-audio".getBytes(StandardCharsets.UTF_8));
        });

        assertEquals("extracted-audio", new String(extracted, StandardCharsets.UTF_8));
        assertNotNull(capturedTempFile[0]);
        assertFalse("Temp audio file must be deleted after reading", capturedTempFile[0].exists());
        assertFalse("No sibling .m4a file may be left beside source video",
                new File(videoFile.getAbsolutePath() + ".m4a").exists());
    }

    @Test
    public void audioExtractorFailureCleansUpTempFileAndNeverReturnsRawVideoBytes() throws Exception {
        File sourceDir = temporaryFolder.newFolder("media_fail");
        File cacheDir = temporaryFolder.newFolder("cache_fail");
        File videoFile = new File(sourceDir, "round_video_fail.mp4");
        Files.write(videoFile.toPath(), "raw-video-must-not-leak".getBytes(StandardCharsets.UTF_8));

        final File[] capturedTempFile = new File[1];
        boolean threw = false;
        try {
            AudioTrackExtractor.readAudioBytes(videoFile, true, cacheDir, (in, out) -> {
                capturedTempFile[0] = out;
                Files.write(out.toPath(), "partial".getBytes(StandardCharsets.UTF_8));
                throw new IOException("Simulated codec failure");
            });
        } catch (IOException expected) {
            threw = true;
        }
        assertTrue("Extraction failure must throw IOException", threw);
        assertNotNull(capturedTempFile[0]);
        assertFalse("Partial temp file must be deleted on failure", capturedTempFile[0].exists());
    }

    @Test
    public void audioExtractorRejectsEmptyExtractionOutputAndDeletesTempFile() throws Exception {
        File sourceDir = temporaryFolder.newFolder("media_empty");
        File cacheDir = temporaryFolder.newFolder("cache_empty");
        File videoFile = new File(sourceDir, "round_video_empty.mp4");
        Files.write(videoFile.toPath(), "raw-video".getBytes(StandardCharsets.UTF_8));

        final File[] capturedTempFile = new File[1];
        boolean threw = false;
        try {
            AudioTrackExtractor.readAudioBytes(videoFile, true, cacheDir, (in, out) -> {
                capturedTempFile[0] = out;
                // Write 0 bytes
            });
        } catch (IOException expected) {
            threw = true;
        }
        assertTrue("Empty extracted audio must throw IOException", threw);
        assertNotNull(capturedTempFile[0]);
        assertFalse("Empty temp file must be cleaned up", capturedTempFile[0].exists());
    }

    @Test
    public void geminiClientSendsApiKeyInHeaderNotQueryAndParsesExplicitJson() throws Exception {
        File voice = temporaryFolder.newFile("voice.ogg");
        Files.write(voice.toPath(), "fake-ogg".getBytes(StandardCharsets.UTF_8));

        AtomicReference<Request> capturedRequest = new AtomicReference<>();
        OkHttpClient client = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    capturedRequest.set(chain.request());
                    return new Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(ResponseBody.create(
                                    "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"  Hello from Gemini  \"}]}}]}",
                                    MediaType.get("application/json")))
                            .build();
                })
                .build();

        TranscribeRequestConfig config = new TranscribeRequestConfig(
                TranscribeConfig.TRANSCRIBE_GEMINI,
                "", "",
                "AIzaHeaderOnlySecretKey01234567890123456",
                "gemini-2.5-flash",
                "Transcribe verbatim",
                "", "", "", "", false
        );

        String transcript = TranscribeClient.executeRequest(voice, false, config, client, null, null);
        assertEquals("Hello from Gemini", transcript);

        Request sent = capturedRequest.get();
        assertNotNull(sent);
        assertEquals("AIzaHeaderOnlySecretKey01234567890123456", sent.header("x-goog-api-key"));
        assertFalse("API key must never appear in request URL query",
                sent.url().toString().contains("AIzaHeaderOnlySecretKey"));
        assertEquals(null, sent.url().queryParameter("key"));
    }

    @Test
    public void clientMakesZeroHttpCallsWhenVideoAudioExtractionFails() throws Exception {
        File cacheDir = temporaryFolder.newFolder("client_cache_fail");
        File video = temporaryFolder.newFile("round.mp4");
        Files.write(video.toPath(), "raw-video-bytes".getBytes(StandardCharsets.UTF_8));

        AtomicInteger httpCalls = new AtomicInteger(0);
        OkHttpClient client = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    httpCalls.incrementAndGet();
                    throw new AssertionError("HTTP call must not happen when extraction fails");
                })
                .build();

        TranscribeRequestConfig config = new TranscribeRequestConfig(
                TranscribeConfig.TRANSCRIBE_GEMINI,
                "", "",
                "AIzaTestKey012345678901234567890123456789",
                "gemini-2.5-flash",
                "prompt",
                "", "", "", "", false
        );

        boolean failed = false;
        try {
            TranscribeClient.executeRequest(
                    video,
                    true,
                    config,
                    client,
                    (in, out) -> {
                        throw new IOException("No audio track");
                    },
                    cacheDir
            );
        } catch (IOException expected) {
            failed = true;
        }
        assertTrue(failed);
        assertEquals(0, httpCalls.get());
    }

    @Test
    public void httpErrorResponsesNeverLeakRawBodyOrKeysInExceptionMessages() throws Exception {
        File voice = temporaryFolder.newFile("voice_err.wav");
        Files.write(voice.toPath(), AudioTrackExtractor.wrapPcm16AsWav(new byte[]{1, 2, 3, 4}, 16000, 1));

        OkHttpClient client = new OkHttpClient.Builder()
                .addInterceptor(chain -> new Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(500)
                        .message("Internal Server Error")
                        .body(ResponseBody.create(
                                "{\"error\":{\"message\":\"SECRET_RAW_BODY_DO_NOT_LEAK sk-live-999\"}}",
                                MediaType.get("application/json")))
                        .build())
                .build();

        TranscribeRequestConfig openAiConfig = new TranscribeRequestConfig(
                TranscribeConfig.TRANSCRIBE_OPENAI,
                "", "",
                "", "", "",
                "https://api.example.com/v1",
                "gpt-4o-audio-preview",
                "sk-live-999",
                "prompt",
                false
        );

        String errorMessage = null;
        try {
            TranscribeClient.executeRequest(voice, false, openAiConfig, client, null, null);
        } catch (IOException expected) {
            errorMessage = expected.getMessage();
        }
        assertNotNull(errorMessage);
        assertTrue(errorMessage.contains("500"));
        assertFalse("Raw response body must not leak in exception", errorMessage.contains("SECRET_RAW_BODY_DO_NOT_LEAK"));
        assertFalse("API key must not leak in exception", errorMessage.contains("sk-live-999"));
    }

    @Test
    public void workersAiAndOpenAiClientsParseExplicitJsonSuccessfully() throws Exception {
        File voiceOgg = temporaryFolder.newFile("voice_ok.ogg");
        byte[] oggBytes = "OggS\0\2fake-opus-voice".getBytes(StandardCharsets.ISO_8859_1);
        Files.write(voiceOgg.toPath(), oggBytes);

        OkHttpClient cfClient = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    assertEquals("Bearer cf-secret-token", chain.request().header("Authorization"));
                    return new Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(ResponseBody.create(
                                    "{\"success\":true,\"result\":{\"text\":\"  Workers text  \"}}",
                                    MediaType.get("application/json")))
                            .build();
                })
                .build();

        TranscribeRequestConfig cfConfig = new TranscribeRequestConfig(
                TranscribeConfig.TRANSCRIBE_WORKERSAI,
                "account-123", "cf-secret-token",
                "", "", "",
                "", "", "", "", false
        );
        assertEquals("Workers text", TranscribeClient.executeRequest(voiceOgg, false, cfConfig, cfClient, null, null));

        AtomicReference<JsonObject> openAiPayload = new AtomicReference<>();
        OkHttpClient openAiClient = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    assertEquals("https://api.example.com/v1/chat/completions", chain.request().url().toString());
                    assertEquals("Bearer sk-openai-token", chain.request().header("Authorization"));
                    Buffer bodyBuf = new Buffer();
                    chain.request().body().writeTo(bodyBuf);
                    openAiPayload.set(JsonParser.parseString(bodyBuf.readUtf8()).getAsJsonObject());
                    return new Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(ResponseBody.create(
                                    "{\"choices\":[{\"message\":{\"content\":\"  OpenAI text  \"}}]}",
                                    MediaType.get("application/json")))
                            .build();
                })
                .build();

        TranscribeRequestConfig openAiConfig = new TranscribeRequestConfig(
                TranscribeConfig.TRANSCRIBE_OPENAI,
                "", "",
                "", "", "",
                "https://api.example.com/v1",
                "gpt-4o-audio",
                "sk-openai-token",
                "prompt",
                false
        );
        AtomicInteger transcoderCalls = new AtomicInteger(0);
        String openAiText = TranscribeClient.executeRequest(
                voiceOgg,
                false,
                openAiConfig,
                openAiClient,
                null,
                file -> {
                    transcoderCalls.incrementAndGet();
                    return AudioTrackExtractor.wrapPcm16AsWav(new byte[]{10, 20, 30, 40}, 16000, 1);
                },
                null
        );
        assertEquals("OpenAI text", openAiText);
        assertEquals("OGG input MUST be transcoded before declaring format=wav", 1, transcoderCalls.get());
        JsonObject inputAudio = openAiPayload.get()
                .getAsJsonArray("messages").get(0).getAsJsonObject()
                .getAsJsonArray("content").get(1).getAsJsonObject()
                .getAsJsonObject("input_audio");
        assertEquals("wav", inputAudio.get("format").getAsString());
        byte[] sentAudioBytes = Base64.getDecoder().decode(inputAudio.get("data").getAsString());
        assertEquals("wav", AudioTrackExtractor.detectAudioFormat(sentAudioBytes));
        assertTrue("Advertised wav payload MUST actually start with RIFF/WAVE header",
                AudioTrackExtractor.isValidWav(sentAudioBytes));
    }

    @Test
    public void openAiAudioFormatStrictlyMatchesActualPayloadBytesForMp3WavAndVideo() throws Exception {
        TranscribeRequestConfig openAiConfig = new TranscribeRequestConfig(
                TranscribeConfig.TRANSCRIBE_OPENAI,
                "", "",
                "", "", "",
                "https://api.example.com/v1",
                "gpt-4o-audio-preview",
                "sk-openai-format-test",
                "prompt",
                false
        );

        AtomicReference<String> advertisedFormat = new AtomicReference<>();
        AtomicReference<byte[]> sentBytes = new AtomicReference<>();
        AtomicInteger httpCalls = new AtomicInteger(0);
        OkHttpClient client = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    httpCalls.incrementAndGet();
                    Buffer buf = new Buffer();
                    chain.request().body().writeTo(buf);
                    JsonObject root = JsonParser.parseString(buf.readUtf8()).getAsJsonObject();
                    JsonObject inputAudio = root.getAsJsonArray("messages").get(0).getAsJsonObject()
                            .getAsJsonArray("content").get(1).getAsJsonObject()
                            .getAsJsonObject("input_audio");
                    advertisedFormat.set(inputAudio.get("format").getAsString());
                    sentBytes.set(Base64.getDecoder().decode(inputAudio.get("data").getAsString()));
                    return new Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(ResponseBody.create(
                                    "{\"choices\":[{\"message\":{\"content\":\"ok\"}}]}",
                                    MediaType.get("application/json")))
                            .build();
                })
                .build();

        // 1. Native MP3 file passes through with format="mp3" and untouched ID3 signature.
        File mp3File = temporaryFolder.newFile("note.mp3");
        byte[] mp3Bytes = "ID3\3\0\0\0\0\0\0mp3-body".getBytes(StandardCharsets.ISO_8859_1);
        Files.write(mp3File.toPath(), mp3Bytes);
        AtomicInteger transcoderCalls = new AtomicInteger(0);
        assertEquals("ok", TranscribeClient.executeRequest(mp3File, false, openAiConfig, client, null,
                f -> {
                    transcoderCalls.incrementAndGet();
                    return AudioTrackExtractor.wrapPcm16AsWav(new byte[]{1, 2}, 16000, 1);
                }, null));
        assertEquals(0, transcoderCalls.get());
        assertEquals("mp3", advertisedFormat.get());
        assertEquals("mp3", AudioTrackExtractor.detectAudioFormat(sentBytes.get()));

        // 2. Native WAV file passes through with format="wav" without re-transcoding.
        File wavFile = temporaryFolder.newFile("note.wav");
        byte[] wavBytes = AudioTrackExtractor.wrapPcm16AsWav(new byte[]{5, 6, 7, 8}, 24000, 2);
        Files.write(wavFile.toPath(), wavBytes);
        assertEquals("ok", TranscribeClient.executeRequest(wavFile, false, openAiConfig, client, null,
                f -> {
                    transcoderCalls.incrementAndGet();
                    return wavBytes;
                }, null));
        assertEquals(0, transcoderCalls.get());
        assertEquals("wav", advertisedFormat.get());
        assertTrue(AudioTrackExtractor.isValidWav(sentBytes.get()));

        // 3. OGG file whose transcoder fails MUST throw IOException and make 0 HTTP calls (never lie format=wav).
        File oggFile = temporaryFolder.newFile("bad.ogg");
        Files.write(oggFile.toPath(), "OggS\0\2opus".getBytes(StandardCharsets.ISO_8859_1));
        int callsBefore = httpCalls.get();
        boolean failed = false;
        try {
            TranscribeClient.executeRequest(oggFile, false, openAiConfig, client, null,
                    f -> {
                        throw new IOException("Codec unavailable");
                    }, null);
        } catch (IOException expected) {
            failed = true;
        }
        assertTrue(failed);
        assertEquals("Transcoding failure must make 0 HTTP calls", callsBefore, httpCalls.get());
    }

    @Test
    public void transcribeLifecycleEnforcesConfigEpochAccountLogoutBoundedQueueAndCallbackIsolation() throws Exception {
        assertTrue("Production queue capacity must be bounded", TranscribeClient.getQueueCapacity() > 0);
        File wavFile = temporaryFolder.newFile("lifecycle.wav");
        Files.write(wavFile.toPath(), AudioTrackExtractor.wrapPcm16AsWav(new byte[]{1, 2, 3, 4}, 16000, 1));

        TranscribeConfig.PROVIDER.set(TranscribeConfig.TRANSCRIBE_OPENAI);
        TranscribeConfig.updateOpenAiCredentials("https://api-a.example/v1", "gpt-4o-audio", "sk-key-a", "prompt");

        // 1. Config change while queued prevents sending stale credentials to old endpoint.
        TranscribeRequestConfig staleSnapshot = TranscribeConfig.captureRequestConfig("gemini", "prompt");
        TranscribeConfig.updateOpenAiCredentials("https://api-b.example/v1", "gpt-4o-audio", "sk-key-b", "prompt");

        AtomicInteger staleHttpCalls = new AtomicInteger(0);
        OkHttpClient countingClient = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    staleHttpCalls.incrementAndGet();
                    return new Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(ResponseBody.create(
                                    "{\"choices\":[{\"message\":{\"content\":\"done\"}}]}",
                                    MediaType.get("application/json")))
                            .build();
                })
                .build();

        ExecutorService singleExec = Executors.newSingleThreadExecutor();
        try {
            CountDownLatch staleDone = new CountDownLatch(1);
            AtomicReference<Exception> staleError = new AtomicReference<>();
            TranscribeClient.submitRequest(
                    0, 1001L, () -> true, wavFile, false, staleSnapshot, "gemini", "prompt",
                    countingClient, null, null, null, singleExec, Runnable::run,
                    (text, err) -> {
                        staleError.set(err);
                        staleDone.countDown();
                    }
            );
            assertTrue(staleDone.await(5, TimeUnit.SECONDS));
            assertEquals("Stale config snapshot MUST NOT issue HTTP call", 0, staleHttpCalls.get());
            assertNotNull("Stale config snapshot should report error cleanly", staleError.get());

            // 2. Account logout cancels queued task for that account -> 0 HTTP calls & 0 callbacks.
            CountDownLatch blocker = new CountDownLatch(1);
            CountDownLatch workerBusy = new CountDownLatch(1);
            singleExec.execute(() -> {
                workerBusy.countDown();
                try {
                    blocker.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException ignore) {
                }
            });
            assertTrue(workerBusy.await(5, TimeUnit.SECONDS));

            TranscribeRequestConfig freshSnapshot = TranscribeConfig.captureRequestConfig("gemini", "prompt");
            AtomicBoolean account0Active = new AtomicBoolean(true);
            AtomicInteger logoutCallbacks = new AtomicInteger(0);
            TranscribeClient.RequestHandle handleAcc0 = TranscribeClient.submitRequest(
                    0, 1001L, account0Active::get, wavFile, false, freshSnapshot, "gemini", "prompt",
                    countingClient, null, null, null, singleExec, Runnable::run,
                    (text, err) -> logoutCallbacks.incrementAndGet()
            );
            account0Active.set(false);
            TranscribeClient.onAccountLogout(0);
            assertTrue(handleAcc0.isCancelled());
            blocker.countDown();

            // 3. Throwing success callback is isolated on dispatcher and NEVER fires a second error callback.
            CountDownLatch callbackRan = new CountDownLatch(1);
            AtomicInteger callbackInvocations = new AtomicInteger(0);
            AtomicBoolean dispatchedViaMain = new AtomicBoolean(false);
            TranscribeClient.submitRequest(
                    1, 2002L, () -> true, wavFile, false, freshSnapshot, "gemini", "prompt",
                    countingClient, null, null, null, singleExec,
                    r -> {
                        dispatchedViaMain.set(true);
                        r.run();
                    },
                    (text, err) -> {
                        callbackInvocations.incrementAndGet();
                        callbackRan.countDown();
                        if (text != null) {
                            throw new RuntimeException("Simulated UI callback crash");
                        }
                    }
            );
            assertTrue(callbackRan.await(5, TimeUnit.SECONDS));
            // Give worker thread a beat to confirm no second error callback is dispatched.
            CountDownLatch drain = new CountDownLatch(1);
            singleExec.execute(drain::countDown);
            assertTrue(drain.await(5, TimeUnit.SECONDS));
            assertEquals("Account 0 logged-out task must never invoke callback", 0, logoutCallbacks.get());
            assertEquals("Only the live Account 1 request may hit HTTP", 1, staleHttpCalls.get());
            assertTrue("Callback must run through result dispatcher", dispatchedViaMain.get());
            assertEquals("Throwing success callback MUST NOT trigger a second failure callback",
                    1, callbackInvocations.get());
        } finally {
            singleExec.shutdownNow();
        }

        // 4. Bounded queue rejects overflow cleanly via error callback instead of throwing.
        ThreadPoolExecutor tinyBounded = new ThreadPoolExecutor(
                1, 1, 1L, TimeUnit.SECONDS, new ArrayBlockingQueue<>(1), new ThreadPoolExecutor.AbortPolicy());
        CountDownLatch holdTiny = new CountDownLatch(1);
        CountDownLatch tinyStarted = new CountDownLatch(1);
        try {
            tinyBounded.execute(() -> {
                tinyStarted.countDown();
                try {
                    holdTiny.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException ignore) {
                }
            });
            assertTrue(tinyStarted.await(5, TimeUnit.SECONDS));
            // Fill the single queue slot
            tinyBounded.execute(() -> {});

            TranscribeRequestConfig fresh = TranscribeConfig.captureRequestConfig("gemini", "prompt");
            AtomicReference<Exception> overflowErr = new AtomicReference<>();
            TranscribeClient.submitRequest(
                    2, 3003L, () -> true, wavFile, false, fresh, "gemini", "prompt",
                    countingClient, null, null, null, tinyBounded, Runnable::run,
                    (text, err) -> overflowErr.set(err)
            );
            assertNotNull("Bounded queue overflow must report clean IOException via callback", overflowErr.get());
        } finally {
            holdTiny.countDown();
            tinyBounded.shutdownNow();
        }
    }

    @Test
    public void switchingToTelegramProviderBlocksQueuedThirdPartyRequestsAndFailClosedAccountCheck() throws Exception {
        File voice = temporaryFolder.newFile("switch_to_telegram.ogg");
        Files.write(voice.toPath(), "OggS\0\2voice".getBytes(StandardCharsets.ISO_8859_1));

        // 1. Configure Gemini and capture request snapshot.
        TranscribeConfig.PROVIDER.set(TranscribeConfig.TRANSCRIBE_GEMINI);
        TranscribeConfig.GEMINI_API_KEY.set("AIzaSwitchToTelegramKey01234567890123456");
        TranscribeRequestConfig geminiSnapshot = TranscribeConfig.captureRequestConfig("gemini-2.5-flash", "prompt");
        assertEquals(TranscribeConfig.TRANSCRIBE_GEMINI, geminiSnapshot.getConfiguredProvider());
        assertEquals(TranscribeConfig.TRANSCRIBE_GEMINI, geminiSnapshot.getEffectiveProvider());
        assertTrue(geminiSnapshot.isThirdPartyAllowed());

        // 2. Block worker, enqueue Gemini request, then switch directly to TRANSCRIBE_PREMIUM (Telegram)
        //    EVEN WITHOUT calling setProvider() (direct PROVIDER.set() must ALSO invalidate the queued task!).
        AtomicInteger httpCalls = new AtomicInteger(0);
        OkHttpClient client = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    httpCalls.incrementAndGet();
                    return new Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(ResponseBody.create(
                                    "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"should not happen\"}]}}]}",
                                    MediaType.get("application/json")))
                            .build();
                })
                .build();

        ExecutorService singleExec = Executors.newSingleThreadExecutor();
        CountDownLatch blocker = new CountDownLatch(1);
        CountDownLatch busy = new CountDownLatch(1);
        try {
            singleExec.execute(() -> {
                busy.countDown();
                try {
                    blocker.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException ignore) {
                }
            });
            assertTrue(busy.await(5, TimeUnit.SECONDS));

            CountDownLatch done = new CountDownLatch(1);
            AtomicReference<Exception> errRef = new AtomicReference<>();
            TranscribeClient.submitRequest(
                    0, 1001L, () -> true, () -> true, voice, false, geminiSnapshot, "gemini-2.5-flash", "prompt",
                    client, null, null, null, singleExec, Runnable::run,
                    (text, err) -> {
                        errRef.set(err);
                        done.countDown();
                    }
            );

            // Switch to Telegram (TRANSCRIBE_PREMIUM) while queued!
            TranscribeConfig.PROVIDER.set(TranscribeConfig.TRANSCRIBE_PREMIUM);
            assertFalse(TranscribeConfig.useTranscribeAiForPremiumState(false));
            assertFalse("Snapshot must immediately be invalidated after switching to TRANSCRIBE_PREMIUM",
                    TranscribeConfig.isRequestConfigStillValid(geminiSnapshot, "gemini-2.5-flash", "prompt"));
            TranscribeRequestConfig premiumSnapshot = TranscribeConfig.captureRequestConfig("gemini-2.5-flash", "prompt");
            assertEquals(TranscribeConfig.TRANSCRIBE_PREMIUM, premiumSnapshot.getConfiguredProvider());
            assertEquals(TranscribeConfig.TRANSCRIBE_PREMIUM, premiumSnapshot.getEffectiveProvider());
            assertFalse("TRANSCRIBE_PREMIUM snapshot must forbid third-party dispatch",
                    premiumSnapshot.isThirdPartyAllowed());

            blocker.countDown();
            assertTrue(done.await(5, TimeUnit.SECONDS));
            assertEquals("Queued Gemini request MUST make 0 HTTP calls after switching to Telegram",
                    0, httpCalls.get());
            assertNotNull("Aborted task should fail cleanly instead of hanging", errRef.get());

            // 3. setProvider() also bumps epoch and cancels active queued handles immediately.
            TranscribeConfig.setProvider(TranscribeConfig.TRANSCRIBE_GEMINI);
            TranscribeRequestConfig snap2 = TranscribeConfig.captureRequestConfig("gemini-2.5-flash", "prompt");
            CountDownLatch blocker2 = new CountDownLatch(1);
            CountDownLatch busy2 = new CountDownLatch(1);
            singleExec.execute(() -> {
                busy2.countDown();
                try {
                    blocker2.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException ignore) {
                }
            });
            assertTrue(busy2.await(5, TimeUnit.SECONDS));
            TranscribeClient.RequestHandle handle2 = TranscribeClient.submitRequest(
                    0, 1001L, () -> true, () -> true, voice, false, snap2, "gemini-2.5-flash", "prompt",
                    client, null, null, null, singleExec, Runnable::run, (t, e) -> {}
            );
            TranscribeConfig.setProvider(TranscribeConfig.TRANSCRIBE_PREMIUM);
            assertTrue("setProvider must cancel queued third-party handle", handle2.isCancelled());
            blocker2.countDown();
        } finally {
            blocker.countDown();
            singleExec.shutdownNow();
        }

        // 4. Production account ownership check is strictly fail-closed when accountId < 0 or userId <= 0.
        assertFalse(TranscribeClient.isAccountStillActiveOwner(-1, 1001L));
        assertFalse(TranscribeClient.isAccountStillActiveOwner(0, 0L));
        assertFalse(TranscribeClient.isAccountStillActiveOwner(0, -5L));
    }

    @Test
    public void delayedDispatcherDeliversValidationAndQueueErrorsWithoutSwallowingAndKeysNeverCollide() throws Exception {
        // 1. TranscriptionKey avoids the integer Objects.hash collision between (0,100,1000) and (1,100,39).
        assertEquals(Objects.hash(0, 100L, 1000), Objects.hash(1, 100L, 39));
        TranscribeButton.TranscriptionKey keyA = new TranscribeButton.TranscriptionKey(0, 100L, 1000);
        TranscribeButton.TranscriptionKey keyB = new TranscribeButton.TranscriptionKey(1, 100L, 39);
        assertFalse("Distinct (account, dialog, message) triples must NOT collide", keyA.equals(keyB));

        // 2. Missing API key error with a DELAYED dispatcher (simulating AndroidUtilities.runOnUIThread):
        //    handle.isCancelled() MUST remain false so the UI callback does NOT swallow the error!
        File wav = temporaryFolder.newFile("delayed_err.wav");
        Files.write(wav.toPath(), AudioTrackExtractor.wrapPcm16AsWav(new byte[]{1, 2, 3, 4}, 16000, 1));
        TranscribeConfig.PROVIDER.set(TranscribeConfig.TRANSCRIBE_GEMINI);
        TranscribeConfig.GEMINI_API_KEY.set("");
        TranscribeRequestConfig missingKeyConfig = TranscribeConfig.captureRequestConfig("gemini-2.5-flash", "prompt");

        List<Runnable> deferredUiQueue = new ArrayList<>();
        AtomicInteger errorCallbacks = new AtomicInteger(0);
        AtomicReference<Exception> capturedErr = new AtomicReference<>();
        ExecutorService dummyExec = Executors.newSingleThreadExecutor();
        try {
            TranscribeClient.RequestHandle missingKeyHandle = TranscribeClient.submitRequest(
                    0, 1001L, () -> true, () -> true, wav, false, missingKeyConfig, "gemini-2.5-flash", "prompt",
                    new OkHttpClient(), null, null, null, dummyExec, deferredUiQueue::add,
                    (text, err) -> {
                        errorCallbacks.incrementAndGet();
                        capturedErr.set(err);
                    }
            );
            assertFalse("Validation error must NOT set handle.isCancelled()=true",
                    missingKeyHandle.isCancelled());
            assertTrue("Validation error handle should be finished", missingKeyHandle.isFinished());
            assertEquals(1, deferredUiQueue.size());
            // Run deferred UI frame -> callback sees !isCancelled() and delivers the error once!
            deferredUiQueue.remove(0).run();
            assertEquals(1, errorCallbacks.get());
            assertNotNull(capturedErr.get());

            // 3. Queue-full rejection with delayed dispatcher ALSO keeps isCancelled() == false.
            TranscribeConfig.GEMINI_API_KEY.set("AIzaQueueFullKey012345678901234567890123");
            TranscribeRequestConfig validConfig = TranscribeConfig.captureRequestConfig("gemini-2.5-flash", "prompt");
            ThreadPoolExecutor tinyBounded = new ThreadPoolExecutor(
                    1, 1, 1L, TimeUnit.SECONDS, new ArrayBlockingQueue<>(1), new ThreadPoolExecutor.AbortPolicy());
            CountDownLatch hold = new CountDownLatch(1);
            CountDownLatch started = new CountDownLatch(1);
            try {
                tinyBounded.execute(() -> {
                    started.countDown();
                    try {
                        hold.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException ignore) {
                    }
                });
                assertTrue(started.await(5, TimeUnit.SECONDS));
                tinyBounded.execute(() -> {}); // fill the 1 queue slot

                AtomicInteger queueErrCount = new AtomicInteger(0);
                TranscribeClient.RequestHandle overflowHandle = TranscribeClient.submitRequest(
                        0, 1001L, () -> true, () -> true, wav, false, validConfig, "gemini-2.5-flash", "prompt",
                        new OkHttpClient(), null, null, null, tinyBounded, deferredUiQueue::add,
                        (text, err) -> {
                            if (err != null) {
                                queueErrCount.incrementAndGet();
                            }
                        }
                );
                assertFalse("Queue-full error must NOT mark handle cancelled", overflowHandle.isCancelled());
                assertTrue(overflowHandle.isFinished());
                assertEquals(1, deferredUiQueue.size());
                deferredUiQueue.remove(0).run();
                assertEquals("Queue-full error must fire exactly once on deferred dispatcher",
                        1, queueErrCount.get());
            } finally {
                hold.countDown();
                tinyBounded.shutdownNow();
            }
        } finally {
            dummyExec.shutdownNow();
        }
    }

    @Test
    public void pendingUiTranscriptIsBlockedAfterProviderSwitchAndCancelledRequestsFinalizeExactlyOnce() throws Exception {
        File voice = temporaryFolder.newFile("pending_ui_switch.ogg");
        Files.write(voice.toPath(), "OggS\0\2voice".getBytes(StandardCharsets.ISO_8859_1));

        TranscribeConfig.setProvider(TranscribeConfig.TRANSCRIBE_GEMINI);
        TranscribeConfig.GEMINI_API_KEY.set("AIzaPendingUiValidationKey01234567890123");
        OkHttpClient mockGeminiClient = new OkHttpClient.Builder()
                .addInterceptor(chain -> new Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(ResponseBody.create(
                                "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"stale transcript\"}]}}]}",
                                MediaType.get("application/json")))
                        .build())
                .build();

        ExecutorService singleExec = Executors.newSingleThreadExecutor();
        try {
            // 1. HTTP finishes and queues UI delivery; user switches to Telegram via setProvider()
            //    BEFORE the UI runnable executes -> cancelAll() intercepts it, 0 transcripts delivered,
            //    onCancelled fires exactly once to clear loading state!
            TranscribeRequestConfig snap1 = TranscribeConfig.captureRequestConfig("gemini-2.5-flash", "prompt");
            List<Runnable> uiQueue1 = Collections.synchronizedList(new ArrayList<>());
            CountDownLatch uiEnqueued1 = new CountDownLatch(1);
            AtomicInteger delivered1 = new AtomicInteger(0);
            AtomicInteger errors1 = new AtomicInteger(0);
            AtomicInteger cancelled1 = new AtomicInteger(0);
            TranscribeClient.RequestHandle handle1 = TranscribeClient.submitRequest(
                    0, 1001L, () -> true, () -> true, voice, false, snap1, "gemini-2.5-flash", "prompt",
                    mockGeminiClient, null, null, null, singleExec,
                    r -> {
                        uiQueue1.add(r);
                        uiEnqueued1.countDown();
                    },
                    (text, err) -> {
                        if (text != null) {
                            delivered1.incrementAndGet();
                        }
                        if (err != null) {
                            errors1.incrementAndGet();
                        }
                    },
                    h -> cancelled1.incrementAndGet()
            );
            assertTrue("Worker must enqueue UI delivery runnable", uiEnqueued1.await(5, TimeUnit.SECONDS));

            // Switch to Telegram + cancelAll() while UI delivery is still queued!
            TranscribeConfig.setProvider(TranscribeConfig.TRANSCRIBE_PREMIUM);
            assertTrue("Pending UI handle must still be cancellable by cancelAll()", handle1.isCancelled());
            assertFalse("Pending UI handle must fail delivery validity check", handle1.isStillValidForDelivery());

            // Drain all queued UI runnables (both the worker's delivery runnable and the cancel runnable).
            List<Runnable> snapshotQueue1;
            synchronized (uiQueue1) {
                snapshotQueue1 = new ArrayList<>(uiQueue1);
                uiQueue1.clear();
            }
            for (Runnable r : snapshotQueue1) {
                r.run();
            }
            assertEquals("Stale transcript MUST NOT be delivered after provider switch", 0, delivered1.get());
            assertEquals("Cancelled switch must not trigger an error dialog callback", 0, errors1.get());
            assertEquals("Silent cancellation finalizer must run exactly once", 1, cancelled1.get());

            // 2. Direct PROVIDER.set(TRANSCRIBE_PREMIUM) WITHOUT cancelAll() while UI delivery is queued:
            //    UI-thread delivery guard MUST still block the stale transcript and run onCancelled once!
            TranscribeConfig.setProvider(TranscribeConfig.TRANSCRIBE_GEMINI);
            TranscribeRequestConfig snap2 = TranscribeConfig.captureRequestConfig("gemini-2.5-flash", "prompt");
            List<Runnable> uiQueue2 = Collections.synchronizedList(new ArrayList<>());
            CountDownLatch uiEnqueued2 = new CountDownLatch(1);
            AtomicInteger delivered2 = new AtomicInteger(0);
            AtomicInteger cancelled2 = new AtomicInteger(0);
            TranscribeClient.submitRequest(
                    0, 1001L, () -> true, () -> true, voice, false, snap2, "gemini-2.5-flash", "prompt",
                    mockGeminiClient, null, null, null, singleExec,
                    r -> {
                        uiQueue2.add(r);
                        uiEnqueued2.countDown();
                    },
                    (text, err) -> {
                        if (text != null) {
                            delivered2.incrementAndGet();
                        }
                    },
                    h -> cancelled2.incrementAndGet()
            );
            assertTrue(uiEnqueued2.await(5, TimeUnit.SECONDS));

            // Switch provider directly without calling cancelAll().
            TranscribeConfig.PROVIDER.set(TranscribeConfig.TRANSCRIBE_PREMIUM);

            // Drain UI queue (delivery runnable will enqueue onCancelled onto uiQueue2; drain until empty).
            int guard = 0;
            while (guard++ < 10) {
                Runnable next;
                synchronized (uiQueue2) {
                    next = uiQueue2.isEmpty() ? null : uiQueue2.remove(0);
                }
                if (next == null) {
                    break;
                }
                next.run();
            }
            assertEquals("Stale transcript MUST be blocked at UI delivery time even without cancelAll()",
                    0, delivered2.get());
            assertEquals("Silent finalizer must clear loading state once when UI delivery rejects stale result",
                    1, cancelled2.get());

            // 3. Queued task cancelled by cancelAll() before worker starts fires onCancelled ONCE
            //    so loading UI is never left spinning indefinitely.
            TranscribeConfig.setProvider(TranscribeConfig.TRANSCRIBE_GEMINI);
            TranscribeRequestConfig snap3 = TranscribeConfig.captureRequestConfig("gemini-2.5-flash", "prompt");
            CountDownLatch blocker = new CountDownLatch(1);
            CountDownLatch busy = new CountDownLatch(1);
            singleExec.execute(() -> {
                busy.countDown();
                try {
                    blocker.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException ignore) {
                }
            });
            assertTrue(busy.await(5, TimeUnit.SECONDS));

            AtomicInteger delivered3 = new AtomicInteger(0);
            AtomicInteger errors3 = new AtomicInteger(0);
            AtomicInteger cancelled3 = new AtomicInteger(0);
            List<Runnable> uiQueue3 = Collections.synchronizedList(new ArrayList<>());
            TranscribeClient.RequestHandle handle3 = TranscribeClient.submitRequest(
                    0, 1001L, () -> true, () -> true, voice, false, snap3, "gemini-2.5-flash", "prompt",
                    mockGeminiClient, null, null, null, singleExec,
                    uiQueue3::add,
                    (text, err) -> {
                        if (text != null) {
                            delivered3.incrementAndGet();
                        }
                        if (err != null) {
                            errors3.incrementAndGet();
                        }
                    },
                    h -> cancelled3.incrementAndGet()
            );
            TranscribeClient.cancelAll();
            blocker.countDown();
            CountDownLatch drained = new CountDownLatch(1);
            singleExec.execute(drained::countDown);
            assertTrue(drained.await(5, TimeUnit.SECONDS));

            while (true) {
                Runnable next;
                synchronized (uiQueue3) {
                    next = uiQueue3.isEmpty() ? null : uiQueue3.remove(0);
                }
                if (next == null) {
                    break;
                }
                next.run();
            }
            assertTrue(handle3.isCancelled());
            assertEquals(0, delivered3.get());
            assertEquals(0, errors3.get());
            assertEquals("Queued cancelled request must invoke silent finalizer exactly once", 1, cancelled3.get());
        } finally {
            singleExec.shutdownNow();
        }
    }

    @Test
    public void operationTrackerPreventsStaleThirdPartyCancelFromClearingLocalRouteAndHandlesRetryAndSlotReuse() {
        TranscribeOperationTracker<TranscribeButton.TranscriptionKey> tracker = new TranscribeOperationTracker<>();
        TranscribeButton.TranscriptionKey key = new TranscribeButton.TranscriptionKey(0, -100123L, 42);

        // 1. Third-party AI starts -> user switches to on-device local ASR -> stale third-party cancel
        //    callback drains afterwards and MUST NOT clear the local route's active loading slot.
        long thirdPartyToken = tracker.claim(key, 0, 1001L, TranscribeOperationTracker.RouteKind.THIRD_PARTY_AI);
        assertTrue(tracker.isCurrent(key, thirdPartyToken));

        long localToken = tracker.claim(key, 0, 1001L, TranscribeOperationTracker.RouteKind.LOCAL_ON_DEVICE);
        assertFalse("Superseded third-party token must no longer be current",
                tracker.isCurrent(key, thirdPartyToken));
        assertFalse("Stale third-party cancellation MUST NOT release replacement local operation",
                tracker.releaseIfCurrent(key, thirdPartyToken));
        assertTrue("Local operation must remain active after stale third-party callback drains",
                tracker.isCurrent(key, localToken));
        assertEquals(TranscribeOperationTracker.RouteKind.LOCAL_ON_DEVICE, tracker.getActive(key).routeKind());

        // Local operation completes normally -> releases cleanly once; second release is a no-op.
        assertTrue(tracker.releaseIfCurrent(key, localToken));
        assertFalse(tracker.isActive(key));
        assertFalse(tracker.releaseIfCurrent(key, localToken));

        // 2. First delivery completes and schedules delayed finish, while user retries same message:
        //    delayed finish for first token MUST NOT clear the retry token!
        long firstDeliveryToken = tracker.claim(key, 0, 1001L, TranscribeOperationTracker.RouteKind.THIRD_PARTY_AI);
        long retryToken = tracker.claim(key, 0, 1001L, TranscribeOperationTracker.RouteKind.THIRD_PARTY_AI);
        assertFalse("Delayed finish from superseded delivery must not release retry token",
                tracker.releaseIfCurrent(key, firstDeliveryToken));
        assertTrue(tracker.isCurrent(key, retryToken));

        // 3. Account logout + slot reuse by a different user on slot 0 invalidates prior user's token.
        tracker.clearAccount(0);
        assertFalse(tracker.isCurrent(key, retryToken));
        assertFalse(tracker.isActive(key));

        long newUserToken = tracker.claim(key, 0, 2002L, TranscribeOperationTracker.RouteKind.TELEGRAM_CLOUD);
        assertFalse("Previous user's token must not match slot reused by new user",
                tracker.isCurrentForOwner(key, retryToken, 0, 2002L));
        assertFalse("New token must reject wrong owner ID",
                tracker.isCurrentForOwner(key, newUserToken, 0, 1001L));
        assertTrue("New user's token matches exact slot and active user ID",
                tracker.isCurrentForOwner(key, newUserToken, 0, 2002L));
    }
}
