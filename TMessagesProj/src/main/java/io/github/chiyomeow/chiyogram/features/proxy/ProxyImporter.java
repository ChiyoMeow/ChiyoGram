package io.github.chiyomeow.chiyogram.features.proxy;

import static org.telegram.messenger.LocaleController.getString;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;

import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.SharedConfig;
import org.telegram.utils.proxy.ProxySettings;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import io.github.chiyomeow.chiyogram.ui.dialogs.AlertHelper;

/**
 * Clipboard proxy importer supporting plaintext and Base64-encoded Telegram proxy links
 * ({@code tg://proxy}, {@code tg://socks}, {@code https://t.me/proxy}, {@code https://t.me/socks})
 * with strict pure-Java URI, host, port ({@code 1..65535}), and MTProto secret validation.
 * Extracted from legacy {@code ProxyUtil.kt}.
 */
public final class ProxyImporter {

    private static final int MIN_PORT = 1;
    private static final int MAX_PORT = 65535;
    private static final int MAX_HOST_LENGTH = 255;

    public record ParsedProxyLink(
            boolean mtproto,
            String server,
            int port,
            String user,
            String password,
            String secret
    ) {
    }

    private ProxyImporter() {
    }

    /**
     * Returns {@code true} only when {@code token} is a syntactically valid, importable Telegram
     * MTProto or SOCKS5 proxy link with a valid server address, port in {@code 1..65535}, and
     * (for MTProto links) a non-empty secret.
     */
    public static boolean isSupportedProxyLink(@Nullable String token) {
        return tryParseProxyLink(token) != null;
    }

    /**
     * Parses and strictly validates a Telegram proxy URL.
     *
     * @throws IllegalArgumentException if scheme/host/path, server, port, or required MTProto
     *                                  secret is invalid.
     */
    public static ParsedProxyLink parseAndValidateProxyLink(@Nullable String rawUrl) {
        if (rawUrl == null) {
            throw new IllegalArgumentException("Empty proxy link");
        }
        String trimmed = rawUrl.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException("Empty proxy link");
        }

        URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Malformed proxy URI");
        }

        String scheme = uri.getScheme() != null ? uri.getScheme().toLowerCase(Locale.ROOT) : "";
        String host = uri.getHost() != null ? uri.getHost().toLowerCase(Locale.ROOT) : "";
        String path = uri.getPath() != null ? uri.getPath() : "";

        boolean mtproto;
        if ("tg".equals(scheme)) {
            if (!path.isEmpty() && !"/".equals(path)) {
                throw new IllegalArgumentException("Unsupported tg:// proxy path");
            }
            if ("proxy".equals(host)) {
                mtproto = true;
            } else if ("socks".equals(host)) {
                mtproto = false;
            } else {
                throw new IllegalArgumentException("Unsupported tg:// proxy host");
            }
        } else if ("https".equals(scheme) && "t.me".equals(host)) {
            if ("/proxy".equals(path)) {
                mtproto = true;
            } else if ("/socks".equals(path)) {
                mtproto = false;
            } else {
                throw new IllegalArgumentException("Unsupported t.me proxy path");
            }
        } else {
            throw new IllegalArgumentException("Unsupported proxy URL scheme or host");
        }

        Map<String, String> params = parseQueryParams(uri.getRawQuery());
        String server = validateServer(params.get("server"));
        int port = validatePort(params.get("port"));
        String secret = params.getOrDefault("secret", "").trim();
        String user = params.getOrDefault("user", "");
        String password = params.getOrDefault("pass", "");

        if (mtproto) {
            if (secret.isEmpty() || containsControlOrWhitespace(secret)) {
                throw new IllegalArgumentException("Missing or invalid MTProto secret");
            }
            return new ParsedProxyLink(true, server, port, "", "", secret);
        }
        return new ParsedProxyLink(false, server, port, user, password, "");
    }

    @Nullable
    public static ParsedProxyLink tryParseProxyLink(@Nullable String rawUrl) {
        try {
            return parseAndValidateProxyLink(rawUrl);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    /**
     * Extracts strictly valid proxy link tokens from {@code rawText}, automatically falling back
     * to Base64 decoding when no valid plaintext proxy links are present.
     */
    public static List<String> extractProxyLinks(@Nullable String rawText) {
        if (rawText == null) {
            return Collections.emptyList();
        }
        String trimmed = rawText.trim();
        if (trimmed.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> direct = extractLinksFromPlainText(trimmed, true);
        if (!direct.isEmpty()) {
            return direct;
        }
        String decoded = tryDecodeBase64(trimmed);
        if (decoded == null || decoded.isEmpty()) {
            return Collections.emptyList();
        }
        return extractLinksFromPlainText(decoded, true);
    }

    public static void importFromClipboard(Activity ctx) {
        ClipboardManager clipboard = (ClipboardManager) ApplicationLoader.applicationContext
                .getSystemService(Context.CLIPBOARD_SERVICE);
        String text = null;
        if (clipboard != null) {
            ClipData clip = clipboard.getPrimaryClip();
            if (clip != null && clip.getItemCount() > 0 && clip.getItemAt(0).getText() != null) {
                text = clip.getItemAt(0).getText().toString();
            }
        }

        List<String> candidates = extractCandidateLinks(text);
        List<SharedConfig.ProxyInfo> proxies = new ArrayList<>();
        boolean hadParseError = false;

        for (String line : candidates) {
            try {
                ParsedProxyLink parsed = parseAndValidateProxyLink(line);
                ProxySettings settings = ProxySettings.builder()
                        .setAddress(parsed.server())
                        .setPort(parsed.port())
                        .setUser(parsed.user())
                        .setPassword(parsed.password())
                        .setSecret(parsed.secret())
                        .setType(parsed.mtproto() ? ProxySettings.Type.MTPROTO : ProxySettings.Type.SOCKS5)
                        .build();
                proxies.add(new SharedConfig.ProxyInfo(settings));
            } catch (Throwable t) {
                hadParseError = true;
                String msg = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
                AlertHelper.showToast(getString(R.string.BrokenLink) + ": " + msg);
            }
        }

        if (proxies.isEmpty()) {
            if (!hadParseError) {
                AlertHelper.showToast(getString(R.string.BrokenLink));
            }
            return;
        }

        if (!hadParseError) {
            StringBuilder addresses = new StringBuilder();
            for (int i = 0; i < proxies.size(); i++) {
                if (i > 0) {
                    addresses.append('\n');
                }
                addresses.append(proxies.get(i).settings.getAddress());
            }
            AlertHelper.showSimpleAlert(ctx, getString(R.string.ImportedProxies) + "\n\n" + addresses);
        }

        for (SharedConfig.ProxyInfo proxy : proxies) {
            SharedConfig.addProxy(proxy);
        }
        AndroidUtilities.runOnUIThread(() ->
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged));
    }

    private static List<String> extractCandidateLinks(@Nullable String rawText) {
        if (rawText == null) {
            return Collections.emptyList();
        }
        String trimmed = rawText.trim();
        if (trimmed.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> direct = extractLinksFromPlainText(trimmed, false);
        if (!direct.isEmpty()) {
            return direct;
        }
        String decoded = tryDecodeBase64(trimmed);
        if (decoded == null || decoded.isEmpty()) {
            return Collections.emptyList();
        }
        return extractLinksFromPlainText(decoded, false);
    }

    private static List<String> extractLinksFromPlainText(String text, boolean requireValid) {
        List<String> result = new ArrayList<>();
        String[] lines = text.split("\\r?\\n");
        for (String line : lines) {
            String[] tokens = line.split("\\s+");
            for (String token : tokens) {
                String cleaned = token.trim();
                if (cleaned.isEmpty()) {
                    continue;
                }
                if (requireValid ? isSupportedProxyLink(cleaned) : hasProxyEndpointPrefix(cleaned)) {
                    result.add(cleaned);
                }
            }
        }
        return result;
    }

    private static boolean hasProxyEndpointPrefix(String token) {
        String lower = token.toLowerCase(Locale.ROOT);
        return lower.equals("tg://proxy") || lower.startsWith("tg://proxy?")
                || lower.equals("tg://socks") || lower.startsWith("tg://socks?")
                || lower.equals("https://t.me/proxy") || lower.startsWith("https://t.me/proxy?")
                || lower.equals("https://t.me/socks") || lower.startsWith("https://t.me/socks?");
    }

    private static String validateServer(@Nullable String rawServer) {
        if (rawServer == null) {
            throw new IllegalArgumentException("Missing proxy server");
        }
        String server = rawServer.trim();
        if (server.isEmpty() || server.length() > MAX_HOST_LENGTH || containsControlOrWhitespace(server)) {
            throw new IllegalArgumentException("Invalid proxy server");
        }
        // Strip optional IPv6 brackets for validation while rejecting arbitrary URL delimiters.
        String hostBody = server;
        if (hostBody.startsWith("[") || hostBody.endsWith("]")) {
            if (!hostBody.startsWith("[") || !hostBody.endsWith("]") || hostBody.length() <= 2) {
                throw new IllegalArgumentException("Invalid bracketed IPv6 server");
            }
            hostBody = hostBody.substring(1, hostBody.length() - 1);
        }
        if (hostBody.isEmpty()) {
            throw new IllegalArgumentException("Empty proxy server");
        }
        for (int i = 0; i < hostBody.length(); i++) {
            char c = hostBody.charAt(i);
            boolean validChar = (c >= 'a' && c <= 'z')
                    || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9')
                    || c == '.' || c == '-' || c == ':';
            if (!validChar) {
                throw new IllegalArgumentException("Invalid character in proxy server");
            }
        }
        if (hostBody.startsWith(".") || hostBody.endsWith(".") || hostBody.contains("..")) {
            throw new IllegalArgumentException("Invalid proxy hostname");
        }
        return server;
    }

    private static int validatePort(@Nullable String rawPort) {
        if (rawPort == null) {
            throw new IllegalArgumentException("Missing proxy port");
        }
        String trimmed = rawPort.trim();
        if (trimmed.isEmpty() || trimmed.length() > 5) {
            throw new IllegalArgumentException("Invalid proxy port");
        }
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (c < '0' || c > '9') {
                throw new IllegalArgumentException("Non-numeric proxy port");
            }
        }
        int port = Integer.parseInt(trimmed);
        if (port < MIN_PORT || port > MAX_PORT) {
            throw new IllegalArgumentException("Proxy port out of range");
        }
        return port;
    }

    private static boolean containsControlOrWhitespace(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c <= 0x20 || c == 0x7F) {
                return true;
            }
        }
        return false;
    }

    private static Map<String, String> parseQueryParams(@Nullable String rawQuery) {
        if (rawQuery == null || rawQuery.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, String> map = new LinkedHashMap<>();
        String[] pairs = rawQuery.split("&");
        for (String pair : pairs) {
            if (pair.isEmpty()) {
                continue;
            }
            int eq = pair.indexOf('=');
            String rawKey = eq >= 0 ? pair.substring(0, eq) : pair;
            String rawValue = eq >= 0 ? pair.substring(eq + 1) : "";
            try {
                String key = URLDecoder.decode(rawKey, StandardCharsets.UTF_8.name());
                String value = URLDecoder.decode(rawValue, StandardCharsets.UTF_8.name());
                map.put(key, value);
            } catch (Exception e) {
                throw new IllegalArgumentException("Malformed percent-encoding in proxy query");
            }
        }
        return map;
    }

    @Nullable
    private static String tryDecodeBase64(String input) {
        String compact = input.replaceAll("\\s+", "");
        if (compact.isEmpty()) {
            return null;
        }
        try {
            return new String(Base64.getDecoder().decode(compact), StandardCharsets.UTF_8).trim();
        } catch (IllegalArgumentException ignored) {
            try {
                return new String(Base64.getUrlDecoder().decode(compact), StandardCharsets.UTF_8).trim();
            } catch (IllegalArgumentException ignoredAgain) {
                return null;
            }
        }
    }
}
