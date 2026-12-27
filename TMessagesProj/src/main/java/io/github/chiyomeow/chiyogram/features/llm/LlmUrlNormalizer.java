package io.github.chiyomeow.chiyogram.features.llm;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import okhttp3.HttpUrl;

/**
 * URL normalization, validation, and credential-hygiene utilities for custom LLM endpoints.
 */
public final class LlmUrlNormalizer {

    private static final String HTTP_PREFIX = "http://";
    private static final String HTTPS_PREFIX = "https://";
    private static final String COMPLETIONS_SUFFIX = "/chat/completions";

    private static final Set<String> SENSITIVE_QUERY_KEYS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "key",
            "api_key",
            "apikey",
            "token",
            "access_token",
            "secret",
            "auth",
            "password",
            "passwd"
    )));

    private LlmUrlNormalizer() {
    }

    public static String normalizeBaseUrl(String url) {
        if (url == null) {
            return "";
        }
        String normalized = url.trim();
        if (normalized.isEmpty()) {
            return "";
        }

        if (!hasSupportedScheme(normalized)) {
            normalized = HTTPS_PREFIX + normalized;
        }

        normalized = trimTrailingSlashes(normalized);

        if (endsWithIgnoreCase(normalized, COMPLETIONS_SUFFIX)) {
            normalized = normalized.substring(0, normalized.length() - COMPLETIONS_SUFFIX.length());
            normalized = trimTrailingSlashes(normalized);
        }

        return normalized;
    }

    public static boolean isValidBaseUrl(String url) {
        String normalized = normalizeBaseUrl(url);
        if (normalized.isEmpty()) {
            return true;
        }
        return isValidNormalizedBaseUrl(normalized);
    }

    public static boolean isValidNormalizedBaseUrl(String url) {
        if (url == null) {
            return false;
        }
        HttpUrl parsed = HttpUrl.parse(url.trim());
        if (parsed == null || parsed.host().trim().isEmpty()) {
            return false;
        }
        String scheme = parsed.scheme();
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
            return false;
        }
        return !hasEmbeddedCredentialsOrSensitiveQuery(parsed);
    }

    public static boolean hasEmbeddedCredentialsOrSensitiveQuery(String url) {
        if (url == null || url.trim().isEmpty()) {
            return false;
        }
        String candidate = url.trim();
        if (!hasSupportedScheme(candidate)) {
            candidate = HTTPS_PREFIX + candidate;
        }
        HttpUrl parsed = HttpUrl.parse(candidate);
        return parsed != null && hasEmbeddedCredentialsOrSensitiveQuery(parsed);
    }

    private static boolean hasEmbeddedCredentialsOrSensitiveQuery(HttpUrl parsed) {
        if (!parsed.encodedUsername().isEmpty() || !parsed.encodedPassword().isEmpty()) {
            return true;
        }
        for (int i = 0; i < parsed.querySize(); i++) {
            String name = parsed.queryParameterName(i);
            if (name != null && SENSITIVE_QUERY_KEYS.contains(name.toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Strips embedded {@code user:pass@} credentials, sensitive query parameters, and fragments
     * from a custom URL before backup export so secrets in URLs are never exported unintentionally.
     *
     * @return sanitized URL, or {@code null} if the URL is non-empty and cannot be parsed safely.
     */
    public static String sanitizeForBackupExport(String url) {
        String normalized = normalizeBaseUrl(url);
        if (normalized.isEmpty()) {
            return "";
        }
        HttpUrl parsed = HttpUrl.parse(normalized);
        if (parsed == null || parsed.host().trim().isEmpty()) {
            return null;
        }
        if (!"http".equalsIgnoreCase(parsed.scheme()) && !"https".equalsIgnoreCase(parsed.scheme())) {
            return null;
        }
        HttpUrl.Builder builder = parsed.newBuilder()
                .username("")
                .password("")
                .fragment(null);
        if (parsed.querySize() > 0) {
            builder.query(null);
            for (int i = 0; i < parsed.querySize(); i++) {
                String name = parsed.queryParameterName(i);
                if (name != null && !SENSITIVE_QUERY_KEYS.contains(name.toLowerCase(Locale.ROOT))) {
                    builder.addQueryParameter(name, parsed.queryParameterValue(i));
                }
            }
        }
        return trimTrailingSlashes(builder.build().toString());
    }

    private static boolean hasSupportedScheme(String url) {
        return startsWithIgnoreCase(url, HTTP_PREFIX) || startsWithIgnoreCase(url, HTTPS_PREFIX);
    }

    private static String trimTrailingSlashes(String value) {
        int end = value.length();
        while (end > 0 && value.charAt(end - 1) == '/') {
            end--;
        }
        return value.substring(0, end);
    }

    private static boolean startsWithIgnoreCase(String value, String prefix) {
        return value.regionMatches(true, 0, prefix, 0, prefix.length());
    }

    private static boolean endsWithIgnoreCase(String value, String suffix) {
        int offset = value.length() - suffix.length();
        return offset >= 0 && value.regionMatches(true, offset, suffix, 0, suffix.length());
    }
}
