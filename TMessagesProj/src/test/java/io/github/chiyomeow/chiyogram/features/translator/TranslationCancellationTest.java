package io.github.chiyomeow.chiyogram.features.translator;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.concurrent.atomic.AtomicInteger;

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
}
