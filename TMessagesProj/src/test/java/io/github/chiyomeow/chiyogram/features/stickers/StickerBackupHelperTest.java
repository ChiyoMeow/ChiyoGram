package io.github.chiyomeow.chiyogram.features.stickers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;
import org.telegram.tgnet.TLRPC;
import org.telegram.tlgen.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Pure-JVM tests for {@link StickerBackupHelper} covering lossless array exports (duplicate
 * display titles), legacy v1 object backup compatibility, and archived sticker pagination
 * success/failure/cancellation states.
 */
public class StickerBackupHelperTest {

    @Test
    public void exportPreservesDuplicateTitlesInArrayFormatAndRoundTripsInReverseOrder() {
        TLRPC.TL_stickerSet first = new TLRPC.TL_stickerSet();
        first.title = "sample";
        first.short_name = "pack_a";

        TLRPC.TL_stickerSet second = new TLRPC.TL_stickerSet();
        second.title = "sample";
        second.short_name = "pack_b";

        TLRPC.TL_stickerSet third = new TLRPC.TL_stickerSet();
        third.title = "Dogs";
        third.short_name = "dogs_pack";

        JsonObject exported = StickerBackupHelper.exportStickers(Arrays.asList(first, second, third));
        assertEquals(StickerBackupHelper.FORMAT_VERSION_ARRAY,
                exported.get(StickerBackupHelper.KEY_VERSION).getAsInt());
        JsonArray sets = exported.getAsJsonArray(StickerBackupHelper.KEY_STICKER_SETS);
        assertEquals(3, sets.size());

        List<StickerBackupHelper.StickerEntry> entries =
                StickerBackupHelper.parseBackupEntries(exported, StickerBackupHelper.KEY_STICKER_SETS);
        assertEquals(3, entries.size());
        assertEquals(new StickerBackupHelper.StickerEntry("Dogs", "dogs_pack"), entries.get(0));
        assertEquals(new StickerBackupHelper.StickerEntry("sample", "pack_b"), entries.get(1));
        assertEquals(new StickerBackupHelper.StickerEntry("sample", "pack_a"), entries.get(2));
    }

    @Test
    public void parseBackupEntriesRemainsCompatibleWithLegacyV1ObjectBackupsAndSkipsMalformed() {
        JsonObject legacy = JsonParser.parseString(
                "{\"stickerSets\":{\"Cats\":\"cats_pack\",\"Dogs\":\"dogs_pack\",\"empty\":\"\",\"num\":123,\"obj\":{}}}"
        ).getAsJsonObject();

        List<StickerBackupHelper.StickerEntry> entries =
                StickerBackupHelper.parseBackupEntries(legacy, StickerBackupHelper.KEY_STICKER_SETS);
        assertEquals(2, entries.size());
        assertEquals(new StickerBackupHelper.StickerEntry("Dogs", "dogs_pack"), entries.get(0));
        assertEquals(new StickerBackupHelper.StickerEntry("Cats", "cats_pack"), entries.get(1));
        assertTrue(StickerBackupHelper.parseBackupEntries(legacy, StickerBackupHelper.KEY_ARCHIVED_STICKERS).isEmpty());
    }

    @Test
    public void archivedPaginationSucceedsAcrossMultiplePages() {
        AtomicInteger pageCalls = new AtomicInteger(0);
        StickerBackupHelper.ArchivedLoadResult result = StickerBackupHelper.loadArchivedStickers(
                (offsetId, limit, cb) -> {
                    int call = pageCalls.incrementAndGet();
                    if (call == 1) {
                        assertEquals(0L, offsetId);
                        cb.onSuccess(buildCoveredPage(1L, StickerBackupHelper.ARCHIVED_PAGE_SIZE));
                    } else {
                        assertEquals(100L, offsetId);
                        cb.onSuccess(buildCoveredPage(101L, 12));
                    }
                },
                new AtomicBoolean(false)
        );

        assertEquals(StickerBackupHelper.LoadStatus.SUCCESS, result.status());
        assertEquals(2, pageCalls.get());
        assertEquals(112, result.sets().size());
    }

    @Test
    public void archivedPaginationFailsExplicitlyOnFirstOrSecondPageRpcError() {
        // Page 1 error -> FAILED (never silent empty export).
        StickerBackupHelper.ArchivedLoadResult firstPageFail = StickerBackupHelper.loadArchivedStickers(
                (offsetId, limit, cb) -> cb.onError(500, "INTERNAL"),
                new AtomicBoolean(false)
        );
        assertEquals(StickerBackupHelper.LoadStatus.FAILED, firstPageFail.status());
        assertTrue(firstPageFail.sets().isEmpty());
        assertNotNull(firstPageFail.errorMessage());

        // Page 2 error after 100 items -> FAILED (never silent truncated 100-item export).
        AtomicInteger pageCalls = new AtomicInteger(0);
        StickerBackupHelper.ArchivedLoadResult secondPageFail = StickerBackupHelper.loadArchivedStickers(
                (offsetId, limit, cb) -> {
                    if (pageCalls.incrementAndGet() == 1) {
                        cb.onSuccess(buildCoveredPage(1L, StickerBackupHelper.ARCHIVED_PAGE_SIZE));
                    } else {
                        cb.onError(420, "FLOOD_WAIT_10");
                    }
                },
                new AtomicBoolean(false)
        );
        assertEquals(StickerBackupHelper.LoadStatus.FAILED, secondPageFail.status());
        assertTrue(secondPageFail.sets().isEmpty());
        assertTrue(secondPageFail.errorMessage().contains("FLOOD_WAIT_10"));
    }

    @Test
    public void archivedPaginationHonorsCancellationAndStopsFetchingNextPage() {
        AtomicBoolean cancelled = new AtomicBoolean(false);
        AtomicInteger pageCalls = new AtomicInteger(0);
        StickerBackupHelper.ArchivedLoadResult cancelledResult = StickerBackupHelper.loadArchivedStickers(
                (offsetId, limit, cb) -> {
                    pageCalls.incrementAndGet();
                    cancelled.set(true);
                    cb.onSuccess(buildCoveredPage(1L, StickerBackupHelper.ARCHIVED_PAGE_SIZE));
                },
                cancelled
        );
        assertEquals(StickerBackupHelper.LoadStatus.CANCELLED, cancelledResult.status());
        assertEquals(1, pageCalls.get());
        assertTrue(cancelledResult.sets().isEmpty());
    }

    private static List<TLGen_StickerSetCovered> buildCoveredPage(long startId, int count) {
        List<TLGen_StickerSetCovered> page = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            TLGen_StickerSetCovered_stickerSetCovered covered = new TLGen_StickerSetCovered_stickerSetCovered();
            TLRPC.TL_stickerSet set = new TLRPC.TL_stickerSet();
            set.id = startId + i;
            set.title = "Pack " + (startId + i);
            set.short_name = "pack_" + (startId + i);
            covered.set = set;
            page.add(covered);
        }
        return page;
    }
}
