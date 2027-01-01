package io.github.chiyomeow.chiyogram.features.filters;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.features.filters.model.ChatFilterEntry;
import io.github.chiyomeow.chiyogram.features.filters.model.FilterModel;
import io.github.chiyomeow.chiyogram.utils.text.MessagePlainTextExtractor;

/**
 * End-to-end pure-JVM tests for {@link FilterEngine} and {@link FilterConfig}, covering single
 * vs album cache isolation, album member edit invalidation, cross-account isolation, private-chat
 * toggle semantics, dialog exclusions, and shadow-ban/blocked-channel storage.
 */
public class FilterEngineTest {

    private ConfigStores.InMemoryConfigStore mainStore;

    @Before
    public void setUp() {
        mainStore = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAIN);
        ConfigStores.setFactoryForTesting(name -> mainStore);
        ConfigRegistry.clearForTesting();
        FilterConfig.registerAll();
        FilterEngine.rebuildCache();
    }

    @After
    public void tearDown() {
        FilterEngine.onBeforeRuleMatchForTesting = null;
        FilterEngine.onAfterRuleMatchBeforeCacheCommitForTesting = null;
        FilterEngine.rebuildCache();
        ConfigRegistry.clearForTesting();
        ConfigStores.resetForTesting();
    }

    @Test
    public void singleMessageQueryDoesNotPoisonSubsequentAlbumQueryAndEditInvalidatesAlbum() {
        FilterConfig.REGEX_FILTERS_ENABLED.set(true);
        FilterEngine.addFilter("buy\\s+now", true);

        long groupId = -100777L;
        int[] album = new int[]{101, 102};

        // 1. Single message #101 has clean text -> false.
        assertFalse(FilterEngine.evaluateText(0, groupId, 101, null, "nice sunset photo"));

        // 2. Full album [101, 102] contains matching caption on #102 -> MUST return true (not stale false!).
        assertTrue(FilterEngine.evaluateText(0, groupId, 101, album, "nice sunset photo BUY NOW"));

        // 3. Member #102 is edited to remove keyword -> querying via sibling #101 must recompute false.
        FilterEngine.onMessageEdited(0, groupId, 102);
        assertFalse(FilterEngine.evaluateText(0, groupId, 101, album, "nice sunset photo updated"));
    }

    @Test
    public void differentAccountsNeverShareCachedVerdictsAndLogoutClearsAccount() {
        FilterConfig.REGEX_FILTERS_ENABLED.set(true);
        FilterEngine.addFilter("secret-spam", true);

        long dialogId = -100888L;
        assertTrue(FilterEngine.evaluateText(0, dialogId, 55, null, "this is secret-spam"));
        assertFalse(FilterEngine.evaluateText(1, dialogId, 55, null, "clean message on account 1"));

        // Re-check account 0 hits cache, logout clears account 0 only.
        assertTrue(FilterEngine.evaluateText(0, dialogId, 55, null, "ignored because cached"));
        FilterEngine.onAccountLogout(0);
        assertFalse(FilterEngine.evaluateText(0, dialogId, 55, null, "clean after logout recompute"));
    }

    @Test
    public void privateChatToggleExcludedDialogsAndShadowBanListsWorkEndToEnd() {
        FilterConfig.REGEX_FILTERS_ENABLED.set(true);
        FilterEngine.addFilter("spam", true);

        long privateUserId = 12345L;
        assertFalse("Global filter must skip private chats when disabled",
                FilterEngine.evaluateText(0, privateUserId, 1, null, "spam"));

        FilterConfig.REGEX_FILTERS_ENABLE_IN_CHATS.set(true);
        FilterEngine.invalidateFilteredCache();
        assertTrue(FilterEngine.evaluateText(0, privateUserId, 1, null, "spam"));

        // Excluding the dialog disables filtering and invalidates dialog cache.
        FilterEngine.setDialogExcluded(privateUserId, true);
        assertFalse(FilterEngine.evaluateText(0, privateUserId, 1, null, "spam"));

        // Shadow-ban & blocked channel checks respect IgnoreBlocked flag.
        FilterEngine.blockPeer(-100999L);
        FilterEngine.setCustomFilteredUsers(new ArrayList<>(Collections.singletonList(7777L)));
        assertFalse(FilterEngine.isBlockedChannel(-100999L));
        assertFalse(FilterEngine.isCustomFilteredPeer(7777L));

        FilterConfig.IGNORE_BLOCKED.set(true);
        assertTrue(FilterEngine.isBlockedChannel(-100999L));
        assertTrue(FilterEngine.isCustomFilteredPeer(7777L));
    }

    @Test
    public void concurrentRebuildCacheNeverCausesNullPointerOnCustomFilteredReads() throws Exception {
        FilterConfig.IGNORE_BLOCKED.set(true);
        FilterEngine.setCustomFilteredUsers(new ArrayList<>(Collections.singletonList(4242L)));
        FilterEngine.blockPeer(-1004242L);

        ExecutorService pool = Executors.newFixedThreadPool(4);
        AtomicBoolean stop = new AtomicBoolean(false);
        AtomicReference<Throwable> failure = new AtomicReference<>(null);
        CountDownLatch ready = new CountDownLatch(4);
        try {
            Future<?> rebuilder = pool.submit(() -> {
                ready.countDown();
                for (int i = 0; i < 400 && failure.get() == null; i++) {
                    try {
                        FilterEngine.rebuildCache();
                    } catch (Throwable t) {
                        failure.compareAndSet(null, t);
                    }
                }
                stop.set(true);
            });

            ArrayList<Future<?>> readers = new ArrayList<>();
            for (int r = 0; r < 3; r++) {
                readers.add(pool.submit(() -> {
                    ready.countDown();
                    while (!stop.get() && failure.get() == null) {
                        try {
                            assertTrue(FilterEngine.isCustomFilteredPeer(4242L));
                            assertTrue(FilterEngine.isBlockedChannel(-1004242L));
                            assertEquals(1, FilterEngine.getCustomFilteredUsersDataList().size());
                            assertEquals(1, FilterEngine.getCustomFilteredUsersList().size());
                        } catch (Throwable t) {
                            failure.compareAndSet(null, t);
                        }
                    }
                }));
            }

            assertTrue(ready.await(5, TimeUnit.SECONDS));
            rebuilder.get(15, TimeUnit.SECONDS);
            for (Future<?> f : readers) {
                f.get(15, TimeUnit.SECONDS);
            }
            assertNull("Unexpected concurrent failure: " + failure.get(), failure.get());
        } finally {
            stop.set(true);
            pool.shutdownNow();
        }
    }

    @Test
    public void staleMatchResultCannotWriteIntoCacheAfterRuleRemoval() throws Exception {
        FilterConfig.REGEX_FILTERS_ENABLED.set(true);
        FilterEngine.addFilter("stale-keyword", true);

        long dialogId = -100555L;
        int msgId = 77;
        CountDownLatch matchedAndPaused = new CountDownLatch(1);
        CountDownLatch releaseCommit = new CountDownLatch(1);

        FilterEngine.onAfterRuleMatchBeforeCacheCommitForTesting = () -> {
            matchedAndPaused.countDown();
            try {
                releaseCommit.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Boolean> inFlight = pool.submit(() ->
                    FilterEngine.evaluateText(0, dialogId, msgId, null, "this has stale-keyword"));

            // Wait until worker finishes matching under the old rule and pauses before cache write.
            assertTrue(matchedAndPaused.await(5, TimeUnit.SECONDS));

            // Remove the only rule (clears cache and bumps epoch).
            FilterEngine.removeFilter(0);
            assertEquals(0, FilterEngine.getRegexFilters().size());

            // Clear hook so subsequent evaluation does not block, then resume old worker.
            FilterEngine.onAfterRuleMatchBeforeCacheCommitForTesting = null;
            releaseCommit.countDown();

            // Old in-flight call returned its match from the old snapshot, but MUST NOT pollute cache.
            assertTrue(inFlight.get(5, TimeUnit.SECONDS));

            // Querying the same message after removal MUST observe false (not stale cached true!).
            assertFalse("Stale verdict polluted cache after filter removal",
                    FilterEngine.evaluateText(0, dialogId, msgId, null, "this has stale-keyword"));
        } finally {
            FilterEngine.onAfterRuleMatchBeforeCacheCommitForTesting = null;
            releaseCommit.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    public void concurrentChatFilterEditsDuringMatchingNeverThrowConcurrentModification() throws Exception {
        FilterConfig.REGEX_FILTERS_ENABLED.set(true);
        long dialogId = -100666L;
        for (int i = 0; i < 20; i++) {
            FilterEngine.addChatFilter(dialogId, "pattern-" + i, true);
        }

        // Verify caller mutating returned copies cannot corrupt live snapshot.
        ArrayList<FilterModel> copy = FilterEngine.getChatFiltersForDialog(dialogId);
        copy.clear();
        assertEquals(20, FilterEngine.getChatFiltersForDialog(dialogId).size());

        ExecutorService pool = Executors.newFixedThreadPool(3);
        AtomicBoolean stop = new AtomicBoolean(false);
        AtomicReference<Throwable> failure = new AtomicReference<>(null);
        try {
            Future<?> writer = pool.submit(() -> {
                for (int i = 0; i < 200 && failure.get() == null; i++) {
                    try {
                        FilterEngine.addChatFilter(dialogId, "dynamic-" + i, true);
                        FilterEngine.editChatFilter(dialogId, 0, "edited-" + i, false);
                        FilterEngine.removeChatFilter(dialogId, 0);
                    } catch (Throwable t) {
                        failure.compareAndSet(null, t);
                    }
                }
                stop.set(true);
            });

            Future<?> matcherA = pool.submit(() -> {
                int msg = 1;
                while (!stop.get() && failure.get() == null) {
                    try {
                        FilterEngine.evaluateText(0, dialogId, msg++, null, "does not match anything");
                    } catch (Throwable t) {
                        failure.compareAndSet(null, t);
                    }
                }
            });

            Future<?> matcherB = pool.submit(() -> {
                int msg = 100000;
                while (!stop.get() && failure.get() == null) {
                    try {
                        FilterEngine.evaluateText(0, dialogId, msg++, null, "pattern-19 hit");
                    } catch (Throwable t) {
                        failure.compareAndSet(null, t);
                    }
                }
            });

            writer.get(15, TimeUnit.SECONDS);
            matcherA.get(15, TimeUnit.SECONDS);
            matcherB.get(15, TimeUnit.SECONDS);
            assertNull("Unexpected concurrent modification failure: " + failure.get(), failure.get());
        } finally {
            stop.set(true);
            pool.shutdownNow();
        }
    }

    @Test
    public void albumTextNormalizationProducesIdenticalInputRegardlessOfSelectedMember() {
        FilterConfig.REGEX_FILTERS_ENABLED.set(true);
        FilterEngine.addFilter("^spam$", false);

        MessagePlainTextExtractor.IndexedText photoA =
                new MessagePlainTextExtractor.IndexedText(201, "spam");
        MessagePlainTextExtractor.IndexedText photoB =
                new MessagePlainTextExtractor.IndexedText(202, "");
        List<MessagePlainTextExtractor.IndexedText> group = Arrays.asList(photoB, photoA);

        String textWhenPhotoASelected = MessagePlainTextExtractor.normalizeAlbumTexts(group, photoA);
        String textWhenPhotoBSelected = MessagePlainTextExtractor.normalizeAlbumTexts(group, photoB);

        assertEquals("spam", textWhenPhotoASelected);
        assertEquals("spam", textWhenPhotoBSelected);

        long dialogId = -1001234L;
        int[] albumIds = new int[]{201, 202};
        assertTrue(FilterEngine.evaluateText(0, dialogId, 201, albumIds, textWhenPhotoASelected));
        FilterEngine.invalidateFilteredCache();
        assertTrue(FilterEngine.evaluateText(0, dialogId, 202, albumIds, textWhenPhotoBSelected));

        // Multiple captioned members join cleanly with newline in deterministic msgId order.
        List<MessagePlainTextExtractor.IndexedText> multi = Arrays.asList(
                new MessagePlainTextExtractor.IndexedText(302, "second"),
                new MessagePlainTextExtractor.IndexedText(301, "first")
        );
        assertEquals("first\nsecond", MessagePlainTextExtractor.normalizeAlbumTexts(multi,
                new MessagePlainTextExtractor.IndexedText(302, "second")));
    }

    @Test
    public void transferImportAndExportPreserveChatFiltersAcrossAllAccountsAndUnloadedDialogs() {
        long account1Dialog = -1001111L;
        long account2UnloadedDialog = -1002222L;
        long incomingDialog = -1003333L;

        FilterEngine.addChatFilter(account1Dialog, "acc1-rule", true);
        FilterEngine.addChatFilter(account2UnloadedDialog, "acc2-rule", false);

        // Export must include every stored chat filter regardless of which account is active.
        String exported = FilterEngine.exportTransferBundleJson();
        FilterCodec.ParsedTransferBundle exportedParsed = FilterCodec.decodeTransferBundle(exported, 0L);
        assertEquals(2, exportedParsed.chats().size());

        // Importing a bundle targeting only incomingDialog MUST keep both existing dialogs intact.
        ArrayList<ChatFilterEntry> incomingChats = new ArrayList<>();
        incomingChats.add(new ChatFilterEntry(
                incomingDialog,
                new ArrayList<>(Collections.singletonList(new FilterModel("incoming-rule", true, true)))
        ));
        String incomingJson = FilterCodec.encodeTransferBundle(
                new ArrayList<>(), incomingChats, new ArrayList<>(), new ArrayList<>());
        FilterEngine.importTransferBundle(FilterCodec.decodeTransferBundle(incomingJson, 0L), 0L);

        assertEquals(3, FilterEngine.getChatFilterEntries().size());
        assertEquals(1, FilterEngine.getChatFiltersForDialog(account1Dialog).size());
        assertEquals("acc1-rule", FilterEngine.getChatFiltersForDialog(account1Dialog).get(0).regex);
        assertEquals(1, FilterEngine.getChatFiltersForDialog(account2UnloadedDialog).size());
        assertEquals("acc2-rule", FilterEngine.getChatFiltersForDialog(account2UnloadedDialog).get(0).regex);
        assertEquals(1, FilterEngine.getChatFiltersForDialog(incomingDialog).size());
        assertEquals("incoming-rule", FilterEngine.getChatFiltersForDialog(incomingDialog).get(0).regex);
    }
}
