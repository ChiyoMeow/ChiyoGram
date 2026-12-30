package io.github.chiyomeow.chiyogram.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.features.privacy.passcode.PasscodeConfig;
import io.github.chiyomeow.chiyogram.features.privacy.passcode.PasscodeManager;
import io.github.chiyomeow.chiyogram.settings.screens.ChiyoSettingsRegistry;
import io.github.chiyomeow.chiyogram.settings.screens.privacy.PasscodeSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.search.SettingsSearchIndex;
import io.github.chiyomeow.chiyogram.settings.search.SettingsSearchResult;

/**
 * Step 6B.4 unit tests verifying {@link PasscodeSettingsActivity} search GUIDs, exclusion from
 * lowercase public deep-link aliases, search hiding when {@link PasscodeManager#isSettingsHidden()}
 * is toggled, stale search-result click re-validation, and read-only store invariants during indexing.
 */
public class PasscodeSettingsActivityTest {

    private ConfigStores.InMemoryConfigStore passcodeStore;
    private ConfigStores.InMemoryConfigStore mainStore;

    @Before
    public void setUp() {
        passcodeStore = new ConfigStores.InMemoryConfigStore(PasscodeConfig.STORE_PASSCODE);
        mainStore = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAIN);
        ConfigStores.setFactoryForTesting(name -> {
            if (PasscodeConfig.STORE_PASSCODE.equals(name)) {
                return passcodeStore;
            }
            if (ConfigStores.STORE_MAIN.equals(name)) {
                return mainStore;
            }
            return new ConfigStores.InMemoryConfigStore(name);
        });
        SettingsSearchIndex.clearForTesting();
        ChiyoSettingsRegistry.registerAll();
    }

    @After
    public void tearDown() {
        SettingsSearchIndex.clearForTesting();
        ConfigStores.resetForTesting();
    }

    @Test
    public void passcodeScreenIsNeverExposedViaPublicLowercaseAliasesAndDoesNotWriteSettingsHashOnIndex() {
        assertNull("Passcode screen must NOT be reachable via lowercase public alias 'passcode'",
                SettingsSearchIndex.findByAlias("passcode"));
        assertNull("Passcode screen must NOT be reachable via uppercase public alias 'PASSCODE'",
                SettingsSearchIndex.findByAlias("PASSCODE"));
        assertNotNull("Internal registry lookup by screenKey remains available",
                SettingsSearchIndex.findByKey(PasscodeSettingsActivity.SCREEN_KEY));

        // Indexing search results MUST NOT create or write settingsHash into nekopasscode!
        ArrayList<SettingsSearchResult> results = SettingsSearchIndex.buildSearchResults(
                "ChiyoSettings",
                id -> "str_" + id,
                f -> {
                },
                Runnable::run
        );
        assertTrue("Indexing search results must not touch nekopasscode store",
                passcodeStore.getAll().isEmpty());

        Set<Integer> seenGuids = new HashSet<>();
        int passcodeRows = 0;
        for (SettingsSearchResult r : results) {
            assertTrue("Duplicate GUID across settings registry: " + r.guid, seenGuids.add(r.guid));
            if (r.guid >= PasscodeSettingsActivity.BASE_GUID
                    && r.guid < PasscodeSettingsActivity.BASE_GUID + 1000) {
                passcodeRows++;
            }
        }
        assertEquals(3, passcodeRows);
    }

    @Test
    public void hidingPasscodeSettingsRemovesSearchEntriesAndBlocksStaleSearchResultClicks() {
        AtomicInteger presentedCount = new AtomicInteger(0);
        ArrayList<SettingsSearchResult> beforeHide = SettingsSearchIndex.buildSearchResults(
                "ChiyoSettings",
                id -> "str_" + id,
                f -> presentedCount.incrementAndGet(),
                Runnable::run
        );
        SettingsSearchResult stalePasscodeResult = null;
        for (SettingsSearchResult r : beforeHide) {
            if (r.guid == PasscodeSettingsActivity.BASE_GUID + 1) {
                stalePasscodeResult = r;
                break;
            }
        }
        assertNotNull("Expected visible Passcode search entry before hiding", stalePasscodeResult);

        // Hide Passcode settings!
        PasscodeManager.setHideSettings(true);

        // 1) Re-indexing search omits all Passcode settings rows!
        ArrayList<SettingsSearchResult> afterHide = SettingsSearchIndex.buildSearchResults(
                "ChiyoSettings",
                id -> "str_" + id,
                f -> presentedCount.incrementAndGet(),
                Runnable::run
        );
        for (SettingsSearchResult r : afterHide) {
            assertFalse("Hidden Passcode settings row leaked into search: " + r.guid,
                    r.guid >= PasscodeSettingsActivity.BASE_GUID
                            && r.guid < PasscodeSettingsActivity.BASE_GUID + 1000);
        }

        // 2) Clicking a stale cached result captured BEFORE hiding MUST be blocked!
        stalePasscodeResult.openRunnable.run();
        assertEquals("Stale cached Passcode search result must NOT open after hiding settings",
                0, presentedCount.get());

        // 3) Re-showing settings restores search visibility cleanly!
        PasscodeManager.setHideSettings(false);
        ArrayList<SettingsSearchResult> restored = SettingsSearchIndex.buildSearchResults(
                "ChiyoSettings",
                id -> "str_" + id,
                f -> presentedCount.incrementAndGet(),
                Runnable::run
        );
        boolean foundAgain = false;
        for (SettingsSearchResult r : restored) {
            if (r.guid == PasscodeSettingsActivity.BASE_GUID + 1) {
                foundAgain = true;
                break;
            }
        }
        assertTrue("Passcode settings row must reappear in search when unhidden", foundAgain);
    }

    @Test
    public void visibilityHelpersPruneHiddenPasscodeEntriesFromCachedResultsWhilePreservingSecretLink() {
        String secretKey = PasscodeManager.getOrCreateSettingsKey();
        ArrayList<SettingsSearchResult> cached = SettingsSearchIndex.buildSearchResults(
                "ChiyoSettings",
                id -> "str_" + id,
                f -> {
                },
                Runnable::run
        );
        int passcodeGuid = PasscodeSettingsActivity.BASE_GUID + 1;
        assertTrue(SettingsSearchIndex.isGuidVisible(passcodeGuid));
        assertTrue("Upstream Telegram GUIDs must remain visible", SettingsSearchIndex.isGuidVisible(500));

        // Hide settings -> cached results filter drops all Passcode entries while keeping other screens intact.
        PasscodeManager.setHideSettings(true);
        assertFalse(SettingsSearchIndex.isGuidVisible(passcodeGuid));
        assertFalse(SettingsSearchIndex.isGuidVisible(PasscodeSettingsActivity.BASE_GUID + 2));
        assertFalse(SettingsSearchIndex.isGuidVisible(PasscodeSettingsActivity.BASE_GUID + 3));
        assertTrue("Secret deep-link key must continue matching even while hidden from search",
                PasscodeManager.matchesSettingsKey(secretKey));

        ArrayList<SettingsSearchResult> pruned = SettingsSearchIndex.filterVisibleResults(cached);
        assertEquals(cached.size() - 3, pruned.size());
        for (SettingsSearchResult r : pruned) {
            assertFalse("Hidden Passcode GUID must be pruned from cached search list",
                    r.guid >= PasscodeSettingsActivity.BASE_GUID
                            && r.guid < PasscodeSettingsActivity.BASE_GUID + 1000);
        }

        // Unhide -> GUIDs become visible again.
        PasscodeManager.setHideSettings(false);
        assertTrue(SettingsSearchIndex.isGuidVisible(passcodeGuid));
        assertEquals(cached.size(), SettingsSearchIndex.filterVisibleResults(cached).size());
    }

    @Test
    public void narrowerHiddenScreenOwnsItsExactGuid() {
        SettingsSearchIndex.clearForTesting();
        SettingsSearchIndex.register(
                io.github.chiyomeow.chiyogram.settings.screens.BottomBarSettingsActivity.SEARCH_DESCRIPTOR);
        SettingsSearchIndex.register(new SettingsSearchIndex.ScreenDescriptor(
                "hiddenFixture", java.util.Collections.emptyList(), 19500, 1, 1, null,
                java.util.Collections.singletonList(new SettingsSearchIndex.RowDescriptor("fixture", 1, 1)),
                () -> null, () -> false, false));
        assertFalse("Hidden guid 19501 was considered visible",
                SettingsSearchIndex.isGuidVisible(19501));
        assertTrue("BottomBar own guid must stay visible",
                SettingsSearchIndex.isGuidVisible(
                        io.github.chiyomeow.chiyogram.settings.screens.BottomBarSettingsActivity.BASE_GUID + 1));
    }

    @Test
    public void duplicateSearchGuidAcrossDistinctScreensIsRejected() {
        SettingsSearchIndex.clearForTesting();
        SettingsSearchIndex.register(new SettingsSearchIndex.ScreenDescriptor(
                "screenA", java.util.Collections.emptyList(), 25000, 1, 1, null,
                java.util.Collections.singletonList(new SettingsSearchIndex.RowDescriptor("rowA", 1, 5)),
                () -> null));
        boolean threw = false;
        try {
            SettingsSearchIndex.register(new SettingsSearchIndex.ScreenDescriptor(
                    "screenB", java.util.Collections.emptyList(), 25000, 1, 1, null,
                    java.util.Collections.singletonList(new SettingsSearchIndex.RowDescriptor("rowB", 1, 5)),
                    () -> null));
        } catch (IllegalArgumentException expected) {
            threw = true;
        }
        assertTrue("Registering two distinct screens claiming the same exact GUID must fail fast", threw);
    }
}
