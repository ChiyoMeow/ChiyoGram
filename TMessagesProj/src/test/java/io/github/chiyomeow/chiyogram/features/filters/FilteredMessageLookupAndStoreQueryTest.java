package io.github.chiyomeow.chiyogram.features.filters;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.telegram.tgnet.TLRPC;
import org.telegram.tlgen.*;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import io.github.chiyomeow.chiyogram.features.messages.TelegramMessageStoreQuery;

/**
 * Step 6C.3.3 unit tests for {@link FilteredMessageLookup} and {@link TelegramMessageStoreQuery}:
 * 20-message preview window, blocked-sender & blocked-reply skipping with reply lookup caching,
 * empty/all-filtered results, async UI-thread callback dispatch, DialogCell recycling safety,
 * ID joining, and restricted-edit retention policy.
 */
public class FilteredMessageLookupAndStoreQueryTest {

    @Test
    public void previewScanSkipsBlockedSendersRepliesAndRegexFilteredWithin20MessageWindow() {
        AtomicInteger replyLookups = new AtomicInteger(0);
        List<FilteredMessageLookup.CandidateMessage<String>> candidates = Arrays.asList(
                // 1) Sender is blocked -> skipped
                new FilteredMessageLookup.CandidateMessage<>("msg1-blocked-sender", 999L, false, 0L, 0L, null),
                // 2) Inline reply target is blocked -> skipped
                new FilteredMessageLookup.CandidateMessage<>("msg2-inline-blocked-reply", 10L, true, -100L, 50L, 999L),
                // 3) DB-looked-up reply target is blocked -> skipped (1st DB lookup for (-100, 51))
                new FilteredMessageLookup.CandidateMessage<>("msg3-db-blocked-reply-a", 10L, true, -100L, 51L, null),
                // 4) Same reply target (-100, 51) -> hits reply cache, NO second DB lookup!
                new FilteredMessageLookup.CandidateMessage<>("msg4-db-blocked-reply-b", 10L, true, -100L, 51L, null),
                // 5) Matches regex filter -> skipped
                new FilteredMessageLookup.CandidateMessage<>("msg5-regex-spam", 10L, false, 0L, 0L, null),
                // 6) Clean message -> returned!
                new FilteredMessageLookup.CandidateMessage<>("msg6-clean", 10L, false, 0L, 0L, null)
        );

        String selected = FilteredMessageLookup.selectFirstUnfilteredCandidate(
                candidates,
                true,
                peerId -> peerId == 999L,
                (dialogId, msgId) -> {
                    replyLookups.incrementAndGet();
                    return msgId == 51L ? 999L : 10L;
                },
                text -> text.contains("spam")
        );

        assertEquals("msg6-clean", selected);
        assertEquals("Duplicate reply target lookups must be served from per-query cache",
                1, replyLookups.get());
    }

    @Test
    public void previewScanStopsAt20MessageWindowAndReturnsNullWhenEmptyOrAllFiltered() {
        assertNull(FilteredMessageLookup.selectFirstUnfilteredCandidate(
                Collections.emptyList(), true, id -> false, (d, m) -> null, s -> false));

        List<FilteredMessageLookup.CandidateMessage<String>> twentyFilteredThenClean = new ArrayList<>();
        for (int i = 0; i < FilteredMessageLookup.PREVIEW_SCAN_LIMIT; i++) {
            twentyFilteredThenClean.add(new FilteredMessageLookup.CandidateMessage<>(
                    "spam-" + i, 10L, false, 0L, 0L, null));
        }
        // 21st message is clean, but outside the 20-message preview scan window.
        twentyFilteredThenClean.add(new FilteredMessageLookup.CandidateMessage<>(
                "clean-21st", 10L, false, 0L, 0L, null));

        String result = FilteredMessageLookup.selectFirstUnfilteredCandidate(
                twentyFilteredThenClean,
                true,
                id -> false,
                (d, m) -> null,
                s -> s.startsWith("spam-")
        );
        assertNull("Preview scan must honor exact 20-message limit", result);
    }

    @Test
    public void asyncLoaderDispatchesResultOnUiExecutorAndSupportsRecycledDialogCellGuard() {
        Queue<Runnable> bg = new ArrayDeque<>();
        Queue<Runnable> ui = new ArrayDeque<>();
        AtomicInteger uiCallbackCount = new AtomicInteger(0);
        AtomicReference<Long> activeDialogId = new AtomicReference<>(1001L);
        AtomicInteger appliedCount = new AtomicInteger(0);

        final long requestedDialogId = 1001L;
        FilteredMessageLookup.loadAsync(
                () -> null,
                bg::add,
                ui::add,
                result -> {
                    uiCallbackCount.incrementAndGet();
                    if (activeDialogId.get() == requestedDialogId) {
                        appliedCount.incrementAndGet();
                    }
                }
        );

        assertEquals(1, bg.size());
        assertEquals(0, ui.size());
        // Simulate DialogCell recycled to a different dialog BEFORE background work finishes.
        activeDialogId.set(2002L);

        bg.poll().run();
        assertEquals("Result must be handed to UI executor, never called on background thread", 0, uiCallbackCount.get());
        assertEquals(1, ui.size());

        ui.poll().run();
        assertEquals(1, uiCallbackCount.get());
        assertEquals("Recycled DialogCell must reject stale dialog callback", 0, appliedCount.get());
    }

    @Test
    public void restrictedEditRetentionAndIdJoinBehaveSafely() {
        TLRPC.TL_message unrestricted = new TLRPC.TL_message();
        TLRPC.TL_message newlyRestricted = new TLRPC.TL_message();
        newlyRestricted.restriction_reason = new ArrayList<>();
        newlyRestricted.restriction_reason.add(new TLGen_RestrictionReason());

        assertTrue(TelegramMessageStoreQuery.shouldKeepLocalMessageOnRestrictedEdit(unrestricted, newlyRestricted));
        assertFalse(TelegramMessageStoreQuery.shouldKeepLocalMessageOnRestrictedEdit(newlyRestricted, newlyRestricted));
        assertFalse(TelegramMessageStoreQuery.shouldKeepLocalMessageOnRestrictedEdit(unrestricted, unrestricted));
        assertFalse(TelegramMessageStoreQuery.shouldKeepLocalMessageOnRestrictedEdit(null, newlyRestricted));
        assertFalse(TelegramMessageStoreQuery.shouldKeepLocalMessageOnRestrictedEdit(unrestricted, null));

        assertEquals("", TelegramMessageStoreQuery.joinMessageIds(Collections.emptyList()));
        assertEquals("10,20,30", TelegramMessageStoreQuery.joinMessageIds(Arrays.asList(10, null, 20, 30)));
    }
}
