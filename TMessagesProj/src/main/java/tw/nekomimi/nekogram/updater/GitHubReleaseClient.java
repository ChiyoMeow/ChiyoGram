package tw.nekomimi.nekogram.updater;

import android.text.TextUtils;

import org.telegram.messenger.BuildConfig;
import org.telegram.messenger.SharedConfig;
import org.telegram.utils.proxy.ProxySettings;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import okhttp3.Call;
import okhttp3.ConnectionSpec;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

import io.github.chiyomeow.chiyogram.updater.UpdateSecurityPolicy;

public final class GitHubReleaseClient {

    private static final String GITHUB_ACCEPT_HEADER = "application/vnd.github+json";
    private static final String GITHUB_API_VERSION = "2022-11-28";
    private static final String USER_AGENT =
            "ChiyoGram/" + BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")";

    public interface DownloadProgressListener {
        void onProgress(long downloadedBytes, long totalBytes);
    }

    public static final class ApiResponse {
        public final int statusCode;
        public final String body;
        public final String etag;
        public final boolean notModified;
        public final boolean notFound;
        public final boolean rateLimited;
        public final long rateLimitResetEpochMs;
        public final String errorMessage;

        private ApiResponse(
                int statusCode,
                String body,
                String etag,
                boolean notModified,
                boolean notFound,
                boolean rateLimited,
                long rateLimitResetEpochMs,
                String errorMessage
        ) {
            this.statusCode = statusCode;
            this.body = body;
            this.etag = etag;
            this.notModified = notModified;
            this.notFound = notFound;
            this.rateLimited = rateLimited;
            this.rateLimitResetEpochMs = rateLimitResetEpochMs;
            this.errorMessage = errorMessage;
        }

        public boolean isSuccess() {
            return errorMessage == null && !rateLimited && (notModified || notFound || (statusCode >= 200 && statusCode < 300));
        }

        static ApiResponse ok(int code, String body, String etag) {
            return new ApiResponse(code, body, etag, false, false, false, 0L, null);
        }

        static ApiResponse notModified(String etag) {
            return new ApiResponse(304, null, etag, true, false, false, 0L, null);
        }

        static ApiResponse notFound() {
            return new ApiResponse(404, null, null, false, true, false, 0L, null);
        }

        static ApiResponse rateLimited(int code, long resetEpochMs) {
            return new ApiResponse(code, null, null, false, false, true, resetEpochMs, "GitHub API rate limit exceeded");
        }

        static ApiResponse error(int code, String message) {
            return new ApiResponse(code, null, null, false, false, false, 0L, message);
        }
    }

    public ApiResponse fetchReleasesJson(boolean includePrerelease, String etag) {
        String apiUrl = includePrerelease
                ? UpdateSecurityPolicy.RELEASES_LIST_API_URL
                : UpdateSecurityPolicy.LATEST_RELEASE_API_URL;
        if (!UpdateSecurityPolicy.isAllowedApiUrl(apiUrl)) {
            return ApiResponse.error(0, "Disallowed API URL");
        }

        OkHttpClient client = createClient(false);
        Request.Builder reqBuilder = new Request.Builder()
                .url(apiUrl)
                .get()
                .header("Accept", GITHUB_ACCEPT_HEADER)
                .header("X-GitHub-Api-Version", GITHUB_API_VERSION)
                .header("User-Agent", USER_AGENT);
        if (!TextUtils.isEmpty(etag)) {
            reqBuilder.header("If-None-Match", etag);
        }

        try (Response response = client.newCall(reqBuilder.build()).execute()) {
            int code = response.code();
            String newEtag = response.header("ETag");

            if (code == 304) {
                return ApiResponse.notModified(!TextUtils.isEmpty(newEtag) ? newEtag : etag);
            }
            if (code == 404) {
                return ApiResponse.notFound();
            }
            if (code == 403 || code == 429) {
                String remaining = response.header("X-RateLimit-Remaining");
                if (code == 429 || "0".equals(remaining)) {
                    long resetMs = parseRateLimitResetMs(response.header("X-RateLimit-Reset"));
                    return ApiResponse.rateLimited(code, resetMs);
                }
            }
            if (code < 200 || code >= 300) {
                return ApiResponse.error(code, "HTTP " + code);
            }

            ResponseBody body = response.body();
            if (body == null) {
                return ApiResponse.error(code, "Empty response body");
            }
            String text = readBoundedUtf8(body, UpdateSecurityPolicy.MAX_METADATA_BYTES);
            return ApiResponse.ok(code, text, newEtag);
        } catch (IOException e) {
            return ApiResponse.error(0, e.getMessage() != null ? e.getMessage() : "Network error");
        }
    }

    public String fetchSmallTextAsset(String downloadUrl) throws IOException {
        if (!UpdateSecurityPolicy.isAllowedDownloadUrl(downloadUrl)) {
            throw new IOException("Disallowed download URL");
        }
        OkHttpClient client = createClient(false);
        try (Response response = executeWithAllowedRedirects(client, downloadUrl, null, null)) {
            if (!response.isSuccessful()) {
                throw new IOException("HTTP " + response.code());
            }
            ResponseBody body = response.body();
            if (body == null) {
                throw new IOException("Empty asset body");
            }
            return readBoundedUtf8(body, UpdateSecurityPolicy.MAX_METADATA_BYTES);
        }
    }

    public void downloadApkToFile(
            String downloadUrl,
            File tempPartFile,
            long expectedSize,
            DownloadProgressListener progressListener,
            AtomicReference<Call> activeCallHolder,
            AtomicBoolean cancelled
    ) throws IOException {
        if (!UpdateSecurityPolicy.isAllowedDownloadUrl(downloadUrl)) {
            throw new IOException("Disallowed APK download URL");
        }
        if (tempPartFile == null) {
            throw new IOException("Invalid destination file");
        }
        File parent = tempPartFile.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("Failed to create updates directory");
        }
        if (tempPartFile.exists() && !tempPartFile.delete()) {
            throw new IOException("Failed to remove stale partial APK");
        }

        OkHttpClient client = createClient(true);
        boolean success = false;
        try (Response response = executeWithAllowedRedirects(client, downloadUrl, activeCallHolder, cancelled)) {
            if (!response.isSuccessful()) {
                throw new IOException("Download failed: HTTP " + response.code());
            }
            ResponseBody body = response.body();
            if (body == null) {
                throw new IOException("Empty APK response body");
            }
            long contentLength = body.contentLength();
            if (contentLength > UpdateSecurityPolicy.MAX_APK_BYTES) {
                throw new IOException("APK exceeds maximum allowed size");
            }
            if (expectedSize > 0L && contentLength > 0L && contentLength != expectedSize) {
                throw new IOException("Content-Length mismatch");
            }
            long reportedTotal = contentLength > 0L ? contentLength : expectedSize;

            try (InputStream in = body.byteStream();
                 FileOutputStream out = new FileOutputStream(tempPartFile)) {
                byte[] buffer = new byte[32 * 1024];
                long totalRead = 0L;
                long lastNotifyMs = 0L;
                int read;
                while ((read = in.read(buffer)) != -1) {
                    if ((cancelled != null && cancelled.get()) || Thread.currentThread().isInterrupted()) {
                        throw new IOException("Download cancelled");
                    }
                    totalRead += read;
                    if (totalRead > UpdateSecurityPolicy.MAX_APK_BYTES) {
                        throw new IOException("APK exceeded maximum allowed size during download");
                    }
                    out.write(buffer, 0, read);

                    long now = System.currentTimeMillis();
                    if (progressListener != null && (now - lastNotifyMs >= 100L || (reportedTotal > 0L && totalRead >= reportedTotal))) {
                        lastNotifyMs = now;
                        progressListener.onProgress(totalRead, reportedTotal);
                    }
                }
                out.flush();
                if (expectedSize > 0L && totalRead != expectedSize) {
                    throw new IOException("Downloaded byte count mismatch: expected " + expectedSize + ", got " + totalRead);
                }
                if (progressListener != null) {
                    progressListener.onProgress(totalRead, reportedTotal > 0L ? reportedTotal : totalRead);
                }
                success = true;
            }
        } finally {
            if (activeCallHolder != null) {
                activeCallHolder.set(null);
            }
            if (!success && tempPartFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                tempPartFile.delete();
            }
        }
    }

    private Response executeWithAllowedRedirects(
            OkHttpClient client,
            String initialUrl,
            AtomicReference<Call> activeCallHolder,
            AtomicBoolean cancelled
    ) throws IOException {
        String currentUrl = initialUrl;
        for (int redirectCount = 0; redirectCount <= UpdateSecurityPolicy.MAX_REDIRECTS; redirectCount++) {
            if ((cancelled != null && cancelled.get()) || Thread.currentThread().isInterrupted()) {
                throw new IOException("Download cancelled");
            }
            if (!UpdateSecurityPolicy.isAllowedDownloadUrl(currentUrl)) {
                throw new IOException("Redirect target blocked by host allowlist");
            }
            Request request = new Request.Builder()
                    .url(currentUrl)
                    .get()
                    .header("User-Agent", USER_AGENT)
                    .build();
            Call call = client.newCall(request);
            if (activeCallHolder != null) {
                activeCallHolder.set(call);
            }
            Response response = call.execute();
            int code = response.code();
            if (isRedirectCode(code)) {
                String location = response.header("Location");
                HttpUrl resolved = !TextUtils.isEmpty(location) ? response.request().url().resolve(location) : null;
                response.close();
                if (resolved == null) {
                    throw new IOException("Invalid redirect location");
                }
                currentUrl = resolved.toString();
                if (!UpdateSecurityPolicy.isAllowedDownloadUrl(currentUrl)) {
                    throw new IOException("Redirect target blocked by security policy");
                }
                continue;
            }
            return response;
        }
        throw new IOException("Too many redirects");
    }

    private static boolean isRedirectCode(int code) {
        return code == 301 || code == 302 || code == 303 || code == 307 || code == 308;
    }

    private static OkHttpClient createClient(boolean isLargeDownload) {
        OkHttpClient.Builder builder = new OkHttpClient.Builder()
                .connectionSpecs(Collections.singletonList(ConnectionSpec.MODERN_TLS))
                .followRedirects(false)
                .followSslRedirects(false)
                .connectTimeout(15, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .readTimeout(isLargeDownload ? 30 : 20, TimeUnit.SECONDS);

        if (!isLargeDownload) {
            builder.callTimeout(30, TimeUnit.SECONDS);
        }

        Proxy socksProxy = resolveTelegramSocksProxy();
        if (socksProxy != null) {
            builder.proxy(socksProxy);
        }

        return builder.build();
    }

    private static Proxy resolveTelegramSocksProxy() {
        try {
            if (!SharedConfig.isProxyEnabled()) {
                return null;
            }
            SharedConfig.ProxyInfo proxyInfo = SharedConfig.currentProxy;
            if (proxyInfo == null || proxyInfo.settings == null) {
                return null;
            }
            ProxySettings settings = proxyInfo.settings;
            // Only reuse unauthenticated SOCKS5 proxies; MTProto/WEB proxies cannot tunnel HTTPS.
            if (settings.getType() != ProxySettings.Type.SOCKS5
                    || !TextUtils.isEmpty(settings.getSecret())
                    || !TextUtils.isEmpty(settings.getUser())
                    || !TextUtils.isEmpty(settings.getPassword())) {
                return null;
            }
            String address = settings.getAddress();
            int port = settings.getPort();
            if (TextUtils.isEmpty(address) || port <= 0 || port > 65535) {
                return null;
            }
            return new Proxy(
                    Proxy.Type.SOCKS,
                    InetSocketAddress.createUnresolved(address.trim(), port)
            );
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String readBoundedUtf8(ResponseBody body, long maxBytes) throws IOException {
        long contentLength = body.contentLength();
        if (contentLength > maxBytes) {
            throw new IOException("Response exceeds max allowed size");
        }
        try (InputStream in = body.byteStream();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8 * 1024];
            long total = 0L;
            int read;
            while ((read = in.read(buffer)) != -1) {
                total += read;
                if (total > maxBytes) {
                    throw new IOException("Response exceeded max allowed size");
                }
                out.write(buffer, 0, read);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static long parseRateLimitResetMs(String headerValue) {
        long fallback = System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(15);
        if (TextUtils.isEmpty(headerValue)) {
            return fallback;
        }
        try {
            long epochSeconds = Long.parseLong(headerValue.trim());
            long resetMs = epochSeconds * 1000L;
            return resetMs > System.currentTimeMillis() ? resetMs : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
