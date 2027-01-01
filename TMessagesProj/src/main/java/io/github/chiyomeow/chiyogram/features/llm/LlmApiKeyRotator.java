package io.github.chiyomeow.chiyogram.features.llm;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;

/**
 * Thread-safe round-robin rotator over comma-separated LLM API keys.
 *
 * <p>Safely resets rotation state whenever the active provider preset or raw key list changes,
 * guaranteeing concurrent callers never observe stale keys or out-of-bounds indices.
 */
public final class LlmApiKeyRotator {

    private int cachedPreset = Integer.MIN_VALUE;
    private String cachedRawKeys = null;
    private List<String> parsedKeys = Collections.emptyList();
    private int nextIndex = 0;

    public static List<String> parseKeys(String rawKeys) {
        if (rawKeys == null || rawKeys.trim().isEmpty()) {
            return Collections.emptyList();
        }
        String[] parts = rawKeys.split(",");
        LinkedHashSet<String> unique = new LinkedHashSet<>();
        for (String part : parts) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                unique.add(trimmed);
            }
        }
        return unique.isEmpty()
                ? Collections.emptyList()
                : Collections.unmodifiableList(new ArrayList<>(unique));
    }

    public synchronized String nextKey(int presetId, String rawKeys) {
        String normalizedRaw = rawKeys != null ? rawKeys : "";
        if (cachedPreset != presetId || !Objects.equals(cachedRawKeys, normalizedRaw)) {
            parsedKeys = parseKeys(normalizedRaw);
            cachedPreset = presetId;
            cachedRawKeys = normalizedRaw;
            nextIndex = 0;
        }
        if (parsedKeys.isEmpty()) {
            return null;
        }
        int idx = nextIndex % parsedKeys.size();
        nextIndex = (idx + 1) % parsedKeys.size();
        return parsedKeys.get(idx);
    }

    public synchronized void reset() {
        cachedPreset = Integer.MIN_VALUE;
        cachedRawKeys = null;
        parsedKeys = Collections.emptyList();
        nextIndex = 0;
    }
}
