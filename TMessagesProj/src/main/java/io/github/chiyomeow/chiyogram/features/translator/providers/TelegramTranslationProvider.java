package io.github.chiyomeow.chiyogram.features.translator.providers;

import org.telegram.messenger.FileLog;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;
import org.telegram.tlgen.*;

import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import io.github.chiyomeow.chiyogram.features.translator.TranslationCallback;
import io.github.chiyomeow.chiyogram.features.translator.TranslationCancellationToken;
import io.github.chiyomeow.chiyogram.features.translator.TranslationEngine;
import io.github.chiyomeow.chiyogram.features.translator.TranslationException;
import io.github.chiyomeow.chiyogram.features.translator.TranslationProviderId;
import io.github.chiyomeow.chiyogram.features.translator.TranslationRequest;
import io.github.chiyomeow.chiyogram.features.translator.TranslationResult;
import io.github.chiyomeow.chiyogram.features.translator.TranslationTaskContext;

/**
 * Pure-Java Telegram native translation provider ({@link TranslationProviderId#TELEGRAM}) with
 * explicit multi-account ownership pinning, RPC cancellation via
 * {@link ConnectionsManager#cancelRequest(int, boolean)}, and logout / slot-reuse response guards.
 */
public final class TelegramTranslationProvider implements TranslationEngine {

    public interface TelegramTranslateRpc {
        interface RpcCallback {
            void onSuccess(String translatedText);

            void onError(int errorCode, String errorText);
        }

        int sendTranslateRequest(int accountSlot, String text, String targetLang, RpcCallback callback);

        void cancelRequest(int accountSlot, int reqId);
    }

    public interface AccountResolver {
        int getSelectedAccount();

        long getUserId(int accountSlot);
    }

    private static final class TimeoutTimerHolder {
        static final ScheduledThreadPoolExecutor TIMER = createTimer();

        private static ScheduledThreadPoolExecutor createTimer() {
            ScheduledThreadPoolExecutor exec = new ScheduledThreadPoolExecutor(1, runnable -> {
                Thread thread = new Thread(runnable, "chiyo-tg-rpc-timeout");
                thread.setDaemon(true);
                return thread;
            });
            exec.setRemoveOnCancelPolicy(true);
            return exec;
        }
    }

    private static final class Holder {
        static final TelegramTranslationProvider INSTANCE = new TelegramTranslationProvider(
                new ConnectionsManagerRpc(),
                new UserConfigAccountResolver()
        );
    }

    public static final long DEFAULT_SYNC_TIMEOUT_MILLIS = 30_000L;

    private final TelegramTranslateRpc rpc;
    private final AccountResolver accountResolver;
    private final long syncTimeoutMillis;

    public TelegramTranslationProvider(TelegramTranslateRpc rpc, AccountResolver accountResolver) {
        this(rpc, accountResolver, DEFAULT_SYNC_TIMEOUT_MILLIS);
    }

    public TelegramTranslationProvider(
            TelegramTranslateRpc rpc,
            AccountResolver accountResolver,
            long syncTimeoutMillis
    ) {
        if (rpc == null) {
            throw new IllegalArgumentException("rpc must not be null");
        }
        if (accountResolver == null) {
            throw new IllegalArgumentException("accountResolver must not be null");
        }
        if (syncTimeoutMillis <= 0L) {
            throw new IllegalArgumentException("syncTimeoutMillis must be positive");
        }
        this.rpc = rpc;
        this.accountResolver = accountResolver;
        this.syncTimeoutMillis = syncTimeoutMillis;
    }

    public static TelegramTranslationProvider getInstance() {
        return Holder.INSTANCE;
    }

    @Override
    public int getProviderId() {
        return TranslationProviderId.TELEGRAM;
    }

    @Override
    public boolean supportsTargetLanguage(String canonicalTargetLang) {
        return canonicalTargetLang != null && !canonicalTargetLang.trim().isEmpty();
    }

    @Override
    public TranslationResult translate(TranslationRequest request) throws TranslationException {
        if (request == null) {
            throw new TranslationException(TranslationException.ErrorCode.UNKNOWN, "Translation request is null");
        }
        TranslationCancellationToken token = request.getCancellationToken();
        token.throwIfCancelled();

        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<TranslationResult> resultRef = new AtomicReference<>();
        AtomicReference<TranslationException> errorRef = new AtomicReference<>();

        // Use a dedicated child token for the underlying RPC so a synchronous timeout cancels the
        // in-flight Telegram RPC without falsely marking the caller's token as user-cancelled.
        TranslationCancellationToken rpcToken = new TranslationCancellationToken();
        rpcToken.registerOnCancel(latch::countDown);
        if (token != TranslationCancellationToken.NONE) {
            if (token.isCancelled()) {
                throw TranslationException.cancelled();
            }
            token.registerOnCancel(() -> {
                rpcToken.cancel();
                latch.countDown();
            });
        }

        translateAsync(request.withCancellationToken(rpcToken), new TranslationCallback() {
            @Override
            public void onSuccess(TranslationResult result) {
                resultRef.set(result);
                latch.countDown();
            }

            @Override
            public void onError(TranslationException error) {
                errorRef.set(error);
                latch.countDown();
            }
        });

        boolean completed;
        try {
            completed = latch.await(syncTimeoutMillis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            rpcToken.cancel();
            token.cancel();
            throw TranslationException.cancelled();
        }

        if (token.isCancelled()) {
            rpcToken.cancel();
            throw TranslationException.cancelled();
        }
        if (!completed) {
            rpcToken.cancel();
            throw TranslationException.networkError("Telegram translation timed out", null);
        }
        TranslationException error = errorRef.get();
        if (error != null) {
            throw error;
        }
        TranslationResult result = resultRef.get();
        if (result == null) {
            throw TranslationException.cancelled();
        }
        return result;
    }

    @Override
    public void translateAsync(TranslationRequest request, TranslationCallback callback) {
        if (request == null) {
            if (callback != null) {
                callback.onError(new TranslationException(TranslationException.ErrorCode.UNKNOWN, "Translation request is null"));
            }
            return;
        }
        TranslationCancellationToken token = request.getCancellationToken();
        TranslationCallback guarded = TranslationCallback.guarded(callback, token);
        if (token.isCancelled()) {
            return;
        }

        String targetLang = request.getTargetLanguage();
        if (!supportsTargetLanguage(targetLang)) {
            guarded.onError(TranslationException.unsupportedLanguage(targetLang));
            return;
        }

        TranslationTaskContext taskContext = request.getTaskContext();
        final int pinnedSlot;
        final long pinnedUserId;
        if (taskContext.hasPinnedAccount()) {
            pinnedSlot = taskContext.getAccountSlot();
            long currentUser = accountResolver.getUserId(pinnedSlot);
            if (taskContext.hasPinnedAccountOwner()) {
                pinnedUserId = taskContext.getAccountUserId();
                if (currentUser <= 0L || currentUser != pinnedUserId) {
                    token.cancel();
                    return;
                }
            } else {
                pinnedUserId = currentUser;
            }
        } else {
            pinnedSlot = accountResolver.getSelectedAccount();
            pinnedUserId = accountResolver.getUserId(pinnedSlot);
        }

        if (pinnedSlot < 0 || pinnedUserId <= 0L) {
            guarded.onError(TranslationException.serviceUnavailable(
                    "No active Telegram account available for translation", 0, false
            ));
            return;
        }

        final Object cancelLock = new Object();
        final int[] reqIdHolder = new int[]{0};
        final boolean[] cancelled = new boolean[]{false};
        final boolean[] completed = new boolean[]{false};
        final AtomicReference<ScheduledFuture<?>> timeoutFutureRef = new AtomicReference<>();

        Runnable cancelTimeoutFuture = () -> {
            ScheduledFuture<?> future = timeoutFutureRef.getAndSet(null);
            if (future != null) {
                future.cancel(false);
            }
        };

        token.registerOnCancel(() -> {
            int reqIdToCancel;
            synchronized (cancelLock) {
                if (completed[0]) {
                    return;
                }
                cancelled[0] = true;
                reqIdToCancel = reqIdHolder[0];
                reqIdHolder[0] = 0;
            }
            cancelTimeoutFuture.run();
            if (reqIdToCancel != 0) {
                try {
                    rpc.cancelRequest(pinnedSlot, reqIdToCancel);
                } catch (Throwable ignore) {
                }
            }
        });

        if (token.isCancelled()) {
            return;
        }

        final int reqId;
        try {
            reqId = rpc.sendTranslateRequest(pinnedSlot, request.getText(), targetLang, new TelegramTranslateRpc.RpcCallback() {
                @Override
                public void onSuccess(String translatedText) {
                    synchronized (cancelLock) {
                        if (completed[0]) {
                            return;
                        }
                        completed[0] = true;
                        reqIdHolder[0] = 0;
                        if (cancelled[0] || token.isCancelled()) {
                            return;
                        }
                    }
                    cancelTimeoutFuture.run();
                    long currentOwner = accountResolver.getUserId(pinnedSlot);
                    if (currentOwner <= 0L || currentOwner != pinnedUserId) {
                        token.cancel();
                        return;
                    }
                    guarded.onSuccess(new TranslationResult(
                            translatedText != null ? translatedText : "",
                            null,
                            TranslationProviderId.TELEGRAM
                    ));
                }

                @Override
                public void onError(int errorCode, String errorText) {
                    synchronized (cancelLock) {
                        if (completed[0]) {
                            return;
                        }
                        completed[0] = true;
                        reqIdHolder[0] = 0;
                        if (cancelled[0] || token.isCancelled()) {
                            return;
                        }
                    }
                    cancelTimeoutFuture.run();
                    long currentOwner = accountResolver.getUserId(pinnedSlot);
                    if (currentOwner <= 0L || currentOwner != pinnedUserId) {
                        token.cancel();
                        return;
                    }
                    guarded.onError(mapRpcError(errorCode, errorText, targetLang));
                }
            });
        } catch (Throwable t) {
            synchronized (cancelLock) {
                completed[0] = true;
            }
            cancelTimeoutFuture.run();
            if (!token.isCancelled()) {
                guarded.onError(new TranslationException(
                        TranslationException.ErrorCode.UNKNOWN,
                        t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName(),
                        0,
                        false,
                        t
                ));
            }
            return;
        }

        boolean cancelImmediately = false;
        boolean scheduleTimeout = false;
        synchronized (cancelLock) {
            if (!completed[0]) {
                if (cancelled[0] || token.isCancelled()) {
                    cancelImmediately = true;
                } else {
                    reqIdHolder[0] = reqId;
                    scheduleTimeout = true;
                }
            }
        }
        if (cancelImmediately && reqId != 0) {
            try {
                rpc.cancelRequest(pinnedSlot, reqId);
            } catch (Throwable ignore) {
            }
            return;
        }
        if (scheduleTimeout) {
            ScheduledFuture<?> future = TimeoutTimerHolder.TIMER.schedule(() -> {
                int timedOutReqId;
                synchronized (cancelLock) {
                    if (completed[0] || cancelled[0] || token.isCancelled()) {
                        return;
                    }
                    completed[0] = true;
                    timedOutReqId = reqIdHolder[0];
                    reqIdHolder[0] = 0;
                }
                timeoutFutureRef.set(null);
                if (timedOutReqId != 0) {
                    try {
                        rpc.cancelRequest(pinnedSlot, timedOutReqId);
                    } catch (Throwable ignore) {
                    }
                }
                guarded.onError(TranslationException.networkError("Telegram translation timed out", null));
            }, syncTimeoutMillis, TimeUnit.MILLISECONDS);
            timeoutFutureRef.set(future);
            boolean alreadyDone;
            synchronized (cancelLock) {
                alreadyDone = completed[0] || cancelled[0] || token.isCancelled();
            }
            if (alreadyDone) {
                cancelTimeoutFuture.run();
            }
        }
    }

    static TranslationException mapRpcError(int errorCode, String errorText, String targetLang) {
        String safeText = (errorText != null && !errorText.trim().isEmpty()) ? errorText.trim() : "Unknown error";
        String upper = safeText.toUpperCase(Locale.ROOT);
        if (errorCode == 420 || upper.startsWith("FLOOD_WAIT")) {
            return TranslationException.rateLimited("Telegram API rate limited: " + safeText, errorCode);
        }
        if (upper.contains("TO_LANG_INVALID")) {
            return TranslationException.unsupportedLanguage(targetLang);
        }
        return TranslationException.serviceUnavailable(
                "An unexpected error occurred during Telegram API call: " + safeText,
                errorCode,
                false
        );
    }

    private static final class ConnectionsManagerRpc implements TelegramTranslateRpc {
        @Override
        public int sendTranslateRequest(int accountSlot, String text, String targetLang, RpcCallback callback) {
            TLMethod_messages_translateText req = new TLMethod_messages_translateText();
            req.peer = null;
            req.flags |= 2;
            TLRPC.TL_textWithEntities item = new TLRPC.TL_textWithEntities();
            item.text = text;
            req.text.add(item);
            req.to_lang = targetLang;
            return ConnectionsManager.getInstance(accountSlot).sendRequest(req, (res, err) -> {
                if (res instanceof TLGen_messages_TranslatedText translateResult
                        && translateResult.result != null
                        && !translateResult.result.isEmpty()) {
                    TLRPC.TL_textWithEntities first = translateResult.result.get(0);
                    callback.onSuccess(first != null && first.text != null ? first.text : "");
                } else {
                    int code = err != null ? err.code : 0;
                    String errText = (err != null && err.text != null && !err.text.isEmpty())
                            ? err.text
                            : "Unknown error";
                    try {
                        if (err != null && err.text != null && !err.text.isEmpty()) {
                            FileLog.e(err.text);
                        }
                    } catch (Throwable ignore) {
                    }
                    callback.onError(code, errText);
                }
            });
        }

        @Override
        public void cancelRequest(int accountSlot, int reqId) {
            if (accountSlot >= 0 && reqId != 0) {
                ConnectionsManager.getInstance(accountSlot).cancelRequest(reqId, true);
            }
        }
    }

    private static final class UserConfigAccountResolver implements AccountResolver {
        @Override
        public int getSelectedAccount() {
            return UserConfig.selectedAccount;
        }

        @Override
        public long getUserId(int accountSlot) {
            if (accountSlot < 0) {
                return 0L;
            }
            return UserConfig.getInstance(accountSlot).getClientUserId();
        }
    }
}
