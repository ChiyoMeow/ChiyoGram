package io.github.chiyomeow.chiyogram.features.llm.net;

/**
 * Immutable transport/parse response wrapper for LLM HTTP requests.
 */
public record LlmResponse<T>(T data, String error, long durationMs, int httpCode) {

    public boolean isSuccess() {
        return error == null;
    }
}
