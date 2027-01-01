package io.github.chiyomeow.chiyogram.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.features.privacy.passcode.PasscodeConfig;
import io.github.chiyomeow.chiyogram.features.privacy.passcode.PasscodeManager;
import io.github.chiyomeow.chiyogram.settings.screens.ChiyoSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.ChiyoSettingsRegistry;
import io.github.chiyomeow.chiyogram.settings.search.ChiyoSettingsSearchController;
import io.github.chiyomeow.chiyogram.settings.search.SettingsSearchIndex;
import io.github.chiyomeow.chiyogram.settings.search.SettingsSearchResult;

/**
 * Step 6C.2 unit tests for {@link ChiyoSettingsActivity} category ordering & dynamic Passcode
 * visibility and {@link ChiyoSettingsSearchController} generation-scoped async filtering,
 * visibility re-checks on delivery & click, and highlight range computation.
 */
public class ChiyoSettingsActivityTest {

    private ConfigStores.InMemoryConfigStore mainStore;
    private ConfigStores.InMemoryConfigStore passcodeStore;

    @Before
    public void setUp() {
        mainStore = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAIN);
        passcodeStore = new ConfigStores.InMemoryConfigStore(PasscodeConfig.STORE_PASSCODE);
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
    public void categoryListPreservesExactOrderAndHidesPasscodeWhenConfigured() {
        List<String> visibleKeys = ChiyoSettingsActivity.buildVisiblePrimaryCategories(false)
                .stream()
                .map(c -> c.rowKey)
                .collect(Collectors.toList());
        assertEquals(
                Arrays.asList("general", "appearance", "ayu", "translator", "chat", "passcode", "experimental"),
                visibleKeys
        );

        List<String> hiddenKeys = ChiyoSettingsActivity.buildVisiblePrimaryCategories(true)
                .stream()
                .map(c -> c.rowKey)
                .collect(Collectors.toList());
        assertEquals(
                Arrays.asList("general", "appearance", "ayu", "translator", "chat", "experimental"),
                hiddenKeys
        );
    }

    @Test
    public void staleAsyncSearchCannotBackfillHiddenPasscodeAfterVisibilityChange() {
        AtomicBoolean passcodeVisible = new AtomicBoolean(true);
        AtomicInteger openedPasscode = new AtomicInteger(0);
        AtomicInteger uiUpdates = new AtomicInteger(0);

        SettingsSearchResult generalRow = new SettingsSearchResult(
                12001, "General Option", "Chiyo-Settings", "General", 0, () -> {
        });
        SettingsSearchResult passcodeRow = new SettingsSearchResult(
                15001, "Passcode Lock", "Chiyo-Settings", "Passcode", 0, openedPasscode::incrementAndGet);

        Queue<Runnable> bgQueue = new ArrayDeque<>();
        Queue<Runnable> uiQueue = new ArrayDeque<>();

        ChiyoSettingsSearchController controller = new ChiyoSettingsSearchController(
                () -> passcodeVisible.get()
                        ? Arrays.asList(generalRow, passcodeRow)
                        : Collections.singletonList(generalRow),
                guid -> guid != 15001 || passcodeVisible.get(),
                bgQueue::add,
                uiQueue::add,
                uiUpdates::incrementAndGet
        );

        controller.onSearchExpanded();
        // Drain initial expand search (empty query).
        while (!bgQueue.isEmpty()) bgQueue.poll().run();
        while (!uiQueue.isEmpty()) uiQueue.poll().run();
        assertEquals(2, controller.getResults().size());

        // Start async search for "passcode" while visible, pause BEFORE background task finishes.
        controller.search("passcode");
        Runnable staleBgTask = bgQueue.poll();

        // Now user hides Passcode settings and triggers visibility refresh (new generation).
        passcodeVisible.set(false);
        controller.refreshSnapshotAndRerunIfActive();

        // Execute the NEW search first -> delivers empty results.
        Runnable freshBgTask = bgQueue.poll();
        freshBgTask.run();
        while (!uiQueue.isEmpty()) uiQueue.poll().run();
        assertTrue("Fresh search must not return hidden Passcode row", controller.getResults().isEmpty());

        // Now execute the STALE background task from gen 1 -> MUST be dropped!
        staleBgTask.run();
        while (!uiQueue.isEmpty()) uiQueue.poll().run();
        assertTrue("Stale async search must NEVER backfill hidden Passcode row",
                controller.getResults().isEmpty());

        // Direct click on a stale cached result object must ALSO be blocked!
        assertFalse("Clicking hidden cached result must be rejected", controller.openResult(passcodeRow));
        assertEquals(0, openedPasscode.get());
    }

    @Test
    public void uiDeliveryRechecksVisibilityEvenWhenHiddenBetweenWorkerAndUiDispatch() {
        AtomicBoolean passcodeVisible = new AtomicBoolean(true);
        SettingsSearchResult passcodeRow = new SettingsSearchResult(
                15002, "Passcode Panic", "Chiyo-Settings", "Passcode", 0, () -> {
        });

        Queue<Runnable> bgQueue = new ArrayDeque<>();
        Queue<Runnable> uiQueue = new ArrayDeque<>();

        ChiyoSettingsSearchController controller = new ChiyoSettingsSearchController(
                () -> Collections.singletonList(passcodeRow),
                guid -> guid != 15002 || passcodeVisible.get(),
                bgQueue::add,
                uiQueue::add,
                () -> {
                }
        );

        controller.onSearchExpanded();
        while (!bgQueue.isEmpty()) bgQueue.poll().run();
        while (!uiQueue.isEmpty()) uiQueue.poll().run();

        controller.search("panic");
        // Worker runs while visible and queues UI delivery.
        bgQueue.poll().run();
        assertEquals(1, uiQueue.size());

        // Before UI runnable executes, Passcode gets hidden (without even bumping generation yet).
        passcodeVisible.set(false);
        uiQueue.poll().run();

        assertTrue("UI delivery must re-filter hidden GUIDs before publishing results",
                controller.getResults().isEmpty());
    }

    @Test
    public void highlightRangesMatchMultiTokenCaseInsensitively() {
        List<int[]> ranges = ChiyoSettingsSearchController.computeHighlightRanges(
                "Custom Save Path", ChiyoSettingsSearchController.normalizeQuery("  PATH   save "));
        assertEquals(2, ranges.size());
        assertEquals(12, ranges.get(0)[0]);
        assertEquals(16, ranges.get(0)[1]);
        assertEquals(7, ranges.get(1)[0]);
        assertEquals(11, ranges.get(1)[1]);

        assertTrue(ChiyoSettingsSearchController.computeHighlightRanges("Title", "").isEmpty());
        assertTrue(ChiyoSettingsSearchController.computeHighlightRanges("", "abc").isEmpty());
    }

    @Test
    public void passcodeVisibilityToggleReflectedInSettingsSearchIndexGuidCheck() {
        PasscodeManager.setHideSettings(false);
        assertTrue(SettingsSearchIndex.isGuidVisible(15001));

        PasscodeManager.setHideSettings(true);
        assertFalse(SettingsSearchIndex.isGuidVisible(15001));
        assertTrue("Unrelated General GUID must stay visible", SettingsSearchIndex.isGuidVisible(12001));
    }

    @Test
    public void hidingPasscodeInvalidatesAlreadyRenderedRowsImmediately() {
        var visible = new AtomicBoolean(true);
        var row = new SettingsSearchResult(15001, "Passcode", "Root", "Lock", 0, () -> {
        });
        var visibleRow = new SettingsSearchResult(12001, "General", "Root", "General", 0, () -> {
        });
        Queue<Runnable> bg = new ArrayDeque<>();
        AtomicInteger uiNotifications = new AtomicInteger(0);
        var search = new ChiyoSettingsSearchController(
                () -> visible.get() ? Collections.singletonList(row) : Collections.emptyList(),
                guid -> guid != 15001 || visible.get(),
                bg::add,
                Runnable::run,
                uiNotifications::incrementAndGet
        );
        search.onSearchExpanded();
        bg.remove().run();
        assertEquals(1, search.getResults().size());
        int notificationsBeforeHide = uiNotifications.get();

        visible.set(false);
        search.refreshSnapshotAndRerunIfActive();
        // UI can draw again before the background queue runs.
        assertTrue("hidden title still in deliveredResults", search.getResults().isEmpty());
        assertEquals("UI must be notified synchronously when hidden rows are pruned",
                notificationsBeforeHide + 1, uiNotifications.get());

        // Also verify mixed visible + hidden rows keep visible rows while pruning hidden rows immediately.
        visible.set(true);
        Queue<Runnable> mixedBg = new ArrayDeque<>();
        AtomicInteger mixedUiNotifies = new AtomicInteger(0);
        var mixedSearch = new ChiyoSettingsSearchController(
                () -> visible.get() ? Arrays.asList(visibleRow, row) : Collections.singletonList(visibleRow),
                guid -> guid != 15001 || visible.get(),
                mixedBg::add,
                Runnable::run,
                mixedUiNotifies::incrementAndGet
        );
        mixedSearch.onSearchExpanded();
        mixedBg.remove().run();
        assertEquals(2, mixedSearch.getResults().size());
        int beforeMixedHide = mixedUiNotifies.get();

        visible.set(false);
        mixedSearch.refreshSnapshotAndRerunIfActive();
        assertEquals(1, mixedSearch.getResults().size());
        assertEquals(12001, mixedSearch.getResults().get(0).guid);
        assertEquals(beforeMixedHide + 1, mixedUiNotifies.get());
    }
}
