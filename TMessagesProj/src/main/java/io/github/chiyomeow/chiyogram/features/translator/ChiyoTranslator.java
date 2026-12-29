package io.github.chiyomeow.chiyogram.features.translator;

import org.telegram.messenger.LocaleController;
import org.telegram.messenger.TranslateController;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.Locale;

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

    public ChiyoTranslator(
            EngineResolver engineResolver,
            EntityTranslationCodec entityCodec,
            TranslationDispatcher dispatcher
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
        Locale targetLocale = to != null ? to : resolveDefaultTargetLocale();
        int effectiveProvider = TranslatorConfig.resolveEffectiveProvider(requestedProvider);
        TranslationEngine engine = resolveEngineOrThrow(effectiveProvider);
        String targetCode = TranslationLocaleUtils.resolveProviderTargetCode(effectiveProvider, targetLocale);
        TranslationCancellationToken safeToken = token != null ? token : TranslationCancellationToken.NONE;
        TranslationTaskContext safeContext = context != null ? context : TranslationTaskContext.EMPTY;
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
        Locale targetLocale = to != null ? to : resolveDefaultTargetLocale();
        int effectiveProvider = TranslatorConfig.resolveEffectiveProvider(requestedProvider);
        TranslationEngine engine = resolveEngineOrThrow(effectiveProvider);
        String targetCode = TranslationLocaleUtils.resolveProviderTargetCode(effectiveProvider, targetLocale);
        TranslationCancellationToken safeToken = token != null ? token : TranslationCancellationToken.NONE;
        safeToken.throwIfCancelled();

        boolean hasEntities = entities != null && !entities.isEmpty();
        String payload = entityCodec.preparePayload(query, entities);
        TranslationTaskContext safeContext = context != null ? context : TranslationTaskContext.EMPTY;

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
        int articleProvider = TranslatorConfig.resolveArticleProvider();
        int effectiveProvider = TranslatorConfig.resolveBulkTranslateProvider(articleProvider);
        return translatePlainSync(to, query, effectiveProvider, context, token);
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

        int effectiveProvider = requestedProvider != TranslationProviderId.AUTO
                ? TranslatorConfig.resolveEffectiveProvider(requestedProvider)
                : TranslatorConfig.resolveBulkTranslateProvider(TranslatorConfig.getDefaultProvider());

        TranslateController.PollText translatedPoll = new TranslateController.PollText();
        if (query.question != null && query.question.text != null) {
            safeToken.throwIfCancelled();
            TranslationResult qRes = translatePlainSync(to, query.question.text, effectiveProvider, context, safeToken);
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
                TranslationResult aRes = translatePlainSync(to, answerText, effectiveProvider, context, safeToken);
                TLRPC.TL_textWithEntities aText = new TLRPC.TL_textWithEntities();
                aText.text = aRes.translatedText();
                translatedAnswer.text = aText;
                translatedAnswer.option = answer.option;
                translatedPoll.answers.add(translatedAnswer);
            }
        }
        if (query.solution != null && query.solution.text != null) {
            safeToken.throwIfCancelled();
            TranslationResult sRes = translatePlainSync(to, query.solution.text, effectiveProvider, context, safeToken);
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
        TranslationTaskContext safeContext = context != null ? context : TranslationTaskContext.EMPTY;
        return dispatcher.submit(safeContext, (taskCtx, token) ->
                translatePlainSync(to, query, provider, taskCtx, token).translatedText(),
                new TranslationTaskCallback<String>() {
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
                });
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
        TranslationTaskContext safeContext = context != null ? context : TranslationTaskContext.EMPTY;
        return dispatcher.submit(safeContext, (taskCtx, token) ->
                translateWithEntitiesSync(to, query, entities, provider, taskCtx, token).textWithEntities(),
                wrapEntitiesCallback(callback));
    }

    public TranslationTaskHandle translateWithContext(
            Locale to,
            String query,
            ArrayList<TLRPC.MessageEntity> entities,
            String chatContext,
            TranslationTaskContext context,
            EntitiesCallback callback
    ) {
        int bulkProvider = TranslatorConfig.resolveBulkTranslateProvider(TranslatorConfig.getDefaultProvider());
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
        TranslationTaskContext baseCtx = context != null ? context : TranslationTaskContext.EMPTY;
        TranslationTaskContext effectiveCtx = (chatContext != null && !chatContext.trim().isEmpty())
                ? baseCtx.withChatContext(chatContext)
                : baseCtx;
        return dispatcher.submit(effectiveCtx, (taskCtx, token) ->
                translateWithEntitiesSync(to, query, entities, provider, taskCtx, token).textWithEntities(),
                wrapEntitiesCallback(callback));
    }

    public TranslationTaskHandle translatePoll(
            Locale to,
            TranslateController.PollText query,
            TranslationTaskContext context,
            PollCallback callback
    ) {
        TranslationTaskContext safeContext = context != null ? context : TranslationTaskContext.EMPTY;
        return dispatcher.submit(safeContext, (taskCtx, token) ->
                translatePollSync(to, query, TranslationProviderId.AUTO, taskCtx, token),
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
                });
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
