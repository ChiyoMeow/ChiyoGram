package io.github.chiyomeow.chiyogram.features.translator;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.telegram.messenger.TranslateController;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_iv;
import org.telegram.tlgen.*;

import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.features.llm.LlmConfig;
import io.github.chiyomeow.chiyogram.features.llm.LlmPresetRegistry;
import io.github.chiyomeow.chiyogram.features.llm.LlmProviderConfig;
import io.github.chiyomeow.chiyogram.features.translator.formatting.EntityTranslationCodec;
import io.github.chiyomeow.chiyogram.features.translator.ui.ArticleTranslationController;
import io.github.chiyomeow.chiyogram.features.translator.ui.TranslateItemIds;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Pure-JVM unit tests for Step 10: {@link ChiyoTranslator} facade (plain, entities, context, poll,
 * article), {@link PollTranslationUpdater}, {@link ArticleTranslationController}, and
 * {@link TranslateItemIds}.
 */
public class ChiyoTranslatorFacadeTest {

    private Map<String, ConfigStores.InMemoryConfigStore> stores;

    @Before
    public void setUp() {
        stores = new HashMap<>();
        ConfigRegistry.clearForTesting();
        ConfigStores.setFactoryForTesting(name ->
                stores.computeIfAbsent(name, ConfigStores.InMemoryConfigStore::new));
        TranslatorConfig.registerAll();
    }

    @After
    public void tearDown() {
        ConfigRegistry.clearForTesting();
        ConfigStores.resetForTesting();
    }

    private static EntityTranslationCodec fakeCodec() {
        return new EntityTranslationCodec(new EntityTranslationCodec.HtmlBackend() {
            @Override
            public String entitiesToHtml(String text, ArrayList<TLRPC.MessageEntity> entities) {
                return "<i>" + text + "</i>";
            }

            @Override
            public TLRPC.TL_textWithEntities htmlToEntities(String translatedHtml, TLRPC.TL_textWithEntities originalText) {
                TLRPC.TL_textWithEntities out = new TLRPC.TL_textWithEntities();
                out.text = translatedHtml.replace("<i>", "").replace("</i>", "");
                out.entities = new ArrayList<>(originalText.entities);
                return out;
            }
        });
    }

    @Test
    public void pollTranslationPreservesQuestionAnswerOrderOptionBytesSolutionAndStopsOnCancel() throws Exception {
        List<String> translatedInputs = new ArrayList<>();
        TranslationEngine fakeEngine = new TranslationEngine() {
            @Override
            public int getProviderId() {
                return TranslationProviderId.MICROSOFT;
            }

            @Override
            public boolean supportsTargetLanguage(String canonicalTargetLang) {
                return true;
            }

            @Override
            public TranslationResult translate(TranslationRequest request) throws TranslationException {
                request.getCancellationToken().throwIfCancelled();
                translatedInputs.add(request.getText());
                return new TranslationResult("TR:" + request.getText(), "en", getProviderId());
            }

            @Override
            public void translateAsync(TranslationRequest request, TranslationCallback callback) {
                try {
                    callback.onSuccess(translate(request));
                } catch (TranslationException e) {
                    callback.onError(e);
                }
            }
        };

        TranslationDispatcher dispatcher = new TranslationDispatcher(
                Runnable::run, Runnable::run, (ms, r) -> () -> {}, slot -> 100L);
        ChiyoTranslator translator = new ChiyoTranslator(id -> fakeEngine, fakeCodec(), dispatcher);
        TranslatorConfig.setDefaultProvider(TranslationProviderId.MICROSOFT);

        TranslateController.PollText poll = new TranslateController.PollText();
        poll.question = new TLRPC.TL_textWithEntities();
        poll.question.text = "Best dessert?";

        TLRPC.TL_pollAnswer a1 = new TLRPC.TL_pollAnswer();
        a1.text = new TLRPC.TL_textWithEntities();
        a1.text.text = "Fraisier";
        a1.option = new byte[]{0x01, 0x0A};

        TLRPC.TL_pollAnswer a2 = new TLRPC.TL_pollAnswer();
        a2.text = new TLRPC.TL_textWithEntities();
        a2.text.text = "Macaron";
        a2.option = new byte[]{0x02, 0x0B};

        poll.answers.add(a1);
        poll.answers.add(a2);

        poll.solution = new TLRPC.TL_textWithEntities();
        poll.solution.text = "Both are delicious!";

        TranslateController.PollText translated = translator.translatePollSync(
                Locale.SIMPLIFIED_CHINESE, poll, TranslationProviderId.AUTO,
                TranslationTaskContext.EMPTY, new TranslationCancellationToken()
        );

        assertEquals("TR:Best dessert?", translated.question.text);
        assertEquals(2, translated.answers.size());
        assertEquals("TR:Fraisier", translated.answers.get(0).text.text);
        assertArrayEquals(new byte[]{0x01, 0x0A}, translated.answers.get(0).option);
        assertEquals("TR:Macaron", translated.answers.get(1).text.text);
        assertArrayEquals(new byte[]{0x02, 0x0B}, translated.answers.get(1).option);
        assertEquals("TR:Both are delicious!", translated.solution.text);
        assertEquals(Arrays.asList("Best dessert?", "Fraisier", "Macaron", "Both are delicious!"), translatedInputs);

        // Mid-poll cancellation aborts immediately before remaining answers/solution are sent.
        TranslationCancellationToken midCancel = new TranslationCancellationToken();
        AtomicInteger callsBeforeCancel = new AtomicInteger(0);
        ChiyoTranslator cancelTranslator = new ChiyoTranslator(id -> new TranslationEngine() {
            @Override
            public int getProviderId() {
                return TranslationProviderId.MICROSOFT;
            }

            @Override
            public boolean supportsTargetLanguage(String canonicalTargetLang) {
                return true;
            }

            @Override
            public TranslationResult translate(TranslationRequest request) throws TranslationException {
                request.getCancellationToken().throwIfCancelled();
                if (callsBeforeCancel.incrementAndGet() == 2) {
                    midCancel.cancel();
                }
                return new TranslationResult("TR:" + request.getText(), "en", getProviderId());
            }

            @Override
            public void translateAsync(TranslationRequest request, TranslationCallback callback) {
                try {
                    callback.onSuccess(translate(request));
                } catch (TranslationException e) {
                    callback.onError(e);
                }
            }
        }, fakeCodec(), dispatcher);

        try {
            cancelTranslator.translatePollSync(Locale.SIMPLIFIED_CHINESE, poll, TranslationProviderId.AUTO,
                    TranslationTaskContext.EMPTY, midCancel);
            fail("Expected mid-poll cancellation");
        } catch (TranslationException e) {
            assertTrue(e.isCancelled());
        }
        assertEquals("Cancellation after answer 1 must stop before answer 2 and solution", 2, callsBeforeCancel.get());
    }

    @Test
    public void pollTranslationUpdaterMatchesByOptionBytesFirstThenTextFallback() {
        TLRPC.TL_messageMediaPoll sourceMedia = new TLRPC.TL_messageMediaPoll();
        sourceMedia.poll = new TLGen_Poll_poll();
        sourceMedia.poll.translatedQuestion = "问题译文";

        TLRPC.TL_pollAnswer s1 = new TLRPC.TL_pollAnswer();
        s1.option = new byte[]{1};
        s1.text = new TLRPC.TL_textWithEntities();
        s1.text.text = "Yes";
        s1.translatedText = "是-1";

        TLRPC.TL_pollAnswer s2 = new TLRPC.TL_pollAnswer();
        s2.option = new byte[]{2};
        s2.text = new TLRPC.TL_textWithEntities();
        s2.text.text = "Yes";
        s2.translatedText = "是-2";

        sourceMedia.poll.answers.add(s1);
        sourceMedia.poll.answers.add(s2);

        TLGen_Poll_poll target = new TLGen_Poll_poll();
        TLRPC.TL_pollAnswer t1 = new TLRPC.TL_pollAnswer();
        t1.option = new byte[]{2};
        t1.text = new TLRPC.TL_textWithEntities();
        t1.text.text = "Yes";
        TLRPC.TL_pollAnswer t2 = new TLRPC.TL_pollAnswer();
        t2.option = new byte[]{1};
        t2.text = new TLRPC.TL_textWithEntities();
        t2.text.text = "Yes";
        target.answers.add(t1);
        target.answers.add(t2);

        PollTranslationUpdater.applyPollTranslations(sourceMedia, target);

        assertEquals("问题译文", target.translatedQuestion);
        assertEquals("是-2", target.answers.get(0).translatedText);
        assertEquals("是-1", target.answers.get(1).translatedText);
    }

    @Test
    public void articleTranslationUsesSeparateProviderExtractsLeavesAndHandlesCancelAndErrors() throws Exception {
        // 1) Leaf extraction handles nested RichText + plain Strings and skips blank text
        TL_iv.textPlain p1 = new TL_iv.textPlain();
        p1.text = "Title";
        TL_iv.textPlain blank = new TL_iv.textPlain();
        blank.text = "   ";
        TL_iv.textBold bold = new TL_iv.textBold();
        bold.text = p1;
        TL_iv.textPlain p2 = new TL_iv.textPlain();
        p2.text = "Link";
        TL_iv.textUrl url = new TL_iv.textUrl();
        url.text = p2;
        TL_iv.textConcat concat = new TL_iv.textConcat();
        concat.texts.add(bold);
        concat.texts.add(blank);
        concat.texts.add(url);

        LinkedHashSet<String> extracted = ArticleTranslationController.collectArticlePlainTexts(
                Arrays.asList(concat, "Raw block", "   ", "Title")
        );
        assertEquals(Arrays.asList("Title", "Link", "Raw block"), new ArrayList<>(extracted));

        // 2) ChiyoTranslator.translateArticleSync honors separate article provider
        TranslatorConfig.setDefaultProvider(TranslationProviderId.LLM);
        TranslatorConfig.setSeparateArticleTranslatorEnabled(true);
        TranslatorConfig.setArticleTranslationProvider(TranslationProviderId.YANDEX);

        AtomicInteger usedProvider = new AtomicInteger(-1);
        TranslationDispatcher dispatcher = new TranslationDispatcher(
                Runnable::run, Runnable::run, (ms, r) -> () -> {}, slot -> 100L);
        ChiyoTranslator translator = new ChiyoTranslator(id -> {
            usedProvider.set(id);
            return new TranslationEngine() {
                @Override
                public int getProviderId() {
                    return id;
                }

                @Override
                public boolean supportsTargetLanguage(String canonicalTargetLang) {
                    return true;
                }

                @Override
                public TranslationResult translate(TranslationRequest request) {
                    return new TranslationResult("Y:" + request.getText(), "en", id);
                }

                @Override
                public void translateAsync(TranslationRequest request, TranslationCallback callback) {
                }
            };
        }, fakeCodec(), dispatcher);

        TranslationResult artRes = translator.translateArticleSync(
                Locale.ENGLISH, "Bonjour", TranslationTaskContext.EMPTY, new TranslationCancellationToken());
        assertEquals(TranslationProviderId.YANDEX, usedProvider.get());
        assertEquals("Y:Bonjour", artRes.translatedText());

        // 3) Article batch coordinator skips cached entries, tracks progress, and aborts after >3 errors
        Map<String, String> delivered = new LinkedHashMap<>();
        List<String> progress = new ArrayList<>();
        CountDownLatch completedLatch = new CountDownLatch(1);
        ArticleTranslationController.translateArticleSegments(
                Arrays.asList("A", "B", "C"),
                Collections.singleton("A"),
                (seg, tok) -> "T:" + seg,
                Runnable::run,
                Runnable::run,
                5,
                3,
                new ArticleTranslationController.ArticleProgressListener() {
                    @Override
                    public void onProgress(int completed, int total) {
                        progress.add(completed + "/" + total);
                    }

                    @Override
                    public void onSegmentTranslated(String original, String translated, boolean shouldRepaint) {
                        delivered.put(original, translated);
                    }

                    @Override
                    public void onCompleted() {
                        completedLatch.countDown();
                    }

                    @Override
                    public void onFailed(boolean unsupported, String errorMessage) {
                        fail("Unexpected failure: " + errorMessage);
                    }
                }
        );
        assertTrue(completedLatch.await(2, TimeUnit.SECONDS));
        assertEquals(2, delivered.size());
        assertEquals("T:B", delivered.get("B"));
        assertEquals("T:C", delivered.get("C"));
        assertTrue(progress.contains("0/3"));
        assertTrue(progress.contains("3/3"));

        // 4) > 3 errors triggers onFailed once and cancels remaining tasks
        AtomicInteger failCount = new AtomicInteger(0);
        AtomicReference<String> failMsg = new AtomicReference<>();
        ArticleTranslationController.translateArticleSegments(
                Arrays.asList("1", "2", "3", "4", "5", "6"),
                Collections.emptySet(),
                (seg, tok) -> {
                    throw TranslationException.serviceUnavailable("boom-" + seg, 503, false);
                },
                Runnable::run,
                Runnable::run,
                5,
                3,
                new ArticleTranslationController.ArticleProgressListener() {
                    @Override
                    public void onProgress(int completed, int total) {
                    }

                    @Override
                    public void onSegmentTranslated(String original, String translated, boolean shouldRepaint) {
                    }

                    @Override
                    public void onCompleted() {
                        fail("Must not complete after exceeding error limit");
                    }

                    @Override
                    public void onFailed(boolean unsupported, String errorMessage) {
                        failCount.incrementAndGet();
                        failMsg.set(errorMessage);
                    }
                }
        );
        assertEquals(1, failCount.get());
        assertNotNull(failMsg.get());

        // 5) Cancellation mid-batch stops subsequent segments and invokes onCancelled once
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch started = new CountDownLatch(1);
            CountDownLatch release = new CountDownLatch(1);
            CountDownLatch cancelledLatch = new CountDownLatch(1);
            AtomicInteger deliveredAfterCancel = new AtomicInteger(0);
            TranslationCancellationToken batchToken = ArticleTranslationController.translateArticleSegments(
                    Arrays.asList("S1", "S2", "S3"),
                    Collections.emptySet(),
                    (seg, tok) -> {
                        started.countDown();
                        try {
                            release.await(5, TimeUnit.SECONDS);
                        } catch (InterruptedException ignored) {
                        }
                        tok.throwIfCancelled();
                        return "OK:" + seg;
                    },
                    pool,
                    Runnable::run,
                    1,
                    3,
                    new ArticleTranslationController.ArticleProgressListener() {
                        @Override
                        public void onProgress(int completed, int total) {
                        }

                        @Override
                        public void onSegmentTranslated(String original, String translated, boolean shouldRepaint) {
                            deliveredAfterCancel.incrementAndGet();
                        }

                        @Override
                        public void onCompleted() {
                            deliveredAfterCancel.incrementAndGet();
                        }

                        @Override
                        public void onFailed(boolean unsupported, String errorMessage) {
                            deliveredAfterCancel.incrementAndGet();
                        }

                        @Override
                        public void onCancelled() {
                            cancelledLatch.countDown();
                        }
                    }
            );
            assertTrue(started.await(5, TimeUnit.SECONDS));
            batchToken.cancel();
            release.countDown();
            assertTrue(cancelledLatch.await(5, TimeUnit.SECONDS));
            assertEquals(0, deliveredAfterCancel.get());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    public void translateMenuIdsRemain2034And2035AndContextFlowsThroughFacade() {
        assertEquals(2034, TranslateItemIds.ID_TRANSLATE_LLM);
        assertEquals(2035, TranslateItemIds.ID_CHANGE_PROVIDER);
        assertArrayEquals(new int[]{2034, 2035}, TranslateItemIds.getOrderedIds());

        AtomicReference<String> observedContext = new AtomicReference<>();
        TranslationDispatcher dispatcher = new TranslationDispatcher(
                Runnable::run, Runnable::run, (ms, r) -> () -> {}, slot -> 100L);
        ChiyoTranslator translator = new ChiyoTranslator(id -> new TranslationEngine() {
            @Override
            public int getProviderId() {
                return id;
            }

            @Override
            public boolean supportsTargetLanguage(String canonicalTargetLang) {
                return true;
            }

            @Override
            public TranslationResult translate(TranslationRequest request) {
                observedContext.set(request.getTaskContext().getChatContext());
                return new TranslationResult("<i>你好</i>", "en", id);
            }

            @Override
            public void translateAsync(TranslationRequest request, TranslationCallback callback) {
                callback.onSuccess(translate(request));
            }
        }, fakeCodec(), dispatcher);

        ArrayList<TLRPC.MessageEntity> entities = new ArrayList<>();
        entities.add(new TLRPC.TL_messageEntityItalic());
        AtomicReference<TLRPC.TL_textWithEntities> out = new AtomicReference<>();

        translator.translateWithContext(
                Locale.SIMPLIFIED_CHINESE,
                "Hello",
                entities,
                "Prior message context",
                TranslationProviderId.LLM,
                TranslationTaskContext.builder().account(0, 100L).build(),
                new ChiyoTranslator.EntitiesCallback() {
                    @Override
                    public void onSuccess(TLRPC.TL_textWithEntities finalText) {
                        out.set(finalText);
                    }

                    @Override
                    public void onFailed(boolean unsupported, String message) {
                        fail("Unexpected failure: " + message);
                    }
                }
        );

        assertEquals("Prior message context", observedContext.get());
        assertNotNull(out.get());
        assertEquals("你好", out.get().text);
        assertEquals(1, out.get().entities.size());
    }

    @Test
    public void articleTranslationDeliversAllSegmentsBeforeCompletedOnDelayedUiQueueAndPropagatesProviderCancel() {
        // 1) 1-segment article on delayed UI queue (simulating Android main Looper queueing)
        Queue<Runnable> uiQueue1 = new ArrayDeque<>();
        List<String> events1 = new ArrayList<>();
        ArticleTranslationController.translateArticleSegments(
                Collections.singletonList("OnlyParagraph"),
                Collections.emptySet(),
                (seg, tok) -> "TR:" + seg,
                Runnable::run,
                uiQueue1::add,
                5,
                3,
                new ArticleTranslationController.ArticleProgressListener() {
                    @Override
                    public void onProgress(int completed, int total) {
                        events1.add("P:" + completed + "/" + total);
                    }

                    @Override
                    public void onSegmentTranslated(String original, String translated, boolean shouldRepaint) {
                        events1.add("SEG:" + original + "=" + translated);
                    }

                    @Override
                    public void onCompleted() {
                        events1.add("DONE");
                    }

                    @Override
                    public void onFailed(boolean unsupported, String errorMessage) {
                        fail("Unexpected failure: " + errorMessage);
                    }

                    @Override
                    public void onCancelled() {
                        fail("Unexpected cancellation");
                    }
                }
        );
        while (!uiQueue1.isEmpty()) {
            uiQueue1.poll().run();
        }
        assertTrue("Translated segment MUST be delivered before DONE", events1.contains("SEG:OnlyParagraph=TR:OnlyParagraph"));
        assertEquals("DONE", events1.get(events1.size() - 1));
        assertTrue(events1.indexOf("SEG:OnlyParagraph=TR:OnlyParagraph") < events1.indexOf("DONE"));

        // 2) 3-segment article (1 cached + 2 translated) on delayed UI queue
        Queue<Runnable> uiQueue3 = new ArrayDeque<>();
        Map<String, String> delivered3 = new LinkedHashMap<>();
        AtomicInteger completed3 = new AtomicInteger();
        ArticleTranslationController.translateArticleSegments(
                Arrays.asList("Cached", "SegA", "SegB"),
                Collections.singleton("Cached"),
                (seg, tok) -> "TR:" + seg,
                Runnable::run,
                uiQueue3::add,
                5,
                3,
                new ArticleTranslationController.ArticleProgressListener() {
                    @Override
                    public void onProgress(int completed, int total) {
                    }

                    @Override
                    public void onSegmentTranslated(String original, String translated, boolean shouldRepaint) {
                        assertEquals("Segment must be delivered BEFORE onCompleted", 0, completed3.get());
                        delivered3.put(original, translated);
                    }

                    @Override
                    public void onCompleted() {
                        completed3.incrementAndGet();
                    }

                    @Override
                    public void onFailed(boolean unsupported, String errorMessage) {
                        fail("Unexpected failure: " + errorMessage);
                    }
                }
        );
        while (!uiQueue3.isEmpty()) {
            uiQueue3.poll().run();
        }
        assertEquals(1, completed3.get());
        assertEquals(2, delivered3.size());
        assertEquals("TR:SegA", delivered3.get("SegA"));
        assertEquals("TR:SegB", delivered3.get("SegB"));

        // 3) Provider throws TranslationException.cancelled() without external cancel -> propagates & notifies onCancelled
        Queue<Runnable> uiQueueCancel = new ArrayDeque<>();
        AtomicInteger providerCancelled = new AtomicInteger();
        AtomicInteger providerCompleted = new AtomicInteger();
        AtomicInteger providerFailed = new AtomicInteger();
        TranslationCancellationToken cancelTok = ArticleTranslationController.translateArticleSegments(
                Arrays.asList("First", "Second"),
                Collections.emptySet(),
                (seg, tok) -> {
                    if ("First".equals(seg)) {
                        throw TranslationException.cancelled();
                    }
                    return "TR:" + seg;
                },
                Runnable::run,
                uiQueueCancel::add,
                5,
                3,
                new ArticleTranslationController.ArticleProgressListener() {
                    @Override
                    public void onProgress(int completed, int total) {
                    }

                    @Override
                    public void onSegmentTranslated(String original, String translated, boolean shouldRepaint) {
                    }

                    @Override
                    public void onCompleted() {
                        providerCompleted.incrementAndGet();
                    }

                    @Override
                    public void onFailed(boolean unsupported, String errorMessage) {
                        providerFailed.incrementAndGet();
                    }

                    @Override
                    public void onCancelled() {
                        providerCancelled.incrementAndGet();
                    }
                }
        );
        while (!uiQueueCancel.isEmpty()) {
            uiQueueCancel.poll().run();
        }
        assertTrue("Provider-initiated cancellation must cancel batch token", cancelTok.isCancelled());
        assertEquals(1, providerCancelled.get());
        assertEquals(0, providerCompleted.get());
        assertEquals(0, providerFailed.get());

        // 4) User cancels AFTER workers finish but BEFORE delayed UI queue drains -> 0 segments, 1 onCancelled, 0 onCompleted
        Queue<Runnable> uiQueueLateCancel = new ArrayDeque<>();
        AtomicInteger lateDelivered = new AtomicInteger();
        AtomicInteger lateCompleted = new AtomicInteger();
        AtomicInteger lateCancelled = new AtomicInteger();
        TranslationCancellationToken lateTok = ArticleTranslationController.translateArticleSegments(
                Arrays.asList("One", "Two"),
                Collections.emptySet(),
                (seg, tok) -> "TR:" + seg,
                Runnable::run,
                uiQueueLateCancel::add,
                5,
                3,
                new ArticleTranslationController.ArticleProgressListener() {
                    @Override
                    public void onProgress(int completed, int total) {
                    }

                    @Override
                    public void onSegmentTranslated(String original, String translated, boolean shouldRepaint) {
                        lateDelivered.incrementAndGet();
                    }

                    @Override
                    public void onCompleted() {
                        lateCompleted.incrementAndGet();
                    }

                    @Override
                    public void onFailed(boolean unsupported, String errorMessage) {
                        fail("Unexpected failure: " + errorMessage);
                    }

                    @Override
                    public void onCancelled() {
                        lateCancelled.incrementAndGet();
                    }
                }
        );
        lateTok.cancel();
        while (!uiQueueLateCancel.isEmpty()) {
            uiQueueLateCancel.poll().run();
        }
        assertEquals(0, lateDelivered.get());
        assertEquals(0, lateCompleted.get());
        assertEquals(1, lateCancelled.get());
    }

    @Test
    public void queuedAsyncFacadeAndArticleTasksPinProviderLocaleEpochAndLlmSessionAtSubmission() throws Exception {
        LlmConfig.registerAll();
        Queue<Runnable> workerQueue = new ArrayDeque<>();
        Queue<Runnable> uiQueue = new ArrayDeque<>();
        TranslationDispatcher delayedDispatcher = new TranslationDispatcher(
                workerQueue::add,
                uiQueue::add,
                (ms, r) -> () -> {},
                slot -> 100L
        );

        List<Integer> observedProviders = new ArrayList<>();
        List<TranslationTaskContext> observedContexts = new ArrayList<>();
        AtomicInteger llmCaptures = new AtomicInteger();
        LlmProviderConfig firstLlmSnapshot = new LlmProviderConfig(
                LlmPresetRegistry.OPENAI,
                "https://api.openai.com/v1",
                "sk-first",
                "gpt-4o-mini",
                0.3f,
                "",
                "",
                false,
                0
        );
        LlmProviderConfig secondLlmSnapshot = new LlmProviderConfig(
                LlmPresetRegistry.DEEPSEEK,
                "https://api.deepseek.com/v1",
                "sk-second",
                "deepseek-chat",
                0.3f,
                "",
                "",
                false,
                0
        );
        AtomicReference<LlmProviderConfig> currentLlmSnapshot = new AtomicReference<>(firstLlmSnapshot);

        ChiyoTranslator translator = new ChiyoTranslator(
                id -> new TranslationEngine() {
                    @Override
                    public int getProviderId() {
                        return id;
                    }

                    @Override
                    public boolean supportsTargetLanguage(String canonicalTargetLang) {
                        return true;
                    }

                    @Override
                    public TranslationResult translate(TranslationRequest request) {
                        observedProviders.add(id);
                        observedContexts.add(request.getTaskContext());
                        return new TranslationResult("P" + id + ":" + request.getText(), "en", id);
                    }

                    @Override
                    public void translateAsync(TranslationRequest request, TranslationCallback callback) {
                        callback.onSuccess(translate(request));
                    }
                },
                fakeCodec(),
                delayedDispatcher,
                () -> {
                    llmCaptures.incrementAndGet();
                    return currentLlmSnapshot.get();
                }
        );

        // 1) Submit translateText, translateEntities, translateWithContext, translatePoll while GOOGLE is default
        TranslatorConfig.setDefaultProvider(TranslationProviderId.GOOGLE);
        long epochAtSubmit = TranslatorConfig.getConfigEpoch();
        AtomicReference<String> textOut = new AtomicReference<>();
        AtomicReference<TLRPC.TL_textWithEntities> entitiesOut = new AtomicReference<>();
        AtomicReference<TLRPC.TL_textWithEntities> ctxOut = new AtomicReference<>();
        AtomicReference<TranslateController.PollText> pollOut = new AtomicReference<>();

        translator.translateText(Locale.ENGLISH, "Hello", TranslationProviderId.AUTO,
                TranslationTaskContext.EMPTY, new ChiyoTranslator.TextCallback() {
                    @Override
                    public void onSuccess(String translatedText) {
                        textOut.set(translatedText);
                    }

                    @Override
                    public void onFailed(boolean unsupported, String message) {
                        fail("Unexpected failure: " + message);
                    }
                });
        translator.translateEntities(Locale.ENGLISH, "World", new ArrayList<>(), TranslationProviderId.AUTO,
                TranslationTaskContext.EMPTY, new ChiyoTranslator.EntitiesCallback() {
                    @Override
                    public void onSuccess(TLRPC.TL_textWithEntities finalText) {
                        entitiesOut.set(finalText);
                    }

                    @Override
                    public void onFailed(boolean unsupported, String message) {
                        fail("Unexpected failure: " + message);
                    }
                });
        translator.translateWithContext(Locale.ENGLISH, "Contextual", new ArrayList<>(), "prev",
                TranslationTaskContext.EMPTY, new ChiyoTranslator.EntitiesCallback() {
                    @Override
                    public void onSuccess(TLRPC.TL_textWithEntities finalText) {
                        ctxOut.set(finalText);
                    }

                    @Override
                    public void onFailed(boolean unsupported, String message) {
                        fail("Unexpected failure: " + message);
                    }
                });
        TranslateController.PollText poll = new TranslateController.PollText();
        poll.question = new TLRPC.TL_textWithEntities();
        poll.question.text = "Vote?";
        translator.translatePoll(Locale.ENGLISH, poll, TranslationTaskContext.EMPTY, new ChiyoTranslator.PollCallback() {
            @Override
            public void onSuccess(TranslateController.PollText translatedPoll) {
                pollOut.set(translatedPoll);
            }

            @Override
            public void onFailed(boolean unsupported, String message) {
                fail("Unexpected failure: " + message);
            }
        });

        // Switch global default provider & target locale BEFORE any queued worker executes!
        TranslatorConfig.setDefaultProvider(TranslationProviderId.YANDEX);
        TranslatorConfig.TRANSLATE_TO_LANG.set("ja");
        assertTrue("Switching settings must advance TranslatorConfig epoch",
                TranslatorConfig.getConfigEpoch() > epochAtSubmit);

        while (!workerQueue.isEmpty()) {
            workerQueue.poll().run();
        }
        while (!uiQueue.isEmpty()) {
            uiQueue.poll().run();
        }

        assertEquals(4, observedProviders.size());
        for (int i = 0; i < observedProviders.size(); i++) {
            assertEquals("Queued task #" + i + " must stay pinned to GOOGLE",
                    Integer.valueOf(TranslationProviderId.GOOGLE), observedProviders.get(i));
            assertEquals(TranslationProviderId.GOOGLE, observedContexts.get(i).getResolvedProviderId());
            assertEquals("en", observedContexts.get(i).getTargetLanguage());
            assertEquals(epochAtSubmit, observedContexts.get(i).getConfigEpoch());
        }
        assertEquals("P" + TranslationProviderId.GOOGLE + ":Hello", textOut.get());
        assertNotNull(entitiesOut.get());
        assertNotNull(ctxOut.get());
        assertNotNull(pollOut.get());

        // 2) LLM submission pins session snapshot BEFORE worker runs (switching snapshot while queued cannot leak!)
        observedProviders.clear();
        observedContexts.clear();
        TranslatorConfig.setDefaultProvider(TranslationProviderId.LLM);
        translator.translateText(Locale.ENGLISH, "Secret", TranslationProviderId.AUTO,
                TranslationTaskContext.EMPTY, new ChiyoTranslator.TextCallback() {
                    @Override
                    public void onSuccess(String translatedText) {
                    }

                    @Override
                    public void onFailed(boolean unsupported, String message) {
                        fail("Unexpected failure: " + message);
                    }
                });
        // Mutate live LLM config + switch provider while task is queued
        currentLlmSnapshot.set(secondLlmSnapshot);
        TranslatorConfig.setDefaultProvider(TranslationProviderId.MICROSOFT);

        while (!workerQueue.isEmpty()) {
            workerQueue.poll().run();
        }
        while (!uiQueue.isEmpty()) {
            uiQueue.poll().run();
        }
        assertEquals(1, observedProviders.size());
        assertEquals(Integer.valueOf(TranslationProviderId.LLM), observedProviders.get(0));
        assertEquals("Queued LLM task must retain submission-time session snapshot",
                firstLlmSnapshot, observedContexts.get(0).getPinnedLlmSession());

        // 3) Pinned article segment translator freezes provider & LLM session across segments even if settings change mid-article
        observedProviders.clear();
        observedContexts.clear();
        TranslatorConfig.setSeparateArticleTranslatorEnabled(false);
        TranslatorConfig.setDefaultProvider(TranslationProviderId.GOOGLE);
        ArticleTranslationController.SegmentTranslator pinnedArticle =
                ArticleTranslationController.createPinnedArticleSegmentTranslator(
                        translator, Locale.SIMPLIFIED_CHINESE, TranslationTaskContext.EMPTY);

        assertEquals("P" + TranslationProviderId.GOOGLE + ":Para1",
                pinnedArticle.translate("Para1", TranslationCancellationToken.NONE));

        // User toggles separate article translator to YANDEX mid-article
        TranslatorConfig.setSeparateArticleTranslatorEnabled(true);
        TranslatorConfig.setArticleTranslationProvider(TranslationProviderId.YANDEX);

        assertEquals("P" + TranslationProviderId.GOOGLE + ":Para2",
                pinnedArticle.translate("Para2", TranslationCancellationToken.NONE));
        assertEquals(Arrays.asList(TranslationProviderId.GOOGLE, TranslationProviderId.GOOGLE), observedProviders);
    }

    @Test
    public void hungTelegramAsyncRpcsDoNotStarveWorkerPoolForOtherTranslations() throws Exception {
        ExecutorService smallPool = Executors.newFixedThreadPool(2);
        try {
            TranslationDispatcher smallDispatcher = new TranslationDispatcher(
                    smallPool,
                    Runnable::run,
                    (ms, r) -> () -> {},
                    slot -> 1001L
            );
            AtomicInteger hungSent = new AtomicInteger(0);
            CountDownLatch allHungDispatched = new CountDownLatch(4);
            TranslationEngine hungTelegramEngine = new TranslationEngine() {
                @Override
                public int getProviderId() {
                    return TranslationProviderId.TELEGRAM;
                }

                @Override
                public boolean supportsTargetLanguage(String canonicalTargetLang) {
                    return true;
                }

                @Override
                public TranslationResult translate(TranslationRequest request) {
                    throw new AssertionError("Async facade must dispatch Telegram via translateAsync, not blocking translate()");
                }

                @Override
                public void translateAsync(TranslationRequest request, TranslationCallback callback) {
                    // Simulate 4 hung RPCs that never invoke callback, returning immediately after sendRequest.
                    hungSent.incrementAndGet();
                    allHungDispatched.countDown();
                }
            };
            TranslationEngine fastGoogleEngine = new TranslationEngine() {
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
                    return new TranslationResult("FAST:" + request.getText(), "en", TranslationProviderId.GOOGLE);
                }

                @Override
                public void translateAsync(TranslationRequest request, TranslationCallback callback) {
                    callback.onSuccess(translate(request));
                }
            };

            ChiyoTranslator translator = new ChiyoTranslator(
                    id -> id == TranslationProviderId.TELEGRAM ? hungTelegramEngine : fastGoogleEngine,
                    fakeCodec(),
                    smallDispatcher
            );
            TranslationTaskContext ctx = TranslationTaskContext.builder().account(0, 1001L).build();

            // Dispatch 4 hung Telegram requests onto a 2-thread pool (2 translateText + 2 translateEntities).
            List<TranslationTaskHandle> hungHandles = new ArrayList<>();
            hungHandles.add(translator.translateText(Locale.ENGLISH, "H1", TranslationProviderId.TELEGRAM, ctx, null));
            hungHandles.add(translator.translateText(Locale.ENGLISH, "H2", TranslationProviderId.TELEGRAM, ctx, null));
            hungHandles.add(translator.translateEntities(Locale.ENGLISH, "H3", new ArrayList<>(), TranslationProviderId.TELEGRAM, ctx, null));
            hungHandles.add(translator.translateEntities(Locale.ENGLISH, "H4", new ArrayList<>(), TranslationProviderId.TELEGRAM, ctx, null));

            assertTrue("All 4 non-blocking Telegram RPCs must dispatch promptly on 2 threads",
                    allHungDispatched.await(5, TimeUnit.SECONDS));
            assertEquals(4, hungSent.get());

            // A 5th translation on Google must complete IMMEDIATELY without waiting for the 4 hung RPCs!
            CountDownLatch fifthDone = new CountDownLatch(1);
            AtomicReference<String> fifthText = new AtomicReference<>();
            translator.translateText(Locale.ENGLISH, "Urgent", TranslationProviderId.GOOGLE, ctx,
                    new ChiyoTranslator.TextCallback() {
                        @Override
                        public void onSuccess(String translation) {
                            fifthText.set(translation);
                            fifthDone.countDown();
                        }

                        @Override
                        public void onFailed(boolean unsupported, String message) {
                            fail("Unexpected failure: " + message);
                        }
                    });
            assertTrue("5th translation must not be starved by 4 hung Telegram RPCs",
                    fifthDone.await(5, TimeUnit.SECONDS));
            assertEquals("FAST:Urgent", fifthText.get());

            for (TranslationTaskHandle h : hungHandles) {
                h.cancel();
            }
            assertEquals(0, smallDispatcher.getActiveTaskCount());
        } finally {
            smallPool.shutdownNow();
        }
    }

    @Test
    public void pinnedTrackerAndArticlePageStatePreventCrossLanguageWriteBackAndStaleCacheCollisions() {
        LlmConfig.registerAll();

        // 1) PinnedTranslationTracker: en request started -> switch to ja before completion ->
        //    Case A (no second submit): result still stamps "en", NOT "ja"!
        PinnedTranslationTracker<String> tracker = new PinnedTranslationTracker<>();
        TranslatorConfig.TRANSLATE_TO_LANG.set("en");
        PinnedTranslationTracker.Submission subEnOnly = tracker.begin("story:1",
                ChiyoTranslator.resolveDefaultTargetLocale(), TranslationProviderId.GOOGLE);
        assertFalse(subEnOnly.duplicate());
        assertEquals("en", subEnOnly.targetLanguage());
        // Switch config to ja while request is in flight!
        TranslatorConfig.TRANSLATE_TO_LANG.set("ja");
        assertTrue(tracker.completeIfCurrent("story:1", subEnOnly.generation()));
        assertEquals("Completed en request must write back 'en', never current config 'ja'",
                "en", subEnOnly.targetLanguage());

        //    Case B (superseded by ja while en is still in flight): old en handle is cancelled
        //    AND late en response is dropped without overwriting ja!
        Queue<Runnable> workerQ = new ArrayDeque<>();
        Queue<Runnable> uiQ = new ArrayDeque<>();
        TranslationDispatcher delayed = new TranslationDispatcher(
                workerQ::add, uiQ::add, (ms, r) -> () -> {}, slot -> 1001L);
        ChiyoTranslator delayedTranslator = new ChiyoTranslator(
                id -> new TranslationEngine() {
                    @Override
                    public int getProviderId() {
                        return id;
                    }

                    @Override
                    public boolean supportsTargetLanguage(String canonicalTargetLang) {
                        return true;
                    }

                    @Override
                    public TranslationResult translate(TranslationRequest request) {
                        return new TranslationResult(
                                "P" + id + ":" + request.getTargetLanguage() + ":" + request.getText(),
                                "auto", id);
                    }

                    @Override
                    public void translateAsync(TranslationRequest request, TranslationCallback callback) {
                        callback.onSuccess(translate(request));
                    }
                },
                fakeCodec(),
                delayed
        );

        PinnedTranslationTracker.Submission sub1 = tracker.begin("photo:42", Locale.ENGLISH, TranslationProviderId.GOOGLE);
        // Duplicate click for same (en, GOOGLE) is deduplicated
        assertTrue(tracker.begin("photo:42", Locale.ENGLISH, TranslationProviderId.GOOGLE).duplicate());
        AtomicReference<String> storedLang = new AtomicReference<>();
        AtomicReference<String> storedText = new AtomicReference<>();
        TranslationTaskHandle h1 = delayedTranslator.translateText(Locale.ENGLISH, "Caption", TranslationProviderId.GOOGLE,
                TranslationTaskContext.EMPTY, new ChiyoTranslator.TextCallback() {
                    @Override
                    public void onSuccess(String translation) {
                        if (tracker.completeIfCurrent("photo:42", sub1.generation())) {
                            storedLang.set(sub1.targetLanguage());
                            storedText.set(translation);
                        }
                    }

                    @Override
                    public void onFailed(boolean unsupported, String message) {
                        fail("Unexpected failure: " + message);
                    }
                });
        tracker.attachHandle("photo:42", sub1.generation(), h1);
        // Worker 1 completes BEFORE UI drains, then user switches to ja and submits sub2!
        workerQ.poll().run();
        PinnedTranslationTracker.Submission sub2 = tracker.begin("photo:42", Locale.JAPANESE, TranslationProviderId.GOOGLE);
        assertFalse(sub2.duplicate());
        assertTrue("Superseded en handle must be cancelled when ja starts", h1.isCancelled());
        TranslationTaskHandle h2 = delayedTranslator.translateText(Locale.JAPANESE, "Caption", TranslationProviderId.GOOGLE,
                TranslationTaskContext.EMPTY, new ChiyoTranslator.TextCallback() {
                    @Override
                    public void onSuccess(String translation) {
                        if (tracker.completeIfCurrent("photo:42", sub2.generation())) {
                            storedLang.set(sub2.targetLanguage());
                            storedText.set(translation);
                        }
                    }

                    @Override
                    public void onFailed(boolean unsupported, String message) {
                        fail("Unexpected failure: " + message);
                    }
                });
        tracker.attachHandle("photo:42", sub2.generation(), h2);
        while (!workerQ.isEmpty()) {
            workerQ.poll().run();
        }
        while (!uiQ.isEmpty()) {
            uiQ.poll().run();
        }
        assertEquals("ja", storedLang.get());
        assertEquals("P" + TranslationProviderId.GOOGLE + ":ja:Caption", storedText.get());
        // Even a direct late callback check for sub1 is rejected!
        assertFalse(tracker.completeIfCurrent("photo:42", sub1.generation()));

        // 2) ArticlePageTranslationState:
        //    a) Fingerprint never embeds secrets / API keys
        LlmConfig.LLM_API_KEY.set("sk-top-secret-key-9999");
        String llmFingerprint = ArticleTranslationController.buildCacheFingerprint(
                Locale.ENGLISH, TranslationProviderId.LLM, 5L, 9L);
        assertFalse("Cache fingerprint must never contain API keys",
                llmFingerprint.contains("sk-top-secret"));

        //    b) Same text translated with Google -> switch provider to Yandex -> old Google cache is
        //       cleared and re-translated via Yandex!
        ArticleTranslationController.ArticlePageTranslationState pageState =
                new ArticleTranslationController.ArticlePageTranslationState();
        Map<String, String> pageCache = new HashMap<>();
        TranslatorConfig.setSeparateArticleTranslatorEnabled(true);
        TranslatorConfig.setArticleTranslationProvider(TranslationProviderId.GOOGLE);

        ArticleTranslationController.translateArticlePage(
                pageState, pageCache, Collections.singletonList("Hello Article"),
                delayedTranslator, Locale.ENGLISH, TranslationTaskContext.EMPTY,
                Runnable::run, Runnable::run, null
        );
        assertEquals("P" + TranslationProviderId.GOOGLE + ":en:Hello Article", pageCache.get("Hello Article"));

        TranslatorConfig.setArticleTranslationProvider(TranslationProviderId.YANDEX);
        ArticleTranslationController.translateArticlePage(
                pageState, pageCache, Collections.singletonList("Hello Article"),
                delayedTranslator, Locale.ENGLISH, TranslationTaskContext.EMPTY,
                Runnable::run, Runnable::run, null
        );
        assertEquals("Switching provider must invalidate stale Google cache and translate via Yandex",
                "P" + TranslationProviderId.YANDEX + ":en:Hello Article", pageCache.get("Hello Article"));

        //    c) Toggle OFF clears cache & language context, re-translate translates freshly!
        pageState.disableAndReset(pageCache);
        assertTrue(pageCache.isEmpty());
        assertEquals(null, pageState.getActiveFingerprint());

        //    d) Late en article response after switching to ja must NEVER pollute ja cache or reset ja!
        Queue<Runnable> enUiQueue = new ArrayDeque<>();
        Queue<Runnable> jaUiQueue = new ArrayDeque<>();
        AtomicInteger enCancelledCallbacks = new AtomicInteger();
        AtomicInteger jaCompletedCallbacks = new AtomicInteger();

        TranslationCancellationToken enTok = ArticleTranslationController.translateArticlePage(
                pageState, pageCache, Collections.singletonList("SharedHeading"),
                delayedTranslator, Locale.ENGLISH, TranslationTaskContext.EMPTY,
                Runnable::run, enUiQueue::add,
                new ArticleTranslationController.ArticleProgressListener() {
                    @Override
                    public void onProgress(int completed, int total) {
                    }

                    @Override
                    public void onSegmentTranslated(String original, String translated, boolean shouldRepaint) {
                        fail("Superseded en segment must not deliver after ja starts");
                    }

                    @Override
                    public void onCompleted() {
                        fail("Superseded en batch must not complete after ja starts");
                    }

                    @Override
                    public void onFailed(boolean unsupported, String errorMessage) {
                        fail("Unexpected failure");
                    }

                    @Override
                    public void onCancelled() {
                        enCancelledCallbacks.incrementAndGet();
                    }
                }
        );

        // Before en UI callbacks run, user starts translating the same page to Japanese!
        ArticleTranslationController.translateArticlePage(
                pageState, pageCache, Collections.singletonList("SharedHeading"),
                delayedTranslator, Locale.JAPANESE, TranslationTaskContext.EMPTY,
                Runnable::run, jaUiQueue::add,
                new ArticleTranslationController.ArticleProgressListener() {
                    @Override
                    public void onProgress(int completed, int total) {
                    }

                    @Override
                    public void onSegmentTranslated(String original, String translated, boolean shouldRepaint) {
                    }

                    @Override
                    public void onCompleted() {
                        jaCompletedCallbacks.incrementAndGet();
                    }

                    @Override
                    public void onFailed(boolean unsupported, String errorMessage) {
                        fail("Unexpected failure");
                    }
                }
        );
        assertTrue("Starting ja translation must cancel prior in-flight en token", enTok.isCancelled());

        // Drain ja first, then drain stale en UI callbacks -> ja cache must stay intact!
        while (!jaUiQueue.isEmpty()) {
            jaUiQueue.poll().run();
        }
        while (!enUiQueue.isEmpty()) {
            enUiQueue.poll().run();
        }

        assertEquals(1, jaCompletedCallbacks.get());
        assertEquals("Superseded en onCancelled must not clear newer ja session", 0, enCancelledCallbacks.get());
        assertEquals("P" + TranslationProviderId.YANDEX + ":ja:SharedHeading", pageCache.get("SharedHeading"));
    }

    @Test
    public void productionStoryAndMessageKeysUseValueEqualityAndEnforceCacheAndProviderInvalidation() {
        // 1) Independently constructed production StoryKey records must have value equality
        TranslateController.StoryKey storyKey1 = new TranslateController.StoryKey(1001L, 77);
        TranslateController.StoryKey storyKey2 = new TranslateController.StoryKey(1001L, 77);
        TranslateController.StoryKey storyOtherDialog = new TranslateController.StoryKey(2002L, 77);
        TranslateController.StoryKey storyOtherId = new TranslateController.StoryKey(1001L, 78);

        assertEquals(storyKey1, storyKey2);
        assertEquals(storyKey1.hashCode(), storyKey2.hashCode());
        assertFalse(storyKey1.equals(storyOtherDialog));
        assertFalse(storyKey1.equals(storyOtherId));

        HashSet<TranslateController.StoryKey> translatingStories = new HashSet<>();
        translatingStories.add(storyKey1);
        assertTrue("HashSet must match a second StoryKey instance with identical dialogId/storyId",
                translatingStories.contains(storyKey2));
        assertFalse(translatingStories.contains(storyOtherDialog));

        PinnedTranslationTracker<TranslateController.StoryKey> storyTracker = new PinnedTranslationTracker<>();
        PinnedTranslationTracker.Submission enSub =
                storyTracker.begin(storyKey1, Locale.ENGLISH, TranslationProviderId.GOOGLE);
        assertFalse(enSub.duplicate());
        assertTrue("isInFlight must recognize a freshly constructed StoryKey for the same story",
                storyTracker.isInFlight(storyKey2));
        assertTrue("Duplicate request using fresh StoryKey must deduplicate",
                storyTracker.begin(storyKey2, Locale.ENGLISH, TranslationProviderId.GOOGLE).duplicate());
        assertFalse("Different dialogId with same storyId must not collide",
                storyTracker.isInFlight(storyOtherDialog));

        AtomicInteger enCancelled = new AtomicInteger();
        storyTracker.attachCancelAction(storyKey1, enSub.generation(), enCancelled::incrementAndGet);

        // Supersede en with ja using a fresh StoryKey instance
        PinnedTranslationTracker.Submission jaSub =
                storyTracker.begin(new TranslateController.StoryKey(1001L, 77), Locale.JAPANESE, TranslationProviderId.GOOGLE);
        assertFalse(jaSub.duplicate());
        assertEquals("Superseded en request must be cancelled when ja starts", 1, enCancelled.get());
        assertTrue("Newer ja request must be accepted",
                storyTracker.completeSuccessIfCurrent(new TranslateController.StoryKey(1001L, 77), jaSub.generation()));
        assertFalse("Late en response must be rejected after ja completes",
                storyTracker.completeSuccessIfCurrent(storyKey1, enSub.generation()));
        assertFalse(storyTracker.isInFlight(storyKey2));

        // Cache hit for same (ja, GOOGLE) matches; switching provider to YANDEX for same ja invalidates cache!
        assertTrue("Cached ja translation under same provider must hit cache",
                storyTracker.matchesCachedResult(new TranslateController.StoryKey(1001L, 77),
                        jaSub.targetLanguage(), Locale.JAPANESE, TranslationProviderId.GOOGLE));
        assertFalse("Switching provider on same language must miss cache and re-translate",
                storyTracker.matchesCachedResult(new TranslateController.StoryKey(1001L, 77),
                        jaSub.targetLanguage(), Locale.JAPANESE, TranslationProviderId.YANDEX));

        // Cached ja -> start en (in-flight) -> switch back to ja (cache hit cancels in-flight en!)
        PinnedTranslationTracker.Submission reEnSub =
                storyTracker.begin(new TranslateController.StoryKey(1001L, 77), Locale.ENGLISH, TranslationProviderId.GOOGLE);
        AtomicInteger reEnCancelled = new AtomicInteger();
        storyTracker.attachCancelAction(new TranslateController.StoryKey(1001L, 77), reEnSub.generation(), reEnCancelled::incrementAndGet);
        assertTrue(storyTracker.matchesCachedResult(new TranslateController.StoryKey(1001L, 77),
                "ja", Locale.JAPANESE, TranslationProviderId.GOOGLE));
        storyTracker.cancelActive(new TranslateController.StoryKey(1001L, 77));
        assertEquals("Returning to cached language must cancel in-flight request for another language",
                1, reEnCancelled.get());
        assertFalse("Late en callback after cache-hit cancel must be rejected",
                storyTracker.completeSuccessIfCurrent(new TranslateController.StoryKey(1001L, 77), reEnSub.generation()));

        // 2) Independently constructed production MessageKey records must also have value equality
        TranslateController.MessageKey msgKey1 = new TranslateController.MessageKey(-100555L, 42);
        TranslateController.MessageKey msgKey2 = new TranslateController.MessageKey(-100555L, 42);
        TranslateController.MessageKey msgOtherDialog = new TranslateController.MessageKey(-100999L, 42);

        assertEquals(msgKey1, msgKey2);
        assertEquals(msgKey1.hashCode(), msgKey2.hashCode());
        assertFalse(msgKey1.equals(msgOtherDialog));

        PinnedTranslationTracker<TranslateController.MessageKey> photoTracker = new PinnedTranslationTracker<>();
        PinnedTranslationTracker.Submission photoEn =
                photoTracker.begin(msgKey1, Locale.ENGLISH, TranslationProviderId.GOOGLE);
        assertTrue(photoTracker.isInFlight(msgKey2));
        AtomicInteger photoEnCancelled = new AtomicInteger();
        photoTracker.attachCancelAction(msgKey1, photoEn.generation(), photoEnCancelled::incrementAndGet);

        PinnedTranslationTracker.Submission photoJa =
                photoTracker.begin(msgKey2, Locale.JAPANESE, TranslationProviderId.GOOGLE);
        assertEquals(1, photoEnCancelled.get());
        assertTrue(photoTracker.completeSuccessIfCurrent(new TranslateController.MessageKey(-100555L, 42), photoJa.generation()));
        assertFalse(photoTracker.completeSuccessIfCurrent(msgKey1, photoEn.generation()));

        // Failure clears completed provider record; persisted legacy tags (no in-memory completion) still match!
        PinnedTranslationTracker.Submission failSub =
                photoTracker.begin(msgKey2, Locale.FRENCH, TranslationProviderId.YANDEX);
        assertTrue(photoTracker.completeFailureIfCurrent(msgKey1, failSub.generation()));
        assertTrue("Persisted item with legacy underscore/mixed-case tag matches normalized target",
                photoTracker.matchesCachedResult(msgKey2, "zh_CN", Locale.SIMPLIFIED_CHINESE, TranslationProviderId.GOOGLE));
    }

    @Test
    public void unifiedTargetLanguageMatchingCoversFollowAppMixedCaseRegionalAndLegacyTags() {
        Locale originalDefault = Locale.getDefault();
        try {
            // 1) Pure function matrix covering all user settings & app locale fallbacks
            assertEquals("en-us", PinnedTranslationTracker.resolveEffectiveTargetLanguage("", () -> Locale.US));
            assertTrue(PinnedTranslationTracker.matchesTargetLanguage("en-us", "", () -> Locale.US));
            assertTrue(PinnedTranslationTracker.matchesTargetLanguage("en-US", "", () -> Locale.US));
            assertTrue(PinnedTranslationTracker.matchesTargetLanguage("en_US", "", () -> Locale.US));

            assertEquals("zh-cn", PinnedTranslationTracker.resolveEffectiveTargetLanguage("zh-CN", () -> Locale.US));
            assertTrue(PinnedTranslationTracker.matchesTargetLanguage("zh-cn", "zh-CN", () -> Locale.US));
            assertTrue(PinnedTranslationTracker.matchesTargetLanguage("zh_CN", "zh-CN", () -> Locale.US));
            assertTrue(PinnedTranslationTracker.matchesTargetLanguage("ZH-CN", "zh-CN", () -> Locale.US));
            assertFalse("zh-cn must not match zh-TW",
                    PinnedTranslationTracker.matchesTargetLanguage("zh-cn", "zh-TW", () -> Locale.US));

            assertEquals("zh-tw", PinnedTranslationTracker.resolveEffectiveTargetLanguage("zh-TW", () -> Locale.US));
            assertTrue(PinnedTranslationTracker.matchesTargetLanguage("zh-tw", "zh-TW", () -> Locale.US));

            assertEquals("en-us", PinnedTranslationTracker.resolveEffectiveTargetLanguage("en-US", () -> Locale.JAPAN));
            assertTrue(PinnedTranslationTracker.matchesTargetLanguage("en-us", "en-US", () -> Locale.JAPAN));
            assertFalse("en-us must not match plain en",
                    PinnedTranslationTracker.matchesTargetLanguage("en-us", "en", () -> Locale.US));

            assertEquals("en", PinnedTranslationTracker.resolveEffectiveTargetLanguage("en", () -> Locale.US));
            assertTrue(PinnedTranslationTracker.matchesTargetLanguage("en", "en", () -> Locale.US));
            assertFalse(PinnedTranslationTracker.matchesTargetLanguage("ja", "en", () -> Locale.US));
            assertFalse(PinnedTranslationTracker.matchesTargetLanguage("", "en", () -> Locale.US));
            assertFalse(PinnedTranslationTracker.matchesTargetLanguage(null, "", () -> Locale.US));

            // 2) Live TranslatorConfig + ChiyoTranslator.resolveDefaultTargetLocale() end-to-end UI path:
            //    verify write-back tag matches UI check for all 5 user configs and never mutates empty setting!
            Locale.setDefault(Locale.US);
            String[] configs = {"", "zh-CN", "zh-TW", "en-US", "en"};
            String[] expectedTags = {"en-us", "zh-cn", "zh-tw", "en-us", "en"};
            for (int i = 0; i < configs.length; i++) {
                TranslatorConfig.TRANSLATE_TO_LANG.set(configs[i]);
                Locale pinnedLocale = ChiyoTranslator.resolveDefaultTargetLocale();
                String writtenTag = PinnedTranslationTracker.normalizeTargetLanguage(pinnedLocale);
                assertEquals("Unexpected write-back tag for config '" + configs[i] + "'",
                        expectedTags[i], writtenTag);
                assertTrue("UI matcher must display translation written for config '" + configs[i] + "'",
                        PinnedTranslationTracker.matchesConfiguredTargetLanguage(writtenTag));
                assertEquals("Resolving target language must never mutate stored config",
                        configs[i], TranslatorConfig.TRANSLATE_TO_LANG.get());
            }
        } finally {
            Locale.setDefault(originalDefault);
        }
    }

    @Test
    public void asyncPollContinuationHandlesSyncExceptionsAndProviderCancelOnStepTwoWithoutHanging() {
        TranslationDispatcher syncDispatcher = new TranslationDispatcher(
                Runnable::run,
                Runnable::run,
                (ms, r) -> () -> {},
                slot -> 1001L
        );

        // Helper to build a 3-part poll (question + 2 answers)
        java.util.function.Supplier<TranslateController.PollText> newPoll = () -> {
            TranslateController.PollText poll = new TranslateController.PollText();
            poll.question = new TLRPC.TL_textWithEntities();
            poll.question.text = "Question?";
            TLRPC.TL_pollAnswer a1 = new TLRPC.TL_pollAnswer();
            a1.text = new TLRPC.TL_textWithEntities();
            a1.text.text = "Answer 1";
            a1.option = new byte[]{1};
            TLRPC.TL_pollAnswer a2 = new TLRPC.TL_pollAnswer();
            a2.text = new TLRPC.TL_textWithEntities();
            a2.text.text = "Answer 2";
            a2.option = new byte[]{2};
            poll.answers.add(a1);
            poll.answers.add(a2);
            return poll;
        };

        // Case 1: Step 1 completes asynchronously, Step 2 synchronously throws RejectedExecutionException!
        AtomicReference<TranslationCallback> step1Cb = new AtomicReference<>();
        AtomicInteger callCount1 = new AtomicInteger();
        ChiyoTranslator t1 = new ChiyoTranslator(
                id -> new TranslationEngine() {
                    @Override
                    public int getProviderId() {
                        return id;
                    }

                    @Override
                    public boolean supportsTargetLanguage(String canonicalTargetLang) {
                        return true;
                    }

                    @Override
                    public TranslationResult translate(TranslationRequest request) {
                        throw new AssertionError("Should use translateAsync");
                    }

                    @Override
                    public void translateAsync(TranslationRequest request, TranslationCallback callback) {
                        int call = callCount1.incrementAndGet();
                        if (call == 1) {
                            step1Cb.set(callback);
                            return; // Deferred step 1 completion
                        }
                        throw new RejectedExecutionException("pool saturated on step 2");
                    }
                },
                fakeCodec(),
                syncDispatcher
        );
        AtomicInteger succeeded1 = new AtomicInteger();
        AtomicInteger failed1 = new AtomicInteger();
        AtomicInteger cancelled1 = new AtomicInteger();
        AtomicReference<String> errorMsg1 = new AtomicReference<>();
        TranslationTaskHandle h1 = t1.translatePoll(
                Locale.ENGLISH,
                newPoll.get(),
                TranslationTaskContext.builder().account(0, 1001L).resolvedProviderId(TranslationProviderId.GOOGLE).build(),
                new ChiyoTranslator.PollCallback() {
                    @Override
                    public void onSuccess(TranslateController.PollText pollText) {
                        succeeded1.incrementAndGet();
                    }

                    @Override
                    public void onFailed(boolean unsupported, String message) {
                        errorMsg1.set(message);
                        failed1.incrementAndGet();
                    }

                    @Override
                    public void onCancelled() {
                        cancelled1.incrementAndGet();
                    }
                }
        );
        assertEquals(TranslationTaskHandle.State.RUNNING, h1.getState());
        assertEquals(1, syncDispatcher.getActiveTaskCount());
        assertNotNull(step1Cb.get());

        // Deliver step 1 -> step 2 throws RejectedExecutionException synchronously!
        step1Cb.get().onSuccess(new TranslationResult("TR:Question?", "en", TranslationProviderId.GOOGLE));
        assertEquals(TranslationTaskHandle.State.FAILED, h1.getState());
        assertEquals(0, succeeded1.get());
        assertEquals(1, failed1.get());
        assertEquals(0, cancelled1.get());
        assertEquals(0, syncDispatcher.getActiveTaskCount());
        assertNotNull(errorMsg1.get());

        // Duplicate/late step 1 callback must be ignored (no double-notify or extra step 2 attempt!)
        step1Cb.get().onSuccess(new TranslationResult("DUPLICATE", "en", TranslationProviderId.GOOGLE));
        assertEquals(1, failed1.get());
        assertEquals(2, callCount1.get());

        // Case 2: Step 2 synchronously throws arbitrary RuntimeException!
        AtomicReference<TranslationCallback> step1Cb2 = new AtomicReference<>();
        AtomicInteger callCount2 = new AtomicInteger();
        ChiyoTranslator t2 = new ChiyoTranslator(
                id -> new TranslationEngine() {
                    @Override
                    public int getProviderId() {
                        return id;
                    }

                    @Override
                    public boolean supportsTargetLanguage(String canonicalTargetLang) {
                        return true;
                    }

                    @Override
                    public TranslationResult translate(TranslationRequest request) {
                        throw new AssertionError("Should use translateAsync");
                    }

                    @Override
                    public void translateAsync(TranslationRequest request, TranslationCallback callback) {
                        if (callCount2.incrementAndGet() == 1) {
                            step1Cb2.set(callback);
                            return;
                        }
                        throw new IllegalStateException("unexpected step 2 crash");
                    }
                },
                fakeCodec(),
                syncDispatcher
        );
        AtomicInteger failed2 = new AtomicInteger();
        TranslationTaskHandle h2 = t2.translatePoll(
                Locale.ENGLISH,
                newPoll.get(),
                TranslationTaskContext.builder().account(0, 1001L).resolvedProviderId(TranslationProviderId.GOOGLE).build(),
                new ChiyoTranslator.PollCallback() {
                    @Override
                    public void onSuccess(TranslateController.PollText pollText) {
                        fail("Unexpected success");
                    }

                    @Override
                    public void onFailed(boolean unsupported, String message) {
                        failed2.incrementAndGet();
                    }
                }
        );
        step1Cb2.get().onSuccess(new TranslationResult("TR:Question?", "en", TranslationProviderId.GOOGLE));
        assertEquals(TranslationTaskHandle.State.FAILED, h2.getState());
        assertEquals(1, failed2.get());
        assertEquals(0, syncDispatcher.getActiveTaskCount());

        // Case 3: Step 2 reports provider-initiated cancellation via callback.onError(cancelled())!
        AtomicReference<TranslationCallback> step1Cb3 = new AtomicReference<>();
        AtomicInteger callCount3 = new AtomicInteger();
        ChiyoTranslator t3 = new ChiyoTranslator(
                id -> new TranslationEngine() {
                    @Override
                    public int getProviderId() {
                        return id;
                    }

                    @Override
                    public boolean supportsTargetLanguage(String canonicalTargetLang) {
                        return true;
                    }

                    @Override
                    public TranslationResult translate(TranslationRequest request) {
                        throw new AssertionError("Should use translateAsync");
                    }

                    @Override
                    public void translateAsync(TranslationRequest request, TranslationCallback callback) {
                        if (callCount3.incrementAndGet() == 1) {
                            step1Cb3.set(callback);
                            return;
                        }
                        callback.onError(TranslationException.cancelled());
                    }
                },
                fakeCodec(),
                syncDispatcher
        );
        AtomicInteger failed3 = new AtomicInteger();
        AtomicInteger cancelled3 = new AtomicInteger();
        TranslationTaskHandle h3 = t3.translatePoll(
                Locale.ENGLISH,
                newPoll.get(),
                TranslationTaskContext.builder().account(0, 1001L).resolvedProviderId(TranslationProviderId.GOOGLE).build(),
                new ChiyoTranslator.PollCallback() {
                    @Override
                    public void onSuccess(TranslateController.PollText pollText) {
                        fail("Unexpected success");
                    }

                    @Override
                    public void onFailed(boolean unsupported, String message) {
                        failed3.incrementAndGet();
                    }

                    @Override
                    public void onCancelled() {
                        cancelled3.incrementAndGet();
                    }
                }
        );
        step1Cb3.get().onSuccess(new TranslationResult("TR:Question?", "en", TranslationProviderId.GOOGLE));
        assertEquals(TranslationTaskHandle.State.CANCELLED, h3.getState());
        assertEquals(0, failed3.get());
        assertEquals(1, cancelled3.get());
        assertEquals(0, syncDispatcher.getActiveTaskCount());
    }
}
