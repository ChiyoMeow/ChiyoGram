package io.github.chiyomeow.chiyogram.settings.search;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntPredicate;
import java.util.function.Supplier;

/**
 * Pure-Java-testable in-page search controller for {@code ChiyoSettingsActivity}.
 *
 * <p>Guarantees:
 * <ul>
 *   <li>Uses immutable snapshots of {@link SettingsSearchResult} entries (never mutated in-place
 *       while background filtering executes).</li>
 *   <li>Tracks a monotonic {@code generation} counter so stale asynchronous search results from
 *       an earlier query, visibility toggle, or account switch are discarded before updating UI.</li>
 *   <li>Re-checks {@link SettingsSearchIndex#isGuidVisible(int)} (or injected predicate) on worker
 *       filtering, UI delivery, AND click execution so hidden rows (such as Passcode) can never
 *       leak into results or open after being hidden.</li>
 * </ul>
 */
public final class ChiyoSettingsSearchController {

    private final Supplier<List<SettingsSearchResult>> snapshotLoader;
    private final IntPredicate visibilityPredicate;
    private final Executor backgroundExecutor;
    private final Executor uiExecutor;
    private final Runnable onResultsUpdated;

    private final AtomicInteger generation = new AtomicInteger(0);
    private volatile List<SettingsSearchResult> snapshot = Collections.emptyList();
    private volatile String currentQuery = "";
    private volatile boolean searchActive = false;
    private List<SettingsSearchResult> deliveredResults = Collections.emptyList();

    public ChiyoSettingsSearchController(
            @NonNull Supplier<List<SettingsSearchResult>> snapshotLoader,
            @NonNull IntPredicate visibilityPredicate,
            @NonNull Executor backgroundExecutor,
            @NonNull Executor uiExecutor,
            @NonNull Runnable onResultsUpdated
    ) {
        this.snapshotLoader = Objects.requireNonNull(snapshotLoader, "snapshotLoader");
        this.visibilityPredicate = Objects.requireNonNull(visibilityPredicate, "visibilityPredicate");
        this.backgroundExecutor = Objects.requireNonNull(backgroundExecutor, "backgroundExecutor");
        this.uiExecutor = Objects.requireNonNull(uiExecutor, "uiExecutor");
        this.onResultsUpdated = Objects.requireNonNull(onResultsUpdated, "onResultsUpdated");
    }

    public boolean isSearchActive() {
        return searchActive;
    }

    @NonNull
    public String getCurrentQuery() {
        return currentQuery;
    }

    @NonNull
    public List<SettingsSearchResult> getResults() {
        return deliveredResults;
    }

    public void onSearchExpanded() {
        searchActive = true;
        snapshot = loadImmutableSnapshot();
        search("");
    }

    public void onSearchCollapsed() {
        generation.incrementAndGet();
        searchActive = false;
        currentQuery = "";
        deliveredResults = Collections.emptyList();
        onResultsUpdated.run();
    }

    /**
     * Rebuilds the immutable snapshot and invalidates all in-flight searches. When the search
     * field is open, synchronously prunes any now-invisible rows from {@code deliveredResults}
     * and notifies the UI BEFORE dispatching the background re-match against the fresh snapshot.
     */
    public void refreshSnapshotAndRerunIfActive() {
        snapshot = loadImmutableSnapshot();
        if (searchActive) {
            pruneInvisibleDeliveredResults();
            search(currentQuery);
        } else {
            generation.incrementAndGet();
            if (!deliveredResults.isEmpty()) {
                deliveredResults = Collections.emptyList();
                onResultsUpdated.run();
            }
        }
    }

    private void pruneInvisibleDeliveredResults() {
        if (deliveredResults.isEmpty()) {
            return;
        }
        List<SettingsSearchResult> stillVisible = new ArrayList<>(deliveredResults.size());
        boolean removedAny = false;
        for (SettingsSearchResult item : deliveredResults) {
            if (item != null && visibilityPredicate.test(item.guid)) {
                stillVisible.add(item);
            } else {
                removedAny = true;
            }
        }
        if (removedAny) {
            deliveredResults = stillVisible.isEmpty()
                    ? Collections.emptyList()
                    : Collections.unmodifiableList(stillVisible);
            onResultsUpdated.run();
        }
    }

    public void search(@Nullable String rawQuery) {
        final String normalized = normalizeQuery(rawQuery);
        currentQuery = normalized;
        final int myGen = generation.incrementAndGet();
        final List<SettingsSearchResult> snap = this.snapshot;

        backgroundExecutor.execute(() -> {
            if (myGen != generation.get() || !searchActive) {
                return;
            }
            List<SettingsSearchResult> matched = filterMatches(snap, normalized, visibilityPredicate);
            if (myGen != generation.get() || !searchActive) {
                return;
            }
            uiExecutor.execute(() -> {
                if (myGen != generation.get() || !searchActive) {
                    return;
                }
                // Re-check visibility directly on UI thread before committing results.
                List<SettingsSearchResult> visibleNow = new ArrayList<>(matched.size());
                for (SettingsSearchResult item : matched) {
                    if (item != null && visibilityPredicate.test(item.guid)) {
                        visibleNow.add(item);
                    }
                }
                deliveredResults = Collections.unmodifiableList(visibleNow);
                onResultsUpdated.run();
            });
        });
    }

    /**
     * Re-verifies row visibility immediately before opening the target setting screen.
     *
     * @return {@code true} if the result was still visible and its action was invoked
     */
    public boolean openResult(@Nullable SettingsSearchResult result) {
        if (result == null) {
            return false;
        }
        if (!visibilityPredicate.test(result.guid)) {
            refreshSnapshotAndRerunIfActive();
            return false;
        }
        if (result.openRunnable != null) {
            result.openRunnable.run();
        }
        return true;
    }

    @NonNull
    public static String normalizeQuery(@Nullable String rawQuery) {
        if (rawQuery == null) {
            return "";
        }
        return rawQuery.trim().toLowerCase(Locale.ROOT);
    }

    @NonNull
    public static List<SettingsSearchResult> filterMatches(
            @NonNull List<SettingsSearchResult> source,
            @NonNull String normalizedQuery,
            @NonNull IntPredicate visibilityPredicate
    ) {
        List<SettingsSearchResult> out = new ArrayList<>();
        String[] tokens = normalizedQuery.isEmpty() ? new String[0] : normalizedQuery.split("\\s+");
        for (SettingsSearchResult item : source) {
            if (item == null || !visibilityPredicate.test(item.guid)) {
                continue;
            }
            if (tokens.length == 0) {
                out.add(item);
                continue;
            }
            String title = item.searchTitle == null ? "" : item.searchTitle.toLowerCase(Locale.ROOT);
            boolean allMatched = true;
            for (String token : tokens) {
                if (!token.isEmpty() && !title.contains(token)) {
                    allMatched = false;
                    break;
                }
            }
            if (allMatched) {
                out.add(item);
            }
        }
        return out;
    }

    /**
     * Computes non-overlapping highlight {@code [start, end]} character spans in {@code title}
     * matching whitespace-separated tokens of {@code normalizedQuery}.
     */
    @NonNull
    public static List<int[]> computeHighlightRanges(@Nullable String title, @Nullable String normalizedQuery) {
        if (title == null || title.isEmpty() || normalizedQuery == null || normalizedQuery.isEmpty()) {
            return Collections.emptyList();
        }
        String lower = title.toLowerCase(Locale.ROOT);
        String[] parts = normalizedQuery.split("\\s+");
        List<int[]> ranges = new ArrayList<>();
        for (String part : parts) {
            if (part.isEmpty()) {
                continue;
            }
            int idx = 0;
            while (true) {
                int found = lower.indexOf(part, idx);
                if (found < 0) {
                    break;
                }
                int end = found + part.length();
                if (end <= title.length()) {
                    ranges.add(new int[]{found, end});
                }
                idx = end;
            }
        }
        return ranges;
    }

    private List<SettingsSearchResult> loadImmutableSnapshot() {
        List<SettingsSearchResult> loaded = snapshotLoader.get();
        if (loaded == null || loaded.isEmpty()) {
            return Collections.emptyList();
        }
        return Collections.unmodifiableList(new ArrayList<>(loaded));
    }
}
