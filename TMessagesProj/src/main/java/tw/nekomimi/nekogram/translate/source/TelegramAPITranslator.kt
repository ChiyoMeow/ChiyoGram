package tw.nekomimi.nekogram.translate.source

import android.text.TextUtils
import kotlinx.coroutines.suspendCancellableCoroutine
import org.telegram.messenger.FileLog
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLObject
import org.telegram.tgnet.TLRPC
import org.telegram.tgnet.TLRPC.TL_error
import org.telegram.tgnet.TLRPC.TL_messages_translateResult
import org.telegram.tgnet.TLRPC.TL_messages_translateText
import org.telegram.ui.Components.TranslateAlert2
import io.github.chiyomeow.chiyogram.features.translator.TranslationLocaleUtils
import io.github.chiyomeow.chiyogram.features.translator.formatting.HTMLKeeper
import tw.nekomimi.nekogram.translate.Translator
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

object TelegramAPITranslator : Translator {

    override suspend fun doTranslate(
        from: String, to: String, query: String, entities: ArrayList<TLRPC.MessageEntity>
    ): TLRPC.TL_textWithEntities {

        return suspendCancellableCoroutine { continuation ->
            val originalText = TLRPC.TL_textWithEntities()
            originalText.text = query
            originalText.entities = entities

            val textToTranslate = if (entities.isNotEmpty()) HTMLKeeper.entitiesToHtml(
                query,
                entities,
                false
            ) else query

            val req = TL_messages_translateText()
            req.peer = null
            req.flags = req.flags or 2
            req.text.add(TLRPC.TL_textWithEntities().apply {
                text = textToTranslate
            })
            req.to_lang = to

            try {
                ConnectionsManager.getInstance(UserConfig.selectedAccount)
                    .sendRequest(req) { res: TLObject?, err: TL_error? ->
                        if (res is TL_messages_translateResult && res.result.isNotEmpty()) {
                            val apiResult = res.result[0]

                            var finalText = TLRPC.TL_textWithEntities()

                            if (entities.isNotEmpty()) {
                                val resultPair =
                                    HTMLKeeper.htmlToEntities(apiResult.text, entities, false)
                                finalText.text = resultPair.first
                                finalText.entities = resultPair.second

                                finalText = TranslateAlert2.preprocess(originalText, finalText)
                            } else {
                                finalText.text = apiResult.text
                            }

                            continuation.resume(finalText)
                        } else {
                            if (err?.text != null && err.text!!.isNotEmpty()) {
                                FileLog.e(err.text)
                            }
                            continuation.resumeWithException(RuntimeException("An unexpected error occurred during Telegram API call: ${err?.text ?: "Unknown error"}"))
                        }
                    }
            } catch (e: Exception) {
                FileLog.e(e)
                continuation.resumeWithException(e)
            }
        }
    }

    @JvmStatic
    fun convertLanguageCode(language: String, country: String): String {
        return TranslationLocaleUtils.toTelegramLanguageCode(language, country)
    }
}
