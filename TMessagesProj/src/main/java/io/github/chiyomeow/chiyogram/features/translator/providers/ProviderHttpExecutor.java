package io.github.chiyomeow.chiyogram.features.translator.providers;

import java.io.IOException;

import io.github.chiyomeow.chiyogram.features.translator.TranslationCallback;
import io.github.chiyomeow.chiyogram.features.translator.TranslationCancellationToken;
import io.github.chiyomeow.chiyogram.features.translator.TranslationException;
import io.github.chiyomeow.chiyogram.features.translator.TranslationResult;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Shared cancellation-aware OkHttp sync/async execution helper for pure-Java translation providers.
 */
final class ProviderHttpExecutor {

    @FunctionalInterface
    interface RequestSupplier {
        Request build() throws TranslationException;
    }

    @FunctionalInterface
    interface ResponseHandler {
        TranslationResult handle(int code, boolean successful, String body) throws TranslationException;
    }

    @FunctionalInterface
    interface NetworkErrorMapper {
        TranslationException map(IOException error);
    }

    private ProviderHttpExecutor() {
    }

    static TranslationResult executeSync(
            OkHttpClient httpClient,
            TranslationCancellationToken token,
            RequestSupplier requestSupplier,
            ResponseHandler responseHandler,
            NetworkErrorMapper networkErrorMapper
    ) throws TranslationException {
        TranslationCancellationToken safeToken = token != null ? token : TranslationCancellationToken.NONE;
        safeToken.throwIfCancelled();

        Request httpRequest = requestSupplier.build();
        Call call = httpClient.newCall(httpRequest);
        safeToken.registerOnCancel(call::cancel);
        safeToken.throwIfCancelled();

        try (Response response = call.execute()) {
            safeToken.throwIfCancelled();
            int code = response.code();
            ResponseBody responseBody = response.body();
            String bodyString = responseBody != null ? responseBody.string() : "";
            safeToken.throwIfCancelled();
            return responseHandler.handle(code, response.isSuccessful(), bodyString);
        } catch (TranslationException e) {
            throw e;
        } catch (IOException e) {
            if (safeToken.isCancelled()) {
                throw TranslationException.cancelled();
            }
            throw networkErrorMapper.map(e);
        }
    }

    static void executeAsync(
            OkHttpClient httpClient,
            TranslationCancellationToken token,
            RequestSupplier requestSupplier,
            ResponseHandler responseHandler,
            NetworkErrorMapper networkErrorMapper,
            TranslationCallback callback
    ) {
        TranslationCancellationToken safeToken = token != null ? token : TranslationCancellationToken.NONE;
        TranslationCallback guarded = TranslationCallback.guarded(callback, safeToken);
        if (safeToken.isCancelled()) {
            return;
        }

        final Request httpRequest;
        try {
            httpRequest = requestSupplier.build();
        } catch (TranslationException e) {
            if (e.isCancelled()) {
                safeToken.cancel();
            } else {
                guarded.onError(e);
            }
            return;
        } catch (RuntimeException e) {
            guarded.onError(new TranslationException(
                    TranslationException.ErrorCode.UNKNOWN,
                    e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName(),
                    0,
                    false,
                    e
            ));
            return;
        }

        if (safeToken.isCancelled()) {
            return;
        }

        final Call call = httpClient.newCall(httpRequest);
        safeToken.registerOnCancel(call::cancel);
        if (safeToken.isCancelled()) {
            call.cancel();
            return;
        }

        call.enqueue(new Callback() {
            @Override
            public void onFailure(Call c, IOException e) {
                if (safeToken.isCancelled()) {
                    return;
                }
                guarded.onError(networkErrorMapper.map(e));
            }

            @Override
            public void onResponse(Call c, Response response) {
                try (Response res = response) {
                    if (safeToken.isCancelled()) {
                        return;
                    }
                    int code = res.code();
                    ResponseBody responseBody = res.body();
                    String bodyString = responseBody != null ? responseBody.string() : "";
                    if (safeToken.isCancelled()) {
                        return;
                    }
                    TranslationResult result = responseHandler.handle(code, res.isSuccessful(), bodyString);
                    guarded.onSuccess(result);
                } catch (TranslationException e) {
                    if (e.isCancelled()) {
                        safeToken.cancel();
                    } else if (!safeToken.isCancelled()) {
                        guarded.onError(e);
                    }
                } catch (IOException e) {
                    if (!safeToken.isCancelled()) {
                        guarded.onError(networkErrorMapper.map(e));
                    }
                } catch (RuntimeException e) {
                    if (!safeToken.isCancelled()) {
                        guarded.onError(new TranslationException(
                                TranslationException.ErrorCode.UNKNOWN,
                                e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName(),
                                0,
                                false,
                                e
                        ));
                    }
                }
            }
        });
    }
}
