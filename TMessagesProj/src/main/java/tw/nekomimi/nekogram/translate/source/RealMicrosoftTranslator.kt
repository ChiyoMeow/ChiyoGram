package tw.nekomimi.nekogram.translate.source

import io.github.chiyomeow.chiyogram.features.translator.TranslationException
import io.github.chiyomeow.chiyogram.features.translator.TranslationLanguageNormalizer
import io.github.chiyomeow.chiyogram.features.translator.formatting.HTMLKeeper
import io.github.chiyomeow.chiyogram.features.translator.providers.MicrosoftCognitiveProvider
import kotlinx.coroutines.CancellationException
import org.telegram.messenger.LocaleController.getString
import org.telegram.messenger.R
import org.telegram.tgnet.TLRPC
import org.telegram.ui.Components.TranslateAlert2
import tw.nekomimi.nekogram.translate.Translator
import tw.nekomimi.nekogram.translate.translateSuspend

object RealMicrosoftTranslator : Translator {

    private val provider = MicrosoftCognitiveProvider.getInstance()

    override suspend fun doTranslate(
        from: String,
        to: String,
        query: String,
        entities: ArrayList<TLRPC.MessageEntity>
    ): TLRPC.TL_textWithEntities {

        val fromLang = TranslationLanguageNormalizer.toMicrosoftCognitiveSource(from)
        val toLang = TranslationLanguageNormalizer.toMicrosoftCognitiveTarget(to)

        if (!provider.supportsTargetLanguage(toLang)) {
            throw UnsupportedOperationException(getString(R.string.TranslateApiUnsupported) + " " + to)
        }

        val originalText = TLRPC.TL_textWithEntities()
        originalText.text = query
        originalText.entities = entities

        val textToTranslate = if (entities.isNotEmpty()) HTMLKeeper.entitiesToHtml(
            query,
            entities,
            false
        ) else query

        try {
            val translatedText = provider.translateSuspend(
                textToTranslate,
                fromLang,
                toLang,
                entities.isNotEmpty()
            ).translatedText()

            var finalText = TLRPC.TL_textWithEntities()
            if (entities.isNotEmpty()) {
                val resultPair = HTMLKeeper.htmlToEntities(translatedText, entities, false)
                finalText.text = resultPair.first
                finalText.entities = resultPair.second
                finalText = TranslateAlert2.preprocess(originalText, finalText)
            } else {
                finalText.text = translatedText
            }

            return finalText
        } catch (e: CancellationException) {
            throw e
        } catch (e: TranslationException) {
            when (e.errorCode) {
                TranslationException.ErrorCode.CANCELLED -> throw CancellationException(e.message)
                TranslationException.ErrorCode.UNSUPPORTED_LANGUAGE ->
                    throw UnsupportedOperationException(getString(R.string.TranslateApiUnsupported) + " " + to)
                else -> error(e.message ?: "Failed to translate")
            }
        } catch (e: Exception) {
            error(e.message ?: "Failed to translate")
        }
    }
}
