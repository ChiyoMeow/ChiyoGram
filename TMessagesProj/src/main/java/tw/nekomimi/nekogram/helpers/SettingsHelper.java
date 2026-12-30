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

import io.github.chiyomeow.chiyogram.features.privacy.passcode.PasscodeManager;
import io.github.chiyomeow.chiyogram.settings.base.SettingsNavigation;
import io.github.chiyomeow.chiyogram.settings.screens.AppearanceSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.ChiyoSettingsRegistry;
import io.github.chiyomeow.chiyogram.settings.screens.ExperimentalSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.GeneralSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.history.AyuSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.history.SpySettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.privacy.PasscodeSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.search.SettingsSearchIndex;
import io.github.chiyomeow.chiyogram.settings.search.SettingsSearchResult;
import tw.nekomimi.nekogram.settings.BaseNekoSettingsActivity;
import tw.nekomimi.nekogram.settings.NekoSettingsActivity;

public class SettingsHelper {

    public static void processDeepLink(Activity activity, Uri uri, Callback callback, Runnable unknown) {
        ChiyoSettingsRegistry.registerAll();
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
        SettingsNavigation chiyo_nav = null;
        if (segments.size() == 1) {
            fragment = new NekoSettingsActivity();
        } else if (PasscodeManager.matchesSettingsKey(segments.get(1))) {
            PasscodeSettingsActivity passcodeFragment = new PasscodeSettingsActivity();
            fragment = passcodeFragment;
            chiyo_nav = passcodeFragment;
        } else {
            SettingsSearchIndex.ScreenDescriptor registeredScreen = SettingsSearchIndex.findByAlias(segments.get(1));
            if (registeredScreen != null) {
                if (GeneralSettingsActivity.SCREEN_KEY.equals(registeredScreen.screenKey)
                        && !TextUtils.isEmpty(row)
                        && !registeredScreen.hasRowKey(row)) {
                    SettingsSearchIndex.ScreenDescriptor appDesc = SettingsSearchIndex.findByKey(AppearanceSettingsActivity.SCREEN_KEY);
                    if (appDesc != null && appDesc.hasRowKey(row)) {
                        registeredScreen = appDesc;
                    }
                }
                if (ExperimentalSettingsActivity.SCREEN_KEY.equals(registeredScreen.screenKey)
                        && !TextUtils.isEmpty(row)
                        && !registeredScreen.hasRowKey(row)) {
                    SettingsSearchIndex.ScreenDescriptor ayuDesc = SettingsSearchIndex.findByKey(AyuSettingsActivity.SCREEN_KEY);
                    SettingsSearchIndex.ScreenDescriptor spyDesc = SettingsSearchIndex.findByKey(SpySettingsActivity.SCREEN_KEY);
                    if (ayuDesc != null && ayuDesc.hasRowKey(row)) {
                        registeredScreen = ayuDesc;
                    } else if (spyDesc != null && spyDesc.hasRowKey(row)) {
                        registeredScreen = spyDesc;
                    }
                }
                fragment = registeredScreen.createFragment();
                if (fragment instanceof SettingsNavigation nav) {
                    chiyo_nav = nav;
                }
            } else if ("send_logs".equals(segments.get(1))) {
                sendLogs(activity, false);
                return;
            } else {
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
            }
        }
    }

    public interface Callback {
        void presentFragment(BaseFragment fragment);
    }

    public static ArrayList<SettingsSearchResult> onCreateSearchArray(Callback callback) {
        ChiyoSettingsRegistry.registerAll();
        String n_title = getString(R.string.NekoSettings);
        return SettingsSearchIndex.buildSearchResults(
                n_title,
                id -> getString(id),
                callback::presentFragment
        );
    }
}
