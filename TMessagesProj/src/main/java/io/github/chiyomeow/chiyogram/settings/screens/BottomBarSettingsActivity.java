package io.github.chiyomeow.chiyogram.settings.screens;

import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.view.View;

import androidx.annotation.Nullable;

import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;

import io.github.chiyomeow.chiyogram.features.appearance.navigation.MainTabsHelper;
import io.github.chiyomeow.chiyogram.features.appearance.navigation.NavigationConfig;
import io.github.chiyomeow.chiyogram.settings.base.BaseChiyoSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.components.SettingsDialogs;
import io.github.chiyomeow.chiyogram.settings.components.SettingsItems;
import io.github.chiyomeow.chiyogram.settings.components.preview.BottomBarPreviewCell;
import io.github.chiyomeow.chiyogram.settings.search.SettingsSearchIndex;

/**
 * Modern {@code UniversalFragment}-based bottom navigation bar customization screen.
 */
public class BottomBarSettingsActivity extends BaseChiyoSettingsActivity {

    public static final String SCREEN_KEY = "bottombar";
    public static final int BASE_GUID = 19000;

    private static final int ID_PREVIEW = 1;
    private static final int ID_SHOW_TAB_LABELS = 2;
    private static final int ID_DISPLAY_MODE = 3;
    private static final int ID_DISABLE_NEWS_FEED = 4;

    public static final SettingsSearchIndex.ScreenDescriptor SEARCH_DESCRIPTOR =
            new SettingsSearchIndex.ScreenDescriptor(
                    SCREEN_KEY,
                    Collections.emptyList(),
                    BASE_GUID,
                    R.drawable.ic_bottom_bar_customize,
                    R.string.CustomizeBottomBar,
                    Arrays.asList(
                            new SettingsSearchIndex.RowDescriptor("CustomizeBottomBar", R.string.CustomizeBottomBar, 1),
                            new SettingsSearchIndex.RowDescriptor("ShowTabLabels", R.string.ShowTabLabels, 4),
                            new SettingsSearchIndex.RowDescriptor("BottomBarDisplayMode", R.string.BottomBarDisplayMode, 5),
                            new SettingsSearchIndex.RowDescriptor(NavigationConfig.KEY_DISABLE_NEWS_FEED, R.string.DisableNewsFeed, 7)
                    ),
                    BottomBarSettingsActivity::new
            );

    private BottomBarPreviewCell previewCell;

    @Override
    protected String getSettingsPrefix() {
        return SCREEN_KEY;
    }

    @Nullable
    public static String mapLegacyRowIndex(int legacyIndex) {
        return switch (legacyIndex) {
            case 1 -> "CustomizeBottomBar";
            case 4 -> "ShowTabLabels";
            case 5 -> "BottomBarDisplayMode";
            case 7 -> NavigationConfig.KEY_DISABLE_NEWS_FEED;
            default -> null;
        };
    }

    @Nullable
    @Override
    protected String resolveLegacyRowIndex(int legacyIndex) {
        return mapLegacyRowIndex(legacyIndex);
    }

    @Override
    protected CharSequence getTitle() {
        return getString(R.string.CustomizeBottomBar);
    }

    @Override
    protected void onPrepareViews(Context context) {
        previewCell = new BottomBarPreviewCell(context, getResourceProvider(), new BottomBarPreviewCell.Callback() {
            @Override
            public void onTabsChanged() {
                rebuildMainTabs();
            }

            @Override
            public void onChatsTabProtected() {
                BulletinFactory.of(BottomBarSettingsActivity.this)
                        .createErrorBulletin(getString(R.string.BottomBarChatsCannotHide))
                        .show();
            }

            @Override
            public void onSettingsTabPinned() {
                BulletinFactory.of(BottomBarSettingsActivity.this)
                        .createSimpleBulletin(R.raw.info, getString(R.string.BottomBarSettingsPinnedPosition))
                        .show();
            }
        });
    }

    @Override
    protected void buildItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        items.add(SettingsItems.header(getString(R.string.CustomizeBottomBar)));
        if (previewCell != null) {
            previewCell.updatePreview();
            addRow(items, SettingsItems.custom(ID_PREVIEW, previewCell), "CustomizeBottomBar", null);
        }
        items.add(SettingsItems.shadow(getString(R.string.CustomizeBottomBarHint)));

        items.add(SettingsItems.header(getString(R.string.BottomBarOtherSettings)));
        addRow(items,
                SettingsItems.toggle(ID_SHOW_TAB_LABELS, getString(R.string.ShowTabLabels),
                        !NavigationConfig.MAIN_TABS_HIDE_TITLES.get()),
                "ShowTabLabels",
                NavigationConfig.MAIN_TABS_HIDE_TITLES);
        addRow(items,
                SettingsItems.select(ID_DISPLAY_MODE, getString(R.string.BottomBarDisplayMode),
                        getDisplayModeLabel()),
                "BottomBarDisplayMode",
                NavigationConfig.MAIN_TABS_DISPLAY_MODE,
                MainTabsHelper::getDisplayMode);
        items.add(SettingsItems.shadow(null));

        addRow(items,
                SettingsItems.toggle(ID_DISABLE_NEWS_FEED, getString(R.string.DisableNewsFeed),
                        NavigationConfig.DISABLE_NEWS_FEED.get()),
                NavigationConfig.KEY_DISABLE_NEWS_FEED,
                NavigationConfig.DISABLE_NEWS_FEED);
        items.add(SettingsItems.shadow(getString(R.string.DisableNewsFeedNotice)));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item == null) {
            return;
        }
        switch (item.id) {
            case ID_SHOW_TAB_LABELS: {
                boolean hideTitlesNow = NavigationConfig.MAIN_TABS_HIDE_TITLES.get();
                NavigationConfig.MAIN_TABS_HIDE_TITLES.set(!hideTitlesNow);
                if (previewCell != null) {
                    previewCell.updatePreview();
                }
                updateItems(true);
                rebuildMainTabs();
                break;
            }
            case ID_DISPLAY_MODE: {
                CharSequence[] labels = new CharSequence[]{
                        getString(R.string.BottomBarDisplayShow),
                        getString(R.string.BottomBarDisplayHideOnScroll),
                        getString(R.string.BottomBarDisplayHide)
                };
                SettingsDialogs.showPopupSelector(view, labels, MainTabsHelper.getDisplayMode(), selected -> {
                    MainTabsHelper.setDisplayMode(selected);
                    updateItems(true);
                    rebuildMainTabs();
                });
                break;
            }
            case ID_DISABLE_NEWS_FEED: {
                NavigationConfig.DISABLE_NEWS_FEED.set(!NavigationConfig.DISABLE_NEWS_FEED.get());
                notifyNewsFeedChanged();
                updateItems(true);
                rebuildMainTabs();
                break;
            }
            default:
                break;
        }
    }

    @Override
    protected void onConfigImported(String rowKey, Object value) {
        if ("BottomBarDisplayMode".equals(rowKey) && value instanceof Integer mode) {
            MainTabsHelper.setDisplayMode(mode);
            rebuildMainTabs();
        } else if (NavigationConfig.KEY_DISABLE_NEWS_FEED.equals(rowKey)) {
            notifyNewsFeedChanged();
            rebuildMainTabs();
        } else if ("ShowTabLabels".equals(rowKey)) {
            if (previewCell != null) {
                previewCell.updatePreview();
            }
            rebuildMainTabs();
        }
    }

    private String getDisplayModeLabel() {
        return switch (MainTabsHelper.getDisplayMode()) {
            case MainTabsHelper.DISPLAY_MODE_HIDE_ON_SCROLL -> getString(R.string.BottomBarDisplayHideOnScroll);
            case MainTabsHelper.DISPLAY_MODE_HIDE -> getString(R.string.BottomBarDisplayHide);
            default -> getString(R.string.BottomBarDisplayShow);
        };
    }

    private void notifyNewsFeedChanged() {
        if (previewCell != null) {
            previewCell.updatePreview();
        }
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (UserConfig.getInstance(a).isClientActivated()) {
                NotificationCenter.getInstance(a).postNotificationName(NotificationCenter.appConfigUpdated);
            }
        }
    }

    private void rebuildMainTabs() {
        if (parentLayout != null) {
            parentLayout.rebuildFragments(0);
        }
    }
}
