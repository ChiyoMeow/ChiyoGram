package io.github.chiyomeow.chiyogram.features.diagnostics;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

import io.github.chiyomeow.chiyogram.features.diagnostics.datacenter.DatacenterInfo;
import io.github.chiyomeow.chiyogram.features.diagnostics.datacenter.DatacenterNames;
import io.github.chiyomeow.chiyogram.features.diagnostics.datacenter.DatacenterProbe;

/**
 * Pure-JVM tests for extracted Telegram datacenter names, 2-minute throttle logic,
 * force-recheck behavior, in-flight guard, and ping status classification.
 */
public class DatacenterDiagnosticsTest {

    @Test
    public void datacenterNamesAndLocationsCoverDc1Through5AndUnknown() {
        assertEquals("Pluto", DatacenterNames.getDCName(1));
        assertEquals("Venus", DatacenterNames.getDCName(2));
        assertEquals("Aurora", DatacenterNames.getDCName(3));
        assertEquals("Vesta", DatacenterNames.getDCName(4));
        assertEquals("Flora", DatacenterNames.getDCName(5));
        assertEquals("Unknown", DatacenterNames.getDCName(0));
        assertEquals("Unknown", DatacenterNames.getDCName(6));

        assertEquals("Miami", DatacenterNames.getDCLocation(1));
        assertEquals("Amsterdam", DatacenterNames.getDCLocation(2));
        assertEquals("Miami", DatacenterNames.getDCLocation(3));
        assertEquals("Amsterdam", DatacenterNames.getDCLocation(4));
        assertEquals("Singapore", DatacenterNames.getDCLocation(5));
        assertEquals("Unknown", DatacenterNames.getDCLocation(99));

        assertEquals("DC5 Flora, Singapore", DatacenterNames.formatTitle(5));
        assertEquals("DC2 Venus, Amsterdam", DatacenterNames.formatTitle(2));
    }

    @Test
    public void sharedDatacenterListContainsFiveOrderedEntries() {
        List<DatacenterInfo> list = DatacenterProbe.getDatacenters();
        assertEquals(5, list.size());
        for (int dc = 1; dc <= 5; dc++) {
            assertEquals(dc, list.get(dc - 1).id);
            assertNotNull(DatacenterProbe.getDatacenter(dc));
            assertEquals(dc, DatacenterProbe.getDatacenter(dc).id);
        }
        assertNull(DatacenterProbe.getDatacenter(0));
        assertNull(DatacenterProbe.getDatacenter(6));
    }

    @Test
    public void throttleAllowsColdBootCheckBlocksWithinTwoMinutesAndHonorsForce() {
        DatacenterInfo info = new DatacenterInfo(3);

        // Even immediately after device boot (uptime < 2 min), initial check must be allowed.
        assertTrue(DatacenterProbe.beginProbe(info, 5_000L, false));
        assertTrue(info.checking);
        assertEquals(DatacenterProbe.Status.CHECKING, DatacenterProbe.classifyStatus(info));

        // In-flight probe must never stack, even on force tap.
        assertFalse(DatacenterProbe.beginProbe(info, 5_500L, false));
        assertFalse(DatacenterProbe.beginProbe(info, 5_500L, true));

        // Finish probe at t = 10_000ms.
        DatacenterProbe.completeProbe(info, 85L, 10_000L);
        assertFalse(info.checking);
        assertTrue(info.hasChecked);
        assertTrue(info.available);
        assertEquals(85L, info.ping);
        assertEquals(DatacenterProbe.Status.AVAILABLE_WITH_PING, DatacenterProbe.classifyStatus(info));

        // Auto-check within 2 minutes is throttled.
        assertFalse(DatacenterProbe.shouldProbe(info, 10_000L + DatacenterProbe.CHECK_THROTTLE_MS - 1L, false));
        assertFalse(DatacenterProbe.beginProbe(info, 50_000L, false));

        // Manual force tap bypasses 2-minute throttle.
        assertTrue(DatacenterProbe.beginProbe(info, 50_000L, true));
        assertTrue(info.checking);
        DatacenterProbe.completeProbe(info, 120L, 51_000L);

        // Auto-check after full 2 minutes is allowed again.
        assertTrue(DatacenterProbe.shouldProbe(info, 51_000L + DatacenterProbe.CHECK_THROTTLE_MS, false));
    }

    @Test
    public void pingCompletionClassifiesSlowZeroAndUnavailableStates() {
        DatacenterInfo info = new DatacenterInfo(5);

        DatacenterProbe.completeProbe(info, 1000L, 1000L);
        assertTrue(info.available);
        assertEquals(1000L, info.ping);
        assertEquals(DatacenterProbe.Status.SLOW, DatacenterProbe.classifyStatus(info));

        DatacenterProbe.completeProbe(info, 0L, 2000L);
        assertTrue(info.available);
        assertEquals(0L, info.ping);
        assertEquals(DatacenterProbe.Status.AVAILABLE, DatacenterProbe.classifyStatus(info));

        DatacenterProbe.completeProbe(info, -1L, 3000L);
        assertFalse(info.available);
        assertEquals(0L, info.ping);
        assertEquals(DatacenterProbe.Status.UNAVAILABLE, DatacenterProbe.classifyStatus(info));
    }
}
