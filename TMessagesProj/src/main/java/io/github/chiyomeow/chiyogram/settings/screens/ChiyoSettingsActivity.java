package io.github.chiyomeow.chiyogram.settings.screens;

import static org.telegram.messenger.LocaleController.getString;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.widget.EditText;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.ActionBarMenuItem;
import org.telegram.ui.ActionBar.ActionBarMenuSubItem;
import org.telegram.ui.ActionBar.SimpleActionBarMenu;
import org.telegram.ui.ActionBar.SimpleActionBarMenuItem;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.BasePermissionsActivity;
import org.telegram.ui.Cells.SettingsSearchCell;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalRecyclerView;
import org.telegram.ui.DocumentSelectActivity;
import org.telegram.ui.LaunchActivity;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import io.github.chiyomeow.chiyogram.core.process.AppRestartActivity;
import io.github.chiyomeow.chiyogram.features.privacy.passcode.PasscodeManager;
import io.github.chiyomeow.chiyogram.settings.backup.SettingsBackupDialogs;
import io.github.chiyomeow.chiyogram.settings.base.BaseChiyoSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.components.SettingsItems;
import io.github.chiyomeow.chiyogram.settings.navigation.SettingsRouter;
import io.github.chiyomeow.chiyogram.settings.screens.history.AyuSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.privacy.PasscodeSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.search.ChiyoSettingsSearchController;
import io.github.chiyomeow.chiyogram.settings.search.SettingsSearchIndex;
import io.github.chiyomeow.chiyogram.settings.search.SettingsSearchResult;
import io.github.chiyomeow.chiyogram.ui.dialogs.AlertHelper;

/**
 * Modern Telegram-Core-native root entry screen for Chiyo-Settings replacing legacy
 * {@code tw.nekomimi.nekogram.settings.NekoSettingsActivity} and
 * {@code BaseNekoSettingsActivity}.
 *
 * <p>Preserves the established category ordering ({@code General -> Appearance -> AyuMoments ->
 * Translator -> Chat -> [Passcode] -> Experimental | About}) while adding native collapsible
 * in-page ChiyoGram settings search and unified backup/import/reset flows.
 */
public class ChiyoSettingsActivity extends BaseChiyoSettingsActivity
        implements NotificationCenter.NotificationCenterDelegate {

    public static final int ID_GENERAL = 1;
    public static final int ID_APPEARANCE = 2;
    public static final int ID_AYU = 3;
    public static final int ID_TRANSLATOR = 4;
    public static final int ID_CHAT = 5;
    public static final int ID_PASSCODE = 6;
    public static final int ID_EXPERIMENTAL = 7;
    public static final int ID_ABOUT = 8;

    public static final String ROW_GENERAL = "general";
    public static final String ROW_APPEARANCE = "appearance";
    public static final String ROW_AYU = "ayu";
    public static final String ROW_TRANSLATOR = "translator";
    public static final String ROW_CHAT = "chat";
    public static final String ROW_PASSCODE = "passcode";
    public static final String ROW_EXPERIMENTAL = "experimental";
    public static final String ROW_ABOUT = "about";

    private static final int MENU_SEARCH = 1;
    private static final int MENU_MORE = 2;
    private static final int MENU_RESTART = 10;
    private static final int MENU_IMPORT = 11;
    private static final int MENU_EXPORT = 12;
    private static final int MENU_RESET = 13;

    private static final int REQUEST_IMPORT_SETTINGS = 21;

    public static final class CategoryEntry {
        public final int id;
        public final String rowKey;
        public final int iconResId;
        public final int titleResId;
        @Nullable
        public final String literalTitle;

        public CategoryEntry(int id, String rowKey, int iconResId, int titleResId, @Nullable String literalTitle) {
            this.id = id;
            this.rowKey = rowKey;
            this.iconResId = iconResId;
            this.titleResId = titleResId;
            this.literalTitle = literalTitle;
        }
    }

    /**
     * Pure-Java category builder preserving exact flat ordering and dynamic Passcode visibility.
     */
    @NonNull
    public static List<CategoryEntry> buildVisiblePrimaryCategories(boolean passcodeHidden) {
        List<CategoryEntry> list = new ArrayList<>(7);
        list.add(new CategoryEntry(ID_GENERAL, ROW_GENERAL, R.drawable.msg_media, R.string.General, null));
        list.add(new CategoryEntry(ID_APPEARANCE, ROW_APPEARANCE, R.drawable.msg_theme, R.string.Appearance, null));
        list.add(new CategoryEntry(ID_AYU, ROW_AYU, R.drawable.msg_reactions2, 0, "AyuMoments"));
        list.add(new CategoryEntry(ID_TRANSLATOR, ROW_TRANSLATOR, R.drawable.ic_translate, R.string.TranslatorSettings, null));
        list.add(new CategoryEntry(ID_CHAT, ROW_CHAT, R.drawable.msg_discussion, R.string.Chat, null));
        if (!passcodeHidden) {
            list.add(new CategoryEntry(ID_PASSCODE, ROW_PASSCODE, R.drawable.msg_permissions, R.string.PasscodeNeko, null));
        }
        list.add(new CategoryEntry(ID_EXPERIMENTAL, ROW_EXPERIMENTAL, R.drawable.msg_fave, R.string.Experimental, null));
        return list;
    }

    private ActionBarMenuItem searchItem;
    private ChiyoSettingsSearchController searchController;

    @Override
    public boolean onFragmentCreate() {
        NotificationCenter.getInstance(currentAccount).addObserver(this, NotificationCenter.updateSearchSettings);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        NotificationCenter.getInstance(currentAccount).removeObserver(this, NotificationCenter.updateSearchSettings);
        super.onFragmentDestroy();
    }

    @Override
    protected CharSequence getTitle() {
        return getString(R.string.NekoSettings);
    }

    @Override
    protected void onPrepareViews(Context context) {
        searchController = new ChiyoSettingsSearchController(
                () -> SettingsRouter.buildGlobalSearchResults(
                        fragment -> AndroidUtilities.runOnUIThread(() -> {
                            try {
                                presentFragment(fragment);
                            } catch (Exception ignore) {
                            }
                        })
                ),
                SettingsSearchIndex::isGuidVisible,
                Utilities.searchQueue::postRunnable,
                AndroidUtilities::runOnUIThread,
                () -> updateItems(false)
        );
    }

    @Override
    protected void onViewCreated(Context context) {
        SimpleActionBarMenu menu = simpleActionBar.createMenu();
        searchItem = menu.addItem(MENU_SEARCH, R.drawable.outline_header_search, getResourceProvider())
                .setIsSearchField(true)
                .setActionBarMenuItemSearchListener(new ActionBarMenuItem.ActionBarMenuItemSearchListener() {
                    @Override
                    public void onSearchExpand() {
                        if (searchController != null) {
                            searchController.onSearchExpanded();
                        }
                        updateItems(false);
                    }

                    @Override
                    public void onSearchCollapse() {
                        if (searchController != null) {
                            searchController.onSearchCollapsed();
                        }
                        updateItems(false);
                    }

                    @Override
                    public void onTextChanged(EditText editText) {
                        if (searchController != null) {
                            CharSequence txt = editText != null ? editText.getText() : "";
                            searchController.search(txt != null ? txt.toString() : "");
                        }
                    }
                });
        searchItem.setSearchFieldHint(getString(R.string.Search));

        SimpleActionBarMenuItem moreItem = menu.addItem(MENU_MORE, R.drawable.ic_ab_other, getResourceProvider());
        moreItem.setContentDescription(getString(R.string.AccDescrMoreOptions));
        moreItem.addSubItem(MENU_RESTART, R.drawable.msg_retry_solar, getString(R.string.RestartApp));
        moreItem.addColoredGap();
        moreItem.addSubItem(MENU_IMPORT, R.drawable.import_solar, getString(R.string.ImportSettings));
        moreItem.addSubItem(MENU_EXPORT, R.drawable.export_solar, getString(R.string.BackupSettings));
        moreItem.addColoredGap();
        ActionBarMenuSubItem resetItem = moreItem.addSubItem(MENU_RESET, R.drawable.msg_reset_solar, getString(R.string.ResetSettings));
        int red = Theme.getColor(Theme.key_text_RedRegular, getResourceProvider());
        resetItem.setColors(red, red);
        resetItem.setSelectorColor(Theme.multAlpha(red, .12f));

        if (listView != null) {
            listView.addOnScrollListener(new RecyclerView.OnScrollListener() {
                @Override
                public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                    if (listView.scrollingByUser && searchController != null && searchController.isSearchActive()) {
                        AndroidUtilities.hideKeyboard(fragmentView);
                    }
                }
            });
        }
    }

    @Override
    public void onResume() {
        // Invalidate hidden search results BEFORE super.onResume() triggers updateItems(false).
        if (searchController != null) {
            searchController.refreshSnapshotAndRerunIfActive();
        }
        super.onResume();
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.updateSearchSettings) {
            // Prune invisible results BEFORE redrawing so hidden Passcode titles disappear immediately.
            if (searchController != null) {
                searchController.refreshSnapshotAndRerunIfActive();
            }
            updateItems(false);
        }
    }

    @Override
    public boolean onBackPressed(boolean invoked) {
        if (simpleActionBar != null && simpleActionBar.isSearchFieldVisible()) {
            if (invoked) {
                simpleActionBar.closeSearchField();
            }
            return false;
        }
        return super.onBackPressed(invoked);
    }

    @Override
    protected void onActionBarItemClick(int id) {
        Activity parent = getParentActivity();
        if (id == MENU_RESTART) {
            if (parent != null) {
                AppRestartActivity.triggerRebirth(parent, new Intent(parent, LaunchActivity.class));
            }
        } else if (id == MENU_IMPORT) {
            if (Build.VERSION.SDK_INT >= 33) {
                openFilePicker();
            } else if (parent != null) {
                DocumentSelectActivity activity = createLegacyDocumentSelectActivity(parent);
                if (activity != null) {
                    presentFragment(activity);
                }
            }
        } else if (id == MENU_EXPORT) {
            SettingsBackupDialogs.showBackupDialog(parent, getResourceProvider());
        } else if (id == MENU_RESET) {
            SettingsBackupDialogs.showResetConfirmDialog(parent);
        }
    }

    @Override
    protected void buildItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        if (searchController != null && searchController.isSearchActive()) {
            List<SettingsSearchResult> results = searchController.getResults();
            String query = searchController.getCurrentQuery();
            if (results.isEmpty() && !query.isEmpty()) {
                items.add(SettingsItems.shadow(getString(R.string.NoResult)));
                return;
            }
            int highlightColor = getThemedColor(Theme.key_windowBackgroundWhiteBlueText4);
            for (SettingsSearchResult r : results) {
                CharSequence highlighted = buildHighlightedTitle(r.searchTitle, query, highlightColor);
                items.add(SearchResultCellFactory.of(r, highlighted, query));
            }
            return;
        }

        List<CategoryEntry> primary = buildVisiblePrimaryCategories(PasscodeManager.isSettingsHidden());
        for (CategoryEntry entry : primary) {
            CharSequence label = entry.literalTitle != null ? entry.literalTitle : getString(entry.titleResId);
            addRow(items, SettingsItems.action(entry.id, entry.iconResId, label), entry.rowKey, null);
        }
        items.add(SettingsItems.shadow(null));
        addRow(items, SettingsItems.action(ID_ABOUT, R.drawable.msg_info, getString(R.string.About)), ROW_ABOUT, null);
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item.object instanceof SettingsSearchResult result) {
            if (searchController != null) {
                searchController.openResult(result);
            }
            return;
        }
        switch (item.id) {
            case ID_GENERAL:
                presentFragment(new GeneralSettingsActivity());
                break;
            case ID_APPEARANCE:
                presentFragment(new AppearanceSettingsActivity());
                break;
            case ID_AYU:
                presentFragment(new AyuSettingsActivity());
                break;
            case ID_TRANSLATOR:
                presentFragment(new TranslatorSettingsActivity());
                break;
            case ID_CHAT:
                presentFragment(new ChatSettingsActivity());
                break;
            case ID_PASSCODE:
                if (PasscodeManager.isSettingsHidden()) {
                    updateItems(true);
                    return;
                }
                presentFragment(new PasscodeSettingsActivity());
                break;
            case ID_EXPERIMENTAL:
                presentFragment(new ExperimentalSettingsActivity());
                break;
            case ID_ABOUT:
                presentFragment(new AboutSettingsActivity());
                break;
            default:
                break;
        }
    }

    private CharSequence buildHighlightedTitle(@Nullable String title, @NonNull String normalizedQuery, int color) {
        if (title == null || title.isEmpty()) {
            return "";
        }
        List<int[]> ranges = ChiyoSettingsSearchController.computeHighlightRanges(title, normalizedQuery);
        if (ranges.isEmpty()) {
            return title;
        }
        SpannableStringBuilder ssb = new SpannableStringBuilder(title);
        for (int[] range : ranges) {
            try {
                ssb.setSpan(new ForegroundColorSpan(color), range[0], range[1], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } catch (Exception ignore) {
            }
        }
        return ssb;
    }

    @Nullable
    private DocumentSelectActivity createLegacyDocumentSelectActivity(@NonNull Activity parent) {
        try {
            if (parent.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                parent.requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, BasePermissionsActivity.REQUEST_CODE_EXTERNAL_STORAGE);
                return null;
            }
        } catch (Throwable ignore) {
        }
        DocumentSelectActivity fragment = new DocumentSelectActivity(false);
        fragment.setMaxSelectedFiles(1);
        fragment.setAllowPhoto(false);
        fragment.setDelegate(new DocumentSelectActivity.DocumentSelectActivityDelegate() {
            @Override
            public void didSelectFiles(DocumentSelectActivity activity, ArrayList<String> files, String caption, boolean notify, int scheduleDate) {
                activity.finishFragment();
                if (files != null && !files.isEmpty()) {
                    SettingsBackupDialogs.showImportConfirmDialog(parent, new File(files.get(0)));
                }
            }

            @Override
            public void didSelectPhotos(ArrayList<SendMessagesHelper.SendingMediaInfo> photos, boolean notify, int scheduleDate) {
            }

            @Override
            public void startDocumentSelectActivity() {
            }
        });
        return fragment;
    }

    private void openFilePicker() {
        Intent openDocIntent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        openDocIntent.addCategory(Intent.CATEGORY_OPENABLE);
        openDocIntent.setType("*/*");
        openDocIntent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "application/json",
                "text/plain",
                "application/octet-stream"
        });
        try {
            startActivityForResult(openDocIntent, REQUEST_IMPORT_SETTINGS);
        } catch (ActivityNotFoundException primaryError) {
            Intent fallbackIntent = new Intent(Intent.ACTION_GET_CONTENT);
            fallbackIntent.setType("application/json");
            fallbackIntent.addCategory(Intent.CATEGORY_OPENABLE);
            try {
                startActivityForResult(fallbackIntent, REQUEST_IMPORT_SETTINGS);
            } catch (ActivityNotFoundException ex) {
                AlertHelper.showSimpleAlert(getParentActivity(), ex);
            }
        }
    }

    @Override
    public void onActivityResultFragment(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQUEST_IMPORT_SETTINGS && resultCode == Activity.RESULT_OK && data != null) {
            Uri uri = data.getData();
            if (uri != null) {
                SettingsBackupDialogs.importSettingsFromUri(getParentActivity(), uri);
            }
        }
        super.onActivityResultFragment(requestCode, resultCode, data);
    }

    /**
     * Native {@link SettingsSearchCell} binder rendering ChiyoGram-scoped search entries inside
     * {@link UniversalRecyclerView} without coupling to Telegram FAQ or global recent adapters.
     */
    public static final class SearchResultCellFactory extends UItem.UItemFactory<SettingsSearchCell> {
        static {
            setup(new SearchResultCellFactory());
        }

        @Override
        public SettingsSearchCell createView(
                Context context,
                RecyclerListView listView,
                int currentAccount,
                int classGuid,
                Theme.ResourcesProvider resourcesProvider
        ) {
            return new SettingsSearchCell(context);
        }

        @Override
        public void bindView(
                View view,
                UItem item,
                boolean divider,
                UniversalAdapter adapter,
                UniversalRecyclerView listView
        ) {
            if (item.object instanceof SettingsSearchResult r) {
                String[] path = r.path2 != null ? new String[]{r.path1, r.path2} : new String[]{r.path1};
                ((SettingsSearchCell) view).setTextAndValueAndIcon(item.text, path, r.iconResId, divider);
            }
        }

        public static UItem of(
                @NonNull SettingsSearchResult result,
                @NonNull CharSequence highlightedTitle,
                @NonNull String normalizedQuery
        ) {
            UItem item = UItem.ofFactory(SearchResultCellFactory.class);
            item.id = result.guid;
            item.text = highlightedTitle;
            item.subtext = normalizedQuery;
            item.object = result;
            return item;
        }
    }
}
