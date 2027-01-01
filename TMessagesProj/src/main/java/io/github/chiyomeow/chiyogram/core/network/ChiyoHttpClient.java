package io.github.chiyomeow.chiyogram.core.network;

import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;

/**
 * Shared OkHttp client registry for ChiyoGram network infrastructure.
 *
 * <p>Preserves the exact timeout profiles of legacy {@code tw.nekomimi.nekogram.utils.HttpClient}
 * while sharing a single underlying {@link okhttp3.ConnectionPool} and {@link okhttp3.Dispatcher}
 * across default, LLM, and transcription workloads.
 */
public final class ChiyoHttpClient {

    public static final MediaType MEDIA_TYPE_JSON = MediaType.get("application/json; charset=utf-8");

    private ChiyoHttpClient() {
    }

    private static final class Holder {
        static final OkHttpClient DEFAULT = new OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(0, TimeUnit.SECONDS)
                .writeTimeout(10, TimeUnit.SECONDS)
                .callTimeout(30, TimeUnit.SECONDS)
                .build();

        static final OkHttpClient LLM = DEFAULT.newBuilder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(0, TimeUnit.SECONDS)
                .writeTimeout(10, TimeUnit.SECONDS)
                .callTimeout(40, TimeUnit.SECONDS)
                .build();

        static final OkHttpClient TRANSCRIBE = LLM.newBuilder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(0, TimeUnit.SECONDS)
                .writeTimeout(0, TimeUnit.SECONDS)
                .callTimeout(60, TimeUnit.SECONDS)
                .build();
    }

    public static OkHttpClient defaultClient() {
        return Holder.DEFAULT;
    }

    public static OkHttpClient llmClient() {
        return Holder.LLM;
    }

    public static OkHttpClient transcribeClient() {
        return Holder.TRANSCRIBE;
    }
}
