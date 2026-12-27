package io.github.chiyomeow.chiyogram.updater;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import tw.nekomimi.nekogram.updater.ReleaseParser;
import tw.nekomimi.nekogram.updater.ReleaseParser.ReleaseCandidate;
import tw.nekomimi.nekogram.updater.ReleaseParser.ResolutionResult;
import tw.nekomimi.nekogram.updater.UpdateSecurityPolicy;

public class ReleaseParserTest {

    private static final String PACKAGE_NAME = "io.github.chiyomeow.ChiyoGram";
    private static final String HASH_ARM64 =
            "1111111111111111111111111111111111111111111111111111111111111111";
    private static final String HASH_UNIV =
            "2222222222222222222222222222222222222222222222222222222222222222";
    private static final String HASH_CONFLICT =
            "3333333333333333333333333333333333333333333333333333333333333333";

    private static final String ARM64_APK = "ChiyoGram-v13.4.6-Fraisier-1269-arm64-v8a.apk";
    private static final String UNIV_APK = "ChiyoGram-v13.4.6-Fraisier-1269-universal.apk";
    private static final String ARM64_URL =
            "https://github.com/ChiyoMeow/ChiyoGram/releases/download/v13.4.6-Fraisier/" + ARM64_APK;
    private static final String UNIV_URL =
            "https://github.com/ChiyoMeow/ChiyoGram/releases/download/v13.4.6-Fraisier/" + UNIV_APK;

    @Test
    public void isNewerVersionComparesPositiveRemoteAgainstInstalled() {
        assertTrue(ReleaseParser.isNewerVersion(1269L, 1268L));
        assertFalse(ReleaseParser.isNewerVersion(1269L, 1269L));
        assertFalse(ReleaseParser.isNewerVersion(1268L, 1269L));
        assertFalse(ReleaseParser.isNewerVersion(0L, 0L));
        assertFalse(ReleaseParser.isNewerVersion(-1L, -2L));
    }

    @Test
    public void selectPreferredAbiHonorsDevicePriorityAndUniversalFallback() {
        List<String> available = Arrays.asList("armeabi-v7a", "arm64-v8a", "universal");
        assertEquals("arm64-v8a", ReleaseParser.selectPreferredAbi(available, new String[]{"arm64-v8a", "armeabi-v7a"}));
        assertEquals("armeabi-v7a", ReleaseParser.selectPreferredAbi(available, new String[]{"x86_64", "armeabi-v7a"}));
        assertEquals("universal", ReleaseParser.selectPreferredAbi(available, new String[]{"x86_64", "x86"}));
        assertEquals("arm64-v8a", ReleaseParser.selectPreferredAbi(available, new String[]{"ARM64-V8A"}));

        List<String> noUniversal = Arrays.asList("arm64-v8a", "armeabi-v7a");
        assertNull(ReleaseParser.selectPreferredAbi(noUniversal, new String[]{"x86_64"}));
        assertNull(ReleaseParser.selectPreferredAbi(Collections.emptyList(), new String[]{"arm64-v8a"}));
        assertNull(ReleaseParser.selectPreferredAbi(null, new String[]{"arm64-v8a"}));
    }

    @Test
    public void reconcileSha256AcceptsConsistentSourcesAndRejectsConflicts() {
        assertEquals(HASH_ARM64, ReleaseParser.reconcileSha256(HASH_ARM64, null, null));
        assertEquals(HASH_ARM64, ReleaseParser.reconcileSha256(null, "sha256:" + HASH_ARM64.toUpperCase(), null));
        assertEquals(HASH_ARM64, ReleaseParser.reconcileSha256(
                HASH_ARM64, HASH_ARM64.toUpperCase(), "sha256:" + HASH_ARM64));

        assertNull(ReleaseParser.reconcileSha256(HASH_ARM64, HASH_CONFLICT, null));
        assertNull(ReleaseParser.reconcileSha256(HASH_ARM64, HASH_ARM64, HASH_CONFLICT));
        assertNull(ReleaseParser.reconcileSha256(null, null, null));
        assertNull(ReleaseParser.reconcileSha256("not-valid", "", null));
    }

    @Test
    public void parseSha256SumsParsesBinaryMarkerPathsAndIgnoresComments() {
        String content = ""
                + "# generated checksums\n"
                + "\n"
                + HASH_ARM64.toUpperCase() + "  *" + ARM64_APK + "\n"
                + HASH_UNIV + "  release-bundle/" + UNIV_APK + "\n"
                + "invalid-line-without-hash\n";

        Map<String, String> parsed = ReleaseParser.parseSha256Sums(content);
        assertEquals(2, parsed.size());
        assertEquals(HASH_ARM64, parsed.get(ARM64_APK));
        assertEquals(HASH_UNIV, parsed.get(UNIV_APK));
        assertTrue(ReleaseParser.parseSha256Sums(null).isEmpty());
        assertTrue(ReleaseParser.parseSha256Sums("   ").isEmpty());
    }

    @Test
    public void parseReleaseCandidatesFiltersDraftsAndPrereleasesAndHandlesInvalidJson() {
        String json = "["
                + buildReleaseObjectJson("v13.4.6-Draft", true, false, ARM64_APK, ARM64_URL, 50_000_000L, HASH_ARM64) + ","
                + buildReleaseObjectJson("v13.4.6-Beta", false, true, ARM64_APK, ARM64_URL, 50_000_000L, HASH_ARM64) + ","
                + buildReleaseObjectJson("v13.4.6-Fraisier", false, false, ARM64_APK, ARM64_URL, 50_000_000L, HASH_ARM64)
                + "]";

        List<ReleaseCandidate> stableOnly = ReleaseParser.parseReleaseCandidates(json, false);
        assertEquals(1, stableOnly.size());
        assertEquals("v13.4.6-Fraisier", stableOnly.get(0).tagName);
        assertEquals(1269L, stableOnly.get(0).hintedVersionCode);

        List<ReleaseCandidate> withPrerelease = ReleaseParser.parseReleaseCandidates(json, true);
        assertEquals(2, withPrerelease.size());
        assertEquals("v13.4.6-Beta", withPrerelease.get(0).tagName);
        assertEquals("v13.4.6-Fraisier", withPrerelease.get(1).tagName);

        // Single object payload (/releases/latest)
        String singleObj = buildReleaseObjectJson(
                "v13.4.6-Fraisier", false, false, ARM64_APK, ARM64_URL, 50_000_000L, HASH_ARM64);
        assertEquals(1, ReleaseParser.parseReleaseCandidates(singleObj, false).size());

        // Invalid inputs
        assertTrue(ReleaseParser.parseReleaseCandidates(null, true).isEmpty());
        assertTrue(ReleaseParser.parseReleaseCandidates("", true).isEmpty());
        assertTrue(ReleaseParser.parseReleaseCandidates("{broken", true).isEmpty());
        assertTrue(ReleaseParser.parseReleaseCandidates("\"just-a-string\"", true).isEmpty());
    }

    @Test
    public void resolveCandidateSucceedsWithConsistentMetadataAndChecksums() {
        ReleaseCandidate candidate = singleCandidate(
                "v13.4.6-Fraisier", false, ARM64_APK, ARM64_URL, 50_340_000L, HASH_ARM64);
        String metadata = buildMetadataJson(1, PACKAGE_NAME, false, 1269L, "13.4.6-Fraisier",
                "arm64-v8a", ARM64_APK, HASH_ARM64, 50_340_000L);
        String sums = HASH_ARM64 + "  " + ARM64_APK + "\n";

        ResolutionResult res = ReleaseParser.resolveCandidate(
                candidate, metadata, sums, PACKAGE_NAME, new String[]{"arm64-v8a", "armeabi-v7a"});

        assertTrue(res.isSuccess());
        assertNull(res.errorCode);
        assertNotNull(res.releaseInfo);
        assertEquals(1269L, res.releaseInfo.versionCode);
        assertEquals("13.4.6-Fraisier", res.releaseInfo.versionName);
        assertEquals("arm64-v8a", res.releaseInfo.selectedAbi);
        assertEquals(ARM64_APK, res.releaseInfo.assetName);
        assertEquals(50_340_000L, res.releaseInfo.assetSize);
        assertEquals(HASH_ARM64, res.releaseInfo.expectedSha256);
    }

    @Test
    public void resolveCandidateRejectsMetadataSchemaPackagePrereleaseAndCorruption() {
        ReleaseCandidate candidate = singleCandidate(
                "v13.4.6-Fraisier", false, ARM64_APK, ARM64_URL, 50_340_000L, HASH_ARM64);

        ResolutionResult badSchema = ReleaseParser.resolveCandidate(
                candidate,
                buildMetadataJson(2, PACKAGE_NAME, false, 1269L, "13.4.6-Fraisier",
                        "arm64-v8a", ARM64_APK, HASH_ARM64, 50_340_000L),
                null, PACKAGE_NAME, new String[]{"arm64-v8a"});
        assertFalse(badSchema.isSuccess());
        assertEquals("UNSUPPORTED_METADATA_SCHEMA", badSchema.errorCode);

        ResolutionResult badPkg = ReleaseParser.resolveCandidate(
                candidate,
                buildMetadataJson(1, "org.example.other", false, 1269L, "13.4.6-Fraisier",
                        "arm64-v8a", ARM64_APK, HASH_ARM64, 50_340_000L),
                null, PACKAGE_NAME, new String[]{"arm64-v8a"});
        assertFalse(badPkg.isSuccess());
        assertEquals("PACKAGE_NAME_MISMATCH", badPkg.errorCode);

        ResolutionResult badPrerelease = ReleaseParser.resolveCandidate(
                candidate,
                buildMetadataJson(1, PACKAGE_NAME, true, 1269L, "13.4.6-Fraisier",
                        "arm64-v8a", ARM64_APK, HASH_ARM64, 50_340_000L),
                null, PACKAGE_NAME, new String[]{"arm64-v8a"});
        assertFalse(badPrerelease.isSuccess());
        assertEquals("PRERELEASE_MISMATCH", badPrerelease.errorCode);

        ResolutionResult corruptJson = ReleaseParser.resolveCandidate(
                candidate, "{not-valid-json", HASH_ARM64 + "  " + ARM64_APK, PACKAGE_NAME, new String[]{"arm64-v8a"});
        assertFalse(corruptJson.isSuccess());
        assertEquals("INVALID_METADATA", corruptJson.errorCode);

        ResolutionResult nonObjectMeta = ReleaseParser.resolveCandidate(
                candidate, "[]", HASH_ARM64 + "  " + ARM64_APK, PACKAGE_NAME, new String[]{"arm64-v8a"});
        assertFalse(nonObjectMeta.isSuccess());
        assertEquals("INVALID_METADATA", nonObjectMeta.errorCode);
    }

    @Test
    public void resolveCandidateFallsBackWhenMetadataIsMissing() {
        ReleaseCandidate candidate = singleCandidate(
                "v13.4.6-Fraisier", false, UNIV_APK, UNIV_URL, 60_000_000L, null);
        String sums = HASH_UNIV + "  " + UNIV_APK + "\n";

        ResolutionResult res = ReleaseParser.resolveCandidate(
                candidate, null, sums, PACKAGE_NAME, new String[]{"arm64-v8a"});

        assertTrue(res.isSuccess());
        assertEquals("universal", res.releaseInfo.selectedAbi);
        assertEquals(1269L, res.releaseInfo.versionCode);
        assertEquals("13.4.6-Fraisier", res.releaseInfo.versionName);
        assertEquals(HASH_UNIV, res.releaseInfo.expectedSha256);
    }

    @Test
    public void resolveCandidateEnforcesSizeConsistencyAndMaxSizeBoundary() {
        ReleaseCandidate candidate = singleCandidate(
                "v13.4.6-Fraisier", false, ARM64_APK, ARM64_URL, 50_000_000L, HASH_ARM64);
        String mismatchedMeta = buildMetadataJson(1, PACKAGE_NAME, false, 1269L, "13.4.6-Fraisier",
                "arm64-v8a", ARM64_APK, HASH_ARM64, 51_000_000L);
        ResolutionResult mismatch = ReleaseParser.resolveCandidate(
                candidate, mismatchedMeta, null, PACKAGE_NAME, new String[]{"arm64-v8a"});
        assertFalse(mismatch.isSuccess());
        assertEquals("SIZE_METADATA_MISMATCH", mismatch.errorCode);

        // Exact MAX_APK_BYTES boundary succeeds
        ReleaseCandidate exactMaxCandidate = singleCandidate(
                "v13.4.6-Fraisier", false, ARM64_APK, ARM64_URL, UpdateSecurityPolicy.MAX_APK_BYTES, HASH_ARM64);
        ResolutionResult exactOk = ReleaseParser.resolveCandidate(
                exactMaxCandidate, null, null, PACKAGE_NAME, new String[]{"arm64-v8a"});
        assertTrue(exactOk.isSuccess());
        assertEquals(UpdateSecurityPolicy.MAX_APK_BYTES, exactOk.releaseInfo.assetSize);

        // MAX_APK_BYTES + 1 is rejected
        ReleaseCandidate tooLargeCandidate = singleCandidate(
                "v13.4.6-Fraisier", false, ARM64_APK, ARM64_URL, UpdateSecurityPolicy.MAX_APK_BYTES + 1L, HASH_ARM64);
        ResolutionResult tooLarge = ReleaseParser.resolveCandidate(
                tooLargeCandidate, null, null, PACKAGE_NAME, new String[]{"arm64-v8a"});
        assertFalse(tooLarge.isSuccess());
        assertEquals("APK_TOO_LARGE", tooLarge.errorCode);
    }

    @Test
    public void resolveCandidateRejectsMissingAbiChecksumConflictAndMissingSha256() {
        ReleaseCandidate candidate = singleCandidate(
                "v13.4.6-Fraisier", false, ARM64_APK, ARM64_URL, 50_000_000L, HASH_ARM64);

        ResolutionResult noAbi = ReleaseParser.resolveCandidate(
                candidate, null, null, PACKAGE_NAME, new String[]{"x86_64"});
        assertFalse(noAbi.isSuccess());
        assertEquals("NO_MATCHING_ABI", noAbi.errorCode);

        ResolutionResult conflict = ReleaseParser.resolveCandidate(
                candidate, null, HASH_CONFLICT + "  " + ARM64_APK, PACKAGE_NAME, new String[]{"arm64-v8a"});
        assertFalse(conflict.isSuccess());
        assertEquals("CHECKSUM_SOURCE_MISMATCH", conflict.errorCode);

        ReleaseCandidate noDigestCandidate = singleCandidate(
                "v13.4.6-Fraisier", false, ARM64_APK, ARM64_URL, 50_000_000L, null);
        ResolutionResult missingHash = ReleaseParser.resolveCandidate(
                noDigestCandidate, null, null, PACKAGE_NAME, new String[]{"arm64-v8a"});
        assertFalse(missingHash.isSuccess());
        assertEquals("MISSING_SHA256", missingHash.errorCode);
    }

    private static ReleaseCandidate singleCandidate(
            String tag, boolean prerelease, String assetName, String url, long size, String apiSha256) {
        String json = buildReleaseObjectJson(tag, false, prerelease, assetName, url, size, apiSha256);
        List<ReleaseCandidate> list = ReleaseParser.parseReleaseCandidates(json, true);
        assertEquals(1, list.size());
        return list.get(0);
    }

    private static String buildReleaseObjectJson(
            String tag, boolean draft, boolean prerelease, String assetName, String url, long size, String apiSha256) {
        String digestPart = apiSha256 != null ? ",\"digest\":\"sha256:" + apiSha256 + "\"" : "";
        return "{"
                + "\"tag_name\":\"" + tag + "\","
                + "\"name\":\"ChiyoGram " + tag + "\","
                + "\"draft\":" + draft + ","
                + "\"prerelease\":" + prerelease + ","
                + "\"body\":\"Notes for " + tag + "\","
                + "\"html_url\":\"https://github.com/ChiyoMeow/ChiyoGram/releases/tag/" + tag + "\","
                + "\"published_at\":\"2026-12-27T05:00:00Z\","
                + "\"assets\":[{"
                + "\"name\":\"" + assetName + "\","
                + "\"browser_download_url\":\"" + url + "\","
                + "\"size\":" + size
                + digestPart
                + "}]"
                + "}";
    }

    private static String buildMetadataJson(
            int schemaVersion,
            String pkg,
            boolean prerelease,
            long versionCode,
            String versionName,
            String abi,
            String assetName,
            String sha256,
            long size
    ) {
        return "{"
                + "\"schema_version\":" + schemaVersion + ","
                + "\"package_name\":\"" + pkg + "\","
                + "\"prerelease\":" + prerelease + ","
                + "\"version_code\":" + versionCode + ","
                + "\"version_name\":\"" + versionName + "\","
                + "\"apks\":{"
                + "\"" + abi + "\":{"
                + "\"name\":\"" + assetName + "\","
                + "\"sha256\":\"" + sha256 + "\","
                + "\"size\":" + size
                + "}"
                + "}"
                + "}";
    }
}
