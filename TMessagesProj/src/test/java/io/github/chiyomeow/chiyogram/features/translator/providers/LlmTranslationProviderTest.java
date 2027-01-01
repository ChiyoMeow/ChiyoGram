package io.github.chiyomeow.chiyogram.features.translator.providers;

import org.junit.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.telegram.tgnet.TLRPC;

import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.features.llm.LlmApiKeyRotator;
import io.github.chiyomeow.chiyogram.features.llm.LlmConfig;
import io.github.chiyomeow.chiyogram.features.llm.LlmMessage;
import io.github.chiyomeow.chiyogram.features.llm.LlmPresetRegistry;
import io.github.chiyomeow.chiyogram.features.llm.LlmProviderConfig;
import io.github.chiyomeow.chiyogram.features.llm.net.LlmResponse;
import io.github.chiyomeow.chiyogram.features.translator.ChiyoTranslator;
import io.github.chiyomeow.chiyogram.features.translator.TranslationCallback;
import io.github.chiyomeow.chiyogram.features.translator.TranslationCancellationToken;
import io.github.chiyomeow.chiyogram.features.translator.TranslationDispatcher;
import io.github.chiyomeow.chiyogram.features.translator.TranslationEngine;
import io.github.chiyomeow.chiyogram.features.translator.TranslationException;
import io.github.chiyomeow.chiyogram.features.translator.TranslationProviderId;
import io.github.chiyomeow.chiyogram.features.translator.TranslationRequest;
import io.github.chiyomeow.chiyogram.features.translator.TranslationResult;
import io.github.chiyomeow.chiyogram.features.translator.TranslationTaskCallback;
import io.github.chiyomeow.chiyogram.features.translator.TranslationTaskContext;
import io.github.chiyomeow.chiyogram.features.translator.TranslationTaskHandle;
import io.github.chiyomeow.chiyogram.features.translator.TranslatorConfig;
import io.github.chiyomeow.chiyogram.features.translator.formatting.EntityTranslationCodec;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Pure-JVM unit tests for {@link LlmTranslationProvider} covering explicit multi-account context
 * isolation (zero ThreadLocal leaks), pinned sessions across multi-segment batches, key rotation
 * and credential revocation on retries, cancellation during backoff, and strict cross-provider
 * fallback gating + honest provider attribution.
 */
public class LlmTranslationProviderTest {

    private static LlmProviderConfig session(int preset, String model, List<String> keys, boolean useContext) {
        return new LlmProviderConfig(
                preset,
                "https://api.example.test/v1",
                keys.isEmpty() ? "" : keys.get(0),
                keys,
                0,
                model,
                0.7f,
                "",
                "",
                useContext,
                5,
                1L,
                null
        );
    }

    private static TranslationEngine countingGoogleEngine(AtomicInteger hits, String reply) {
        return new TranslationEngine() {
            @Override
            public int getProviderId() {
                return TranslationProviderId.GOOGLE;
            }

            @Override
            public boolean supportsTargetLanguage(String canonicalTargetLang) {
                return true;
            }

            @Override
            public TranslationResult translate(TranslationRequest request) {
                hits.incrementAndGet();
                return new TranslationResult(reply, "en", TranslationProviderId.GOOGLE);
            }

            @Override
            public void translateAsync(TranslationRequest request, TranslationCallback callback) {
                callback.onSuccess(translate(request));
            }
        };
    }

    @Test
    public void concurrentSameTextAcrossTwoAccountsAndModelsNeverCrossTalksContext() throws Exception {
        LlmProviderConfig sessionA = session(LlmPresetRegistry.OPENAI, "gpt-5-mini", List.of("sk-a"), true);
        LlmProviderConfig sessionB = session(LlmPresetRegistry.DEEPSEEK, "deepseek-chat", List.of("sk-b"), true);
        AtomicInteger fallbackHits = new AtomicInteger(0);

        LlmTranslationProvider provider = new LlmTranslationProvider(
                (sess, apiKey, messages, validator, cancelReg) -> {
                    String ctxMsg = messages.size() == 3 ? messages.get(1).content() : "";
                    return new LlmResponse<>(sess.getModel() + "|" + apiKey + "|" + ctxMsg, null, 5L, 200);
                },
                () -> sessionA,
                (sess, attempt) -> true,
                () -> false,
                countingGoogleEngine(fallbackHits, "google"),
                (ms, tok) -> tok.throwIfCancelled(),
                bound -> 0L
        );

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            List<Future<TranslationResult>> futuresA = new ArrayList<>();
            List<Future<TranslationResult>> futuresB = new ArrayList<>();
            for (int i = 0; i < 12; i++) {
                TranslationRequest reqA = new TranslationRequest(
                        "He agreed.",
                        "auto",
                        "zh-CN",
                        false,
                        new TranslationCancellationToken(),
                        TranslationTaskContext.builder()
                                .account(0, 1001L)
                                .chatContext("Alice proposed Plan A")
                                .pinnedLlmSession(sessionA)
                                .build()
                );
                TranslationRequest reqB = new TranslationRequest(
                        "He agreed.",
                        "auto",
                        "zh-CN",
                        false,
                        new TranslationCancellationToken(),
                        TranslationTaskContext.builder()
                                .account(1, 2002L)
                                .chatContext("Bob proposed Plan B")
                                .pinnedLlmSession(sessionB)
                                .build()
                );
                futuresA.add(pool.submit(() -> provider.translate(reqA)));
                futuresB.add(pool.submit(() -> provider.translate(reqB)));
            }

            for (Future<TranslationResult> f : futuresA) {
                TranslationResult r = f.get(5, TimeUnit.SECONDS);
                assertEquals(TranslationProviderId.LLM, r.providerId());
                assertTrue(r.translatedText().contains("gpt-5-mini|sk-a|"));
                assertTrue(r.translatedText().contains("Alice proposed Plan A"));
                assertFalse(r.translatedText().contains("Bob proposed Plan B"));
            }
            for (Future<TranslationResult> f : futuresB) {
                TranslationResult r = f.get(5, TimeUnit.SECONDS);
                assertEquals(TranslationProviderId.LLM, r.providerId());
                assertTrue(r.translatedText().contains("deepseek-chat|sk-b|"));
                assertTrue(r.translatedText().contains("Bob proposed Plan B"));
                assertFalse(r.translatedText().contains("Alice proposed Plan A"));
            }
            assertEquals(0, fallbackHits.get());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    public void retriesRotateKeysAndRespectCrossProviderFallbackGateAndAttribution() throws Exception {
        LlmProviderConfig multiKeySession = session(
                LlmPresetRegistry.OPENAI, "gpt-5-mini", Arrays.asList("sk-1", "sk-2", "sk-3"), false);
        List<String> keysUsed = new CopyOnWriteArrayList<>();
        List<Long> sleeps = new CopyOnWriteArrayList<>();
        AtomicBoolean allowFallback = new AtomicBoolean(false);
        AtomicInteger fallbackHits = new AtomicInteger(0);

        // Case 1: 429 then 503 then 200 -> rotates through sk-1, sk-2, sk-3 and succeeds as LLM
        AtomicInteger callSeq = new AtomicInteger(0);
        LlmTranslationProvider retryingProvider = new LlmTranslationProvider(
                (sess, apiKey, messages, validator, cancelReg) -> {
                    keysUsed.add(apiKey);
                    int n = callSeq.incrementAndGet();
                    if (n == 1) {
                        return new LlmResponse<>(null, "HTTP 429 (rate_limit_exceeded)", 5L, 429);
                    }
                    if (n == 2) {
                        return new LlmResponse<>(null, "HTTP 503 (service_unavailable)", 5L, 503);
                    }
                    return new LlmResponse<>("你好", null, 5L, 200);
                },
                () -> multiKeySession,
                (sess, attempt) -> true,
                allowFallback::get,
                countingGoogleEngine(fallbackHits, "google-fallback"),
                (ms, tok) -> {
                    tok.throwIfCancelled();
                    sleeps.add(ms);
                },
                bound -> 100L
        );

        TranslationResult ok = retryingProvider.translate(new TranslationRequest(
                "Hello", "auto", "zh-CN", false, new TranslationCancellationToken(),
                TranslationTaskContext.builder().pinnedLlmSession(multiKeySession).build()));
        assertEquals("你好", ok.translatedText());
        assertEquals(TranslationProviderId.LLM, ok.providerId());
        assertEquals(Arrays.asList("sk-1", "sk-2", "sk-3"), keysUsed);
        assertEquals(Arrays.asList(1100L, 2000L), sleeps);
        assertEquals(0, fallbackHits.get());

        // Case 2: All 3 attempts fail with fallback DISABLED -> 0 requests to Google!
        LlmTranslationProvider alwaysFailProvider = new LlmTranslationProvider(
                (sess, apiKey, messages, validator, cancelReg) ->
                        new LlmResponse<>(null, "HTTP 503", 5L, 503),
                () -> multiKeySession,
                (sess, attempt) -> true,
                allowFallback::get,
                countingGoogleEngine(fallbackHits, "google-fallback"),
                (ms, tok) -> tok.throwIfCancelled(),
                bound -> 0L
        );

        try {
            alwaysFailProvider.translate(TranslationRequest.of("Hello", "auto", "zh-CN"));
            fail("Expected failure when cross-provider fallback is disabled");
        } catch (TranslationException e) {
            assertEquals(TranslationException.ErrorCode.SERVICE_UNAVAILABLE, e.getErrorCode());
        }
        assertEquals("Fallback engine must receive 0 requests when toggle is OFF", 0, fallbackHits.get());

        // Case 3: With fallback ENABLED -> falls back once and returns providerId=GOOGLE (never mislabeled LLM!)
        allowFallback.set(true);
        TranslationResult fb = alwaysFailProvider.translate(TranslationRequest.of("Hello", "auto", "zh-CN"));
        assertEquals("google-fallback", fb.translatedText());
        assertEquals(TranslationProviderId.GOOGLE, fb.providerId());
        assertEquals(1, fallbackHits.get());
    }

    @Test
    public void staleCredentialsTerminalClientErrorsAndCancellationNeverFallback() throws Exception {
        LlmProviderConfig sess = session(LlmPresetRegistry.OPENAI, "gpt-5-mini", Arrays.asList("sk-1", "sk-2"), false);
        AtomicInteger fallbackHits = new AtomicInteger(0);
        AtomicBoolean stillValid = new AtomicBoolean(true);
        AtomicInteger backendCalls = new AtomicInteger(0);

        // 1) Key revoked after attempt 1 -> attempt 2 sees invalid snapshot -> CANCELLED, 0 fallback calls!
        LlmTranslationProvider revokingProvider = new LlmTranslationProvider(
                (s, apiKey, messages, validator, cancelReg) -> {
                    backendCalls.incrementAndGet();
                    stillValid.set(false);
                    return new LlmResponse<>(null, "HTTP 503", 5L, 503);
                },
                () -> sess,
                (s, attempt) -> stillValid.get(),
                () -> true, // even with fallback ON!
                countingGoogleEngine(fallbackHits, "google"),
                (ms, tok) -> tok.throwIfCancelled(),
                bound -> 0L
        );

        try {
            revokingProvider.translate(TranslationRequest.of("secret", "auto", "zh-CN"));
            fail("Expected cancellation on revoked credentials");
        } catch (TranslationException e) {
            assertTrue(e.isCancelled());
        }
        assertEquals(1, backendCalls.get());
        assertEquals(0, fallbackHits.get());

        // 2) HTTP 401/400 terminal client errors never retry and never trigger fallback!
        AtomicInteger clientErrCalls = new AtomicInteger(0);
        LlmTranslationProvider clientErrProvider = new LlmTranslationProvider(
                (s, apiKey, messages, validator, cancelReg) -> {
                    clientErrCalls.incrementAndGet();
                    return new LlmResponse<>(null, "HTTP 401 (invalid_api_key)", 5L, 401);
                },
                () -> sess,
                (s, attempt) -> true,
                () -> true,
                countingGoogleEngine(fallbackHits, "google"),
                (ms, tok) -> tok.throwIfCancelled(),
                bound -> 0L
        );
        try {
            clientErrProvider.translate(TranslationRequest.of("hello", "auto", "zh-CN"));
            fail("Expected invalid API key");
        } catch (TranslationException e) {
            assertEquals(TranslationException.ErrorCode.INVALID_API_KEY, e.getErrorCode());
            assertTrue(e.isTerminal());
        }
        assertEquals(1, clientErrCalls.get());
        assertEquals(0, fallbackHits.get());

        // 3) Invalid custom base URL fails immediately with 0 backend calls and 0 fallback calls!
        LlmProviderConfig invalidUrlSession = new LlmProviderConfig(
                LlmPresetRegistry.CUSTOM, "", "", Collections.emptyList(), 0,
                "gpt-5-mini", 0.7f, "", "", false, 5, 1L, "Invalid custom base URL");
        try {
            clientErrProvider.translate(new TranslationRequest("hello", "auto", "zh-CN", false, null,
                    TranslationTaskContext.builder().pinnedLlmSession(invalidUrlSession).build()));
            fail("Expected terminal client error for invalid URL");
        } catch (TranslationException e) {
            assertEquals(TranslationException.ErrorCode.CLIENT_ERROR, e.getErrorCode());
            assertTrue(e.isTerminal());
        }
        assertEquals(1, clientErrCalls.get());
        assertEquals(0, fallbackHits.get());

        // 4) Cancelling during backoff sleep wakes immediately and sends 0 further requests / 0 fallback!
        CountDownLatch enteredSleep = new CountDownLatch(1);
        TranslationCancellationToken cancelToken = new TranslationCancellationToken();
        AtomicInteger backoffCancelCalls = new AtomicInteger(0);
        LlmTranslationProvider realSleepProvider = new LlmTranslationProvider(
                (s, apiKey, messages, validator, cancelReg) -> {
                    backoffCancelCalls.incrementAndGet();
                    return new LlmResponse<>(null, "HTTP 429", 5L, 429);
                },
                () -> sess,
                (s, attempt) -> true,
                () -> true,
                countingGoogleEngine(fallbackHits, "google"),
                (ms, tok) -> {
                    enteredSleep.countDown();
                    CountDownLatch waitLatch = new CountDownLatch(1);
                    tok.registerOnCancel(waitLatch::countDown);
                    try {
                        waitLatch.await(10, TimeUnit.SECONDS);
                    } catch (InterruptedException ignored) {
                    }
                    tok.throwIfCancelled();
                },
                bound -> 0L
        );

        ExecutorService exec = Executors.newSingleThreadExecutor();
        try {
            Future<?> fut = exec.submit(() -> {
                try {
                    realSleepProvider.translate(new TranslationRequest("hello", "auto", "zh-CN", false, cancelToken));
                    fail("Expected cancellation");
                } catch (TranslationException e) {
                    assertTrue(e.isCancelled());
                }
            });
            assertTrue(enteredSleep.await(5, TimeUnit.SECONDS));
            cancelToken.cancel();
            fut.get(5, TimeUnit.SECONDS);
            assertEquals(1, backoffCancelCalls.get());
            assertEquals(0, fallbackHits.get());
        } finally {
            exec.shutdownNow();
        }
    }

    @Test
    public void asyncLlmConfigInvalidationSettlesHandleCleanlyAcrossTextEntitiesRetryAndCancelRace() throws Exception {
        Map<String, ConfigStores.InMemoryConfigStore> stores = new HashMap<>();
        ConfigRegistry.clearForTesting();
        ConfigStores.setFactoryForTesting(name ->
                stores.computeIfAbsent(name, ConfigStores.InMemoryConfigStore::new));
        try {
            TranslatorConfig.registerAll();
            LlmConfig.registerAll();
            LlmConfig.setActivePreset(LlmPresetRegistry.OPENAI);
            LlmConfig.LLM_PROVIDER_OPENAI_KEY.set("sk-openai-1");
            LlmConfig.LLM_PROVIDER_DEEPSEEK_KEY.set("sk-deepseek-1");
            TranslatorConfig.setDefaultProvider(TranslationProviderId.LLM);

            LlmApiKeyRotator rotator = new LlmApiKeyRotator();
            Queue<Runnable> workerQueue = new ArrayDeque<>();
            Queue<Runnable> uiQueue = new ArrayDeque<>();
            TranslationDispatcher dispatcher = new TranslationDispatcher(
                    workerQueue::add,
                    uiQueue::add,
                    (ms, r) -> () -> {},
                    slot -> 1001L
            );

            AtomicInteger backendCalls = new AtomicInteger(0);
            AtomicInteger fallbackHits = new AtomicInteger(0);
            LlmTranslationProvider realConfigLlm = new LlmTranslationProvider(
                    (s, apiKey, messages, validator, cancelReg) -> {
                        backendCalls.incrementAndGet();
                        return new LlmResponse<>("should-not-run", null, 1L, 200);
                    },
                    () -> LlmConfig.captureRequestConfig(rotator),
                    LlmConfig::isSnapshotStillValid,
                    () -> true,
                    countingGoogleEngine(fallbackHits, "google"),
                    (ms, tok) -> tok.throwIfCancelled(),
                    bound -> 0L,
                    Runnable::run
            );
            ChiyoTranslator translator = new ChiyoTranslator(
                    id -> realConfigLlm,
                    EntityTranslationCodec.getDefault(),
                    dispatcher,
                    () -> LlmConfig.captureRequestConfig(rotator)
            );

            // 1) translateText: OpenAI valid at submit -> switch to DeepSeek while queued -> CANCELLED, activeTasks=0
            AtomicInteger textS = new AtomicInteger();
            AtomicInteger textF = new AtomicInteger();
            AtomicInteger textC = new AtomicInteger();
            TranslationTaskHandle textHandle = translator.translateText(
                    Locale.ENGLISH, "Hello text", TranslationProviderId.LLM,
                    TranslationTaskContext.builder().account(0, 1001L).build(),
                    new ChiyoTranslator.TextCallback() {
                        @Override
                        public void onSuccess(String translation) {
                            textS.incrementAndGet();
                        }

                        @Override
                        public void onFailed(boolean unsupported, String message) {
                            textF.incrementAndGet();
                        }

                        @Override
                        public void onCancelled() {
                            textC.incrementAndGet();
                        }
                    }
            );

            // 2) translateEntities: same submission while OpenAI is active
            AtomicInteger entS = new AtomicInteger();
            AtomicInteger entF = new AtomicInteger();
            AtomicInteger entC = new AtomicInteger();
            TranslationTaskHandle entHandle = translator.translateEntities(
                    Locale.ENGLISH, "Hello entities", new ArrayList<>(), TranslationProviderId.LLM,
                    TranslationTaskContext.builder().account(0, 1001L).build(),
                    new ChiyoTranslator.EntitiesCallback() {
                        @Override
                        public void onSuccess(TLRPC.TL_textWithEntities finalText) {
                            entS.incrementAndGet();
                        }

                        @Override
                        public void onFailed(boolean unsupported, String message) {
                            entF.incrementAndGet();
                        }

                        @Override
                        public void onCancelled() {
                            entC.incrementAndGet();
                        }
                    }
            );

            assertEquals(2, dispatcher.getActiveTaskCount());
            // Switch preset BEFORE queued workers execute -> both snapshots become invalid!
            LlmConfig.setActivePreset(LlmPresetRegistry.DEEPSEEK);

            while (!workerQueue.isEmpty()) {
                workerQueue.poll().run();
            }
            while (!uiQueue.isEmpty()) {
                uiQueue.poll().run();
            }

            assertEquals(0, backendCalls.get());
            assertEquals(0, fallbackHits.get());
            assertEquals(TranslationTaskHandle.State.CANCELLED, textHandle.getState());
            assertEquals(TranslationTaskHandle.State.CANCELLED, entHandle.getState());
            assertEquals(0, dispatcher.getActiveTaskCount());
            assertEquals(0, textS.get());
            assertEquals(0, textF.get());
            assertEquals(1, textC.get());
            assertEquals(0, entS.get());
            assertEquals(0, entF.get());
            assertEquals(1, entC.get());

            // 3) Invalidated BEFORE retry (attempt 1 fails with 503, key cleared before attempt 2)
            LlmConfig.setActivePreset(LlmPresetRegistry.OPENAI);
            LlmConfig.LLM_PROVIDER_OPENAI_KEY.set("sk-retry-1");
            AtomicInteger retryBackendCalls = new AtomicInteger();
            LlmTranslationProvider retryInvalidateLlm = new LlmTranslationProvider(
                    (s, apiKey, messages, validator, cancelReg) -> {
                        retryBackendCalls.incrementAndGet();
                        // Revoke OpenAI key before retry attempt 2 runs!
                        LlmConfig.LLM_PROVIDER_OPENAI_KEY.set("");
                        return new LlmResponse<>(null, "HTTP 503", 1L, 503);
                    },
                    () -> LlmConfig.captureRequestConfig(rotator),
                    LlmConfig::isSnapshotStillValid,
                    () -> true,
                    countingGoogleEngine(fallbackHits, "google"),
                    (ms, tok) -> tok.throwIfCancelled(),
                    bound -> 0L,
                    Runnable::run
            );
            AtomicInteger rS = new AtomicInteger();
            AtomicInteger rF = new AtomicInteger();
            AtomicInteger rC = new AtomicInteger();
            AtomicInteger rFin = new AtomicInteger();
            LlmProviderConfig pinnedBeforeRetry = LlmConfig.captureRequestConfig(rotator);
            TranslationRequest retryReq = new TranslationRequest(
                    "Retry text", "auto", "en", false, null,
                    TranslationTaskContext.builder().account(0, 1001L).pinnedLlmSession(pinnedBeforeRetry).build()
            );
            TranslationTaskHandle retryHandle = dispatcher.submitEngine(
                    retryInvalidateLlm, retryReq, new TranslationTaskCallback<TranslationResult>() {
                        @Override
                        public void onSuccess(TranslationResult result) {
                            rS.incrementAndGet();
                        }

                        @Override
                        public void onError(TranslationException error) {
                            rF.incrementAndGet();
                        }

                        @Override
                        public void onCancelled() {
                            rC.incrementAndGet();
                        }

                        @Override
                        public void onFinished() {
                            rFin.incrementAndGet();
                        }
                    }
            );
            while (!workerQueue.isEmpty()) {
                workerQueue.poll().run();
            }
            while (!uiQueue.isEmpty()) {
                uiQueue.poll().run();
            }
            assertEquals(1, retryBackendCalls.get());
            assertEquals(0, fallbackHits.get());
            assertEquals(TranslationTaskHandle.State.CANCELLED, retryHandle.getState());
            assertEquals(0, dispatcher.getActiveTaskCount());
            assertEquals(0, rS.get());
            assertEquals(0, rF.get());
            assertEquals(1, rC.get());
            assertEquals(1, rFin.get());

            // 4) Race between user cancel AND provider credential invalidation on real threads -> strictly 1 onCancelled + 1 onFinished!
            ExecutorService realPool = Executors.newFixedThreadPool(2);
            try {
                TranslationDispatcher threadedDispatcher = new TranslationDispatcher(
                        realPool, Runnable::run, (ms, r) -> () -> {}, slot -> 1001L);
                CountDownLatch entered = new CountDownLatch(1);
                CountDownLatch proceed = new CountDownLatch(1);
                CountDownLatch finishedLatch = new CountDownLatch(1);
                AtomicInteger raceCancelled = new AtomicInteger();
                AtomicInteger raceFinished = new AtomicInteger();

                LlmConfig.setActivePreset(LlmPresetRegistry.OPENAI);
                LlmConfig.LLM_PROVIDER_OPENAI_KEY.set("sk-race-1");
                LlmProviderConfig raceSnap = LlmConfig.captureRequestConfig(rotator);
                LlmTranslationProvider raceLlm = new LlmTranslationProvider(
                        (s, apiKey, messages, validator, cancelReg) ->
                                new LlmResponse<>("never", null, 1L, 200),
                        () -> raceSnap,
                        (s, attempt) -> {
                            entered.countDown();
                            try {
                                proceed.await(5, TimeUnit.SECONDS);
                            } catch (InterruptedException ignored) {
                            }
                            return LlmConfig.isSnapshotStillValid(s, attempt);
                        },
                        () -> false,
                        countingGoogleEngine(fallbackHits, "google"),
                        (ms, tok) -> tok.throwIfCancelled(),
                        bound -> 0L,
                        realPool
                );
                TranslationTaskHandle raceHandle = threadedDispatcher.submitEngine(
                        raceLlm,
                        new TranslationRequest("race", "auto", "en", false, null,
                                TranslationTaskContext.builder().account(0, 1001L).pinnedLlmSession(raceSnap).build()),
                        new TranslationTaskCallback<TranslationResult>() {
                            @Override
                            public void onSuccess(TranslationResult result) {
                                fail("Must not succeed");
                            }

                            @Override
                            public void onError(TranslationException error) {
                                fail("Must not error: " + error);
                            }

                            @Override
                            public void onCancelled() {
                                raceCancelled.incrementAndGet();
                            }

                            @Override
                            public void onFinished() {
                                raceFinished.incrementAndGet();
                                finishedLatch.countDown();
                            }
                        }
                );
                assertTrue(entered.await(5, TimeUnit.SECONDS));
                // Trigger BOTH preset switch AND explicit caller cancel concurrently!
                LlmConfig.setActivePreset(LlmPresetRegistry.DEEPSEEK);
                raceHandle.cancel();
                proceed.countDown();

                assertTrue(finishedLatch.await(5, TimeUnit.SECONDS));
                assertEquals(TranslationTaskHandle.State.CANCELLED, raceHandle.getState());
                assertEquals(1, raceCancelled.get());
                assertEquals(1, raceFinished.get());
                assertEquals(0, threadedDispatcher.getActiveTaskCount());
            } finally {
                realPool.shutdownNow();
            }
        } finally {
            ConfigRegistry.clearForTesting();
            ConfigStores.resetForTesting();
        }
    }
}
