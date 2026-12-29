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

        // Simulate backup restore writing a v2 key directly into ConfigStore.
        String v2Key = BookmarkRepository.CURRENT_KEY_PREFIX + userId + "_" + dialog;
        mainStore.putString(v2Key, "101,102");

        // Invalidate cache (as SettingsBackupHelper does after restore) -> immediately surfaces restored v2 bookmarks!
        BookmarkRepository.invalidateCache();
        int[] restored = BookmarkRepository.getBookmarkedMessageIdsForUser(0, userId, dialog);
        assertArrayEquals(new int[]{101, 102}, restored);
    }

    @Test
    public void backupRestoreSkipsAmbiguousLegacyV1BookmarksAndPreventsCrossAccountMisattribution() {
        long newAccountInSlot0 = 777L;
        long dialog = 123L;
        String legacyV1Key = BookmarkRepository.LEGACY_KEY_PREFIX + "0_" + dialog;

        // 1. Export from a store that still has unmigrated v1 bookmarks must NOT export v1 keys.
        mainStore.putString(legacyV1Key, "27,31");
        String exported = SettingsBackupCodec.exportSettingsToJson(
                s -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(s) ? mainStore.getAll() : Collections.emptyMap(),
                Collections.emptySet(),
                false,
                0,
                false
        );
        JsonObject exportedNeko = JsonParser.parseString(exported)
                .getAsJsonObject()
                .getAsJsonObject(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertFalse("Ambiguous slot-indexed v1 bookmark keys must not be exported",
                exportedNeko.has(legacyV1Key));

        // 2. Old backup JSON containing v1 bookmarks imported onto a fresh device where slot 0
        // is now occupied by user=777 must skip v1 keys, flag the warning, and NEVER assign [27,31] to user 777.
        ConfigStores.InMemoryConfigStore targetStore =
                new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAIN);
        // Existing local unmigrated v1 bookmark on another slot must ALSO remain untouched (never deleted).
        String existingLocalV1 = BookmarkRepository.LEGACY_KEY_PREFIX + "2_999";
        targetStore.putString(existingLocalV1, "55");

        JsonObject legacyBackup = JsonParser.parseString(
                "{\"nkmrcfg\":{\"ShowAddToBookmark\":true,\"" + legacyV1Key + "\":\"27,31\"}}"
        ).getAsJsonObject();
        SettingsBackupCodec.ImportPlan plan = SettingsBackupCodec.planImport(
                legacyBackup,
                Collections.emptyMap(),
                Collections.emptySet(),
                null,
                s -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(s) ? targetStore.getAll() : Collections.emptyMap()
        );
        assertTrue("Plan must report skipped ambiguous legacy v1 bookmarks", plan.ambiguousLegacyBookmarksSkipped);
        assertEquals(1, plan.skippedLegacyBookmarkCount);
        Map<String, Object> restoredNeko = plan.decodedByStore.get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertNotNull(restoredNeko);
        assertFalse("Ambiguous v1 bookmark key must NOT be written to target store",
                restoredNeko.containsKey(legacyV1Key));
        assertTrue("Non-ambiguous bookmark settings still restore cleanly",
                Boolean.TRUE.equals(restoredNeko.get(BookmarkConfig.KEY_SHOW_ADD_TO_BOOKMARK)));

        for (Map.Entry<String, Object> entry : restoredNeko.entrySet()) {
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

        assertArrayEquals("Slot-reusing account 777 MUST NOT inherit unknown v1 bookmarks",
                new int[0],
                BookmarkRepository.getBookmarkedMessageIdsForUser(0, newAccountInSlot0, dialog));
        assertEquals("Existing local v1 key on target device must remain untouched",
                "55", targetStore.getString(existingLocalV1, null));
    }

    @Test
    public void accountLogoutMigratesOwnedLocalV1BookmarksBeforeSlotReuse() {
        long accountA = 100001L;
        long accountB = 777L;
        long dialog = 123L;
        String legacyV1Key = BookmarkRepository.LEGACY_KEY_PREFIX + "0_" + dialog;
        mainStore.putString(legacyV1Key, "27,31");

        // Account A logs out of slot 0 -> local v1 keys migrate into v2_<accountA> immediately.
        BookmarkRepository.onAccountLogout(0, accountA);
        assertNull("Owned v1 key migrated on logout", mainStore.getString(legacyV1Key, null));

        // Account B later logs into slot 0 -> sees ZERO of Account A's bookmarks, while Account A retains them!
        assertArrayEquals(new int[0], BookmarkRepository.getBookmarkedMessageIdsForUser(0, accountB, dialog));
        assertArrayEquals(new int[]{27, 31}, BookmarkRepository.getBookmarkedMessageIdsForUser(1, accountA, dialog));
    }

    @Test
    public void forcedLogoutWithUnknownOwnerQuarantinesLegacyV1WithoutDeletingOrLeakingToNewUser() {
        long newAccountInSlot0 = 777L;
        long dialog = 123L;
        String legacyV1Key = BookmarkRepository.LEGACY_KEY_PREFIX + "0_" + dialog;
        String orphanKey = BookmarkRepository.ORPHANED_LEGACY_KEY_PREFIX + "0_" + dialog;
        mainStore.putString(legacyV1Key, "27,31");

        // Simulate forced logout / SESSION_REVOKE when userId is already 0 (worst-case fallback).
        BookmarkRepository.onAccountLogout(0, 0L);

        assertNull("Active v1 key must be cleared from slot 0 so new user cannot claim it",
                mainStore.getString(legacyV1Key, null));
        assertEquals("Original unowned v1 data must be preserved in quarantine rather than deleted",
                "27,31", mainStore.getString(orphanKey, null));

        // New user=777 logs into slot 0 -> MUST NOT inherit [27,31].
        assertArrayEquals(new int[0], BookmarkRepository.getBookmarkedMessageIdsForUser(0, newAccountInSlot0, dialog));

        // Orphaned quarantine keys must never be exported or imported by SettingsBackupCodec.
        String exported = SettingsBackupCodec.exportSettingsToJson(
                s -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(s) ? mainStore.getAll() : Collections.emptyMap(),
                Collections.emptySet(), false, 0, false);
        JsonObject exportedNeko = JsonParser.parseString(exported)
                .getAsJsonObject()
                .getAsJsonObject(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertFalse("Quarantined orphaned v1 keys must not be exported", exportedNeko.has(orphanKey));
    }

    @Test
    public void upgradeThenImmediateBackupMigratesConfirmedActiveSlotsAndReportsUnownedSlots() {
        long userSlot0 = 100001L;
        long userSlot1 = 200002L;
        long dialogA = -100111L;
        long dialogB = -100222L;
        long dialogUnowned = -100333L;

        // Device upgraded from legacy version with 2 active slots + 1 inactive unowned slot; user never opened bookmarks yet.
        mainStore.putString(BookmarkRepository.LEGACY_KEY_PREFIX + "0_" + dialogA, "11,12");
        mainStore.putString(BookmarkRepository.LEGACY_KEY_PREFIX + "1_" + dialogB, "21,22");
        mainStore.putString(BookmarkRepository.LEGACY_KEY_PREFIX + "2_" + dialogUnowned, "31,32");

        int skippedUnowned = BookmarkRepository.prepareLocalBookmarksForBackupExport(slot -> {
            if (slot == 0) return userSlot0;
            if (slot == 1) return userSlot1;
            return 0L;
        }, 4);

        assertEquals("Exactly 1 unowned slot v1 entry should remain skipped", 1, skippedUnowned);
        assertNull("Confirmed slot 0 v1 migrated to v2",
                mainStore.getString(BookmarkRepository.LEGACY_KEY_PREFIX + "0_" + dialogA, null));
        assertNull("Confirmed slot 1 v1 migrated to v2",
                mainStore.getString(BookmarkRepository.LEGACY_KEY_PREFIX + "1_" + dialogB, null));
        assertEquals("Unowned slot 2 v1 preserved locally",
                "31,32", mainStore.getString(BookmarkRepository.LEGACY_KEY_PREFIX + "2_" + dialogUnowned, null));

        // Exporting right after prepareLocalBookmarksForBackupExport includes BOTH active accounts' v2 bookmarks!
        String exported = SettingsBackupCodec.exportSettingsToJson(
                s -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(s) ? mainStore.getAll() : Collections.emptyMap(),
                Collections.emptySet(), false, 0, false);
        JsonObject exportedNeko = JsonParser.parseString(exported)
                .getAsJsonObject()
                .getAsJsonObject(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertEquals("11,12", exportedNeko.get(BookmarkRepository.CURRENT_KEY_PREFIX + userSlot0 + "_" + dialogA).getAsString());
        assertEquals("21,22", exportedNeko.get(BookmarkRepository.CURRENT_KEY_PREFIX + userSlot1 + "_" + dialogB).getAsString());
        assertFalse("Unowned slot 2 v1 must NOT be exported",
                exportedNeko.has(BookmarkRepository.LEGACY_KEY_PREFIX + "2_" + dialogUnowned));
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
