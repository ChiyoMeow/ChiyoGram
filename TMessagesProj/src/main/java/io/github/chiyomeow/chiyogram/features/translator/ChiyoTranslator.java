package io.github.chiyomeow.chiyogram.features.translator;

import org.telegram.messenger.LocaleController;
import org.telegram.messenger.TranslateController;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import io.github.chiyomeow.chiyogram.features.llm.LlmProviderConfig;
import io.github.chiyomeow.chiyogram.features.translator.formatting.EntityTranslationCodec;
import io.github.chiyomeow.chiyogram.features.translator.providers.DeepLProvider;
import io.github.chiyomeow.chiyogram.features.translator.providers.GoogleProvider;
import io.github.chiyomeow.chiyogram.features.translator.providers.LingoProvider;
import io.github.chiyomeow.chiyogram.features.translator.providers.LlmTranslationProvider;
import io.github.chiyomeow.chiyogram.features.translator.providers.MicrosoftBingProvider;
import io.github.chiyomeow.chiyogram.features.translator.providers.MicrosoftCognitiveProvider;
import io.github.chiyomeow.chiyogram.features.translator.providers.TelegramTranslationProvider;
import io.github.chiyomeow.chiyogram.features.translator.providers.TranSmartProvider;
import io.github.chiyomeow.chiyogram.features.translator.providers.YandexProvider;

/**
 * Pure-Java facade replacing legacy {@code Translator.kt} for single-text, entity-preserving,
 * LLM-contextual, poll, and article translations.
 *
 * <p>Routes through {@link TranslationDispatcher} with explicit {@link TranslationTaskContext}
 * account ownership, lifecycle scopes, and cooperative {@link TranslationCancellationToken}
 * cancellation across all 9 ChiyoGram translation providers.
 */
public final class ChiyoTranslator {

    @FunctionalInterface
    public interface EngineResolver {
        TranslationEngine resolve(int providerId);
    }

    public record TranslatedEntitiesResult(
            TLRPC.TL_textWithEntities textWithEntities,
            int actualProviderId
    ) {
    }

    public interface TextCallback {
        void onSuccess(String translation);

        void onFailed(boolean unsupported, String message);

        default void onCancelled() {
        }
    }

    public interface EntitiesCallback {
        void onSuccess(TLRPC.TL_textWithEntities finalText);

        void onFailed(boolean unsupported, String message);

        default void onCancelled() {
        }
    }

    public interface PollCallback {
        void onSuccess(TranslateController.PollText pollText);

        void onFailed(boolean unsupported, String message);

        default void onCancelled() {
        }
    }

    private static final class DefaultHolder {
        static final ChiyoTranslator INSTANCE = new ChiyoTranslator(
                ChiyoTranslator::resolveDefaultEngine,
                EntityTranslationCodec.getDefault(),
                TranslationDispatcher.getDefault()
        );
    }

    private final EngineResolver engineResolver;
    private final EntityTranslationCodec entityCodec;
    private final TranslationDispatcher dispatcher;
    private final Supplier<LlmProviderConfig> llmSessionCapturer;

    public ChiyoTranslator(
            EngineResolver engineResolver,
            EntityTranslationCodec entityCodec,
            TranslationDispatcher dispatcher
    ) {
        this(engineResolver, entityCodec, dispatcher, LlmTranslationProvider::capturePinnedSession);
    }

    public ChiyoTranslator(
            EngineResolver engineResolver,
            EntityTranslationCodec entityCodec,
            TranslationDispatcher dispatcher,
            Supplier<LlmProviderConfig> llmSessionCapturer
    ) {
        if (engineResolver == null) {
            throw new IllegalArgumentException("engineResolver must not be null");
        }
        if (entityCodec == null) {
            throw new IllegalArgumentException("entityCodec must not be null");
        }
        if (dispatcher == null) {
            throw new IllegalArgumentException("dispatcher must not be null");
        }
        this.engineResolver = engineResolver;
        this.entityCodec = entityCodec;
        this.dispatcher = dispatcher;
        this.llmSessionCapturer = llmSessionCapturer != null
                ? llmSessionCapturer
                : LlmTranslationProvider::capturePinnedSession;
    }

    public static ChiyoTranslator getDefault() {
        return DefaultHolder.INSTANCE;
    }

    public TranslationDispatcher getDispatcher() {
        return dispatcher;
    }

    public static TranslationEngine resolveDefaultEngine(int providerId) {
        switch (providerId) {
            case TranslationProviderId.GOOGLE:
                return GoogleProvider.getInstance();
            case TranslationProviderId.YANDEX:
                return YandexProvider.getInstance();
            case TranslationProviderId.LINGO:
                return LingoProvider.getInstance();
            case TranslationProviderId.MICROSOFT:
                return MicrosoftBingProvider.getInstance();
            case TranslationProviderId.REAL_MICROSOFT:
                return MicrosoftCognitiveProvider.getInstance();
            case TranslationProviderId.DEEPL:
                return DeepLProvider.getInstance();
            case TranslationProviderId.TELEGRAM:
                return TelegramTranslationProvider.getInstance();
            case TranslationProviderId.TRANSMART:
                return TranSmartProvider.getInstance();
            case TranslationProviderId.LLM:
                return LlmTranslationProvider.getInstance();
            default:
                throw new IllegalArgumentException("Unsupported translation provider id: " + providerId);
        }
    }

    public static Locale resolveDefaultTargetLocale() {
        String configured = TranslatorConfig.TRANSLATE_TO_LANG.get();
        if (configured != null && !configured.trim().isEmpty()) {
            return TranslationLocaleUtils.parseLocaleCode(configured);
        }
        try {
            Locale current = LocaleController.getInstance().getCurrentLocale();
            if (current != null) {
                return current;
            }
        } catch (Throwable ignore) {
        }
        return Locale.getDefault();
    }

    public static TranslationTaskContext captureAccountContext(int accountSlot) {
        if (accountSlot < 0) {
            return captureSelectedAccountContext();
        }
        long userId = 0L;
        try {
            userId = UserConfig.getInstance(accountSlot).getClientUserId();
        } catch (Throwable ignore) {
        }
        return TranslationTaskContext.builder()
                .account(accountSlot, userId)
                .build();
    }

    public static TranslationTaskContext captureSelectedAccountContext() {
        try {
            int slot = UserConfig.selectedAccount;
            long userId = slot >= 0 ? UserConfig.getInstance(slot).getClientUserId() : 0L;
            return TranslationTaskContext.builder()
                    .account(slot, userId)
                    .build();
        } catch (Throwable ignore) {
            return TranslationTaskContext.EMPTY;
        }
    }

    // ---- Synchronous execution APIs (for background workers & batch coordinators) ----

    public TranslationResult translatePlainSync(
            Locale to,
            String query,
            int requestedProvider,
            TranslationTaskContext context,
            TranslationCancellationToken token
    ) throws TranslationException {
        TranslationTaskContext safeContext = context != null ? context : TranslationTaskContext.EMPTY;
        Locale targetLocale = to != null ? to : resolveDefaultTargetLocale();
        int effectiveProvider = resolveEffectiveProviderWithContext(requestedProvider, safeContext);
        TranslationEngine engine = resolveEngineOrThrow(effectiveProvider);
        String targetCode = TranslationLocaleUtils.resolveProviderTargetCode(effectiveProvider, targetLocale);
        TranslationCancellationToken safeToken = token != null ? token : TranslationCancellationToken.NONE;
        TranslationRequest request = new TranslationRequest(
                query != null ? query : "",
                TranslationLanguageNormalizer.AUTO,
                targetCode,
                false,
                safeToken,
                safeContext
        );
        return engine.translate(request);
    }

    public TranslatedEntitiesResult translateWithEntitiesSync(
            Locale to,
            String query,
            ArrayList<TLRPC.MessageEntity> entities,
            int requestedProvider,
            TranslationTaskContext context,
            TranslationCancellationToken token
    ) throws TranslationException {
        TranslationTaskContext safeContext = context != null ? context : TranslationTaskContext.EMPTY;
        Locale targetLocale = to != null ? to : resolveDefaultTargetLocale();
        int effectiveProvider = resolveEffectiveProviderWithContext(requestedProvider, safeContext);
        TranslationEngine engine = resolveEngineOrThrow(effectiveProvider);
        String targetCode = TranslationLocaleUtils.resolveProviderTargetCode(effectiveProvider, targetLocale);
        TranslationCancellationToken safeToken = token != null ? token : TranslationCancellationToken.NONE;
        safeToken.throwIfCancelled();

        boolean hasEntities = entities != null && !entities.isEmpty();
        String payload = entityCodec.preparePayload(query, entities);

        TranslationRequest request = new TranslationRequest(
                payload,
                TranslationLanguageNormalizer.AUTO,
                targetCode,
                hasEntities,
                safeToken,
                safeContext
        );
        TranslationResult rawResult = engine.translate(request);
        safeToken.throwIfCancelled();

        TLRPC.TL_textWithEntities restored = entityCodec.restoreResult(rawResult.translatedText(), query, entities);
        return new TranslatedEntitiesResult(restored, rawResult.providerId());
    }

    public TranslationResult translateArticleSync(
            Locale to,
            String query,
            TranslationTaskContext context,
            TranslationCancellationToken token
    ) throws TranslationException {
        TranslationTaskContext safeContext = context != null ? context : TranslationTaskContext.EMPTY;
        int effectiveProvider = safeContext.hasResolvedProvider()
                ? safeContext.getResolvedProviderId()
                : TranslatorConfig.resolveBulkTranslateProvider(TranslatorConfig.resolveArticleProvider());
        return translatePlainSync(to, query, effectiveProvider, safeContext, token);
    }

    public TranslateController.PollText translatePollSync(
            Locale to,
            TranslateController.PollText query,
            int requestedProvider,
            TranslationTaskContext context,
            TranslationCancellationToken token
    ) throws TranslationException {
        if (query == null) {
            throw new TranslationException(TranslationException.ErrorCode.UNKNOWN, "Poll text must not be null");
        }
        TranslationCancellationToken safeToken = token != null ? token : TranslationCancellationToken.NONE;
        safeToken.throwIfCancelled();

        TranslationTaskContext safeContext = context != null ? context : TranslationTaskContext.EMPTY;
        int effectiveProvider;
        if (requestedProvider != TranslationProviderId.AUTO) {
            effectiveProvider = TranslatorConfig.resolveEffectiveProvider(requestedProvider);
        } else if (safeContext.hasResolvedProvider()) {
            effectiveProvider = safeContext.getResolvedProviderId();
        } else {
            effectiveProvider = TranslatorConfig.resolveBulkTranslateProvider(TranslatorConfig.getDefaultProvider());
        }

        TranslateController.PollText translatedPoll = new TranslateController.PollText();
        if (query.question != null && query.question.text != null) {
            safeToken.throwIfCancelled();
            TranslationResult qRes = translatePlainSync(to, query.question.text, effectiveProvider, safeContext, safeToken);
            TLRPC.TL_textWithEntities qText = new TLRPC.TL_textWithEntities();
            qText.text = qRes.translatedText();
            translatedPoll.question = qText;
        }
        if (query.answers != null) {
            for (TLRPC.PollAnswer answer : query.answers) {
                safeToken.throwIfCancelled();
                if (answer == null) {
                    continue;
                }
                TLRPC.TL_pollAnswer translatedAnswer = new TLRPC.TL_pollAnswer();
                String answerText = (answer.text != null && answer.text.text != null) ? answer.text.text : "";
                TranslationResult aRes = translatePlainSync(to, answerText, effectiveProvider, safeContext, safeToken);
                TLRPC.TL_textWithEntities aText = new TLRPC.TL_textWithEntities();
                aText.text = aRes.translatedText();
                translatedAnswer.text = aText;
                translatedAnswer.option = answer.option;
                translatedPoll.answers.add(translatedAnswer);
            }
        }
        if (query.solution != null && query.solution.text != null) {
            safeToken.throwIfCancelled();
            TranslationResult sRes = translatePlainSync(to, query.solution.text, effectiveProvider, safeContext, safeToken);
            TLRPC.TL_textWithEntities sText = new TLRPC.TL_textWithEntities();
            sText.text = sRes.translatedText();
            translatedPoll.solution = sText;
        }
        return translatedPoll;
    }

    // ---- Asynchronous UI-delivered APIs ----

    public TranslationTaskHandle translateText(String query, TextCallback callback) {
        return translateText(resolveDefaultTargetLocale(), query, TranslationProviderId.AUTO, captureSelectedAccountContext(), callback);
    }

    public TranslationTaskHandle translateText(Locale to, String query, TextCallback callback) {
        return translateText(to, query, TranslationProviderId.AUTO, captureSelectedAccountContext(), callback);
    }

    public TranslationTaskHandle translateText(Locale to, String query, int provider, TextCallback callback) {
        return translateText(to, query, provider, captureSelectedAccountContext(), callback);
    }

    public TranslationTaskHandle translateText(
            Locale to,
            String query,
            int provider,
            TranslationTaskContext context,
            TextCallback callback
    ) {
        Locale pinnedLocale = to != null ? to : resolveDefaultTargetLocale();
        int pinnedProvider = resolveSubmissionProvider(provider, context);
        TranslationTaskContext pinnedContext = pinContextForSubmission(context, pinnedProvider, pinnedLocale, null);
        TranslationTaskCallback<String> taskCallback = new TranslationTaskCallback<String>() {
            @Override
            public void onSuccess(String result) {
                if (callback != null) {
                    callback.onSuccess(result);
                }
            }

            @Override
            public void onError(TranslationException error) {
                if (callback != null) {
                    callback.onFailed(error.isTerminal(), formatErrorMessage(error));
                }
            }

            @Override
            public void onCancelled() {
                if (callback != null) {
                    callback.onCancelled();
                }
            }
        };
        TranslationEngine engine;
        try {
            engine = resolveEngineOrThrow(pinnedProvider);
        } catch (TranslationException e) {
            return dispatcher.submit(pinnedContext, (ctx, tok) -> {
                throw e;
            }, taskCallback);
        }
        String targetCode = TranslationLocaleUtils.resolveProviderTargetCode(pinnedProvider, pinnedLocale);
        TranslationRequest request = new TranslationRequest(
                query != null ? query : "",
                TranslationLanguageNormalizer.AUTO,
                targetCode,
                false,
                null,
                pinnedContext
        );
        return dispatcher.submitEngine(
                engine,
                request,
                TranslationRetryPolicy.NONE,
                (rawResult, tok) -> {
                    tok.throwIfCancelled();
                    return rawResult != null ? rawResult.translatedText() : "";
                },
                taskCallback
        );
    }

    public TranslationTaskHandle translateEntities(
            String query,
            ArrayList<TLRPC.MessageEntity> entities,
            EntitiesCallback callback
    ) {
        return translateEntities(resolveDefaultTargetLocale(), query, entities, TranslationProviderId.AUTO,
                captureSelectedAccountContext(), callback);
    }

    public TranslationTaskHandle translateEntities(
            Locale to,
            String query,
            ArrayList<TLRPC.MessageEntity> entities,
            EntitiesCallback callback
    ) {
        return translateEntities(to, query, entities, TranslationProviderId.AUTO,
                captureSelectedAccountContext(), callback);
    }

    public TranslationTaskHandle translateEntities(
            Locale to,
            String query,
            ArrayList<TLRPC.MessageEntity> entities,
            int provider,
            TranslationTaskContext context,
            EntitiesCallback callback
    ) {
        Locale pinnedLocale = to != null ? to : resolveDefaultTargetLocale();
        int pinnedProvider = resolveSubmissionProvider(provider, context);
        TranslationTaskContext pinnedContext = pinContextForSubmission(context, pinnedProvider, pinnedLocale, null);
        return submitEntitiesAsync(pinnedLocale, query, entities, pinnedProvider, pinnedContext, callback);
    }

    public TranslationTaskHandle translateWithContext(
            Locale to,
            String query,
            ArrayList<TLRPC.MessageEntity> entities,
            String chatContext,
            TranslationTaskContext context,
            EntitiesCallback callback
    ) {
        int bulkProvider = (context != null && context.hasResolvedProvider())
                ? context.getResolvedProviderId()
                : TranslatorConfig.resolveBulkTranslateProvider(TranslatorConfig.getDefaultProvider());
        return translateWithContext(to, query, entities, chatContext, bulkProvider, context, callback);
    }

    public TranslationTaskHandle translateWithContext(
            Locale to,
            String query,
            ArrayList<TLRPC.MessageEntity> entities,
            String chatContext,
            int provider,
            TranslationTaskContext context,
            EntitiesCallback callback
    ) {
        Locale pinnedLocale = to != null ? to : resolveDefaultTargetLocale();
        int pinnedProvider = resolveSubmissionProvider(provider, context);
        TranslationTaskContext pinnedContext = pinContextForSubmission(context, pinnedProvider, pinnedLocale, chatContext);
        return submitEntitiesAsync(pinnedLocale, query, entities, pinnedProvider, pinnedContext, callback);
    }

    private TranslationTaskHandle submitEntitiesAsync(
            Locale pinnedLocale,
            String query,
            ArrayList<TLRPC.MessageEntity> entities,
            int pinnedProvider,
            TranslationTaskContext pinnedContext,
            EntitiesCallback callback
    ) {
        TranslationTaskCallback<TLRPC.TL_textWithEntities> taskCallback = wrapEntitiesCallback(callback);
        TranslationEngine engine;
        try {
            engine = resolveEngineOrThrow(pinnedProvider);
        } catch (TranslationException e) {
            return dispatcher.submit(pinnedContext, (ctx, tok) -> {
                throw e;
            }, taskCallback);
        }
        ArrayList<TLRPC.MessageEntity> entitiesSnapshot = (entities != null && !entities.isEmpty())
                ? new ArrayList<>(entities)
                : null;
        boolean hasEntities = entitiesSnapshot != null && !entitiesSnapshot.isEmpty();
        String payload = entityCodec.preparePayload(query, entitiesSnapshot);
        String targetCode = TranslationLocaleUtils.resolveProviderTargetCode(pinnedProvider, pinnedLocale);
        TranslationRequest request = new TranslationRequest(
                payload,
                TranslationLanguageNormalizer.AUTO,
                targetCode,
                hasEntities,
                null,
                pinnedContext
        );
        return dispatcher.submitEngine(
                engine,
                request,
                TranslationRetryPolicy.NONE,
                (rawResult, tok) -> {
                    tok.throwIfCancelled();
                    String translatedPayload = rawResult != null ? rawResult.translatedText() : "";
                    return entityCodec.restoreResult(translatedPayload, query, entitiesSnapshot);
                },
                taskCallback
        );
    }

    public TranslationTaskHandle submitEntitiesWithResult(
            Locale to,
            String query,
            ArrayList<TLRPC.MessageEntity> entities,
            int provider,
            TranslationTaskContext context,
            TranslationTaskCallback<TranslatedEntitiesResult> callback
    ) {
        Locale pinnedLocale = to != null ? to : resolveDefaultTargetLocale();
        int pinnedProvider = resolveSubmissionProvider(provider, context);
        TranslationTaskContext pinnedContext = pinContextForSubmission(context, pinnedProvider, pinnedLocale, null);
        TranslationEngine engine;
        try {
            engine = resolveEngineOrThrow(pinnedProvider);
        } catch (TranslationException e) {
            return dispatcher.submit(pinnedContext, (ctx, tok) -> {
                throw e;
            }, callback);
        }
        ArrayList<TLRPC.MessageEntity> entitiesSnapshot = (entities != null && !entities.isEmpty())
                ? new ArrayList<>(entities)
                : null;
        boolean hasEntities = entitiesSnapshot != null && !entitiesSnapshot.isEmpty();
        String payload = entityCodec.preparePayload(query, entitiesSnapshot);
        String targetCode = TranslationLocaleUtils.resolveProviderTargetCode(pinnedProvider, pinnedLocale);
        TranslationRequest request = new TranslationRequest(
                payload,
                TranslationLanguageNormalizer.AUTO,
                targetCode,
                hasEntities,
                null,
                pinnedContext
        );
        return dispatcher.submitEngine(
                engine,
                request,
                TranslationRetryPolicy.NONE,
                (rawResult, tok) -> {
                    tok.throwIfCancelled();
                    String translatedPayload = rawResult != null ? rawResult.translatedText() : "";
                    int actualProvider = rawResult != null ? rawResult.providerId() : pinnedProvider;
                    TLRPC.TL_textWithEntities restored = entityCodec.restoreResult(translatedPayload, query, entitiesSnapshot);
                    return new TranslatedEntitiesResult(restored, actualProvider);
                },
                callback
        );
    }

    /**
     * Executes a single non-blocking entity translation directly against the resolved
     * {@link TranslationEngine#translateAsync} using an already-pinned context and cancellation
     * token (e.g. from {@link TranslationDispatcher#submitAsync} inside a bounded sliding window).
     * Guarantees single-shot delivery on {@code callback} including when {@code translateAsync}
     * throws synchronously.
     */
    public void executeEntitiesAsync(
            Locale to,
            String query,
            ArrayList<TLRPC.MessageEntity> entities,
            int provider,
            TranslationTaskContext pinnedContext,
            TranslationCancellationToken token,
            TranslationDispatcher.AsyncWorkCallback<TranslatedEntitiesResult> callback
    ) {
        if (callback == null) {
            return;
        }
        TranslationCancellationToken safeToken = token != null ? token : TranslationCancellationToken.NONE;
        if (safeToken.isCancelled()) {
            return;
        }
        final AtomicBoolean settled = new AtomicBoolean(false);
        try {
            Locale pinnedLocale = to != null ? to : resolveDefaultTargetLocale();
            int pinnedProvider = resolveSubmissionProvider(provider, pinnedContext);
            TranslationTaskContext effectiveContext = pinnedContext != null
                    ? pinnedContext
                    : pinContextForSubmission(TranslationTaskContext.EMPTY, pinnedProvider, pinnedLocale, null);
            TranslationEngine engine = resolveEngineOrThrow(pinnedProvider);
            ArrayList<TLRPC.MessageEntity> entitiesSnapshot = (entities != null && !entities.isEmpty())
                    ? new ArrayList<>(entities)
                    : null;
            boolean hasEntities = entitiesSnapshot != null && !entitiesSnapshot.isEmpty();
            String payload = entityCodec.preparePayload(query, entitiesSnapshot);
            String targetCode = TranslationLocaleUtils.resolveProviderTargetCode(pinnedProvider, pinnedLocale);
            TranslationRequest request = new TranslationRequest(
                    payload,
                    TranslationLanguageNormalizer.AUTO,
                    targetCode,
                    hasEntities,
                    safeToken,
                    effectiveContext
            );
            engine.translateAsync(request, new TranslationCallback() {
                @Override
                public void onSuccess(TranslationResult rawResult) {
                    if (!settled.compareAndSet(false, true)) {
                        return;
                    }
                    if (safeToken.isCancelled()) {
                        return;
                    }
                    try {
                        String translatedPayload = rawResult != null ? rawResult.translatedText() : "";
                        int actualProvider = rawResult != null ? rawResult.providerId() : pinnedProvider;
                        TLRPC.TL_textWithEntities restored = entityCodec.restoreResult(translatedPayload, query, entitiesSnapshot);
                        if (safeToken.isCancelled()) {
                            return;
                        }
                        callback.onSuccess(new TranslatedEntitiesResult(restored, actualProvider));
                    } catch (Throwable t) {
                        callback.onError(wrapUnexpectedThrowable(t));
                    }
                }

                @Override
                public void onError(TranslationException error) {
                    if (!settled.compareAndSet(false, true)) {
                        return;
                    }
                    if (error != null && error.isCancelled()) {
                        safeToken.cancel();
                        callback.onError(error);
                    } else {
                        callback.onError(error != null
                                ? error
                                : new TranslationException(TranslationException.ErrorCode.UNKNOWN, "Translation failed"));
                    }
                }
            });
        } catch (TranslationException e) {
            if (settled.compareAndSet(false, true)) {
                if (e.isCancelled()) {
                    safeToken.cancel();
                }
                callback.onError(e);
            }
        } catch (Throwable t) {
            if (settled.compareAndSet(false, true)) {
                callback.onError(wrapUnexpectedThrowable(t));
            }
        }
    }

    private static TranslationException wrapUnexpectedThrowable(Throwable t) {
        if (t instanceof TranslationException te) {
            return te;
        }
        if (t instanceof RejectedExecutionException) {
            return TranslationException.serviceUnavailable("Translation worker queue is full", 0, false);
        }
        return new TranslationException(
                TranslationException.ErrorCode.UNKNOWN,
                formatErrorMessage(t),
                0,
                false,
                t
        );
    }

    public TranslationTaskHandle translatePoll(
            Locale to,
            TranslateController.PollText query,
            TranslationTaskContext context,
            PollCallback callback
    ) {
        Locale pinnedLocale = to != null ? to : resolveDefaultTargetLocale();
        int pinnedProvider = (context != null && context.hasResolvedProvider())
                ? context.getResolvedProviderId()
                : TranslatorConfig.resolveBulkTranslateProvider(TranslatorConfig.getDefaultProvider());
        TranslationTaskContext pinnedContext = pinContextForSubmission(context, pinnedProvider, pinnedLocale, null);
        TranslationTaskCallback<TranslateController.PollText> taskCallback =
                new TranslationTaskCallback<TranslateController.PollText>() {
                    @Override
                    public void onSuccess(TranslateController.PollText result) {
                        if (callback != null) {
                            callback.onSuccess(result);
                        }
                    }

                    @Override
                    public void onError(TranslationException error) {
                        if (callback != null) {
                            callback.onFailed(error.isTerminal(), formatErrorMessage(error));
                        }
                    }

                    @Override
                    public void onCancelled() {
                        if (callback != null) {
                            callback.onCancelled();
                        }
                    }
                };
        if (query == null) {
            return dispatcher.submitAsync(pinnedContext, (ctx, tok, cb) ->
                    cb.onError(new TranslationException(TranslationException.ErrorCode.UNKNOWN, "Poll text must not be null")),
                    taskCallback);
        }
        TranslationEngine engine;
        try {
            engine = resolveEngineOrThrow(pinnedProvider);
        } catch (TranslationException e) {
            return dispatcher.submitAsync(pinnedContext, (ctx, tok, cb) -> cb.onError(e), taskCallback);
        }

        // Snapshot poll parts synchronously before dispatching non-blocking async chain.
        final boolean hasQuestion = query.question != null && query.question.text != null;
        final String questionText = hasQuestion ? query.question.text : null;
        final List<String> answerTexts = new ArrayList<>();
        final List<byte[]> answerOptions = new ArrayList<>();
        if (query.answers != null) {
            for (TLRPC.PollAnswer answer : query.answers) {
                if (answer == null) {
                    continue;
                }
                answerTexts.add((answer.text != null && answer.text.text != null) ? answer.text.text : "");
                answerOptions.add(answer.option);
            }
        }
        final boolean hasSolution = query.solution != null && query.solution.text != null;
        final String solutionText = hasSolution ? query.solution.text : null;

        final List<String> textsToTranslate = new ArrayList<>();
        if (hasQuestion) {
            textsToTranslate.add(questionText);
        }
        textsToTranslate.addAll(answerTexts);
        if (hasSolution) {
            textsToTranslate.add(solutionText);
        }
        final String targetCode = TranslationLocaleUtils.resolveProviderTargetCode(pinnedProvider, pinnedLocale);

        return dispatcher.submitAsync(pinnedContext, (taskCtx, token, asyncCb) -> {
            if (textsToTranslate.isEmpty()) {
                asyncCb.onSuccess(new TranslateController.PollText());
                return;
            }
            String[] results = new String[textsToTranslate.size()];
            runPollStepAsync(
                    engine, textsToTranslate, 0, results, targetCode, taskCtx, token,
                    hasQuestion, answerOptions, hasSolution, asyncCb
            );
        }, taskCallback);
    }

    private static void runPollStepAsync(
            TranslationEngine engine,
            List<String> inputs,
            int index,
            String[] results,
            String targetCode,
            TranslationTaskContext taskCtx,
            TranslationCancellationToken token,
            boolean hasQuestion,
            List<byte[]> answerOptions,
            boolean hasSolution,
            TranslationDispatcher.AsyncWorkCallback<TranslateController.PollText> asyncCb
    ) {
        if (token.isCancelled()) {
            return;
        }
        if (index >= inputs.size()) {
            TranslateController.PollText translatedPoll = new TranslateController.PollText();
            int cursor = 0;
            if (hasQuestion) {
                TLRPC.TL_textWithEntities qText = new TLRPC.TL_textWithEntities();
                qText.text = results[cursor++];
                translatedPoll.question = qText;
            }
            for (byte[] option : answerOptions) {
                TLRPC.TL_pollAnswer translatedAnswer = new TLRPC.TL_pollAnswer();
                TLRPC.TL_textWithEntities aText = new TLRPC.TL_textWithEntities();
                aText.text = results[cursor++];
                translatedAnswer.text = aText;
                translatedAnswer.option = option;
                translatedPoll.answers.add(translatedAnswer);
            }
            if (hasSolution) {
                TLRPC.TL_textWithEntities sText = new TLRPC.TL_textWithEntities();
                sText.text = results[cursor];
                translatedPoll.solution = sText;
            }
            asyncCb.onSuccess(translatedPoll);
            return;
        }
        TranslationRequest stepRequest = new TranslationRequest(
                inputs.get(index) != null ? inputs.get(index) : "",
                TranslationLanguageNormalizer.AUTO,
                targetCode,
                false,
                token,
                taskCtx
        );
        final AtomicBoolean stepSettled = new AtomicBoolean(false);
        try {
            engine.translateAsync(stepRequest, new TranslationCallback() {
                @Override
                public void onSuccess(TranslationResult result) {
                    if (!stepSettled.compareAndSet(false, true)) {
                        return;
                    }
                    if (token.isCancelled()) {
                        return;
                    }
                    results[index] = result != null ? result.translatedText() : "";
                    runPollStepAsync(
                            engine, inputs, index + 1, results, targetCode, taskCtx, token,
                            hasQuestion, answerOptions, hasSolution, asyncCb
                    );
                }

                @Override
                public void onError(TranslationException error) {
                    if (!stepSettled.compareAndSet(false, true)) {
                        return;
                    }
                    if (error != null && error.isCancelled()) {
                        token.cancel();
                        asyncCb.onError(error);
                    } else {
                        asyncCb.onError(error != null
                                ? error
                                : new TranslationException(TranslationException.ErrorCode.UNKNOWN, "Translation failed"));
                    }
                }
            });
        } catch (Throwable t) {
            if (stepSettled.compareAndSet(false, true)) {
                TranslationException wrapped = wrapUnexpectedThrowable(t);
                if (wrapped.isCancelled()) {
                    token.cancel();
                }
                asyncCb.onError(wrapped);
            }
        }
    }

    private int resolveEffectiveProviderWithContext(int requestedProvider, TranslationTaskContext context) {
        if (requestedProvider != TranslationProviderId.AUTO) {
            return TranslatorConfig.resolveEffectiveProvider(requestedProvider);
        }
        if (context != null && context.hasResolvedProvider()) {
            return context.getResolvedProviderId();
        }
        return TranslatorConfig.resolveEffectiveProvider(requestedProvider);
    }

    private int resolveSubmissionProvider(int requestedProvider, TranslationTaskContext context) {
        if (requestedProvider != TranslationProviderId.AUTO) {
            return TranslatorConfig.resolveEffectiveProvider(requestedProvider);
        }
        if (context != null && context.hasResolvedProvider()) {
            return context.getResolvedProviderId();
        }
        return TranslatorConfig.resolveEffectiveProvider(TranslationProviderId.AUTO);
    }

    public TranslationTaskContext pinContextForProvider(
            TranslationTaskContext baseContext,
            int pinnedProvider,
            Locale pinnedLocale,
            String optionalChatContext
    ) {
        return pinContextForSubmission(baseContext, pinnedProvider, pinnedLocale, optionalChatContext);
    }

    private TranslationTaskContext pinContextForSubmission(
            TranslationTaskContext baseContext,
            int pinnedProvider,
            Locale pinnedLocale,
            String optionalChatContext
    ) {
        TranslationTaskContext safeBase = baseContext != null ? baseContext : TranslationTaskContext.EMPTY;
        LlmProviderConfig pinnedLlm = safeBase.getPinnedLlmSession();
        if (pinnedProvider == TranslationProviderId.LLM && pinnedLlm == null) {
            try {
                pinnedLlm = llmSessionCapturer.get();
            } catch (Throwable ignore) {
                pinnedLlm = null;
            }
        }
        TranslationTaskContext.Builder builder = safeBase.toBuilder()
                .resolvedProviderId(pinnedProvider)
                .targetLanguage(TranslationLocaleUtils.formatLocaleCode(pinnedLocale))
                .configEpoch(TranslatorConfig.getConfigEpoch())
                .pinnedLlmSession(pinnedLlm);
        if (optionalChatContext != null && !optionalChatContext.trim().isEmpty()) {
            builder.chatContext(optionalChatContext);
        }
        return builder.build();
    }

    private TranslationEngine resolveEngineOrThrow(int providerId) throws TranslationException {
        try {
            TranslationEngine engine = engineResolver.resolve(providerId);
            if (engine == null) {
                throw TranslationException.clientError("Unsupported translation provider: " + providerId, 0);
            }
            return engine;
        } catch (IllegalArgumentException e) {
            throw TranslationException.clientError(e.getMessage(), 0);
        }
    }

    private static TranslationTaskCallback<TLRPC.TL_textWithEntities> wrapEntitiesCallback(EntitiesCallback callback) {
        return new TranslationTaskCallback<TLRPC.TL_textWithEntities>() {
            @Override
            public void onSuccess(TLRPC.TL_textWithEntities result) {
                if (callback != null) {
                    callback.onSuccess(result);
                }
            }

            @Override
            public void onError(TranslationException error) {
                if (callback != null) {
                    callback.onFailed(error.isTerminal(), formatErrorMessage(error));
                }
            }

            @Override
            public void onCancelled() {
                if (callback != null) {
                    callback.onCancelled();
                }
            }
        };
    }

    public static String formatErrorMessage(Throwable error) {
        if (error == null) {
            return "Translation failed";
        }
        String msg = error.getMessage();
        return (msg != null && !msg.isEmpty()) ? msg : error.getClass().getSimpleName();
    }
}
