package io.github.chiyomeow.chiyogram.updater;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import tw.nekomimi.nekogram.updater.UpdateReleaseInfo;
import tw.nekomimi.nekogram.updater.UpdateSecurityPolicy;

public class UpdateReleaseInfoTest {

    private static final String VALID_SHA256 =
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String VALID_DOWNLOAD_URL =
            "https://github.com/ChiyoMeow/ChiyoGram/releases/download/v13.4.6-Fraisier/ChiyoGram-v13.4.6-Fraisier-1269-arm64-v8a.apk";

    @Test
    public void parsesFixedLegacyCacheJsonFixture() {
        String legacyCacheJson = "{"
                + "\"tag_name\":\"v13.4.6-Entremet\","
                + "\"release_name\":\"ChiyoGram v13.4.6-Entremet\","
                + "\"version_name\":\"13.4.6-Entremet\","
                + "\"version_code\":1267,"
                + "\"prerelease\":false,"
                + "\"release_notes\":\"Bug fixes and improvements\","
                + "\"html_url\":\"https://github.com/ChiyoMeow/ChiyoGram/releases/tag/v13.4.6-Entremet\","
                + "\"published_at\":\"2026-12-20T10:00:00Z\","
                + "\"selected_abi\":\"arm64-v8a\","
                + "\"asset_name\":\"ChiyoGram-v13.4.6-Entremet-1267-arm64-v8a.apk\","
                + "\"download_url\":\"" + VALID_DOWNLOAD_URL + "\","
                + "\"asset_size\":52428800,"
                + "\"expected_sha256\":\"SHA256:" + VALID_SHA256.toUpperCase() + "\""
                + "}";

        UpdateReleaseInfo info = UpdateReleaseInfo.fromJsonString(legacyCacheJson);
        assertNotNull(info);
        assertEquals("v13.4.6-Entremet", info.tagName);
        assertEquals("ChiyoGram v13.4.6-Entremet", info.releaseName);
        assertEquals("13.4.6-Entremet", info.versionName);
        assertEquals(1267L, info.versionCode);
        assertFalse(info.prerelease);
        assertEquals("Bug fixes and improvements", info.releaseNotes);
        assertEquals("https://github.com/ChiyoMeow/ChiyoGram/releases/tag/v13.4.6-Entremet", info.htmlUrl);
        assertEquals("2026-12-20T10:00:00Z", info.publishedAt);
        assertEquals("arm64-v8a", info.selectedAbi);
        assertEquals("ChiyoGram-v13.4.6-Entremet-1267-arm64-v8a.apk", info.assetName);
        assertEquals(VALID_DOWNLOAD_URL, info.downloadUrl);
        assertEquals(52428800L, info.assetSize);
        assertEquals(VALID_SHA256, info.expectedSha256);
    }

    @Test
    public void missingOptionalFieldsUseExpectedDefaults() {
        String minimalJson = "{"
                + "\"version_code\":1269,"
                + "\"download_url\":\"" + VALID_DOWNLOAD_URL + "\","
                + "\"expected_sha256\":\"" + VALID_SHA256 + "\""
                + "}";

        UpdateReleaseInfo info = UpdateReleaseInfo.fromJsonString(minimalJson);
        assertNotNull(info);
        assertEquals("universal", info.selectedAbi);
        assertEquals(UpdateSecurityPolicy.RELEASES_HTML_URL, info.htmlUrl);
        assertEquals("", info.tagName);
        assertEquals("", info.releaseNotes);
        assertEquals(0L, info.assetSize);
        assertFalse(info.prerelease);
    }

    @Test
    public void roundTripPreservesAllFields() {
        UpdateReleaseInfo original = new UpdateReleaseInfo(
                "v13.4.6-Fraisier",
                "ChiyoGram v13.4.6-Fraisier",
                "13.4.6-Fraisier",
                1269L,
                true,
                "Release notes",
                "https://github.com/ChiyoMeow/ChiyoGram/releases/tag/v13.4.6-Fraisier",
                "2026-12-27T05:00:00Z",
                "arm64-v8a",
                "ChiyoGram-v13.4.6-Fraisier-1269-arm64-v8a.apk",
                VALID_DOWNLOAD_URL,
                50340000L,
                VALID_SHA256
        );

        UpdateReleaseInfo restored = UpdateReleaseInfo.fromJsonString(original.toJsonString());
        assertNotNull(restored);
        assertEquals(original.tagName, restored.tagName);
        assertEquals(original.releaseName, restored.releaseName);
        assertEquals(original.versionName, restored.versionName);
        assertEquals(original.versionCode, restored.versionCode);
        assertTrue(restored.prerelease);
        assertEquals(original.releaseNotes, restored.releaseNotes);
        assertEquals(original.htmlUrl, restored.htmlUrl);
        assertEquals(original.publishedAt, restored.publishedAt);
        assertEquals(original.selectedAbi, restored.selectedAbi);
        assertEquals(original.assetName, restored.assetName);
        assertEquals(original.downloadUrl, restored.downloadUrl);
        assertEquals(original.assetSize, restored.assetSize);
        assertEquals(original.expectedSha256, restored.expectedSha256);
    }

    @Test
    public void rejectsInvalidOrIncompleteCachePayloads() {
        assertNull(UpdateReleaseInfo.fromJsonString(null));
        assertNull(UpdateReleaseInfo.fromJsonString(""));
        assertNull(UpdateReleaseInfo.fromJsonString("{broken json"));
        assertNull(UpdateReleaseInfo.fromJsonString("[]"));

        // Invalid version_code
        assertNull(UpdateReleaseInfo.fromJsonString(
                "{\"version_code\":0,\"download_url\":\"" + VALID_DOWNLOAD_URL + "\",\"expected_sha256\":\"" + VALID_SHA256 + "\"}"));
        assertNull(UpdateReleaseInfo.fromJsonString(
                "{\"version_code\":-1,\"download_url\":\"" + VALID_DOWNLOAD_URL + "\",\"expected_sha256\":\"" + VALID_SHA256 + "\"}"));

        // Disallowed download URL
        assertNull(UpdateReleaseInfo.fromJsonString(
                "{\"version_code\":1269,\"download_url\":\"http://github.com/a.apk\",\"expected_sha256\":\"" + VALID_SHA256 + "\"}"));
        assertNull(UpdateReleaseInfo.fromJsonString(
                "{\"version_code\":1269,\"download_url\":\"https://evil.example/a.apk\",\"expected_sha256\":\"" + VALID_SHA256 + "\"}"));

        // Missing or malformed sha256
        assertNull(UpdateReleaseInfo.fromJsonString(
                "{\"version_code\":1269,\"download_url\":\"" + VALID_DOWNLOAD_URL + "\"}"));
        assertNull(UpdateReleaseInfo.fromJsonString(
                "{\"version_code\":1269,\"download_url\":\"" + VALID_DOWNLOAD_URL + "\",\"expected_sha256\":\"short\"}"));
    }
}
