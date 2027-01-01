package io.github.chiyomeow.chiyogram.features.translator.messages;

import org.telegram.tgnet.TLRPC;

/**
 * Host abstraction decoupling {@link MessageTranslationController} from Android
 * {@code ChatActivity} and legacy helpers so the entire batch message translation pipeline is
 * pure-Java, architecture-clean, and deterministically JVM-testable.
 *
 * @param <M> message handle type (e.g. {@code org.telegram.messenger.MessageObject} in production)
 */
public interface MessageTranslationHost<M> {

    int getAccountSlot();

    long getAccountUserId();

    long getDialogId();

    String getScopeId();

    boolean isAttached();

    TLRPC.Message getMessageOwner(M message);

    long getMessageDialogId(M message);

    int getMessageId(M message);

    /**
     * Looks up the currently live message instance in the host for {@code (dialogId, messageId)}
     * on the UI thread, or {@code null} if the message was deleted or evicted.
     *
     * <p>Telegram Core replaces edited messages with a brand-new {@code MessageObject} instance
     * while leaving the stale instance's {@code messageOwner} untouched; checking live identity
     * ensures stale in-flight translations never overwrite or persist outdated text.
     */
    M findCurrentMessage(long dialogId, int messageId);

    boolean isPoll(M message);

    boolean isTranslatedFlag(M message);

    boolean isTranslating(M message);

    /**
     * Marks a message as actively translating on the UI thread (language detection, translating
     * set registration, manual translate tracking, and translating notification).
     */
    void markTranslating(M message);

    /**
     * Moves a message from translating state to manual-translated state when satisfied from cache.
     */
    void markManualTranslate(M message);

    /**
     * Removes a message from the translating state (and optionally from manual-translate tracking).
     */
    void unmarkTranslating(M message, boolean removeManual);

    /**
     * Builds optional LLM conversation context on the UI thread before background execution begins.
     */
    String buildLlmContext(M message);

    boolean shouldPersistCustomParams();

    void persistMessageCustomParams(M message);

    void notifyMessageTranslating(M message);

    void notifyMessageTranslated(M message, boolean summarizedOpen);

    void notifyUpdateInterfaces();

    void resetMessageContent(M message);

    void onTranslationFailed(M message, boolean unsupported, String errorMessage, Runnable retryAction);
}
