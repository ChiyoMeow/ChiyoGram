package io.github.chiyomeow.chiyogram.updater;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import tw.nekomimi.nekogram.updater.UpdateSecurityPolicy;

public class UpdateSecurityPolicyTest {

    private static final String VALID_HASH_LOWER =
            "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String VALID_HASH_UPPER =
            "0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF";
    private static final String OTHER_HASH =
            "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210";

    @Test
    public void apiUrlsRequireHttpsDefaultOr443AndExactApiHost() {
        assertTrue(UpdateSecurityPolicy.isAllowedApiUrl(UpdateSecurityPolicy.LATEST_RELEASE_API_URL));
        assertTrue(UpdateSecurityPolicy.isAllowedApiUrl(UpdateSecurityPolicy.RELEASES_LIST_API_URL));
        assertTrue(UpdateSecurityPolicy.isAllowedApiUrl(
                "https://api.github.com:443/repos/ChiyoMeow/ChiyoGram/releases/latest"));
        assertTrue(UpdateSecurityPolicy.isAllowedApiUrl(
                "  HTTPS://API.GITHUB.COM/repos/ChiyoMeow/ChiyoGram/releases  "));

        // Download hosts must not pass API host validation.
        assertFalse(UpdateSecurityPolicy.isAllowedApiUrl("https://github.com/ChiyoMeow/ChiyoGram/releases"));
        assertFalse(UpdateSecurityPolicy.isAllowedApiUrl("https://objects.githubusercontent.com/file"));

        // Protocol, userinfo, non-443 port, lookalike hosts, malformed inputs.
        assertFalse(UpdateSecurityPolicy.isAllowedApiUrl("http://api.github.com/repos/ChiyoMeow/ChiyoGram/releases"));
        assertFalse(UpdateSecurityPolicy.isAllowedApiUrl("https://user:pass@api.github.com/repos/ChiyoMeow/ChiyoGram"));
        assertFalse(UpdateSecurityPolicy.isAllowedApiUrl("https://api.github.com:8443/repos/ChiyoMeow/ChiyoGram"));
        assertFalse(UpdateSecurityPolicy.isAllowedApiUrl("https://api.github.com:80/repos/ChiyoMeow/ChiyoGram"));
        assertFalse(UpdateSecurityPolicy.isAllowedApiUrl("https://api.github.com.evil.example/releases"));
        assertFalse(UpdateSecurityPolicy.isAllowedApiUrl("https://evil.api.github.com/releases"));
        assertFalse(UpdateSecurityPolicy.isAllowedApiUrl(null));
        assertFalse(UpdateSecurityPolicy.isAllowedApiUrl(""));
        assertFalse(UpdateSecurityPolicy.isAllowedApiUrl("not a url"));
    }

    @Test
    public void downloadUrlsAllowOnlyApprovedGithubReleaseHosts() {
        assertTrue(UpdateSecurityPolicy.isAllowedDownloadUrl(
                "https://github.com/ChiyoMeow/ChiyoGram/releases/download/v13.4.6-Fraisier/app.apk"));
        assertTrue(UpdateSecurityPolicy.isAllowedDownloadUrl(
                "https://github.com:443/ChiyoMeow/ChiyoGram/releases/download/v13.4.6-Fraisier/app.apk"));
        assertTrue(UpdateSecurityPolicy.isAllowedDownloadUrl(
                "https://objects.githubusercontent.com/github-production-release-asset/123"));
        assertTrue(UpdateSecurityPolicy.isAllowedDownloadUrl(
                "https://release-assets.githubusercontent.com/github-production-release-asset/123"));
        assertTrue(UpdateSecurityPolicy.isAllowedDownloadUrl(
                "https://github-releases.githubusercontent.com/123/app.apk"));

        // API host must not pass download host validation.
        assertFalse(UpdateSecurityPolicy.isAllowedDownloadUrl(
                "https://api.github.com/repos/ChiyoMeow/ChiyoGram/releases/assets/1"));

        // Protocol, userinfo, non-443 port, untrusted host, malformed inputs.
        assertFalse(UpdateSecurityPolicy.isAllowedDownloadUrl("http://github.com/ChiyoMeow/ChiyoGram/app.apk"));
        assertFalse(UpdateSecurityPolicy.isAllowedDownloadUrl("https://token@github.com/ChiyoMeow/ChiyoGram/app.apk"));
        assertFalse(UpdateSecurityPolicy.isAllowedDownloadUrl("https://github.com:8443/ChiyoMeow/ChiyoGram/app.apk"));
        assertFalse(UpdateSecurityPolicy.isAllowedDownloadUrl("https://raw.githubusercontent.com/ChiyoMeow/app.apk"));
        assertFalse(UpdateSecurityPolicy.isAllowedDownloadUrl("https://evil.example/app.apk"));
        assertFalse(UpdateSecurityPolicy.isAllowedDownloadUrl(null));
        assertFalse(UpdateSecurityPolicy.isAllowedDownloadUrl("   "));
    }

    @Test
    public void normalizeAndValidateSha256HandlesPrefixCaseAndInvalidValues() {
        assertEquals(VALID_HASH_LOWER, UpdateSecurityPolicy.normalizeSha256(VALID_HASH_LOWER));
        assertEquals(VALID_HASH_LOWER, UpdateSecurityPolicy.normalizeSha256("  " + VALID_HASH_UPPER + "  "));
        assertEquals(VALID_HASH_LOWER, UpdateSecurityPolicy.normalizeSha256("sha256:" + VALID_HASH_UPPER));
        assertEquals(VALID_HASH_LOWER, UpdateSecurityPolicy.normalizeSha256("SHA256: " + VALID_HASH_UPPER));
        assertTrue(UpdateSecurityPolicy.isValidSha256Hex("sha256:" + VALID_HASH_LOWER));

        assertNull(UpdateSecurityPolicy.normalizeSha256(null));
        assertNull(UpdateSecurityPolicy.normalizeSha256(""));
        assertNull(UpdateSecurityPolicy.normalizeSha256(VALID_HASH_LOWER.substring(0, 63)));
        assertNull(UpdateSecurityPolicy.normalizeSha256(VALID_HASH_LOWER + "a"));
        assertNull(UpdateSecurityPolicy.normalizeSha256(VALID_HASH_LOWER.replace('f', 'g')));
        assertFalse(UpdateSecurityPolicy.isValidSha256Hex("not-a-hash"));
    }

    @Test
    public void constantTimeEqualsHexVerifiesFunctionalEqualityOnly() {
        assertTrue(UpdateSecurityPolicy.constantTimeEqualsHex(VALID_HASH_LOWER, VALID_HASH_UPPER));
        assertTrue(UpdateSecurityPolicy.constantTimeEqualsHex("sha256:" + VALID_HASH_LOWER, VALID_HASH_UPPER));
        assertFalse(UpdateSecurityPolicy.constantTimeEqualsHex(VALID_HASH_LOWER, OTHER_HASH));
        assertFalse(UpdateSecurityPolicy.constantTimeEqualsHex(VALID_HASH_LOWER, null));
        assertFalse(UpdateSecurityPolicy.constantTimeEqualsHex(null, VALID_HASH_LOWER));
        assertFalse(UpdateSecurityPolicy.constantTimeEqualsHex("invalid", "invalid"));
    }

    @Test
    public void canonicalApkFileNameSanitizesInvalidAbiAndNegativeVersionCode() {
        assertEquals("chiyogram-1269-arm64-v8a.apk",
                UpdateSecurityPolicy.canonicalApkFileName(1269L, "ARM64-V8A"));
        assertEquals("chiyogram-1269-armeabi-v7a.apk",
                UpdateSecurityPolicy.canonicalApkFileName(1269L, " armeabi-v7a "));
        assertEquals("chiyogram-1269-universal.apk",
                UpdateSecurityPolicy.canonicalApkFileName(1269L, null));
        assertEquals("chiyogram-1269-universal.apk",
                UpdateSecurityPolicy.canonicalApkFileName(1269L, ""));
        assertEquals("chiyogram-1269-universal.apk",
                UpdateSecurityPolicy.canonicalApkFileName(1269L, "../evil"));
        assertEquals("chiyogram-1269-universal.apk",
                UpdateSecurityPolicy.canonicalApkFileName(1269L, "arm64/v8a"));
        assertEquals("chiyogram-0-arm64-v8a.apk",
                UpdateSecurityPolicy.canonicalApkFileName(-42L, "arm64-v8a"));
    }
}
