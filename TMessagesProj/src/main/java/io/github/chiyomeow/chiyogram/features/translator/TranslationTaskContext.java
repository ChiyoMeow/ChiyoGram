package io.github.chiyomeow.chiyogram.features.translator;

import io.github.chiyomeow.chiyogram.features.llm.LlmProviderConfig;

/**
 * Immutable per-task ownership, lifecycle scope, and explicit LLM context metadata for a
 * ChiyoGram translation request.
 *
 * <p>Replaces legacy implicit {@code UserConfig.selectedAccount} lookups and coroutine
 * {@code ThreadLocal} state so every translation task explicitly pins its initiating account,
 * account user ID, dialog/message identity, optional lifecycle scope, optional chat context,
 * and optional pinned LLM session across threads and multi-segment batches.
 */
public final class TranslationTaskContext {

    public static final int UNBOUND_ACCOUNT = -1;
    public static final long UNBOUND_USER_ID = 0L;
    public static final long UNBOUND_CONFIG_EPOCH = -1L;

    public static final TranslationTaskContext EMPTY = builder().build();

    private final int accountSlot;
    private final long accountUserId;
    private final long dialogId;
    private final int messageId;
    private final String scopeId;
    private final String chatContext;
    private final int resolvedProviderId;
    private final String targetLanguage;
    private final long configEpoch;
    private final LlmProviderConfig pinnedLlmSession;

    private TranslationTaskContext(Builder builder) {
        this.accountSlot = builder.accountSlot;
        this.accountUserId = builder.accountUserId;
        this.dialogId = builder.dialogId;
        this.messageId = builder.messageId;
        this.scopeId = normalizeNullable(builder.scopeId);
        this.chatContext = normalizeContext(builder.chatContext);
        this.resolvedProviderId = builder.resolvedProviderId;
        this.targetLanguage = normalizeNullable(builder.targetLanguage);
        this.configEpoch = builder.configEpoch;
        this.pinnedLlmSession = builder.pinnedLlmSession;
    }

    public static Builder builder() {
        return new Builder();
    }

    public Builder toBuilder() {
        return new Builder()
                .accountSlot(accountSlot)
                .accountUserId(accountUserId)
                .dialogId(dialogId)
                .messageId(messageId)
                .scopeId(scopeId)
                .chatContext(chatContext)
                .resolvedProviderId(resolvedProviderId)
                .targetLanguage(targetLanguage)
                .configEpoch(configEpoch)
                .pinnedLlmSession(pinnedLlmSession);
    }

    public int getAccountSlot() {
        return accountSlot;
    }

    public long getAccountUserId() {
        return accountUserId;
    }

    public boolean hasPinnedAccount() {
        return accountSlot >= 0;
    }

    public boolean hasPinnedAccountOwner() {
        return accountSlot >= 0 && accountUserId > 0L;
    }

    public long getDialogId() {
        return dialogId;
    }

    public int getMessageId() {
        return messageId;
    }

    public String getScopeId() {
        return scopeId;
    }

    public String getChatContext() {
        return chatContext;
    }

    public boolean hasChatContext() {
        return chatContext != null && !chatContext.isEmpty();
    }

    public int getResolvedProviderId() {
        return resolvedProviderId;
    }

    public boolean hasResolvedProvider() {
        return TranslationProviderId.isSupportedProvider(resolvedProviderId);
    }

    public String getTargetLanguage() {
        return targetLanguage;
    }

    public long getConfigEpoch() {
        return configEpoch;
    }

    public LlmProviderConfig getPinnedLlmSession() {
        return pinnedLlmSession;
    }

    public TranslationTaskContext withChatContext(String chatContext) {
        return toBuilder().chatContext(chatContext).build();
    }

    public TranslationTaskContext withPinnedLlmSession(LlmProviderConfig pinnedLlmSession) {
        return toBuilder().pinnedLlmSession(pinnedLlmSession).build();
    }

    public TranslationTaskContext withPinnedExecution(
            int resolvedProviderId,
            String targetLanguage,
            long configEpoch,
            LlmProviderConfig pinnedLlmSession
    ) {
        return toBuilder()
                .resolvedProviderId(resolvedProviderId)
                .targetLanguage(targetLanguage)
                .configEpoch(configEpoch)
                .pinnedLlmSession(pinnedLlmSession)
                .build();
    }

    private static String normalizeNullable(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String normalizeContext(String value) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        return value;
    }

    public static final class Builder {
        private int accountSlot = UNBOUND_ACCOUNT;
        private long accountUserId = UNBOUND_USER_ID;
        private long dialogId = 0L;
        private int messageId = 0;
        private String scopeId;
        private String chatContext;
        private int resolvedProviderId = TranslationProviderId.AUTO;
        private String targetLanguage;
        private long configEpoch = UNBOUND_CONFIG_EPOCH;
        private LlmProviderConfig pinnedLlmSession;

        public Builder account(int accountSlot, long accountUserId) {
            this.accountSlot = accountSlot;
            this.accountUserId = accountUserId;
            return this;
        }

        public Builder accountSlot(int accountSlot) {
            this.accountSlot = accountSlot;
            return this;
        }

        public Builder accountUserId(long accountUserId) {
            this.accountUserId = accountUserId;
            return this;
        }

        public Builder dialogId(long dialogId) {
            this.dialogId = dialogId;
            return this;
        }

        public Builder messageId(int messageId) {
            this.messageId = messageId;
            return this;
        }

        public Builder scopeId(String scopeId) {
            this.scopeId = scopeId;
            return this;
        }

        public Builder chatContext(String chatContext) {
            this.chatContext = chatContext;
            return this;
        }

        public Builder resolvedProviderId(int resolvedProviderId) {
            this.resolvedProviderId = resolvedProviderId;
            return this;
        }

        public Builder targetLanguage(String targetLanguage) {
            this.targetLanguage = targetLanguage;
            return this;
        }

        public Builder configEpoch(long configEpoch) {
            this.configEpoch = configEpoch;
            return this;
        }

        public Builder pinnedLlmSession(LlmProviderConfig pinnedLlmSession) {
            this.pinnedLlmSession = pinnedLlmSession;
            return this;
        }

        public TranslationTaskContext build() {
            return new TranslationTaskContext(this);
        }
    }
}
