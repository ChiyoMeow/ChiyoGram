package io.github.chiyomeow.chiyogram.settings.search;

import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.ui.ActionBar.BaseFragment;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.function.Supplier;

import io.github.chiyomeow.chiyogram.settings.base.SettingsNavigation;

/**
 * Pure-metadata registry for modern ChiyoGram settings screens, deep-link routing, and search.
 *
 * <p>Unlike the legacy {@code SettingsHelper.onCreateSearchArray()} approach, indexing search
 * entries NEVER instantiates any {@link BaseFragment} and therefore cannot trigger UI side effects
 * or unintended preference writes. Target fragments are lazily instantiated only when the user
 * actually selects a search result or opens a deep link.
 */
public final class SettingsSearchIndex {

    public static final class RowDescriptor {
        /** Permanent logical key used in deep links and row lookup. */
        public final String rowKey;
        /** Localized title resource ID, or {@code 0} for non-searchable visual rows. */
        public final int titleResId;
        /**
         * Stable persistent search GUID offset (strictly decoupled from UI {@code UItem.id})
         * so reordering UI rows never breaks saved {@code settingsSearchRecent2} entries.
         */
        public final int searchGuidOffset;
        /** Optional visibility predicate evaluated lazily when building search entries. */
        @Nullable
        public final BooleanSupplier visibleWhen;
        /** Optional controlling parent row key to highlight when a deep link targets a hidden row. */
        @Nullable
        public final String fallbackRowKey;

        public RowDescriptor(String rowKey, int titleResId, int searchGuidOffset) {
            this(rowKey, titleResId, searchGuidOffset, null, null);
        }

        public RowDescriptor(
                String rowKey,
                int titleResId,
                int searchGuidOffset,
                @Nullable BooleanSupplier visibleWhen,
                @Nullable String fallbackRowKey
        ) {
            if (rowKey == null || rowKey.isEmpty()) {
                throw new IllegalArgumentException("rowKey must not be empty");
            }
            if (searchGuidOffset < 0) {
                throw new IllegalArgumentException("searchGuidOffset must be non-negative: " + searchGuidOffset);
            }
            this.rowKey = rowKey;
            this.titleResId = titleResId;
            this.searchGuidOffset = searchGuidOffset;
            this.visibleWhen = visibleWhen;
            this.fallbackRowKey = fallbackRowKey;
        }

        public boolean isVisible() {
            return visibleWhen == null || visibleWhen.getAsBoolean();
        }
    }

    public static final class ScreenDescriptor {
        public final String screenKey;
        public final Set<String> aliases;
        public final int baseGuid;
        public final int iconResId;
        public final int titleResId;
        @Nullable
        public final String literalTitle;
        public final List<RowDescriptor> rows;
        public final Supplier<? extends BaseFragment> fragmentFactory;
        @Nullable
        public final BooleanSupplier screenVisibleWhen;
        public final boolean exposeInPublicDeepLinks;
        private final Map<String, RowDescriptor> rowsByKey;
        private final Map<Integer, RowDescriptor> rowsByGuidOffset;

        public ScreenDescriptor(
                String screenKey,
                List<String> aliases,
                int baseGuid,
                int iconResId,
                int titleResId,
                List<RowDescriptor> rows,
                Supplier<? extends BaseFragment> fragmentFactory
        ) {
            this(screenKey, aliases, baseGuid, iconResId, titleResId, null, rows, fragmentFactory, null, true);
        }

        public ScreenDescriptor(
                String screenKey,
                List<String> aliases,
                int baseGuid,
                int iconResId,
                int titleResId,
                @Nullable String literalTitle,
                List<RowDescriptor> rows,
                Supplier<? extends BaseFragment> fragmentFactory
        ) {
            this(screenKey, aliases, baseGuid, iconResId, titleResId, literalTitle, rows, fragmentFactory, null, true);
        }

        public ScreenDescriptor(
                String screenKey,
                List<String> aliases,
                int baseGuid,
                int iconResId,
                int titleResId,
                @Nullable String literalTitle,
                List<RowDescriptor> rows,
                Supplier<? extends BaseFragment> fragmentFactory,
                @Nullable BooleanSupplier screenVisibleWhen,
                boolean exposeInPublicDeepLinks
        ) {
            if (screenKey == null || screenKey.isEmpty()) {
                throw new IllegalArgumentException("screenKey must not be empty");
            }
            this.screenKey = screenKey;
            Set<String> aliasSet = new LinkedHashSet<>();
            if (exposeInPublicDeepLinks) {
                aliasSet.add(screenKey.toLowerCase(Locale.US));
                if (aliases != null) {
                    for (String alias : aliases) {
                        if (alias != null && !alias.isEmpty()) {
                            aliasSet.add(alias.toLowerCase(Locale.US));
                        }
                    }
                }
            }
            this.aliases = Collections.unmodifiableSet(aliasSet);
            this.baseGuid = baseGuid;
            this.iconResId = iconResId;
            this.titleResId = titleResId;
            this.literalTitle = literalTitle;
            this.rows = rows == null ? Collections.emptyList() : Collections.unmodifiableList(new ArrayList<>(rows));
            this.fragmentFactory = Objects.requireNonNull(fragmentFactory, "fragmentFactory");
            this.screenVisibleWhen = screenVisibleWhen;
            this.exposeInPublicDeepLinks = exposeInPublicDeepLinks;

            Map<String, RowDescriptor> keyMap = new LinkedHashMap<>();
            Map<Integer, RowDescriptor> guidMap = new LinkedHashMap<>();
            for (RowDescriptor row : this.rows) {
                if (keyMap.put(row.rowKey, row) != null) {
                    throw new IllegalArgumentException("Duplicate rowKey in " + screenKey + ": " + row.rowKey);
                }
                if (guidMap.put(row.searchGuidOffset, row) != null) {
                    throw new IllegalArgumentException(
                            "Duplicate searchGuidOffset in " + screenKey + ": " + row.searchGuidOffset);
                }
            }
            this.rowsByKey = Collections.unmodifiableMap(keyMap);
            this.rowsByGuidOffset = Collections.unmodifiableMap(guidMap);
        }

        public boolean hasRowKey(@Nullable String rowKey) {
            return rowKey != null && rowsByKey.containsKey(rowKey);
        }

        @Nullable
        public RowDescriptor findRowByKey(@Nullable String rowKey) {
            return rowKey != null ? rowsByKey.get(rowKey) : null;
        }

        @Nullable
        public String findRowKeyByGuidOffset(int searchGuidOffset) {
            RowDescriptor row = rowsByGuidOffset.get(searchGuidOffset);
            return row != null ? row.rowKey : null;
        }

        public String resolveTitle(IntFunction<String> stringResolver) {
            if (literalTitle != null && !literalTitle.isEmpty()) {
                return literalTitle;
            }
            return titleResId != 0 ? stringResolver.apply(titleResId) : "";
        }

        public int computeSearchGuid(RowDescriptor row) {
            return baseGuid + row.searchGuidOffset;
        }

        public boolean isVisible() {
            return screenVisibleWhen == null || screenVisibleWhen.getAsBoolean();
        }

        public BaseFragment createFragment() {
            return fragmentFactory.get();
        }
    }

    private static final class GuidOwner {
        final ScreenDescriptor screen;
        final RowDescriptor row;

        GuidOwner(ScreenDescriptor screen, RowDescriptor row) {
            this.screen = screen;
            this.row = row;
        }
    }

    private static final Map<String, ScreenDescriptor> SCREENS_BY_KEY = new LinkedHashMap<>();
    private static final Map<String, ScreenDescriptor> SCREENS_BY_ALIAS = new LinkedHashMap<>();
    private static final Map<Integer, GuidOwner> OWNERS_BY_GUID = new LinkedHashMap<>();

    private SettingsSearchIndex() {
    }

    public static synchronized void register(ScreenDescriptor descriptor) {
        Objects.requireNonNull(descriptor, "descriptor");
        ScreenDescriptor existing = SCREENS_BY_KEY.get(descriptor.screenKey);
        if (existing != null && existing == descriptor) {
            return;
        }
        // Validate exact GUID uniqueness before mutating state so failed registration is atomic.
        if (descriptor.baseGuid > 0) {
            for (RowDescriptor row : descriptor.rows) {
                int guid = descriptor.computeSearchGuid(row);
                GuidOwner prior = OWNERS_BY_GUID.get(guid);
                if (prior != null && prior.screen != existing) {
                    throw new IllegalArgumentException(
                            "Duplicate settings search GUID " + guid + " between "
                                    + prior.screen.screenKey + " and " + descriptor.screenKey);
                }
            }
        }
        if (existing != null) {
            // Replace previous registration with same key cleanly (e.g. during tests).
            for (String oldAlias : existing.aliases) {
                SCREENS_BY_ALIAS.remove(oldAlias);
            }
            if (existing.baseGuid > 0) {
                for (RowDescriptor oldRow : existing.rows) {
                    OWNERS_BY_GUID.remove(existing.computeSearchGuid(oldRow));
                }
            }
        }
        SCREENS_BY_KEY.put(descriptor.screenKey, descriptor);
        if (descriptor.exposeInPublicDeepLinks) {
            for (String alias : descriptor.aliases) {
                SCREENS_BY_ALIAS.put(alias, descriptor);
            }
        }
        if (descriptor.baseGuid > 0) {
            for (RowDescriptor row : descriptor.rows) {
                OWNERS_BY_GUID.put(descriptor.computeSearchGuid(row), new GuidOwner(descriptor, row));
            }
        }
    }

    public static synchronized void clearForTesting() {
        SCREENS_BY_KEY.clear();
        SCREENS_BY_ALIAS.clear();
        OWNERS_BY_GUID.clear();
    }

    @Nullable
    public static synchronized ScreenDescriptor findByAlias(@Nullable String segment) {
        if (segment == null || segment.isEmpty()) {
            return null;
        }
        return SCREENS_BY_ALIAS.get(segment.toLowerCase(Locale.US));
    }

    @Nullable
    public static synchronized ScreenDescriptor findByKey(@Nullable String screenKey) {
        if (screenKey == null || screenKey.isEmpty()) {
            return null;
        }
        return SCREENS_BY_KEY.get(screenKey);
    }

    public static synchronized boolean hasRow(@Nullable String screenKey, @Nullable String rowKey) {
        ScreenDescriptor descriptor = findByKey(screenKey);
        return descriptor != null && descriptor.hasRowKey(rowKey);
    }

    @Nullable
    public static synchronized ScreenDescriptor findScreenOwningRow(@Nullable String rowKey) {
        if (rowKey == null || rowKey.isEmpty()) {
            return null;
        }
        for (ScreenDescriptor descriptor : SCREENS_BY_KEY.values()) {
            if (descriptor.hasRowKey(rowKey)) {
                return descriptor;
            }
        }
        return null;
    }

    public static synchronized List<ScreenDescriptor> getAllScreens() {
        return Collections.unmodifiableList(new ArrayList<>(SCREENS_BY_KEY.values()));
    }

    /**
     * Checks whether a settings search {@code guid} belongs to a currently visible ChiyoGram
     * screen and row using exact GUID ownership ({@code baseGuid + searchGuidOffset}). GUIDs that
     * do not belong to any registered ChiyoGram row return {@code true} so upstream Telegram
     * search entries remain unaffected.
     */
    public static synchronized boolean isGuidVisible(int guid) {
        GuidOwner owner = OWNERS_BY_GUID.get(guid);
        if (owner == null) {
            return true;
        }
        return owner.screen.isVisible() && owner.row.isVisible();
    }

    /**
     * Returns a filtered copy of cached {@link SettingsSearchResult} entries containing only
     * results whose owning screen and row are currently visible.
     */
    public static ArrayList<SettingsSearchResult> filterVisibleResults(List<SettingsSearchResult> results) {
        ArrayList<SettingsSearchResult> visible = new ArrayList<>();
        if (results == null) {
            return visible;
        }
        for (SettingsSearchResult r : results) {
            if (r != null && isGuidVisible(r.guid)) {
                visible.add(r);
            }
        }
        return visible;
    }

    /**
     * Builds searchable entries for all registered screens without instantiating any fragment.
     */
    public static ArrayList<SettingsSearchResult> buildSearchResults(
            String rootTitle,
            IntFunction<String> stringResolver,
            Consumer<BaseFragment> presenter,
            Consumer<Runnable> uiPoster
    ) {
        ArrayList<SettingsSearchResult> results = new ArrayList<>();
        for (ScreenDescriptor screen : getAllScreens()) {
            if (!screen.isVisible()) {
                continue;
            }
            String screenTitle = screen.resolveTitle(stringResolver);
            if (screenTitle == null || screenTitle.isEmpty()) {
                continue;
            }
            for (RowDescriptor row : screen.rows) {
                if (row.titleResId == 0 || !row.isVisible()) {
                    continue;
                }
                String rowTitle = stringResolver.apply(row.titleResId);
                if (rowTitle == null || rowTitle.isEmpty() || rowTitle.startsWith("LOC_ERR:")) {
                    continue;
                }
                int guid = screen.computeSearchGuid(row);
                String targetRowKey = row.rowKey;
                Runnable open = () -> {
                    if (!screen.isVisible() || !row.isVisible()) {
                        return;
                    }
                    BaseFragment fragment = screen.createFragment();
                    presenter.accept(fragment);
                    if (fragment instanceof SettingsNavigation nav) {
                        uiPoster.accept(() -> nav.scrollToRow(targetRowKey, null));
                    }
                };
                results.add(new SettingsSearchResult(
                        guid,
                        rowTitle,
                        rootTitle,
                        screenTitle,
                        screen.iconResId,
                        open
                ));
            }
        }
        return results;
    }

    public static ArrayList<SettingsSearchResult> buildSearchResults(
            String rootTitle,
            IntFunction<String> stringResolver,
            Consumer<BaseFragment> presenter
    ) {
        return buildSearchResults(rootTitle, stringResolver, presenter, AndroidUtilities::runOnUIThread);
    }

    public static List<String> aliases(String... values) {
        return values == null ? Collections.emptyList() : Arrays.asList(values);
    }
}
