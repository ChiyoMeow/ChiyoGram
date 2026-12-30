package io.github.chiyomeow.chiyogram.features.translator.providers;

import org.junit.Test;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import io.github.chiyomeow.chiyogram.features.translator.TranslationCallback;
import io.github.chiyomeow.chiyogram.features.translator.TranslationCancellationToken;
import io.github.chiyomeow.chiyogram.features.translator.TranslationException;
import io.github.chiyomeow.chiyogram.features.translator.TranslationProviderId;
import io.github.chiyomeow.chiyogram.features.translator.TranslationRequest;
import io.github.chiyomeow.chiyogram.features.translator.TranslationResult;
import io.github.chiyomeow.chiyogram.features.translator.TranslationTaskContext;
import io.github.chiyomeow.chiyogram.features.translator.formatting.EntityTranslationCodec;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Pure-JVM unit tests for {@link TelegramTranslationProvider} and {@link EntityTranslationCodec}.
 *
 * <p>Verifies multi-account pinning across interleaved requests, foreground account switching
 * before RPC response, logout and slot-reuse discard, RPC {@code cancelRequest} propagation,
 * error mapping, and HTML entity round-trip preservation.
 */
public class TelegramTranslationProviderTest {

    private static final class FakeRpc implements TelegramTranslationProvider.TelegramTranslateRpc {
        static final class SentRequest {
            final int reqId;
            final int accountSlot;
            final String text;
            final String targetLang;
            final RpcCallback callback;

            SentRequest(int reqId, int accountSlot, String text, String targetLang, RpcCallback callback) {
                this.reqId = reqId;
                this.accountSlot = accountSlot;
                this.text = text;
                this.targetLang = targetLang;
                this.callback = callback;
            }
        }

        private final AtomicInteger nextReqId = new AtomicInteger(100);
        final List<SentRequest> sent = new ArrayList<>();
        final List<String> cancelled = new ArrayList<>();
        Runnable onSendHook;

        @Override
        public int sendTranslateRequest(int accountSlot, String text, String targetLang, RpcCallback callback) {
            int reqId = nextReqId.getAndIncrement();
            sent.add(new SentRequest(reqId, accountSlot, text, targetLang, callback));
            if (onSendHook != null) {
                onSendHook.run();
            }
            return reqId;
        }

        @Override
        public void cancelRequest(int accountSlot, int reqId) {
            cancelled.add(accountSlot + ":" + reqId);
        }
    }

    private static final class FakeAccounts implements TelegramTranslationProvider.AccountResolver {
        int selectedAccount = 0;
        final Map<Integer, Long> userIds = new HashMap<>();

        @Override
        public int getSelectedAccount() {
            return selectedAccount;
        }

        @Override
        public long getUserId(int accountSlot) {
            return userIds.getOrDefault(accountSlot, 0L);
        }
    }

    @Test
    public void interleavedTwoAccountsStayPinnedAcrossForegroundSwitch() {
        FakeRpc rpc = new FakeRpc();
        FakeAccounts accounts = new FakeAccounts();
        accounts.selectedAccount = 0;
        accounts.userIds.put(0, 1001L);
        accounts.userIds.put(1, 2002L);
        TelegramTranslationProvider provider = new TelegramTranslationProvider(rpc, accounts);

        AtomicReference<TranslationResult> resA = new AtomicReference<>();
        AtomicReference<TranslationResult> resB = new AtomicReference<>();

        provider.translateAsync(
                new TranslationRequest("hello A", "auto", "zh-cn", false, new TranslationCancellationToken(),
                        TranslationTaskContext.builder().account(0, 1001L).build()),
                new TranslationCallback() {
                    @Override
                    public void onSuccess(TranslationResult result) {
                        resA.set(result);
                    }

                    @Override
                    public void onError(TranslationException error) {
                        throw new AssertionError("Unexpected error: " + error);
                    }
                }
        );

        // Switch foreground account to slot 1 and queue another request.
        accounts.selectedAccount = 1;
        provider.translateAsync(
                new TranslationRequest("hello B", "auto", "ja", false, new TranslationCancellationToken(),
                        TranslationTaskContext.builder().account(1, 2002L).build()),
                new TranslationCallback() {
                    @Override
                    public void onSuccess(TranslationResult result) {
                        resB.set(result);
                    }

                    @Override
                    public void onError(TranslationException error) {
                        throw new AssertionError("Unexpected error: " + error);
                    }
                }
        );

        assertEquals(2, rpc.sent.size());
        assertEquals(0, rpc.sent.get(0).accountSlot);
        assertEquals("zh-cn", rpc.sent.get(0).targetLang);
        assertEquals(1, rpc.sent.get(1).accountSlot);
        assertEquals("ja", rpc.sent.get(1).targetLang);

        // Switch foreground to account 1 before account 0 responds -> account 0 still delivers cleanly!
        accounts.selectedAccount = 1;
        rpc.sent.get(0).callback.onSuccess("你好 A");
        accounts.selectedAccount = 0;
        rpc.sent.get(1).callback.onSuccess("こんにちは B");

        assertNotNull(resA.get());
        assertEquals("你好 A", resA.get().translatedText());
        assertEquals(TranslationProviderId.TELEGRAM, resA.get().providerId());
        assertNotNull(resB.get());
        assertEquals("こんにちは B", resB.get().translatedText());
    }

    @Test
    public void logoutAndSlotReuseDiscardInFlightResponse() {
        FakeRpc rpc = new FakeRpc();
        FakeAccounts accounts = new FakeAccounts();
        accounts.userIds.put(0, 1001L);
        accounts.userIds.put(1, 2002L);
        TelegramTranslationProvider provider = new TelegramTranslationProvider(rpc, accounts);

        AtomicInteger callbackHits = new AtomicInteger(0);
        TranslationCallback recording = new TranslationCallback() {
            @Override
            public void onSuccess(TranslationResult result) {
                callbackHits.incrementAndGet();
            }

            @Override
            public void onError(TranslationException error) {
                callbackHits.incrementAndGet();
            }
        };

        TranslationCancellationToken tokLogout = new TranslationCancellationToken();
        provider.translateAsync(
                new TranslationRequest("msg1", "auto", "en", false, tokLogout,
                        TranslationTaskContext.builder().account(0, 1001L).build()),
                recording
        );
        TranslationCancellationToken tokReuse = new TranslationCancellationToken();
        provider.translateAsync(
                new TranslationRequest("msg2", "auto", "en", false, tokReuse,
                        TranslationTaskContext.builder().account(1, 2002L).build()),
                recording
        );

        // Account 0 logs out; Account 1 slot is reused by a different user 9999.
        accounts.userIds.put(0, 0L);
        accounts.userIds.put(1, 9999L);

        rpc.sent.get(0).callback.onSuccess("stale-logout");
        rpc.sent.get(1).callback.onSuccess("stale-reuse");

        assertEquals(0, callbackHits.get());
        assertTrue(tokLogout.isCancelled());
        assertTrue(tokReuse.isCancelled());
    }

    @Test
    public void cancellationInvokesCancelRequestOnPinnedSlotEvenDuringSendRace() {
        FakeRpc rpc = new FakeRpc();
        FakeAccounts accounts = new FakeAccounts();
        accounts.userIds.put(2, 3003L);
        TelegramTranslationProvider provider = new TelegramTranslationProvider(rpc, accounts);

        // Case 1: normal in-flight cancel
        TranslationCancellationToken token1 = new TranslationCancellationToken();
        AtomicInteger hits = new AtomicInteger(0);
        provider.translateAsync(
                new TranslationRequest("cancel me", "auto", "en", false, token1,
                        TranslationTaskContext.builder().account(2, 3003L).build()),
                new TranslationCallback() {
                    @Override
                    public void onSuccess(TranslationResult result) {
                        hits.incrementAndGet();
                    }

                    @Override
                    public void onError(TranslationException error) {
                        hits.incrementAndGet();
                    }
                }
        );

        assertEquals(1, rpc.sent.size());
        int reqId1 = rpc.sent.get(0).reqId;
        token1.cancel();
        assertEquals(List.of("2:" + reqId1), rpc.cancelled);

        // Late response after cancel is ignored
        rpc.sent.get(0).callback.onSuccess("too late");
        assertEquals(0, hits.get());

        // Case 2: cancellation triggered concurrently inside sendTranslateRequest before reqId is stored
        TranslationCancellationToken token2 = new TranslationCancellationToken();
        rpc.onSendHook = token2::cancel;
        provider.translateAsync(
                new TranslationRequest("race cancel", "auto", "en", false, token2,
                        TranslationTaskContext.builder().account(2, 3003L).build()),
                new TranslationCallback() {
                    @Override
                    public void onSuccess(TranslationResult result) {
                        hits.incrementAndGet();
                    }

                    @Override
                    public void onError(TranslationException error) {
                        hits.incrementAndGet();
                    }
                }
        );
        int reqId2 = rpc.sent.get(1).reqId;
        assertEquals(List.of("2:" + reqId1, "2:" + reqId2), rpc.cancelled);
        assertEquals(0, hits.get());
    }

    @Test
    public void rpcErrorsMapToStructuredTranslationExceptions() {
        TranslationException flood = TelegramTranslationProvider.mapRpcError(420, "FLOOD_WAIT_15", "en");
        assertEquals(TranslationException.ErrorCode.RATE_LIMITED, flood.getErrorCode());

        TranslationException invalidLang = TelegramTranslationProvider.mapRpcError(400, "TO_LANG_INVALID", "xx");
        assertEquals(TranslationException.ErrorCode.UNSUPPORTED_LANGUAGE, invalidLang.getErrorCode());

        TranslationException generic = TelegramTranslationProvider.mapRpcError(500, "INTERNAL", "en");
        assertEquals(TranslationException.ErrorCode.SERVICE_UNAVAILABLE, generic.getErrorCode());
        assertTrue(generic.getMessage().contains("INTERNAL"));
    }

    @Test
    public void entityTranslationCodecPreservesEntitiesRoundTripAndSkipsHtmlWhenPlain() {
        List<String> htmlEncodedInputs = new ArrayList<>();
        EntityTranslationCodec codec = new EntityTranslationCodec(new EntityTranslationCodec.HtmlBackend() {
            @Override
            public String entitiesToHtml(String text, ArrayList<TLRPC.MessageEntity> entities) {
                htmlEncodedInputs.add(text);
                return "<b>" + text + "</b>";
            }

            @Override
            public TLRPC.TL_textWithEntities htmlToEntities(String translatedHtml, TLRPC.TL_textWithEntities originalText) {
                TLRPC.TL_textWithEntities out = new TLRPC.TL_textWithEntities();
                out.text = translatedHtml.replace("<b>", "").replace("</b>", "");
                out.entities = new ArrayList<>(originalText.entities);
                out.entities.get(0).length = out.text.length();
                return out;
            }
        });

        // Plain text without entities bypasses HTML encoding.
        assertEquals("plain hello", codec.preparePayload("plain hello", new ArrayList<>()));
        TLRPC.TL_textWithEntities plainRestored = codec.restoreResult("纯文本", "plain hello", new ArrayList<>());
        assertEquals("纯文本", plainRestored.text);
        assertTrue(plainRestored.entities.isEmpty());
        assertTrue(htmlEncodedInputs.isEmpty());

        // Formatted text encodes to HTML and restores entities via Telegram round-trip.
        ArrayList<TLRPC.MessageEntity> entities = new ArrayList<>();
        TLRPC.TL_messageEntityBold bold = new TLRPC.TL_messageEntityBold();
        bold.offset = 0;
        bold.length = 5;
        entities.add(bold);

        String htmlPayload = codec.preparePayload("Hello", entities);
        assertEquals("<b>Hello</b>", htmlPayload);

        FakeRpc rpc = new FakeRpc();
        FakeAccounts accounts = new FakeAccounts();
        accounts.userIds.put(0, 1001L);
        TelegramTranslationProvider provider = new TelegramTranslationProvider(rpc, accounts);

        AtomicReference<TranslationResult> outResult = new AtomicReference<>();
        provider.translateAsync(
                new TranslationRequest(htmlPayload, "auto", "zh-cn", true, new TranslationCancellationToken(),
                        TranslationTaskContext.builder().account(0, 1001L).build()),
                new TranslationCallback() {
                    @Override
                    public void onSuccess(TranslationResult result) {
                        outResult.set(result);
                    }

                    @Override
                    public void onError(TranslationException error) {
                        throw new AssertionError("Unexpected error: " + error);
                    }
                }
        );

        assertEquals("<b>Hello</b>", rpc.sent.get(0).text);
        rpc.sent.get(0).callback.onSuccess("<b>你好</b>");

        TLRPC.TL_textWithEntities restored = codec.restoreResult(outResult.get().translatedText(), "Hello", entities);
        assertEquals("你好", restored.text);
        assertEquals(1, restored.entities.size());
        assertTrue(restored.entities.get(0) instanceof TLRPC.TL_messageEntityBold);
        assertEquals(2, restored.entities.get(0).length);
        assertNull(outResult.get().detectedSourceLanguage());
    }

    @Test
    public void syncTranslateTimesOutCancelsUnderlyingRpcAndReportsNetworkErrorWithoutMarkingCallerCancelled() {
        FakeRpc rpc = new FakeRpc();
        FakeAccounts accounts = new FakeAccounts();
        accounts.userIds.put(0, 1001L);
        TelegramTranslationProvider provider = new TelegramTranslationProvider(rpc, accounts, 80L);

        TranslationCancellationToken callerToken = new TranslationCancellationToken();
        long startNanos = System.nanoTime();
        try {
            provider.translate(new TranslationRequest(
                    "hung rpc",
                    "auto",
                    "en",
                    false,
                    callerToken,
                    TranslationTaskContext.builder().account(0, 1001L).build()
            ));
            fail("Expected sync Telegram RPC timeout");
        } catch (TranslationException e) {
            long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
            assertEquals("Timeout must surface NETWORK_ERROR, not CANCELLED",
                    TranslationException.ErrorCode.NETWORK_ERROR, e.getErrorCode());
            assertFalse("Timeout must NOT falsely mark caller token cancelled", callerToken.isCancelled());
            assertTrue("Timeout should complete promptly (elapsed=" + elapsedMs + "ms)", elapsedMs < 3000L);
        }

        assertEquals(1, rpc.sent.size());
        int reqId = rpc.sent.get(0).reqId;
        assertEquals("Timeout must cancel the hung Telegram RPC via ConnectionsManager.cancelRequest",
                List.of("0:" + reqId), rpc.cancelled);
    }

    @Test
    public void asyncTranslateTimeoutCancelsRpcFiresErrorStrictlyOnceAndDropsLateReply() throws Exception {
        FakeRpc rpc = new FakeRpc();
        FakeAccounts accounts = new FakeAccounts();
        accounts.userIds.put(0, 1001L);
        TelegramTranslationProvider provider = new TelegramTranslationProvider(rpc, accounts, 80L);

        TranslationCancellationToken callerToken = new TranslationCancellationToken();
        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger errorCount = new AtomicInteger(0);
        AtomicReference<TranslationException> observedError = new AtomicReference<>();
        java.util.concurrent.CountDownLatch errorLatch = new java.util.concurrent.CountDownLatch(1);

        provider.translateAsync(
                new TranslationRequest(
                        "hung async rpc",
                        "auto",
                        "en",
                        false,
                        callerToken,
                        TranslationTaskContext.builder().account(0, 1001L).build()
                ),
                new TranslationCallback() {
                    @Override
                    public void onSuccess(TranslationResult result) {
                        successCount.incrementAndGet();
                    }

                    @Override
                    public void onError(TranslationException error) {
                        observedError.set(error);
                        errorCount.incrementAndGet();
                        errorLatch.countDown();
                    }
                }
        );

        assertTrue("Async Telegram timeout must fire promptly",
                errorLatch.await(3, java.util.concurrent.TimeUnit.SECONDS));
        assertEquals(1, rpc.sent.size());
        int reqId = rpc.sent.get(0).reqId;
        assertEquals(List.of("0:" + reqId), rpc.cancelled);
        assertEquals(TranslationException.ErrorCode.NETWORK_ERROR, observedError.get().getErrorCode());
        assertFalse("Async timeout must not mark caller token cancelled", callerToken.isCancelled());

        // Late RPC reply arriving after timeout MUST be dropped so callback runs strictly once!
        rpc.sent.get(0).callback.onSuccess("too late");
        rpc.sent.get(0).callback.onError(500, "late error");
        assertEquals(0, successCount.get());
        assertEquals(1, errorCount.get());
    }
}
