package tw.nekomimi.nekogram.translate.source

import io.github.chiyomeow.chiyogram.features.translator.TranslationException
import io.github.chiyomeow.chiyogram.features.translator.formatting.EntityTranslationCodec
import io.github.chiyomeow.chiyogram.features.translator.providers.DeepLProvider
import kotlinx.coroutines.CancellationException
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.R
import org.telegram.tgnet.TLRPC
import tw.nekomimi.nekogram.translate.Translator
import tw.nekomimi.nekogram.translate.translateSuspend

object DeepLTranslator : Translator {

    override suspend fun doTranslate(
        from: String, to: String, query: String, entities: ArrayList<TLRPC.MessageEntity>
    ): TLRPC.TL_textWithEntities {
        val codec = EntityTranslationCodec.getDefault()
        val payload = codec.preparePayload(query, entities)
        val translatedText = try {
            DeepLProvider.getInstance().translateSuspend(
                payload,
                from,
                to,
                entities.isNotEmpty()
            ).translatedText()
        } catch (e: CancellationException) {
            throw e
        } catch (e: TranslationException) {
            when (e.errorCode) {
                TranslationException.ErrorCode.CANCELLED -> throw CancellationException(e.message)
                TranslationException.ErrorCode.UNSUPPORTED_LANGUAGE ->
                    throw UnsupportedOperationException(getString(R.string.TranslateApiUnsupported) + " " + to)
                TranslationException.ErrorCode.INVALID_API_KEY ->
                    throw UnsupportedOperationException(e.message)
                else -> error(e.message ?: "DeepL translation failed")
            }
        }
        return codec.restoreResult(translatedText, query, entities)
    }
}
