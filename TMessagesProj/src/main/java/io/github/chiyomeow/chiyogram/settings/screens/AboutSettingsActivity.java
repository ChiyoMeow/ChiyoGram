package io.github.chiyomeow.chiyogram.settings.screens;

import static org.telegram.messenger.LocaleController.getString;

import android.view.View;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.browser.Browser;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.LaunchActivity;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;

import io.github.chiyomeow.chiyogram.settings.base.BaseChiyoSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.components.SettingsItems;
import io.github.chiyomeow.chiyogram.settings.search.SettingsSearchIndex;
import io.github.chiyomeow.chiyogram.ui.sheets.BottomSheetBuilder;
import io.github.chiyomeow.chiyogram.updater.GitHubUpdateManager;
import io.github.chiyomeow.chiyogram.updater.UpdateConfig;

/**
 * Modern {@code UniversalFragment}-based About screen for ChiyoGram.
 */
public class AboutSettingsActivity extends BaseChiyoSettingsActivity {

    public static final String SCREEN_KEY = "about";
    public static final int BASE_GUID = 19500;

    private static final String ANNOUNCEMENT_CHANNEL = "ChiyoGram_Channel";
    private static final String FEEDBACK_GROUP = "ChiyoGram_Chat";
    private static final String CI_CHANNEL = "ChiyoGram_CI";
    private static final String REPOSITORY_URL = "https://github.com/ChiyoMeow/ChiyoGram";

    private static final int ID_ANNOUNCEMENT = 1;
    private static final int ID_FEEDBACK = 2;
    private static final int ID_CI_CHANNEL = 3;
    private static final int ID_CHECK_UPDATE = 4;
    private static final int ID_UPDATE_CHANNEL = 5;
    private static final int ID_RELEASES = 6;
    private static final int ID_SOURCE_CODE = 7;
    private static final int ID_LICENSE = 8;
    private static final int ID_DATACENTER_STATUS = 9;

    public static final SettingsSearchIndex.ScreenDescriptor SEARCH_DESCRIPTOR =
            new SettingsSearchIndex.ScreenDescriptor(
                    SCREEN_KEY,
                    Collections.emptyList(),
                    BASE_GUID,
                    R.drawable.msg_info,
                    R.string.About,
                    Arrays.asList(
                            new SettingsSearchIndex.RowDescriptor("AnnouncementChannel", R.string.ChiyoGramAnnouncementChannel, ID_ANNOUNCEMENT),
                            new SettingsSearchIndex.RowDescriptor("FeedbackGroup", R.string.ChiyoGramFeedbackGroup, ID_FEEDBACK),
                            new SettingsSearchIndex.RowDescriptor("CiChannel", R.string.ChiyoGramCiChannel, ID_CI_CHANNEL),
                            new SettingsSearchIndex.RowDescriptor("CheckUpdate", R.string.CheckUpdate, ID_CHECK_UPDATE),
                            new SettingsSearchIndex.RowDescriptor(UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, R.string.AutoCheckUpdateSwitch, ID_UPDATE_CHANNEL),
                            new SettingsSearchIndex.RowDescriptor("Releases", R.string.ChiyoGramReleases, ID_RELEASES),
                            new SettingsSearchIndex.RowDescriptor("SourceCode", R.string.SourceCode, ID_SOURCE_CODE),
                            new SettingsSearchIndex.RowDescriptor("License", R.string.ChiyoGramLicense, ID_LICENSE),
                            new SettingsSearchIndex.RowDescriptor("DatacenterStatus", R.string.DatacenterStatus, ID_DATACENTER_STATUS)
                    ),
                    AboutSettingsActivity::new
            );

    @Override
    protected String getSettingsPrefix() {
        return SCREEN_KEY;
    }

    @Override
    protected CharSequence getTitle() {
        return getString(R.string.ChiyoGramAboutTitle);
    }

    @Override
    protected void buildItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        addRow(items, SettingsItems.textValue(ID_ANNOUNCEMENT,
                getString(R.string.ChiyoGramAnnouncementChannel), "@" + ANNOUNCEMENT_CHANNEL),
                "AnnouncementChannel", null);
        addRow(items, SettingsItems.textValue(ID_FEEDBACK,
                getString(R.string.ChiyoGramFeedbackGroup), "@" + FEEDBACK_GROUP),
                "FeedbackGroup", null);
        addRow(items, SettingsItems.textValue(ID_CI_CHANNEL,
                getString(R.string.ChiyoGramCiChannel), "@" + CI_CHANNEL),
                "CiChannel", null);
        addRow(items, SettingsItems.textValue(ID_CHECK_UPDATE,
                getString(R.string.CheckUpdate), null),
                "CheckUpdate", null);
        addRow(items, SettingsItems.select(ID_UPDATE_CHANNEL,
                getString(R.string.AutoCheckUpdateSwitch), getCurrentUpdateChannelLabel()),
                UpdateConfig.KEY_AUTO_UPDATE_CHANNEL, UpdateConfig.AUTO_UPDATE_CHANNEL,
                UpdateConfig::getChannel);
        addRow(items, SettingsItems.textValue(ID_RELEASES,
                getString(R.string.ChiyoGramReleases), "GitHub"),
                "Releases", null);
        addRow(items, SettingsItems.textValue(ID_SOURCE_CODE,
                getString(R.string.SourceCode), "GitHub"),
                "SourceCode", null);
        addRow(items, SettingsItems.textValue(ID_LICENSE,
                getString(R.string.ChiyoGramLicense), "GPL-3.0"),
                "License", null);
        addRow(items, SettingsItems.textValue(ID_DATACENTER_STATUS,
                getString(R.string.DatacenterStatus), null),
                "DatacenterStatus", null);
        items.add(SettingsItems.shadow(getString(R.string.ChiyoGramUpstreamCredits)));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item == null) {
            return;
        }
        switch (item.id) {
            case ID_ANNOUNCEMENT:
                MessagesController.getInstance(currentAccount).openByUserName(ANNOUNCEMENT_CHANNEL, this, 1);
                break;
            case ID_FEEDBACK:
                MessagesController.getInstance(currentAccount).openByUserName(FEEDBACK_GROUP, this, 1);
                break;
            case ID_CI_CHANNEL:
                MessagesController.getInstance(currentAccount).openByUserName(CI_CHANNEL, this, 1);
                break;
            case ID_CHECK_UPDATE:
                triggerManualUpdateCheck();
                break;
            case ID_UPDATE_CHANNEL:
                showUpdateChannelSelector();
                break;
            case ID_RELEASES:
                Browser.openUrl(getParentActivity(), REPOSITORY_URL + "/releases");
                break;
            case ID_SOURCE_CODE:
                Browser.openUrl(getParentActivity(), REPOSITORY_URL);
                break;
            case ID_LICENSE:
                Browser.openUrl(getParentActivity(), REPOSITORY_URL + "/blob/main/LICENSE");
                break;
            case ID_DATACENTER_STATUS:
                presentFragment(new DatacenterStatusActivity(0));
                break;
            default:
                break;
        }
    }

    @Override
    protected void onConfigImported(String rowKey, Object value) {
        if (UpdateConfig.KEY_AUTO_UPDATE_CHANNEL.equals(rowKey) && value instanceof Integer channel) {
            if (UpdateConfig.isValidChannel(channel)) {
                UpdateConfig.setChannel(channel);
                if (channel == UpdateConfig.CHANNEL_OFF) {
                    GitHubUpdateManager.getInstance().cleanAppUpdate();
                } else {
                    GitHubUpdateManager.getInstance().onChannelChanged();
                }
            }
        }
    }

    private void triggerManualUpdateCheck() {
        if (getParentActivity() instanceof LaunchActivity launchActivity) {
            launchActivity.checkAppUpdate(true, null);
        } else if (getParentActivity() != null) {
            Browser.openUrl(getParentActivity(), "tg://update");
        }
    }

    private void showUpdateChannelSelector() {
        if (getParentActivity() == null) {
            return;
        }
        BottomSheetBuilder switchBuilder = new BottomSheetBuilder(getParentActivity());
        switchBuilder.addTitle(getString(R.string.AutoCheckUpdateSwitch));
        switchBuilder.addRadioItem(
                getString(R.string.AutoCheckUpdateOFF),
                UpdateConfig.getChannel() == UpdateConfig.CHANNEL_OFF,
                radioButtonCell -> {
                    UpdateConfig.setChannel(UpdateConfig.CHANNEL_OFF);
                    switchBuilder.doRadioCheck(radioButtonCell);
                    updateItems(true);
                    AndroidUtilities.runOnUIThread(() -> {
                        switchBuilder.dismiss();
                        GitHubUpdateManager.getInstance().cleanAppUpdate();
                    }, 300);
                }
        );
        switchBuilder.addRadioItem(
                getString(R.string.AutoCheckUpdateRelease),
                UpdateConfig.getChannel() == UpdateConfig.CHANNEL_RELEASE,
                radioButtonCell -> {
                    UpdateConfig.setChannel(UpdateConfig.CHANNEL_RELEASE);
                    GitHubUpdateManager.getInstance().onChannelChanged();
                    switchBuilder.doRadioCheck(radioButtonCell);
                    updateItems(true);
                    AndroidUtilities.runOnUIThread(() -> {
                        switchBuilder.dismiss();
                        triggerManualUpdateCheck();
                    }, 300);
                }
        );
        switchBuilder.addRadioItem(
                getString(R.string.AutoCheckUpdateBeta),
                UpdateConfig.getChannel() == UpdateConfig.CHANNEL_BETA,
                radioButtonCell -> {
                    UpdateConfig.setChannel(UpdateConfig.CHANNEL_BETA);
                    GitHubUpdateManager.getInstance().onChannelChanged();
                    switchBuilder.doRadioCheck(radioButtonCell);
                    updateItems(true);
                    AndroidUtilities.runOnUIThread(() -> {
                        switchBuilder.dismiss();
                        triggerManualUpdateCheck();
                    }, 300);
                }
        );
        showDialog(switchBuilder.create());
    }

    private String getCurrentUpdateChannelLabel() {
        return switch (UpdateConfig.getChannel()) {
            case UpdateConfig.CHANNEL_RELEASE -> getString(R.string.AutoCheckUpdateRelease);
            case UpdateConfig.CHANNEL_BETA -> getString(R.string.AutoCheckUpdateBeta);
            default -> getString(R.string.AutoCheckUpdateOFF);
        };
    }
}
