package io.github.chiyomeow.chiyogram.features.translator;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Per-item generation tracker pinning the normalized target language and provider identity from
 * translation submission through result write-back.
 *
 * <p>Prevents stale in-flight responses (e.g. an {@code en} request started before switching to
 * {@code ja}) from overwriting or mislabeling a newer translation, and cancels superseded handles
 * cleanly when the user switches target language or provider while a prior request is in flight.
 *
 * @param <K> logical item key (e.g. story key or photo message key)
 */
public final class PinnedTranslationTracker<K> {

    public record Submission(
            long generation,
            String targetLanguage,
            int providerId,
            boolean duplicate
    ) {
    }

    private static final class ActiveEntry {
        final long generation;
        final String targetLanguage;
        final int providerId;
        TranslationTaskHandle handle;

        ActiveEntry(long generation, String targetLanguage, int providerId) {
            this.generation = generation;
            this.targetLanguage = targetLanguage;
            this.providerId = providerId;
        }
    }

    private final Object lock = new Object();
    private final Map<K, ActiveEntry> activeByKey = new HashMap<>();
    private long nextGeneration = 0L;

    /**
     * Computes the canonical lowercase target language tag stored alongside translated items
     * (never blank even when {@code TRANSLATE_TO_LANG} follows the app locale).
     */
    public static String normalizeTargetLanguage(Locale targetLocale) {
        Locale effective = targetLocale != null ? targetLocale : ChiyoTranslator.resolveDefaultTargetLocale();
        return TranslationLocaleUtils.formatLocaleCode(effective).toLowerCase(Locale.ROOT);
    }

    /**
     * Begins or deduplicates an in-flight translation for {@code key}.
     *
     * <p>If an identical {@code (targetLanguage, providerId)} request is already in flight for
     * {@code key}, returns {@code duplicate = true}. If a request for a DIFFERENT target language
     * or provider is in flight, cancels its attached handle, advances the generation, and records
     * the new submission so any late callback from the superseded request is rejected.
     */
    public Submission begin(K key, Locale targetLocale, int providerId) {
        String normalizedLang = normalizeTargetLanguage(targetLocale);
        TranslationTaskHandle supersededHandle = null;
        Submission result;
        synchronized (lock) {
            ActiveEntry existing = activeByKey.get(key);
            if (existing != null
                    && Objects.equals(existing.targetLanguage, normalizedLang)
                    && existing.providerId == providerId) {
                return new Submission(existing.generation, normalizedLang, providerId, true);
            }
            if (existing != null) {
                supersededHandle = existing.handle;
            }
            long gen = ++nextGeneration;
            activeByKey.put(key, new ActiveEntry(gen, normalizedLang, providerId));
            result = new Submission(gen, normalizedLang, providerId, false);
        }
        if (supersededHandle != null) {
            supersededHandle.cancel();
        }
        return result;
    }

    /**
     * Attaches a {@link TranslationTaskHandle} to the given submission generation. If a newer
     * request already superseded {@code generation}, cancels {@code handle} immediately.
     */
    public void attachHandle(K key, long generation, TranslationTaskHandle handle) {
        if (handle == null) {
            return;
        }
        boolean shouldCancel = false;
        synchronized (lock) {
            ActiveEntry current = activeByKey.get(key);
            if (current != null && current.generation == generation) {
                current.handle = handle;
            } else {
                shouldCancel = true;
            }
        }
        if (shouldCancel) {
            handle.cancel();
        }
    }

    /**
     * Atomically checks whether {@code generation} is still the active submission for {@code key}
     * and, if so, removes it and returns {@code true}. Returning {@code false} means a newer
     * submission superseded or cancelled this request and its result MUST be dropped.
     */
    public boolean completeIfCurrent(K key, long generation) {
        synchronized (lock) {
            ActiveEntry current = activeByKey.get(key);
            if (current == null || current.generation != generation) {
                return false;
            }
            activeByKey.remove(key);
            return true;
        }
    }

    public boolean isInFlight(K key) {
        synchronized (lock) {
            return activeByKey.containsKey(key);
        }
    }
}
