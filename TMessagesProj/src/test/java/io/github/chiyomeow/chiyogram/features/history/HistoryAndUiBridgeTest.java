package io.github.chiyomeow.chiyogram.features.history;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Test;

import java.nio.charset.StandardCharsets;

import io.github.chiyomeow.chiyogram.core.ChiyoUiBridge;
import io.github.chiyomeow.chiyogram.utils.TelegramDatacenterUtils;
import io.github.chiyomeow.chiyogram.utils.text.BinaryTextUtils;

/**
 * JVM tests for Step 6A.6 bridge fail-closed defaults and extracted pure utilities.
 */
public class HistoryAndUiBridgeTest {

    @After
    public void tearDown() {
        HistoryExclusionPolicy.Holder.set(null);
        ChiyoUiBridge.setVibrationDisabledSupplier(null);
        ChiyoUiBridge.setSolarIconsEnabledSupplier(null);
        ChiyoUiBridge.setMessageDetailsFactory(null);
        ChiyoUiBridge.setMediaPathResolver(null);
        ChiyoUiBridge.setTranslationBridge(null);
    }

    @Test
    public void defaultHistoryExclusionPolicyFailsClosedWhenUnwired() {
        HistoryExclusionPolicy.Holder.set(null);
        HistoryExclusionPolicy policy = HistoryExclusionPolicy.Holder.get();

        assertFalse("Unwired policy must never enable deleted saving by default", policy.isSaveDeletedEnabled());
        assertTrue("Unwired policy must treat dialogs as excluded (fail-closed)", policy.isExcludedForDialog(0, 1001L, -100123L));
        assertTrue("Unwired policy must treat users as excluded (fail-closed)", policy.isExcludedForUser(1001L, 2002L));
        assertFalse("Unwired policy must refuse saving deleted messages", policy.shouldSaveDeletedMessage(0, -100123L, 2002L));
    }

    @Test
    public void uiBridgeDefaultsSafelyWhenUnwired() {
        ChiyoUiBridge.setMessageDetailsFactory(null);
        ChiyoUiBridge.setMediaPathResolver(null);
        ChiyoUiBridge.setVibrationDisabledSupplier(null);
        ChiyoUiBridge.setSolarIconsEnabledSupplier(null);
        ChiyoUiBridge.setTranslationBridge(null);

        assertNull(ChiyoUiBridge.createMessageDetails(null, null));
        assertNull(ChiyoUiBridge.resolveMessageMediaPath(null));
        assertFalse(ChiyoUiBridge.isVibrationDisabled());
        assertFalse(ChiyoUiBridge.isSolarIconsEnabled());
        assertFalse(ChiyoUiBridge.isLlmDefaultTranslationProvider());
    }

    @Test
    public void binaryTextUtilsDecodesValidUtf8AndFallsBackToBase64() {
        assertEquals("hello-chiyo", BinaryTextUtils.getTextOrBase64("hello-chiyo".getBytes(StandardCharsets.UTF_8)));
        assertEquals("", BinaryTextUtils.getTextOrBase64(null));
        assertEquals("", BinaryTextUtils.getTextOrBase64(new byte[0]));
        byte[] invalidUtf8 = new byte[]{(byte) 0xFF, (byte) 0xFE, 0x00, 0x7F};
        assertEquals("//4Afw", BinaryTextUtils.getTextOrBase64(invalidUtf8));
    }

    @Test
    public void telegramDatacenterUtilsReturnsExpectedNamesAndLocations() {
        assertEquals("Pluto", TelegramDatacenterUtils.getDCName(1));
        assertEquals("Venus", TelegramDatacenterUtils.getDCName(2));
        assertEquals("Aurora", TelegramDatacenterUtils.getDCName(3));
        assertEquals("Vesta", TelegramDatacenterUtils.getDCName(4));
        assertEquals("Flora", TelegramDatacenterUtils.getDCName(5));
        assertEquals("Unknown", TelegramDatacenterUtils.getDCName(99));

        assertEquals("Miami", TelegramDatacenterUtils.getDCLocation(1));
        assertEquals("Amsterdam", TelegramDatacenterUtils.getDCLocation(2));
        assertEquals("Singapore", TelegramDatacenterUtils.getDCLocation(5));
        assertEquals("Unknown", TelegramDatacenterUtils.getDCLocation(0));
    }
}
