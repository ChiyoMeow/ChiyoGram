package io.github.chiyomeow.chiyogram.settings.screens.history;

import static org.telegram.messenger.LocaleController.getString;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BottomSheet;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.HeaderCell;
import org.telegram.ui.Cells.TextCheckBoxCell;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.SlideChooseView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;

import io.github.chiyomeow.chiyogram.features.history.HistoryConfig;
import io.github.chiyomeow.chiyogram.features.history.HistoryConstants;
import io.github.chiyomeow.chiyogram.features.history.HistoryDatabaseActions;
import io.github.chiyomeow.chiyogram.features.history.MessageHistoryController;
import io.github.chiyomeow.chiyogram.features.privacy.SpyPrivacyConfig;
import io.github.chiyomeow.chiyogram.features.privacy.exclusions.SaveDeletedConfig;
import io.github.chiyomeow.chiyogram.features.privacy.exclusions.SaveDeletedPreferences;
import io.github.chiyomeow.chiyogram.settings.base.BaseChiyoSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.components.SettingsDialogs;
import io.github.chiyomeow.chiyogram.settings.components.SettingsItems;
import io.github.chiyomeow.chiyogram.settings.screens.privacy.SaveExclusionsSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.search.SettingsSearchIndex;
import io.github.chiyomeow.chiyogram.utils.ShareUtils;

/**
 * Modern Telegram-Core-native Spy / Message History storage settings screen built on
 * {@link BaseChiyoSettingsActivity}, preserving search GUID {@code 18000}, alias {@code spy},
 * database backup/restore, and explicit Current Account vs All Accounts clear scoping.
 */
public class SpySettingsActivity extends BaseChiyoSettingsActivity {

    public static final String SCREEN_KEY = "spy";
    public static final int BASE_GUID = 18000;

    public static final String ROW_SAVE_EXCLUSIONS = "SaveExclusions";
    public static final String ROW_EXPORT_DB = "ExportAyuDB";
    public static final String ROW_IMPORT_DB = "ImportAyuDB";
    public static final String ROW_STATS_DELETED_MESSAGES = "AyuStatsDeletedMessages";
    public static final String ROW_STATS_DELETED_DIALOGS = "AyuStatsDeletedDialogs";
    public static final String ROW_STATS_READ_RECEIPTS = "AyuStatsReadReceipts";
    public static final String ROW_STATS_LAST_SEEN = "AyuStatsLastSeenRecords";
    public static final String ROW_CLEAR_DB = "ClearMessageDatabase";
    public static final String ROW_RETRY_CLEAN_ATTACHMENTS = "RetryCleanLeftoverAttachments";

    private static final int REQUEST_EXPORT_AYU_DB = 2401;
    private static final int REQUEST_IMPORT_AYU_DB = 2402;

    private static final int[] FOLDER_LIMIT_MB = new int[]{300, 1024, 2048, 5120, 16384, 0};
    private static final int[] MAX_FILE_SIZE_MB = new int[]{0, 10, 50, 100, 500};

    private static final int ID_SAVE_LAST_SEEN = 1;
    private static final int ID_RELATIVE_LAST_SEEN = 2;
    private static final int ID_SAVE_READ_RECEIPTS = 3;
    private static final int ID_SAVE_DELETED = 4;
    private static final int ID_SAVE_EDITS = 5;
    private static final int ID_SAVE_EXCLUSIONS = 6;
    private static final int ID_SAVE_DELETED_BOT_USER = 7;
    private static final int ID_SAVE_DELETED_BOT_CHAT = 8;
    private static final int ID_SAVE_MEDIA = 9;
    private static final int ID_ATTACHMENTS_SUBFOLDER = 10;
    private static final int ID_SIZE_LIMIT_SLIDER = 11;
    private static final int ID_EXPORT_DB = 12;
    private static final int ID_IMPORT_DB = 13;
    private static final int ID_STATS_DELETED_MESSAGES = 14;
    private static final int ID_STATS_DELETED_DIALOGS = 15;
    private static final int ID_STATS_READ_RECEIPTS = 16;
    private static final int ID_STATS_LAST_SEEN = 17;
    private static final int ID_CLEAR_DB = 18;
    private static final int ID_RETRY_CLEAN_ATTACHMENTS = 19;

    public static final SettingsSearchIndex.ScreenDescriptor SEARCH_DESCRIPTOR =
            new SettingsSearchIndex.ScreenDescriptor(
                    SCREEN_KEY,
                    Collections.emptyList(),
                    BASE_GUID,
                    R.drawable.msg_bot,
                    R.string.SpySettings,
                    Arrays.asList(
                            new SettingsSearchIndex.RowDescriptor(
                                    SpyPrivacyConfig.KEY_SAVE_LOCAL_LAST_SEEN,
                                    R.string.SaveLocalLastSeen,
                                    1
                            ),
                            new SettingsSearchIndex.RowDescriptor(
                                    SpyPrivacyConfig.KEY_SAVE_LOCAL_LAST_SEEN_RELATIVE,
                                    R.string.SaveLocalLastSeenRelative,
                                    3
                            ),
                            new SettingsSearchIndex.RowDescriptor(
                                    SpyPrivacyConfig.KEY_SAVE_READ_RECEIPTS,
                                    R.string.SaveReadReceipts,
                                    4
                            ),
                            new SettingsSearchIndex.RowDescriptor(
                                    SaveDeletedConfig.KEY_ENABLE_SAVE_DELETED_MESSAGES,
                                    R.string.EnableSaveDeletedMessages,
                                    6
                            ),
                            new SettingsSearchIndex.RowDescriptor(
                                    HistoryConfig.KEY_ENABLE_SAVE_EDITS_HISTORY,
                                    R.string.EnableSaveEditsHistory,
                                    7
                            ),
                            new SettingsSearchIndex.RowDescriptor(
                                    ROW_SAVE_EXCLUSIONS,
                                    R.string.SaveExclusions,
                                    8
                            ),
                            new SettingsSearchIndex.RowDescriptor(
                                    SaveDeletedConfig.KEY_SAVE_DELETED_MESSAGE_FOR_BOT_USER,
                                    R.string.SaveDeletedMessageForBotUser,
                                    9
                            ),
                            new SettingsSearchIndex.RowDescriptor(
                                    SaveDeletedConfig.KEY_SAVE_DELETED_MESSAGE_FOR_BOT,
                                    R.string.SaveDeletedMessageForBot,
                                    10,
                                    SaveDeletedConfig.SAVE_DELETED_MESSAGE_FOR_BOT_USER::get,
                                    SaveDeletedConfig.KEY_SAVE_DELETED_MESSAGE_FOR_BOT_USER
                            ),
                            new SettingsSearchIndex.RowDescriptor(
                                    HistoryConfig.KEY_MESSAGE_SAVING_SAVE_MEDIA,
                                    R.string.MessageSavingSaveMedia,
                                    12
                            ),
                            new SettingsSearchIndex.RowDescriptor(
                                    HistoryConfig.KEY_AYU_ATTACHMENTS_SUBFOLDER,
                                    R.string.AyuAttachmentsSubfolder,
                                    13
                            ),
                            new SettingsSearchIndex.RowDescriptor(
                                    HistoryConfig.KEY_AYU_ATTACHMENTS_MAX_SIZE_MB,
                                    R.string.AyuAttachmentsSizeLimit,
                                    15
                            ),
                            new SettingsSearchIndex.RowDescriptor(
                                    ROW_EXPORT_DB,
                                    R.string.ExportAyuDB,
                                    17
                            ),
                            new SettingsSearchIndex.RowDescriptor(
                                    ROW_IMPORT_DB,
                                    R.string.ImportAyuDB,
                                    18
                            ),
                            new SettingsSearchIndex.RowDescriptor(
                                    ROW_STATS_DELETED_MESSAGES,
                                    R.string.AyuStatsDeletedMessages,
                                    20
                            ),
                            new SettingsSearchIndex.RowDescriptor(
                                    ROW_STATS_DELETED_DIALOGS,
                                    R.string.AyuStatsDeletedDialogs,
                                    21
                            ),
                            new SettingsSearchIndex.RowDescriptor(
                                    ROW_STATS_READ_RECEIPTS,
                                    R.string.AyuStatsReadReceipts,
                                    22
                            ),
                            new SettingsSearchIndex.RowDescriptor(
                                    ROW_STATS_LAST_SEEN,
                                    R.string.AyuStatsLastSeenRecords,
                                    23
                            ),
                            new SettingsSearchIndex.RowDescriptor(
                                    ROW_CLEAR_DB,
                                    R.string.ClearMessageDatabase,
                                    24
                            )
                    ),
                    SpySettingsActivity::new
            );

    @Nullable
    private HistoryDatabaseActions.DatabaseStats currentStats;
    private SlideChooseView sizeLimitSlider;
    private boolean hasRetryablePendingAttachments;
    private volatile boolean fragmentDestroyed;

    @Override
    protected String getSettingsPrefix() {
        return SCREEN_KEY;
    }

    @Override
    protected CharSequence getTitle() {
        return getString(R.string.SpySettings);
    }

    @Nullable
    @Override
    protected String resolveLegacyRowIndex(int legacyIndex) {
        return SEARCH_DESCRIPTOR.findRowKeyByGuidOffset(legacyIndex);
    }

    @Nullable
    @Override
    protected String resolveHiddenRowFallback(String rowKey) {
        if (SaveDeletedConfig.KEY_SAVE_DELETED_MESSAGE_FOR_BOT.equals(rowKey)) {
            return SaveDeletedConfig.KEY_SAVE_DELETED_MESSAGE_FOR_BOT_USER;
        }
        return null;
    }

    @Override
    public boolean onFragmentCreate() {
        super.onFragmentCreate();
        fragmentDestroyed = false;
        SaveDeletedPreferences.preloadAsync();
        refreshStats();
        return true;
    }

    @Override
    public void onFragmentDestroy() {
        fragmentDestroyed = true;
        super.onFragmentDestroy();
    }

    @Override
    public void onResume() {
        super.onResume();
        updateItems(false);
        refreshStats();
    }

    @Override
    protected void onPrepareViews(Context context) {
        sizeLimitSlider = new SlideChooseView(context, getResourceProvider());
        sizeLimitSlider.setCallback(index -> {
            if (index >= 0 && index < FOLDER_LIMIT_MB.length) {
                HistoryConfig.AYU_ATTACHMENTS_MAX_SIZE_MB.set(FOLDER_LIMIT_MB[index]);
                MessageHistoryController.enforceAttachmentsSizeLimitAsync();
                AndroidUtilities.runOnUIThread(this::refreshStats, 1500);
            }
        });
        syncSizeLimitSlider();
    }

    private void syncSizeLimitSlider() {
        if (sizeLimitSlider == null) {
            return;
        }
        sizeLimitSlider.setOptions(
                getSelectedFolderLimitIndex(),
                "300 MB",
                "1 GB",
                "2 GB",
                "5 GB",
                "16 GB",
                getString(R.string.AyuAttachmentsSizeUnlimited)
        );
    }

    private int getSelectedFolderLimitIndex() {
        int currentMb = HistoryConfig.AYU_ATTACHMENTS_MAX_SIZE_MB.get();
        for (int i = 0; i < FOLDER_LIMIT_MB.length; i++) {
            if (FOLDER_LIMIT_MB[i] == currentMb) {
                return i;
            }
        }
        return 3; // 5 GB default
    }

    private void refreshStats() {
        if (fragmentDestroyed) {
            return;
        }
        long userId = getUserConfig().getClientUserId();
        HistoryDatabaseActions.loadStats(userId, stats -> {
            if (fragmentDestroyed || isFinishing()) {
                return;
            }
            currentStats = stats;
            updateItems(false);
        });
        Utilities.globalQueue.postRunnable(() -> {
            boolean retryable = MessageHistoryController.getInstance().hasRetryablePendingAttachments();
            AndroidUtilities.runOnUIThread(() -> {
                if (fragmentDestroyed || isFinishing()) {
                    return;
                }
                if (hasRetryablePendingAttachments != retryable) {
                    hasRetryablePendingAttachments = retryable;
                    updateItems(false);
                }
            });
        });
    }

    @Override
    protected void onConfigImported(String rowKey, Object value) {
        if (SpyPrivacyConfig.KEY_SAVE_LOCAL_LAST_SEEN_RELATIVE.equals(rowKey)) {
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
        } else if (HistoryConfig.KEY_AYU_ATTACHMENTS_SUBFOLDER.equals(rowKey)) {
            MessageHistoryController.initializeAttachmentsFolder();
            refreshStats();
        } else if (HistoryConfig.KEY_AYU_ATTACHMENTS_MAX_SIZE_MB.equals(rowKey)) {
            syncSizeLimitSlider();
            MessageHistoryController.enforceAttachmentsSizeLimitAsync();
            AndroidUtilities.runOnUIThread(this::refreshStats, 1500);
        }
    }

    @Override
    protected void buildItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        // Last Seen & Read Receipts
        items.add(SettingsItems.header(getString(R.string.SpySettings)));
        addRow(items,
                SettingsItems.toggle(ID_SAVE_LAST_SEEN, getString(R.string.SaveLocalLastSeen),
                        SpyPrivacyConfig.SAVE_LOCAL_LAST_SEEN.get()),
                SpyPrivacyConfig.KEY_SAVE_LOCAL_LAST_SEEN,
                SpyPrivacyConfig.SAVE_LOCAL_LAST_SEEN);
        items.add(SettingsItems.shadow(getString(R.string.SaveLocalLastSeenInfo)));

        addRow(items,
                SettingsItems.toggle(ID_RELATIVE_LAST_SEEN, getString(R.string.SaveLocalLastSeenRelative),
                        SpyPrivacyConfig.SAVE_LOCAL_LAST_SEEN_RELATIVE.get()),
                SpyPrivacyConfig.KEY_SAVE_LOCAL_LAST_SEEN_RELATIVE,
                SpyPrivacyConfig.SAVE_LOCAL_LAST_SEEN_RELATIVE);
        addRow(items,
                SettingsItems.toggle(ID_SAVE_READ_RECEIPTS, getString(R.string.SaveReadReceipts),
                        SpyPrivacyConfig.SAVE_READ_RECEIPTS.get()),
                SpyPrivacyConfig.KEY_SAVE_READ_RECEIPTS,
                SpyPrivacyConfig.SAVE_READ_RECEIPTS);
        items.add(SettingsItems.shadow(getString(R.string.SaveReadReceiptsInfo)));

        // Message Saving
        addRow(items,
                SettingsItems.toggle(ID_SAVE_DELETED, getString(R.string.EnableSaveDeletedMessages),
                        SaveDeletedConfig.ENABLE_SAVE_DELETED_MESSAGES.get()),
                SaveDeletedConfig.KEY_ENABLE_SAVE_DELETED_MESSAGES,
                SaveDeletedConfig.ENABLE_SAVE_DELETED_MESSAGES);
        addRow(items,
                SettingsItems.toggle(ID_SAVE_EDITS, getString(R.string.EnableSaveEditsHistory),
                        HistoryConfig.ENABLE_SAVE_EDITS_HISTORY.get()),
                HistoryConfig.KEY_ENABLE_SAVE_EDITS_HISTORY,
                HistoryConfig.ENABLE_SAVE_EDITS_HISTORY);
        int excludedCount = SaveDeletedPreferences.getExcludedCount(currentAccount);
        String exclusionsValue = excludedCount == 0
                ? getString(R.string.SaveExclusionsAll)
                : LocaleController.formatString(R.string.SaveExclusionsCount, excludedCount);
        addRow(items,
                SettingsItems.textValue(ID_SAVE_EXCLUSIONS, getString(R.string.SaveExclusions), exclusionsValue),
                ROW_SAVE_EXCLUSIONS,
                null);
        boolean saveForBotUser = SaveDeletedConfig.SAVE_DELETED_MESSAGE_FOR_BOT_USER.get();
        addRow(items,
                SettingsItems.toggle(ID_SAVE_DELETED_BOT_USER, getString(R.string.SaveDeletedMessageForBotUser),
                        saveForBotUser),
                SaveDeletedConfig.KEY_SAVE_DELETED_MESSAGE_FOR_BOT_USER,
                SaveDeletedConfig.SAVE_DELETED_MESSAGE_FOR_BOT_USER);
        if (saveForBotUser) {
            addRow(items,
                    SettingsItems.toggle(ID_SAVE_DELETED_BOT_CHAT, getString(R.string.SaveDeletedMessageForBot),
                            SaveDeletedConfig.SAVE_DELETED_MESSAGE_FOR_BOT.get()),
                    SaveDeletedConfig.KEY_SAVE_DELETED_MESSAGE_FOR_BOT,
                    SaveDeletedConfig.SAVE_DELETED_MESSAGE_FOR_BOT);
        }
        items.add(SettingsItems.shadow(null));

        // Attachments
        addRow(items,
                SettingsItems.toggleWithSubtitle(
                        ID_SAVE_MEDIA,
                        getString(R.string.MessageSavingSaveMedia),
                        getString(R.string.SaveAttachmentsConfigureHint),
                        HistoryConfig.MESSAGE_SAVING_SAVE_MEDIA.get()
                ),
                HistoryConfig.KEY_MESSAGE_SAVING_SAVE_MEDIA,
                HistoryConfig.MESSAGE_SAVING_SAVE_MEDIA);
        addRow(items,
                SettingsItems.textValue(
                        ID_ATTACHMENTS_SUBFOLDER,
                        getString(R.string.AyuAttachmentsSubfolder),
                        MessageHistoryController.getAttachmentsSubfolder()
                ),
                HistoryConfig.KEY_AYU_ATTACHMENTS_SUBFOLDER,
                HistoryConfig.AYU_ATTACHMENTS_SUBFOLDER);
        items.add(SettingsItems.header(getString(R.string.AyuAttachmentsSizeLimit)));
        if (sizeLimitSlider != null) {
            syncSizeLimitSlider();
            addRow(items,
                    SettingsItems.custom(ID_SIZE_LIMIT_SLIDER, sizeLimitSlider),
                    HistoryConfig.KEY_AYU_ATTACHMENTS_MAX_SIZE_MB,
                    HistoryConfig.AYU_ATTACHMENTS_MAX_SIZE_MB);
        }
        items.add(SettingsItems.shadow(getString(R.string.AyuAttachmentsSizeLimitInfo)));

        // Database export / import
        addRow(items,
                SettingsItems.action(ID_EXPORT_DB, R.drawable.export_solar, getString(R.string.ExportAyuDB)),
                ROW_EXPORT_DB,
                null);
        addRow(items,
                SettingsItems.action(ID_IMPORT_DB, R.drawable.import_solar, getString(R.string.ImportAyuDB)),
                ROW_IMPORT_DB,
                null);
        items.add(SettingsItems.shadow(null));

        // Statistics & scoped clear
        items.add(SettingsItems.header(getString(R.string.Statistics)));
        addRow(items,
                SettingsItems.textValue(ID_STATS_DELETED_MESSAGES, getString(R.string.AyuStatsDeletedMessages),
                        currentStats != null ? String.valueOf(currentStats.deletedMessagesCount) : "..."),
                ROW_STATS_DELETED_MESSAGES,
                null);
        addRow(items,
                SettingsItems.textValue(ID_STATS_DELETED_DIALOGS, getString(R.string.AyuStatsDeletedDialogs),
                        currentStats != null ? String.valueOf(currentStats.deletedDialogsCount) : "..."),
                ROW_STATS_DELETED_DIALOGS,
                null);
        addRow(items,
                SettingsItems.textValue(ID_STATS_READ_RECEIPTS, getString(R.string.AyuStatsReadReceipts),
                        currentStats != null ? String.valueOf(currentStats.readReceiptsCount) : "..."),
                ROW_STATS_READ_RECEIPTS,
                null);
        addRow(items,
                SettingsItems.textValue(ID_STATS_LAST_SEEN, getString(R.string.AyuStatsLastSeenRecords),
                        currentStats != null ? String.valueOf(currentStats.lastSeenCount) : "..."),
                ROW_STATS_LAST_SEEN,
                null);

        long fallbackTotal = HistoryDatabaseActions.getLastKnownTotalSize();
        String sizeText = currentStats != null
                ? AndroidUtilities.formatFileSize(currentStats.totalSize)
                : (fallbackTotal > 0 ? AndroidUtilities.formatFileSize(fallbackTotal) : "...");
        addRow(items,
                UItem.asButton(
                        ID_CLEAR_DB,
                        R.drawable.msg_clear,
                        LocaleController.formatString(R.string.AyuStatsClearFormat, sizeText)
                ).red(),
                ROW_CLEAR_DB,
                null);
        if (hasRetryablePendingAttachments) {
            addRow(items,
                    UItem.asButton(
                            ID_RETRY_CLEAN_ATTACHMENTS,
                            R.drawable.msg_retry_solar,
                            getString(R.string.RetryCleanLeftoverAttachments)
                    ),
                    ROW_RETRY_CLEAN_ATTACHMENTS,
                    null);
        }
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item == null) {
            return;
        }
        switch (item.id) {
            case ID_SAVE_LAST_SEEN:
                SpyPrivacyConfig.SAVE_LOCAL_LAST_SEEN.set(!SpyPrivacyConfig.SAVE_LOCAL_LAST_SEEN.get());
                updateItems(true);
                break;
            case ID_RELATIVE_LAST_SEEN:
                SpyPrivacyConfig.SAVE_LOCAL_LAST_SEEN_RELATIVE.set(!SpyPrivacyConfig.SAVE_LOCAL_LAST_SEEN_RELATIVE.get());
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                updateItems(true);
                break;
            case ID_SAVE_READ_RECEIPTS:
                SpyPrivacyConfig.SAVE_READ_RECEIPTS.set(!SpyPrivacyConfig.SAVE_READ_RECEIPTS.get());
                updateItems(true);
                break;
            case ID_SAVE_DELETED:
                SaveDeletedConfig.ENABLE_SAVE_DELETED_MESSAGES.set(!SaveDeletedConfig.ENABLE_SAVE_DELETED_MESSAGES.get());
                updateItems(true);
                break;
            case ID_SAVE_EDITS:
                HistoryConfig.ENABLE_SAVE_EDITS_HISTORY.set(!HistoryConfig.ENABLE_SAVE_EDITS_HISTORY.get());
                updateItems(true);
                break;
            case ID_SAVE_EXCLUSIONS:
                presentFragment(new SaveExclusionsSettingsActivity());
                break;
            case ID_SAVE_DELETED_BOT_USER:
                SaveDeletedConfig.SAVE_DELETED_MESSAGE_FOR_BOT_USER.set(
                        !SaveDeletedConfig.SAVE_DELETED_MESSAGE_FOR_BOT_USER.get());
                updateItems(true);
                break;
            case ID_SAVE_DELETED_BOT_CHAT:
                SaveDeletedConfig.SAVE_DELETED_MESSAGE_FOR_BOT.set(
                        !SaveDeletedConfig.SAVE_DELETED_MESSAGE_FOR_BOT.get());
                updateItems(true);
                break;
            case ID_SAVE_MEDIA: {
                boolean tappedSwitch = view != null && (LocaleController.isRTL
                        ? x <= AndroidUtilities.dp(76)
                        : x >= (view.getMeasuredWidth() - AndroidUtilities.dp(76)));
                if (tappedSwitch) {
                    HistoryConfig.MESSAGE_SAVING_SAVE_MEDIA.set(!HistoryConfig.MESSAGE_SAVING_SAVE_MEDIA.get());
                    updateItems(true);
                } else {
                    showAttachmentsConfigSheet();
                }
                break;
            }
            case ID_ATTACHMENTS_SUBFOLDER:
                SettingsDialogs.showTextInputDialog(
                        getParentActivity(),
                        getString(R.string.AyuAttachmentsSubfolder),
                        MessageHistoryController.getAttachmentsSubfolder(),
                        getString(R.string.AyuAttachmentsFolderHint),
                        input -> {
                            String sanitized = MessageHistoryController.sanitizeAttachmentsSubfolder(input);
                            HistoryConfig.AYU_ATTACHMENTS_SUBFOLDER.set(sanitized);
                            MessageHistoryController.initializeAttachmentsFolder();
                            updateItems(false);
                            refreshStats();
                        }
                );
                break;
            case ID_EXPORT_DB:
                startExportAyuDb();
                break;
            case ID_IMPORT_DB:
                confirmImportAyuDb();
                break;
            case ID_CLEAR_DB:
                confirmClearDatabase();
                break;
            case ID_RETRY_CLEAN_ATTACHMENTS:
                runRetryCleanAttachmentsOnly();
                break;
            default:
                break;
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
        AlertDialog progressDialog = new AlertDialog(getParentActivity(), AlertDialog.ALERT_TYPE_SPINNER, getResourceProvider());
        progressDialog.setCanCancel(false);
        progressDialog.show();
        Utilities.globalQueue.postRunnable(() -> {
            if (clearAllAccounts) {
                MessageHistoryController.CleanAllResult result = MessageHistoryController.getInstance().cleanAllDetailed();
                AndroidUtilities.runOnUIThread(() -> {
                    try {
                        progressDialog.dismiss();
                    } catch (Throwable ignore) {
                    }
                    if (!fragmentDestroyed && getParentActivity() != null) {
                        if (result == MessageHistoryController.CleanAllResult.SUCCESS) {
                            BulletinFactory.of(this).createSimpleBulletin(
                                    R.raw.done, getString(R.string.ClearMessageDatabaseNotification)).show();
                        } else if (result == MessageHistoryController.CleanAllResult.PARTIAL_ATTACHMENTS_REMAINING) {
                            showPartialAttachmentsBulletin();
                        } else {
                            BulletinFactory.of(this).createSimpleBulletin(
                                    R.raw.error, getString(R.string.ErrorOccurred)).show();
                        }
                    }
                    refreshStats();
                });
            } else {
                boolean success = MessageHistoryController.getInstance().cleanAccount(userId);
                AndroidUtilities.runOnUIThread(() -> {
                    try {
                        progressDialog.dismiss();
                    } catch (Throwable ignore) {
                    }
                    if (!fragmentDestroyed && getParentActivity() != null) {
                        if (success) {
                            BulletinFactory.of(this).createSimpleBulletin(
                                    R.raw.done, getString(R.string.ClearMessageDatabaseNotification)).show();
                        } else {
                            BulletinFactory.of(this).createSimpleBulletin(
                                    R.raw.error, getString(R.string.ErrorOccurred)).show();
                        }
                    }
                    refreshStats();
                });
            }
        });
    }

    private void runRetryCleanAttachmentsOnly() {
        if (getParentActivity() == null) {
            return;
        }
        AlertDialog progressDialog = new AlertDialog(getParentActivity(), AlertDialog.ALERT_TYPE_SPINNER, getResourceProvider());
        progressDialog.setCanCancel(false);
        progressDialog.show();
        Utilities.globalQueue.postRunnable(() -> {
            boolean cleaned = MessageHistoryController.getInstance().cleanAttachmentsOnly();
            AndroidUtilities.runOnUIThread(() -> {
                try {
                    progressDialog.dismiss();
                } catch (Throwable ignore) {
                }
                if (!fragmentDestroyed && getParentActivity() != null) {
                    if (cleaned) {
                        BulletinFactory.of(this).createSimpleBulletin(
                                R.raw.done, getString(R.string.ClearAttachmentsOnlyNotification)).show();
                    } else {
                        showPartialAttachmentsBulletin();
                    }
                }
                refreshStats();
            });
        });
    }

    private void showPartialAttachmentsBulletin() {
        MessageHistoryController controller = MessageHistoryController.getInstance();
        if (controller.hasUnreadablePendingAttachments() && !controller.hasRetryablePendingAttachments()) {
            BulletinFactory.of(this).createSimpleBulletin(
                    R.raw.error,
                    getString(R.string.ClearMessageDatabaseUnreadableAttachmentsNotification)
            ).show();
        } else {
            BulletinFactory.of(this).createSimpleBulletin(
                    R.raw.error,
                    getString(R.string.ClearMessageDatabasePartialAttachmentsNotification),
                    getString(R.string.Retry),
                    this::runRetryCleanAttachmentsOnly
            ).show();
        }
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
        AlertDialog progressDialog = new AlertDialog(getParentActivity(), AlertDialog.ALERT_TYPE_SPINNER, getResourceProvider());
        progressDialog.setCanCancel(false);
        progressDialog.show();
        Utilities.globalQueue.postRunnable(() -> {
            try {
                File exportFile = new File(AndroidUtilities.getCacheDir(), HistoryConstants.DATABASE_EXPORT_FILE_NAME);
                HistoryDatabaseActions.exportDatabaseToFile(exportFile);
                AndroidUtilities.runOnUIThread(() -> {
                    Context parentActivity = getParentActivity();
                    try {
                        progressDialog.dismiss();
                    } catch (Throwable ignore) {
                    }
                    if (!fragmentDestroyed && parentActivity != null) {
                        ShareUtils.shareFile(parentActivity, exportFile);
                    }
                });
            } catch (Exception e) {
                FileLog.e(e);
                AndroidUtilities.runOnUIThread(() -> {
                    try {
                        progressDialog.dismiss();
                    } catch (Throwable ignore) {
                    }
                    if (!fragmentDestroyed && getParentActivity() != null) {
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
        BottomSheet.Builder builder = new BottomSheet.Builder(getParentActivity(), false, getResourceProvider());
        builder.setApplyTopPadding(false);
        builder.setApplyBottomPadding(false);
        LinearLayout linearLayout = new LinearLayout(getParentActivity());
        linearLayout.setOrientation(LinearLayout.VERTICAL);
        builder.setCustomView(linearLayout);

        HeaderCell headerCell = new HeaderCell(getParentActivity(), Theme.key_dialogTextBlue2, 21, 15, false, getResourceProvider());
        headerCell.setText(getString(R.string.MessageSavingSaveMedia).toUpperCase());
        linearLayout.addView(headerCell, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        TextCheckBoxCell[] cells = new TextCheckBoxCell[5];
        for (int a = 0; a < cells.length; a++) {
            TextCheckBoxCell checkBoxCell = cells[a] = new TextCheckBoxCell(getParentActivity(), true, false);
            if (a == 0) {
                cells[a].setTextAndCheck(getString(R.string.MessageSavingSaveMediaInPrivateChats), HistoryConfig.SAVE_MEDIA_IN_PRIVATE_CHATS.get(), true);
            } else if (a == 1) {
                cells[a].setTextAndCheck(getString(R.string.MessageSavingSaveMediaInPublicChannels), HistoryConfig.SAVE_MEDIA_IN_PUBLIC_CHANNELS.get(), true);
            } else if (a == 2) {
                cells[a].setTextAndCheck(getString(R.string.MessageSavingSaveMediaInPrivateChannels), HistoryConfig.SAVE_MEDIA_IN_PRIVATE_CHANNELS.get(), true);
            } else if (a == 3) {
                cells[a].setTextAndCheck(getString(R.string.MessageSavingSaveMediaInPublicGroups), HistoryConfig.SAVE_MEDIA_IN_PUBLIC_GROUPS.get(), true);
            } else {
                cells[a].setTextAndCheck(getString(R.string.MessageSavingSaveMediaInPrivateGroups), HistoryConfig.SAVE_MEDIA_IN_PRIVATE_GROUPS.get(), true);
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

        HeaderCell fileLimitHeader = new HeaderCell(getParentActivity(), Theme.key_dialogTextBlue2, 21, 12, false, getResourceProvider());
        fileLimitHeader.setText(getString(R.string.AyuMaxFileSize).toUpperCase());
        linearLayout.addView(fileLimitHeader, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        final int[] selectedFileLimitMb = {HistoryConfig.AYU_SAVE_MEDIA_MAX_FILE_MB.get()};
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
        cancelView.setTextColor(Theme.getColor(Theme.key_dialogTextBlue2, getResourceProvider()));
        cancelView.setGravity(Gravity.CENTER);
        cancelView.setTypeface(AndroidUtilities.getTypeface("fonts/rmedium.ttf"));
        cancelView.setText(getString(R.string.Cancel).toUpperCase());
        cancelView.setPadding(AndroidUtilities.dp(10), 0, AndroidUtilities.dp(10), 0);
        buttonsLayout.addView(cancelView, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, 36, Gravity.TOP | Gravity.LEFT));
        cancelView.setOnClickListener(v14 -> builder.getDismissRunnable().run());

        TextView saveView = new TextView(getParentActivity());
        saveView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        saveView.setTextColor(Theme.getColor(Theme.key_dialogTextBlue2, getResourceProvider()));
        saveView.setGravity(Gravity.CENTER);
        saveView.setTypeface(AndroidUtilities.getTypeface("fonts/rmedium.ttf"));
        saveView.setText(getString(R.string.Save).toUpperCase());
        saveView.setPadding(AndroidUtilities.dp(10), 0, AndroidUtilities.dp(10), 0);
        buttonsLayout.addView(saveView, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, 36, Gravity.TOP | Gravity.RIGHT));
        saveView.setOnClickListener(v1 -> {
            HistoryConfig.SAVE_MEDIA_IN_PRIVATE_CHATS.set(cells[0].isChecked());
            HistoryConfig.SAVE_MEDIA_IN_PUBLIC_CHANNELS.set(cells[1].isChecked());
            HistoryConfig.SAVE_MEDIA_IN_PRIVATE_CHANNELS.set(cells[2].isChecked());
            HistoryConfig.SAVE_MEDIA_IN_PUBLIC_GROUPS.set(cells[3].isChecked());
            HistoryConfig.SAVE_MEDIA_IN_PRIVATE_GROUPS.set(cells[4].isChecked());
            HistoryConfig.AYU_SAVE_MEDIA_MAX_FILE_MB.set(selectedFileLimitMb[0]);
            builder.getDismissRunnable().run();
        });
        showDialog(builder.create());
    }
}
