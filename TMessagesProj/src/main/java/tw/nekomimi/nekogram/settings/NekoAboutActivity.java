package tw.nekomimi.nekogram.settings;

import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.browser.Browser;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.TextInfoPrivacyCell;
import org.telegram.ui.Cells.TextSettingsCell;
import org.telegram.ui.LaunchActivity;

import kotlin.Unit;
import tw.nekomimi.nekogram.DatacenterActivity;
import tw.nekomimi.nekogram.helpers.remote.UpdateHelper;
import tw.nekomimi.nekogram.ui.BottomBuilder;
import tw.nekomimi.nekogram.updater.GitHubUpdateManager;
import xyz.nextalone.nagram.NaConfig;

public class NekoAboutActivity extends BaseNekoSettingsActivity {

    private static final String ANNOUNCEMENT_CHANNEL = "ChiyoGram_Channel";
    private static final String FEEDBACK_GROUP = "ChiyoGram_Chat";
    private static final String CI_CHANNEL = "ChiyoGram_CI";
    private static final String REPOSITORY_URL = "https://github.com/ChiyoMeow/ChiyoGram";

    private int announcementRow;
    private int feedbackRow;
    private int ciChannelRow;
    private int checkUpdateRow;
    private int updateChannelRow;
    private int releasesRow;
    private int sourceCodeRow;
    private int licenseRow;
    private int datacenterStatusRow;
    private int upstreamCreditsRow;

    @Override
    protected void updateRows() {
        super.updateRows();

        announcementRow = addRow();
        feedbackRow = addRow();
        ciChannelRow = addRow();
        checkUpdateRow = addRow();
        updateChannelRow = addRow();
        releasesRow = addRow();
        sourceCodeRow = addRow();
        licenseRow = addRow();
        datacenterStatusRow = addRow();
        upstreamCreditsRow = addRow();
    }

    @Override
    protected String getActionBarTitle() {
        return getString(R.string.ChiyoGramAboutTitle);
    }

    @Override
    protected void onItemClick(View view, int position, float x, float y) {
        if (position == announcementRow) {
            MessagesController.getInstance(currentAccount).openByUserName(ANNOUNCEMENT_CHANNEL, this, 1);
        } else if (position == feedbackRow) {
            MessagesController.getInstance(currentAccount).openByUserName(FEEDBACK_GROUP, this, 1);
        } else if (position == ciChannelRow) {
            MessagesController.getInstance(currentAccount).openByUserName(CI_CHANNEL, this, 1);
        } else if (position == checkUpdateRow) {
            triggerManualUpdateCheck();
        } else if (position == updateChannelRow) {
            showUpdateChannelSelector();
        } else if (position == releasesRow) {
            Browser.openUrl(getParentActivity(), REPOSITORY_URL + "/releases");
        } else if (position == sourceCodeRow) {
            Browser.openUrl(getParentActivity(), REPOSITORY_URL);
        } else if (position == licenseRow) {
            Browser.openUrl(getParentActivity(), REPOSITORY_URL + "/blob/main/LICENSE");
        } else if (position == datacenterStatusRow) {
            presentFragment(new DatacenterActivity(0));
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
        BottomBuilder switchBuilder = new BottomBuilder(getParentActivity());
        switchBuilder.addTitle(getString(R.string.AutoCheckUpdateSwitch));
        switchBuilder.addRadioItem(getString(R.string.AutoCheckUpdateOFF), NaConfig.INSTANCE.getAutoUpdateChannel().Int() == UpdateHelper.UPDATE_OFF, (radioButtonCell) -> {
            NaConfig.INSTANCE.getAutoUpdateChannel().setConfigInt(UpdateHelper.UPDATE_OFF);
            switchBuilder.doRadioCheck(radioButtonCell);
            if (listAdapter != null) {
                listAdapter.notifyItemChanged(updateChannelRow);
            }
            AndroidUtilities.runOnUIThread(() -> {
                switchBuilder.dismiss();
                UpdateHelper.cleanAppUpdate();
            }, 300);
            return Unit.INSTANCE;
        });
        switchBuilder.addRadioItem(getString(R.string.AutoCheckUpdateRelease), NaConfig.INSTANCE.getAutoUpdateChannel().Int() == UpdateHelper.UPDATE_CHANNEL_RELEASE, (radioButtonCell) -> {
            NaConfig.INSTANCE.getAutoUpdateChannel().setConfigInt(UpdateHelper.UPDATE_CHANNEL_RELEASE);
            GitHubUpdateManager.getInstance().onChannelChanged();
            switchBuilder.doRadioCheck(radioButtonCell);
            if (listAdapter != null) {
                listAdapter.notifyItemChanged(updateChannelRow);
            }
            AndroidUtilities.runOnUIThread(() -> {
                switchBuilder.dismiss();
                triggerManualUpdateCheck();
            }, 300);
            return Unit.INSTANCE;
        });
        switchBuilder.addRadioItem(getString(R.string.AutoCheckUpdateBeta), NaConfig.INSTANCE.getAutoUpdateChannel().Int() == UpdateHelper.UPDATE_CHANNEL_BETA, (radioButtonCell) -> {
            NaConfig.INSTANCE.getAutoUpdateChannel().setConfigInt(UpdateHelper.UPDATE_CHANNEL_BETA);
            GitHubUpdateManager.getInstance().onChannelChanged();
            switchBuilder.doRadioCheck(radioButtonCell);
            if (listAdapter != null) {
                listAdapter.notifyItemChanged(updateChannelRow);
            }
            AndroidUtilities.runOnUIThread(() -> {
                switchBuilder.dismiss();
                triggerManualUpdateCheck();
            }, 300);
            return Unit.INSTANCE;
        });
        showDialog(switchBuilder.create());
    }

    private String getCurrentUpdateChannelLabel() {
        return switch (NaConfig.INSTANCE.getAutoUpdateChannel().Int()) {
            case UpdateHelper.UPDATE_CHANNEL_RELEASE -> getString(R.string.AutoCheckUpdateRelease);
            case UpdateHelper.UPDATE_CHANNEL_BETA -> getString(R.string.AutoCheckUpdateBeta);
            default -> getString(R.string.AutoCheckUpdateOFF);
        };
    }

    @Override
    protected BaseListAdapter createAdapter(Context context) {
        return new ListAdapter(context);
    }

    private class ListAdapter extends BaseListAdapter {

        public ListAdapter(Context context) {
            super(context);
        }

        @Override
        public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position, boolean partial) {
            if (holder.getItemViewType() == TYPE_SETTINGS) {
                TextSettingsCell textCell = (TextSettingsCell) holder.itemView;
                if (position == announcementRow) {
                    textCell.setTextAndValue(getString(R.string.ChiyoGramAnnouncementChannel), "@" + ANNOUNCEMENT_CHANNEL, true);
                } else if (position == feedbackRow) {
                    textCell.setTextAndValue(getString(R.string.ChiyoGramFeedbackGroup), "@" + FEEDBACK_GROUP, true);
                } else if (position == ciChannelRow) {
                    textCell.setTextAndValue(getString(R.string.ChiyoGramCiChannel), "@" + CI_CHANNEL, true);
                } else if (position == checkUpdateRow) {
                    textCell.setText(getString(R.string.CheckUpdate), true);
                } else if (position == updateChannelRow) {
                    textCell.setTextAndValue(getString(R.string.AutoCheckUpdateSwitch), getCurrentUpdateChannelLabel(), true);
                } else if (position == releasesRow) {
                    textCell.setTextAndValue(getString(R.string.ChiyoGramReleases), "GitHub", true);
                } else if (position == sourceCodeRow) {
                    textCell.setTextAndValue(getString(R.string.SourceCode), "GitHub", true);
                } else if (position == licenseRow) {
                    textCell.setTextAndValue(getString(R.string.ChiyoGramLicense), "GPL-3.0", true);
                } else if (position == datacenterStatusRow) {
                    textCell.setText(getString(R.string.DatacenterStatus), false);
                }
            } else if (holder.getItemViewType() == TYPE_INFO_PRIVACY) {
                TextInfoPrivacyCell cell = (TextInfoPrivacyCell) holder.itemView;
                if (!useSimpleActionBar()) {
                    cell.setBackground(Theme.getThemedDrawable(mContext, R.drawable.greydivider_bottom, Theme.key_windowBackgroundGrayShadow));
                } else {
                    cell.setBackground(null);
                }
                cell.setText(getString(R.string.ChiyoGramUpstreamCredits));
            }
        }

        @Override
        public int getItemViewType(int position) {
            return position == upstreamCreditsRow ? TYPE_INFO_PRIVACY : TYPE_SETTINGS;
        }
    }
}
