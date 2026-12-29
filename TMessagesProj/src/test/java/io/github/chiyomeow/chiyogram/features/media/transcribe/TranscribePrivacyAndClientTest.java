package io.github.chiyomeow.chiyogram.features.media.transcribe;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class TranscribePrivacyAndClientTest {

    @Test
    public void localTranscriptionNeverFallsBackToThirdPartyWhenModelMissing() {
        assertEquals(
                TranscribeRoutingPolicy.Route.LOCAL_NEEDS_MODEL,
                TranscribeRoutingPolicy.resolveRoute(false, true, true, true)
        );
        assertEquals(
                TranscribeRoutingPolicy.Route.LOCAL_RUN,
                TranscribeRoutingPolicy.resolveRoute(false, true, false, true)
        );
    }

    @Test
    public void secretChatNeverUploadsToThirdPartyOrTelegramCloud() {
        assertEquals(
                TranscribeRoutingPolicy.Route.SECRET_BLOCKED,
                TranscribeRoutingPolicy.resolveRoute(true, false, false, true)
        );
        assertEquals(
                TranscribeRoutingPolicy.Route.SECRET_BLOCKED,
                TranscribeRoutingPolicy.resolveRoute(true, false, false, false)
        );
        // Secret chat WITH local transcription enabled stays strictly local.
        assertEquals(
                TranscribeRoutingPolicy.Route.LOCAL_RUN,
                TranscribeRoutingPolicy.resolveRoute(true, true, false, true)
        );
        assertEquals(
                TranscribeRoutingPolicy.Route.LOCAL_NEEDS_MODEL,
                TranscribeRoutingPolicy.resolveRoute(true, true, true, true)
        );
    }

    @Test
    public void nonSecretNonLocalUsesThirdPartyOnlyWhenEnabled() {
        assertEquals(
                TranscribeRoutingPolicy.Route.THIRD_PARTY_AI,
                TranscribeRoutingPolicy.resolveRoute(false, false, false, true)
        );
        assertEquals(
                TranscribeRoutingPolicy.Route.TELEGRAM_CLOUD,
                TranscribeRoutingPolicy.resolveRoute(false, false, false, false)
        );
    }

    @Test
    public void aiRetryMenuAndButtonGuardSecretAndLocalMessages() {
        assertFalse(TranscribeRoutingPolicy.shouldOfferAiRetry(true, false, true));
        assertFalse(TranscribeRoutingPolicy.shouldOfferAiRetry(false, true, true));
        assertFalse(TranscribeRoutingPolicy.shouldOfferAiRetry(false, false, false));
        assertTrue(TranscribeRoutingPolicy.shouldOfferAiRetry(false, false, true));

        assertFalse(TranscribeRoutingPolicy.canShowThirdPartyTranscribeButton(true, true));
        assertTrue(TranscribeRoutingPolicy.canShowThirdPartyTranscribeButton(false, true));
        assertFalse(TranscribeRoutingPolicy.canShowThirdPartyTranscribeButton(false, false));
    }
}
