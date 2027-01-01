package io.github.chiyomeow.chiyogram.settings.navigation;

import static org.telegram.messenger.LocaleController.getString;
import static org.telegram.ui.ProfileActivity.sendLogs;

import android.app.Activity;
import android.net.Uri;
import android.text.TextUtils;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.BaseFragment;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

import io.github.chiyomeow.chiyogram.features.privacy.passcode.PasscodeManager;
import io.github.chiyomeow.chiyogram.settings.base.SettingsNavigation;
import io.github.chiyomeow.chiyogram.settings.screens.AppearanceSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.ChiyoSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.ChiyoSettingsRegistry;
import io.github.chiyomeow.chiyogram.settings.screens.ExperimentalSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.GeneralSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.history.AyuSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.history.SpySettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.privacy.PasscodeSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.search.SettingsSearchIndex;
import io.github.chiyomeow.chiyogram.settings.search.SettingsSearchResult;

/**
 * Pure-Java-testable deep-link router and global search bridge for ChiyoGram settings,
 * replacing legacy {@code tw.nekomimi.nekogram.helpers.SettingsHelper}.
 *
 * <p>Supported entry forms:
 * <ul>
 *   <li>{@code https://t.me/nasettings[/<screen>][?r=<row>&v=<val>]}</li>
 *   <li>{@code https://t.me/n-settings[/<screen>][?r=<row>&v=<val>]}</li>
 *   <li>{@code https://t.me/chiyo-settings[/<screen>][?r=<row>&v=<val>]}</li>
 *   <li>{@code tg:neko[/<screen>]} / {@code tg://neko[/<screen>]}</li>
 *   <li>{@code tg:nasettings[/<screen>]} / {@code tg://nasettings[/<screen>]}</li>
 *   <li>{@code tg:n-settings[/<screen>]} / {@code tg://n-settings[/<screen>]}</li>
 *   <li>{@code tg:chiyo-settings[/<screen>]} / {@code tg://chiyo-settings[/<screen>]}</li>
 * </ul>
 */
public final class SettingsRouter {

    private static final Set<String> ROOT_PATH_SEGMENTS = Set.of(
            "nasettings",
            "n-settings",
            "chiyo-settings"
    );

    private static final String[][] TG_SCHEME_ALIASES = {
            {"neko", "nasettings"},
            {"nasettings", "nasettings"},
            {"n-settings", "n-settings"},
            {"chiyo-settings", "chiyo-settings"}
    };

    public interface Callback {
        void presentFragment(BaseFragment fragment);
    }

    public enum RouteKind {
        ROOT,
        SCREEN,
        PASSCODE,
        SEND_LOGS,
        UNKNOWN
    }

    public static final class ParsedRoute {
        public final RouteKind kind;
        @Nullable
        public final SettingsSearchIndex.ScreenDescriptor screen;
        @Nullable
        public final String rowKey;
        @Nullable
        public final String value;

        private ParsedRoute(
                @NonNull RouteKind kind,
                @Nullable SettingsSearchIndex.ScreenDescriptor screen,
                @Nullable String rowKey,
                @Nullable String value
        ) {
            this.kind = Objects.requireNonNull(kind, "kind");
            this.screen = screen;
            this.rowKey = rowKey;
            this.value = value;
        }

        public static ParsedRoute root(@Nullable String rowKey, @Nullable String value) {
            return new ParsedRoute(RouteKind.ROOT, null, rowKey, value);
        }

        public static ParsedRoute screen(
                @NonNull SettingsSearchIndex.ScreenDescriptor screen,
                @Nullable String rowKey,
                @Nullable String value
        ) {
            return new ParsedRoute(RouteKind.SCREEN, Objects.requireNonNull(screen, "screen"), rowKey, value);
        }

        public static ParsedRoute passcode(@Nullable String rowKey, @Nullable String value) {
            return new ParsedRoute(RouteKind.PASSCODE, null, rowKey, value);
        }

        public static ParsedRoute sendLogs() {
            return new ParsedRoute(RouteKind.SEND_LOGS, null, null, null);
        }

        public static ParsedRoute unknown() {
            return new ParsedRoute(RouteKind.UNKNOWN, null, null, null);
        }
    }

    private SettingsRouter() {
    }

    /**
     * Checks whether a leading-slash-stripped {@code t.me/<path>} string targets ChiyoGram
     * settings (with or without trailing slash or sub-segment).
     */
    public static boolean isSettingsWebPath(@Nullable String path) {
        if (path == null || path.isEmpty()) {
            return false;
        }
        String clean = path.startsWith("/") ? path.substring(1) : path;
        for (String root : ROOT_PATH_SEGMENTS) {
            if (clean.equals(root) || clean.startsWith(root + "/")) {
                return true;
            }
        }
        return false;
    }

    /**
     * Normalizes supported {@code tg:} / {@code tg://} ChiyoGram settings deep links into
     * canonical {@code tg://t.me/<root>...} form while ignoring unrelated {@code tg:} links
     * (such as {@code tg://nekobot}).
     *
     * @return normalized URL string, or {@code null} if {@code url} is not a settings deep link
     */
    @Nullable
    public static String normalizeTgSchemeUrl(@Nullable String url) {
        if (url == null || url.isEmpty()) {
            return null;
        }
        int prefixEnd;
        if (url.regionMatches(true, 0, "tg://", 0, 5)) {
            prefixEnd = 5;
        } else if (url.regionMatches(true, 0, "tg:", 0, 3)) {
            prefixEnd = 3;
        } else {
            return null;
        }
        String rest = url.substring(prefixEnd);
        for (String[] pair : TG_SCHEME_ALIASES) {
            String alias = pair[0];
            String canonicalRoot = pair[1];
            if (rest.startsWith(alias)) {
                int boundary = alias.length();
                if (rest.length() == boundary) {
                    return "tg://t.me/" + canonicalRoot;
                }
                char next = rest.charAt(boundary);
                if (next == '/' || next == '?' || next == '#') {
                    return "tg://t.me/" + canonicalRoot + rest.substring(boundary);
                }
            }
        }
        return null;
    }

    /**
     * Parses a raw URL string in pure Java (useful for JVM tests without {@code android.net.Uri}).
     */
    @NonNull
    public static ParsedRoute parseUrl(@Nullable String rawUrl) {
        if (rawUrl == null || rawUrl.isEmpty()) {
            return ParsedRoute.unknown();
        }
        String normalized = normalizeTgSchemeUrl(rawUrl);
        String effectiveUrl = normalized != null ? normalized : rawUrl;
        try {
            URI uri = URI.create(effectiveUrl);
            List<String> segments = splitPathSegments(uri.getRawPath());
            Map<String, String> query = parseQueryParams(uri.getRawQuery());
            return parseRoute(
                    segments,
                    query.get("r"),
                    query.get("row"),
                    query.get("v"),
                    query.get("value")
            );
        } catch (IllegalArgumentException e) {
            return ParsedRoute.unknown();
        }
    }

    /**
     * Resolves route target purely from pre-extracted path segments and query parameters.
     *
     * <p>Preserves exact parameter precedence ({@code r} over {@code row}, {@code v} over
     * {@code value}), legacy screen fallbacks ({@code General -> Appearance},
     * {@code Experimental -> Ayu / Spy}), and case-sensitive read-only hidden Passcode key
     * matching.
     */
    @NonNull
    public static ParsedRoute parseRoute(
            @Nullable List<String> segments,
            @Nullable String rParam,
            @Nullable String rowParam,
            @Nullable String vParam,
            @Nullable String valueParam
    ) {
        ChiyoSettingsRegistry.registerAll();
        if (segments == null || segments.isEmpty() || segments.size() > 2) {
            return ParsedRoute.unknown();
        }
        String rootSegment = segments.get(0);
        if (rootSegment == null || !ROOT_PATH_SEGMENTS.contains(rootSegment)) {
            return ParsedRoute.unknown();
        }

        String row = !isNullOrEmpty(rParam) ? rParam : (!isNullOrEmpty(rowParam) ? rowParam : null);
        String value = !isNullOrEmpty(vParam) ? vParam : (!isNullOrEmpty(valueParam) ? valueParam : null);

        if (segments.size() == 1) {
            return ParsedRoute.root(row, value);
        }

        String targetSegment = segments.get(1);
        if (isNullOrEmpty(targetSegment)) {
            return ParsedRoute.unknown();
        }

        // Hidden passcode settings key: exact case-sensitive, read-only match.
        if (PasscodeManager.matchesSettingsKey(targetSegment)) {
            return ParsedRoute.passcode(row, value);
        }

        SettingsSearchIndex.ScreenDescriptor registeredScreen = SettingsSearchIndex.findByAlias(targetSegment);
        if (registeredScreen != null) {
            if (GeneralSettingsActivity.SCREEN_KEY.equals(registeredScreen.screenKey)
                    && !isNullOrEmpty(row)
                    && !registeredScreen.hasRowKey(row)) {
                SettingsSearchIndex.ScreenDescriptor appDesc =
                        SettingsSearchIndex.findByKey(AppearanceSettingsActivity.SCREEN_KEY);
                if (appDesc != null && appDesc.hasRowKey(row)) {
                    registeredScreen = appDesc;
                }
            }
            if (ExperimentalSettingsActivity.SCREEN_KEY.equals(registeredScreen.screenKey)
                    && !isNullOrEmpty(row)
                    && !registeredScreen.hasRowKey(row)) {
                SettingsSearchIndex.ScreenDescriptor ayuDesc =
                        SettingsSearchIndex.findByKey(AyuSettingsActivity.SCREEN_KEY);
                SettingsSearchIndex.ScreenDescriptor spyDesc =
                        SettingsSearchIndex.findByKey(SpySettingsActivity.SCREEN_KEY);
                if (ayuDesc != null && ayuDesc.hasRowKey(row)) {
                    registeredScreen = ayuDesc;
                } else if (spyDesc != null && spyDesc.hasRowKey(row)) {
                    registeredScreen = spyDesc;
                }
            }
            return ParsedRoute.screen(registeredScreen, row, value);
        }

        if ("send_logs".equals(targetSegment)) {
            return ParsedRoute.sendLogs();
        }

        return ParsedRoute.unknown();
    }

    /**
     * Parses and dispatches an Android {@link Uri} deep link targeting {@link ChiyoSettingsActivity}
     * as the root settings screen.
     */
    public static void processDeepLink(
            @Nullable Activity activity,
            @Nullable Uri uri,
            @NonNull Callback callback,
            @NonNull Runnable unknown
    ) {
        processDeepLink(activity, uri, ChiyoSettingsActivity::new, callback, unknown);
    }

    /**
     * Parses and dispatches an Android {@link Uri} deep link using the supplied root settings
     * screen factory.
     */
    public static void processDeepLink(
            @Nullable Activity activity,
            @Nullable Uri uri,
            @NonNull Supplier<? extends BaseFragment> rootFactory,
            @NonNull Callback callback,
            @NonNull Runnable unknown
    ) {
        if (uri == null) {
            unknown.run();
            return;
        }
        ParsedRoute route = parseRoute(
                uri.getPathSegments(),
                uri.getQueryParameter("r"),
                uri.getQueryParameter("row"),
                uri.getQueryParameter("v"),
                uri.getQueryParameter("value")
        );
        dispatchRoute(activity, route, rootFactory, callback, unknown);
    }

    private static void dispatchRoute(
            @Nullable Activity activity,
            @NonNull ParsedRoute route,
            @NonNull Supplier<? extends BaseFragment> rootFactory,
            @NonNull Callback callback,
            @NonNull Runnable unknown
    ) {
        if (route.kind == RouteKind.UNKNOWN) {
            unknown.run();
            return;
        }
        if (route.kind == RouteKind.SEND_LOGS) {
            sendLogs(activity, false);
            return;
        }

        BaseFragment fragment;
        SettingsNavigation navigation = null;
        if (route.kind == RouteKind.ROOT) {
            fragment = rootFactory.get();
        } else if (route.kind == RouteKind.PASSCODE) {
            PasscodeSettingsActivity passcodeFragment = new PasscodeSettingsActivity();
            fragment = passcodeFragment;
            navigation = passcodeFragment;
        } else if (route.kind == RouteKind.SCREEN && route.screen != null) {
            fragment = route.screen.createFragment();
            if (fragment instanceof SettingsNavigation nav) {
                navigation = nav;
            }
        } else {
            unknown.run();
            return;
        }

        callback.presentFragment(fragment);
        if (!TextUtils.isEmpty(route.rowKey) && navigation != null) {
            final SettingsNavigation finalNav = navigation;
            final String rowFinal = route.rowKey;
            if (!TextUtils.isEmpty(route.value)) {
                final String valueFinal = route.value;
                AndroidUtilities.runOnUIThread(() -> finalNav.importToRow(rowFinal, valueFinal, unknown));
            } else {
                AndroidUtilities.runOnUIThread(() -> finalNav.scrollToRow(rowFinal, unknown));
            }
        }
    }

    /**
     * Builds the ChiyoGram settings entries integrated into Telegram's global Settings search.
     */
    @NonNull
    public static ArrayList<SettingsSearchResult> buildGlobalSearchResults(@NonNull Callback callback) {
        ChiyoSettingsRegistry.registerAll();
        String rootTitle = getString(R.string.NekoSettings);
        return SettingsSearchIndex.buildSearchResults(
                rootTitle,
                id -> getString(id),
                callback::presentFragment
        );
    }

    private static List<String> splitPathSegments(@Nullable String rawPath) {
        if (rawPath == null || rawPath.isEmpty()) {
            return Collections.emptyList();
        }
        String[] parts = rawPath.split("/");
        List<String> segments = new ArrayList<>();
        for (String part : parts) {
            if (!part.isEmpty()) {
                segments.add(urlDecode(part));
            }
        }
        return segments;
    }

    private static Map<String, String> parseQueryParams(@Nullable String rawQuery) {
        if (rawQuery == null || rawQuery.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, String> map = new LinkedHashMap<>();
        String[] pairs = rawQuery.split("&");
        for (String pair : pairs) {
            if (pair.isEmpty()) {
                continue;
            }
            int eq = pair.indexOf('=');
            String key = eq >= 0 ? urlDecode(pair.substring(0, eq)) : urlDecode(pair);
            String val = eq >= 0 ? urlDecode(pair.substring(eq + 1)) : "";
            map.putIfAbsent(key, val);
        }
        return map;
    }

    private static String urlDecode(String value) {
        try {
            return URLDecoder.decode(value, StandardCharsets.UTF_8.name());
        } catch (Exception e) {
            return value;
        }
    }

    private static boolean isNullOrEmpty(@Nullable String s) {
        return s == null || s.isEmpty();
    }
}
