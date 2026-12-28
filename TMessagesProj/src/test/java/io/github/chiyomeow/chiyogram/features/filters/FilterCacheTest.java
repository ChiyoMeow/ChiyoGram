package io.github.chiyomeow.chiyogram.features.filters;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

/**
 * Pure-JVM regression tests for {@link FilterCache} verifying multi-account isolation,
 * single-vs-album separation, sibling-edit album invalidation, and account logout cleanup.
 */
public class FilterCacheTest {

    @Test
    public void singleMessageVerdictNeverPollutesAlbumVerdict() {
        FilterCache cache = new FilterCache();
        long dialogId = -100123456L;

        // First query (e.g. NotificationsController) checks single message #10 without album -> false.
        cache.putSingle(0, dialogId, 10, false);
        assertEquals(Boolean.FALSE, cache.getSingle(0, dialogId, 10));

        // Second query (e.g. ChatActivity) checks album [10, 11] where #11 has filtered caption -> miss, then true.
        assertNull("Single verdict must not satisfy album lookup", cache.getAlbum(0, dialogId, new int[]{10, 11}));
        cache.putAlbum(0, dialogId, new int[]{10, 11}, true);

        // Order-independent lookup for sibling #11 returns album verdict without altering single #10.
        assertEquals(Boolean.TRUE, cache.getAlbum(0, dialogId, new int[]{11, 10}));
        assertEquals(Boolean.FALSE, cache.getSingle(0, dialogId, 10));
    }

    @Test
    public void editingOneAlbumMemberInvalidatesAlbumForAllSiblings() {
        FilterCache cache = new FilterCache();
        long dialogId = -100999L;

        cache.putAlbum(0, dialogId, new int[]{20, 21, 22}, true);
        cache.putSingle(0, dialogId, 20, false);
        cache.putSingle(0, dialogId, 21, true);

        // Sibling #21 is edited -> album [20, 21, 22] and single #21 are evicted; unrelated single #20 stays.
        cache.invalidateMessage(0, dialogId, 21);

        assertNull("Album containing edited member must be evicted", cache.getAlbum(0, dialogId, new int[]{20, 21, 22}));
        assertNull("Edited single message must be evicted", cache.getSingle(0, dialogId, 21));
        assertEquals(Boolean.FALSE, cache.getSingle(0, dialogId, 20));
    }

    @Test
    public void accountsAreStrictlyIsolatedForIdenticalDialogAndMessageIds() {
        FilterCache cache = new FilterCache();
        long dialogId = 424242L;

        cache.putSingle(0, dialogId, 50, true);
        cache.putSingle(1, dialogId, 50, false);
        cache.putAlbum(0, dialogId, new int[]{60, 61}, true);

        assertEquals(Boolean.TRUE, cache.getSingle(0, dialogId, 50));
        assertEquals(Boolean.FALSE, cache.getSingle(1, dialogId, 50));
        assertNull("Account 1 must not inherit account 0 album verdict",
                cache.getAlbum(1, dialogId, new int[]{60, 61}));

        // Editing on account 0 must not evict account 1's cached verdict.
        cache.invalidateMessage(0, dialogId, 50);
        assertNull(cache.getSingle(0, dialogId, 50));
        assertEquals(Boolean.FALSE, cache.getSingle(1, dialogId, 50));
    }

    @Test
    public void accountLogoutClearsOnlyLoggedOutAccount() {
        FilterCache cache = new FilterCache();
        cache.putSingle(0, -100L, 1, true);
        cache.putAlbum(0, -100L, new int[]{2, 3}, true);
        cache.putSingle(1, -100L, 1, false);
        cache.putAlbum(1, -100L, new int[]{2, 3}, false);

        cache.clearAccount(0);

        assertNull(cache.getSingle(0, -100L, 1));
        assertNull(cache.getAlbum(0, -100L, new int[]{2, 3}));
        assertEquals(Boolean.FALSE, cache.getSingle(1, -100L, 1));
        assertEquals(Boolean.FALSE, cache.getAlbum(1, -100L, new int[]{2, 3}));
    }

    @Test
    public void dialogInvalidationAndLruEvictionRespectBounds() {
        FilterCache cache = new FilterCache(2);
        cache.putSingle(0, -200L, 1, true);
        cache.putSingle(0, -200L, 2, false);
        cache.putSingle(0, -200L, 3, true); // evicts LRU entry #1

        assertNull(cache.getSingle(0, -200L, 1));
        assertEquals(Boolean.FALSE, cache.getSingle(0, -200L, 2));
        assertEquals(Boolean.TRUE, cache.getSingle(0, -200L, 3));

        cache.invalidateDialogAllAccounts(-200L);
        assertNull(cache.getSingle(0, -200L, 2));
        assertNull(cache.getSingle(0, -200L, 3));
    }
}
