package io.github.chiyomeow.chiyogram.features.filters;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;

import io.github.chiyomeow.chiyogram.features.filters.model.ChatFilterEntry;
import io.github.chiyomeow.chiyogram.features.filters.model.CustomFilteredUser;
import io.github.chiyomeow.chiyogram.features.filters.model.FilterModel;

/**
 * Pure-JVM tests for {@link FilterCodec} and {@code features.filters.model.*} verifying JDK 21 +
 * Gson 2.14 clean serialization of compiled {@link FilterModel#pattern}, corrupted JSON tolerance,
 * legacy group migration, and array/TransferData bundle import/export.
 */
public class FilterCodecTest {

    @Test
    public void compiledFilterModelSerializesCleanlyUnderJdk21WithoutJsonIoException() {
        FilterModel model = new FilterModel("spam\\s+\\d+", true, true);
        model.buildPattern();
        assertNotNull(model.pattern);
        assertTrue(model.pattern.matcher("SPAM   42").find());

        // Must serialize without throwing JsonIOException on java.util.regex.Pattern#pattern.
        String json = FilterCodec.encodeSharedFilters(Collections.singletonList(model));
        assertFalse(json.contains("pattern"));

        FilterCodec.DecodedList<FilterModel> decoded = FilterCodec.decodeSharedFilters(json);
        assertEquals(1, decoded.items().size());
        assertEquals("spam\\s+\\d+", decoded.items().get(0).regex);
        assertTrue(decoded.items().get(0).caseInsensitive);
        assertTrue(decoded.items().get(0).enabled);
        assertNotNull(decoded.items().get(0).pattern);
        assertTrue(decoded.items().get(0).pattern.matcher("spam 99").find());
    }

    @Test
    public void corruptedAndNullElementPayloadsDoNotThrow() {
        assertTrue(FilterCodec.decodeSharedFilters("").items().isEmpty());
        assertTrue(FilterCodec.decodeSharedFilters("[]").items().isEmpty());
        assertTrue(FilterCodec.decodeSharedFilters("[null]").items().isEmpty());
        assertTrue(FilterCodec.decodeSharedFilters("{").items().isEmpty());
        assertTrue(FilterCodec.decodeSharedFilters("[{\"enabled\":true},{\"regex\":\"ok\"}]").items().size() == 1);

        assertTrue(FilterCodec.decodeChatFilterEntries("[null,{\"dialogId\":-100,\"filters\":[null,{\"regex\":\"x\"}]}]")
                .items().get(0).filters.size() == 1);
        assertTrue(FilterCodec.decodeChatFilterEntries("{").items().isEmpty());
        assertTrue(FilterCodec.decodeLongSet("{").isEmpty());
        assertTrue(FilterCodec.decodeCustomFilteredUsers("[null,{\"id\":-5},{\"id\":123}]").ids().contains(123L));
        assertEquals(1, FilterCodec.decodeCustomFilteredUsers("[null,{\"id\":-5},{\"id\":123}]").ids().size());
    }

    @Test
    public void migratesLegacyEnabledAndDisabledGroupsOnDecode() {
        String legacyGlobal = "[{\"regex\":\"promo\",\"caseInsensitive\":true,\"enabled\":false,\"enabledGroups\":[0],\"disabledGroups\":[-100]}]";
        FilterCodec.DecodedList<FilterModel> globalDecoded = FilterCodec.decodeSharedFilters(legacyGlobal);
        assertTrue(globalDecoded.migrated());
        assertEquals(1, globalDecoded.items().size());
        assertTrue(globalDecoded.items().get(0).enabled);
        assertNull(globalDecoded.items().get(0).enabledGroups);
        assertNull(globalDecoded.items().get(0).disabledGroups);

        String legacyChat = "[{\"dialogId\":-100,\"filters\":[{\"regex\":\"promo\",\"enabled\":true,\"enabledGroups\":[0],\"disabledGroups\":[-100]}]}]";
        FilterCodec.DecodedList<ChatFilterEntry> chatDecoded = FilterCodec.decodeChatFilterEntries(legacyChat);
        assertTrue(chatDecoded.migrated());
        assertFalse(chatDecoded.items().get(0).filters.get(0).enabled);
    }

    @Test
    public void transferBundleSupportsLegacyArraysFullObjectsAndExcludesSelfUser() {
        // Legacy array format
        FilterCodec.ParsedTransferBundle legacy =
                FilterCodec.decodeTransferBundle("[null,{\"regex\":\"ads\",\"caseInsensitive\":false}]", 999L);
        assertFalse(legacy.isEmpty());
        assertEquals(1, legacy.shared().size());
        assertEquals("ads", legacy.shared().get(0).regex);

        // Full TransferData round-trip
        ArrayList<FilterModel> shared = new ArrayList<>();
        FilterModel m = new FilterModel("crypto", true, true);
        m.buildPattern();
        shared.add(m);

        ArrayList<ChatFilterEntry> chats = new ArrayList<>();
        chats.add(new ChatFilterEntry(-100500L, new ArrayList<>(Collections.singletonList(new FilterModel("scam", true, true)))));

        ArrayList<CustomFilteredUser> users = new ArrayList<>();
        CustomFilteredUser self = new CustomFilteredUser(999L);
        CustomFilteredUser other = new CustomFilteredUser(777L);
        other.username = "spammer";
        other.displayName = "  Spam Bot  ";
        users.add(self);
        users.add(other);

        ArrayList<Long> channels = new ArrayList<>();
        channels.add(-100888L);
        channels.add(42L); // invalid positive ID ignored on import

        String exported = FilterCodec.encodeTransferBundle(shared, chats, users, channels);
        FilterCodec.ParsedTransferBundle parsed = FilterCodec.decodeTransferBundle(exported, 999L);
        assertEquals(1, parsed.shared().size());
        assertEquals(1, parsed.chats().size());
        assertEquals(-100500L, parsed.chats().get(0).dialogId);
        assertEquals(1, parsed.customFilteredUsers().size());
        assertEquals(777L, parsed.customFilteredUsers().get(0).id);
        assertEquals("Spam Bot", parsed.customFilteredUsers().get(0).displayName);
        assertEquals(Collections.singletonList(-100888L), parsed.blockedChannels());
    }

    @Test
    public void malformedTransferBundleReturnsEmptySafely() {
        assertTrue(FilterCodec.decodeTransferBundle("{broken", 1L).isEmpty());
        assertTrue(FilterCodec.decodeTransferBundle("   ", 1L).isEmpty());
        assertTrue(FilterCodec.decodeTransferBundle("[null]", 1L).isEmpty());
    }
}
