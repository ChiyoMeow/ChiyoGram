package io.github.chiyomeow.chiyogram.features.llm;

/**
 * Immutable chat message entry for LLM translation requests.
 */
public record LlmMessage(String role, String content) {

    public LlmMessage {
        role = role != null ? role : "user";
        content = content != null ? content : "";
    }
}
