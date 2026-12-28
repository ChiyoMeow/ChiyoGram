package io.github.chiyomeow.chiyogram.features.llm;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.settings.backup.LegacyConfigPolicies;
import io.github.chiyomeow.chiyogram.settings.backup.SettingsBackupCodec;

public class LlmPrivacyTest {

    @Before
    public void setUp() {
        ConfigRegistry.clearForTesting();
        LlmConfig.registerAll();
        LegacyConfigPolicies.registerAll();
    }

    @After
    public void tearDown() {
        ConfigRegistry.clearForTesting();
    }

    @Test
    public void requestStartLogContainsOnlyMetadataAndNoSecretsOrChatPayload() {
        String log = LlmLogSanitizer.formatRequestStart(1, "gpt-5-mini", 3, true, 2);

        assertTrue(log.contains("preset=1"));
        assertTrue(log.contains("model=gpt-5-mini"));
        assertTrue(log.contains("messages=3"));
        assertTrue(log.contains("context=true"));
        assertTrue(log.contains("attempt=2"));
        assertFalse(log.contains("Bearer"));
        assertFalse(log.contains("sk-"));
    }

    @Test
    public void requestResultAndRetryLogsIncludeStatusDurationAndRetryCount() {
        String ok = LlmLogSanitizer.formatRequestResult(4, 200, 315L, true);
        assertEquals("LLM response: preset=4 http=200 durationMs=315 success=true", ok);

        String retry = LlmLogSanitizer.formatRetry(4, 2, 2345L, "rate_limit");
        assertEquals("LLM retry: preset=4 retry=2 waitMs=2345 reason=rate_limit", retry);
    }

    @Test
    public void sanitizeUrlStripsUserinfoPathQueryAndFragment() {
        assertEquals(
                "https://proxy.example.com:8443",
                LlmLogSanitizer.sanitizeUrlForLog("https://alice:topsecret@proxy.example.com:8443/private/v1?api_key=sk-1234567890#frag")
        );
        assertEquals(
                "https://api.openai.com",
                LlmLogSanitizer.sanitizeUrlForLog("https://api.openai.com/v1/chat/completions")
        );
        assertEquals("<empty-url>", LlmLogSanitizer.sanitizeUrlForLog("  "));
        assertEquals("<invalid-url>", LlmLogSanitizer.sanitizeUrlForLog("not a url"));
    }

    @Test
    public void sanitizeErrorRedactsBearerApiKeysUserinfoAndQuerySecrets() {
        String apiKey = "sk-live-secret-token-987654321";
        String raw = "Failed calling https://u:p@api.example.com/v1?key=abc123&api_key=xyz999 "
                + "Authorization: Bearer " + apiKey + " key2=AIzaSyDLEeFI5OtFBwYBIoK_jj5m32rZK5CkCXA";

        String sanitized = LlmLogSanitizer.sanitizeErrorForLog(raw, apiKey);

        assertFalse(sanitized.contains(apiKey));
        assertFalse(sanitized.contains("987654321"));
        assertFalse(sanitized.contains("u:p@"));
        assertFalse(sanitized.contains("abc123"));
        assertFalse(sanitized.contains("xyz999"));
        assertFalse(sanitized.contains("AIzaSyDLEeFI5OtFBwYBIoK"));
        assertTrue(sanitized.contains("[REDACTED]"));
    }

    @Test
    public void sanitizeModelTrimsNewlinesAndTruncatesExcessiveInput() {
        String noisy = "gpt-5\nAuthorization: Bearer sk-1234567890123456789012345678901234567890123456789012345678901234567890";
        String safe = LlmLogSanitizer.sanitizeModelForLog(noisy);

        assertFalse(safe.contains("\n"));
        assertFalse(safe.contains("\r"));
        assertTrue(safe.length() <= 83);
        assertEquals("<unset>", LlmLogSanitizer.sanitizeModelForLog("   "));
    }

    @Test
    public void defaultBackupExportExcludesAllElevenLlmKeysAndStripsUrlCredentials() {
        Map<String, Object> neko = new LinkedHashMap<>();
        for (ConfigKey.StringKey key : LlmConfig.ALL_API_KEYS) {
            neko.put(key.getKey(), "secret-" + key.getKey());
        }
        neko.put("LlmApiUrl", "https://user:pass@proxy.example.com/v1?api_key=leak-me&mode=fast");
        neko.put("LlmContextSize", 2);

        String json = SettingsBackupCodec.exportSettingsToJson(
                store -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(store)
                        ? neko
                        : Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                false,
                0
        );

        JsonObject nekoJson = JsonParser.parseString(json)
                .getAsJsonObject()
                .getAsJsonObject(SettingsBackupCodec.STORE_NEKO_CONFIG);

        for (ConfigKey.StringKey key : LlmConfig.ALL_API_KEYS) {
            assertFalse("Default export must exclude " + key.getKey(), nekoJson.has(key.getKey()));
        }
        assertEquals("https://proxy.example.com/v1?mode=fast", nekoJson.get("LlmApiUrl").getAsString());
        assertFalse(json.contains("user:pass"));
        assertFalse(json.contains("leak-me"));
    }
}
