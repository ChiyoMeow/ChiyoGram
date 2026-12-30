package io.github.chiyomeow.chiyogram.features.translator.messages;

import android.util.SparseArray;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.BuildVars;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.TranslateController;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_iv;
import org.telegram.ui.ChatActivity;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;

import io.github.chiyomeow.chiyogram.features.llm.LlmConfig;
import io.github.chiyomeow.chiyogram.features.llm.LlmProviderConfig;
import io.github.chiyomeow.chiyogram.features.translator.ChiyoTranslator;
import io.github.chiyomeow.chiyogram.features.translator.RichMessageTranslationCache;
import io.github.chiyomeow.chiyogram.features.translator.TranslationCancellationToken;
import io.github.chiyomeow.chiyogram.features.translator.TranslationDispatcher;
import io.github.chiyomeow.chiyogram.features.translator.TranslationException;
import io.github.chiyomeow.chiyogram.features.translator.TranslationLocaleUtils;
import io.github.chiyomeow.chiyogram.features.translator.TranslationProviderId;
import io.github.chiyomeow.chiyogram.features.translator.TranslationResult;
import io.github.chiyomeow.chiyogram.features.translator.TranslationTaskCallback;
import io.github.chiyomeow.chiyogram.features.translator.TranslationTaskContext;
import io.github.chiyomeow.chiyogram.features.translator.TranslationTaskHandle;
import io.github.chiyomeow.chiyogram.features.translator.TranslatorConfig;
import io.github.chiyomeow.chiyogram.features.translator.formatting.TranslationDisplayPolicy;
import io.github.chiyomeow.chiyogram.features.translator.providers.LlmTranslationProvider;
import io.github.chiyomeow.chiyogram.features.translator.ui.TranslationErrorDialog;

/**
 * Pure-Java batch message translation coordinator replacing legacy {@code MessageTrans.kt}.
 *
 * <p>Captures immutable message snapshots and optional LLM chat context on the UI thread before
 * launching bounded-concurrency background workers via {@link TranslationDispatcher}. Workers
 * never mutate {@link TLRPC.Message} or {@link TLRPC.Poll} off the UI thread; on delivery the
 * controller verifies host attachment and post-edit staleness before committing translated fields.
 */
public final class MessageTranslationController {

    public static final int DEFAULT_MAX_PARALLELISM = 5;
    private static final int DEFAULT_RICH_SEGMENT_CORE_THREADS = 4;
    private static final int DEFAULT_RICH_SEGMENT_MAX_THREADS = 8;
    private static final int DEFAULT_RICH_SEGMENT_QUEUE_CAPACITY = 64;

    private static final class DefaultHolder {
        static final MessageTranslationController INSTANCE = new MessageTranslationController(
                ChiyoTranslator.getDefault(),
                RichMessageTranslationCoordinator.getDefault(),
                LlmTranslationProvider::capturePinnedSession,
                TranslationDispatcher.createNamedBoundedPool(
                        "chiyo-rich-seg-",
                        DEFAULT_RICH_SEGMENT_CORE_THREADS,
                        DEFAULT_RICH_SEGMENT_MAX_THREADS,
                        DEFAULT_RICH_SEGMENT_QUEUE_CAPACITY
                ),
                DEFAULT_MAX_PARALLELISM
        );
    }

    private final ChiyoTranslator translator;
    private final RichMessageTranslationCoordinator richCoordinator;
    private final Supplier<LlmProviderConfig> llmSessionCapturer;
    private final Executor richSegmentExecutor;
    private final int maxParallelism;

    public MessageTranslationController(
            ChiyoTranslator translator,
            RichMessageTranslationCoordinator richCoordinator,
            Supplier<LlmProviderConfig> llmSessionCapturer,
            Executor richSegmentExecutor,
            int maxParallelism
    ) {
        if (translator == null) {
            throw new IllegalArgumentException("translator must not be null");
        }
        if (richCoordinator == null) {
            throw new IllegalArgumentException("richCoordinator must not be null");
        }
        this.translator = translator;
        this.richCoordinator = richCoordinator;
        this.llmSessionCapturer = llmSessionCapturer != null ? llmSessionCapturer : LlmTranslationProvider::capturePinnedSession;
        this.richSegmentExecutor = richSegmentExecutor != null
                ? richSegmentExecutor
                : Runnable::run;
        this.maxParallelism = Math.max(1, maxParallelism);
    }

    public static MessageTranslationController getDefault() {
        return DefaultHolder.INSTANCE;
    }

    /**
     * Convenience factory binding a live {@link ChatActivity} into a {@link MessageTranslationHost}
     * without introducing any legacy package dependency in {@code features.translator}.
     */
    public static MessageTranslationHost<MessageObject> createChatActivityHost(
            ChatActivity fragment,
            Consumer<MessageObject> detectLanguageNow,
            BiConsumer<Long, MessageObject> resetMessageContent
    ) {
        return new ChatActivityHost(fragment, detectLanguageNow, resetMessageContent);
    }

    public static List<TranslationTaskHandle> translateChatActivity(
            ChatActivity fragment,
            Consumer<MessageObject> detectLanguageNow,
            BiConsumer<Long, MessageObject> resetMessageContent
    ) {
        return translateChatActivity(
                fragment,
                ChiyoTranslator.resolveDefaultTargetLocale(),
                TranslationProviderId.AUTO,
                resolveDefaultMessages(fragment),
                detectLanguageNow,
                resetMessageContent
        );
    }

    public static List<TranslationTaskHandle> translateChatActivity(
            ChatActivity fragment,
            int provider,
            Consumer<MessageObject> detectLanguageNow,
            BiConsumer<Long, MessageObject> resetMessageContent
    ) {
        return translateChatActivity(
                fragment,
                ChiyoTranslator.resolveDefaultTargetLocale(),
                provider,
                resolveDefaultMessages(fragment),
                detectLanguageNow,
                resetMessageContent
        );
    }

    public static List<TranslationTaskHandle> translateChatActivity(
            ChatActivity fragment,
            List<MessageObject> messages,
            Consumer<MessageObject> detectLanguageNow,
            BiConsumer<Long, MessageObject> resetMessageContent
    ) {
        return translateChatActivity(
                fragment,
                ChiyoTranslator.resolveDefaultTargetLocale(),
                TranslationProviderId.AUTO,
                messages,
                detectLanguageNow,
                resetMessageContent
        );
    }

    public static List<TranslationTaskHandle> translateChatActivity(
            ChatActivity fragment,
            Locale targetLocale,
            int provider,
            Consumer<MessageObject> detectLanguageNow,
            BiConsumer<Long, MessageObject> resetMessageContent
    ) {
        return translateChatActivity(
                fragment,
                targetLocale,
                provider,
                resolveDefaultMessages(fragment),
                detectLanguageNow,
                resetMessageContent
        );
    }

    public static List<TranslationTaskHandle> translateChatActivity(
            ChatActivity fragment,
            Locale targetLocale,
            int provider,
            List<MessageObject> messages,
            Consumer<MessageObject> detectLanguageNow,
            BiConsumer<Long, MessageObject> resetMessageContent
    ) {
        if (fragment == null) {
            return Collections.emptyList();
        }
        MessageTranslationHost<MessageObject> host = createChatActivityHost(
                fragment, detectLanguageNow, resetMessageContent
        );
        return getDefault().translateMessages(host, targetLocale, provider, messages);
    }

    private static List<MessageObject> resolveDefaultMessages(ChatActivity fragment) {
        if (fragment == null) {
            return Collections.emptyList();
        }
        MessageObject single = fragment.getMessageForTranslate();
        if (single != null) {
            return Collections.singletonList(single);
        }
        if (fragment.selectedObjectGroup != null && fragment.selectedObjectGroup.messages != null) {
            return new ArrayList<>(fragment.selectedObjectGroup.messages);
        }
        return Collections.emptyList();
    }

    public <M> List<TranslationTaskHandle> translateMessages(
            MessageTranslationHost<M> host,
            Locale targetLocale,
            int provider,
            List<M> messages
    ) {
        if (host == null || !host.isAttached() || messages == null || messages.isEmpty()) {
            return Collections.emptyList();
        }

        // Duplicate-click guard: if any message in the batch is already translating, do nothing.
        for (M msg : messages) {
            if (msg != null && host.isTranslating(msg)) {
                return Collections.emptyList();
            }
        }

        Locale resolvedLocale = targetLocale != null ? targetLocale : ChiyoTranslator.resolveDefaultTargetLocale();
        String targetLanguage = resolvedLocale.toLanguageTag();
        String normalizedLocaleCode = TranslationLocaleUtils.formatLocaleCode(resolvedLocale).toLowerCase(Locale.ROOT);
        int translatorMode = TranslatorConfig.TRANSLATOR_MODE.get();
        boolean canReuseCache = provider == TranslationProviderId.AUTO;
        int pinnedStandardProvider = TranslatorConfig.resolveEffectiveProvider(provider);
        int effectiveRichProvider = TranslatorConfig.resolveRichMessageProvider(provider);
        long pinnedConfigEpoch = TranslatorConfig.getConfigEpoch();
        long accountScopeId = RichMessageTranslationCoordinator.resolveAccountScopeId(
                host.getAccountSlot(), host.getAccountUserId()
        );
        boolean canPreApplyRichCache = effectiveRichProvider != TranslationProviderId.LLM
                || !LlmConfig.LLM_USE_CONTEXT.get();
        LlmProviderConfig pinnedLlmSession = (pinnedStandardProvider == TranslationProviderId.LLM
                || effectiveRichProvider == TranslationProviderId.LLM)
                ? llmSessionCapturer.get()
                : null;
        String preflightRichVariant = (effectiveRichProvider == TranslationProviderId.LLM && canPreApplyRichCache)
                ? RichMessageTranslationCache.buildLlmVariantKey(pinnedLlmSession, null)
                : "";

        // Toggle-to-hide if every message in the selection is already actively translated.
        boolean allTranslated = true;
        for (M msg : messages) {
            if (msg == null) {
                continue;
            }
            TLRPC.Message owner = host.getMessageOwner(msg);
            if (!MessageTranslationPlanner.isAlreadyTranslatedForToggle(
                    owner, host.isTranslatedFlag(msg), canReuseCache, effectiveRichProvider, richCoordinator)) {
                allTranslated = false;
                break;
            }
        }
        if (allTranslated) {
            for (M msg : messages) {
                if (msg != null) {
                    hideTranslation(host, msg, translatorMode);
                }
            }
            return Collections.emptyList();
        }

        // Pre-apply already cached translations when provider == AUTO.
        if (canReuseCache) {
            applyCachedTranslations(
                    host,
                    messages,
                    targetLanguage,
                    translatorMode,
                    accountScopeId,
                    effectiveRichProvider,
                    preflightRichVariant,
                    canPreApplyRichCache
            );
        }

        // Collect messages that actually need network translation.
        List<M> messagesToTranslate = new ArrayList<>();
        for (M msg : messages) {
            if (msg == null) {
                continue;
            }
            TLRPC.Message owner = host.getMessageOwner(msg);
            if (MessageTranslationPlanner.needsTranslation(
                    owner,
                    host.isPoll(msg),
                    host.isTranslating(msg),
                    canReuseCache,
                    targetLanguage,
                    accountScopeId,
                    effectiveRichProvider,
                    preflightRichVariant,
                    canPreApplyRichCache,
                    richCoordinator)) {
                messagesToTranslate.add(msg);
            }
        }
        if (messagesToTranslate.isEmpty()) {
            return Collections.emptyList();
        }

        // Mark all pending messages translating AND capture snapshots + LLM context on the UI thread.
        List<PreparedMessageTask<M>> prepared = new ArrayList<>(messagesToTranslate.size());
        for (M msg : messagesToTranslate) {
            TLRPC.Message owner = host.getMessageOwner(msg);
            boolean isPoll = host.isPoll(msg);
            boolean isRich = MessageTranslationPlanner.isRichMessage(owner);
            boolean needsSummary = MessageTranslationPlanner.needsSummaryTranslation(owner, canReuseCache, targetLanguage);
            boolean needsOriginal = isRich || MessageTranslationPlanner.needsOriginalTranslation(
                    owner, isPoll, canReuseCache, targetLanguage,
                    accountScopeId, effectiveRichProvider, preflightRichVariant, canPreApplyRichCache, richCoordinator
            );

            int effectiveContextProvider = isRich
                    ? effectiveRichProvider
                    : pinnedStandardProvider;
            String llmContext = MessageTranslationContextBuilder.shouldUseManualLlmContext(effectiveContextProvider)
                    ? host.buildLlmContext(msg)
                    : null;

            MessageTranslationPlanner.MessageSnapshot snapshot = MessageTranslationPlanner.MessageSnapshot.capture(
                    host.getMessageDialogId(msg),
                    host.getMessageId(msg),
                    owner,
                    isPoll
            );

            String summaryText = (owner != null && owner.summaryText != null) ? owner.summaryText.text : null;
            ArrayList<TLRPC.MessageEntity> summaryEntities = (owner != null && owner.summaryText != null && owner.summaryText.entities != null)
                    ? new ArrayList<>(owner.summaryText.entities)
                    : new ArrayList<>();
            ArrayList<TLRPC.MessageEntity> originalEntities = (owner != null && owner.entities != null)
                    ? new ArrayList<>(owner.entities)
                    : new ArrayList<>();

            PollInput pollInput = null;
            if (isPoll && owner != null && owner.media instanceof TLRPC.TL_messageMediaPoll mediaPoll && mediaPoll.poll != null) {
                String qText = (mediaPoll.poll.question != null && mediaPoll.poll.question.text != null)
                        ? mediaPoll.poll.question.text
                        : "";
                List<String> ansTexts = new ArrayList<>();
                if (mediaPoll.poll.answers != null) {
                    for (TLRPC.PollAnswer ans : mediaPoll.poll.answers) {
                        ansTexts.add((ans != null && ans.text != null && ans.text.text != null) ? ans.text.text : "");
                    }
                }
                pollInput = new PollInput(qText, ansTexts);
            }

            TL_iv.RichMessage richMessage = (owner != null) ? owner.rich_message : null;
            LinkedHashSet<String> richPlainTexts = isRich
                    ? RichMessageTextCollector.collectPlainTexts(richMessage)
                    : new LinkedHashSet<>();

            host.markTranslating(msg);
            prepared.add(new PreparedMessageTask<>(
                    msg,
                    snapshot,
                    needsSummary,
                    needsOriginal,
                    llmContext,
                    summaryText,
                    summaryEntities,
                    originalEntities,
                    pollInput,
                    richMessage,
                    richPlainTexts
            ));
        }

        // Launch bounded-concurrency workers via TranslationDispatcher.
        Semaphore batchPermits = new Semaphore(maxParallelism);
        AsyncSlidingWindow plainWindow = new AsyncSlidingWindow(maxParallelism);
        TranslationDispatcher dispatcher = translator.getDispatcher();
        List<TranslationTaskHandle> handles = new ArrayList<>(prepared.size());

        for (PreparedMessageTask<M> task : prepared) {
            int taskPinnedProvider = task.snapshot.rich() ? effectiveRichProvider : pinnedStandardProvider;
            TranslationTaskContext taskContext = TranslationTaskContext.builder()
                    .account(host.getAccountSlot(), host.getAccountUserId())
                    .dialogId(task.snapshot.dialogId())
                    .messageId(task.snapshot.messageId())
                    .scopeId(host.getScopeId())
                    .chatContext(task.llmContext)
                    .resolvedProviderId(taskPinnedProvider)
                    .targetLanguage(normalizedLocaleCode)
                    .configEpoch(pinnedConfigEpoch)
                    .pinnedLlmSession(taskPinnedProvider == TranslationProviderId.LLM ? pinnedLlmSession : null)
                    .build();

            TranslationTaskCallback<MessageWorkOutcome> taskCallback = new TranslationTaskCallback<MessageWorkOutcome>() {
                @Override
                public void onSuccess(MessageWorkOutcome outcome) {
                    commitOutcomeOnUiThread(host, task, outcome, resolvedLocale, provider, translatorMode);
                }

                @Override
                public void onError(TranslationException error) {
                    M current = host.isAttached()
                            ? host.findCurrentMessage(task.snapshot.dialogId(), task.snapshot.messageId())
                            : null;
                    boolean isSameLiveMessage = current != null
                            && current == task.message
                            && host.getMessageDialogId(current) == task.snapshot.dialogId();
                    if (current == null || isSameLiveMessage || !host.isTranslatedFlag(current)) {
                        host.unmarkTranslating(task.message, true);
                    }
                    if (!host.isAttached() || !isSameLiveMessage) {
                        return;
                    }
                    boolean unsupported = error != null && error.isTerminal();
                    String message = ChiyoTranslator.formatErrorMessage(error);
                    host.onTranslationFailed(
                            task.message,
                            unsupported,
                            message,
                            () -> translateMessages(host, resolvedLocale, provider, Collections.singletonList(task.message))
                    );
                }

                @Override
                public void onCancelled() {
                    M current = host.isAttached()
                            ? host.findCurrentMessage(task.snapshot.dialogId(), task.snapshot.messageId())
                            : null;
                    boolean isSameLiveMessage = current != null
                            && current == task.message
                            && host.getMessageDialogId(current) == task.snapshot.dialogId();
                    if (current == null || isSameLiveMessage || !host.isTranslatedFlag(current)) {
                        host.unmarkTranslating(task.message, true);
                    }
                    if (host.isAttached() && isSameLiveMessage) {
                        host.resetMessageContent(task.message);
                    }
                }
            };

            TranslationTaskHandle handle;
            boolean isSinglePlainOrEntities = !task.needsSummary
                    && task.needsOriginal
                    && !task.snapshot.rich()
                    && !task.snapshot.poll();
            if (isSinglePlainOrEntities) {
                // Route standard manual chat messages through non-blocking engine async dispatch
                // gated by an AsyncSlidingWindow(maxParallelism) so slow/hung Telegram RPCs NEVER
                // tie up blocking bridge threads while bulk selections still respect maxParallelism!
                handle = dispatcher.submitAsync(
                        taskContext,
                        (ctx, token, asyncCb) -> plainWindow.submit(token, releaseSlot ->
                                translator.executeEntitiesAsync(
                                        resolvedLocale,
                                        task.snapshot.originalText(),
                                        task.originalEntities,
                                        pinnedStandardProvider,
                                        ctx,
                                        token,
                                        new TranslationDispatcher.AsyncWorkCallback<ChiyoTranslator.TranslatedEntitiesResult>() {
                                            @Override
                                            public void onSuccess(ChiyoTranslator.TranslatedEntitiesResult res) {
                                                try {
                                                    asyncCb.onSuccess(new MessageWorkOutcome(
                                                            false,
                                                            null,
                                                            true,
                                                            res != null ? res.textWithEntities() : null,
                                                            null,
                                                            null,
                                                            normalizedLocaleCode
                                                    ));
                                                } finally {
                                                    releaseSlot.run();
                                                }
                                            }

                                            @Override
                                            public void onError(TranslationException error) {
                                                try {
                                                    asyncCb.onError(error);
                                                } finally {
                                                    releaseSlot.run();
                                                }
                                            }
                                        }
                                )
                        ),
                        taskCallback
                );
            } else {
                handle = dispatcher.submit(
                        taskContext,
                        (ctx, token) -> executePreparedTask(
                                task,
                                resolvedLocale,
                                normalizedLocaleCode,
                                pinnedStandardProvider,
                                accountScopeId,
                                effectiveRichProvider,
                                canReuseCache,
                                ctx,
                                token,
                                batchPermits
                        ),
                        taskCallback
                );
            }
            handles.add(handle);
        }

        return handles;
    }

    private <M> MessageWorkOutcome executePreparedTask(
            PreparedMessageTask<M> task,
            Locale targetLocale,
            String normalizedLocaleCode,
            int requestedProvider,
            long accountScopeId,
            int effectiveRichProvider,
            boolean canReuseCache,
            TranslationTaskContext taskContext,
            TranslationCancellationToken token,
            Semaphore batchPermits
    ) throws TranslationException {
        acquirePermitCancellable(batchPermits, token);
        try {
            token.throwIfCancelled();

            TLRPC.TL_textWithEntities translatedSummary = null;
            if (task.needsSummary) {
                if (task.summaryText == null) {
                    throw new TranslationException(TranslationException.ErrorCode.UNKNOWN, "Summary text unavailable");
                }
                translatedSummary = translator.translateWithEntitiesSync(
                        targetLocale,
                        task.summaryText,
                        task.summaryEntities,
                        requestedProvider,
                        taskContext,
                        token
                ).textWithEntities();
            }

            TLRPC.TL_textWithEntities translatedOriginal = null;
            PollOutcome pollOutcome = null;
            RichOutcome richOutcome = null;

            if (task.needsOriginal) {
                token.throwIfCancelled();
                if (task.snapshot.rich()) {
                    richOutcome = translateRichSegments(
                            task.richMessage,
                            task.richPlainTexts,
                            targetLocale,
                            normalizedLocaleCode,
                            accountScopeId,
                            effectiveRichProvider,
                            canReuseCache,
                            task.llmContext,
                            taskContext,
                            token
                    );
                } else if (task.snapshot.poll()) {
                    pollOutcome = translatePollInputs(
                            task.pollInput,
                            targetLocale,
                            requestedProvider,
                            taskContext,
                            token
                    );
                    if (task.snapshot.originalText() != null && !task.snapshot.originalText().isEmpty()) {
                        translatedOriginal = translator.translateWithEntitiesSync(
                                targetLocale,
                                task.snapshot.originalText(),
                                task.originalEntities,
                                requestedProvider,
                                taskContext,
                                token
                        ).textWithEntities();
                    }
                } else {
                    translatedOriginal = translator.translateWithEntitiesSync(
                            targetLocale,
                            task.snapshot.originalText(),
                            task.originalEntities,
                            requestedProvider,
                            taskContext,
                            token
                    ).textWithEntities();
                }
            }

            token.throwIfCancelled();
            return new MessageWorkOutcome(
                    task.needsSummary,
                    translatedSummary,
                    task.needsOriginal,
                    translatedOriginal,
                    pollOutcome,
                    richOutcome,
                    normalizedLocaleCode
            );
        } finally {
            batchPermits.release();
        }
    }

    private PollOutcome translatePollInputs(
            PollInput pollInput,
            Locale targetLocale,
            int requestedProvider,
            TranslationTaskContext taskContext,
            TranslationCancellationToken token
    ) throws TranslationException {
        if (pollInput == null) {
            throw new TranslationException(TranslationException.ErrorCode.UNKNOWN, "Poll media unavailable");
        }
        token.throwIfCancelled();
        String translatedQuestion = translator.translatePlainSync(
                targetLocale, pollInput.question, requestedProvider, taskContext, token
        ).translatedText();
        List<String> translatedAnswers = new ArrayList<>(pollInput.answers.size());
        for (String ans : pollInput.answers) {
            token.throwIfCancelled();
            translatedAnswers.add(translator.translatePlainSync(
                    targetLocale, ans, requestedProvider, taskContext, token
            ).translatedText());
        }
        return new PollOutcome(translatedQuestion, translatedAnswers);
    }

    private RichOutcome translateRichSegments(
            TL_iv.RichMessage richMessage,
            LinkedHashSet<String> allTexts,
            Locale targetLocale,
            String targetLanguage,
            long accountScopeId,
            int effectiveProvider,
            boolean canReuseCache,
            String llmContext,
            TranslationTaskContext baseContext,
            TranslationCancellationToken token
    ) throws TranslationException {
        if (richMessage == null || allTexts == null || allTexts.isEmpty()) {
            throw new TranslationException(TranslationException.ErrorCode.UNKNOWN, "Rich message has no translatable text");
        }
        token.throwIfCancelled();

        boolean isLlm = effectiveProvider == TranslationProviderId.LLM;
        LlmProviderConfig pinnedSession = isLlm
                ? (baseContext.getPinnedLlmSession() != null ? baseContext.getPinnedLlmSession() : llmSessionCapturer.get())
                : null;
        String variantKey = isLlm
                ? RichMessageTranslationCache.buildLlmVariantKey(pinnedSession, llmContext)
                : "";
        boolean allowGlobalCache = RichMessageTranslationCache.allowsGlobalCache(
                effectiveProvider, isLlm && llmContext != null && !llmContext.trim().isEmpty()
        );

        if (canReuseCache && richCoordinator.hasFullCache(
                richMessage, accountScopeId, effectiveProvider, variantKey, allowGlobalCache, targetLanguage)) {
            return new RichOutcome(
                    accountScopeId,
                    effectiveProvider,
                    variantKey,
                    allowGlobalCache,
                    targetLanguage,
                    Collections.emptyMap(),
                    Collections.emptyMap(),
                    false
            );
        }

        Map<String, String> cachedSegments = new LinkedHashMap<>();
        List<String> pendingTexts = new ArrayList<>();
        if (canReuseCache) {
            for (String text : allTexts) {
                String hit = richCoordinator.getCachedTranslation(
                        richMessage, accountScopeId, effectiveProvider, variantKey, allowGlobalCache, targetLanguage, text
                );
                if (hit != null) {
                    cachedSegments.put(text, hit);
                } else {
                    pendingTexts.add(text);
                }
            }
        } else {
            pendingTexts.addAll(allTexts);
        }

        TranslationTaskContext segmentContext = (pinnedSession != null)
                ? baseContext.withPinnedLlmSession(pinnedSession)
                : baseContext;

        RichMessageSegmentRunner.BatchResult batchResult = RichMessageSegmentRunner.translateSegments(
                translator,
                pendingTexts,
                targetLocale,
                effectiveProvider,
                isLlm,
                segmentContext,
                token,
                richSegmentExecutor,
                maxParallelism
        );

        token.throwIfCancelled();
        boolean fallback = batchResult.usedGoogleFallback();
        int attributedProvider = fallback ? TranslationProviderId.GOOGLE : effectiveProvider;
        String attributedVariant = fallback ? "" : variantKey;
        boolean attributedAllowGlobal = !fallback && allowGlobalCache;

        return new RichOutcome(
                accountScopeId,
                attributedProvider,
                attributedVariant,
                attributedAllowGlobal,
                targetLanguage,
                cachedSegments,
                batchResult.translatedSegments(),
                fallback
        );
    }

    private <M> void commitOutcomeOnUiThread(
            MessageTranslationHost<M> host,
            PreparedMessageTask<M> task,
            MessageWorkOutcome outcome,
            Locale resolvedLocale,
            int provider,
            int translatorMode
    ) {
        if (!host.isAttached()) {
            host.unmarkTranslating(task.message, true);
            return;
        }
        M current = host.findCurrentMessage(task.snapshot.dialogId(), task.snapshot.messageId());
        if (current == null
                || current != task.message
                || host.getMessageDialogId(current) != task.snapshot.dialogId()) {
            // Message was deleted, moved to a different dialog, or replaced by Telegram Core with
            // a new MessageObject instance (e.g. remote edit) while translation was in flight —
            // drop the stale result without mutating current or persisting to MessagesStorage!
            if (current == null || !host.isTranslatedFlag(current)) {
                host.unmarkTranslating(task.message, true);
            }
            return;
        }
        TLRPC.Message owner = host.getMessageOwner(current);
        if (owner == null || !task.snapshot.isContentUnchanged(owner)) {
            // Message was edited in-place while request was in flight — drop stale result!
            host.unmarkTranslating(task.message, true);
            host.resetMessageContent(task.message);
            return;
        }

        if (outcome.hasSummary && outcome.translatedSummary != null) {
            owner.translatedSummaryText = outcome.translatedSummary;
            owner.translatedSummaryLanguage = outcome.normalizedLocaleCode;
        }

        if (outcome.hasOriginal) {
            if (outcome.richOutcome != null && owner.rich_message != null) {
                RichOutcome rich = outcome.richOutcome;
                if (rich.usedGoogleFallback) {
                    for (Map.Entry<String, String> entry : rich.cachedSegments.entrySet()) {
                        richCoordinator.putCachedTranslation(
                                owner.rich_message,
                                rich.accountScopeId,
                                rich.attributedProvider,
                                rich.attributedVariant,
                                false,
                                rich.targetLanguage,
                                entry.getKey(),
                                entry.getValue()
                        );
                    }
                }
                for (Map.Entry<String, String> entry : rich.translatedSegments.entrySet()) {
                    richCoordinator.putCachedTranslation(
                            owner.rich_message,
                            rich.accountScopeId,
                            rich.attributedProvider,
                            rich.attributedVariant,
                            rich.attributedAllowGlobal,
                            rich.targetLanguage,
                            entry.getKey(),
                            entry.getValue()
                    );
                }
                boolean complete = richCoordinator.hasFullCache(
                        owner.rich_message,
                        rich.accountScopeId,
                        rich.attributedProvider,
                        rich.attributedVariant,
                        rich.attributedAllowGlobal,
                        rich.targetLanguage
                );
                if (!complete) {
                    host.unmarkTranslating(task.message, true);
                    host.resetMessageContent(task.message);
                    return;
                }
                richCoordinator.setActiveSelection(
                        owner.rich_message,
                        rich.accountScopeId,
                        rich.attributedProvider,
                        rich.attributedVariant
                );
            }

            if (outcome.pollOutcome != null && owner.media instanceof TLRPC.TL_messageMediaPoll mediaPoll && mediaPoll.poll != null) {
                mediaPoll.poll.translatedQuestion = outcome.pollOutcome.translatedQuestion;
                if (mediaPoll.poll.answers != null) {
                    int n = Math.min(mediaPoll.poll.answers.size(), outcome.pollOutcome.translatedAnswers.size());
                    for (int i = 0; i < n; i++) {
                        TLRPC.PollAnswer answer = mediaPoll.poll.answers.get(i);
                        if (answer != null) {
                            answer.translatedText = outcome.pollOutcome.translatedAnswers.get(i);
                        }
                    }
                }
            }

            if (outcome.translatedOriginal != null) {
                boolean keepOriginal = TranslationDisplayPolicy.shouldKeepOriginalForManualTranslation(translatorMode);
                owner.translatedMessage = TranslationDisplayPolicy.buildTranslatedDisplayText(
                        owner.message,
                        outcome.translatedOriginal,
                        keepOriginal
                );
                owner.translatedText = outcome.translatedOriginal;
            }

            owner.translatedToLanguage = outcome.normalizedLocaleCode;
        }

        finalizeTranslationOnUiThread(host, task.message, owner, translatorMode);
    }

    private <M> void finalizeTranslationOnUiThread(
            MessageTranslationHost<M> host,
            M msg,
            TLRPC.Message owner,
            int translatorMode
    ) {
        host.unmarkTranslating(msg, false);
        owner.translated = true;

        boolean isRich = MessageTranslationPlanner.isRichMessage(owner);
        if (!isRich && host.shouldPersistCustomParams()) {
            host.persistMessageCustomParams(msg);
        }

        boolean keepOriginal = TranslationDisplayPolicy.shouldKeepOriginalForManualTranslation(translatorMode);
        if (isRich) {
            host.resetMessageContent(msg);
        } else if (owner.summarizedOpen) {
            host.notifyMessageTranslated(msg, true);
            host.notifyUpdateInterfaces();
        } else if (owner.translatedText != null && !keepOriginal) {
            host.notifyMessageTranslated(msg, false);
            host.notifyUpdateInterfaces();
        } else {
            owner.translatedPoll = null;
            if (host.shouldPersistCustomParams()) {
                host.persistMessageCustomParams(msg);
            }
            host.resetMessageContent(msg);
        }
    }

    private <M> void hideTranslation(
            MessageTranslationHost<M> host,
            M msg,
            int translatorMode
    ) {
        host.unmarkTranslating(msg, true);
        TLRPC.Message owner = host.getMessageOwner(msg);
        if (owner == null) {
            return;
        }
        owner.translated = false;
        owner.translatedMessage = null;
        if (MessageTranslationPlanner.isRichMessage(owner)) {
            richCoordinator.clearActiveProvider(owner.rich_message);
            host.resetMessageContent(msg);
            return;
        }
        boolean keepOriginal = TranslationDisplayPolicy.shouldKeepOriginalForManualTranslation(translatorMode);
        if ((keepOriginal && !owner.summarizedOpen) || host.isPoll(msg)) {
            host.resetMessageContent(msg);
        } else {
            host.notifyMessageTranslated(msg, owner.summarizedOpen);
        }
    }

    private <M> void applyCachedTranslations(
            MessageTranslationHost<M> host,
            List<M> messages,
            String targetLanguage,
            int translatorMode,
            long accountScopeId,
            int effectiveRichProvider,
            String preflightRichVariant,
            boolean canPreApplyRichCache
    ) {
        boolean allowGlobalRichCache = RichMessageTranslationCache.allowsGlobalCache(
                effectiveRichProvider,
                preflightRichVariant != null && !preflightRichVariant.isEmpty()
        );
        boolean hasAnyCached = false;
        for (M msg : messages) {
            if (msg == null) {
                continue;
            }
            TLRPC.Message owner = host.getMessageOwner(msg);
            if (owner == null) {
                continue;
            }
            if (MessageTranslationPlanner.isTranslatedPoll(owner, host.isPoll(msg))
                    || (MessageTranslationPlanner.isRichMessage(owner) && canPreApplyRichCache
                    && richCoordinator.hasFullCache(
                            owner.rich_message, accountScopeId, effectiveRichProvider,
                            preflightRichVariant, allowGlobalRichCache, targetLanguage))
                    || (owner.translatedText != null && owner.translatedText.text != null && !owner.translatedText.text.isEmpty())
                    || (owner.summarizedOpen && owner.translatedSummaryText != null
                    && owner.translatedSummaryText.text != null && !owner.translatedSummaryText.text.isEmpty())) {
                hasAnyCached = true;
                break;
            }
        }
        if (!hasAnyCached) {
            return;
        }

        boolean keepOriginal = TranslationDisplayPolicy.shouldKeepOriginalForManualTranslation(translatorMode);
        for (M msg : messages) {
            if (msg == null) {
                continue;
            }
            TLRPC.Message owner = host.getMessageOwner(msg);
            if (owner == null) {
                continue;
            }
            if (MessageTranslationPlanner.isRichMessage(owner)) {
                if (!canPreApplyRichCache || !richCoordinator.hasFullCache(
                        owner.rich_message, accountScopeId, effectiveRichProvider,
                        preflightRichVariant, allowGlobalRichCache, targetLanguage)) {
                    continue;
                }
                richCoordinator.setActiveSelection(
                        owner.rich_message, accountScopeId, effectiveRichProvider, preflightRichVariant
                );
                host.markManualTranslate(msg);
                owner.translated = true;
                owner.translatedToLanguage = targetLanguage;
                host.resetMessageContent(msg);
                continue;
            }

            if (!MessageTranslationPlanner.matchesCachedLanguage(owner, targetLanguage)) {
                continue;
            }

            host.markManualTranslate(msg);
            owner.translated = true;
            owner.translatedMessage = (!owner.summarizedOpen && owner.translatedText != null)
                    ? TranslationDisplayPolicy.buildTranslatedDisplayText(owner.message, owner.translatedText, keepOriginal)
                    : null;

            if (owner.summarizedOpen) {
                host.notifyMessageTranslated(msg, true);
                host.notifyUpdateInterfaces();
            } else if (host.isPoll(msg) || keepOriginal) {
                host.resetMessageContent(msg);
            } else {
                host.notifyMessageTranslating(msg);
                host.notifyMessageTranslated(msg, false);
            }
        }
    }

    private static void acquirePermitCancellable(Semaphore semaphore, TranslationCancellationToken token)
            throws TranslationException {
        RichMessageSegmentRunner.acquirePermitCancellable(semaphore, token);
    }

    /**
     * Non-blocking concurrency window capping in-flight asynchronous requests to
     * {@code maxParallelism} without parking any worker thread on a {@link Semaphore}.
     *
     * <p>Queued items whose {@link TranslationCancellationToken} is cancelled are skipped/removed
     * before ever consuming a slot; in-flight items release their slot atomically once on success,
     * error, timeout, rejection, or cancellation to pump the next non-cancelled queued item.
     */
    private static final class AsyncSlidingWindow {
        private final Object lock = new Object();
        private final int maxParallelism;
        private final ArrayDeque<PendingItem> queue = new ArrayDeque<>();
        private int inFlight = 0;
        private boolean draining = false;

        AsyncSlidingWindow(int maxParallelism) {
            this.maxParallelism = Math.max(1, maxParallelism);
        }

        void submit(TranslationCancellationToken token, Consumer<Runnable> starter) {
            if (token.isCancelled()) {
                return;
            }
            PendingItem item = new PendingItem(token, starter);
            synchronized (lock) {
                if (token.isCancelled()) {
                    return;
                }
                queue.addLast(item);
            }
            token.registerOnCancel(() -> {
                boolean wasQueued;
                synchronized (lock) {
                    wasQueued = queue.remove(item);
                }
                if (!wasQueued) {
                    releaseSlot(item);
                }
            });
            drain();
        }

        private void releaseSlot(PendingItem item) {
            if (!item.markReleasedIfStarted()) {
                return;
            }
            boolean shouldDrain;
            synchronized (lock) {
                inFlight = Math.max(0, inFlight - 1);
                shouldDrain = !draining && !queue.isEmpty();
            }
            if (shouldDrain) {
                drain();
            }
        }

        private void drain() {
            synchronized (lock) {
                if (draining) {
                    return;
                }
                draining = true;
            }
            boolean exitedCleanly = false;
            try {
                while (true) {
                    PendingItem next = null;
                    synchronized (lock) {
                        while (inFlight < maxParallelism && !queue.isEmpty()) {
                            PendingItem candidate = queue.pollFirst();
                            if (!candidate.token.isCancelled() && candidate.markStarted()) {
                                inFlight++;
                                next = candidate;
                                break;
                            }
                        }
                        if (next == null) {
                            draining = false;
                            exitedCleanly = true;
                            return;
                        }
                    }
                    final PendingItem current = next;
                    Runnable releaseAction = () -> releaseSlot(current);
                    if (current.token.isCancelled()) {
                        releaseAction.run();
                        continue;
                    }
                    try {
                        current.starter.accept(releaseAction);
                    } catch (Throwable t) {
                        releaseAction.run();
                    }
                }
            } finally {
                if (!exitedCleanly) {
                    synchronized (lock) {
                        draining = false;
                    }
                }
            }
        }

        private static final class PendingItem {
            final TranslationCancellationToken token;
            final Consumer<Runnable> starter;
            private final AtomicBoolean started = new AtomicBoolean(false);
            private final AtomicBoolean released = new AtomicBoolean(false);

            PendingItem(TranslationCancellationToken token, Consumer<Runnable> starter) {
                this.token = token;
                this.starter = starter;
            }

            boolean markStarted() {
                return started.compareAndSet(false, true);
            }

            boolean markReleasedIfStarted() {
                return started.get() && released.compareAndSet(false, true);
            }
        }
    }

    private record PollInput(String question, List<String> answers) {
    }

    private record PollOutcome(String translatedQuestion, List<String> translatedAnswers) {
    }

    private record RichOutcome(
            long accountScopeId,
            int attributedProvider,
            String attributedVariant,
            boolean attributedAllowGlobal,
            String targetLanguage,
            Map<String, String> cachedSegments,
            Map<String, String> translatedSegments,
            boolean usedGoogleFallback
    ) {
    }

    private record PreparedMessageTask<M>(
            M message,
            MessageTranslationPlanner.MessageSnapshot snapshot,
            boolean needsSummary,
            boolean needsOriginal,
            String llmContext,
            String summaryText,
            ArrayList<TLRPC.MessageEntity> summaryEntities,
            ArrayList<TLRPC.MessageEntity> originalEntities,
            PollInput pollInput,
            TL_iv.RichMessage richMessage,
            LinkedHashSet<String> richPlainTexts
    ) {
    }

    private record MessageWorkOutcome(
            boolean hasSummary,
            TLRPC.TL_textWithEntities translatedSummary,
            boolean hasOriginal,
            TLRPC.TL_textWithEntities translatedOriginal,
            PollOutcome pollOutcome,
            RichOutcome richOutcome,
            String normalizedLocaleCode
    ) {
    }

    /**
     * Production {@link MessageTranslationHost} implementation for {@link ChatActivity}.
     */
    private static final class ChatActivityHost implements MessageTranslationHost<MessageObject> {

        private final ChatActivity fragment;
        private final int accountSlot;
        private final long accountUserId;
        private final long dialogId;
        private final String scopeId;
        private final Consumer<MessageObject> detectLanguageNow;
        private final BiConsumer<Long, MessageObject> resetMessageContent;

        ChatActivityHost(
                ChatActivity fragment,
                Consumer<MessageObject> detectLanguageNow,
                BiConsumer<Long, MessageObject> resetMessageContent
        ) {
            this.fragment = fragment;
            this.accountSlot = fragment.getCurrentAccount();
            long userId = 0L;
            try {
                userId = UserConfig.getInstance(accountSlot).getClientUserId();
            } catch (Throwable ignore) {
            }
            this.accountUserId = userId;
            this.dialogId = fragment.getDialogId();
            this.scopeId = "chat:" + accountSlot + ":" + fragment.getClassGuid();
            this.detectLanguageNow = detectLanguageNow;
            this.resetMessageContent = resetMessageContent;
        }

        private TranslateController getTranslateController() {
            return fragment.getMessagesController().getTranslateController();
        }

        @Override
        public int getAccountSlot() {
            return accountSlot;
        }

        @Override
        public long getAccountUserId() {
            return accountUserId;
        }

        @Override
        public long getDialogId() {
            return dialogId;
        }

        @Override
        public String getScopeId() {
            return scopeId;
        }

        @Override
        public boolean isAttached() {
            return fragment.getParentActivity() != null && fragment.getFragmentView() != null;
        }

        @Override
        public TLRPC.Message getMessageOwner(MessageObject message) {
            return message != null ? message.messageOwner : null;
        }

        @Override
        public long getMessageDialogId(MessageObject message) {
            return message != null ? message.getDialogId() : dialogId;
        }

        @Override
        public int getMessageId(MessageObject message) {
            return message != null ? message.getId() : 0;
        }

        @Override
        public MessageObject findCurrentMessage(long targetDialogId, int messageId) {
            if (fragment.messagesDict != null) {
                for (SparseArray<MessageObject> dict : fragment.messagesDict) {
                    if (dict == null) {
                        continue;
                    }
                    MessageObject candidate = dict.get(messageId);
                    if (candidate != null
                            && candidate.getId() == messageId
                            && candidate.getDialogId() == targetDialogId) {
                        return candidate;
                    }
                }
            }
            if (fragment.chatAdapter != null) {
                List<MessageObject> loaded = fragment.chatAdapter.getMessages();
                if (loaded != null) {
                    for (int i = 0; i < loaded.size(); i++) {
                        MessageObject candidate = loaded.get(i);
                        if (candidate != null
                                && candidate.getId() == messageId
                                && candidate.getDialogId() == targetDialogId) {
                            return candidate;
                        }
                    }
                }
            }
            return null;
        }

        @Override
        public boolean isPoll(MessageObject message) {
            return message != null && message.isPoll();
        }

        @Override
        public boolean isTranslatedFlag(MessageObject message) {
            return message != null && message.isTranslated();
        }

        @Override
        public boolean isTranslating(MessageObject message) {
            return message != null && getTranslateController().isTranslating(message);
        }

        @Override
        public void markTranslating(MessageObject message) {
            if (detectLanguageNow != null) {
                detectLanguageNow.accept(message);
            }
            TranslateController tc = getTranslateController();
            tc.addAsTranslatingItem(message);
            tc.addAsManualTranslate(message);
            fragment.getNotificationCenter().postNotificationName(NotificationCenter.messageTranslating, message);
        }

        @Override
        public void markManualTranslate(MessageObject message) {
            TranslateController tc = getTranslateController();
            tc.removeAsTranslatingItem(message);
            tc.addAsManualTranslate(message);
        }

        @Override
        public void unmarkTranslating(MessageObject message, boolean removeManual) {
            TranslateController tc = getTranslateController();
            tc.removeAsTranslatingItem(message);
            if (removeManual) {
                tc.removeAsManualTranslate(message);
            }
        }

        @Override
        public String buildLlmContext(MessageObject message) {
            List<MessageObject> loaded = (fragment.chatAdapter != null) ? fragment.chatAdapter.getMessages() : null;
            return MessageTranslationContextBuilder.buildManualContext(
                    accountSlot, fragment.getCurrentChat(), loaded, message
            );
        }

        @Override
        public boolean shouldPersistCustomParams() {
            return !BuildVars.LOGS_ENABLED;
        }

        @Override
        public void persistMessageCustomParams(MessageObject message) {
            MessagesStorage.getInstance(accountSlot).updateMessageCustomParams(
                    message.getDialogId(), message.messageOwner
            );
        }

        @Override
        public void notifyMessageTranslating(MessageObject message) {
            fragment.getNotificationCenter().postNotificationName(NotificationCenter.messageTranslating, message);
        }

        @Override
        public void notifyMessageTranslated(MessageObject message, boolean summarizedOpen) {
            if (summarizedOpen) {
                fragment.getNotificationCenter().postNotificationName(
                        NotificationCenter.messageTranslated, message, true
                );
            } else {
                fragment.getNotificationCenter().postNotificationName(
                        NotificationCenter.messageTranslated, message
                );
            }
        }

        @Override
        public void notifyUpdateInterfaces() {
            fragment.getNotificationCenter().postNotificationName(NotificationCenter.updateInterfaces, 0);
        }

        @Override
        public void resetMessageContent(MessageObject message) {
            if (resetMessageContent != null) {
                AndroidUtilities.runOnUIThread(() -> resetMessageContent.accept(dialogId, message));
            }
        }

        @Override
        public void onTranslationFailed(
                MessageObject message,
                boolean unsupported,
                String errorMessage,
                Runnable retryAction
        ) {
            if (fragment.getParentActivity() != null) {
                TranslationErrorDialog.showTransFailedDialog(
                        fragment.getParentActivity(),
                        unsupported,
                        errorMessage,
                        retryAction
                );
            }
        }
    }
}
