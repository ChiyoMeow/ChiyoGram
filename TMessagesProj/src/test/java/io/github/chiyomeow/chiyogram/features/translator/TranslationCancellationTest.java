package io.github.chiyomeow.chiyogram.features.translator;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import io.github.chiyomeow.chiyogram.features.translator.providers.DeepLFreeProvider;
import io.github.chiyomeow.chiyogram.features.translator.providers.GoogleFallbackProvider;
import io.github.chiyomeow.chiyogram.features.translator.providers.MicrosoftCognitiveProvider;
import kotlin.Unit;
import kotlin.coroutines.Continuation;
import kotlin.coroutines.CoroutineContext;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlinx.coroutines.BuildersKt;
import kotlinx.coroutines.CompletableJob;
import kotlinx.coroutines.CoroutineScope;
import kotlinx.coroutines.CoroutineScopeKt;
import kotlinx.coroutines.CoroutineStart;
import kotlinx.coroutines.Dispatchers;
import kotlinx.coroutines.Job;
import kotlinx.coroutines.JobKt;
import okhttp3.Call;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import okio.BufferedSource;
import okio.Okio;
import okio.Source;
import okio.Timeout;
import tw.nekomimi.nekogram.translate.TranslatorKt;

public class TranslationCancellationTest {

    @Test
    public void cancellationTokenNotifiesRegisteredAndLateListenersExactlyOnce() {
        TranslationCancellationToken token = new TranslationCancellationToken();
        AtomicInteger preCancelCalls = new AtomicInteger(0);
        AtomicInteger postCancelCalls = new AtomicInteger(0);

        token.registerOnCancel(preCancelCalls::incrementAndGet);
        assertFalse(token.isCancelled());

        token.cancel();
        token.cancel(); // idempotent
        assertTrue(token.isCancelled());
        assertEquals(1, preCancelCalls.get());

        // Late registration after cancel triggers immediately so in-flight HTTP calls abort right away.
        token.registerOnCancel(postCancelCalls::incrementAndGet);
        assertEquals(1, postCancelCalls.get());

        TranslationException ex = assertThrows(TranslationException.class, token::throwIfCancelled);
        assertTrue(ex.isCancelled());
        assertTrue(ex.isTerminal());
    }

    @Test
    public void noneTokenIsNeverCancelled() throws Exception {
        TranslationCancellationToken.NONE.cancel();
        assertFalse(TranslationCancellationToken.NONE.isCancelled());
        TranslationCancellationToken.NONE.throwIfCancelled();
    }

    @Test
    public void guardedCallbackSuppressesDeliveryAfterCancellationAndBlocksDuplicates() {
        TranslationCancellationToken token = new TranslationCancellationToken();
        AtomicInteger successes = new AtomicInteger(0);
        AtomicInteger errors = new AtomicInteger(0);

        TranslationCallback guarded = TranslationCallback.guarded(new TranslationCallback() {
            @Override
            public void onSuccess(TranslationResult result) {
                successes.incrementAndGet();
            }

            @Override
            public void onError(TranslationException error) {
                errors.incrementAndGet();
            }
        }, token);

        token.cancel();
        guarded.onSuccess(new TranslationResult("ignored", "en", TranslationProviderId.DEEPL));
        guarded.onError(TranslationException.networkError("ignored", null));

        assertEquals(0, successes.get());
        assertEquals(0, errors.get());
    }

    @Test
    public void guardedCallbackDeliversAtMostOneTerminalEvent() {
        TranslationCancellationToken token = new TranslationCancellationToken();
        AtomicInteger successes = new AtomicInteger(0);
        AtomicInteger errors = new AtomicInteger(0);

        TranslationCallback guarded = TranslationCallback.guarded(new TranslationCallback() {
            @Override
            public void onSuccess(TranslationResult result) {
                successes.incrementAndGet();
            }

            @Override
            public void onError(TranslationException error) {
                errors.incrementAndGet();
            }
        }, token);

        guarded.onSuccess(new TranslationResult("first", "en", TranslationProviderId.GOOGLE));
        guarded.onSuccess(new TranslationResult("duplicate", "en", TranslationProviderId.GOOGLE));
        guarded.onError(TranslationException.rateLimited("late error", 429));

        assertEquals(1, successes.get());
        assertEquals(0, errors.get());
    }

    @Test
    public void guardedCallbackSuppressesCancelledErrorEvenWhenTokenWasNotExplicitlyCancelled() {
        AtomicInteger errors = new AtomicInteger(0);
        TranslationCallback guarded = TranslationCallback.guarded(new TranslationCallback() {
            @Override
            public void onSuccess(TranslationResult result) {
            }

            @Override
            public void onError(TranslationException error) {
                errors.incrementAndGet();
            }
        }, TranslationCancellationToken.NONE);

        guarded.onError(TranslationException.cancelled());
        assertEquals(0, errors.get());
    }

    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

    private static List<TranslationEngine> createAllJavaProviders(OkHttpClient client) {
        return Arrays.asList(
                new DeepLFreeProvider(client, DeepLFreeProvider.DEFAULT_ENDPOINT),
                new GoogleFallbackProvider(client, GoogleFallbackProvider.DEFAULT_ENDPOINT, new SecureRandom()),
                new MicrosoftCognitiveProvider(client, MicrosoftCognitiveProvider.DEFAULT_HOST_AND_PATH)
        );
    }

    @Test
    public void asyncProvidersCancelInFlightOkHttpCallImmediatelyAndSuppressCallbacks() throws Exception {
        for (int i = 0; i < 3; i++) {
            CountDownLatch requestEntered = new CountDownLatch(1);
            CountDownLatch releaseHttp = new CountDownLatch(1);
            CountDownLatch httpFinished = new CountDownLatch(1);
            AtomicReference<Call> inFlightCall = new AtomicReference<>();

            OkHttpClient blockingClient = new OkHttpClient.Builder()
                    .addInterceptor(chain -> {
                        inFlightCall.set(chain.call());
                        requestEntered.countDown();
                        try {
                            releaseHttp.await(5, TimeUnit.SECONDS);
                        } catch (InterruptedException ignored) {
                            Thread.currentThread().interrupt();
                        } finally {
                            httpFinished.countDown();
                        }
                        return new Response.Builder()
                                .request(chain.request())
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .body(ResponseBody.create("{}", JSON))
                                .build();
                    })
                    .build();

            try {
                TranslationEngine provider = createAllJavaProviders(blockingClient).get(i);
                TranslationCancellationToken token = new TranslationCancellationToken();
                AtomicInteger successes = new AtomicInteger(0);
                AtomicInteger errors = new AtomicInteger(0);

                provider.translateAsync(
                        new TranslationRequest("Hello", "auto", "fr", false, token),
                        new TranslationCallback() {
                            @Override
                            public void onSuccess(TranslationResult result) {
                                successes.incrementAndGet();
                            }

                            @Override
                            public void onError(TranslationException error) {
                                errors.incrementAndGet();
                            }
                        }
                );

                assertTrue("HTTP call should enter interceptor", requestEntered.await(5, TimeUnit.SECONDS));
                assertNotNull(inFlightCall.get());
                assertFalse("Call should not be canceled before token.cancel()", inFlightCall.get().isCanceled());

                // Cancel while the HTTP interceptor is still actively blocked.
                token.cancel();

                assertTrue("OkHttp Call must be canceled immediately while in-flight",
                        inFlightCall.get().isCanceled());

                // Release blocked interceptor and verify zero callbacks fire after cancellation.
                releaseHttp.countDown();
                assertTrue(httpFinished.await(5, TimeUnit.SECONDS));
                blockingClient.dispatcher().executorService().shutdown();
                blockingClient.dispatcher().executorService().awaitTermination(5, TimeUnit.SECONDS);

                assertEquals(0, successes.get());
                assertEquals(0, errors.get());
            } finally {
                releaseHttp.countDown();
                blockingClient.dispatcher().executorService().shutdownNow();
            }
        }
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    public void coroutineCancelImmediatelyCancelsInFlightHttpCallViaTranslateSuspend() throws Exception {
        for (int i = 0; i < 3; i++) {
            CountDownLatch requestEntered = new CountDownLatch(1);
            CountDownLatch releaseHttp = new CountDownLatch(1);
            CountDownLatch jobCompleted = new CountDownLatch(1);
            AtomicReference<Call> inFlightCall = new AtomicReference<>();
            AtomicReference<Throwable> completionCause = new AtomicReference<>();

            int providerIndex = i;
            OkHttpClient blockingClient = new OkHttpClient.Builder()
                    .addInterceptor(chain -> {
                        inFlightCall.set(chain.call());
                        requestEntered.countDown();
                        try {
                            releaseHttp.await(5, TimeUnit.SECONDS);
                        } catch (InterruptedException ignored) {
                            Thread.currentThread().interrupt();
                        }
                        String payload = providerIndex == 0
                                ? "{\"translations\":[{\"detected_source_language\":\"en\",\"text\":\"Bonjour\"}]}"
                                : (providerIndex == 1
                                        ? "{\"translation\":\"Bonjour\",\"sourceLanguage\":\"en\"}"
                                        : "[{\"detectedLanguage\":{\"language\":\"en\"},\"translations\":[{\"text\":\"Bonjour\"}]}]");
                        return new Response.Builder()
                                .request(chain.request())
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .body(ResponseBody.create(payload, JSON))
                                .build();
                    })
                    .build();

            CoroutineScope scope = CoroutineScopeKt.CoroutineScope(Dispatchers.getIO());
            try {
                TranslationEngine provider = createAllJavaProviders(blockingClient).get(i);
                Job job = BuildersKt.launch(
                        scope,
                        EmptyCoroutineContext.INSTANCE,
                        CoroutineStart.DEFAULT,
                        (cs, cont) -> TranslatorKt.translateSuspend(
                                provider, "Hello", "auto", "fr", false, (Continuation) cont
                        )
                );
                job.invokeOnCompletion(cause -> {
                    completionCause.set(cause);
                    jobCompleted.countDown();
                    return Unit.INSTANCE;
                });

                assertTrue("HTTP call must start inside coroutine", requestEntered.await(5, TimeUnit.SECONDS));
                assertNotNull(inFlightCall.get());
                assertFalse(inFlightCall.get().isCanceled());

                // Cancel the Kotlin coroutine job while the HTTP request is still blocked.
                job.cancel(new CancellationException("user cancelled"));

                assertTrue("Coroutine job must complete promptly without waiting for blocked HTTP",
                        jobCompleted.await(5, TimeUnit.SECONDS));
                assertTrue("Job must be cancelled", job.isCancelled());
                assertTrue("Job must be completed", job.isCompleted());
                assertTrue("Completion cause must be CancellationException",
                        completionCause.get() instanceof CancellationException);
                assertTrue("In-flight OkHttp Call must be cancelled immediately when coroutine cancels",
                        inFlightCall.get().isCanceled());
            } finally {
                releaseHttp.countDown();
                CoroutineScopeKt.cancel(scope, null);
                blockingClient.dispatcher().executorService().shutdownNow();
            }
        }
    }

    @Test
    public void translateSuspendCompletesNormallyWhenActiveAndSkipsHttpWhenAlreadyCancelled() throws Exception {
        AtomicInteger networkCalls = new AtomicInteger(0);
        OkHttpClient client = new OkHttpClient.Builder()
                .addInterceptor(chain -> {
                    networkCalls.incrementAndGet();
                    return new Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(ResponseBody.create(
                                    "{\"translations\":[{\"detected_source_language\":\"en\",\"text\":\"Hallo\"}]}",
                                    JSON
                            ))
                            .build();
                })
                .build();

        try {
            DeepLFreeProvider provider = new DeepLFreeProvider(client, DeepLFreeProvider.DEFAULT_ENDPOINT);

            // 1. Pre-cancelled coroutine job -> throws CancellationException and makes zero HTTP calls.
            CompletableJob cancelledJob = JobKt.Job(null);
            cancelledJob.cancel(new CancellationException("pre-cancelled"));
            assertThrows(CancellationException.class, () -> TranslatorKt.translateSuspend(
                    provider, "Hello", "auto", "de", false,
                    new Continuation<TranslationResult>() {
                        @Override
                        public CoroutineContext getContext() {
                            return cancelledJob;
                        }

                        @Override
                        public void resumeWith(Object result) {
                        }
                    }
            ));
            assertEquals("Pre-cancelled coroutine must make zero HTTP calls", 0, networkCalls.get());

            // 2. Active coroutine -> translates asynchronously and delivers result cleanly.
            CompletableJob activeJob = JobKt.Job(null);
            AtomicReference<Object> activeOutcome = new AtomicReference<>();
            CountDownLatch activeDone = new CountDownLatch(1);
            TranslatorKt.translateSuspend(
                    provider, "Hello", "auto", "de", false,
                    new Continuation<TranslationResult>() {
                        @Override
                        public CoroutineContext getContext() {
                            return activeJob;
                        }

                        @Override
                        public void resumeWith(Object result) {
                            activeOutcome.set(result);
                            activeDone.countDown();
                        }
                    }
            );
            assertTrue("Async translateSuspend should complete", activeDone.await(5, TimeUnit.SECONDS));
            assertEquals(1, networkCalls.get());
            assertTrue(activeOutcome.get() instanceof TranslationResult);
            assertEquals("Hallo", ((TranslationResult) activeOutcome.get()).translatedText());
        } finally {
            client.dispatcher().executorService().shutdownNow();
        }
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    public void httpCallTimeoutCompletesSuspendedCoroutineAndSyncCallWithNetworkError() throws Exception {
        for (int i = 0; i < 3; i++) {
            AtomicReference<Call> timedOutCall = new AtomicReference<>();
            OkHttpClient timeoutClient = new OkHttpClient.Builder()
                    .callTimeout(80, TimeUnit.MILLISECONDS)
                    .addInterceptor(chain -> {
                        Call call = chain.call();
                        timedOutCall.set(call);
                        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                        while (!call.isCanceled() && System.nanoTime() < deadline) {
                            try {
                                Thread.sleep(10);
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                                break;
                            }
                        }
                        throw new InterruptedIOException("timeout");
                    })
                    .build();

            CoroutineScope scope = CoroutineScopeKt.CoroutineScope(Dispatchers.getIO());
            try {
                TranslationEngine provider = createAllJavaProviders(timeoutClient).get(i);

                // 1. Real Kotlin suspend bridge must complete with NETWORK_ERROR, never hang forever.
                CountDownLatch jobCompleted = new CountDownLatch(1);
                AtomicReference<Throwable> completionCause = new AtomicReference<>();
                Job job = BuildersKt.launch(
                        scope,
                        EmptyCoroutineContext.INSTANCE,
                        CoroutineStart.DEFAULT,
                        (cs, cont) -> TranslatorKt.translateSuspend(
                                provider, "Hello", "auto", "fr", false, (Continuation) cont
                        )
                );
                job.invokeOnCompletion(cause -> {
                    completionCause.set(cause);
                    jobCompleted.countDown();
                    return Unit.INSTANCE;
                });

                assertTrue("Suspended coroutine must not hang when OkHttp callTimeout fires",
                        jobCompleted.await(5, TimeUnit.SECONDS));
                assertNotNull(timedOutCall.get());
                assertTrue("OkHttp callTimeout should have marked the Call canceled",
                        timedOutCall.get().isCanceled());
                assertTrue("Timeout must complete with TranslationException, got: " + completionCause.get(),
                        completionCause.get() instanceof TranslationException);
                TranslationException asyncErr = (TranslationException) completionCause.get();
                assertEquals(TranslationException.ErrorCode.NETWORK_ERROR, asyncErr.getErrorCode());
                assertFalse(asyncErr.isCancelled());

                // 2. Synchronous translate() must also classify OkHttp callTimeout as NETWORK_ERROR, not CANCELLED.
                TranslationException syncErr = assertThrows(
                        TranslationException.class,
                        () -> provider.translate(TranslationRequest.of("Hello", "auto", "fr"))
                );
                assertEquals(TranslationException.ErrorCode.NETWORK_ERROR, syncErr.getErrorCode());
                assertFalse(syncErr.isCancelled());
            } finally {
                CoroutineScopeKt.cancel(scope, null);
                timeoutClient.dispatcher().executorService().shutdownNow();
            }
        }
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    public void httpTimeoutDuringResponseBodyReadCompletesSuspendedCoroutineWithNetworkError() throws Exception {
        AtomicReference<Call> timedOutCall = new AtomicReference<>();
        OkHttpClient bodyTimeoutClient = new OkHttpClient.Builder()
                .callTimeout(80, TimeUnit.MILLISECONDS)
                .addInterceptor(chain -> {
                    Call call = chain.call();
                    timedOutCall.set(call);
                    ResponseBody slowBody = new ResponseBody() {
                        @Override
                        public MediaType contentType() {
                            return JSON;
                        }

                        @Override
                        public long contentLength() {
                            return -1L;
                        }

                        @Override
                        public BufferedSource source() {
                            return Okio.buffer(new Source() {
                                @Override
                                public long read(Buffer sink, long byteCount) throws IOException {
                                    // Simulate OkHttp callTimeout cancelling the Call mid-body read
                                    // while the user's cancellation token remains active.
                                    call.cancel();
                                    throw new InterruptedIOException("timeout");
                                }

                                @Override
                                public Timeout timeout() {
                                    return Timeout.NONE;
                                }

                                @Override
                                public void close() {
                                }
                            });
                        }
                    };
                    return new Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(slowBody)
                            .build();
                })
                .build();

        CoroutineScope scope = CoroutineScopeKt.CoroutineScope(Dispatchers.getIO());
        try {
            DeepLFreeProvider provider = new DeepLFreeProvider(bodyTimeoutClient, DeepLFreeProvider.DEFAULT_ENDPOINT);
            CountDownLatch jobCompleted = new CountDownLatch(1);
            AtomicReference<Throwable> completionCause = new AtomicReference<>();
            Job job = BuildersKt.launch(
                    scope,
                    EmptyCoroutineContext.INSTANCE,
                    CoroutineStart.DEFAULT,
                    (cs, cont) -> TranslatorKt.translateSuspend(
                            provider, "Hello", "auto", "fr", false, (Continuation) cont
                    )
            );
            job.invokeOnCompletion(cause -> {
                completionCause.set(cause);
                jobCompleted.countDown();
                return Unit.INSTANCE;
            });

            assertTrue("Suspended coroutine must not hang on response body timeout",
                    jobCompleted.await(5, TimeUnit.SECONDS));
            assertNotNull(timedOutCall.get());
            assertTrue(timedOutCall.get().isCanceled());
            assertTrue("Body timeout must complete with TranslationException, got: " + completionCause.get(),
                    completionCause.get() instanceof TranslationException);
            TranslationException err = (TranslationException) completionCause.get();
            assertEquals(TranslationException.ErrorCode.NETWORK_ERROR, err.getErrorCode());
            assertFalse(err.isCancelled());
        } finally {
            CoroutineScopeKt.cancel(scope, null);
            bodyTimeoutClient.dispatcher().executorService().shutdownNow();
        }
    }
}
