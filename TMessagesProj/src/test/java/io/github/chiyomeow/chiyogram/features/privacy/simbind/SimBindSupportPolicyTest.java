package io.github.chiyomeow.chiyogram.features.privacy.simbind;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Unit tests for {@link SimBindSupportPolicy} covering SMS Retriever app-hash validation,
 * native Flow C priority, missing READ_PHONE_NUMBERS permission routing, no-GMS / signature
 * mismatch fallback safety, test-backend compatibility, and auto-SMS timeout classification.
 */
public class SimBindSupportPolicyTest {

    private static final String OFFICIAL_PLAY_HASH = "oLeq9AcOZkT";
    private static final String OFFICIAL_STANDALONE_HASH = "w0lkcmTZkKh";
    private static final String OFFICIAL_BETA_HASH = "O2P2z+/jBpJ";
    private static final String SAMPLE_CHIYO_CERT_DER_HEX =
            "308203523082023aa003020102020412345678300d06092a864886f70d01010b0500";

    @Test
    public void smsRetrieverHashCalculationIsDeterministicAndNeverMatchesOfficialTelegramHashes() {
        String hash = SimBindSupportPolicy.computeSmsRetrieverAppHash(
                "io.github.chiyomeow.ChiyoGram", SAMPLE_CHIYO_CERT_DER_HEX);
        assertNotNull(hash);
        assertEquals(11, hash.length());
        assertEquals(hash, SimBindSupportPolicy.computeSmsRetrieverAppHash(
                "io.github.chiyomeow.ChiyoGram", SAMPLE_CHIYO_CERT_DER_HEX.toUpperCase()));
        assertNotEquals(OFFICIAL_PLAY_HASH, hash);
        assertNotEquals(OFFICIAL_STANDALONE_HASH, hash);
        assertNotEquals(OFFICIAL_BETA_HASH, hash);

        assertNull(SimBindSupportPolicy.computeSmsRetrieverAppHash("", SAMPLE_CHIYO_CERT_DER_HEX));
        assertNull(SimBindSupportPolicy.computeSmsRetrieverAppHash("io.github.chiyomeow.ChiyoGram", null));
    }

    @Test
    public void nativeProofAlwaysRunsFirstEvenWithoutGms() {
        SimBindSupportPolicy.BindCapabilities cap = new SimBindSupportPolicy.BindCapabilities(
                false, // production
                true,  // sim_bind_native enabled
                true,  // hasReadySim
                true,  // hasNumberPermission
                true,  // canTryNativeNow
                false, // smsReceiverRegistered
                false, // no GMS
                "chiyoHash11",
                OFFICIAL_PLAY_HASH
        );
        SimBindSupportPolicy.RouteDecision decision = SimBindSupportPolicy.evaluateBindStart(cap);
        assertEquals(SimBindSupportPolicy.BindRoute.TRY_NATIVE, decision.route);
        assertEquals(SimBindSupportPolicy.UnavailableReason.NONE, decision.unavailableReason);
    }

    @Test
    public void missingNumberPermissionRequestsPermissionBeforeGivingUpOnNativeProof() {
        SimBindSupportPolicy.BindCapabilities cap = new SimBindSupportPolicy.BindCapabilities(
                false, // production
                true,  // sim_bind_native enabled
                true,  // hasReadySim
                false, // permission NOT granted yet
                false, // canTryNativeNow is false solely due to missing permission
                false, // smsReceiverRegistered
                false, // no GMS
                "chiyoHash11",
                OFFICIAL_PLAY_HASH
        );
        SimBindSupportPolicy.RouteDecision decision = SimBindSupportPolicy.evaluateBindStart(cap);
        assertEquals(SimBindSupportPolicy.BindRoute.REQUEST_NUMBER_PERMISSION, decision.route);
        assertTrue(decision.canOfferNativePermissionRetry);
    }

    @Test
    public void nativeFallbackWithoutGmsOrReceiverFailsSafelyWithoutInfiniteSmsWait() {
        SimBindSupportPolicy.BindCapabilities noGms = new SimBindSupportPolicy.BindCapabilities(
                false, true, true, true, false,
                false, false, "chiyoHash11", OFFICIAL_PLAY_HASH
        );
        SimBindSupportPolicy.RouteDecision decision =
                SimBindSupportPolicy.evaluateAfterNativeFallback(noGms);
        assertEquals(SimBindSupportPolicy.BindRoute.SMS_FALLBACK_UNAVAILABLE, decision.route);
        assertEquals(SimBindSupportPolicy.UnavailableReason.NO_RECEIVER_OR_GMS, decision.unavailableReason);
        assertTrue(decision.canOfferNativePermissionRetry);
    }

    @Test
    public void nativeFallbackWithGmsAndReceiverStillBlocksWhenAppHashDoesNotMatchServerHash() {
        String chiyoHash = SimBindSupportPolicy.computeSmsRetrieverAppHash(
                "io.github.chiyomeow.ChiyoGram", SAMPLE_CHIYO_CERT_DER_HEX);
        SimBindSupportPolicy.BindCapabilities mismatchedFork = new SimBindSupportPolicy.BindCapabilities(
                false, true, true, true, false,
                true, // even if SmsReceiver were registered
                true, // even if GMS were installed
                chiyoHash,
                OFFICIAL_PLAY_HASH
        );
        SimBindSupportPolicy.RouteDecision decision =
                SimBindSupportPolicy.evaluateAfterNativeFallback(mismatchedFork);
        assertEquals(SimBindSupportPolicy.BindRoute.SMS_FALLBACK_UNAVAILABLE, decision.route);
        assertEquals(SimBindSupportPolicy.UnavailableReason.APP_SIGNATURE_MISMATCH, decision.unavailableReason);
    }

    @Test
    public void testBackendAndSignatureMatchedProductionAllowSmsFlowA() {
        // Test backend permits manual entry (isSimBindAutoOnly == false)
        SimBindSupportPolicy.BindCapabilities testBackend = new SimBindSupportPolicy.BindCapabilities(
                true, false, true, false, false,
                false, false, null, OFFICIAL_BETA_HASH
        );
        assertEquals(SimBindSupportPolicy.BindRoute.USE_SMS_FLOW_A,
                SimBindSupportPolicy.evaluateBindStart(testBackend).route);

        // Matched signature + registered receiver + GMS permits automatic SMS Retriever
        SimBindSupportPolicy.BindCapabilities matchedProd = new SimBindSupportPolicy.BindCapabilities(
                false, false, true, false, false,
                true, true, OFFICIAL_PLAY_HASH, OFFICIAL_PLAY_HASH
        );
        assertEquals(SimBindSupportPolicy.BindRoute.USE_SMS_FLOW_A,
                SimBindSupportPolicy.evaluateAfterNativeFallback(matchedProd).route);
        assertTrue(SimBindSupportPolicy.isSmsRetrieverUsableForProduction(
                true, true, OFFICIAL_PLAY_HASH, OFFICIAL_PLAY_HASH));
        assertFalse(SimBindSupportPolicy.isSmsRetrieverUsableForProduction(
                true, true, "otherHash11", OFFICIAL_PLAY_HASH));
    }

    @Test
    public void autoSmsWaitStateDetectsErrorTimeoutAndUnstartedRetriever() {
        assertEquals(SimBindSupportPolicy.AutoSmsWaitState.WAITING,
                SimBindSupportPolicy.classifyAutoSmsWaitState(true, null, false));
        assertEquals(SimBindSupportPolicy.AutoSmsWaitState.FAILED_ERROR,
                SimBindSupportPolicy.classifyAutoSmsWaitState(true, "error", false));
        assertEquals(SimBindSupportPolicy.AutoSmsWaitState.TIMED_OUT,
                SimBindSupportPolicy.classifyAutoSmsWaitState(true, "timeout", false));
        assertEquals(SimBindSupportPolicy.AutoSmsWaitState.TIMED_OUT,
                SimBindSupportPolicy.classifyAutoSmsWaitState(true, null, true));
        assertEquals(SimBindSupportPolicy.AutoSmsWaitState.FAILED_NOT_STARTED,
                SimBindSupportPolicy.classifyAutoSmsWaitState(false, null, true));
    }
}
