package io.github.chiyomeow.chiyogram.features.translator.messages;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_iv;
import org.telegram.tlgen.*;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.features.llm.LlmConfig;
import io.github.chiyomeow.chiyogram.features.llm.LlmPresetRegistry;
import io.github.chiyomeow.chiyogram.features.llm.LlmProviderConfig;
import io.github.chiyomeow.chiyogram.features.translator.ChiyoTranslator;
import io.github.chiyomeow.chiyogram.features.translator.PinnedTranslationTracker;
import io.github.chiyomeow.chiyogram.features.translator.TranslationCallback;
import io.github.chiyomeow.chiyogram.features.translator.TranslationDispatcher;
import io.github.chiyomeow.chiyogram.features.translator.TranslationEngine;
import io.github.chiyomeow.chiyogram.features.translator.TranslationException;
import io.github.chiyomeow.chiyogram.features.translator.TranslationProviderId;
import io.github.chiyomeow.chiyogram.features.translator.TranslationRequest;
import io.github.chiyomeow.chiyogram.features.translator.TranslationResult;
import io.github.chiyomeow.chiyogram.features.translator.TranslationTaskContext;
import io.github.chiyomeow.chiyogram.features.translator.TranslationTaskHandle;
import io.github.chiyomeow.chiyogram.features.translator.TranslatorConfig;
import io.github.chiyomeow.chiyogram.features.translator.formatting.EntityTranslationCodec;
import io.github.chiyomeow.chiyogram.features.translator.formatting.TranslationDisplayPolicy;
import io.github.chiyomeow.chiyogram.features.translator.providers.TelegramTranslationProvider;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Pure-JVM unit tests for Step 11c {@link MessageTranslationController}, covering:
 * <ul>
 *     <li>Mixed plain + rich message batch translation</li>
 *     <li>Partial batch failure (sibling succeeds while failed item rolls back and exposes retry)</li>
 *     <li>Target language switching (invalidates prior language cache and translates anew)</li>
 *     <li>Post-edit staleness (message edited while request is in flight drops stale result)</li>
 *     <li>Toggle-to-hide / revert to original</li>
 *     <li>Duplicate-click deduplication while batch is in flight</li>
 *     <li>Scope cancellation, detached host drop, and account logout/slot-reuse drop</li>
 *     <li>Honest LLM -> Google fallback attribution on rich message cache</li>
 * </ul>
 */
public class MessageTranslationControllerTest {

    private Map<String, ConfigStores.InMemoryConfigStore> stores;
    private ManualExecutor workerQueue;
    private ManualExecutor uiQueue;
    private AtomicLong activeAccountUserId;
    private TranslationDispatcher dispatcher;
    private RichMessageTranslationCoordinator richCoordinator;

    @Before
    public void setUp() {
        stores = new HashMap<>();
        ConfigRegistry.clearForTesting();
        ConfigStores.setFactoryForTesting(name ->
                stores.computeIfAbsent(name, ConfigStores.InMemoryConfigStore::new));
        TranslatorConfig.registerAll();
        LlmConfig.registerAll();
        TranslatorConfig.setDefaultProvider(TranslationProviderId.GOOGLE);
        TranslatorConfig.TRANSLATOR_MODE.set(TranslationDisplayPolicy.MODE_WITH_ORIGINAL_OFF);

        workerQueue = new ManualExecutor();
        uiQueue = new ManualExecutor();
        activeAccountUserId = new AtomicLong(1001L);
        dispatcher = new TranslationDispatcher(
                workerQueue,
                uiQueue,
                (delay, action) -> () -> {
                },
                slot -> slot == 0 ? activeAccountUserId.get() : 0L
        );
        richCoordinator = new RichMessageTranslationCoordinator();
    }

    @After
    public void tearDown() {
        ConfigRegistry.clearForTesting();
        ConfigStores.resetForTesting();
    }

    @Test
    public void mixedPlainAndRichBatchTranslatesBothAndTogglesBackToOriginal() {
        AtomicInteger engineCalls = new AtomicInteger();
        MessageTranslationController controller = createController(req -> {
            engineCalls.incrementAndGet();
            return new TranslationResult("[" + req.getTargetLanguage() + "] " + req.getText(), null, TranslationProviderId.GOOGLE);
        });

        FakeMessage plain = FakeMessage.plain(-100L, 1, "Hello plain");
        FakeMessage rich = FakeMessage.rich(-100L, 2, "Heading", "Paragraph");
        FakeHost host = new FakeHost(0, 1001L, -100L, "chat:0:1");

        List<TranslationTaskHandle> handles = controller.translateMessages(
                host, Locale.SIMPLIFIED_CHINESE, TranslationProviderId.AUTO, Arrays.asList(plain, rich)
        );
        assertEquals(2, handles.size());
        assertTrue(host.isTranslating(plain));
        assertTrue(host.isTranslating(rich));

        drainAll();

        assertFalse(host.isTranslating(plain));
        assertFalse(host.isTranslating(rich));
        assertTrue(plain.owner.translated);
        assertEquals("[zh-CN] Hello plain", plain.owner.translatedText.text);
        assertEquals("zh-cn", plain.owner.translatedToLanguage);

        assertTrue(rich.owner.translated);
        assertTrue(richCoordinator.hasActiveTranslation(rich.owner));
        assertEquals("[zh-CN] Heading", richCoordinator.getCachedTranslation(
                rich.owner.rich_message, 1001L, TranslationProviderId.GOOGLE, "", true, "zh-cn", "Heading"));
        assertEquals("[zh-CN] Paragraph", richCoordinator.getCachedTranslation(
                rich.owner.rich_message, 1001L, TranslationProviderId.GOOGLE, "", true, "zh-cn", "Paragraph"));
        assertEquals(3, engineCalls.get());

        // Clicking Translate again when all items are translated hides translations cleanly.
        List<TranslationTaskHandle> hideHandles = controller.translateMessages(
                host, Locale.SIMPLIFIED_CHINESE, TranslationProviderId.AUTO, Arrays.asList(plain, rich)
        );
        assertTrue(hideHandles.isEmpty());
        assertFalse(plain.owner.translated);
        assertNull(plain.owner.translatedMessage);
        assertFalse(rich.owner.translated);
        assertFalse(richCoordinator.hasActiveTranslation(rich.owner));
        assertEquals(3, engineCalls.get());

        // Clicking Translate again with AUTO re-applies cached translations without any new network calls!
        List<TranslationTaskHandle> cachedHandles = controller.translateMessages(
                host, Locale.SIMPLIFIED_CHINESE, TranslationProviderId.AUTO, Arrays.asList(plain, rich)
        );
        assertTrue(cachedHandles.isEmpty());
        assertTrue(plain.owner.translated);
        assertTrue(rich.owner.translated);
        assertEquals(3, engineCalls.get());
    }

    @Test
    public void partialBatchFailureCommitsSuccessRollsBackFailedAndRetriesOnlyFailed() {
        AtomicInteger failCount = new AtomicInteger(1);
        MessageTranslationController controller = createController(req -> {
            if ("Boom".equals(req.getText()) && failCount.getAndDecrement() > 0) {
                throw TranslationException.networkError("Temporary failure", null);
            }
            return new TranslationResult("OK:" + req.getText(), null, TranslationProviderId.GOOGLE);
        });

        FakeMessage okMsg = FakeMessage.plain(-100L, 10, "Good");
        FakeMessage failMsg = FakeMessage.plain(-100L, 11, "Boom");
        FakeHost host = new FakeHost(0, 1001L, -100L, "chat:0:2");

        controller.translateMessages(host, Locale.ENGLISH, TranslationProviderId.AUTO, Arrays.asList(okMsg, failMsg));
        drainAll();

        assertTrue(okMsg.owner.translated);
        assertEquals("OK:Good", okMsg.owner.translatedText.text);
        assertFalse(failMsg.owner.translated);
        assertFalse(host.isTranslating(failMsg));
        assertEquals(1, host.failures.size());
        assertEquals(failMsg, host.failures.get(0).message);

        // Retry only the failed message.
        host.failures.get(0).retryAction.run();
        drainAll();

        assertTrue(failMsg.owner.translated);
        assertEquals("OK:Boom", failMsg.owner.translatedText.text);
    }

    @Test
    public void switchingTargetLanguageInvalidatesPreviousLanguageAndTranslatesAnew() {
        MessageTranslationController controller = createController(req ->
                new TranslationResult(req.getTargetLanguage() + ":" + req.getText(), null, TranslationProviderId.GOOGLE));

        FakeMessage msg = FakeMessage.plain(-100L, 20, "Bonjour");
        FakeHost host = new FakeHost(0, 1001L, -100L, "chat:0:3");

        controller.translateMessages(host, Locale.ENGLISH, TranslationProviderId.AUTO, Collections.singletonList(msg));
        drainAll();
        assertEquals("en:Bonjour", msg.owner.translatedText.text);
        assertEquals("en", msg.owner.translatedToLanguage);

        // Hide first (simulating switching language after viewing original or explicit language select while untranslated).
        msg.owner.translated = false;
        controller.translateMessages(host, Locale.JAPANESE, TranslationProviderId.AUTO, Collections.singletonList(msg));
        drainAll();
        assertTrue(msg.owner.translated);
        assertEquals("ja:Bonjour", msg.owner.translatedText.text);
        assertEquals("ja", msg.owner.translatedToLanguage);
    }

    @Test
    public void postEditStalenessDropsInFlightResultWithoutOverwritingEditedMessage() {
        MessageTranslationController controller = createController(req ->
                new TranslationResult("STALE_TRANSLATION", null, TranslationProviderId.GOOGLE));

        FakeMessage msg = FakeMessage.plain(-100L, 30, "Original v1");
        msg.owner.edit_date = 100;
        FakeHost host = new FakeHost(0, 1001L, -100L, "chat:0:4");

        controller.translateMessages(host, Locale.ENGLISH, TranslationProviderId.AUTO, Collections.singletonList(msg));
        workerQueue.runAll();

        // User/peer edits the message before UI delivery runs!
        msg.owner.message = "Edited v2";
        msg.owner.edit_date = 200;

        uiQueue.runAll();

        assertFalse("Stale translation must not mark edited message as translated", msg.owner.translated);
        assertNull("Stale translation must not overwrite translatedText", msg.owner.translatedText);
        assertFalse(host.isTranslating(msg));
        assertTrue("Host should refresh cell after dropping stale result", host.resetCount.get() >= 1);
    }

    @Test
    public void duplicateClickWhileTranslatingDoesNotSubmitDuplicateWork() {
        AtomicInteger calls = new AtomicInteger();
        MessageTranslationController controller = createController(req -> {
            calls.incrementAndGet();
            return new TranslationResult("T:" + req.getText(), null, TranslationProviderId.GOOGLE);
        });

        FakeMessage msg = FakeMessage.plain(-100L, 40, "Hello");
        FakeHost host = new FakeHost(0, 1001L, -100L, "chat:0:5");

        List<TranslationTaskHandle> first = controller.translateMessages(
                host, Locale.ENGLISH, TranslationProviderId.AUTO, Collections.singletonList(msg)
        );
        List<TranslationTaskHandle> second = controller.translateMessages(
                host, Locale.ENGLISH, TranslationProviderId.AUTO, Collections.singletonList(msg)
        );

        assertEquals(1, first.size());
        assertTrue("Second click while translating must be ignored", second.isEmpty());

        drainAll();
        assertEquals(1, calls.get());
        assertTrue(msg.owner.translated);
    }

    @Test
    public void scopeCancellationDetachedHostAndLogoutDropInFlightResults() {
        MessageTranslationController controller = createController(req ->
                new TranslationResult("SHOULD_NOT_COMMIT", null, TranslationProviderId.GOOGLE));

        // 1) Scope cancellation (ChatActivity.onFragmentDestroy)
        FakeMessage msg1 = FakeMessage.plain(-100L, 50, "Scope test");
        FakeHost host1 = new FakeHost(0, 1001L, -100L, "chat:0:scope-a");
        controller.translateMessages(host1, Locale.ENGLISH, TranslationProviderId.AUTO, Collections.singletonList(msg1));
        assertEquals(1, dispatcher.cancelScope("chat:0:scope-a"));
        drainAll();
        assertFalse(msg1.owner.translated);
        assertFalse(host1.isTranslating(msg1));

        // 2) Detached host when UI callback arrives
        FakeMessage msg2 = FakeMessage.plain(-100L, 51, "Detach test");
        FakeHost host2 = new FakeHost(0, 1001L, -100L, "chat:0:scope-b");
        controller.translateMessages(host2, Locale.ENGLISH, TranslationProviderId.AUTO, Collections.singletonList(msg2));
        workerQueue.runAll();
        host2.attached = false;
        uiQueue.runAll();
        assertFalse(msg2.owner.translated);
        assertFalse(host2.isTranslating(msg2));

        // 3) Account logout / slot reuse before UI delivery
        FakeMessage msg3 = FakeMessage.plain(-100L, 52, "Logout test");
        FakeHost host3 = new FakeHost(0, 1001L, -100L, "chat:0:scope-c");
        controller.translateMessages(host3, Locale.ENGLISH, TranslationProviderId.AUTO, Collections.singletonList(msg3));
        workerQueue.runAll();
        activeAccountUserId.set(2002L); // Slot 0 now belongs to a different account!
        uiQueue.runAll();
        assertFalse("Result from logged-out account must never commit to new account", msg3.owner.translated);
        assertFalse(host3.isTranslating(msg3));
    }

    @Test
    public void richMessageLlmFallbackAttributesCacheHonestlyToGoogle() {
        LlmProviderConfig fakeSession = new LlmProviderConfig(
                LlmPresetRegistry.OPENAI,
                "https://api.openai.com/v1",
                "sk-test",
                "gpt-4o-mini",
                0.3f,
                "",
                "",
                false,
                0
        );
        // Simulate LLM engine returning a GOOGLE-attributed fallback result.
        MessageTranslationController controller = new MessageTranslationController(
                new ChiyoTranslator(
                        providerId -> new SimpleEngine(providerId, req ->
                                new TranslationResult("FB:" + req.getText(), null, TranslationProviderId.GOOGLE)),
                        EntityTranslationCodec.getDefault(),
                        dispatcher
                ),
                richCoordinator,
                () -> fakeSession,
                Runnable::run,
                5
        );

        FakeMessage rich = FakeMessage.rich(-100L, 60, "Alpha", "Beta");
        FakeHost host = new FakeHost(0, 1001L, -100L, "chat:0:llm-fb");
        controller.translateMessages(host, Locale.ENGLISH, TranslationProviderId.LLM, Collections.singletonList(rich));
        drainAll();

        assertTrue(rich.owner.translated);
        assertEquals("Fallback cache must be attributed to GOOGLE, not LLM",
                TranslationProviderId.GOOGLE, richCoordinator.getTranslatedProvider(rich.owner));
        assertEquals("FB:Alpha", richCoordinator.getCachedTranslation(
                rich.owner.rich_message, 1001L, TranslationProviderId.GOOGLE, "", false, "en", "Alpha"));
    }

    @Test
    public void richSegmentProviderCancellationPropagatesToParentAndSiblingWithoutHanging() throws Exception {
        ExecutorService workerPool = Executors.newFixedThreadPool(2);
        ExecutorService segmentPool = Executors.newFixedThreadPool(2);
        try {
            // 1) One segment succeeds, second throws TranslationException.cancelled() -> parent completes promptly!
            CountDownLatch parentFinished = new CountDownLatch(1);
            TranslationDispatcher asyncDispatcher = new TranslationDispatcher(
                    workerPool,
                    runnable -> {
                        runnable.run();
                        parentFinished.countDown();
                    },
                    (delay, action) -> () -> {},
                    slot -> 1001L
            );
            AtomicInteger calls = new AtomicInteger();
            MessageTranslationController controller = new MessageTranslationController(
                    new ChiyoTranslator(
                            providerId -> new SimpleEngine(providerId, req -> {
                                calls.incrementAndGet();
                                if ("Second".equals(req.getText())) {
                                    throw TranslationException.cancelled();
                                }
                                return new TranslationResult("OK:" + req.getText(), null, providerId);
                            }),
                            EntityTranslationCodec.getDefault(),
                            asyncDispatcher
                    ),
                    richCoordinator,
                    () -> null,
                    segmentPool,
                    5
            );

            FakeMessage rich = FakeMessage.rich(-100L, 70, "First", "Second");
            FakeHost host = new FakeHost(0, 1001L, -100L, "chat:0:rich-cancel");
            List<TranslationTaskHandle> handles = controller.translateMessages(
                    host, Locale.ENGLISH, TranslationProviderId.GOOGLE, Collections.singletonList(rich)
            );
            assertEquals(1, handles.size());

            assertTrue("Parent task must finish promptly when a segment throws cancelled()",
                    parentFinished.await(5, TimeUnit.SECONDS));
            assertTrue("Parent task handle must transition to cancelled", handles.get(0).isCancelled());
            assertFalse(rich.owner.translated);
            assertFalse(host.isTranslating(rich));
            assertEquals(0, host.failures.size());

            // 2) Sibling blocked in flight gets its token cancelled immediately when peer throws cancelled()
            CountDownLatch siblingEntered = new CountDownLatch(1);
            CountDownLatch siblingTokenCancelled = new CountDownLatch(1);
            CountDownLatch parent2Finished = new CountDownLatch(1);
            TranslationDispatcher asyncDispatcher2 = new TranslationDispatcher(
                    workerPool,
                    runnable -> {
                        runnable.run();
                        parent2Finished.countDown();
                    },
                    (delay, action) -> () -> {},
                    slot -> 1001L
            );
            MessageTranslationController controller2 = new MessageTranslationController(
                    new ChiyoTranslator(
                            providerId -> new SimpleEngine(providerId, req -> {
                                if ("Blocked".equals(req.getText())) {
                                    req.getCancellationToken().registerOnCancel(siblingTokenCancelled::countDown);
                                    siblingEntered.countDown();
                                    try {
                                        siblingTokenCancelled.await(5, TimeUnit.SECONDS);
                                    } catch (InterruptedException ignored) {
                                        Thread.currentThread().interrupt();
                                    }
                                    throw TranslationException.cancelled();
                                }
                                try {
                                    siblingEntered.await(5, TimeUnit.SECONDS);
                                } catch (InterruptedException ignored) {
                                    Thread.currentThread().interrupt();
                                }
                                throw TranslationException.cancelled();
                            }),
                            EntityTranslationCodec.getDefault(),
                            asyncDispatcher2
                    ),
                    richCoordinator,
                    () -> null,
                    segmentPool,
                    5
            );

            FakeMessage rich2 = FakeMessage.rich(-100L, 71, "Blocked", "TriggerCancel");
            FakeHost host2 = new FakeHost(0, 1001L, -100L, "chat:0:rich-cancel-2");
            List<TranslationTaskHandle> handles2 = controller2.translateMessages(
                    host2, Locale.ENGLISH, TranslationProviderId.GOOGLE, Collections.singletonList(rich2)
            );
            assertTrue("Sibling segment token must be cancelled when peer throws cancelled()",
                    siblingTokenCancelled.await(5, TimeUnit.SECONDS));
            assertTrue("Parent task must complete promptly", parent2Finished.await(5, TimeUnit.SECONDS));
            assertTrue(handles2.get(0).isCancelled());
            assertFalse(host2.isTranslating(rich2));
        } finally {
            workerPool.shutdownNow();
            segmentPool.shutdownNow();
        }
    }

    @Test
    public void queuedMessageTranslationPinsProviderAndLlmSessionBeforeWorkersExecute() {
        List<Integer> observedProviders = new ArrayList<>();
        List<LlmProviderConfig> observedSessions = new ArrayList<>();

        LlmProviderConfig initialLlm = new LlmProviderConfig(
                LlmPresetRegistry.OPENAI,
                "https://api.openai.com/v1",
                "sk-initial",
                "gpt-4o-mini",
                0.2f,
                "",
                "",
                false,
                0
        );
        LlmProviderConfig laterLlm = new LlmProviderConfig(
                LlmPresetRegistry.DEEPSEEK,
                "https://api.deepseek.com/v1",
                "sk-later",
                "deepseek-chat",
                0.2f,
                "",
                "",
                false,
                0
        );
        AtomicReference<LlmProviderConfig> activeSession = new AtomicReference<>(initialLlm);

        MessageTranslationController controller = new MessageTranslationController(
                new ChiyoTranslator(
                        providerId -> new SimpleEngine(providerId, req -> {
                            observedProviders.add(providerId);
                            observedSessions.add(req.getTaskContext().getPinnedLlmSession());
                            return new TranslationResult("P" + providerId + ":" + req.getText(), null, providerId);
                        }),
                        EntityTranslationCodec.getDefault(),
                        dispatcher,
                        activeSession::get
                ),
                richCoordinator,
                activeSession::get,
                Runnable::run,
                5
        );

        // 1) Submit AUTO while default is GOOGLE, then switch to YANDEX before workerQueue drains
        TranslatorConfig.setDefaultProvider(TranslationProviderId.GOOGLE);
        FakeMessage plain = FakeMessage.plain(-100L, 80, "Queued text");
        FakeHost host = new FakeHost(0, 1001L, -100L, "chat:0:pin-1");
        controller.translateMessages(host, Locale.ENGLISH, TranslationProviderId.AUTO, Collections.singletonList(plain));

        TranslatorConfig.setDefaultProvider(TranslationProviderId.YANDEX);
        drainAll();

        assertEquals(Collections.singletonList(TranslationProviderId.GOOGLE), observedProviders);
        assertTrue(plain.owner.translated);
        assertEquals("P" + TranslationProviderId.GOOGLE + ":Queued text", plain.owner.translatedText.text);

        // 2) Submit AUTO while default is LLM, then swap both default provider and LLM config before worker runs
        observedProviders.clear();
        observedSessions.clear();
        TranslatorConfig.setDefaultProvider(TranslationProviderId.LLM);
        FakeMessage llmMsg = FakeMessage.plain(-100L, 81, "Queued LLM text");
        controller.translateMessages(host, Locale.ENGLISH, TranslationProviderId.AUTO, Collections.singletonList(llmMsg));

        activeSession.set(laterLlm);
        TranslatorConfig.setDefaultProvider(TranslationProviderId.MICROSOFT);
        drainAll();

        assertEquals(Collections.singletonList(TranslationProviderId.LLM), observedProviders);
        assertEquals("Queued LLM message must use submission-time session snapshot",
                Collections.singletonList(initialLlm), observedSessions);
    }

    @Test
    public void replacedDeletedOrCrossDialogMessageInstancesDropStaleResultWithoutPersisting() {
        MessageTranslationController controller = createController(req ->
                new TranslationResult("STALE:" + req.getText(), null, TranslationProviderId.GOOGLE));

        // 1) Baseline happy path persists once when message identity and content stay intact
        FakeMessage intact = FakeMessage.plain(-100L, 90, "Hello intact");
        FakeHost intactHost = new FakeHost(0, 1001L, -100L, "chat:0:live-ok");
        intactHost.persistEnabled = true;
        controller.translateMessages(intactHost, Locale.ENGLISH, TranslationProviderId.AUTO, Collections.singletonList(intact));
        drainAll();
        assertTrue(intact.owner.translated);
        assertEquals("STALE:Hello intact", intact.owner.translatedText.text);
        assertEquals(1, intactHost.persistCount.get());

        // 2) Telegram Core replaces edited message with a BRAND-NEW MessageObject instance while
        //    leaving the old instance's messageOwner untouched!
        FakeMessage oldInstance = FakeMessage.plain(-100L, 91, "Original text");
        FakeHost replaceHost = new FakeHost(0, 1001L, -100L, "chat:0:live-replace");
        replaceHost.persistEnabled = true;
        controller.translateMessages(replaceHost, Locale.ENGLISH, TranslationProviderId.AUTO, Collections.singletonList(oldInstance));
        workerQueue.runAll();

        // Simulate ChatActivity.messagesDict[loadIndex].put(old.getId(), newMessageObject)
        FakeMessage editedReplacement = FakeMessage.plain(-100L, 91, "Edited text in new object");
        editedReplacement.owner.edit_date = 500;
        replaceHost.replaceLiveMessage(editedReplacement);

        uiQueue.runAll();
        assertFalse("Old replaced message must not be marked translated", oldInstance.owner.translated);
        assertNull("Old replaced message must not receive stale translation", oldInstance.owner.translatedText);
        assertFalse("New edited replacement must not be corrupted", editedReplacement.owner.translated);
        assertNull("New edited replacement must not receive stale translation", editedReplacement.owner.translatedText);
        assertEquals("Replaced message MUST NOT persist stale custom params to MessagesStorage",
                0, replaceHost.persistCount.get());
        assertFalse(replaceHost.isTranslating(oldInstance));

        // 3) Message deleted while in flight (findCurrentMessage returns null)
        FakeMessage deletedMsg = FakeMessage.plain(-100L, 92, "Soon deleted");
        FakeHost deleteHost = new FakeHost(0, 1001L, -100L, "chat:0:live-delete");
        deleteHost.persistEnabled = true;
        controller.translateMessages(deleteHost, Locale.ENGLISH, TranslationProviderId.AUTO, Collections.singletonList(deletedMsg));
        workerQueue.runAll();
        deleteHost.deleteLiveMessage(-100L, 92);

        uiQueue.runAll();
        assertFalse("Deleted message must not be marked translated", deletedMsg.owner.translated);
        assertNull(deletedMsg.owner.translatedText);
        assertEquals("Deleted message MUST NOT persist to MessagesStorage", 0, deleteHost.persistCount.get());
        assertFalse(deleteHost.isTranslating(deletedMsg));

        // 4) Original dialog message removed and another dialog holds the same messageId
        FakeMessage origDialogMsg = FakeMessage.plain(-100L, 93, "Chat A text");
        FakeMessage otherDialogMsg = FakeMessage.plain(-200L, 93, "Chat B text");
        FakeHost crossDialogHost = new FakeHost(0, 1001L, -100L, "chat:0:live-cross");
        crossDialogHost.persistEnabled = true;
        controller.translateMessages(crossDialogHost, Locale.ENGLISH, TranslationProviderId.AUTO, Collections.singletonList(origDialogMsg));
        workerQueue.runAll();
        crossDialogHost.deleteLiveMessage(-100L, 93);
        crossDialogHost.forceLookupResult = otherDialogMsg; // Simulate even a misbehaving dict returning wrong dialogId

        uiQueue.runAll();
        assertFalse(origDialogMsg.owner.translated);
        assertFalse(otherDialogMsg.owner.translated);
        assertNull(otherDialogMsg.owner.translatedText);
        assertEquals(0, crossDialogHost.persistCount.get());
    }

    @Test
    public void richSegmentRunnerPreservesFirstBusinessErrorOverSiblingCancelAndHonorsCancelFirstOrder() throws Exception {
        ExecutorService workerPool = Executors.newFixedThreadPool(2);
        ExecutorService segmentPool = Executors.newFixedThreadPool(2);
        try {
            // Order A: Segment 1 throws HTTP 400 FIRST while Segment 2 blocks on subToken and
            // reacts with TranslationException.cancelled() -> MUST preserve HTTP 400 + retry UI
            // and MUST NOT mark parent handle cancelled!
            CountDownLatch siblingWaiting = new CountDownLatch(1);
            CountDownLatch siblingCancelled = new CountDownLatch(1);
            CountDownLatch uiDoneA = new CountDownLatch(1);
            TranslationDispatcher asyncDispA = new TranslationDispatcher(
                    workerPool,
                    r -> {
                        r.run();
                        uiDoneA.countDown();
                    },
                    (d, a) -> () -> {},
                    slot -> 1001L
            );
            MessageTranslationController controllerA = new MessageTranslationController(
                    new ChiyoTranslator(
                            providerId -> new SimpleEngine(providerId, req -> {
                                if ("Sibling".equals(req.getText())) {
                                    req.getCancellationToken().registerOnCancel(siblingCancelled::countDown);
                                    siblingWaiting.countDown();
                                    try {
                                        siblingCancelled.await(5, TimeUnit.SECONDS);
                                    } catch (InterruptedException ignored) {
                                        Thread.currentThread().interrupt();
                                    }
                                    throw TranslationException.cancelled();
                                }
                                try {
                                    siblingWaiting.await(5, TimeUnit.SECONDS);
                                } catch (InterruptedException ignored) {
                                    Thread.currentThread().interrupt();
                                }
                                throw TranslationException.clientError("HTTP 400 Bad Request", 400);
                            }),
                            EntityTranslationCodec.getDefault(),
                            asyncDispA
                    ),
                    richCoordinator,
                    () -> null,
                    segmentPool,
                    5
            );
            FakeMessage richA = FakeMessage.rich(-100L, 95, "Sibling", "BadRequestSeg");
            FakeHost hostA = new FakeHost(0, 1001L, -100L, "chat:0:r2-fail-first");
            List<TranslationTaskHandle> handlesA = controllerA.translateMessages(
                    hostA, Locale.ENGLISH, TranslationProviderId.GOOGLE, Collections.singletonList(richA));
            assertEquals(1, handlesA.size());
            assertTrue("Sibling must be cancelled promptly after HTTP 400",
                    siblingCancelled.await(5, TimeUnit.SECONDS));
            assertTrue("UI failure callback must run promptly", uiDoneA.await(5, TimeUnit.SECONDS));
            assertEquals("Parent handle must end FAILED, not CANCELLED",
                    TranslationTaskHandle.State.FAILED, handlesA.get(0).getState());
            assertFalse("Parent handle must not be marked cancelled", handlesA.get(0).isCancelled());
            assertEquals("Real HTTP 400 must be surfaced with retry action", 1, hostA.failures.size());
            assertTrue(hostA.failures.get(0).error.contains("HTTP 400"));
            assertNotNull(hostA.failures.get(0).retryAction);

            // Order B: Segment 1 throws provider-initiated CANCELLED FIRST while Segment 2 throws
            // HTTP 400 afterward -> MUST terminate silently as CANCELLED (0 failure dialogs)!
            CountDownLatch errSegWaiting = new CountDownLatch(1);
            CountDownLatch cancelDone = new CountDownLatch(1);
            CountDownLatch uiDoneB = new CountDownLatch(1);
            TranslationDispatcher asyncDispB = new TranslationDispatcher(
                    workerPool,
                    r -> {
                        r.run();
                        uiDoneB.countDown();
                    },
                    (d, a) -> () -> {},
                    slot -> 1001L
            );
            MessageTranslationController controllerB = new MessageTranslationController(
                    new ChiyoTranslator(
                            providerId -> new SimpleEngine(providerId, req -> {
                                if ("LaterError".equals(req.getText())) {
                                    errSegWaiting.countDown();
                                    try {
                                        cancelDone.await(5, TimeUnit.SECONDS);
                                    } catch (InterruptedException ignored) {
                                        Thread.currentThread().interrupt();
                                    }
                                    throw TranslationException.clientError("HTTP 400 after cancel", 400);
                                }
                                try {
                                    errSegWaiting.await(5, TimeUnit.SECONDS);
                                } catch (InterruptedException ignored) {
                                    Thread.currentThread().interrupt();
                                }
                                req.getCancellationToken().registerOnCancel(cancelDone::countDown);
                                throw TranslationException.cancelled();
                            }),
                            EntityTranslationCodec.getDefault(),
                            asyncDispB
                    ),
                    richCoordinator,
                    () -> null,
                    segmentPool,
                    5
            );
            FakeMessage richB = FakeMessage.rich(-100L, 96, "LaterError", "CancelFirst");
            FakeHost hostB = new FakeHost(0, 1001L, -100L, "chat:0:r2-cancel-first");
            List<TranslationTaskHandle> handlesB = controllerB.translateMessages(
                    hostB, Locale.ENGLISH, TranslationProviderId.GOOGLE, Collections.singletonList(richB));
            assertTrue("Cancel-first batch must settle promptly", uiDoneB.await(5, TimeUnit.SECONDS));
            assertEquals(TranslationTaskHandle.State.CANCELLED, handlesB.get(0).getState());
            assertTrue(handlesB.get(0).isCancelled());
            assertEquals("Cancel-first must end silently with 0 failure dialogs", 0, hostB.failures.size());
        } finally {
            workerPool.shutdownNow();
            segmentPool.shutdownNow();
        }
    }

    @Test
    public void eightHungTelegramManualAndBlockingTasksDoNotBlockFastOtherProviderOrPollAndCancelRpcs() throws Exception {
        ThreadPoolExecutor asyncPool = TranslationDispatcher.createNamedBoundedPool("r3-async-", 4, 8, 64);
        ThreadPoolExecutor blockingPool = TranslationDispatcher.createNamedBoundedPool("r3-sync-", 4, 8, 64);
        ExecutorService segPool = Executors.newFixedThreadPool(4);
        try {
            TranslationDispatcher isolatedDisp = new TranslationDispatcher(
                    asyncPool, blockingPool, Runnable::run, (d, a) -> () -> {}, slot -> 1001L
            );

            AtomicInteger nextReqId = new AtomicInteger(1);
            CountDownLatch eightRpcsSent = new CountDownLatch(8);
            List<Integer> cancelledReqIds = new CopyOnWriteArrayList<>();
            TelegramTranslationProvider hungTelegramProvider = new TelegramTranslationProvider(
                    new TelegramTranslationProvider.TelegramTranslateRpc() {
                        @Override
                        public int sendTranslateRequest(int accountSlot, String text, String targetLang, RpcCallback callback) {
                            int id = nextReqId.getAndIncrement();
                            eightRpcsSent.countDown();
                            return id; // Never invokes callback — simulates hung Telegram RPC!
                        }

                        @Override
                        public void cancelRequest(int accountSlot, int reqId) {
                            cancelledReqIds.add(reqId);
                        }
                    },
                    new TelegramTranslationProvider.AccountResolver() {
                        @Override
                        public int getSelectedAccount() {
                            return 0;
                        }

                        @Override
                        public long getUserId(int accountSlot) {
                            return 1001L;
                        }
                    },
                    30_000L
            );

            TranslationEngine fastGoogle = new SimpleEngine(TranslationProviderId.GOOGLE, req ->
                    new TranslationResult("FAST:" + req.getText(), "en", TranslationProviderId.GOOGLE));

            ChiyoTranslator translator = new ChiyoTranslator(
                    id -> id == TranslationProviderId.TELEGRAM ? hungTelegramProvider : fastGoogle,
                    EntityTranslationCodec.getDefault(),
                    isolatedDisp
            );
            MessageTranslationController controller = new MessageTranslationController(
                    translator, richCoordinator, () -> null, segPool, 8
            );

            // Launch 8 hung Telegram tasks: 4 manual plain messages (non-blocking async!) + 4 rich
            // messages (occupying all 4 core threads of blockingPool!).
            FakeHost tgHost = new FakeHost(0, 1001L, -100L, "chat:0:r3-tg");
            List<FakeMessage> tgMessages = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                tgMessages.add(FakeMessage.plain(-100L, 200 + i, "Hung plain " + i));
                tgMessages.add(FakeMessage.rich(-100L, 300 + i, "Hung rich " + i));
            }
            List<TranslationTaskHandle> tgHandles = controller.translateMessages(
                    tgHost, Locale.ENGLISH, TranslationProviderId.TELEGRAM, tgMessages
            );
            assertEquals(8, tgHandles.size());
            assertTrue("All 8 hung Telegram RPCs must be dispatched promptly",
                    eightRpcsSent.await(5, TimeUnit.SECONDS));

            // Immediately translate a manual plain message AND a poll on Google -> MUST complete fast!
            CountDownLatch fastMsgDone = new CountDownLatch(1);
            FakeHost googleHost = new FakeHost(0, 1001L, -200L, "chat:0:r3-google") {
                @Override
                public void notifyMessageTranslated(FakeMessage message, boolean summarizedOpen) {
                    fastMsgDone.countDown();
                }

                @Override
                public void resetMessageContent(FakeMessage message) {
                    super.resetMessageContent(message);
                    if (message.owner.translated) {
                        fastMsgDone.countDown();
                    }
                }
            };
            FakeMessage urgentMsg = FakeMessage.plain(-200L, 401, "Urgent Google msg");
            controller.translateMessages(googleHost, Locale.ENGLISH, TranslationProviderId.GOOGLE,
                    Collections.singletonList(urgentMsg));
            assertTrue("Fast Google manual message must not be starved by 8 hung Telegram RPCs",
                    fastMsgDone.await(2, TimeUnit.SECONDS));
            assertEquals("FAST:Urgent Google msg", urgentMsg.owner.translatedText.text);

            org.telegram.messenger.TranslateController.PollText poll =
                    new org.telegram.messenger.TranslateController.PollText();
            poll.question = new TLRPC.TL_textWithEntities();
            poll.question.text = "Fast poll?";
            CountDownLatch pollDone = new CountDownLatch(1);
            AtomicReference<String> pollQ = new AtomicReference<>();
            translator.translatePoll(
                    Locale.ENGLISH,
                    poll,
                    TranslationTaskContext.builder()
                            .account(0, 1001L)
                            .resolvedProviderId(TranslationProviderId.GOOGLE)
                            .build(),
                    new ChiyoTranslator.PollCallback() {
                        @Override
                        public void onSuccess(org.telegram.messenger.TranslateController.PollText pollText) {
                            pollQ.set(pollText.question.text);
                            pollDone.countDown();
                        }

                        @Override
                        public void onFailed(boolean unsupported, String message) {
                        }
                    }
            );
            assertTrue("Async poll translation must not be starved by 8 hung Telegram RPCs",
                    pollDone.await(2, TimeUnit.SECONDS));
            assertEquals("FAST:Fast poll?", pollQ.get());

            // Cancelling the Telegram scope must cancel all 8 underlying RPCs cleanly!
            assertEquals(8, isolatedDisp.cancelScope("chat:0:r3-tg"));
            assertEquals("All 8 hung Telegram RPCs must receive cancelRequest", 8, cancelledReqIds.size());
            assertEquals(0, isolatedDisp.getActiveTaskCount());
        } finally {
            asyncPool.shutdownNow();
            blockingPool.shutdownNow();
            segPool.shutdownNow();
        }
    }

    @Test
    public void longRichMessagesExceedingBoundedPoolCapacitySucceedAndHandleConcurrentBatchesCancelAndRecovery() throws Exception {
        // Use the EXACT production default bounded pool sizing (4 core / 8 max / 64 queue = 72 capacity)!
        ThreadPoolExecutor asyncPool = TranslationDispatcher.createNamedBoundedPool("rich-default-async-", 4, 8, 64);
        ThreadPoolExecutor blockingPool = TranslationDispatcher.createNamedBoundedPool("rich-default-sync-", 4, 8, 64);
        ThreadPoolExecutor defaultSizedRichPool = TranslationDispatcher.createNamedBoundedPool("rich-default-seg-", 4, 8, 64);
        try {
            TranslationDispatcher poolDispatcher = new TranslationDispatcher(
                    asyncPool, blockingPool, Runnable::run, (d, a) -> () -> {}, slot -> 1001L
            );
            AtomicInteger currentInFlight = new AtomicInteger(0);
            AtomicInteger maxInFlight = new AtomicInteger(0);
            AtomicBoolean failSegment15 = new AtomicBoolean(false);
            AtomicReference<CountDownLatch> pauseEntered = new AtomicReference<>();
            AtomicReference<CountDownLatch> pauseRelease = new AtomicReference<>();
            AtomicInteger engineCalls = new AtomicInteger(0);

            ChiyoTranslator translator = new ChiyoTranslator(
                    id -> new SimpleEngine(id, req -> {
                        engineCalls.incrementAndGet();
                        int active = currentInFlight.incrementAndGet();
                        maxInFlight.accumulateAndGet(active, Math::max);
                        try {
                            CountDownLatch entered = pauseEntered.get();
                            CountDownLatch release = pauseRelease.get();
                            if (entered != null && release != null) {
                                entered.countDown();
                                try {
                                    release.await(5, TimeUnit.SECONDS);
                                } catch (InterruptedException ie) {
                                    Thread.currentThread().interrupt();
                                    throw TranslationException.cancelled();
                                }
                                req.getCancellationToken().throwIfCancelled();
                            }
                            if (failSegment15.get() && req.getText().endsWith("#15")) {
                                throw TranslationException.clientError("HTTP 400 segment rejected", 400);
                            }
                            return new TranslationResult("TR:" + req.getText(), "en", id);
                        } finally {
                            currentInFlight.decrementAndGet();
                        }
                    }),
                    EntityTranslationCodec.getDefault(),
                    poolDispatcher
            );
            MessageTranslationController controller = new MessageTranslationController(
                    translator,
                    richCoordinator,
                    () -> null,
                    defaultSizedRichPool,
                    MessageTranslationController.DEFAULT_MAX_PARALLELISM
            );

            // 1) 72, 73, and 100 distinct uncached segments MUST ALL SUCCEED on the 4/8/64 bounded pool!
            int[] sizes = {72, 73, 100};
            for (int idx = 0; idx < sizes.length; idx++) {
                int count = sizes[idx];
                String[] paragraphs = new String[count];
                for (int i = 0; i < count; i++) {
                    paragraphs[i] = "Batch" + count + "Seg#" + i;
                }
                FakeMessage msg = FakeMessage.rich(-500L, 1000 + idx, paragraphs);
                CountDownLatch done = new CountDownLatch(1);
                FakeHost host = new FakeHost(0, 1001L, -500L, "chat:0:long-" + count) {
                    @Override
                    public void resetMessageContent(FakeMessage message) {
                        super.resetMessageContent(message);
                        if (message.owner.translated) {
                            done.countDown();
                        }
                    }
                };
                List<TranslationTaskHandle> handles = controller.translateMessages(
                        host, Locale.ENGLISH, TranslationProviderId.GOOGLE, Collections.singletonList(msg)
                );
                assertEquals(1, handles.size());
                assertTrue("Rich message with " + count + " segments must complete cleanly",
                        done.await(10, TimeUnit.SECONDS));
                assertEquals(TranslationTaskHandle.State.SUCCEEDED, handles.get(0).getState());
                assertEquals(0, host.failures.size());
                assertTrue(msg.owner.translated);
                assertTrue(richCoordinator.hasFullCache(
                        msg.owner.rich_message, 1001L, TranslationProviderId.GOOGLE, "", true, "en"));
                assertEquals("TR:Batch" + count + "Seg#" + (count - 1),
                        richCoordinator.getCachedTranslation(
                                msg.owner.rich_message, 1001L, TranslationProviderId.GOOGLE, "", true, "en",
                                "Batch" + count + "Seg#" + (count - 1)));
            }
            assertTrue("Single-batch segment parallelism must stay <= DEFAULT_MAX_PARALLELISM (5), was " + maxInFlight.get(),
                    maxInFlight.get() <= MessageTranslationController.DEFAULT_MAX_PARALLELISM);

            // 2) Two concurrent 80-segment rich messages on the SAME 4/8/64 pool MUST BOTH SUCCEED!
            String[] pA = new String[80];
            String[] pB = new String[80];
            for (int i = 0; i < 80; i++) {
                pA[i] = "ConcurrentA#" + i;
                pB[i] = "ConcurrentB#" + i;
            }
            FakeMessage msgA = FakeMessage.rich(-501L, 2001, pA);
            FakeMessage msgB = FakeMessage.rich(-501L, 2002, pB);
            CountDownLatch bothDone = new CountDownLatch(2);
            FakeHost concurrentHost = new FakeHost(0, 1001L, -501L, "chat:0:concurrent-80") {
                @Override
                public void resetMessageContent(FakeMessage message) {
                    super.resetMessageContent(message);
                    if (message.owner.translated) {
                        bothDone.countDown();
                    }
                }
            };
            List<TranslationTaskHandle> concurrentHandles = controller.translateMessages(
                    concurrentHost, Locale.ENGLISH, TranslationProviderId.GOOGLE, Arrays.asList(msgA, msgB)
            );
            assertEquals(2, concurrentHandles.size());
            assertTrue("Two concurrent 80-segment batches must both complete cleanly",
                    bothDone.await(10, TimeUnit.SECONDS));
            assertEquals(TranslationTaskHandle.State.SUCCEEDED, concurrentHandles.get(0).getState());
            assertEquals(TranslationTaskHandle.State.SUCCEEDED, concurrentHandles.get(1).getState());
            assertEquals(0, concurrentHost.failures.size());

            // 3) Cancel while 90-segment batch is in progress -> stops promptly without draining remaining segments!
            engineCalls.set(0);
            // ThreadPoolExecutor(core=4, max=8, queue=64) runs 4 workers on core threads and queues worker #5
            CountDownLatch workersActive = new CountDownLatch(4);
            CountDownLatch releaseCancelled = new CountDownLatch(1);
            pauseEntered.set(workersActive);
            pauseRelease.set(releaseCancelled);

            String[] pCancel = new String[90];
            for (int i = 0; i < 90; i++) {
                pCancel[i] = "CancelBatch#" + i;
            }
            FakeMessage msgCancel = FakeMessage.rich(-502L, 3001, pCancel);
            CountDownLatch cancelResetDone = new CountDownLatch(1);
            FakeHost cancelHost = new FakeHost(0, 1001L, -502L, "chat:0:cancel-90") {
                @Override
                public void resetMessageContent(FakeMessage message) {
                    super.resetMessageContent(message);
                    cancelResetDone.countDown();
                }
            };
            List<TranslationTaskHandle> cancelHandles = controller.translateMessages(
                    cancelHost, Locale.ENGLISH, TranslationProviderId.GOOGLE, Collections.singletonList(msgCancel)
            );
            assertTrue("Fixed worker pool should enter translate for first 5 segments",
                    workersActive.await(5, TimeUnit.SECONDS));
            cancelHandles.get(0).cancel();
            releaseCancelled.countDown();
            assertTrue("Cancelled 90-segment batch must settle promptly",
                    cancelResetDone.await(5, TimeUnit.SECONDS));
            assertEquals(TranslationTaskHandle.State.CANCELLED, cancelHandles.get(0).getState());
            assertEquals(0, cancelHost.failures.size());
            assertTrue("Cancelled batch should not process all 90 segments, processed=" + engineCalls.get(),
                    engineCalls.get() < 20);
            pauseEntered.set(null);
            pauseRelease.set(null);

            // 4) Mid-batch failure preserves real error AND subsequent 80-segment recovery batch succeeds!
            failSegment15.set(true);
            String[] pFail = new String[80];
            for (int i = 0; i < 80; i++) {
                pFail[i] = "FailRecover#" + i;
            }
            FakeMessage msgFail = FakeMessage.rich(-503L, 4001, pFail);
            CountDownLatch failedLatch = new CountDownLatch(1);
            CountDownLatch recoveredLatch = new CountDownLatch(1);
            FakeHost recoverHost = new FakeHost(0, 1001L, -503L, "chat:0:fail-recover") {
                @Override
                public void onTranslationFailed(FakeMessage message, boolean unsupported, String errorMessage, Runnable retryAction) {
                    super.onTranslationFailed(message, unsupported, errorMessage, retryAction);
                    failedLatch.countDown();
                }

                @Override
                public void resetMessageContent(FakeMessage message) {
                    super.resetMessageContent(message);
                    if (message.owner.translated) {
                        recoveredLatch.countDown();
                    }
                }
            };
            List<TranslationTaskHandle> failHandles = controller.translateMessages(
                    recoverHost, Locale.ENGLISH, TranslationProviderId.GOOGLE, Collections.singletonList(msgFail)
            );
            assertTrue("Failing 80-segment batch must surface failure promptly",
                    failedLatch.await(5, TimeUnit.SECONDS));
            assertEquals(TranslationTaskHandle.State.FAILED, failHandles.get(0).getState());
            assertEquals(1, recoverHost.failures.size());
            assertTrue(recoverHost.failures.get(0).error().contains("400"));
            assertFalse(msgFail.owner.translated);

            // Retry after fixing failure -> must recover and complete all 80 segments cleanly!
            failSegment15.set(false);
            recoverHost.failures.get(0).retryAction().run();
            assertTrue("Recovery 80-segment batch must complete cleanly",
                    recoveredLatch.await(10, TimeUnit.SECONDS));
            assertTrue(msgFail.owner.translated);
            assertEquals(0, poolDispatcher.getActiveTaskCount());
        } finally {
            asyncPool.shutdownNow();
            blockingPool.shutdownNow();
            defaultSizedRichPool.shutdownNow();
        }
    }

    @Test
    public void bulkPlainMessagesRespectMaxParallelismSlidingWindowAcrossSuccessErrorTimeoutAndCancel() throws Exception {
        // Use a 1-thread async dispatch pool so FIFO ordering is deterministic AND proving 20
        // bulk messages with 5 hung RPCs never block the async dispatch thread!
        ExecutorService singleAsyncPool = Executors.newSingleThreadExecutor();
        ThreadPoolExecutor blockingPool = TranslationDispatcher.createNamedBoundedPool("window-sync-", 2, 4, 32);
        try {
            TranslationDispatcher windowDispatcher = new TranslationDispatcher(
                    singleAsyncPool, blockingPool, Runnable::run, (d, a) -> () -> {}, slot -> 1001L
            );

            record SentRpc(int reqId, String text, TelegramTranslationProvider.TelegramTranslateRpc.RpcCallback callback) {
            }

            AtomicInteger nextReqId = new AtomicInteger(1);
            List<SentRpc> sentRpcs = new CopyOnWriteArrayList<>();
            List<Integer> cancelledReqIds = new CopyOnWriteArrayList<>();
            AtomicReference<CountDownLatch> sentTargetLatch = new AtomicReference<>(new CountDownLatch(5));

            TelegramTranslationProvider controlledTelegram = new TelegramTranslationProvider(
                    new TelegramTranslationProvider.TelegramTranslateRpc() {
                        @Override
                        public int sendTranslateRequest(int accountSlot, String text, String targetLang, RpcCallback callback) {
                            int id = nextReqId.getAndIncrement();
                            sentRpcs.add(new SentRpc(id, text, callback));
                            CountDownLatch latch = sentTargetLatch.get();
                            if (latch != null) {
                                latch.countDown();
                            }
                            return id;
                        }

                        @Override
                        public void cancelRequest(int accountSlot, int reqId) {
                            cancelledReqIds.add(reqId);
                        }
                    },
                    new TelegramTranslationProvider.AccountResolver() {
                        @Override
                        public int getSelectedAccount() {
                            return 0;
                        }

                        @Override
                        public long getUserId(int accountSlot) {
                            return 1001L;
                        }
                    },
                    30_000L
            );

            ChiyoTranslator translator = new ChiyoTranslator(
                    id -> controlledTelegram,
                    EntityTranslationCodec.getDefault(),
                    windowDispatcher
            );
            MessageTranslationController controller = new MessageTranslationController(
                    translator, richCoordinator, () -> null, Runnable::run, 5
            );

            FakeHost host = new FakeHost(0, 1001L, -888L, "chat:0:bulk-window");
            List<FakeMessage> batch = new ArrayList<>();
            for (int i = 1; i <= 20; i++) {
                batch.add(FakeMessage.plain(-888L, 500 + i, "BulkMsg#" + i));
            }

            List<TranslationTaskHandle> handles = controller.translateMessages(
                    host, Locale.ENGLISH, TranslationProviderId.TELEGRAM, batch
            );
            assertEquals(20, handles.size());
            assertTrue("Initial window must dispatch 5 RPCs", sentTargetLatch.get().await(5, TimeUnit.SECONDS));
            // Single-thread FIFO barrier proves all 20 async submissions ran without blocking!
            CountDownLatch dispatchBarrier = new CountDownLatch(1);
            singleAsyncPool.execute(dispatchBarrier::countDown);
            assertTrue("Single async dispatch thread must remain completely non-blocking",
                    dispatchBarrier.await(5, TimeUnit.SECONDS));
            assertEquals("Exactly maxParallelism=5 RPCs may be in flight initially", 5, sentRpcs.size());
            assertEquals("All 20 tasks must remain registered in dispatcher", 20, windowDispatcher.getActiveTaskCount());

            // 1) Complete RPC #1 -> strictly +1 slot advances (total sent = 6)
            CountDownLatch sixthSent = new CountDownLatch(1);
            sentTargetLatch.set(sixthSent);
            sentRpcs.get(0).callback().onSuccess("TR:BulkMsg#1");
            assertTrue("Success must reclaim slot and dispatch item #6", sixthSent.await(5, TimeUnit.SECONDS));
            assertEquals(6, sentRpcs.size());

            // 2) Fail RPC #2 with server error -> strictly +1 slot advances (total sent = 7)
            CountDownLatch seventhSent = new CountDownLatch(1);
            sentTargetLatch.set(seventhSent);
            sentRpcs.get(1).callback().onError(400, "BAD_REQUEST");
            assertTrue("Error must reclaim slot and dispatch item #7", seventhSent.await(5, TimeUnit.SECONDS));
            assertEquals(7, sentRpcs.size());

            // 3) Cancel a SINGLE active handle (#4) -> strictly +1 slot advances (total sent = 8)
            CountDownLatch eighthSent = new CountDownLatch(1);
            sentTargetLatch.set(eighthSent);
            handles.get(3).cancel();
            assertTrue("Single-handle cancel must reclaim slot and dispatch item #8", eighthSent.await(5, TimeUnit.SECONDS));
            assertEquals(8, sentRpcs.size());
            assertEquals("Cancelled single handle must cancel its underlying RPC", 1, cancelledReqIds.size());

            // 4) Cancel the entire chat scope -> queued items #9..#20 MUST NEVER dispatch,
            //    all 5 remaining active RPCs receive cancelRequest, and active tasks drop to 0!
            sentTargetLatch.set(null);
            windowDispatcher.cancelScope("chat:0:bulk-window");
            assertEquals("Scope cancel must not dispatch any remaining queued messages (#9..#20)",
                    8, sentRpcs.size());
            assertEquals("Active task count must return to 0 after scope cancel",
                    0, windowDispatcher.getActiveTaskCount());
            assertEquals("All 1 individual + 5 remaining in-flight RPCs must receive cancelRequest",
                    6, cancelledReqIds.size());

            // 5) Real TelegramTranslationProvider timeout reclaims sliding-window slot cleanly!
            List<SentRpc> timeoutRpcs = new CopyOnWriteArrayList<>();
            CountDownLatch sixthAfterTimeout = new CountDownLatch(1);
            AtomicInteger timeoutSeq = new AtomicInteger(100);
            TelegramTranslationProvider shortTimeoutTelegram = new TelegramTranslationProvider(
                    new TelegramTranslationProvider.TelegramTranslateRpc() {
                        @Override
                        public int sendTranslateRequest(int accountSlot, String text, String targetLang, RpcCallback callback) {
                            int id = timeoutSeq.getAndIncrement();
                            timeoutRpcs.add(new SentRpc(id, text, callback));
                            if ("TimeoutMsg#6".equals(text)) {
                                callback.onSuccess("TR:TimeoutMsg#6");
                                sixthAfterTimeout.countDown();
                            }
                            return id; // Items #1..#5 never reply -> hit 80ms provider timeout!
                        }

                        @Override
                        public void cancelRequest(int accountSlot, int reqId) {
                        }
                    },
                    new TelegramTranslationProvider.AccountResolver() {
                        @Override
                        public int getSelectedAccount() {
                            return 0;
                        }

                        @Override
                        public long getUserId(int accountSlot) {
                            return 1001L;
                        }
                    },
                    80L
            );
            ChiyoTranslator timeoutTranslator = new ChiyoTranslator(
                    id -> shortTimeoutTelegram,
                    EntityTranslationCodec.getDefault(),
                    windowDispatcher
            );
            MessageTranslationController timeoutController = new MessageTranslationController(
                    timeoutTranslator, richCoordinator, () -> null, Runnable::run, 5
            );
            FakeHost timeoutHost = new FakeHost(0, 1001L, -889L, "chat:0:timeout-window");
            List<FakeMessage> timeoutBatch = new ArrayList<>();
            for (int i = 1; i <= 6; i++) {
                timeoutBatch.add(FakeMessage.plain(-889L, 700 + i, "TimeoutMsg#" + i));
            }
            List<TranslationTaskHandle> timeoutHandles = timeoutController.translateMessages(
                    timeoutHost, Locale.ENGLISH, TranslationProviderId.TELEGRAM, timeoutBatch
            );
            assertTrue("Timeout on in-flight RPC must reclaim slot and dispatch item #6",
                    sixthAfterTimeout.await(5, TimeUnit.SECONDS));
            assertEquals("TR:TimeoutMsg#6", timeoutBatch.get(5).owner.translatedText.text);
            assertEquals(TranslationTaskHandle.State.SUCCEEDED, timeoutHandles.get(5).getState());
            windowDispatcher.cancelScope("chat:0:timeout-window");
            assertEquals(0, windowDispatcher.getActiveTaskCount());
        } finally {
            singleAsyncPool.shutdownNow();
            blockingPool.shutdownNow();
        }
    }

    @Test
    public void manualPollMessageTranslationCoversHappyPathToggleCancelAndFailureRetry() throws Exception {
        // 1) Happy path + toggle-to-hide + cached re-show
        AtomicInteger engineCalls = new AtomicInteger();
        MessageTranslationController controller = createController(req -> {
            engineCalls.incrementAndGet();
            return new TranslationResult("TR:" + req.getText(), "en", req.getTaskContext().getResolvedProviderId());
        });
        FakeHost host = new FakeHost(0, 1001L, -900L, "chat:0:poll-happy");
        FakeMessage pollMsg = FakeMessage.poll(-900L, 101, "Favorite cake?", "Fraisier", "Tiramisu", "Matcha");
        List<TranslationTaskHandle> handles = controller.translateMessages(
                host, Locale.ENGLISH, TranslationProviderId.AUTO, Collections.singletonList(pollMsg)
        );
        assertEquals(1, handles.size());
        drainAll();

        assertEquals(TranslationTaskHandle.State.SUCCEEDED, handles.get(0).getState());
        assertTrue(pollMsg.owner.translated);
        assertEquals("en", pollMsg.owner.translatedToLanguage);
        TLRPC.TL_messageMediaPoll mediaPoll = (TLRPC.TL_messageMediaPoll) pollMsg.owner.media;
        assertEquals("TR:Favorite cake?", mediaPoll.poll.translatedQuestion);
        assertEquals("TR:Fraisier", mediaPoll.poll.answers.get(0).translatedText);
        assertEquals("TR:Tiramisu", mediaPoll.poll.answers.get(1).translatedText);
        assertEquals("TR:Matcha", mediaPoll.poll.answers.get(2).translatedText);
        assertEquals(4, engineCalls.get());

        // Toggle-to-hide
        List<TranslationTaskHandle> hideHandles = controller.translateMessages(
                host, Locale.ENGLISH, TranslationProviderId.AUTO, Collections.singletonList(pollMsg)
        );
        assertTrue(hideHandles.isEmpty());
        assertFalse(pollMsg.owner.translated);

        // Re-translate with AUTO reuses cached poll translation with 0 additional engine calls
        List<TranslationTaskHandle> reuseHandles = controller.translateMessages(
                host, Locale.ENGLISH, TranslationProviderId.AUTO, Collections.singletonList(pollMsg)
        );
        assertTrue(reuseHandles.isEmpty());
        assertTrue(pollMsg.owner.translated);
        assertEquals(4, engineCalls.get());

        // 2) Failure mid-poll (answer #2 fails) -> rollback + retry succeeds!
        AtomicBoolean failAnswerTwo = new AtomicBoolean(true);
        MessageTranslationController failController = createController(req -> {
            if (failAnswerTwo.get() && "OptB".equals(req.getText())) {
                throw TranslationException.clientError("HTTP 400 poll answer error", 400);
            }
            return new TranslationResult("TR:" + req.getText(), "en", req.getTaskContext().getResolvedProviderId());
        });
        FakeHost failHost = new FakeHost(0, 1001L, -901L, "chat:0:poll-fail");
        FakeMessage failPoll = FakeMessage.poll(-901L, 102, "Pick one?", "OptA", "OptB");
        List<TranslationTaskHandle> failHandles = failController.translateMessages(
                failHost, Locale.ENGLISH, TranslationProviderId.GOOGLE, Collections.singletonList(failPoll)
        );
        drainAll();
        assertEquals(TranslationTaskHandle.State.FAILED, failHandles.get(0).getState());
        assertFalse(failPoll.owner.translated);
        assertEquals(1, failHost.failures.size());
        assertTrue(failHost.failures.get(0).error().contains("400"));

        failAnswerTwo.set(false);
        failHost.failures.get(0).retryAction().run();
        drainAll();
        assertTrue(failPoll.owner.translated);
        TLRPC.TL_messageMediaPoll recoveredPoll = (TLRPC.TL_messageMediaPoll) failPoll.owner.media;
        assertEquals("TR:Pick one?", recoveredPoll.poll.translatedQuestion);
        assertEquals("TR:OptA", recoveredPoll.poll.answers.get(0).translatedText);
        assertEquals("TR:OptB", recoveredPoll.poll.answers.get(1).translatedText);

        // 3) Mid-poll cancellation after question completes -> stops before answers & settles CANCELLED!
        ExecutorService pollWorker = Executors.newSingleThreadExecutor();
        try {
            TranslationDispatcher threadedDisp = new TranslationDispatcher(
                    pollWorker, Runnable::run, (d, a) -> () -> {}, slot -> 1001L
            );
            CountDownLatch questionStarted = new CountDownLatch(1);
            CountDownLatch releaseQuestion = new CountDownLatch(1);
            AtomicInteger pollStepCalls = new AtomicInteger();
            ChiyoTranslator cancelTranslator = new ChiyoTranslator(
                    id -> new SimpleEngine(id, req -> {
                        pollStepCalls.incrementAndGet();
                        if ("CancelQ?".equals(req.getText())) {
                            questionStarted.countDown();
                            try {
                                releaseQuestion.await(5, TimeUnit.SECONDS);
                            } catch (InterruptedException ie) {
                                Thread.currentThread().interrupt();
                                throw TranslationException.cancelled();
                            }
                        }
                        req.getCancellationToken().throwIfCancelled();
                        return new TranslationResult("TR:" + req.getText(), "en", id);
                    }),
                    EntityTranslationCodec.getDefault(),
                    threadedDisp
            );
            MessageTranslationController cancelController = new MessageTranslationController(
                    cancelTranslator, richCoordinator, () -> null, Runnable::run, 5
            );
            CountDownLatch cancelDone = new CountDownLatch(1);
            FakeHost cancelHost = new FakeHost(0, 1001L, -902L, "chat:0:poll-cancel") {
                @Override
                public void resetMessageContent(FakeMessage message) {
                    super.resetMessageContent(message);
                    cancelDone.countDown();
                }
            };
            FakeMessage cancelPoll = FakeMessage.poll(-902L, 103, "CancelQ?", "Ans1", "Ans2");
            List<TranslationTaskHandle> cancelHandles = cancelController.translateMessages(
                    cancelHost, Locale.ENGLISH, TranslationProviderId.GOOGLE, Collections.singletonList(cancelPoll)
            );
            assertTrue(questionStarted.await(5, TimeUnit.SECONDS));
            cancelHandles.get(0).cancel();
            releaseQuestion.countDown();
            assertTrue("Cancelled manual poll must settle promptly", cancelDone.await(5, TimeUnit.SECONDS));
            assertEquals(TranslationTaskHandle.State.CANCELLED, cancelHandles.get(0).getState());
            assertFalse(cancelPoll.owner.translated);
            assertEquals(0, cancelHost.failures.size());
            assertEquals("Mid-poll cancel must stop before translating answers", 1, pollStepCalls.get());
            assertEquals(0, threadedDisp.getActiveTaskCount());
        } finally {
            pollWorker.shutdownNow();
        }
    }

    @Test
    public void pollTranslationDropsStaleResultWhenOptionsDeletedOrReorderedInFlight() {
        MessageTranslationController controller = createController(req ->
                new TranslationResult("TR:" + req.getText(), null, TranslationProviderId.GOOGLE));

        // 1) Option deleted while translation is in flight -> drop write-back (no B->A, C->B misalignment)
        FakeMessage deletedPoll = FakeMessage.poll(-700L, 1, "Q1", "OptA", "OptB", "OptC");
        FakeHost hostDelete = new FakeHost(0, 1001L, -700L, "chat:0:poll-del");
        controller.translateMessages(hostDelete, Locale.ENGLISH, TranslationProviderId.GOOGLE,
                Collections.singletonList(deletedPoll));
        // Execute worker step so translatedAnswers=["TR:OptA","TR:OptB","TR:OptC"] sits in uiQueue
        workerQueue.runAll();
        TLRPC.TL_messageMediaPoll mediaDel = (TLRPC.TL_messageMediaPoll) deletedPoll.owner.media;
        mediaDel.poll.answers.remove(0); // Delete OptA before UI commit
        uiQueue.runAll();
        assertFalse("Poll with deleted option must drop stale translation", deletedPoll.owner.translated);
        assertNull(mediaDel.poll.translatedQuestion);
        assertNull("OptB must NOT receive OptA's translation", mediaDel.poll.answers.get(0).translatedText);
        assertNull("OptC must NOT receive OptB's translation", mediaDel.poll.answers.get(1).translatedText);

        // 2) Options swapped while translation is in flight -> drop write-back (no C->A, A->C misalignment)
        FakeMessage swappedPoll = FakeMessage.poll(-700L, 2, "Q2", "OptA", "OptB", "OptC");
        FakeHost hostSwap = new FakeHost(0, 1001L, -700L, "chat:0:poll-swap");
        controller.translateMessages(hostSwap, Locale.ENGLISH, TranslationProviderId.GOOGLE,
                Collections.singletonList(swappedPoll));
        workerQueue.runAll();
        TLRPC.TL_messageMediaPoll mediaSwap = (TLRPC.TL_messageMediaPoll) swappedPoll.owner.media;
        Collections.swap(mediaSwap.poll.answers, 0, 2); // Swap OptA and OptC before UI commit
        uiQueue.runAll();
        assertFalse("Poll with reordered options must drop stale translation", swappedPoll.owner.translated);
        assertNull(mediaSwap.poll.translatedQuestion);
        for (TLRPC.PollAnswer ans : mediaSwap.poll.answers) {
            assertNull("Reordered option must NOT receive mismatched translation", ans.translatedText);
        }

        // 3) Unchanged poll succeeds cleanly with exact option alignment
        FakeMessage intactPoll = FakeMessage.poll(-700L, 3, "Q3", "OptA", "OptB", "OptC");
        FakeHost hostIntact = new FakeHost(0, 1001L, -700L, "chat:0:poll-ok");
        controller.translateMessages(hostIntact, Locale.ENGLISH, TranslationProviderId.GOOGLE,
                Collections.singletonList(intactPoll));
        drainAll();
        TLRPC.TL_messageMediaPoll mediaOk = (TLRPC.TL_messageMediaPoll) intactPoll.owner.media;
        assertTrue(intactPoll.owner.translated);
        assertEquals("TR:Q3", mediaOk.poll.translatedQuestion);
        assertEquals("TR:OptA", mediaOk.poll.answers.get(0).translatedText);
        assertEquals("TR:OptB", mediaOk.poll.answers.get(1).translatedText);
        assertEquals("TR:OptC", mediaOk.poll.answers.get(2).translatedText);
    }

    @Test
    public void mixedPlainAndPollBatchSharesSingleMaxParallelismCap() throws Exception {
        ExecutorService asyncPool = Executors.newFixedThreadPool(4);
        ThreadPoolExecutor blockingPool = TranslationDispatcher.createNamedBoundedPool("mixed-cap-", 6, 8, 32);
        try {
            TranslationDispatcher capDispatcher = new TranslationDispatcher(
                    asyncPool, blockingPool, Runnable::run, (d, a) -> () -> {}, slot -> 1001L
            );
            AtomicInteger nextReqId = new AtomicInteger(1);
            AtomicInteger sentCount = new AtomicInteger(0);
            CountDownLatch fiveSent = new CountDownLatch(5);

            TelegramTranslationProvider hangingTelegram = new TelegramTranslationProvider(
                    new TelegramTranslationProvider.TelegramTranslateRpc() {
                        @Override
                        public int sendTranslateRequest(int accountSlot, String text, String targetLang, RpcCallback callback) {
                            sentCount.incrementAndGet();
                            fiveSent.countDown();
                            return nextReqId.getAndIncrement();
                        }

                        @Override
                        public void cancelRequest(int accountSlot, int reqId) {
                        }
                    },
                    new TelegramTranslationProvider.AccountResolver() {
                        @Override
                        public int getSelectedAccount() {
                            return 0;
                        }

                        @Override
                        public long getUserId(int accountSlot) {
                            return 1001L;
                        }
                    },
                    30_000L
            );

            ChiyoTranslator translator = new ChiyoTranslator(
                    id -> hangingTelegram,
                    EntityTranslationCodec.getDefault(),
                    capDispatcher
            );
            MessageTranslationController controller = new MessageTranslationController(
                    translator, richCoordinator, () -> null, Runnable::run, 5
            );

            FakeHost host = new FakeHost(0, 1001L, -701L, "chat:0:mixed-cap");
            List<FakeMessage> batch = new ArrayList<>();
            for (int i = 1; i <= 10; i++) {
                batch.add(FakeMessage.plain(-701L, 100 + i, "Plain#" + i));
            }
            for (int i = 1; i <= 5; i++) {
                batch.add(FakeMessage.poll(-701L, 200 + i, "PollQ#" + i, "A", "B"));
            }

            List<TranslationTaskHandle> handles = controller.translateMessages(
                    host, Locale.ENGLISH, TranslationProviderId.TELEGRAM, batch
            );
            assertEquals(15, handles.size());
            assertTrue("First 5 items must dispatch promptly", fiveSent.await(5, TimeUnit.SECONDS));
            // Give both async and blocking pools time to attempt over-subscribing if caps were separate
            Thread.sleep(200L);
            assertEquals("Mixed plain + poll batch MUST share a single maxParallelism=5 cap", 5, sentCount.get());

            capDispatcher.cancelScope("chat:0:mixed-cap");
            long deadline = System.currentTimeMillis() + 5000L;
            while (capDispatcher.getActiveTaskCount() > 0 && System.currentTimeMillis() < deadline) {
                Thread.sleep(20L);
            }
            assertEquals(0, capDispatcher.getActiveTaskCount());
        } finally {
            asyncPool.shutdownNow();
            blockingPool.shutdownNow();
        }
    }

    @Test
    public void pinnedTranslationTrackerBoundsCompletedCacheAndCancelsActiveOnClearAll() {
        PinnedTranslationTracker<String> tracker = new PinnedTranslationTracker<>(3);
        for (int i = 1; i <= 5; i++) {
            PinnedTranslationTracker.Submission sub = tracker.begin("k" + i, Locale.ENGLISH, TranslationProviderId.GOOGLE);
            assertTrue(tracker.completeSuccessIfCurrent("k" + i, sub.generation()));
        }
        assertEquals("Completed map must be bounded to configured capacity", 3, tracker.completedSize());

        AtomicInteger cancelledCount = new AtomicInteger();
        PinnedTranslationTracker.Submission active1 = tracker.begin("active1", Locale.JAPANESE, TranslationProviderId.GOOGLE);
        tracker.attachCancelAction("active1", active1.generation(), cancelledCount::incrementAndGet);
        PinnedTranslationTracker.Submission active2 = tracker.begin("active2", Locale.ENGLISH, TranslationProviderId.GOOGLE);
        tracker.attachCancelAction("active2", active2.generation(), cancelledCount::incrementAndGet);

        assertTrue(tracker.isInFlight("active1"));
        assertTrue(tracker.isInFlight("active2"));

        tracker.clearAll();
        assertEquals("clearAll must cancel every active submission", 2, cancelledCount.get());
        assertFalse(tracker.isInFlight("active1"));
        assertFalse(tracker.isInFlight("active2"));
        assertEquals(0, tracker.completedSize());
        assertFalse("Late callback after clearAll must be rejected",
                tracker.completeSuccessIfCurrent("active1", active1.generation()));
    }

    private MessageTranslationController createController(EngineFunction fn) {
        ChiyoTranslator chiyoTranslator = new ChiyoTranslator(
                providerId -> new SimpleEngine(providerId, fn),
                EntityTranslationCodec.getDefault(),
                dispatcher
        );
        return new MessageTranslationController(
                chiyoTranslator,
                richCoordinator,
                () -> null,
                Runnable::run,
                5
        );
    }

    private void drainAll() {
        for (int i = 0; i < 10 && (!workerQueue.isEmpty() || !uiQueue.isEmpty()); i++) {
            workerQueue.runAll();
            uiQueue.runAll();
        }
    }

    @FunctionalInterface
    private interface EngineFunction {
        TranslationResult apply(TranslationRequest request) throws TranslationException;
    }

    private static final class SimpleEngine implements TranslationEngine {
        private final int providerId;
        private final EngineFunction fn;

        SimpleEngine(int providerId, EngineFunction fn) {
            this.providerId = providerId;
            this.fn = fn;
        }

        @Override
        public int getProviderId() {
            return providerId;
        }

        @Override
        public boolean supportsTargetLanguage(String canonicalTargetLang) {
            return true;
        }

        @Override
        public TranslationResult translate(TranslationRequest request) throws TranslationException {
            return fn.apply(request);
        }

        @Override
        public void translateAsync(TranslationRequest request, TranslationCallback callback) {
            try {
                callback.onSuccess(translate(request));
            } catch (TranslationException e) {
                callback.onError(e);
            }
        }
    }

    private static final class ManualExecutor implements java.util.concurrent.Executor {
        private final Queue<Runnable> queue = new ArrayDeque<>();

        @Override
        public synchronized void execute(Runnable command) {
            queue.add(command);
        }

        synchronized boolean isEmpty() {
            return queue.isEmpty();
        }

        void runAll() {
            while (true) {
                Runnable next;
                synchronized (this) {
                    next = queue.poll();
                }
                if (next == null) {
                    return;
                }
                next.run();
            }
        }
    }

    private static final class FakeMessage {
        final long dialogId;
        final int id;
        final TLRPC.TL_message owner;
        final boolean poll;

        FakeMessage(long dialogId, int id, TLRPC.TL_message owner, boolean poll) {
            this.dialogId = dialogId;
            this.id = id;
            this.owner = owner;
            this.poll = poll;
        }

        static FakeMessage plain(long dialogId, int id, String text) {
            TLRPC.TL_message m = new TLRPC.TL_message();
            m.id = id;
            m.message = text;
            return new FakeMessage(dialogId, id, m, false);
        }

        static FakeMessage rich(long dialogId, int id, String... paragraphs) {
            TLRPC.TL_message m = new TLRPC.TL_message();
            m.id = id;
            TLGen_RichMessage rich = new TLGen_RichMessage();
            for (String p : paragraphs) {
                TL_iv.pageBlockParagraph block = new TL_iv.pageBlockParagraph();
                TL_iv.textPlain plain = new TL_iv.textPlain();
                plain.text = p;
                block.text = plain;
                rich.blocks.add(block);
            }
            m.rich_message = rich;
            return new FakeMessage(dialogId, id, m, false);
        }

        static FakeMessage poll(long dialogId, int id, String question, String... answers) {
            TLRPC.TL_message m = new TLRPC.TL_message();
            m.id = id;
            TLRPC.TL_messageMediaPoll mediaPoll = new TLRPC.TL_messageMediaPoll();
            TLGen_Poll_poll poll = new TLGen_Poll_poll();
            poll.question = new TLRPC.TL_textWithEntities();
            poll.question.text = question;
            poll.answers = new ArrayList<>();
            for (int i = 0; i < answers.length; i++) {
                TLRPC.TL_pollAnswer ans = new TLRPC.TL_pollAnswer();
                ans.text = new TLRPC.TL_textWithEntities();
                ans.text.text = answers[i];
                ans.option = new byte[]{(byte) i};
                poll.answers.add(ans);
            }
            mediaPoll.poll = poll;
            m.media = mediaPoll;
            return new FakeMessage(dialogId, id, m, true);
        }
    }

    private record FailureEvent(FakeMessage message, boolean unsupported, String error, Runnable retryAction) {
    }

    private static class FakeHost implements MessageTranslationHost<FakeMessage> {
        private final int accountSlot;
        private final long accountUserId;
        private final long dialogId;
        private final String scopeId;
        boolean attached = true;
        boolean persistEnabled = false;
        FakeMessage forceLookupResult = null;
        final Map<String, FakeMessage> liveMessages = new HashMap<>();
        final Set<FakeMessage> translating = new HashSet<>();
        final Set<FakeMessage> manual = new HashSet<>();
        final AtomicInteger resetCount = new AtomicInteger();
        final AtomicInteger persistCount = new AtomicInteger();
        final List<FailureEvent> failures = new ArrayList<>();

        FakeHost(int accountSlot, long accountUserId, long dialogId, String scopeId) {
            this.accountSlot = accountSlot;
            this.accountUserId = accountUserId;
            this.dialogId = dialogId;
            this.scopeId = scopeId;
        }

        private static String liveKey(long dialogId, int messageId) {
            return dialogId + ":" + messageId;
        }

        void replaceLiveMessage(FakeMessage replacement) {
            liveMessages.put(liveKey(replacement.dialogId, replacement.id), replacement);
        }

        void deleteLiveMessage(long targetDialogId, int messageId) {
            liveMessages.remove(liveKey(targetDialogId, messageId));
        }

        @Override
        public int getAccountSlot() {
            return accountSlot;
        }

        @Override
        public long getAccountUserId() {
            return accountUserId;
        }

        @Override
        public long getDialogId() {
            return dialogId;
        }

        @Override
        public String getScopeId() {
            return scopeId;
        }

        @Override
        public boolean isAttached() {
            return attached;
        }

        @Override
        public TLRPC.Message getMessageOwner(FakeMessage message) {
            return message.owner;
        }

        @Override
        public long getMessageDialogId(FakeMessage message) {
            return message.dialogId;
        }

        @Override
        public int getMessageId(FakeMessage message) {
            return message.id;
        }

        @Override
        public FakeMessage findCurrentMessage(long targetDialogId, int messageId) {
            if (forceLookupResult != null) {
                return forceLookupResult;
            }
            return liveMessages.get(liveKey(targetDialogId, messageId));
        }

        @Override
        public boolean isPoll(FakeMessage message) {
            return message.poll;
        }

        @Override
        public boolean isTranslatedFlag(FakeMessage message) {
            return message.owner.translated;
        }

        @Override
        public boolean isTranslating(FakeMessage message) {
            return translating.contains(message);
        }

        @Override
        public void markTranslating(FakeMessage message) {
            liveMessages.put(liveKey(message.dialogId, message.id), message);
            translating.add(message);
            manual.add(message);
        }

        @Override
        public void markManualTranslate(FakeMessage message) {
            translating.remove(message);
            manual.add(message);
        }

        @Override
        public void unmarkTranslating(FakeMessage message, boolean removeManual) {
            translating.remove(message);
            if (removeManual) {
                manual.remove(message);
            }
        }

        @Override
        public String buildLlmContext(FakeMessage message) {
            return null;
        }

        @Override
        public boolean shouldPersistCustomParams() {
            return persistEnabled;
        }

        @Override
        public void persistMessageCustomParams(FakeMessage message) {
            persistCount.incrementAndGet();
        }

        @Override
        public void notifyMessageTranslating(FakeMessage message) {
        }

        @Override
        public void notifyMessageTranslated(FakeMessage message, boolean summarizedOpen) {
        }

        @Override
        public void notifyUpdateInterfaces() {
        }

        @Override
        public void resetMessageContent(FakeMessage message) {
            resetCount.incrementAndGet();
        }

        @Override
        public void onTranslationFailed(FakeMessage message, boolean unsupported, String errorMessage, Runnable retryAction) {
            failures.add(new FailureEvent(message, unsupported, errorMessage, retryAction));
        }
    }
}
