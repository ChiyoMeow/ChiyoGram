package tw.nekomimi.nekogram.helpers;

import static org.telegram.messenger.LocaleController.getString;
import static org.telegram.ui.ProfileActivity.sendLogs;

import android.app.Activity;
import android.net.Uri;
import android.text.TextUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.BaseFragment;

import java.util.ArrayList;
import java.util.Map;

import io.github.chiyomeow.chiyogram.settings.base.SettingsNavigation;
import io.github.chiyomeow.chiyogram.settings.search.SettingsSearchIndex;
import io.github.chiyomeow.chiyogram.settings.search.SettingsSearchResult;
import tw.nekomimi.nekogram.filters.RegexFiltersSettingActivity;
import tw.nekomimi.nekogram.settings.BaseNekoSettingsActivity;
import tw.nekomimi.nekogram.settings.BaseNekoXSettingsActivity;
import tw.nekomimi.nekogram.settings.GhostModeActivity;
import tw.nekomimi.nekogram.settings.NekoAboutActivity;
import tw.nekomimi.nekogram.settings.NekoAppearanceSettingsActivity;
import tw.nekomimi.nekogram.settings.NekoAyuSettingsActivity;
import tw.nekomimi.nekogram.settings.NekoBottomBarSettingsActivity;
import tw.nekomimi.nekogram.settings.NekoChatSettingsActivity;
import tw.nekomimi.nekogram.settings.NekoEmojiSettingsActivity;
import tw.nekomimi.nekogram.settings.NekoExperimentalSettingsActivity;
import tw.nekomimi.nekogram.settings.NekoGeneralSettingsActivity;
import tw.nekomimi.nekogram.settings.NekoPasscodeSettingsActivity;
import tw.nekomimi.nekogram.settings.NekoSettingsActivity;
import tw.nekomimi.nekogram.settings.NekoSpySettingsActivity;
import tw.nekomimi.nekogram.settings.NekoTranslatorSettingsActivity;

public class SettingsHelper {

    public static void processDeepLink(Activity activity, Uri uri, Callback callback, Runnable unknown) {
        if (uri == null) {
            unknown.run();
            return;
        }
        var segments = uri.getPathSegments();
        if (segments.isEmpty() || segments.size() > 2 || !"nasettings".equals(segments.get(0))) {
            unknown.run();
            return;
        }
        var row = uri.getQueryParameter("r");
        if (TextUtils.isEmpty(row)) {
            row = uri.getQueryParameter("row");
        }
        var value = uri.getQueryParameter("v");
        if (TextUtils.isEmpty(value)) {
            value = uri.getQueryParameter("value");
        }

        BaseFragment fragment;
        BaseNekoSettingsActivity neko_fragment = null;
        BaseNekoXSettingsActivity nekox_fragment = null;
        SettingsNavigation chiyo_nav = null;
        if (segments.size() == 1) {
            fragment = new NekoSettingsActivity();
        } else if (PasscodeHelper.getSettingsKey().equals(segments.get(1))) {
            fragment = neko_fragment = new NekoPasscodeSettingsActivity();
        } else {
            SettingsSearchIndex.ScreenDescriptor registeredScreen = SettingsSearchIndex.findByAlias(segments.get(1));
            if (registeredScreen != null) {
                fragment = registeredScreen.createFragment();
                if (fragment instanceof SettingsNavigation nav) {
                    chiyo_nav = nav;
                }
            } else switch (segments.get(1)) {
                case "about":
                    fragment = new NekoAboutActivity();
                    break;
                case "appearance":
                case "a":
                    fragment = nekox_fragment = new NekoAppearanceSettingsActivity();
                    break;
                case "bottombar":
                    fragment = nekox_fragment = new NekoBottomBarSettingsActivity();
                    break;
                case "ayu":
                case "ayumoments":
                    fragment = nekox_fragment = new NekoAyuSettingsActivity();
                    break;
                case "spy":
                    fragment = nekox_fragment = new NekoSpySettingsActivity();
                    break;
                case "ghost":
                    fragment = neko_fragment = new GhostModeActivity();
                    break;
                case "filters":
                    fragment = neko_fragment = new RegexFiltersSettingActivity();
                    break;
                case "chat":
                case "chats":
                case "c":
                    fragment = nekox_fragment = new NekoChatSettingsActivity();
                    break;
                case "experimental":
                case "e": {
                    NekoExperimentalSettingsActivity exp = new NekoExperimentalSettingsActivity();
                    if (!TextUtils.isEmpty(row) && !exp.hasRowKey(row)) {
                        NekoAyuSettingsActivity ayu = new NekoAyuSettingsActivity();
                        NekoSpySettingsActivity spy = new NekoSpySettingsActivity();
                        if (ayu.hasRowKey(row)) {
                            fragment = nekox_fragment = ayu;
                        } else if (spy.hasRowKey(row)) {
                            fragment = nekox_fragment = spy;
                        } else {
                            fragment = nekox_fragment = exp;
                        }
                    } else {
                        fragment = nekox_fragment = exp;
                    }
                    break;
                }
                case "emoji":
                    fragment = neko_fragment = new NekoEmojiSettingsActivity();
                    break;
                case "general":
                case "g": {
                    NekoGeneralSettingsActivity gen = new NekoGeneralSettingsActivity();
                    if (!TextUtils.isEmpty(row) && !gen.hasRowKey(row)) {
                        NekoAppearanceSettingsActivity app = new NekoAppearanceSettingsActivity();
                        if (app.hasRowKey(row)) {
                            fragment = nekox_fragment = app;
                        } else {
                            fragment = nekox_fragment = gen;
                        }
                    } else {
                        fragment = nekox_fragment = gen;
                    }
                    break;
                }
                case "translator":
                case "translate":
                case "t":
                    fragment = nekox_fragment = new NekoTranslatorSettingsActivity();
                    break;
                case "send_logs":
                    sendLogs(activity, false);
                    return;
                default:
                    unknown.run();
                    return;
            }
        }
        callback.presentFragment(fragment);
        if (!TextUtils.isEmpty(row)) {
            var rowFinal = row;
            if (chiyo_nav != null) {
                SettingsNavigation finalChiyoNav = chiyo_nav;
                if (!TextUtils.isEmpty(value)) {
                    String finalValue = value;
                    AndroidUtilities.runOnUIThread(() -> finalChiyoNav.importToRow(rowFinal, finalValue, unknown));
                } else {
                    AndroidUtilities.runOnUIThread(() -> finalChiyoNav.scrollToRow(rowFinal, unknown));
                }
            } else if (neko_fragment != null) {
                BaseNekoSettingsActivity finalNeko_fragment = neko_fragment;
                AndroidUtilities.runOnUIThread(() -> finalNeko_fragment.scrollToRow(rowFinal, unknown));
            } else if (nekox_fragment != null) {
                BaseNekoXSettingsActivity finalNekoX_fragment = nekox_fragment;
                if (!TextUtils.isEmpty(value)) {
                    String finalValue = value;
                    AndroidUtilities.runOnUIThread(() -> finalNekoX_fragment.importToRow(rowFinal, finalValue, unknown));
                } else {
                    AndroidUtilities.runOnUIThread(() -> finalNekoX_fragment.scrollToRow(rowFinal, unknown));
                }
            }
        }
    }

    public interface Callback {
        void presentFragment(BaseFragment fragment);
    }

    public static ArrayList<SettingsSearchResult> onCreateSearchArray(Callback callback) {
        ArrayList<SettingsSearchResult> items = new ArrayList<>();
        ArrayList<BaseNekoXSettingsActivity> fragments = new ArrayList<>();
        fragments.add(new NekoGeneralSettingsActivity());
        fragments.add(new NekoAppearanceSettingsActivity());
        fragments.add(new NekoBottomBarSettingsActivity());
        fragments.add(new NekoAyuSettingsActivity());
        fragments.add(new NekoSpySettingsActivity());
        fragments.add(new NekoChatSettingsActivity());
        fragments.add(new NekoExperimentalSettingsActivity());
        fragments.add(new NekoTranslatorSettingsActivity());

        String n_title = getString(R.string.NekoSettings);
        items.addAll(SettingsSearchIndex.buildSearchResults(
                n_title,
                id -> getString(id),
                callback::presentFragment
        ));
        for (BaseNekoXSettingsActivity fragment : fragments) {
            int uid = fragment.getBaseGuid();
            int drawable = fragment.getDrawable();
            String f_title = fragment.getTitle();
            for (Map.Entry<Integer, String> entry : fragment.getRowMapReverse().entrySet()) {
                Integer i = entry.getKey();
                String key = entry.getValue();
                if (key.equals(String.valueOf(i))) {
                    continue;
                }
                int guid = uid + i;
                String title = getString(key);
                if (title == null || title.isEmpty() || title.startsWith("LOC_ERR:")) {
                    title = fragment.getRowTitle(i);
                }
                if (title == null || title.isEmpty() || title.startsWith("LOC_ERR:")) {
                    continue;
                }
                Runnable open = () -> {
                    callback.presentFragment(fragment);
                    AndroidUtilities.runOnUIThread(() -> fragment.scrollToRow(key, null));
                };
                SettingsSearchResult result = new SettingsSearchResult(
                        guid, title, n_title, f_title, drawable, open
                );
                items.add(result);
            }
        }
        return items;
    }
}
