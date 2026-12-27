package io.github.chiyomeow.chiyogram.updater;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class ReleaseParser {

    private static final String[] KNOWN_ABIS = {
            "arm64-v8a",
            "armeabi-v7a",
            "x86_64",
            "x86",
            "universal"
    };

    private static final Pattern APK_VERSION_CODE_PATTERN = Pattern.compile("\\((\\d{1,10})\\)");
    private static final Pattern APK_VERSION_CODE_FALLBACK_PATTERN = Pattern.compile(
            "(?:^|[._-])(\\d{3,10})[._-]+(?:arm64-v8a|armeabi-v7a|x86_64|x86|universal)\\.apk$",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern GITHUB_UNSAFE_ASSET_CHARS = Pattern.compile("[^A-Za-z0-9._-]");
    private static final Pattern SHA256_LINE_PATTERN = Pattern.compile("^([0-9a-fA-F]{64})\\s+\\*?(.+)$");

    private ReleaseParser() {
    }

    public static final class ReleaseAsset {
        public final String name;
        public final String downloadUrl;
        public final long size;
        public final String apiSha256;

        public ReleaseAsset(String name, String downloadUrl, long size, String apiSha256) {
            this.name = name;
            this.downloadUrl = downloadUrl;
            this.size = size;
            this.apiSha256 = apiSha256;
        }
    }

    public static final class ReleaseCandidate {
        public final String tagName;
        public final String releaseName;
        public final boolean prerelease;
        public final String releaseNotes;
        public final String htmlUrl;
        public final String publishedAt;
        public final Map<String, ReleaseAsset> assetsByName;
        public final Map<String, ReleaseAsset> apkAssetsByAbi;
        public final ReleaseAsset metadataAsset;
        public final ReleaseAsset sha256SumsAsset;
        public final long hintedVersionCode;

        public ReleaseCandidate(
                String tagName,
                String releaseName,
                boolean prerelease,
                String releaseNotes,
                String htmlUrl,
                String publishedAt,
                Map<String, ReleaseAsset> assetsByName,
                Map<String, ReleaseAsset> apkAssetsByAbi,
                ReleaseAsset metadataAsset,
                ReleaseAsset sha256SumsAsset,
                long hintedVersionCode
        ) {
            this.tagName = tagName;
            this.releaseName = releaseName;
            this.prerelease = prerelease;
            this.releaseNotes = releaseNotes;
            this.htmlUrl = htmlUrl;
            this.publishedAt = publishedAt;
            this.assetsByName = Collections.unmodifiableMap(assetsByName);
            this.apkAssetsByAbi = Collections.unmodifiableMap(apkAssetsByAbi);
            this.metadataAsset = metadataAsset;
            this.sha256SumsAsset = sha256SumsAsset;
            this.hintedVersionCode = hintedVersionCode;
        }
    }

    public static final class ResolutionResult {
        public final UpdateReleaseInfo releaseInfo;
        public final String errorCode;

        private ResolutionResult(UpdateReleaseInfo releaseInfo, String errorCode) {
            this.releaseInfo = releaseInfo;
            this.errorCode = errorCode;
        }

        public static ResolutionResult ok(UpdateReleaseInfo releaseInfo) {
            return new ResolutionResult(releaseInfo, null);
        }

        public static ResolutionResult error(String errorCode) {
            return new ResolutionResult(null, errorCode);
        }

        public boolean isSuccess() {
            return releaseInfo != null && errorCode == null;
        }
    }

    public static boolean isNewerVersion(long remoteVersionCode, long installedVersionCode) {
        return remoteVersionCode > 0 && remoteVersionCode > installedVersionCode;
    }

    public static List<ReleaseCandidate> parseReleaseCandidates(String apiJson, boolean allowPrerelease) {
        if (apiJson == null || apiJson.trim().isEmpty()) {
            return Collections.emptyList();
        }
        JsonElement root;
        try {
            root = JsonParser.parseString(apiJson);
        } catch (Exception e) {
            return Collections.emptyList();
        }

        List<JsonObject> releaseObjects = new ArrayList<>();
        if (root.isJsonObject()) {
            releaseObjects.add(root.getAsJsonObject());
        } else if (root.isJsonArray()) {
            JsonArray arr = root.getAsJsonArray();
            for (JsonElement element : arr) {
                if (element != null && element.isJsonObject()) {
                    releaseObjects.add(element.getAsJsonObject());
                }
            }
        } else {
            return Collections.emptyList();
        }

        List<ReleaseCandidate> candidates = new ArrayList<>();
        for (JsonObject obj : releaseObjects) {
            if (optBoolean(obj, "draft", false)) {
                continue;
            }
            boolean prerelease = optBoolean(obj, "prerelease", false);
            if (!allowPrerelease && prerelease) {
                continue;
            }
            ReleaseCandidate candidate = parseSingleReleaseObject(obj, prerelease);
            if (candidate != null) {
                candidates.add(candidate);
            }
        }
        return candidates;
    }

    private static ReleaseCandidate parseSingleReleaseObject(JsonObject obj, boolean prerelease) {
        String tagName = optString(obj, "tag_name", "").trim();
        if (tagName.isEmpty()) {
            return null;
        }
        String releaseName = optString(obj, "name", "").trim();
        String body = optString(obj, "body", "");
        String htmlUrl = optString(obj, "html_url", UpdateSecurityPolicy.RELEASES_HTML_URL).trim();
        if (!UpdateSecurityPolicy.isAllowedDownloadUrl(htmlUrl)) {
            htmlUrl = UpdateSecurityPolicy.RELEASES_HTML_URL;
        }
        String publishedAt = optString(obj, "published_at", "").trim();

        Map<String, ReleaseAsset> assetsByName = new LinkedHashMap<>();
        Map<String, ReleaseAsset> apkAssetsByAbi = new LinkedHashMap<>();
        ReleaseAsset metadataAsset = null;
        ReleaseAsset sha256SumsAsset = null;
        long hintedVersionCode = 0L;

        JsonElement assetsElement = obj.get("assets");
        if (assetsElement != null && assetsElement.isJsonArray()) {
            JsonArray assets = assetsElement.getAsJsonArray();
            for (JsonElement assetEl : assets) {
                if (assetEl == null || !assetEl.isJsonObject()) {
                    continue;
                }
                JsonObject assetObj = assetEl.getAsJsonObject();
                String name = optString(assetObj, "name", "").trim();
                String downloadUrl = optString(assetObj, "browser_download_url", "").trim();
                long size = optLong(assetObj, "size", 0L);
                String digest = UpdateSecurityPolicy.normalizeSha256(optString(assetObj, "digest", null));
                if (name.isEmpty() || !UpdateSecurityPolicy.isAllowedDownloadUrl(downloadUrl)) {
                    continue;
                }
                ReleaseAsset asset = new ReleaseAsset(name, downloadUrl, size, digest);
                assetsByName.put(name, asset);

                if (UpdateSecurityPolicy.METADATA_ASSET_NAME.equalsIgnoreCase(name)) {
                    metadataAsset = asset;
                } else if (UpdateSecurityPolicy.SHA256SUMS_ASSET_NAME.equalsIgnoreCase(name)) {
                    sha256SumsAsset = asset;
                } else if (isReleaseApkAssetName(name)) {
                    String abi = detectAbiFromFileName(name);
                    if (abi != null && !apkAssetsByAbi.containsKey(abi)) {
                        apkAssetsByAbi.put(abi, asset);
                    }
                    long parsedCode = parseVersionCodeFromFileName(name);
                    if (parsedCode > hintedVersionCode) {
                        hintedVersionCode = parsedCode;
                    }
                }
            }
        }

        if (apkAssetsByAbi.isEmpty() && metadataAsset == null) {
            return null;
        }

        return new ReleaseCandidate(
                tagName,
                releaseName,
                prerelease,
                body,
                htmlUrl,
                publishedAt,
                assetsByName,
                apkAssetsByAbi,
                metadataAsset,
                sha256SumsAsset,
                hintedVersionCode
        );
    }

    public static ResolutionResult resolveCandidate(
            ReleaseCandidate candidate,
            String metadataJson,
            String sha256SumsText,
            String expectedPackageName,
            String[] supportedAbis
    ) {
        if (candidate == null) {
            return ResolutionResult.error("NO_CANDIDATE");
        }

        Map<String, String> sha256SumsMap = parseSha256Sums(sha256SumsText);

        String selectedAbi = null;
        ReleaseAsset selectedAsset = null;
        String metaAssetName = null;
        long versionCode = 0L;
        String versionName = normalizeVersionName(candidate.tagName);
        String metadataSha256 = null;
        long metadataSize = 0L;

        if (metadataJson != null && !metadataJson.trim().isEmpty()) {
            JsonObject meta;
            try {
                JsonElement parsed = JsonParser.parseString(metadataJson);
                if (!parsed.isJsonObject()) {
                    return ResolutionResult.error("INVALID_METADATA");
                }
                meta = parsed.getAsJsonObject();
            } catch (Exception e) {
                return ResolutionResult.error("INVALID_METADATA");
            }

            int schemaVersion = (int) optLong(meta, "schema_version", 0L);
            if (schemaVersion != 1) {
                return ResolutionResult.error("UNSUPPORTED_METADATA_SCHEMA");
            }

            String metaPackage = optString(meta, "package_name", "").trim();
            if (expectedPackageName != null && !expectedPackageName.isEmpty() && !expectedPackageName.equals(metaPackage)) {
                return ResolutionResult.error("PACKAGE_NAME_MISMATCH");
            }

            if (meta.has("prerelease") && optBoolean(meta, "prerelease", candidate.prerelease) != candidate.prerelease) {
                return ResolutionResult.error("PRERELEASE_MISMATCH");
            }

            versionCode = optLong(meta, "version_code", 0L);
            String metaVersionName = optString(meta, "version_name", "").trim();
            if (!metaVersionName.isEmpty()) {
                versionName = metaVersionName;
            }

            JsonElement apksEl = meta.get("apks");
            if (apksEl == null || !apksEl.isJsonObject()) {
                return ResolutionResult.error("INVALID_METADATA_APKS");
            }
            JsonObject apksObj = apksEl.getAsJsonObject();
            selectedAbi = selectPreferredAbi(apksObj.keySet(), supportedAbis);
            if (selectedAbi == null) {
                return ResolutionResult.error("NO_MATCHING_ABI");
            }

            JsonElement abiEntryEl = apksObj.get(selectedAbi);
            if (abiEntryEl == null || !abiEntryEl.isJsonObject()) {
                return ResolutionResult.error("INVALID_METADATA_ABI_ENTRY");
            }
            JsonObject abiEntry = abiEntryEl.getAsJsonObject();
            metaAssetName = optString(abiEntry, "name", "").trim();
            metadataSha256 = UpdateSecurityPolicy.normalizeSha256(optString(abiEntry, "sha256", null));
            metadataSize = optLong(abiEntry, "size", 0L);

            if (metaAssetName.isEmpty() || !isReleaseApkAssetName(metaAssetName)) {
                return ResolutionResult.error("INVALID_ASSET_NAME");
            }
            selectedAsset = candidate.assetsByName.get(metaAssetName);
            if (selectedAsset == null) {
                selectedAsset = candidate.assetsByName.get(normalizeGitHubAssetName(metaAssetName));
            }
            if (selectedAsset == null) {
                ReleaseAsset abiAsset = candidate.apkAssetsByAbi.get(selectedAbi);
                if (abiAsset != null && (metadataSize <= 0 || abiAsset.size <= 0 || abiAsset.size == metadataSize)) {
                    selectedAsset = abiAsset;
                }
            }
            if (selectedAsset == null) {
                return ResolutionResult.error("ASSET_NOT_FOUND");
            }
            if (metadataSize > 0 && selectedAsset.size > 0 && metadataSize != selectedAsset.size) {
                return ResolutionResult.error("SIZE_METADATA_MISMATCH");
            }
        } else {
            selectedAbi = selectPreferredAbi(candidate.apkAssetsByAbi.keySet(), supportedAbis);
            if (selectedAbi == null) {
                return ResolutionResult.error("NO_MATCHING_ABI");
            }
            selectedAsset = candidate.apkAssetsByAbi.get(selectedAbi);
            if (selectedAsset == null) {
                return ResolutionResult.error("ASSET_NOT_FOUND");
            }
            versionCode = parseVersionCodeFromFileName(selectedAsset.name);
        }

        if (versionCode <= 0L) {
            return ResolutionResult.error("MISSING_VERSION_CODE");
        }
        if (!UpdateSecurityPolicy.isAllowedDownloadUrl(selectedAsset.downloadUrl)) {
            return ResolutionResult.error("DISALLOWED_DOWNLOAD_URL");
        }

        long finalSize = selectedAsset.size > 0 ? selectedAsset.size : metadataSize;
        if (finalSize > UpdateSecurityPolicy.MAX_APK_BYTES) {
            return ResolutionResult.error("APK_TOO_LARGE");
        }

        String sumsSha256 = lookupSha256Sum(sha256SumsMap, selectedAsset.name, metaAssetName);
        String apiSha256 = selectedAsset.apiSha256;
        String resolvedSha256 = reconcileSha256(metadataSha256, sumsSha256, apiSha256);
        if (resolvedSha256 == null) {
            boolean hasAny = metadataSha256 != null || sumsSha256 != null || apiSha256 != null;
            return ResolutionResult.error(hasAny ? "CHECKSUM_SOURCE_MISMATCH" : "MISSING_SHA256");
        }

        UpdateReleaseInfo info = new UpdateReleaseInfo(
                candidate.tagName,
                candidate.releaseName,
                versionName,
                versionCode,
                candidate.prerelease,
                candidate.releaseNotes,
                candidate.htmlUrl,
                candidate.publishedAt,
                selectedAbi,
                selectedAsset.name,
                selectedAsset.downloadUrl,
                finalSize,
                resolvedSha256
        );
        return ResolutionResult.ok(info);
    }

    public static String reconcileSha256(String metadataSha256, String sumsSha256, String apiSha256) {
        String chosen = null;
        String[] sources = {
                UpdateSecurityPolicy.normalizeSha256(metadataSha256),
                UpdateSecurityPolicy.normalizeSha256(sumsSha256),
                UpdateSecurityPolicy.normalizeSha256(apiSha256)
        };
        for (String candidate : sources) {
            if (candidate == null) {
                continue;
            }
            if (chosen == null) {
                chosen = candidate;
            } else if (!UpdateSecurityPolicy.constantTimeEqualsHex(chosen, candidate)) {
                return null;
            }
        }
        return chosen;
    }

    public static String selectPreferredAbi(Iterable<String> availableAbis, String[] supportedAbis) {
        if (availableAbis == null) {
            return null;
        }
        Map<String, String> normalizedMap = new HashMap<>();
        for (String abi : availableAbis) {
            if (abi != null && !abi.trim().isEmpty()) {
                normalizedMap.put(abi.trim().toLowerCase(Locale.US), abi.trim());
            }
        }
        if (supportedAbis != null) {
            for (String deviceAbi : supportedAbis) {
                if (deviceAbi == null) {
                    continue;
                }
                String key = deviceAbi.trim().toLowerCase(Locale.US);
                if (normalizedMap.containsKey(key)) {
                    return normalizedMap.get(key);
                }
            }
        }
        return normalizedMap.get("universal");
    }

    public static Map<String, String> parseSha256Sums(String content) {
        if (content == null || content.trim().isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, String> result = new HashMap<>();
        String[] lines = content.split("\\r?\\n");
        for (String rawLine : lines) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            Matcher matcher = SHA256_LINE_PATTERN.matcher(line);
            if (!matcher.matches()) {
                continue;
            }
            String digest = UpdateSecurityPolicy.normalizeSha256(matcher.group(1));
            String fileName = matcher.group(2).trim();
            int slashIdx = Math.max(fileName.lastIndexOf('/'), fileName.lastIndexOf('\\'));
            if (slashIdx >= 0 && slashIdx + 1 < fileName.length()) {
                fileName = fileName.substring(slashIdx + 1);
            }
            if (digest != null && !fileName.isEmpty()) {
                result.put(fileName, digest);
            }
        }
        return result;
    }

    public static boolean isReleaseApkAssetName(String name) {
        if (name == null) {
            return false;
        }
        String lower = name.toLowerCase(Locale.US);
        return lower.endsWith(".apk") && !lower.endsWith("-debug.apk");
    }

    public static String detectAbiFromFileName(String fileName) {
        if (fileName == null) {
            return null;
        }
        String lower = fileName.toLowerCase(Locale.US);
        if (!lower.endsWith(".apk")) {
            return null;
        }
        String withoutExt = lower.substring(0, lower.length() - 4);
        for (String abi : KNOWN_ABIS) {
            if (withoutExt.endsWith("-" + abi) || withoutExt.endsWith("_" + abi)) {
                return abi;
            }
        }
        return null;
    }

    public static long parseVersionCodeFromFileName(String fileName) {
        if (fileName == null) {
            return 0L;
        }
        Matcher matcher = APK_VERSION_CODE_PATTERN.matcher(fileName);
        if (matcher.find()) {
            try {
                return Long.parseLong(matcher.group(1));
            } catch (NumberFormatException ignored) {
            }
        }
        Matcher fallback = APK_VERSION_CODE_FALLBACK_PATTERN.matcher(fileName);
        if (fallback.find()) {
            try {
                return Long.parseLong(fallback.group(1));
            } catch (NumberFormatException ignored) {
            }
        }
        return 0L;
    }

    public static String normalizeGitHubAssetName(String name) {
        if (name == null) {
            return "";
        }
        return GITHUB_UNSAFE_ASSET_CHARS.matcher(name.trim()).replaceAll(".");
    }

    private static String lookupSha256Sum(Map<String, String> sha256SumsMap, String assetName, String metaAssetName) {
        if (sha256SumsMap == null || sha256SumsMap.isEmpty()) {
            return null;
        }
        if (assetName != null) {
            String direct = sha256SumsMap.get(assetName);
            if (direct != null) {
                return direct;
            }
        }
        if (metaAssetName != null) {
            String byMeta = sha256SumsMap.get(metaAssetName);
            if (byMeta != null) {
                return byMeta;
            }
        }
        String normalizedAsset = normalizeGitHubAssetName(assetName);
        if (!normalizedAsset.isEmpty()) {
            for (Map.Entry<String, String> entry : sha256SumsMap.entrySet()) {
                if (normalizedAsset.equals(normalizeGitHubAssetName(entry.getKey()))) {
                    return entry.getValue();
                }
            }
        }
        return null;
    }

    public static String normalizeVersionName(String tagName) {
        if (tagName == null) {
            return "";
        }
        String trimmed = tagName.trim();
        if (trimmed.length() > 1 && (trimmed.charAt(0) == 'v' || trimmed.charAt(0) == 'V')) {
            return trimmed.substring(1);
        }
        return trimmed;
    }

    private static String optString(JsonObject obj, String key, String fallback) {
        JsonElement el = obj.get(key);
        if (el == null || el.isJsonNull() || !el.isJsonPrimitive()) {
            return fallback;
        }
        return el.getAsString();
    }

    private static long optLong(JsonObject obj, String key, long fallback) {
        JsonElement el = obj.get(key);
        if (el == null || el.isJsonNull() || !el.isJsonPrimitive()) {
            return fallback;
        }
        try {
            return el.getAsLong();
        } catch (Exception e) {
            return fallback;
        }
    }

    private static boolean optBoolean(JsonObject obj, String key, boolean fallback) {
        JsonElement el = obj.get(key);
        if (el == null || el.isJsonNull() || !el.isJsonPrimitive()) {
            return fallback;
        }
        try {
            return el.getAsBoolean();
        } catch (Exception e) {
            return fallback;
        }
    }
}
