package tw.nekomimi.nekogram.translate.source

import io.github.chiyomeow.chiyogram.features.llm.LlmConfig
import io.github.chiyomeow.chiyogram.features.llm.LlmProviderConfig
import io.github.chiyomeow.chiyogram.features.translator.TranslationCancellationToken
import io.github.chiyomeow.chiyogram.features.translator.TranslationCallback
import io.github.chiyomeow.chiyogram.features.translator.TranslationException
import io.github.chiyomeow.chiyogram.features.translator.TranslationProviderId
import io.github.chiyomeow.chiyogram.features.translator.TranslationRequest
import io.github.chiyomeow.chiyogram.features.translator.TranslationResult
import io.github.chiyomeow.chiyogram.features.translator.TranslationTaskContext
import io.github.chiyomeow.chiyogram.features.translator.formatting.EntityTranslationCodec
import io.github.chiyomeow.chiyogram.features.translator.providers.LlmTranslationProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ThreadContextElement
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.telegram.tgnet.TLRPC
import tw.nekomimi.nekogram.translate.Translator
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

object LLMTranslator : Translator {

    private val translationContextThreadLocal = ThreadLocal<String?>()
    private val pinnedSessionThreadLocal = ThreadLocal<PinnedSessionState?>()

    class PinnedSessionState(
        val session: LlmProviderConfig,
        val fallbackUsed: AtomicBoolean = AtomicBoolean(false)
    )

    private class TranslationContextElement(
        private val translationContext: String?
    ) : ThreadContextElement<String?> {
        companion object Key : CoroutineContext.Key<TranslationContextElement>

        override val key: CoroutineContext.Key<TranslationContextElement>
            get() = Key

        override fun updateThreadContext(context: CoroutineContext): String? {
            val oldState = translationContextThreadLocal.get()
            translationContextThreadLocal.set(translationContext)
            return oldState
        }

        override fun restoreThreadContext(context: CoroutineContext, oldState: String?) {
            translationContextThreadLocal.set(oldState)
        }
    }

    private class PinnedSessionContextElement(
        private val pinnedState: PinnedSessionState?
    ) : ThreadContextElement<PinnedSessionState?> {
        companion object Key : CoroutineContext.Key<PinnedSessionContextElement>

        override val key: CoroutineContext.Key<PinnedSessionContextElement>
            get() = Key

        override fun updateThreadContext(context: CoroutineContext): PinnedSessionState? {
            val oldState = pinnedSessionThreadLocal.get()
            pinnedSessionThreadLocal.set(pinnedState)
            return oldState
        }

        override fun restoreThreadContext(context: CoroutineContext, oldState: PinnedSessionState?) {
            pinnedSessionThreadLocal.set(oldState)
        }
    }

    @JvmStatic
    fun getContextMessageLimit(): Int {
        return LlmConfig.getContextMessageLimit()
    }

    fun capturePinnedSession(): LlmProviderConfig {
        return LlmTranslationProvider.capturePinnedSession()
    }

    suspend fun <T> withTranslationContext(context: String?, block: suspend () -> T): T {
        return withContext(TranslationContextElement(context)) { block() }
    }

    suspend fun <T> withPinnedSession(state: PinnedSessionState?, block: suspend () -> T): T {
        return withContext(PinnedSessionContextElement(state)) { block() }
    }

    override suspend fun doTranslate(
        from: String,
        to: String,
        query: String,
        entities: ArrayList<TLRPC.MessageEntity>
    ): TLRPC.TL_textWithEntities {
        val codec = EntityTranslationCodec.getDefault()
        val payload = codec.preparePayload(query, entities)
        val pinnedState = pinnedSessionThreadLocal.get()
        val taskContext = TranslationTaskContext.builder()
            .chatContext(translationContextThreadLocal.get())
            .pinnedLlmSession(pinnedState?.session)
            .build()

        val result = try {
            suspendCancellableCoroutine<TranslationResult> { continuation ->
                val cancelToken = TranslationCancellationToken()
                continuation.invokeOnCancellation { cancelToken.cancel() }
                val request = TranslationRequest(payload, from, to, entities.isNotEmpty(), cancelToken, taskContext)
                LlmTranslationProvider.getInstance().translateAsync(request, object : TranslationCallback {
                    override fun onSuccess(result: TranslationResult) {
                        if (continuation.isActive) {
                            continuation.resume(result)
                        }
                    }

                    override fun onError(error: TranslationException) {
                        if (!continuation.isActive) return
                        if (error.isCancelled) {
                            continuation.cancel(CancellationException(error.message))
                        } else {
                            continuation.resumeWithException(error)
                        }
                    }
                })
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: TranslationException) {
            when {
                e.isCancelled -> throw CancellationException(e.message)
                e.isTerminal -> throw UnsupportedOperationException(e.message ?: "LLM translation error")
                else -> throw IOException(e.message ?: "LLM translation failed", e)
            }
        }

        if (result.providerId() != TranslationProviderId.LLM) {
            pinnedState?.fallbackUsed?.set(true)
        }
        return codec.restoreResult(result.translatedText(), query, entities)
    }

    class RateLimitException(message: String) : Exception(message)
}
