package io.github.chiyomeow.chiyogram.features.translator;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;

import io.github.chiyomeow.chiyogram.features.llm.LlmProviderConfig;
import org.telegram.tlgen.*;

/**
 * Account-, provider-, and variant-aware in-memory translation cache for rich message segments.
 *
 * <p>Key isolation guarantees:
 * <ul>
 *   <li>All entries are scoped by {@code accountId} so translations never leak across logged-in
 *       Telegram accounts.</li>
 *   <li>LLM translations (and any contextual translations) NEVER read from or write to the
 *       cross-message {@code globalCache}; they are strictly stored in the per-message cache
 *       keyed with a deterministic LLM configuration + context fingerprint so identical text in
 *       another chat or under a changed preset/model/context cannot collide.</li>
 *   <li>Active display selection tracks {@code (accountId, providerId, variantKey)} so layout
 *       invalidation triggers whenever provider, model, preset, or context changes.</li>
 * </ul>
 *
 * @param <M> message payload key type (for example {@code TLGen_RichMessage})
 */
public final class RichMessageTranslationCache<M> {

    public static final int DEFAULT_MAX_CACHE_SIZE = 2048;

    private record CacheKey(long accountId, int providerId, String variantKey, String language, String text) {
    }

    public record ActiveSelection(long accountId, int providerId, String variantKey) {
        public ActiveSelection {
            variantKey = variantKey != null ? variantKey : "";
        }

        public String toLayoutToken() {
            return accountId + ":" + providerId + ":" + variantKey;
        }
    }

    private final Object lock = new Object();
    private final LinkedHashMap<CacheKey, String> globalCache;
    private final WeakHashMap<M, Map<CacheKey, String>> messageCache = new WeakHashMap<>();
    private final WeakHashMap<M, ActiveSelection> activeSelections = new WeakHashMap<>();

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

    /**
     * Cross-message global segment reuse is permitted only for non-LLM, non-contextual providers.
     */
    public static boolean allowsGlobalCache(int providerId, boolean contextual) {
        return providerId > 0 && providerId != TranslationProviderId.LLM && !contextual;
    }

    /**
     * Builds an opaque, deterministic variant signature for an LLM translation session + optional
     * chat context without embedding raw chat context or prompt text in the cache key.
     */
    public static String buildLlmVariantKey(LlmProviderConfig session, String llmContext) {
        if (session == null) {
            return "llm:unknown";
        }
        String effectiveContext = (session.isUseContext() && llmContext != null && !llmContext.trim().isEmpty())
                ? llmContext
                : "";
        String sensitivePayload = session.getSystemPrompt()
                + "\u0000" + session.getUserPrompt()
                + "\u0000" + effectiveContext;
        String digest = sha256Hex(sensitivePayload);
        return "llm:p=" + session.getPresetId()
                + "|e=" + session.getConfigEpoch()
                + "|m=" + session.getModel()
                + "|u=" + sha256Hex(session.getBaseUrl())
                + "|t=" + Float.floatToIntBits(session.getTemperature())
                + "|c=" + (session.isUseContext() ? 1 : 0)
                + "|l=" + session.getContextMessageLimit()
                + "|h=" + digest;
    }

    public String get(M messageKey, int providerId, String language, String text) {
        return get(messageKey, 0L, providerId, "", allowsGlobalCache(providerId, false), language, text);
    }

    public String get(
            M messageKey,
            long accountId,
            int providerId,
            String variantKey,
            boolean allowGlobalCache,
            String language,
            String text
    ) {
        if (providerId <= 0 || text == null || text.isEmpty()) {
            return null;
        }
        String safeVariant = variantKey != null ? variantKey : "";
        boolean canUseGlobal = allowGlobalCache && allowsGlobalCache(providerId, !safeVariant.isEmpty());
        CacheKey key = new CacheKey(accountId, providerId, safeVariant, normalizeLanguage(language), text);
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
            return canUseGlobal ? globalCache.get(key) : null;
        }
    }

    public void put(M messageKey, int providerId, String language, String text, String translated) {
        put(messageKey, 0L, providerId, "", allowsGlobalCache(providerId, false), language, text, translated);
    }

    public void put(
            M messageKey,
            long accountId,
            int providerId,
            String variantKey,
            boolean allowGlobalCache,
            String language,
            String text,
            String translated
    ) {
        if (providerId <= 0 || text == null || text.isEmpty() || translated == null) {
            return;
        }
        String safeVariant = variantKey != null ? variantKey : "";
        boolean canWriteGlobal = allowGlobalCache && allowsGlobalCache(providerId, !safeVariant.isEmpty());
        CacheKey key = new CacheKey(accountId, providerId, safeVariant, normalizeLanguage(language), text);
        synchronized (lock) {
            if (canWriteGlobal) {
                globalCache.put(key, translated);
            }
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
        setActiveSelection(messageKey, 0L, providerId, "");
    }

    public void setActiveSelection(M messageKey, long accountId, int providerId, String variantKey) {
        if (messageKey == null) {
            return;
        }
        synchronized (lock) {
            if (providerId <= 0) {
                activeSelections.remove(messageKey);
            } else {
                activeSelections.put(messageKey, new ActiveSelection(accountId, providerId, variantKey));
            }
        }
    }

    public ActiveSelection getActiveSelection(M messageKey) {
        if (messageKey == null) {
            return null;
        }
        synchronized (lock) {
            return activeSelections.get(messageKey);
        }
    }

    public int getActiveProvider(M messageKey) {
        ActiveSelection active = getActiveSelection(messageKey);
        return active != null ? active.providerId() : TranslationProviderId.AUTO;
    }

    public String getActiveLayoutToken(M messageKey) {
        ActiveSelection active = getActiveSelection(messageKey);
        return active != null ? active.toLayoutToken() : null;
    }

    public void clearActiveProvider(M messageKey) {
        if (messageKey == null) {
            return;
        }
        synchronized (lock) {
            activeSelections.remove(messageKey);
        }
    }

    public String getActiveTranslation(M messageKey, String language, String text) {
        ActiveSelection active = getActiveSelection(messageKey);
        if (active == null || active.providerId() <= 0) {
            return null;
        }
        boolean canUseGlobal = allowsGlobalCache(active.providerId(), !active.variantKey().isEmpty());
        return get(messageKey, active.accountId(), active.providerId(), active.variantKey(), canUseGlobal, language, text);
    }

    public boolean hasFullCache(M messageKey, int providerId, String language, Collection<String> texts) {
        return hasFullCache(messageKey, 0L, providerId, "", allowsGlobalCache(providerId, false), language, texts);
    }

    public boolean hasFullCache(
            M messageKey,
            long accountId,
            int providerId,
            String variantKey,
            boolean allowGlobalCache,
            String language,
            Collection<String> texts
    ) {
        if (messageKey == null || providerId <= 0 || texts == null || texts.isEmpty()) {
            return false;
        }
        String safeVariant = variantKey != null ? variantKey : "";
        boolean canUseGlobal = allowGlobalCache && allowsGlobalCache(providerId, !safeVariant.isEmpty());
        String normalizedLanguage = normalizeLanguage(language);
        synchronized (lock) {
            Map<CacheKey, String> perMessage = messageCache.get(messageKey);
            for (String text : texts) {
                CacheKey key = new CacheKey(accountId, providerId, safeVariant, normalizedLanguage, text);
                String translated = perMessage != null ? perMessage.get(key) : null;
                if (translated == null) {
                    if (!canUseGlobal) {
                        return false;
                    }
                    translated = globalCache.get(key);
                    if (translated == null) {
                        return false;
                    }
                    if (perMessage == null) {
                        perMessage = new HashMap<>();
                        messageCache.put(messageKey, perMessage);
                    }
                    perMessage.put(key, translated);
                }
            }
            return true;
        }
    }

    public boolean hasActiveFullCache(M messageKey, String language, Collection<String> texts) {
        ActiveSelection active = getActiveSelection(messageKey);
        if (active == null || active.providerId() <= 0) {
            return false;
        }
        boolean canUseGlobal = allowsGlobalCache(active.providerId(), !active.variantKey().isEmpty());
        return hasFullCache(messageKey, active.accountId(), active.providerId(), active.variantKey(), canUseGlobal, language, texts);
    }

    public boolean matchesActiveSelection(M messageKey, long accountId, int providerId, String variantKey) {
        ActiveSelection active = getActiveSelection(messageKey);
        if (active == null) {
            return false;
        }
        return active.accountId() == accountId
                && active.providerId() == providerId
                && Objects.equals(active.variantKey(), variantKey != null ? variantKey : "");
    }

    public void clear() {
        synchronized (lock) {
            globalCache.clear();
            messageCache.clear();
            activeSelections.clear();
        }
    }

    private static String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] bytes = md.digest((input != null ? input : "").getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(bytes.length * 2);
            for (byte b : bytes) {
                sb.append(Character.forDigit((b >>> 4) & 0xF, 16));
                sb.append(Character.forDigit(b & 0xF, 16));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
