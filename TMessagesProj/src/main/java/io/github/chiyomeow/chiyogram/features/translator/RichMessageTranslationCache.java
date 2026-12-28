package io.github.chiyomeow.chiyogram.features.translator;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Provider-aware in-memory translation cache for rich message text segments.
 *
 * <p>Entries are keyed by {@code (providerId, normalizedLanguage, plainText)} so switching
 * providers (for example from default Google Translate to an explicit LLM translation) never
 * serves stale output produced by a different translation provider.
 *
 * @param <M> message payload key type (for example {@code TL_iv.RichMessage})
 */
public final class RichMessageTranslationCache<M> {

    public static final int DEFAULT_MAX_CACHE_SIZE = 2048;

    private record CacheKey(int providerId, String language, String text) {
    }

    private final Object lock = new Object();
    private final LinkedHashMap<CacheKey, String> globalCache;
    private final WeakHashMap<M, Map<CacheKey, String>> messageCache = new WeakHashMap<>();
    private final WeakHashMap<M, Integer> activeProviders = new WeakHashMap<>();

    public RichMessageTranslationCache() {
        this(DEFAULT_MAX_CACHE_SIZE);
    }

    public RichMessageTranslationCache(int maxCacheSize) {
        int limit = Math.max(16, maxCacheSize);
        this.globalCache = new LinkedHashMap<CacheKey, String>(Math.min(limit, 256), 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<CacheKey, String> eldest) {
                return size() > limit;
            }
        };
    }

    public static String normalizeLanguage(String language) {
        if (language == null) {
            return "";
        }
        return language.trim().toLowerCase(Locale.ROOT);
    }

    public String get(M messageKey, int providerId, String language, String text) {
        if (providerId <= 0 || text == null || text.isEmpty()) {
            return null;
        }
        CacheKey key = new CacheKey(providerId, normalizeLanguage(language), text);
        synchronized (lock) {
            if (messageKey != null) {
                Map<CacheKey, String> perMessage = messageCache.get(messageKey);
                if (perMessage != null) {
                    String hit = perMessage.get(key);
                    if (hit != null) {
                        return hit;
                    }
                }
            }
            return globalCache.get(key);
        }
    }

    public void put(M messageKey, int providerId, String language, String text, String translated) {
        if (providerId <= 0 || text == null || text.isEmpty() || translated == null) {
            return;
        }
        CacheKey key = new CacheKey(providerId, normalizeLanguage(language), text);
        synchronized (lock) {
            globalCache.put(key, translated);
            if (messageKey != null) {
                Map<CacheKey, String> perMessage = messageCache.get(messageKey);
                if (perMessage == null) {
                    perMessage = new HashMap<>();
                    messageCache.put(messageKey, perMessage);
                }
                perMessage.put(key, translated);
            }
        }
    }

    public void setActiveProvider(M messageKey, int providerId) {
        if (messageKey == null) {
            return;
        }
        synchronized (lock) {
            if (providerId <= 0) {
                activeProviders.remove(messageKey);
            } else {
                activeProviders.put(messageKey, providerId);
            }
        }
    }

    public int getActiveProvider(M messageKey) {
        if (messageKey == null) {
            return TranslationProviderId.AUTO;
        }
        synchronized (lock) {
            Integer provider = activeProviders.get(messageKey);
            return provider != null ? provider : TranslationProviderId.AUTO;
        }
    }

    public void clearActiveProvider(M messageKey) {
        if (messageKey == null) {
            return;
        }
        synchronized (lock) {
            activeProviders.remove(messageKey);
        }
    }

    public String getActiveTranslation(M messageKey, String language, String text) {
        int activeProvider = getActiveProvider(messageKey);
        if (activeProvider <= 0) {
            return null;
        }
        return get(messageKey, activeProvider, language, text);
    }

    public boolean hasFullCache(M messageKey, int providerId, String language, Collection<String> texts) {
        if (messageKey == null || providerId <= 0 || texts == null || texts.isEmpty()) {
            return false;
        }
        String normalizedLanguage = normalizeLanguage(language);
        synchronized (lock) {
            Map<CacheKey, String> perMessage = messageCache.get(messageKey);
            if (perMessage == null) {
                perMessage = new HashMap<>();
                messageCache.put(messageKey, perMessage);
            }
            for (String text : texts) {
                CacheKey key = new CacheKey(providerId, normalizedLanguage, text);
                String translated = perMessage.get(key);
                if (translated == null) {
                    translated = globalCache.get(key);
                    if (translated == null) {
                        return false;
                    }
                    perMessage.put(key, translated);
                }
            }
            return true;
        }
    }

    public boolean hasActiveFullCache(M messageKey, String language, Collection<String> texts) {
        int activeProvider = getActiveProvider(messageKey);
        if (activeProvider <= 0) {
            return false;
        }
        return hasFullCache(messageKey, activeProvider, language, texts);
    }

    public void clear() {
        synchronized (lock) {
            globalCache.clear();
            messageCache.clear();
            activeProviders.clear();
        }
    }
}
