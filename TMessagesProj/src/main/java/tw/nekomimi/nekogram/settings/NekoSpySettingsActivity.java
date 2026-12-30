package tw.nekomimi.nekogram.settings;

import static org.telegram.messenger.LocaleController.getString;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import io.github.chiyomeow.chiyogram.features.history.HistoryConstants;
import io.github.chiyomeow.chiyogram.features.history.HistoryDatabaseActions;
import io.github.chiyomeow.chiyogram.features.history.MessageHistoryController;
import io.github.chiyomeow.chiyogram.features.privacy.exclusions.SaveDeletedPreferences;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.HeaderCell;
import org.telegram.ui.Cells.TextCell;
import org.telegram.ui.Cells.TextCheckBoxCell;
import org.telegram.ui.Cells.TextInfoPrivacyCell;
import org.telegram.ui.Cells.TextSettingsCell;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.SlideChooseView;

import io.github.chiyomeow.chiyogram.settings.screens.privacy.SaveExclusionsSettingsActivity;

import java.io.File;
import java.io.IOException;

import tw.nekomimi.nekogram.config.CellGroup;
import tw.nekomimi.nekogram.config.cell.AbstractConfigCell;
import tw.nekomimi.nekogram.config.cell.ConfigCellCustom;
import tw.nekomimi.nekogram.config.cell.ConfigCellDivider;
import tw.nekomimi.nekogram.config.cell.ConfigCellHeader;
import tw.nekomimi.nekogram.config.cell.ConfigCellTextCheck;
import tw.nekomimi.nekogram.config.cell.ConfigCellTextCheckIcon;
import tw.nekomimi.nekogram.config.cell.ConfigCellTextInput;
import io.github.chiyomeow.chiyogram.utils.ShareUtils;
import xyz.nextalone.nagram.NaConfig;

@SuppressLint("RtlHardcoded")
@SuppressWarnings({"unused", "FieldCanBeLocal"})
public class NekoSpySettingsActivity extends BaseNekoXSettingsActivity {

    private static final int REQUEST_EXPORT_AYU_DB = 2401;
    private static final int REQUEST_IMPORT_AYU_DB = 2402;
    private static final int CUSTOM_ITEM_SIZE_LIMIT_SLIDER = 985;

    private static final int[] FOLDER_LIMIT_MB = new int[]{300, 1024, 2048, 5120, 16384, 0};
    private static final int[] MAX_FILE_SIZE_MB = new int[]{0, 10, 50, 100, 500};

    private ListAdapter listAdapter;
    private HistoryDatabaseActions.DatabaseStats currentStats;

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
        return "spy";
    }

    private final CellGroup cellGroup = new CellGroup(this);

    // Last Seen & Read Receipts
    private final AbstractConfigCell headerSpy = cellGroup.appendCell(new ConfigCellHeader(getString(R.string.SpySettings)));
    private final AbstractConfigCell saveLastSeenRow = cellGroup.appendCell(new ConfigCellTextCheck(NaConfig.INSTANCE.getSaveLocalLastSeen()));
    private final AbstractConfigCell saveLastSeenInfoRow = cellGroup.appendCell(new ConfigCellCustom(null, CellGroup.ITEM_TYPE_TEXT, false));
    private final AbstractConfigCell relativeLastSeenRow = cellGroup.appendCell(new ConfigCellTextCheck(NaConfig.INSTANCE.getSaveLocalLastSeenRelative()));
    private final AbstractConfigCell saveReadReceiptsRow = cellGroup.appendCell(new ConfigCellTextCheck(NaConfig.INSTANCE.getSaveReadReceipts()));
    private final AbstractConfigCell saveReadReceiptsInfoRow = cellGroup.appendCell(new ConfigCellCustom(null, CellGroup.ITEM_TYPE_TEXT, false));

    // Message Saving
    private final AbstractConfigCell enableSaveDeletedMessagesRow = cellGroup.appendCell(new ConfigCellTextCheck(NaConfig.INSTANCE.getEnableSaveDeletedMessages()));
    private final AbstractConfigCell enableSaveEditsHistoryRow = cellGroup.appendCell(new ConfigCellTextCheck(NaConfig.INSTANCE.getEnableSaveEditsHistory()));
    private final AbstractConfigCell saveExclusionsRow = cellGroup.appendCell(new ConfigCellCustom("SaveExclusions", CellGroup.ITEM_TYPE_TEXT_SETTINGS_CELL, true));
    private final AbstractConfigCell saveDeletedMessageForBotsUserRow = cellGroup.appendCell(new ConfigCellTextCheck(NaConfig.INSTANCE.getSaveDeletedMessageForBotUser()));
    private final AbstractConfigCell saveDeletedMessageInBotChatRow = cellGroup.appendCell(new ConfigCellTextCheck(NaConfig.INSTANCE.getSaveDeletedMessageForBot()));
    private final AbstractConfigCell dividerSaving = cellGroup.appendCell(new ConfigCellDivider());

    // Attachments
    private final AbstractConfigCell messageSavingSaveMediaRow = cellGroup.appendCell(new ConfigCellTextCheck(NaConfig.INSTANCE.getMessageSavingSaveMedia(), getString(R.string.SaveAttachmentsConfigureHint)));
    private final AbstractConfigCell attachmentsFolderRow = cellGroup.appendCell(new ConfigCellTextInput(
            null,
            NaConfig.INSTANCE.getAyuAttachmentsSubfolder(),
            getString(R.string.AyuAttachmentsFolderHint),
            null,
            MessageHistoryController::sanitizeAttachmentsSubfolder));
    private final AbstractConfigCell headerSizeLimit = cellGroup.appendCell(new ConfigCellHeader(getString(R.string.AyuAttachmentsSizeLimit)));
    private final AbstractConfigCell sizeLimitSliderRow = cellGroup.appendCell(new ConfigCellCustom("AyuAttachmentsSizeLimit", CUSTOM_ITEM_SIZE_LIMIT_SLIDER, false));
    private final AbstractConfigCell sizeLimitInfoRow = cellGroup.appendCell(new ConfigCellCustom(null, CellGroup.ITEM_TYPE_TEXT, false));

    // Database export/import
    private final AbstractConfigCell exportDbRow = cellGroup.appendCell(new ConfigCellTextCheckIcon(
            null, "ExportAyuDB", getString(R.string.ExportAyuDB), R.drawable.export_solar, true, this::startExportAyuDb));
    private final AbstractConfigCell importDbRow = cellGroup.appendCell(new ConfigCellTextCheckIcon(
            null, "ImportAyuDB", getString(R.string.ImportAyuDB), R.drawable.import_solar, false, this::confirmImportAyuDb));

    // Statistics
    private final AbstractConfigCell headerStats = cellGroup.appendCell(new ConfigCellHeader(getString(R.string.Statistics)));
    private final AbstractConfigCell statsDeletedMessagesRow = cellGroup.appendCell(new ConfigCellCustom("AyuStatsDeletedMessages", CellGroup.ITEM_TYPE_TEXT_SETTINGS_CELL, false));
    private final AbstractConfigCell statsDeletedDialogsRow = cellGroup.appendCell(new ConfigCellCustom("AyuStatsDeletedDialogs", CellGroup.ITEM_TYPE_TEXT_SETTINGS_CELL, false));
    private final AbstractConfigCell statsReadReceiptsRow = cellGroup.appendCell(new ConfigCellCustom("AyuStatsReadReceipts", CellGroup.ITEM_TYPE_TEXT_SETTINGS_CELL, false));
    private final AbstractConfigCell statsLastSeenRow = cellGroup.appendCell(new ConfigCellCustom("AyuStatsLastSeenRecords", CellGroup.ITEM_TYPE_TEXT_SETTINGS_CELL, false));
    private final AbstractConfigCell clearDbRow = cellGroup.appendCell(new ConfigCellCustom("ClearMessageDatabase", CellGroup.ITEM_TYPE_TEXT_CHECK_ICON, true));
    private final AbstractConfigCell dividerBottom = cellGroup.appendCell(new ConfigCellDivider());

    public NekoSpySettingsActivity() {
        checkSaveBotMsgRows();
        addRowsToMap(cellGroup);
    }

    @Override
    public boolean onFragmentCreate() {
        super.onFragmentCreate();
        SaveDeletedPreferences.preloadAsync();
        refreshStats();
        return true;
    }

    @Override
    public void onResume() {
        super.onResume();
        refreshStats();
    }

    private void refreshStats() {
        long userId = getUserConfig().getClientUserId();
        HistoryDatabaseActions.loadStats(userId, stats -> {
            currentStats = stats;
            if (listAdapter == null) {
                return;
            }
            notifyRowChanged(statsDeletedMessagesRow);
            notifyRowChanged(statsDeletedDialogsRow);
            notifyRowChanged(statsReadReceiptsRow);
            notifyRowChanged(statsLastSeenRow);
            notifyRowChanged(clearDbRow);
        });
    }

    private void notifyRowChanged(AbstractConfigCell row) {
        int idx = cellGroup.rows.indexOf(row);
        if (idx >= 0 && listAdapter != null) {
            listAdapter.notifyItemChanged(idx);
        }
    }

    @Override
    protected RecyclerListView createListView(Context context) {
        return new RecyclerListView(context) {
            @Override
            public Integer getSelectorColor(int position) {
                if (position == cellGroup.rows.indexOf(clearDbRow)) {
                    return Theme.multAlpha(getThemedColor(Theme.key_text_RedRegular), .1f);
                }
                return getThemedColor(Theme.key_listSelector);
            }
        };
    }

    @Override
    public View createView(Context context) {
        View superView = super.createView(context);

        listAdapter = new ListAdapter(context);
        listView.setAdapter(listAdapter);

        setupDefaultListeners();

        cellGroup.callBackSettingsChanged = (key, newValue) -> {
            if (key.equals(NaConfig.INSTANCE.getSaveDeletedMessageForBotUser().getKey())) {
                checkSaveBotMsgRows();
            } else if (key.equals(NaConfig.INSTANCE.getSaveLocalLastSeenRelative().getKey())) {
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
            } else if (key.equals(NaConfig.INSTANCE.getAyuAttachmentsSubfolder().getKey())) {
                MessageHistoryController.initializeAttachmentsFolder();
                refreshStats();
            }
        };

        return superView;
    }

    @Override
    protected void handleCellClick(View view, int position, float x, float y) {
        if (position < 0 || position >= cellGroup.rows.size()) {
            return;
        }
        if (position == cellGroup.rows.indexOf(messageSavingSaveMediaRow)
                && (LocaleController.isRTL && x > AndroidUtilities.dp(76)
                || !LocaleController.isRTL && x < (view.getMeasuredWidth() - AndroidUtilities.dp(76)))) {
            showAttachmentsConfigSheet();
            return;
        }
        super.handleCellClick(view, position, x, y);
    }

    @Override
    protected void onCustomCellClick(View view, int position, float x, float y) {
        if (position == cellGroup.rows.indexOf(saveExclusionsRow)) {
            presentFragment(new SaveExclusionsSettingsActivity());
        } else if (position == cellGroup.rows.indexOf(clearDbRow)) {
            confirmClearDatabase();
        }
    }

    private void confirmClearDatabase() {
        if (getParentActivity() == null) {
            return;
        }
        new AlertDialog.Builder(getParentActivity(), getResourceProvider())
                .setTitle(getString(R.string.ClearMessageDatabase))
                .setMessage(getString(R.string.ClearDatabaseScopeMessage))
                .setPositiveButton(getString(R.string.ClearCurrentAccountDatabase), (dialog, which) -> runClearDatabase(false))
                .setNeutralButton(getString(R.string.ClearAllAccountsDatabase), (dialog, which) -> confirmClearAllAccounts())
                .setNegativeButton(getString(R.string.Cancel), (d, w) -> d.dismiss())
                .makeRed(AlertDialog.BUTTON_NEUTRAL)
                .show();
    }

    private void confirmClearAllAccounts() {
        if (getParentActivity() == null) {
            return;
        }
        new AlertDialog.Builder(getParentActivity(), getResourceProvider())
                .setTitle(getString(R.string.ClearAllAccountsDatabase))
                .setMessage(getString(R.string.AreYouSure))
                .setPositiveButton(getString(R.string.Clear), (dialog, which) -> runClearDatabase(true))
                .setNegativeButton(getString(R.string.Cancel), (d, w) -> d.dismiss())
                .makeRed(AlertDialog.BUTTON_POSITIVE)
                .show();
    }

    private void runClearDatabase(boolean clearAllAccounts) {
        if (getParentActivity() == null) {
            return;
        }
        long userId = getUserConfig().getClientUserId();
        AlertDialog progressDialog = new AlertDialog(getParentActivity(), AlertDialog.ALERT_TYPE_SPINNER);
        progressDialog.setCanCancel(false);
        progressDialog.show();
        Utilities.globalQueue.postRunnable(() -> {
            if (clearAllAccounts) {
                MessageHistoryController.getInstance().cleanAll();
            } else {
                MessageHistoryController.getInstance().cleanAccount(userId);
            }
            AndroidUtilities.runOnUIThread(() -> {
                progressDialog.dismiss();
                if (getParentActivity() != null) {
                    BulletinFactory.of(this).createSimpleBulletin(R.raw.done, getString(R.string.ClearMessageDatabaseNotification)).show();
                }
                refreshStats();
            });
        });
    }

    private void startExportAyuDb() {
        if (getParentActivity() == null) {
            return;
        }
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/octet-stream");
        intent.putExtra(Intent.EXTRA_TITLE, HistoryConstants.DATABASE_EXPORT_FILE_NAME);
        try {
            startActivityForResult(intent, REQUEST_EXPORT_AYU_DB);
        } catch (Exception e) {
            exportAyuDbFallbackShare();
        }
    }

    private void exportAyuDbFallbackShare() {
        if (getParentActivity() == null) {
            return;
        }
        AlertDialog progressDialog = new AlertDialog(getParentActivity(), AlertDialog.ALERT_TYPE_SPINNER);
        progressDialog.setCanCancel(false);
        progressDialog.show();
        Utilities.globalQueue.postRunnable(() -> {
            try {
                File exportFile = new File(AndroidUtilities.getCacheDir(), HistoryConstants.DATABASE_EXPORT_FILE_NAME);
                HistoryDatabaseActions.exportDatabaseToFile(exportFile);
                AndroidUtilities.runOnUIThread(() -> {
                    Context parentActivity = getParentActivity();
                    progressDialog.dismiss();
                    if (parentActivity != null) {
                        ShareUtils.shareFile(parentActivity, exportFile);
                    }
                });
            } catch (Exception e) {
                FileLog.e(e);
                AndroidUtilities.runOnUIThread(() -> {
                    progressDialog.dismiss();
                    if (getParentActivity() != null) {
                        BulletinFactory.of(this).createSimpleBulletin(R.raw.error, getString(R.string.ErrorOccurred)).show();
                    }
                });
            }
        });
    }

    private void confirmImportAyuDb() {
        if (getParentActivity() == null) {
            return;
        }
        new AlertDialog.Builder(getParentActivity(), getResourceProvider())
                .setTitle(getString(R.string.ImportAyuDB))
                .setMessage(getString(R.string.ImportAyuDBAlert))
                .setNegativeButton(getString(R.string.Cancel), null)
                .setPositiveButton(getString(R.string.OK), (d, w) -> {
                    Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    intent.setType("*/*");
                    try {
                        startActivityForResult(intent, REQUEST_IMPORT_AYU_DB);
                    } catch (Exception e) {
                        FileLog.e(e);
                        BulletinFactory.of(this).createSimpleBulletin(R.raw.error, getString(R.string.ErrorOccurred)).show();
                    }
                })
                .show();
    }

    @Override
    public void onActivityResultFragment(int requestCode, int resultCode, Intent data) {
        super.onActivityResultFragment(requestCode, resultCode, data);
        if (resultCode != Activity.RESULT_OK || data == null) {
            return;
        }
        Uri uri = data.getData();
        if (uri == null) {
            return;
        }
        if (requestCode == REQUEST_EXPORT_AYU_DB) {
            HistoryDatabaseActions.exportDatabase(this, uri);
        } else if (requestCode == REQUEST_IMPORT_AYU_DB) {
            HistoryDatabaseActions.importDatabase(this, uri);
        }
    }

    private void showAttachmentsConfigSheet() {
        if (getParentActivity() == null) {
            return;
        }
        BottomSheet.Builder builder = new BottomSheet.Builder(getParentActivity());
        builder.setApplyTopPadding(false);
        builder.setApplyBottomPadding(false);
        LinearLayout linearLayout = new LinearLayout(getParentActivity());
        linearLayout.setOrientation(LinearLayout.VERTICAL);
        builder.setCustomView(linearLayout);

        HeaderCell headerCell = new HeaderCell(getParentActivity(), Theme.key_dialogTextBlue2, 21, 15, false);
        headerCell.setText(getString(R.string.MessageSavingSaveMedia).toUpperCase());
        linearLayout.addView(headerCell, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        TextCheckBoxCell[] cells = new TextCheckBoxCell[5];
        for (int a = 0; a < cells.length; a++) {
            TextCheckBoxCell checkBoxCell = cells[a] = new TextCheckBoxCell(getParentActivity(), true, false);
            if (a == 0) {
                cells[a].setTextAndCheck(getString(R.string.MessageSavingSaveMediaInPrivateChats), NaConfig.INSTANCE.getSaveMediaInPrivateChats().Bool(), true);
            } else if (a == 1) {
                cells[a].setTextAndCheck(getString(R.string.MessageSavingSaveMediaInPublicChannels), NaConfig.INSTANCE.getSaveMediaInPublicChannels().Bool(), true);
            } else if (a == 2) {
                cells[a].setTextAndCheck(getString(R.string.MessageSavingSaveMediaInPrivateChannels), NaConfig.INSTANCE.getSaveMediaInPrivateChannels().Bool(), true);
            } else if (a == 3) {
                cells[a].setTextAndCheck(getString(R.string.MessageSavingSaveMediaInPublicGroups), NaConfig.INSTANCE.getSaveMediaInPublicGroups().Bool(), true);
            } else {
                cells[a].setTextAndCheck(getString(R.string.MessageSavingSaveMediaInPrivateGroups), NaConfig.INSTANCE.getSaveMediaInPrivateGroups().Bool(), true);
            }
            cells[a].setBackground(Theme.getSelectorDrawable(false));
            cells[a].setOnClickListener(v -> {
                if (!v.isEnabled()) {
                    return;
                }
                checkBoxCell.setChecked(!checkBoxCell.isChecked());
            });
            linearLayout.addView(cells[a], LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 50));
        }

        HeaderCell fileLimitHeader = new HeaderCell(getParentActivity(), Theme.key_dialogTextBlue2, 21, 12, false);
        fileLimitHeader.setText(getString(R.string.AyuMaxFileSize).toUpperCase());
        linearLayout.addView(fileLimitHeader, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        final int[] selectedFileLimitMb = {NaConfig.INSTANCE.getAyuSaveMediaMaxFileMb().Int()};
        int initialIdx = 0;
        for (int i = 0; i < MAX_FILE_SIZE_MB.length; i++) {
            if (MAX_FILE_SIZE_MB[i] == selectedFileLimitMb[0]) {
                initialIdx = i;
                break;
            }
        }
        SlideChooseView maxFileSlider = new SlideChooseView(getParentActivity(), getResourceProvider());
        maxFileSlider.setOptions(initialIdx,
                getString(R.string.AyuAttachmentsSizeUnlimited),
                "10 MB",
                "50 MB",
                "100 MB",
                "500 MB");
        maxFileSlider.setCallback(index -> {
            if (index >= 0 && index < MAX_FILE_SIZE_MB.length) {
                selectedFileLimitMb[0] = MAX_FILE_SIZE_MB[index];
            }
        });
        linearLayout.addView(maxFileSlider, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        FrameLayout buttonsLayout = new FrameLayout(getParentActivity());
        buttonsLayout.setPadding(AndroidUtilities.dp(8), AndroidUtilities.dp(8), AndroidUtilities.dp(8), AndroidUtilities.dp(8));
        linearLayout.addView(buttonsLayout, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 52));

        TextView cancelView = new TextView(getParentActivity());
        cancelView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        cancelView.setTextColor(Theme.getColor(Theme.key_dialogTextBlue2));
        cancelView.setGravity(Gravity.CENTER);
        cancelView.setTypeface(AndroidUtilities.getTypeface("fonts/rmedium.ttf"));
        cancelView.setText(getString(R.string.Cancel).toUpperCase());
        cancelView.setPadding(AndroidUtilities.dp(10), 0, AndroidUtilities.dp(10), 0);
        buttonsLayout.addView(cancelView, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, 36, Gravity.TOP | Gravity.LEFT));
        cancelView.setOnClickListener(v14 -> builder.getDismissRunnable().run());

        TextView saveView = new TextView(getParentActivity());
        saveView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        saveView.setTextColor(Theme.getColor(Theme.key_dialogTextBlue2));
        saveView.setGravity(Gravity.CENTER);
        saveView.setTypeface(AndroidUtilities.getTypeface("fonts/rmedium.ttf"));
        saveView.setText(getString(R.string.Save).toUpperCase());
        saveView.setPadding(AndroidUtilities.dp(10), 0, AndroidUtilities.dp(10), 0);
        buttonsLayout.addView(saveView, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, 36, Gravity.TOP | Gravity.RIGHT));
        saveView.setOnClickListener(v1 -> {
            NaConfig.INSTANCE.getSaveMediaInPrivateChats().setConfigBool(cells[0].isChecked());
            NaConfig.INSTANCE.getSaveMediaInPublicChannels().setConfigBool(cells[1].isChecked());
            NaConfig.INSTANCE.getSaveMediaInPrivateChannels().setConfigBool(cells[2].isChecked());
            NaConfig.INSTANCE.getSaveMediaInPublicGroups().setConfigBool(cells[3].isChecked());
            NaConfig.INSTANCE.getSaveMediaInPrivateGroups().setConfigBool(cells[4].isChecked());
            NaConfig.INSTANCE.getAyuSaveMediaMaxFileMb().setConfigInt(selectedFileLimitMb[0]);
            builder.getDismissRunnable().run();
        });
        showDialog(builder.create());
    }

    private void checkSaveBotMsgRows() {
        boolean enabled = NaConfig.INSTANCE.getSaveDeletedMessageForBotUser().Bool();
        if (listAdapter == null) {
            if (!enabled) {
                cellGroup.rows.remove(saveDeletedMessageInBotChatRow);
            }
            return;
        }
        if (enabled) {
            final int index = cellGroup.rows.indexOf(saveDeletedMessageForBotsUserRow);
            if (!cellGroup.rows.contains(saveDeletedMessageInBotChatRow)) {
                cellGroup.rows.add(index + 1, saveDeletedMessageInBotChatRow);
                listAdapter.notifyItemInserted(index + 1);
            }
        } else {
            final int index = cellGroup.rows.indexOf(saveDeletedMessageInBotChatRow);
            if (index != -1) {
                cellGroup.rows.remove(saveDeletedMessageInBotChatRow);
                listAdapter.notifyItemRemoved(index);
            }
        }
        addRowsToMap(cellGroup);
    }

    private int getSelectedFolderLimitIndex() {
        int currentMb = NaConfig.INSTANCE.getAyuAttachmentsMaxSizeMb().Int();
        for (int i = 0; i < FOLDER_LIMIT_MB.length; i++) {
            if (FOLDER_LIMIT_MB[i] == currentMb) {
                return i;
            }
        }
        return 3; // 5 GB default
    }

    @Override
    public int getBaseGuid() {
        return 18000;
    }

    @Override
    public int getDrawable() {
        return R.drawable.msg_bot;
    }

    @Override
    public String getTitle() {
        return getString(R.string.SpySettings);
    }

    private class ListAdapter extends BaseListAdapter {
        public ListAdapter(Context context) {
            super(context);
        }

        @Override
        protected View onCreateCustomViewHolder(@NonNull ViewGroup parent, int viewType) {
            if (viewType == CUSTOM_ITEM_SIZE_LIMIT_SLIDER) {
                SlideChooseView slider = new SlideChooseView(mContext, getResourceProvider());
                slider.setCallback(index -> {
                    if (index >= 0 && index < FOLDER_LIMIT_MB.length) {
                        NaConfig.INSTANCE.getAyuAttachmentsMaxSizeMb().setConfigInt(FOLDER_LIMIT_MB[index]);
                        MessageHistoryController.enforceAttachmentsSizeLimitAsync();
                        AndroidUtilities.runOnUIThread(NekoSpySettingsActivity.this::refreshStats, 1500);
                    }
                });
                return slider;
            }
            return null;
        }

        @Override
        protected void onBindCustomViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            AbstractConfigCell row = cellGroup.rows.get(position);
            if (holder.itemView instanceof SlideChooseView slider && row == sizeLimitSliderRow) {
                slider.setOptions(getSelectedFolderLimitIndex(),
                        "300 MB",
                        "1 GB",
                        "2 GB",
                        "5 GB",
                        "16 GB",
                        getString(R.string.AyuAttachmentsSizeUnlimited));
            } else if (holder.itemView instanceof TextInfoPrivacyCell infoCell) {
                infoCell.setBackground(null);
                if (row == saveLastSeenInfoRow) {
                    infoCell.setText(getString(R.string.SaveLocalLastSeenInfo));
                } else if (row == saveReadReceiptsInfoRow) {
                    infoCell.setText(getString(R.string.SaveReadReceiptsInfo));
                } else if (row == sizeLimitInfoRow) {
                    infoCell.setText(getString(R.string.AyuAttachmentsSizeLimitInfo));
                }
            } else if (holder.itemView instanceof TextSettingsCell settingsCell) {
                settingsCell.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
                boolean divider = cellGroup.needSetDivider(row);
                if (row == saveExclusionsRow) {
                    int excludedCount = SaveDeletedPreferences.getExcludedCount(currentAccount);
                    String val = excludedCount == 0
                            ? getString(R.string.SaveExclusionsAll)
                            : LocaleController.formatString(R.string.SaveExclusionsCount, excludedCount);
                    settingsCell.setTextAndValue(getString(R.string.SaveExclusions), val, divider);
                } else if (row == statsDeletedMessagesRow) {
                    String val = currentStats != null ? String.valueOf(currentStats.deletedMessagesCount) : "...";
                    settingsCell.setTextAndValue(getString(R.string.AyuStatsDeletedMessages), val, divider);
                } else if (row == statsDeletedDialogsRow) {
                    String val = currentStats != null ? String.valueOf(currentStats.deletedDialogsCount) : "...";
                    settingsCell.setTextAndValue(getString(R.string.AyuStatsDeletedDialogs), val, divider);
                } else if (row == statsReadReceiptsRow) {
                    String val = currentStats != null ? String.valueOf(currentStats.readReceiptsCount) : "...";
                    settingsCell.setTextAndValue(getString(R.string.AyuStatsReadReceipts), val, divider);
                } else if (row == statsLastSeenRow) {
                    String val = currentStats != null ? String.valueOf(currentStats.lastSeenCount) : "...";
                    settingsCell.setTextAndValue(getString(R.string.AyuStatsLastSeenRecords), val, divider);
                }
            } else if (holder.itemView instanceof TextCell textCell && row == clearDbRow) {
                String sizeText = currentStats != null
                        ? AndroidUtilities.formatFileSize(currentStats.totalSize)
                        : (HistoryDatabaseActions.getLastKnownTotalSize() > 0 ? AndroidUtilities.formatFileSize(HistoryDatabaseActions.getLastKnownTotalSize()) : "...");
                textCell.setColors(Theme.key_text_RedRegular, Theme.key_text_RedRegular);
                textCell.setTextAndIcon(
                        LocaleController.formatString(R.string.AyuStatsClearFormat, sizeText),
                        R.drawable.msg_clear,
                        false
                );
            }
        }
    }
}
