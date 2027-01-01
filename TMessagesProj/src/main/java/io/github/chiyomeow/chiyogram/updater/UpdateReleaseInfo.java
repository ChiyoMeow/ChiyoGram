package io.github.chiyomeow.chiyogram.updater;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

public final class UpdateReleaseInfo {

    public final String tagName;
    public final String releaseName;
    public final String versionName;
    public final long versionCode;
    public final boolean prerelease;
    public final String releaseNotes;
    public final String htmlUrl;
    public final String publishedAt;
    public final String selectedAbi;
    public final String assetName;
    public final String downloadUrl;
    public final long assetSize;
    public final String expectedSha256;

    public UpdateReleaseInfo(
            String tagName,
            String releaseName,
            String versionName,
            long versionCode,
            boolean prerelease,
            String releaseNotes,
            String htmlUrl,
            String publishedAt,
            String selectedAbi,
            String assetName,
            String downloadUrl,
            long assetSize,
            String expectedSha256
    ) {
        this.tagName = tagName != null ? tagName : "";
        this.releaseName = releaseName != null ? releaseName : "";
        this.versionName = versionName != null ? versionName : "";
        this.versionCode = versionCode;
        this.prerelease = prerelease;
        this.releaseNotes = releaseNotes != null ? releaseNotes : "";
        this.htmlUrl = htmlUrl != null && !htmlUrl.isEmpty() ? htmlUrl : UpdateSecurityPolicy.RELEASES_HTML_URL;
        this.publishedAt = publishedAt != null ? publishedAt : "";
        this.selectedAbi = selectedAbi != null ? selectedAbi : "universal";
        this.assetName = assetName != null ? assetName : "";
        this.downloadUrl = downloadUrl != null ? downloadUrl : "";
        this.assetSize = Math.max(0L, assetSize);
        this.expectedSha256 = expectedSha256 != null ? expectedSha256 : "";
    }

    public String toJsonString() {
        JsonObject obj = new JsonObject();
        obj.addProperty("tag_name", tagName);
        obj.addProperty("release_name", releaseName);
        obj.addProperty("version_name", versionName);
        obj.addProperty("version_code", versionCode);
        obj.addProperty("prerelease", prerelease);
        obj.addProperty("release_notes", releaseNotes);
        obj.addProperty("html_url", htmlUrl);
        obj.addProperty("published_at", publishedAt);
        obj.addProperty("selected_abi", selectedAbi);
        obj.addProperty("asset_name", assetName);
        obj.addProperty("download_url", downloadUrl);
        obj.addProperty("asset_size", assetSize);
        obj.addProperty("expected_sha256", expectedSha256);
        return obj.toString();
    }

    public static UpdateReleaseInfo fromJsonString(String json) {
        if (json == null || json.isEmpty()) {
            return null;
        }
        try {
            JsonElement root = JsonParser.parseString(json);
            if (!root.isJsonObject()) {
                return null;
            }
            JsonObject obj = root.getAsJsonObject();
            long versionCode = optLong(obj, "version_code", 0L);
            String downloadUrl = optString(obj, "download_url", "");
            String expectedSha256 = UpdateSecurityPolicy.normalizeSha256(optString(obj, "expected_sha256", ""));
            if (versionCode <= 0 || !UpdateSecurityPolicy.isAllowedDownloadUrl(downloadUrl) || expectedSha256 == null) {
                return null;
            }
            return new UpdateReleaseInfo(
                    optString(obj, "tag_name", ""),
                    optString(obj, "release_name", ""),
                    optString(obj, "version_name", ""),
                    versionCode,
                    optBoolean(obj, "prerelease", false),
                    optString(obj, "release_notes", ""),
                    optString(obj, "html_url", UpdateSecurityPolicy.RELEASES_HTML_URL),
                    optString(obj, "published_at", ""),
                    optString(obj, "selected_abi", "universal"),
                    optString(obj, "asset_name", ""),
                    downloadUrl,
                    optLong(obj, "asset_size", 0L),
                    expectedSha256
            );
        } catch (Exception e) {
            return null;
        }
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
