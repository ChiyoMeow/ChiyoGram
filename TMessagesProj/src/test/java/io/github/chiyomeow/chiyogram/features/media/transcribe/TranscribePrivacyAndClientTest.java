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
import java.util.Collections;
import java.util.Map;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.features.llm.GeminiCredentialSource;
import io.github.chiyomeow.chiyogram.features.llm.LlmConfig;
import io.github.chiyomeow.chiyogram.settings.backup.LegacyConfigPolicies;
import io.github.chiyomeow.chiyogram.settings.backup.SettingsBackupCodec;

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
}
