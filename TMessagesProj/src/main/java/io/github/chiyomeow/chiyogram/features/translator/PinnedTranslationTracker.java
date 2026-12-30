package io.github.chiyomeow.chiyogram.features.translator;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * Per-item generation tracker pinning the normalized target language and provider identity from
 * translation submission through result write-back, together with canonical target-language
 * matching shared by controllers and UI surfaces.
 *
 * <p>Prevents stale in-flight responses (e.g. an {@code en} request started before switching to
 * {@code ja}) from overwriting or mislabeling a newer translation, cancels superseded handles
 * cleanly when the user switches target language or provider while a prior request is in flight,
 * and guarantees consistent comparison between persisted lowercase language tags and user settings
 * (including empty follow-app-language configuration and mixed-case regional tags like
 * {@code zh-CN}, {@code zh-TW}, and {@code en-US}).
 *
 * @param <K> logical item key (must implement value-based {@code equals}/{@code hashCode})
 */
public final class PinnedTranslationTracker<K> {

    public record Submission(
            long generation,
            String targetLanguage,
            int providerId,
            boolean duplicate
    ) {
    }

    private record CompletedEntry(String targetLanguage, int providerId) {
    }

    private static final class ActiveEntry {
        final long generation;
        final String targetLanguage;
        final int providerId;
        Runnable cancelAction;

        ActiveEntry(long generation, String targetLanguage, int providerId) {
            this.generation = generation;
            this.targetLanguage = targetLanguage;
            this.providerId = providerId;
        }
    }

    public static final int DEFAULT_MAX_COMPLETED_ENTRIES = 512;

    private final Object lock = new Object();
    private final Map<K, ActiveEntry> activeByKey = new HashMap<>();
    private final Map<K, CompletedEntry> completedByKey;
    private long nextGeneration = 0L;

    public PinnedTranslationTracker() {
        this(DEFAULT_MAX_COMPLETED_ENTRIES);
    }

    public PinnedTranslationTracker(int maxCompletedEntries) {
        final int capacity = Math.max(1, maxCompletedEntries);
        this.completedByKey = new LinkedHashMap<K, CompletedEntry>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<K, CompletedEntry> eldest) {
                return size() > capacity;
            }
        };
    }

    /**
     * Computes the canonical lowercase target language tag stored alongside translated items
     * (never blank even when {@code TRANSLATE_TO_LANG} follows the app locale).
     */
    public static String normalizeTargetLanguage(Locale targetLocale) {
        Locale effective = targetLocale != null ? targetLocale : ChiyoTranslator.resolveDefaultTargetLocale();
        return TranslationLocaleUtils.formatLocaleCode(effective).toLowerCase(Locale.ROOT);
    }

    /**
     * Normalizes a persisted/cached translation language tag without falling back to the app locale
     * when blank (returns {@code ""} for {@code null}/blank tags so un-translated items never
     * falsely match an active target language).
     */
    public static String normalizeStoredLanguageTag(String storedLang) {
        if (storedLang == null) {
            return "";
        }
        String trimmed = storedLang.trim();
        if (trimmed.isEmpty()) {
            return "";
        }
        if (TranslationLocaleUtils.isValidLanguageCode(trimmed)) {
            Locale parsed = TranslationLocaleUtils.parseLocaleCode(trimmed, () -> Locale.ROOT);
            String formatted = TranslationLocaleUtils.formatLocaleCode(parsed);
            if (!formatted.isEmpty()) {
                return formatted.toLowerCase(Locale.ROOT);
            }
        }
        return trimmed.replace('_', '-').toLowerCase(Locale.ROOT);
    }

    /**
     * Resolves the canonical lowercase effective target language tag for a configured setting string
     * (where empty/blank means follow {@code appLocaleSupplier}) without mutating user settings.
     */
    public static String resolveEffectiveTargetLanguage(String configuredLang, Supplier<Locale> appLocaleSupplier) {
        Locale targetLocale;
        if (configuredLang != null && !configuredLang.trim().isEmpty()) {
            targetLocale = TranslationLocaleUtils.parseLocaleCode(configuredLang, appLocaleSupplier);
        } else {
            Locale appLocale = appLocaleSupplier != null ? appLocaleSupplier.get() : null;
            targetLocale = appLocale != null ? appLocale : Locale.getDefault();
        }
        return normalizeTargetLanguage(targetLocale);
    }

    /**
     * Resolves the canonical lowercase effective target language tag for the current
     * {@link TranslatorConfig#TRANSLATE_TO_LANG} setting.
     */
    public static String resolveConfiguredTargetLanguage() {
        return normalizeTargetLanguage(ChiyoTranslator.resolveDefaultTargetLocale());
    }

    /**
     * Returns {@code true} iff {@code storedLang} is non-blank and canonically matches
     * {@code targetLocale}.
     */
    public static boolean matchesTargetLanguage(String storedLang, Locale targetLocale) {
        String normalizedStored = normalizeStoredLanguageTag(storedLang);
        if (normalizedStored.isEmpty()) {
            return false;
        }
        return normalizedStored.equals(normalizeTargetLanguage(targetLocale));
    }

    /**
     * Returns {@code true} iff {@code storedLang} is non-blank and canonically matches the effective
     * target language resolved from {@code configuredLang} and {@code appLocaleSupplier}.
     */
    public static boolean matchesTargetLanguage(
            String storedLang,
            String configuredLang,
            Supplier<Locale> appLocaleSupplier
    ) {
        String normalizedStored = normalizeStoredLanguageTag(storedLang);
        if (normalizedStored.isEmpty()) {
            return false;
        }
        return normalizedStored.equals(resolveEffectiveTargetLanguage(configuredLang, appLocaleSupplier));
    }

    /**
     * Returns {@code true} iff {@code storedLang} matches the currently configured target language
     * (resolving empty config to the current app locale without mutating settings).
     */
    public static boolean matchesConfiguredTargetLanguage(String storedLang) {
        return matchesTargetLanguage(storedLang, ChiyoTranslator.resolveDefaultTargetLocale());
    }

    /**
     * Returns {@code true} iff a persisted translation tagged with {@code storedLang} can be reused
     * for {@code (key, targetLocale, providerId)}.
     *
     * <p>If this session recorded a completed provider for {@code key}, switching to a different
     * provider for the same language forces a fresh translation rather than reusing the old
     * provider's output. Persisted translations loaded from previous sessions (no in-memory
     * completion record) match whenever their canonical language matches {@code targetLocale}.
     */
    public boolean matchesCachedResult(K key, String storedLang, Locale targetLocale, int providerId) {
        if (!matchesTargetLanguage(storedLang, targetLocale)) {
            return false;
        }
        String normalizedLang = normalizeTargetLanguage(targetLocale);
        synchronized (lock) {
            CompletedEntry completed = completedByKey.get(key);
            if (completed == null) {
                return true;
            }
            return Objects.equals(completed.targetLanguage(), normalizedLang)
                    && completed.providerId() == providerId;
        }
    }

    /**
     * Begins or deduplicates an in-flight translation for {@code key}.
     *
     * <p>If an identical {@code (targetLanguage, providerId)} request is already in flight for
     * {@code key}, returns {@code duplicate = true}. If a request for a DIFFERENT target language
     * or provider is in flight, cancels its attached action, advances the generation, and records
     * the new submission so any late callback from the superseded request is rejected.
     */
    public Submission begin(K key, Locale targetLocale, int providerId) {
        String normalizedLang = normalizeTargetLanguage(targetLocale);
        Runnable supersededCancel = null;
        Submission result;
        synchronized (lock) {
            ActiveEntry existing = activeByKey.get(key);
            if (existing != null
                    && Objects.equals(existing.targetLanguage, normalizedLang)
                    && existing.providerId == providerId) {
                return new Submission(existing.generation, normalizedLang, providerId, true);
            }
            if (existing != null) {
                supersededCancel = existing.cancelAction;
            }
            long gen = ++nextGeneration;
            activeByKey.put(key, new ActiveEntry(gen, normalizedLang, providerId));
            result = new Submission(gen, normalizedLang, providerId, false);
        }
        if (supersededCancel != null) {
            supersededCancel.run();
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
        attachCancelAction(key, generation, handle::cancel);
    }

    /**
     * Attaches an arbitrary cancellation callback (e.g. a {@link TranslationTaskHandle#cancel()}
     * or a Telegram RPC cancel) to the given submission generation. If {@code generation} is no
     * longer active, runs {@code cancelAction} immediately.
     */
    public void attachCancelAction(K key, long generation, Runnable cancelAction) {
        if (cancelAction == null) {
            return;
        }
        boolean shouldCancel = false;
        synchronized (lock) {
            ActiveEntry current = activeByKey.get(key);
            if (current != null && current.generation == generation) {
                current.cancelAction = cancelAction;
            } else {
                shouldCancel = true;
            }
        }
        if (shouldCancel) {
            cancelAction.run();
        }
    }

    /**
     * Cancels any currently active in-flight submission for {@code key} and invalidates its
     * generation (e.g. when returning to a cached translation while a different target language was
     * still in flight).
     */
    public void cancelActive(K key) {
        Runnable cancelAction = null;
        synchronized (lock) {
            ActiveEntry existing = activeByKey.remove(key);
            if (existing != null) {
                ++nextGeneration;
                cancelAction = existing.cancelAction;
            }
        }
        if (cancelAction != null) {
            cancelAction.run();
        }
    }

    /**
     * Atomically checks whether {@code generation} is still the active submission for {@code key};
     * if so, removes it, records the completed {@code (targetLanguage, providerId)} metadata, and
     * returns {@code true}.
     */
    public boolean completeSuccessIfCurrent(K key, long generation) {
        synchronized (lock) {
            ActiveEntry current = activeByKey.get(key);
            if (current == null || current.generation != generation) {
                return false;
            }
            activeByKey.remove(key);
            completedByKey.put(key, new CompletedEntry(current.targetLanguage, current.providerId));
            return true;
        }
    }

    /**
     * Atomically checks whether {@code generation} is still the active submission for {@code key};
     * if so, removes it and clears any cached completion metadata for {@code key}.
     */
    public boolean completeFailureIfCurrent(K key, long generation) {
        synchronized (lock) {
            ActiveEntry current = activeByKey.get(key);
            if (current == null || current.generation != generation) {
                return false;
            }
            activeByKey.remove(key);
            completedByKey.remove(key);
            return true;
        }
    }

    /**
     * Atomically checks whether {@code generation} is still the active submission for {@code key}
     * and, if so, removes it and returns {@code true}. Returning {@code false} means a newer
     * submission superseded or cancelled this request and its callback MUST be dropped.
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

    public int completedSize() {
        synchronized (lock) {
            return completedByKey.size();
        }
    }

    /**
     * Cancels all active in-flight translations, advances generation to drop any racing callbacks,
     * and clears bounded completion metadata (e.g. on account logout or controller cleanup).
     */
    public void clearAll() {
        List<Runnable> cancelActions = new ArrayList<>();
        synchronized (lock) {
            ++nextGeneration;
            for (ActiveEntry entry : activeByKey.values()) {
                if (entry != null && entry.cancelAction != null) {
                    cancelActions.add(entry.cancelAction);
                }
            }
            activeByKey.clear();
            completedByKey.clear();
        }
        for (Runnable cancelAction : cancelActions) {
            try {
                cancelAction.run();
            } catch (Throwable ignore) {
            }
        }
    }
}
