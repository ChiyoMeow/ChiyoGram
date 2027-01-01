package io.github.chiyomeow.chiyogram.features.translator;

/**
 * Structured exception hierarchy for ChiyoGram translation engines.
 */
public final class TranslationException extends Exception {

    public enum ErrorCode {
        RATE_LIMITED,
        SERVICE_UNAVAILABLE,
        INVALID_API_KEY,
        CLIENT_ERROR,
        UNSUPPORTED_LANGUAGE,
        NETWORK_ERROR,
        CANCELLED,
        RESPONSE_PARSE_ERROR,
        UNKNOWN
    }

    private final ErrorCode errorCode;
    private final int httpStatusCode;
    private final boolean promptApiKey;

    public TranslationException(ErrorCode errorCode, String message) {
        this(errorCode, message, 0, false, null);
    }

    public TranslationException(ErrorCode errorCode, String message, int httpStatusCode, boolean promptApiKey, Throwable cause) {
        super(message, cause);
        this.errorCode = errorCode != null ? errorCode : ErrorCode.UNKNOWN;
        this.httpStatusCode = httpStatusCode;
        this.promptApiKey = promptApiKey;
    }

    public static TranslationException cancelled() {
        return new TranslationException(ErrorCode.CANCELLED, "Translation cancelled", 0, false, null);
    }

    public static TranslationException rateLimited(String message, int httpCode) {
        return new TranslationException(ErrorCode.RATE_LIMITED, message, httpCode, false, null);
    }

    public static TranslationException serviceUnavailable(String message, int httpCode, boolean promptApiKey) {
        return new TranslationException(ErrorCode.SERVICE_UNAVAILABLE, message, httpCode, promptApiKey, null);
    }

    public static TranslationException invalidApiKey(String message, int httpCode) {
        return new TranslationException(ErrorCode.INVALID_API_KEY, message, httpCode, true, null);
    }

    public static TranslationException clientError(String message, int httpCode) {
        return new TranslationException(ErrorCode.CLIENT_ERROR, message, httpCode, false, null);
    }

    public static TranslationException unsupportedLanguage(String language) {
        return new TranslationException(ErrorCode.UNSUPPORTED_LANGUAGE, "Unsupported language: " + language, 0, false, null);
    }

    public static TranslationException networkError(String message, Throwable cause) {
        return new TranslationException(ErrorCode.NETWORK_ERROR, message, 0, false, cause);
    }

    public static TranslationException parseError(String message, Throwable cause) {
        return new TranslationException(ErrorCode.RESPONSE_PARSE_ERROR, message, 0, false, cause);
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }

    public int getHttpStatusCode() {
        return httpStatusCode;
    }

    public boolean shouldPromptApiKey() {
        return promptApiKey;
    }

    public boolean isCancelled() {
        return errorCode == ErrorCode.CANCELLED;
    }

    public boolean isTerminal() {
        return errorCode == ErrorCode.CANCELLED
                || errorCode == ErrorCode.UNSUPPORTED_LANGUAGE
                || errorCode == ErrorCode.INVALID_API_KEY
                || errorCode == ErrorCode.CLIENT_ERROR;
    }
}
