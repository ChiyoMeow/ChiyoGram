package io.github.chiyomeow.chiyogram.features.translator.messages;

import org.telegram.messenger.MessageObject;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_iv;

import java.util.LinkedHashSet;

import io.github.chiyomeow.chiyogram.features.translator.RichMessageTranslationCache;
import io.github.chiyomeow.chiyogram.features.translator.TranslationProviderId;

/**
 * Pure-Java replacement for legacy {@code RichMessageTransHelper}, managing per-message rich
 * translation cache entries, account/provider/LLM-variant active selections, and layout tokens.
 */
public final class RichMessageTranslationCoordinator {

    private static final RichMessageTranslationCoordinator DEFAULT = new RichMessageTranslationCoordinator();

    private final RichMessageTranslationCache<TL_iv.RichMessage> cache = new RichMessageTranslationCache<>();

    public RichMessageTranslationCoordinator() {
    }

    public static RichMessageTranslationCoordinator getDefault() {
        return DEFAULT;
    }

    public static boolean isTranslated(MessageObject messageObject) {
        if (messageObject == null || messageObject.messageOwner == null) {
            return false;
        }
        return isTranslated(messageObject.messageOwner);
    }

    public static boolean isTranslated(TLRPC.Message message) {
        if (message == null) {
            return false;
        }
        return message.rich_message != null
                && message.translated
                && message.translatedToLanguage != null
                && !message.translatedToLanguage.trim().isEmpty();
    }

    public static String getTranslatedLanguage(MessageObject messageObject) {
        if (!isTranslated(messageObject)) {
            return null;
        }
        return normalizeLanguage(messageObject.messageOwner.translatedToLanguage);
    }

    public static String getTranslatedLanguage(TLRPC.Message message) {
        if (!isTranslated(message)) {
            return null;
        }
        return normalizeLanguage(message.translatedToLanguage);
    }

    public int getTranslatedProvider(MessageObject messageObject) {
        if (!isTranslated(messageObject)) {
            return TranslationProviderId.AUTO;
        }
        return cache.getActiveProvider(messageObject.messageOwner.rich_message);
    }

    public int getTranslatedProvider(TLRPC.Message message) {
        if (!isTranslated(message)) {
            return TranslationProviderId.AUTO;
        }
        return cache.getActiveProvider(message.rich_message);
    }

    public String getTranslatedCacheToken(MessageObject messageObject) {
        if (!isTranslated(messageObject)) {
            return null;
        }
        return cache.getActiveLayoutToken(messageObject.messageOwner.rich_message);
    }

    public String getCachedTranslation(MessageObject messageObject, String text) {
        String language = getTranslatedLanguage(messageObject);
        if (language == null || text == null || text.isEmpty()) {
            return null;
        }
        return cache.getActiveTranslation(messageObject.messageOwner.rich_message, language, text);
    }

    public static long resolveAccountScopeId(int accountSlot) {
        long userId = 0L;
        try {
            if (accountSlot >= 0) {
                userId = UserConfig.getInstance(accountSlot).getClientUserId();
            }
        } catch (Throwable ignore) {
        }
        return resolveAccountScopeId(accountSlot, userId);
    }

    public static long resolveAccountScopeId(int accountSlot, long userId) {
        return userId > 0L ? userId : (-1L - accountSlot);
    }

    public String getCachedTranslation(
            TL_iv.RichMessage richMessage,
            long accountId,
            int providerId,
            String variantKey,
            boolean allowGlobalCache,
            String language,
            String text
    ) {
        return cache.get(richMessage, accountId, providerId, variantKey, allowGlobalCache, language, text);
    }

    public void putCachedTranslation(
            TL_iv.RichMessage richMessage,
            long accountId,
            int providerId,
            String variantKey,
            boolean allowGlobalCache,
            String language,
            String text,
            String translated
    ) {
        cache.put(richMessage, accountId, providerId, variantKey, allowGlobalCache, language, text, translated);
    }

    public void setActiveSelection(
            TL_iv.RichMessage richMessage,
            long accountId,
            int providerId,
            String variantKey
    ) {
        cache.setActiveSelection(richMessage, accountId, providerId, variantKey);
    }

    public void clearActiveProvider(TL_iv.RichMessage richMessage) {
        cache.clearActiveProvider(richMessage);
    }

    public boolean hasFullCache(
            TL_iv.RichMessage richMessage,
            long accountId,
            int providerId,
            String variantKey,
            boolean allowGlobalCache,
            String language
    ) {
        if (richMessage == null) {
            return false;
        }
        return cache.hasFullCache(
                richMessage,
                accountId,
                providerId,
                variantKey,
                allowGlobalCache,
                language,
                collectPlainTexts(richMessage)
        );
    }

    public boolean matchesActiveSelection(
            TL_iv.RichMessage richMessage,
            long accountId,
            int providerId,
            String variantKey
    ) {
        return cache.matchesActiveSelection(richMessage, accountId, providerId, variantKey);
    }

    public boolean hasActiveTranslation(MessageObject messageObject) {
        String language = getTranslatedLanguage(messageObject);
        if (language == null) {
            return false;
        }
        TL_iv.RichMessage richMessage = messageObject.messageOwner.rich_message;
        return richMessage != null && cache.hasActiveFullCache(richMessage, language, collectPlainTexts(richMessage));
    }

    public boolean hasActiveTranslation(TLRPC.Message message) {
        String language = getTranslatedLanguage(message);
        if (language == null) {
            return false;
        }
        TL_iv.RichMessage richMessage = message.rich_message;
        return richMessage != null && cache.hasActiveFullCache(richMessage, language, collectPlainTexts(richMessage));
    }

    public static LinkedHashSet<String> collectPlainTexts(TL_iv.RichMessage richMessage) {
        return RichMessageTextCollector.collectPlainTexts(richMessage);
    }

    public static String normalizeLanguage(String language) {
        return RichMessageTranslationCache.normalizeLanguage(language);
    }
}
