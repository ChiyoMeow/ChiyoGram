package io.github.chiyomeow.chiyogram.updater;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

public final class UpdateSecurityPolicy {

    public static final String REPO_OWNER = "ChiyoMeow";
    public static final String REPO_NAME = "ChiyoGram";
    public static final String LATEST_RELEASE_API_URL =
            "https://api.github.com/repos/" + REPO_OWNER + "/" + REPO_NAME + "/releases/latest";
    public static final String RELEASES_LIST_API_URL =
            "https://api.github.com/repos/" + REPO_OWNER + "/" + REPO_NAME + "/releases?per_page=10";
    public static final String RELEASES_HTML_URL =
            "https://github.com/" + REPO_OWNER + "/" + REPO_NAME + "/releases";

    public static final String METADATA_ASSET_NAME = "update-metadata.json";
    public static final String SHA256SUMS_ASSET_NAME = "SHA256SUMS.txt";

    public static final long MAX_METADATA_BYTES = 1024L * 1024L;
    public static final long MAX_APK_BYTES = 300L * 1024L * 1024L;
    public static final int MAX_REDIRECTS = 5;

    private static final Set<String> ALLOWED_API_HOSTS = Collections.singleton("api.github.com");
    private static final Set<String> ALLOWED_DOWNLOAD_HOSTS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "github.com",
            "objects.githubusercontent.com",
            "release-assets.githubusercontent.com",
            "github-releases.githubusercontent.com"
    )));

    private static final Pattern SHA256_HEX_PATTERN = Pattern.compile("^[0-9a-f]{64}$");
    private static final Pattern SAFE_ABI_PATTERN = Pattern.compile("^[a-z0-9_-]{1,32}$");

    private UpdateSecurityPolicy() {
    }

    public static boolean isAllowedApiUrl(String url) {
        return isAllowedHttpsUrl(url, ALLOWED_API_HOSTS);
    }

    public static boolean isAllowedDownloadUrl(String url) {
        return isAllowedHttpsUrl(url, ALLOWED_DOWNLOAD_HOSTS);
    }

    private static boolean isAllowedHttpsUrl(String url, Set<String> allowedHosts) {
        if (url == null || url.isEmpty()) {
            return false;
        }
        try {
            URI uri = URI.create(url.trim());
            String scheme = uri.getScheme();
            if (scheme == null || !"https".equalsIgnoreCase(scheme)) {
                return false;
            }
            if (uri.getUserInfo() != null) {
                return false;
            }
            int port = uri.getPort();
            if (port != -1 && port != 443) {
                return false;
            }
            String host = uri.getHost();
            if (host == null || host.isEmpty()) {
                return false;
            }
            return allowedHosts.contains(host.toLowerCase(Locale.US));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    public static String normalizeSha256(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim().toLowerCase(Locale.US);
        if (trimmed.startsWith("sha256:")) {
            trimmed = trimmed.substring("sha256:".length()).trim();
        }
        return SHA256_HEX_PATTERN.matcher(trimmed).matches() ? trimmed : null;
    }

    public static boolean isValidSha256Hex(String hex) {
        return normalizeSha256(hex) != null;
    }

    public static boolean constantTimeEqualsHex(String expectedHex, String actualHex) {
        String normExpected = normalizeSha256(expectedHex);
        String normActual = normalizeSha256(actualHex);
        if (normExpected == null || normActual == null) {
            return false;
        }
        return MessageDigest.isEqual(
                normExpected.getBytes(StandardCharsets.US_ASCII),
                normActual.getBytes(StandardCharsets.US_ASCII)
        );
    }

    public static String canonicalApkFileName(long versionCode, String abi) {
        String safeAbi = abi == null ? "universal" : abi.toLowerCase(Locale.US).trim();
        if (!SAFE_ABI_PATTERN.matcher(safeAbi).matches()) {
            safeAbi = "universal";
        }
        long safeVersionCode = Math.max(0L, versionCode);
        return "chiyogram-" + safeVersionCode + "-" + safeAbi + ".apk";
    }
}
