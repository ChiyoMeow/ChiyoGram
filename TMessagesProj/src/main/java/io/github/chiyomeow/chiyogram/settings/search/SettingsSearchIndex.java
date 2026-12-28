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
        public final String rowKey;
        public final int titleResId;
        public final int guidOffset;

        public RowDescriptor(String rowKey, int titleResId, int guidOffset) {
            if (rowKey == null || rowKey.isEmpty()) {
                throw new IllegalArgumentException("rowKey must not be empty");
            }
            this.rowKey = rowKey;
            this.titleResId = titleResId;
            this.guidOffset = guidOffset;
        }
    }

    public static final class ScreenDescriptor {
        public final String screenKey;
        public final Set<String> aliases;
        public final int baseGuid;
        public final int iconResId;
        public final int titleResId;
        public final List<RowDescriptor> rows;
        public final Supplier<? extends BaseFragment> fragmentFactory;
        private final Map<String, RowDescriptor> rowsByKey;

        public ScreenDescriptor(
                String screenKey,
                List<String> aliases,
                int baseGuid,
                int iconResId,
                int titleResId,
                List<RowDescriptor> rows,
                Supplier<? extends BaseFragment> fragmentFactory
        ) {
            if (screenKey == null || screenKey.isEmpty()) {
                throw new IllegalArgumentException("screenKey must not be empty");
            }
            this.screenKey = screenKey;
            Set<String> aliasSet = new LinkedHashSet<>();
            aliasSet.add(screenKey.toLowerCase(Locale.US));
            if (aliases != null) {
                for (String alias : aliases) {
                    if (alias != null && !alias.isEmpty()) {
                        aliasSet.add(alias.toLowerCase(Locale.US));
                    }
                }
            }
            this.aliases = Collections.unmodifiableSet(aliasSet);
            this.baseGuid = baseGuid;
            this.iconResId = iconResId;
            this.titleResId = titleResId;
            this.rows = rows == null ? Collections.emptyList() : Collections.unmodifiableList(new ArrayList<>(rows));
            this.fragmentFactory = Objects.requireNonNull(fragmentFactory, "fragmentFactory");

            Map<String, RowDescriptor> map = new LinkedHashMap<>();
            for (RowDescriptor row : this.rows) {
                if (map.put(row.rowKey, row) != null) {
                    throw new IllegalArgumentException("Duplicate rowKey in " + screenKey + ": " + row.rowKey);
                }
            }
            this.rowsByKey = Collections.unmodifiableMap(map);
        }

        public boolean hasRowKey(@Nullable String rowKey) {
            return rowKey != null && rowsByKey.containsKey(rowKey);
        }

        public BaseFragment createFragment() {
            return fragmentFactory.get();
        }
    }

    private static final Map<String, ScreenDescriptor> SCREENS_BY_KEY = new LinkedHashMap<>();
    private static final Map<String, ScreenDescriptor> SCREENS_BY_ALIAS = new LinkedHashMap<>();

    private SettingsSearchIndex() {
    }

    public static synchronized void register(ScreenDescriptor descriptor) {
        Objects.requireNonNull(descriptor, "descriptor");
        ScreenDescriptor existing = SCREENS_BY_KEY.get(descriptor.screenKey);
        if (existing != null) {
            if (existing == descriptor) {
                return;
            }
            // Replace previous registration with same key cleanly (e.g. during tests).
            for (String oldAlias : existing.aliases) {
                SCREENS_BY_ALIAS.remove(oldAlias);
            }
        }
        SCREENS_BY_KEY.put(descriptor.screenKey, descriptor);
        for (String alias : descriptor.aliases) {
            SCREENS_BY_ALIAS.put(alias, descriptor);
        }
    }

    public static synchronized void clearForTesting() {
        SCREENS_BY_KEY.clear();
        SCREENS_BY_ALIAS.clear();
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
            String screenTitle = stringResolver.apply(screen.titleResId);
            if (screenTitle == null || screenTitle.isEmpty()) {
                continue;
            }
            for (RowDescriptor row : screen.rows) {
                if (row.titleResId == 0) {
                    continue;
                }
                String rowTitle = stringResolver.apply(row.titleResId);
                if (rowTitle == null || rowTitle.isEmpty() || rowTitle.startsWith("LOC_ERR:")) {
                    continue;
                }
                int guid = screen.baseGuid + row.guidOffset;
                String targetRowKey = row.rowKey;
                Runnable open = () -> {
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
