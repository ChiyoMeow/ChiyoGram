package io.github.chiyomeow.chiyogram.features.llm;

import java.util.Locale;
import java.util.regex.Pattern;

import okhttp3.HttpUrl;

/**
 * Privacy-enforcing log formatter for LLM translation requests and diagnostics.
 *
 * <p>Permitted fields: provider preset ID, HTTP status code, duration in milliseconds,
 * retry/attempt count, message count, and redacted host-only endpoint identifiers.
 *
 * <p>Strictly forbidden fields: API keys (including partial suffixes), chat contents,
 * conversation context, custom system/user prompts, raw request/response JSON payloads,
 * and unredacted custom URLs (userinfo, paths, or query parameters).
 */
public final class LlmLogSanitizer {

    private static final int MAX_MODEL_LOG_LENGTH = 80;
    private static final Pattern BEARER_PATTERN =
            Pattern.compile("(?i)(Bearer\\s+)[^\\s,;\"']+");
    private static final Pattern USERINFO_PATTERN =
            Pattern.compile("(https?://)([^/@\\s]+)@");
    private static final Pattern SENSITIVE_QUERY_PARAM_PATTERN =
            Pattern.compile("(?i)([?&](?:key|api_key|apikey|token|access_token|secret|auth|password)=)[^&#\\s]*");
    private static final Pattern API_KEY_TOKEN_PATTERN =
            Pattern.compile("\\b(?:sk-[A-Za-z0-9_\\-]{8,}|AIza[0-9A-Za-z_\\-]{16,}|gsk_[A-Za-z0-9_\\-]{8,}|xai-[A-Za-z0-9_\\-]{8,}|csk-[A-Za-z0-9_\\-]{8,}|or-[A-Za-z0-9_\\-]{8,})\\b");

    private LlmLogSanitizer() {
    }

    public static String formatRequestStart(
            int providerPreset,
            String model,
            int messageCount,
            boolean hasContext,
            int attempt
    ) {
        return String.format(
                Locale.ROOT,
                "LLM request: preset=%d model=%s messages=%d context=%s attempt=%d",
                providerPreset,
                sanitizeModelForLog(model),
                Math.max(0, messageCount),
                hasContext,
                Math.max(1, attempt)
        );
    }

    public static String formatRequestResult(
            int providerPreset,
            int httpStatusCode,
            long durationMs,
            boolean success
    ) {
        return String.format(
                Locale.ROOT,
                "LLM response: preset=%d http=%d durationMs=%d success=%s",
                providerPreset,
                httpStatusCode,
                Math.max(0L, durationMs),
                success
        );
    }

    public static String formatRetry(
            int providerPreset,
            int retryCount,
            long waitMs,
            String reasonCode
    ) {
        String safeReason = (reasonCode == null || reasonCode.trim().isEmpty())
                ? "error"
                : reasonCode.trim().replaceAll("[^A-Za-z0-9_\\-]", "_");
        return String.format(
                Locale.ROOT,
                "LLM retry: preset=%d retry=%d waitMs=%d reason=%s",
                providerPreset,
                Math.max(0, retryCount),
                Math.max(0L, waitMs),
                safeReason
        );
    }

    public static String formatOptionalParamsFallback(String model) {
        return "LLM HTTP 400 with optional parameters; retrying without them for model="
                + sanitizeModelForLog(model);
    }

    /**
     * Strips userinfo, path, query, and fragment from a URL so only {@code scheme://host[:port]}
     * can ever appear in diagnostics.
     */
    public static String sanitizeUrlForLog(String rawUrl) {
        if (rawUrl == null || rawUrl.trim().isEmpty()) {
            return "<empty-url>";
        }
        HttpUrl parsed = HttpUrl.parse(rawUrl.trim());
        if (parsed == null || parsed.host().isEmpty()) {
            return "<invalid-url>";
        }
        int defaultPort = HttpUrl.defaultPort(parsed.scheme());
        if (parsed.port() == defaultPort) {
            return parsed.scheme() + "://" + parsed.host();
        }
        return parsed.scheme() + "://" + parsed.host() + ":" + parsed.port();
    }

    public static String sanitizeModelForLog(String model) {
        if (model == null || model.trim().isEmpty()) {
            return "<unset>";
        }
        String cleaned = model.trim().replace('\r', ' ').replace('\n', ' ');
        if (cleaned.length() > MAX_MODEL_LOG_LENGTH) {
            return cleaned.substring(0, MAX_MODEL_LOG_LENGTH) + "...";
        }
        return cleaned;
    }

    /**
     * Redacts bearer headers, known API key patterns, URL credentials, sensitive query values,
     * and any caller-supplied secret values from an error string before logging.
     */
    public static String sanitizeErrorForLog(String message, String... knownSecrets) {
        if (message == null || message.isEmpty()) {
            return "";
        }
        String sanitized = message;
        if (knownSecrets != null) {
            for (String secret : knownSecrets) {
                if (secret != null && !secret.isEmpty()) {
                    sanitized = sanitized.replace(secret, "[REDACTED]");
                }
            }
        }
        sanitized = BEARER_PATTERN.matcher(sanitized).replaceAll("$1[REDACTED]");
        sanitized = USERINFO_PATTERN.matcher(sanitized).replaceAll("$1[REDACTED]@");
        sanitized = SENSITIVE_QUERY_PARAM_PATTERN.matcher(sanitized).replaceAll("$1[REDACTED]");
        sanitized = API_KEY_TOKEN_PATTERN.matcher(sanitized).replaceAll("[REDACTED]");
        return sanitized;
    }
}
