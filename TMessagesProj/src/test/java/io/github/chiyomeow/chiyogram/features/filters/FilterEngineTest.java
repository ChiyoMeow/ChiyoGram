package io.github.chiyomeow.chiyogram.features.filters;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;

import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;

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
}
