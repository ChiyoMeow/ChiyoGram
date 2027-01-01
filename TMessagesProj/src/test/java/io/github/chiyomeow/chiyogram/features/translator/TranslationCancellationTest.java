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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import io.github.chiyomeow.chiyogram.features.translator.providers.DeepLFreeProvider;
import io.github.chiyomeow.chiyogram.features.translator.providers.GoogleFallbackProvider;
import io.github.chiyomeow.chiyogram.features.translator.providers.MicrosoftCognitiveProvider;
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

    private static TranslationDispatcher createTestDispatcher(ExecutorService pool) {
        return new TranslationDispatcher(
                pool,
                Runnable::run,
                (delay, action) -> () -> {
                },
                slot -> TranslationTaskContext.UNBOUND_USER_ID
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

                token.cancel();

                assertTrue("OkHttp Call must be canceled immediately while in-flight",
                        inFlightCall.get().isCanceled());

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
    public void dispatcherHandleCancelImmediatelyCancelsInFlightHttpCallAcrossProviders() throws Exception {
        for (int i = 0; i < 3; i++) {
            CountDownLatch requestEntered = new CountDownLatch(1);
            CountDownLatch releaseHttp = new CountDownLatch(1);
            CountDownLatch cancelledDelivered = new CountDownLatch(1);
            AtomicReference<Call> inFlightCall = new AtomicReference<>();
            AtomicInteger successes = new AtomicInteger();
            AtomicInteger errors = new AtomicInteger();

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

            ExecutorService pool = Executors.newSingleThreadExecutor();
            try {
                TranslationDispatcher dispatcher = createTestDispatcher(pool);
                TranslationEngine provider = createAllJavaProviders(blockingClient).get(i);
                TranslationTaskHandle handle = dispatcher.submitEngine(
                        provider,
                        TranslationRequest.of("Hello", "auto", "fr"),
                        new TranslationTaskCallback<TranslationResult>() {
                            @Override
                            public void onSuccess(TranslationResult result) {
                                successes.incrementAndGet();
                            }

                            @Override
                            public void onError(TranslationException error) {
                                errors.incrementAndGet();
                            }

                            @Override
                            public void onCancelled() {
                                cancelledDelivered.countDown();
                            }
                        }
                );

                assertTrue("HTTP call must start inside dispatcher", requestEntered.await(5, TimeUnit.SECONDS));
                assertNotNull(inFlightCall.get());
                assertFalse(inFlightCall.get().isCanceled());

                handle.cancel();

                assertTrue("Dispatcher handle cancellation must deliver onCancelled promptly",
                        cancelledDelivered.await(5, TimeUnit.SECONDS));
                assertTrue("Handle must be cancelled", handle.isCancelled());
                assertTrue("In-flight OkHttp Call must be cancelled immediately when handle cancels",
                        inFlightCall.get().isCanceled());

                releaseHttp.countDown();
                assertEquals(0, successes.get());
                assertEquals(0, errors.get());
            } finally {
                releaseHttp.countDown();
                pool.shutdownNow();
                blockingClient.dispatcher().executorService().shutdownNow();
            }
        }
    }

    @Test
    public void dispatcherCompletesNormallyWhenActiveAndSkipsHttpWhenPreCancelled() throws Exception {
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

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            TranslationDispatcher dispatcher = createTestDispatcher(pool);
            DeepLFreeProvider provider = new DeepLFreeProvider(client, DeepLFreeProvider.DEFAULT_ENDPOINT);

            // 1. Pre-cancelled token -> delivers onCancelled immediately and makes zero HTTP calls.
            TranslationCancellationToken preCancelled = new TranslationCancellationToken();
            preCancelled.cancel();
            AtomicBoolean cancelledCalled = new AtomicBoolean(false);
            dispatcher.submitEngine(
                    provider,
                    new TranslationRequest("Hello", "auto", "de", false, preCancelled),
                    new TranslationTaskCallback<TranslationResult>() {
                        @Override
                        public void onSuccess(TranslationResult result) {
                        }

                        @Override
                        public void onError(TranslationException error) {
                        }

                        @Override
                        public void onCancelled() {
                            cancelledCalled.set(true);
                        }
                    }
            );
            assertTrue(cancelledCalled.get());
            assertEquals("Pre-cancelled request must make zero HTTP calls", 0, networkCalls.get());

            // 2. Active request -> translates asynchronously and delivers result cleanly.
            AtomicReference<TranslationResult> activeOutcome = new AtomicReference<>();
            CountDownLatch activeDone = new CountDownLatch(1);
            dispatcher.submitEngine(
                    provider,
                    TranslationRequest.of("Hello", "auto", "de"),
                    new TranslationTaskCallback<TranslationResult>() {
                        @Override
                        public void onSuccess(TranslationResult result) {
                            activeOutcome.set(result);
                            activeDone.countDown();
                        }

                        @Override
                        public void onError(TranslationException error) {
                            activeDone.countDown();
                        }
                    }
            );
            assertTrue("Async dispatcher request should complete", activeDone.await(5, TimeUnit.SECONDS));
            assertEquals(1, networkCalls.get());
            assertNotNull(activeOutcome.get());
            assertEquals("Hallo", activeOutcome.get().translatedText());
        } finally {
            pool.shutdownNow();
            client.dispatcher().executorService().shutdownNow();
        }
    }

    @Test
    public void httpCallTimeoutCompletesDispatchedAndSyncCallsWithNetworkError() throws Exception {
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

            ExecutorService pool = Executors.newSingleThreadExecutor();
            try {
                TranslationDispatcher dispatcher = createTestDispatcher(pool);
                TranslationEngine provider = createAllJavaProviders(timeoutClient).get(i);

                // 1. Dispatched async request must complete with NETWORK_ERROR, never hang or cancel.
                CountDownLatch done = new CountDownLatch(1);
                AtomicReference<TranslationException> errRef = new AtomicReference<>();
                AtomicBoolean cancelled = new AtomicBoolean(false);
                dispatcher.submitEngine(
                        provider,
                        TranslationRequest.of("Hello", "auto", "fr"),
                        new TranslationTaskCallback<TranslationResult>() {
                            @Override
                            public void onSuccess(TranslationResult result) {
                                done.countDown();
                            }

                            @Override
                            public void onError(TranslationException error) {
                                errRef.set(error);
                                done.countDown();
                            }

                            @Override
                            public void onCancelled() {
                                cancelled.set(true);
                                done.countDown();
                            }
                        }
                );

                assertTrue("Dispatched task must not hang when OkHttp callTimeout fires",
                        done.await(5, TimeUnit.SECONDS));
                assertFalse("Timeout must not be misclassified as user cancellation", cancelled.get());
                assertNotNull(timedOutCall.get());
                assertTrue("OkHttp callTimeout should have marked the Call canceled",
                        timedOutCall.get().isCanceled());
                assertNotNull(errRef.get());
                assertEquals(TranslationException.ErrorCode.NETWORK_ERROR, errRef.get().getErrorCode());
                assertFalse(errRef.get().isCancelled());

                // 2. Synchronous translate() must also classify OkHttp callTimeout as NETWORK_ERROR.
                TranslationException syncErr = assertThrows(
                        TranslationException.class,
                        () -> provider.translate(TranslationRequest.of("Hello", "auto", "fr"))
                );
                assertEquals(TranslationException.ErrorCode.NETWORK_ERROR, syncErr.getErrorCode());
                assertFalse(syncErr.isCancelled());
            } finally {
                pool.shutdownNow();
                timeoutClient.dispatcher().executorService().shutdownNow();
            }
        }
    }

    @Test
    public void httpTimeoutDuringResponseBodyReadCompletesDispatchedTaskWithNetworkError() throws Exception {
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

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            TranslationDispatcher dispatcher = createTestDispatcher(pool);
            DeepLFreeProvider provider = new DeepLFreeProvider(bodyTimeoutClient, DeepLFreeProvider.DEFAULT_ENDPOINT);
            CountDownLatch done = new CountDownLatch(1);
            AtomicReference<TranslationException> errRef = new AtomicReference<>();
            AtomicBoolean cancelled = new AtomicBoolean(false);
            dispatcher.submitEngine(
                    provider,
                    TranslationRequest.of("Hello", "auto", "fr"),
                    new TranslationTaskCallback<TranslationResult>() {
                        @Override
                        public void onSuccess(TranslationResult result) {
                            done.countDown();
                        }

                        @Override
                        public void onError(TranslationException error) {
                            errRef.set(error);
                            done.countDown();
                        }

                        @Override
                        public void onCancelled() {
                            cancelled.set(true);
                            done.countDown();
                        }
                    }
            );

            assertTrue("Dispatched task must not hang on response body timeout",
                    done.await(5, TimeUnit.SECONDS));
            assertFalse("Body timeout must not be misclassified as cancellation", cancelled.get());
            assertNotNull(timedOutCall.get());
            assertTrue(timedOutCall.get().isCanceled());
            assertNotNull(errRef.get());
            assertEquals(TranslationException.ErrorCode.NETWORK_ERROR, errRef.get().getErrorCode());
            assertFalse(errRef.get().isCancelled());
        } finally {
            pool.shutdownNow();
            bodyTimeoutClient.dispatcher().executorService().shutdownNow();
        }
    }
}
