package io.github.chiyomeow.chiyogram.features.stickers;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;
import org.telegram.tgnet.TLRPC;

import java.util.Arrays;
import java.util.List;

/**
 * Pure-JVM tests for {@link StickerBackupHelper} JSON export/import serialization.
 */
public class StickerBackupHelperTest {

    @Test
    public void exportAndParseRoundTripsInReverseInstallOrder() {
        TLRPC.TL_stickerSet first = new TLRPC.TL_stickerSet();
        first.title = "Cats";
        first.short_name = "cats_pack";

        TLRPC.TL_stickerSet second = new TLRPC.TL_stickerSet();
        second.title = "Dogs";
        second.short_name = "dogs_pack";

        JsonObject exported = StickerBackupHelper.exportStickers(Arrays.asList(first, second));
        JsonObject sets = exported.getAsJsonObject(StickerBackupHelper.KEY_STICKER_SETS);
        assertEquals("cats_pack", sets.get("Cats").getAsString());
        assertEquals("dogs_pack", sets.get("Dogs").getAsString());

        List<StickerBackupHelper.StickerEntry> entries =
                StickerBackupHelper.parseBackupEntries(exported, StickerBackupHelper.KEY_STICKER_SETS);
        assertEquals(2, entries.size());
        assertEquals(new StickerBackupHelper.StickerEntry("Dogs", "dogs_pack"), entries.get(0));
        assertEquals(new StickerBackupHelper.StickerEntry("Cats", "cats_pack"), entries.get(1));
    }

    @Test
    public void parseBackupEntriesIgnoresMalformedOrEmptyValues() {
        JsonObject malformed = JsonParser.parseString(
                "{\"stickerSets\":{\"valid\":\"pack_a\",\"empty\":\"\",\"num\":123,\"obj\":{}}}"
        ).getAsJsonObject();

        List<StickerBackupHelper.StickerEntry> entries =
                StickerBackupHelper.parseBackupEntries(malformed, StickerBackupHelper.KEY_STICKER_SETS);
        assertEquals(1, entries.size());
        assertEquals("pack_a", entries.get(0).shortName());
        assertTrue(StickerBackupHelper.parseBackupEntries(malformed, StickerBackupHelper.KEY_ARCHIVED_STICKERS).isEmpty());
    }
}
