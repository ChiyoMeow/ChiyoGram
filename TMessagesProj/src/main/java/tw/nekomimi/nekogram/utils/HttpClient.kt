package tw.nekomimi.nekogram.utils

import io.github.chiyomeow.chiyogram.core.network.ChiyoHttpClient
import okhttp3.MediaType
import okhttp3.OkHttpClient

/**
 * Legacy compatibility facade delegating to {@link ChiyoHttpClient}.
 */
object HttpClient {

    @JvmField
    val MEDIA_TYPE_JSON: MediaType = ChiyoHttpClient.MEDIA_TYPE_JSON

    val instance: OkHttpClient
        get() = ChiyoHttpClient.defaultClient()

    val llmInstance: OkHttpClient
        get() = ChiyoHttpClient.llmClient()

    val transcribeInstance: OkHttpClient
        get() = ChiyoHttpClient.transcribeClient()
}
