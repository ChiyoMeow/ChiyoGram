package tw.nekomimi.nekogram.settings;

import static org.telegram.messenger.LocaleController.getString;

import android.annotation.SuppressLint;
import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Cells.TextInfoPrivacyCell;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.RecyclerListView;

import tw.nekomimi.nekogram.config.CellGroup;
import tw.nekomimi.nekogram.config.cell.AbstractConfigCell;
import tw.nekomimi.nekogram.config.cell.ConfigCellCustom;
import tw.nekomimi.nekogram.config.cell.ConfigCellDivider;
import tw.nekomimi.nekogram.config.cell.ConfigCellHeader;
import tw.nekomimi.nekogram.config.cell.ConfigCellSelectBox;
import tw.nekomimi.nekogram.config.cell.ConfigCellTextCheck;
import io.github.chiyomeow.chiyogram.features.appearance.navigation.MainTabsHelper;
import tw.nekomimi.nekogram.ui.cells.BottomBarPreviewCell;
import xyz.nextalone.nagram.NaConfig;

@SuppressLint("RtlHardcoded")
public class NekoBottomBarSettingsActivity extends BaseNekoXSettingsActivity {

    private ListAdapter listAdapter;
    private BottomBarPreviewCell previewCell;

    private final CellGroup cellGroup = new CellGroup(this);

    private final AbstractConfigCell headerBottomBar = cellGroup.appendCell(
            new ConfigCellHeader(getString(R.string.CustomizeBottomBar)));
    private final AbstractConfigCell previewRow = cellGroup.appendCell(
            new ConfigCellCustom("CustomizeBottomBar", ConfigCellCustom.CUSTOM_ITEM_BottomBarPreview, false));
    private final AbstractConfigCell hintInfoRow = cellGroup.appendCell(
            new ConfigCellCustom(null, CellGroup.ITEM_TYPE_TEXT, false));

    private final AbstractConfigCell headerOther = cellGroup.appendCell(
            new ConfigCellHeader(getString(R.string.BottomBarOtherSettings)));
    private final AbstractConfigCell showTabLabelsRow = cellGroup.appendCell(
            new ConfigCellCustom("ShowTabLabels", ConfigCellCustom.CUSTOM_ITEM_BottomBarShowLabels, true));
    private final AbstractConfigCell displayModeRow = cellGroup.appendCell(
            new ConfigCellSelectBox("BottomBarDisplayMode", NaConfig.INSTANCE.getMainTabsDisplayMode(), new String[]{
                    getString(R.string.BottomBarDisplayShow),
                    getString(R.string.BottomBarDisplayHideOnScroll),
                    getString(R.string.BottomBarDisplayHide)
            }, null));
    private final AbstractConfigCell dividerNews = cellGroup.appendCell(new ConfigCellDivider());
    private final AbstractConfigCell disableNewsFeedRow = cellGroup.appendCell(
            new ConfigCellTextCheck(NaConfig.INSTANCE.getDisableNewsFeed()));
    private final AbstractConfigCell disableNewsFeedNoticeRow = cellGroup.appendCell(
            new ConfigCellCustom(null, CellGroup.ITEM_TYPE_TEXT, false));

    public NekoBottomBarSettingsActivity() {
        addRowsToMap(cellGroup);
    }

    @Override
    protected RecyclerListView.SelectionAdapter getListAdapter() {
        return listAdapter;
    }

    @Override
    protected CellGroup getCellGroup() {
        return cellGroup;
    }

    @Override
    protected String getSettingsPrefix() {
        return "bottombar";
    }

    @Override
    public int getBaseGuid() {
        return 19000;
    }

    @Override
    public int getDrawable() {
        return R.drawable.ic_bottom_bar_customize;
    }

    @Override
    public String getTitle() {
        return getString(R.string.CustomizeBottomBar);
    }

    @Override
    public View createView(Context context) {
        View superView = super.createView(context);

        listAdapter = new ListAdapter(context);
        listView.setAdapter(listAdapter);

        setupDefaultListeners();

        cellGroup.callBackSettingsChanged = (key, newValue) -> {
            if (key.equals(NaConfig.INSTANCE.getMainTabsDisplayMode().getKey())) {
                int mode = newValue instanceof Integer ? (int) newValue : MainTabsHelper.getDisplayMode();
                MainTabsHelper.setDisplayMode(mode);
                rebuildMainTabs();
            } else if (key.equals(NaConfig.INSTANCE.getDisableNewsFeed().getKey())) {
                if (previewCell != null) {
                    previewCell.updatePreview();
                }
                for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
                    if (UserConfig.getInstance(a).isClientActivated()) {
                        NotificationCenter.getInstance(a).postNotificationName(NotificationCenter.appConfigUpdated);
                    }
                }
                rebuildMainTabs();
            }
        };

        return superView;
    }

    @Override
    protected void onCustomCellClick(View view, int position, float x, float y) {
        AbstractConfigCell row = cellGroup.rows.get(position);
        if (row == showTabLabelsRow && view instanceof TextCheckCell checkCell) {
            boolean showLabelsNow = NaConfig.INSTANCE.getMainTabsHideTitles().Bool();
            NaConfig.INSTANCE.getMainTabsHideTitles().setConfigBool(!showLabelsNow);
            checkCell.setChecked(showLabelsNow);
            if (previewCell != null) {
                previewCell.updatePreview();
            }
            rebuildMainTabs();
        }
    }

    private void rebuildMainTabs() {
        if (parentLayout != null) {
            parentLayout.rebuildFragments(0);
        }
    }

    private class ListAdapter extends BaseListAdapter {
        public ListAdapter(Context context) {
            super(context);
        }

        @Override
        protected View onCreateCustomViewHolder(@NonNull ViewGroup parent, int viewType) {
            if (viewType == ConfigCellCustom.CUSTOM_ITEM_BottomBarPreview) {
                previewCell = new BottomBarPreviewCell(mContext, getResourceProvider(), new BottomBarPreviewCell.Callback() {
                    @Override
                    public void onTabsChanged() {
                        rebuildMainTabs();
                    }

                    @Override
                    public void onChatsTabProtected() {
                        BulletinFactory.of(NekoBottomBarSettingsActivity.this)
                                .createErrorBulletin(getString(R.string.BottomBarChatsCannotHide))
                                .show();
                    }

                    @Override
                    public void onSettingsTabPinned() {
                        BulletinFactory.of(NekoBottomBarSettingsActivity.this)
                                .createSimpleBulletin(R.raw.info, getString(R.string.BottomBarSettingsPinnedPosition))
                                .show();
                    }
                });
                return previewCell;
            } else if (viewType == ConfigCellCustom.CUSTOM_ITEM_BottomBarShowLabels) {
                return new TextCheckCell(mContext);
            }
            return null;
        }

        @Override
        protected void onBindCustomViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            AbstractConfigCell row = cellGroup.rows.get(position);
            if (holder.itemView instanceof BottomBarPreviewCell cell) {
                cell.updatePreview();
            } else if (holder.itemView instanceof TextInfoPrivacyCell infoCell) {
                infoCell.setBackground(null);
                if (row == hintInfoRow) {
                    infoCell.setText(getString(R.string.CustomizeBottomBarHint));
                } else if (row == disableNewsFeedNoticeRow) {
                    infoCell.setText(getString(R.string.DisableNewsFeedNotice));
                }
            } else if (holder.itemView instanceof TextCheckCell checkCell && row == showTabLabelsRow) {
                boolean showLabels = !NaConfig.INSTANCE.getMainTabsHideTitles().Bool();
                checkCell.setTextAndCheck(getString(R.string.ShowTabLabels), showLabels, cellGroup.needSetDivider(row));
            }
        }
    }
}
