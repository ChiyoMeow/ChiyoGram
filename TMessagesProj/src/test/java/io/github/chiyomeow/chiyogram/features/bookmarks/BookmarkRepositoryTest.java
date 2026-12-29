package io.github.chiyomeow.chiyogram.features.bookmarks;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.Collections;
import java.util.Map;

import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.settings.backup.SettingsBackupCodec;

public class BookmarkRepositoryTest {

    private ConfigStores.InMemoryConfigStore mainStore;

    @Before
    public void setUp() {
        mainStore = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAIN);
        ConfigStores.setFactoryForTesting(name -> ConfigStores.STORE_MAIN.equals(name)
                ? mainStore
                : new ConfigStores.InMemoryConfigStore(name));
        BookmarkConfig.registerAll();
        BookmarkConfig.SHOW_ADD_TO_BOOKMARK.set(true);
        BookmarkRepository.invalidateCache();
    }

    @After
    public void tearDown() {
        BookmarkRepository.invalidateCache();
        ConfigStores.resetForTesting();
    }

    @Test
    public void userIdZeroDefersMigrationAndNeverDeletesV1Keys() {
        String v1Key = BookmarkRepository.LEGACY_KEY_PREFIX + "0_-1001234";
        mainStore.putString(v1Key, "10,20,30");

        // While userId == 0, read non-destructively without migrating or removing v1 keys.
        assertArrayEquals(new int[]{10, 20, 30},
                BookmarkRepository.getBookmarkedMessageIdsForUser(0, 0L, -1001234L));
        assertTrue(BookmarkRepository.isBookmarkedForUser(0, 0L, -1001234L, 20));
        assertEquals(Integer.valueOf(3),
                BookmarkRepository.getBookmarkedDialogsCountsForUser(0, 0L).get(-1001234L));
        assertNotNull("v1 key must not be deleted while userId == 0",
                mainStore.getString(v1Key, null));
        assertNull("v2 key must not be created under userId == 0",
                mainStore.getString(BookmarkRepository.CURRENT_KEY_PREFIX + "0_-1001234", null));

        // clearAllBookmarksForUser with userId == 0 must also be a no-op.
        BookmarkRepository.clearAllBookmarksForUser(0, 0L);
        assertEquals("10,20,30", mainStore.getString(v1Key, null));

        // Once real userId is available, v1 migrates atomically into v2 and v1 is removed.
        assertArrayEquals(new int[]{10, 20, 30},
                BookmarkRepository.getBookmarkedMessageIdsForUser(0, 777001L, -1001234L));
        assertNull(mainStore.getString(v1Key, null));
        assertEquals("10,20,30",
                mainStore.getString(BookmarkRepository.CURRENT_KEY_PREFIX + "777001_-1001234", null));
    }

    @Test
    public void v1ToV2AtomicMergePreservesOrderDeduplicatesAndCapsAtMaxPerChat() {
        String v1Key = BookmarkRepository.LEGACY_KEY_PREFIX + "1_-100999";
        String v2Key = BookmarkRepository.CURRENT_KEY_PREFIX + "888002_-100999";

        StringBuilder legacyIds = new StringBuilder();
        for (int i = 1; i <= 25; i++) {
            if (i > 1) legacyIds.append(',');
            legacyIds.append(i);
        }
        mainStore.putString(v1Key, legacyIds.toString());
        mainStore.putString(v2Key, "5,26,27,28,29,30,31,32,33,34,35");

        int[] merged = BookmarkRepository.getBookmarkedMessageIdsForUser(1, 888002L, -100999L);
        assertEquals(BookmarkRepository.MAX_PER_CHAT, merged.length);
        // 5 moved to current position, total unique = 35 -> last 30 kept (starting from 7..25 + 5,26..35)
        assertEquals(35, merged[merged.length - 1]);
        assertTrue(BookmarkRepository.isBookmarkedForUser(1, 888002L, -100999L, 5));
        assertFalse("Oldest ids beyond MAX_PER_CHAT trimmed",
                BookmarkRepository.isBookmarkedForUser(1, 888002L, -100999L, 1));
        assertNull("Legacy v1 key removed after merge", mainStore.getString(v1Key, null));
    }

    @Test
    public void perAccountIsolationAndSingleOwnerCacheEviction() {
        long userA = 100001L;
        long userB = 200002L;
        long dialog = -100555L;

        assertEquals(BookmarkToggleResult.ADDED,
                BookmarkRepository.toggleBookmarksForUser(0, userA, dialog, new int[]{11, 22}));
        assertEquals(BookmarkToggleResult.ADDED,
                BookmarkRepository.toggleBookmarksForUser(1, userB, dialog, new int[]{33, 44}));

        assertArrayEquals(new int[]{11, 22},
                BookmarkRepository.getBookmarkedMessageIdsForUser(0, userA, dialog));
        assertArrayEquals(new int[]{33, 44},
                BookmarkRepository.getBookmarkedMessageIdsForUser(1, userB, dialog));

        // Clearing account 0 (userA) must NOT affect account 1 (userB).
        BookmarkRepository.clearAllBookmarksForUser(0, userA);
        assertArrayEquals(new int[0],
                BookmarkRepository.getBookmarkedMessageIdsForUser(0, userA, dialog));
        assertArrayEquals(new int[]{33, 44},
                BookmarkRepository.getBookmarkedMessageIdsForUser(1, userB, dialog));
    }

    @Test
    public void invalidateCacheClearsBothEntryCacheAndMigrationMarkersForRestore() {
        long userId = 555111L;
        long dialog = -100777L;

        // First access marks account 0 as already migrated to userId.
        assertArrayEquals(new int[0],
                BookmarkRepository.getBookmarkedMessageIdsForUser(0, userId, dialog));

        // Simulate backup restore writing a legacy v1 key directly into ConfigStore.
        String v1Key = BookmarkRepository.LEGACY_KEY_PREFIX + "0_" + dialog;
        mainStore.putString(v1Key, "101,102");

        // Invalidate cache (as SettingsBackupHelper does after restore) -> must re-run migration!
        BookmarkRepository.invalidateCache();
        int[] restored = BookmarkRepository.getBookmarkedMessageIdsForUser(0, userId, dialog);
        assertArrayEquals(new int[]{101, 102}, restored);
        assertNull("Restored v1 key migrated to v2", mainStore.getString(v1Key, null));
    }

    @Test
    public void batchAddRejectsOverflowWithoutPartialWritesAndToggleRemovesAll() {
        long userId = 333444L;
        long dialog = 42L;

        int[] initial = new int[28];
        for (int i = 0; i < 28; i++) {
            initial[i] = i + 1;
        }
        assertEquals(BookmarkToggleResult.ADDED,
                BookmarkRepository.toggleBookmarksForUser(0, userId, dialog, initial));

        // Adding 3 new IDs (28 + 3 = 31 > 30) must reject atomically with no partial writes.
        assertEquals(BookmarkToggleResult.LIMIT_REACHED,
                BookmarkRepository.toggleBookmarksForUser(0, userId, dialog, new int[]{100, 101, 102}));
        assertEquals(28, BookmarkRepository.getBookmarkedMessageIdsForUser(0, userId, dialog).length);
        assertFalse(BookmarkRepository.isBookmarkedForUser(0, userId, dialog, 100));

        // Adding 2 new IDs (28 + 2 = 30) succeeds.
        assertEquals(BookmarkToggleResult.ADDED,
                BookmarkRepository.toggleBookmarksForUser(0, userId, dialog, new int[]{100, 101}));
        assertTrue(BookmarkRepository.areAllBookmarkedForUser(0, userId, dialog, new int[]{100, 101}));

        // Toggling already-bookmarked IDs removes them.
        assertEquals(BookmarkToggleResult.REMOVED,
                BookmarkRepository.toggleBookmarksForUser(0, userId, dialog, new int[]{100, 101}));
        assertFalse(BookmarkRepository.isBookmarkedForUser(0, userId, dialog, 100));
        assertEquals(28, BookmarkRepository.getBookmarkedMessageIdsForUser(0, userId, dialog).length);
    }

    @Test
    public void bookmarkKeysRoundTripThroughSettingsBackupCodec() {
        long userId = 909090L;
        long dialog = -1004242L;
        BookmarkRepository.toggleBookmarksForUser(0, userId, dialog, new int[]{7, 8, 9});

        String json = SettingsBackupCodec.exportSettingsToJson(
                storeName -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(storeName)
                        ? mainStore.getAll()
                        : Collections.emptyMap(),
                Collections.emptySet(),
                false,
                0,
                false
        );
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        JsonObject exported = root.getAsJsonObject(SettingsBackupCodec.STORE_NEKO_CONFIG);
        String v2Key = BookmarkRepository.CURRENT_KEY_PREFIX + userId + "_" + dialog;
        assertEquals("7,8,9", exported.get(v2Key).getAsString());

        Map<String, Map<String, Object>> decoded = SettingsBackupCodec.decodeImport(
                root,
                Collections.emptyMap(),
                Collections.emptySet(),
                null
        );
        Map<String, Object> nekoValues = decoded.get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertNotNull(nekoValues);
        assertEquals("7,8,9", nekoValues.get(v2Key));

        ConfigStores.InMemoryConfigStore targetStore =
                new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAIN);
        for (Map.Entry<String, Object> entry : nekoValues.entrySet()) {
            if (entry.getValue() instanceof String s) {
                targetStore.putString(entry.getKey(), s);
            } else if (entry.getValue() instanceof Boolean b) {
                targetStore.putBoolean(entry.getKey(), b);
            }
        }

        mainStore = targetStore;
        ConfigStores.resetForTesting();
        ConfigStores.setFactoryForTesting(name -> ConfigStores.STORE_MAIN.equals(name)
                ? targetStore
                : new ConfigStores.InMemoryConfigStore(name));
        BookmarkRepository.invalidateCache();
        Map<Long, Integer> counts = BookmarkRepository.getBookmarkedDialogsCountsForUser(0, userId);
        assertEquals(Integer.valueOf(3), counts.get(dialog));
        assertArrayEquals(new int[]{7, 8, 9},
                BookmarkRepository.getBookmarkedMessageIdsForUser(0, userId, dialog));
    }
}
