package io.github.chiyomeow.chiyogram.settings.screens;

import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.view.View;

import androidx.annotation.Nullable;

import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.INavigationLayout;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import io.github.chiyomeow.chiyogram.features.appearance.avatars.AvatarConfig;
import io.github.chiyomeow.chiyogram.features.appearance.dialogs.DialogAppearanceConfig;
import io.github.chiyomeow.chiyogram.features.appearance.fonts.FontConfig;
import io.github.chiyomeow.chiyogram.features.appearance.icons.IconConfig;
import io.github.chiyomeow.chiyogram.features.appearance.navigation.NavigationConfig;
import io.github.chiyomeow.chiyogram.features.appearance.theme.ThemeConfig;
import io.github.chiyomeow.chiyogram.settings.base.BaseChiyoSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.components.SettingsDialogs;
import io.github.chiyomeow.chiyogram.settings.components.SettingsItems;
import io.github.chiyomeow.chiyogram.settings.components.preview.AvatarRadiusPreviewCell;
import io.github.chiyomeow.chiyogram.settings.components.preview.DialogsHeaderPreviewCell;
import io.github.chiyomeow.chiyogram.settings.components.preview.FabStylePreviewCell;
import io.github.chiyomeow.chiyogram.settings.components.preview.FolderTabsPreviewCell;
import io.github.chiyomeow.chiyogram.settings.search.SettingsSearchIndex;

/**
 * Modern {@code UniversalFragment}-based appearance settings screen with live interactive
 * previews, zero legacy configuration imports, and zero constructor-time config mutations.
 */
public class AppearanceSettingsActivity extends BaseChiyoSettingsActivity {

    public static final String SCREEN_KEY = "appearance";
    public static final int BASE_GUID = 16000;

    public static final String ROW_DIALOGS_HEADER_PREVIEW = "DialogsHeaderPreview";
    public static final String ROW_FOLDER_TABS_PREVIEW = "FolderTabsPreview";
    public static final String ROW_CUSTOMIZE_BOTTOM_BAR = "CustomizeBottomBar";

    private static final int ID_AVATAR_RADIUS_PREVIEW = 1;
    private static final int ID_UNIFIED_AVATAR_RADIUS = 2;

    private static final int ID_DIALOGS_PREVIEW = 3;
    private static final int ID_ACTION_BAR_DECORATION = 4;
    private static final int ID_CUSTOM_TITLE = 5;
    private static final int ID_CUSTOM_TITLE_USER_NAME = 6;
    private static final int ID_FOLDER_NAME_AS_TITLE = 7;
    private static final int ID_CENTER_ACTION_BAR_TITLE = 8;
    private static final int ID_ADAPTIVE_TITLE_GLASS_WIDTH = 9;
    private static final int ID_SORT_BY_UNREAD = 10;
    private static final int ID_HIDE_DIALOGS_SEARCH_FIELD = 11;
    private static final int ID_MEDIA_PREVIEW = 12;
    private static final int ID_SHOW_AVATAR_IN_MESSAGE_PREVIEW = 13;
    private static final int ID_DISABLE_BOT_OPEN_BUTTON = 14;

    private static final int ID_FAB_STYLE_PREVIEW = 15;
    private static final int ID_DISABLE_DIALOGS_FLOATING_BUTTON = 16;
    private static final int ID_ICON_REPLACEMENTS = 17;
    private static final int ID_SWITCH_STYLE = 18;
    private static final int ID_SLIDER_STYLE = 19;
    private static final int ID_NOTIFICATION_ICON = 20;
    private static final int ID_CHAT_DECORATION = 21;
    private static final int ID_TYPEFACE = 22;
    private static final int ID_HIDE_DIVIDERS = 23;
    private static final int ID_ALWAYS_SHOW_DOWNLOAD_ICON = 24;
    private static final int ID_TABLET_MODE = 25;

    private static final int ID_FOLDER_PREVIEW = 26;
    private static final int ID_TAB_TITLE_TYPE = 27;
    private static final int ID_FOLDER_TAB_INDICATOR_STROKE = 28;
    private static final int ID_IGNORE_UNREAD_COUNT = 29;
    private static final int ID_HIDE_ALL_TAB = 30;
    private static final int ID_FOLDER_TABS_AT_BOTTOM = 31;
    private static final int ID_DO_NOT_UNARCHIVE_BY_SWIPE = 32;
    private static final int ID_OPEN_ARCHIVE_ON_PULL = 33;
    private static final int ID_HIDE_ARCHIVE = 34;

    private static final int ID_CUSTOMIZE_BOTTOM_BAR = 35;
    private static final int ID_SHOW_STICKERS_TOPLEVEL = 36;
    private static final int ID_HIDE_PREMIUM_SECTION = 37;
    private static final int ID_HIDE_HELP_SECTION = 38;

    private static final int ID_STROKE_ON_VIEWS = 39;
    private static final int ID_DISABLE_AVATAR_BLUR = 40;

    public static final SettingsSearchIndex.ScreenDescriptor SEARCH_DESCRIPTOR =
            new SettingsSearchIndex.ScreenDescriptor(
                    SCREEN_KEY,
                    SettingsSearchIndex.aliases("a"),
                    BASE_GUID,
                    R.drawable.msg_theme,
                    R.string.Appearance,
                    Arrays.asList(
                            new SettingsSearchIndex.RowDescriptor(AvatarConfig.KEY_AVATAR_RADIUS, R.string.AvatarRadius, ID_AVATAR_RADIUS_PREVIEW),
                            new SettingsSearchIndex.RowDescriptor(AvatarConfig.KEY_UNIFIED_AVATAR_RADIUS, R.string.UnifiedAvatarRadius, ID_UNIFIED_AVATAR_RADIUS),

                            new SettingsSearchIndex.RowDescriptor(ROW_DIALOGS_HEADER_PREVIEW, 0, ID_DIALOGS_PREVIEW),
                            new SettingsSearchIndex.RowDescriptor(DialogAppearanceConfig.KEY_ACTION_BAR_DECORATION, R.string.ActionBarDecoration, ID_ACTION_BAR_DECORATION),
                            new SettingsSearchIndex.RowDescriptor(DialogAppearanceConfig.KEY_CUSTOM_TITLE, R.string.CustomTitle, ID_CUSTOM_TITLE),
                            new SettingsSearchIndex.RowDescriptor(DialogAppearanceConfig.KEY_CUSTOM_TITLE_USER_NAME, R.string.CustomTitleUserName, ID_CUSTOM_TITLE_USER_NAME),
                            new SettingsSearchIndex.RowDescriptor(DialogAppearanceConfig.KEY_FOLDER_NAME_AS_TITLE, R.string.FolderNameAsTitle, ID_FOLDER_NAME_AS_TITLE),
                            new SettingsSearchIndex.RowDescriptor(DialogAppearanceConfig.KEY_CENTER_ACTION_BAR_TITLE_TYPE, R.string.CenterActionBarTitleType, ID_CENTER_ACTION_BAR_TITLE),
                            new SettingsSearchIndex.RowDescriptor(DialogAppearanceConfig.KEY_ADAPTIVE_TITLE_GLASS_WIDTH, R.string.AdaptiveTitleGlassWidth, ID_ADAPTIVE_TITLE_GLASS_WIDTH),
                            new SettingsSearchIndex.RowDescriptor(DialogAppearanceConfig.KEY_SORT_BY_UNREAD, R.string.SortByUnread, ID_SORT_BY_UNREAD),
                            new SettingsSearchIndex.RowDescriptor(DialogAppearanceConfig.KEY_HIDE_DIALOGS_SEARCH_FIELD, R.string.HideDialogsSearchField, ID_HIDE_DIALOGS_SEARCH_FIELD),
                            new SettingsSearchIndex.RowDescriptor(DialogAppearanceConfig.KEY_MEDIA_PREVIEW, R.string.MediaPreview, ID_MEDIA_PREVIEW),
                            new SettingsSearchIndex.RowDescriptor(DialogAppearanceConfig.KEY_SHOW_AVATAR_IN_MESSAGE_PREVIEW, R.string.ShowAvatarInMessagePreview, ID_SHOW_AVATAR_IN_MESSAGE_PREVIEW),
                            new SettingsSearchIndex.RowDescriptor(DialogAppearanceConfig.KEY_DISABLE_BOT_OPEN_BUTTON, R.string.DisableBotOpenButton, ID_DISABLE_BOT_OPEN_BUTTON),

                            new SettingsSearchIndex.RowDescriptor(DialogAppearanceConfig.KEY_FAB_STYLE_SQUARE, 0, ID_FAB_STYLE_PREVIEW),
                            new SettingsSearchIndex.RowDescriptor(DialogAppearanceConfig.KEY_DISABLE_DIALOGS_FLOATING_BUTTON, R.string.DisableDialogsFloatingButton, ID_DISABLE_DIALOGS_FLOATING_BUTTON),
                            new SettingsSearchIndex.RowDescriptor(IconConfig.KEY_ICON_REPLACEMENTS, R.string.IconReplacements, ID_ICON_REPLACEMENTS),
                            new SettingsSearchIndex.RowDescriptor(ThemeConfig.KEY_SWITCH_STYLE, R.string.SwitchStyle, ID_SWITCH_STYLE),
                            new SettingsSearchIndex.RowDescriptor(ThemeConfig.KEY_SLIDER_STYLE, R.string.SliderStyle, ID_SLIDER_STYLE),
                            new SettingsSearchIndex.RowDescriptor(IconConfig.KEY_NOTIFICATION_ICON, R.string.NotificationIcon, ID_NOTIFICATION_ICON),
                            new SettingsSearchIndex.RowDescriptor(ThemeConfig.KEY_CHAT_DECORATION, R.string.ChatDecoration, ID_CHAT_DECORATION),
                            new SettingsSearchIndex.RowDescriptor(FontConfig.KEY_TYPEFACE_USE_DEFAULT, R.string.TypefaceUseDefault, ID_TYPEFACE),
                            new SettingsSearchIndex.RowDescriptor(ThemeConfig.KEY_HIDE_DIVIDERS, R.string.HideDividers, ID_HIDE_DIVIDERS),
                            new SettingsSearchIndex.RowDescriptor(ThemeConfig.KEY_ALWAYS_SHOW_DOWNLOAD_ICON, R.string.AlwaysShowDownloadIcon, ID_ALWAYS_SHOW_DOWNLOAD_ICON),
                            new SettingsSearchIndex.RowDescriptor(ThemeConfig.KEY_TABLET_MODE, R.string.TabletMode, ID_TABLET_MODE),

                            new SettingsSearchIndex.RowDescriptor(ROW_FOLDER_TABS_PREVIEW, 0, ID_FOLDER_PREVIEW),
                            new SettingsSearchIndex.RowDescriptor(DialogAppearanceConfig.KEY_TAB_TITLE_TYPE, R.string.TabTitleType, ID_TAB_TITLE_TYPE),
                            new SettingsSearchIndex.RowDescriptor(DialogAppearanceConfig.KEY_FOLDER_TAB_INDICATOR_STROKE, R.string.FolderTabIndicatorStroke, ID_FOLDER_TAB_INDICATOR_STROKE),
                            new SettingsSearchIndex.RowDescriptor(DialogAppearanceConfig.KEY_IGNORE_UNREAD_COUNT, R.string.IgnoreUnreadCount, ID_IGNORE_UNREAD_COUNT),
                            new SettingsSearchIndex.RowDescriptor(DialogAppearanceConfig.KEY_HIDE_ALL_TAB, R.string.HideAllTab, ID_HIDE_ALL_TAB),
                            new SettingsSearchIndex.RowDescriptor(DialogAppearanceConfig.KEY_FOLDER_TABS_AT_BOTTOM, R.string.FolderTabsAtBottom, ID_FOLDER_TABS_AT_BOTTOM),
                            new SettingsSearchIndex.RowDescriptor(DialogAppearanceConfig.KEY_DO_NOT_UNARCHIVE_BY_SWIPE, R.string.DoNotUnarchiveBySwipe, ID_DO_NOT_UNARCHIVE_BY_SWIPE),
                            new SettingsSearchIndex.RowDescriptor(DialogAppearanceConfig.KEY_OPEN_ARCHIVE_ON_PULL, R.string.OpenArchiveOnPull, ID_OPEN_ARCHIVE_ON_PULL),
                            new SettingsSearchIndex.RowDescriptor(DialogAppearanceConfig.KEY_HIDE_ARCHIVE, R.string.HideArchive, ID_HIDE_ARCHIVE),

                            new SettingsSearchIndex.RowDescriptor(ROW_CUSTOMIZE_BOTTOM_BAR, R.string.CustomizeBottomBar, ID_CUSTOMIZE_BOTTOM_BAR),
                            new SettingsSearchIndex.RowDescriptor(NavigationConfig.KEY_SHOW_STICKERS_ROW_TOPLEVEL, R.string.ShowStickersRowToplevel, ID_SHOW_STICKERS_TOPLEVEL),
                            new SettingsSearchIndex.RowDescriptor(NavigationConfig.KEY_HIDE_PREMIUM_SECTION, R.string.HidePremiumSection, ID_HIDE_PREMIUM_SECTION),
                            new SettingsSearchIndex.RowDescriptor(NavigationConfig.KEY_HIDE_HELP_SECTION, R.string.HideHelpSection, ID_HIDE_HELP_SECTION),

                            new SettingsSearchIndex.RowDescriptor(ThemeConfig.KEY_STROKE_ON_VIEWS, R.string.StrokeOnViews, ID_STROKE_ON_VIEWS),
                            new SettingsSearchIndex.RowDescriptor(AvatarConfig.KEY_DISABLE_AVATAR_BLUR, R.string.DisableAvatarBlur, ID_DISABLE_AVATAR_BLUR)
                    ),
                    AppearanceSettingsActivity::new
            );

    private static final Map<Integer, String> LEGACY_ROW_INDEX_TO_KEY = buildLegacyRowIndexMap();

    private static Map<Integer, String> buildLegacyRowIndexMap() {
        Map<Integer, String> map = new LinkedHashMap<>();
        map.put(0, AvatarConfig.KEY_AVATAR_RADIUS);
        map.put(1, AvatarConfig.KEY_UNIFIED_AVATAR_RADIUS);
        map.put(4, ROW_DIALOGS_HEADER_PREVIEW);
        map.put(5, DialogAppearanceConfig.KEY_ACTION_BAR_DECORATION);
        map.put(6, DialogAppearanceConfig.KEY_CUSTOM_TITLE);
        map.put(7, DialogAppearanceConfig.KEY_CUSTOM_TITLE_USER_NAME);
        map.put(8, DialogAppearanceConfig.KEY_FOLDER_NAME_AS_TITLE);
        map.put(9, DialogAppearanceConfig.KEY_CENTER_ACTION_BAR_TITLE_TYPE);
        map.put(10, DialogAppearanceConfig.KEY_ADAPTIVE_TITLE_GLASS_WIDTH);
        map.put(11, DialogAppearanceConfig.KEY_SORT_BY_UNREAD);
        map.put(12, DialogAppearanceConfig.KEY_HIDE_DIALOGS_SEARCH_FIELD);
        map.put(13, DialogAppearanceConfig.KEY_MEDIA_PREVIEW);
        map.put(14, DialogAppearanceConfig.KEY_SHOW_AVATAR_IN_MESSAGE_PREVIEW);
        map.put(15, DialogAppearanceConfig.KEY_DISABLE_BOT_OPEN_BUTTON);
        map.put(18, DialogAppearanceConfig.KEY_FAB_STYLE_SQUARE);
        map.put(19, DialogAppearanceConfig.KEY_DISABLE_DIALOGS_FLOATING_BUTTON);
        map.put(20, IconConfig.KEY_ICON_REPLACEMENTS);
        map.put(21, ThemeConfig.KEY_SWITCH_STYLE);
        map.put(22, ThemeConfig.KEY_SLIDER_STYLE);
        map.put(23, IconConfig.KEY_NOTIFICATION_ICON);
        map.put(24, ThemeConfig.KEY_CHAT_DECORATION);
        map.put(25, FontConfig.KEY_TYPEFACE_USE_DEFAULT);
        map.put(26, ThemeConfig.KEY_HIDE_DIVIDERS);
        map.put(27, ThemeConfig.KEY_ALWAYS_SHOW_DOWNLOAD_ICON);
        map.put(28, ThemeConfig.KEY_TABLET_MODE);
        map.put(31, ROW_FOLDER_TABS_PREVIEW);
        map.put(32, DialogAppearanceConfig.KEY_TAB_TITLE_TYPE);
        map.put(33, DialogAppearanceConfig.KEY_FOLDER_TAB_INDICATOR_STROKE);
        map.put(34, DialogAppearanceConfig.KEY_IGNORE_UNREAD_COUNT);
        map.put(35, DialogAppearanceConfig.KEY_HIDE_ALL_TAB);
        map.put(36, DialogAppearanceConfig.KEY_FOLDER_TABS_AT_BOTTOM);
        map.put(37, DialogAppearanceConfig.KEY_DO_NOT_UNARCHIVE_BY_SWIPE);
        map.put(38, DialogAppearanceConfig.KEY_OPEN_ARCHIVE_ON_PULL);
        map.put(39, DialogAppearanceConfig.KEY_HIDE_ARCHIVE);
        map.put(42, ROW_CUSTOMIZE_BOTTOM_BAR);
        map.put(43, NavigationConfig.KEY_SHOW_STICKERS_ROW_TOPLEVEL);
        map.put(44, NavigationConfig.KEY_HIDE_PREMIUM_SECTION);
        map.put(45, NavigationConfig.KEY_HIDE_HELP_SECTION);
        map.put(48, ThemeConfig.KEY_STROKE_ON_VIEWS);
        map.put(49, AvatarConfig.KEY_DISABLE_AVATAR_BLUR);
        return Collections.unmodifiableMap(map);
    }

    @Nullable
    public static String mapLegacyRowIndex(int legacyIndex) {
        return LEGACY_ROW_INDEX_TO_KEY.get(legacyIndex);
    }

    private AvatarRadiusPreviewCell avatarRadiusPreviewCell;
    private DialogsHeaderPreviewCell dialogsHeaderPreviewCell;
    private FabStylePreviewCell fabStylePreviewCell;
    private FolderTabsPreviewCell folderTabsPreviewCell;

    @Override
    protected String getSettingsPrefix() {
        return SCREEN_KEY;
    }

    @Nullable
    @Override
    protected String resolveLegacyRowIndex(int legacyIndex) {
        return mapLegacyRowIndex(legacyIndex);
    }

    @Override
    protected CharSequence getTitle() {
        return getString(R.string.Appearance);
    }

    @Override
    protected void onPrepareViews(Context context) {
        avatarRadiusPreviewCell = new AvatarRadiusPreviewCell(context, () -> {
            if (fabStylePreviewCell != null) {
                fabStylePreviewCell.updateSelection();
            }
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
            getNotificationCenter().postNotificationName(NotificationCenter.dialogsNeedReload, true);
        });
        dialogsHeaderPreviewCell = new DialogsHeaderPreviewCell(context, getResourceProvider(), () -> {
            if (!DialogAppearanceConfig.CUSTOM_TITLE_USER_NAME.get()) {
                showCustomTitleDialog();
            }
        });
        fabStylePreviewCell = new FabStylePreviewCell(context, () -> {
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
            rebuildParentFragments(0);
        });
        folderTabsPreviewCell = new FolderTabsPreviewCell(context, getResourceProvider());
    }

    @Override
    protected void buildItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        // 1. Avatar Radius Card
        if (avatarRadiusPreviewCell != null) {
            avatarRadiusPreviewCell.updateVisualState();
            avatarRadiusPreviewCell.setNeedDivider(true);
            addRow(items, SettingsItems.custom(ID_AVATAR_RADIUS_PREVIEW, avatarRadiusPreviewCell),
                    AvatarConfig.KEY_AVATAR_RADIUS, AvatarConfig.AVATAR_RADIUS, AvatarConfig::getAvatarRadiusDp);
        }
        addRow(items, SettingsItems.toggle(ID_UNIFIED_AVATAR_RADIUS, getString(R.string.UnifiedAvatarRadius),
                AvatarConfig.UNIFIED_AVATAR_RADIUS.get()),
                AvatarConfig.KEY_UNIFIED_AVATAR_RADIUS, AvatarConfig.UNIFIED_AVATAR_RADIUS);
        items.add(SettingsItems.shadow(getString(R.string.UnifiedAvatarRadiusInfo)));

        // 2. Dialogs & ActionBar
        items.add(SettingsItems.header(getString(R.string.DialogsSettings)));
        if (dialogsHeaderPreviewCell != null) {
            dialogsHeaderPreviewCell.updatePreview();
            dialogsHeaderPreviewCell.setNeedDivider(true);
            addRow(items, SettingsItems.custom(ID_DIALOGS_PREVIEW, dialogsHeaderPreviewCell),
                    ROW_DIALOGS_HEADER_PREVIEW, null);
        }
        addRow(items, SettingsItems.select(ID_ACTION_BAR_DECORATION, getString(R.string.ActionBarDecoration),
                labelAt(getDecorationOptions(), DialogAppearanceConfig.ACTION_BAR_DECORATION.get())),
                DialogAppearanceConfig.KEY_ACTION_BAR_DECORATION, DialogAppearanceConfig.ACTION_BAR_DECORATION);
        if (!DialogAppearanceConfig.CUSTOM_TITLE_USER_NAME.get()) {
            addRow(items, SettingsItems.textValue(ID_CUSTOM_TITLE, getString(R.string.CustomTitle),
                    DialogAppearanceConfig.getEffectiveCustomTitle()),
                    DialogAppearanceConfig.KEY_CUSTOM_TITLE, DialogAppearanceConfig.CUSTOM_TITLE,
                    DialogAppearanceConfig::getEffectiveCustomTitle);
        }
        addRow(items, SettingsItems.toggle(ID_CUSTOM_TITLE_USER_NAME, getString(R.string.CustomTitleUserName),
                DialogAppearanceConfig.CUSTOM_TITLE_USER_NAME.get()),
                DialogAppearanceConfig.KEY_CUSTOM_TITLE_USER_NAME, DialogAppearanceConfig.CUSTOM_TITLE_USER_NAME);
        addRow(items, SettingsItems.toggle(ID_FOLDER_NAME_AS_TITLE, getString(R.string.FolderNameAsTitle),
                DialogAppearanceConfig.FOLDER_NAME_AS_TITLE.get()),
                DialogAppearanceConfig.KEY_FOLDER_NAME_AS_TITLE, DialogAppearanceConfig.FOLDER_NAME_AS_TITLE);
        addRow(items, SettingsItems.select(ID_CENTER_ACTION_BAR_TITLE, getString(R.string.CenterActionBarTitleType),
                labelAt(getCenterTitleOptions(), DialogAppearanceConfig.getEffectiveCenterActionBarTitleType())),
                DialogAppearanceConfig.KEY_CENTER_ACTION_BAR_TITLE_TYPE, DialogAppearanceConfig.CENTER_ACTION_BAR_TITLE_TYPE,
                DialogAppearanceConfig::getEffectiveCenterActionBarTitleType);
        addRow(items, SettingsItems.toggleWithSubtitle(ID_ADAPTIVE_TITLE_GLASS_WIDTH,
                getString(R.string.AdaptiveTitleGlassWidth), getString(R.string.AdaptiveTitleGlassWidthAbout),
                DialogAppearanceConfig.ADAPTIVE_TITLE_GLASS_WIDTH.get()),
                DialogAppearanceConfig.KEY_ADAPTIVE_TITLE_GLASS_WIDTH, DialogAppearanceConfig.ADAPTIVE_TITLE_GLASS_WIDTH);
        addRow(items, SettingsItems.toggle(ID_SORT_BY_UNREAD, getString(R.string.SortByUnread),
                DialogAppearanceConfig.SORT_BY_UNREAD.get()),
                DialogAppearanceConfig.KEY_SORT_BY_UNREAD, DialogAppearanceConfig.SORT_BY_UNREAD);
        addRow(items, SettingsItems.toggle(ID_HIDE_DIALOGS_SEARCH_FIELD, getString(R.string.HideDialogsSearchField),
                DialogAppearanceConfig.HIDE_DIALOGS_SEARCH_FIELD.get()),
                DialogAppearanceConfig.KEY_HIDE_DIALOGS_SEARCH_FIELD, DialogAppearanceConfig.HIDE_DIALOGS_SEARCH_FIELD);
        addRow(items, SettingsItems.toggle(ID_MEDIA_PREVIEW, getString(R.string.MediaPreview),
                DialogAppearanceConfig.MEDIA_PREVIEW.get()),
                DialogAppearanceConfig.KEY_MEDIA_PREVIEW, DialogAppearanceConfig.MEDIA_PREVIEW);
        addRow(items, SettingsItems.toggle(ID_SHOW_AVATAR_IN_MESSAGE_PREVIEW, getString(R.string.ShowAvatarInMessagePreview),
                DialogAppearanceConfig.SHOW_AVATAR_IN_MESSAGE_PREVIEW.get()),
                DialogAppearanceConfig.KEY_SHOW_AVATAR_IN_MESSAGE_PREVIEW, DialogAppearanceConfig.SHOW_AVATAR_IN_MESSAGE_PREVIEW);
        addRow(items, SettingsItems.toggle(ID_DISABLE_BOT_OPEN_BUTTON, getString(R.string.DisableBotOpenButton),
                DialogAppearanceConfig.DISABLE_BOT_OPEN_BUTTON.get()),
                DialogAppearanceConfig.KEY_DISABLE_BOT_OPEN_BUTTON, DialogAppearanceConfig.DISABLE_BOT_OPEN_BUTTON);
        items.add(SettingsItems.shadow(null));

        // 3. Appearance & Controls
        items.add(SettingsItems.header(getString(R.string.Appearance)));
        if (fabStylePreviewCell != null) {
            fabStylePreviewCell.updateSelection();
            fabStylePreviewCell.setNeedDivider(true);
            addRow(items, SettingsItems.custom(ID_FAB_STYLE_PREVIEW, fabStylePreviewCell),
                    DialogAppearanceConfig.KEY_FAB_STYLE_SQUARE, DialogAppearanceConfig.FAB_STYLE_SQUARE);
        }
        addRow(items, SettingsItems.toggle(ID_DISABLE_DIALOGS_FLOATING_BUTTON, getString(R.string.DisableDialogsFloatingButton),
                DialogAppearanceConfig.DISABLE_DIALOGS_FLOATING_BUTTON.get()),
                DialogAppearanceConfig.KEY_DISABLE_DIALOGS_FLOATING_BUTTON, DialogAppearanceConfig.DISABLE_DIALOGS_FLOATING_BUTTON);
        addRow(items, SettingsItems.select(ID_ICON_REPLACEMENTS, getString(R.string.IconReplacements),
                labelAt(getIconPackOptions(), IconConfig.ICON_REPLACEMENTS.get())),
                IconConfig.KEY_ICON_REPLACEMENTS, IconConfig.ICON_REPLACEMENTS);
        addRow(items, SettingsItems.select(ID_SWITCH_STYLE, getString(R.string.SwitchStyle),
                labelAt(getControlStyleOptions(), ThemeConfig.SWITCH_STYLE.get())),
                ThemeConfig.KEY_SWITCH_STYLE, ThemeConfig.SWITCH_STYLE);
        addRow(items, SettingsItems.select(ID_SLIDER_STYLE, getString(R.string.SliderStyle),
                labelAt(getControlStyleOptions(), ThemeConfig.SLIDER_STYLE.get())),
                ThemeConfig.KEY_SLIDER_STYLE, ThemeConfig.SLIDER_STYLE);
        addRow(items, SettingsItems.select(ID_NOTIFICATION_ICON, getString(R.string.NotificationIcon),
                labelAt(getNotificationIconOptions(), IconConfig.NOTIFICATION_ICON.get())),
                IconConfig.KEY_NOTIFICATION_ICON, IconConfig.NOTIFICATION_ICON);
        addRow(items, SettingsItems.select(ID_CHAT_DECORATION, getString(R.string.ChatDecoration),
                labelAt(getDecorationOptions(), ThemeConfig.CHAT_DECORATION.get())),
                ThemeConfig.KEY_CHAT_DECORATION, ThemeConfig.CHAT_DECORATION);
        addRow(items, SettingsItems.toggle(ID_TYPEFACE, getString(R.string.TypefaceUseDefault),
                FontConfig.USE_SYSTEM_TYPEFACE.get()),
                FontConfig.KEY_TYPEFACE_USE_DEFAULT, FontConfig.USE_SYSTEM_TYPEFACE);
        addRow(items, SettingsItems.toggle(ID_HIDE_DIVIDERS, getString(R.string.HideDividers),
                ThemeConfig.HIDE_DIVIDERS.get()),
                ThemeConfig.KEY_HIDE_DIVIDERS, ThemeConfig.HIDE_DIVIDERS);
        addRow(items, SettingsItems.toggle(ID_ALWAYS_SHOW_DOWNLOAD_ICON, getString(R.string.AlwaysShowDownloadIcon),
                ThemeConfig.ALWAYS_SHOW_DOWNLOAD_ICON.get()),
                ThemeConfig.KEY_ALWAYS_SHOW_DOWNLOAD_ICON, ThemeConfig.ALWAYS_SHOW_DOWNLOAD_ICON);
        addRow(items, SettingsItems.select(ID_TABLET_MODE, getString(R.string.TabletMode),
                labelAt(getTabletModeOptions(), ThemeConfig.TABLET_MODE.get())),
                ThemeConfig.KEY_TABLET_MODE, ThemeConfig.TABLET_MODE);
        items.add(SettingsItems.shadow(null));

        // 4. Folder
        items.add(SettingsItems.header(getString(R.string.Folder)));
        if (folderTabsPreviewCell != null) {
            folderTabsPreviewCell.updatePreview();
            folderTabsPreviewCell.setNeedDivider(true);
            addRow(items, SettingsItems.custom(ID_FOLDER_PREVIEW, folderTabsPreviewCell),
                    ROW_FOLDER_TABS_PREVIEW, null);
        }
        addRow(items, SettingsItems.select(ID_TAB_TITLE_TYPE, getString(R.string.TabTitleType),
                labelAt(getTabTitleTypeOptions(), DialogAppearanceConfig.TAB_TITLE_TYPE.get())),
                DialogAppearanceConfig.KEY_TAB_TITLE_TYPE, DialogAppearanceConfig.TAB_TITLE_TYPE);
        addRow(items, SettingsItems.toggle(ID_FOLDER_TAB_INDICATOR_STROKE, getString(R.string.FolderTabIndicatorStroke),
                DialogAppearanceConfig.FOLDER_TAB_INDICATOR_STROKE.get()),
                DialogAppearanceConfig.KEY_FOLDER_TAB_INDICATOR_STROKE, DialogAppearanceConfig.FOLDER_TAB_INDICATOR_STROKE);
        addRow(items, SettingsItems.select(ID_IGNORE_UNREAD_COUNT, getString(R.string.IgnoreUnreadCount),
                labelAt(getIgnoreUnreadOptions(), DialogAppearanceConfig.getIgnoreUnreadCount())),
                DialogAppearanceConfig.KEY_IGNORE_UNREAD_COUNT, DialogAppearanceConfig.IGNORE_UNREAD_COUNT,
                DialogAppearanceConfig::getIgnoreUnreadCount);
        addRow(items, SettingsItems.toggleWithSubtitle(ID_HIDE_ALL_TAB,
                getString(R.string.HideAllTab), getString(R.string.HideAllTabAbout),
                DialogAppearanceConfig.HIDE_ALL_TAB.get()),
                DialogAppearanceConfig.KEY_HIDE_ALL_TAB, DialogAppearanceConfig.HIDE_ALL_TAB);
        addRow(items, SettingsItems.toggle(ID_FOLDER_TABS_AT_BOTTOM, getString(R.string.FolderTabsAtBottom),
                DialogAppearanceConfig.FOLDER_TABS_AT_BOTTOM.get()),
                DialogAppearanceConfig.KEY_FOLDER_TABS_AT_BOTTOM, DialogAppearanceConfig.FOLDER_TABS_AT_BOTTOM);
        addRow(items, SettingsItems.toggle(ID_DO_NOT_UNARCHIVE_BY_SWIPE, getString(R.string.DoNotUnarchiveBySwipe),
                DialogAppearanceConfig.DO_NOT_UNARCHIVE_BY_SWIPE.get()),
                DialogAppearanceConfig.KEY_DO_NOT_UNARCHIVE_BY_SWIPE, DialogAppearanceConfig.DO_NOT_UNARCHIVE_BY_SWIPE);
        if (!DialogAppearanceConfig.HIDE_ARCHIVE.get()) {
            addRow(items, SettingsItems.toggle(ID_OPEN_ARCHIVE_ON_PULL, getString(R.string.OpenArchiveOnPull),
                    DialogAppearanceConfig.OPEN_ARCHIVE_ON_PULL.get()),
                    DialogAppearanceConfig.KEY_OPEN_ARCHIVE_ON_PULL, DialogAppearanceConfig.OPEN_ARCHIVE_ON_PULL);
        }
        addRow(items, SettingsItems.toggle(ID_HIDE_ARCHIVE, getString(R.string.HideArchive),
                DialogAppearanceConfig.HIDE_ARCHIVE.get()),
                DialogAppearanceConfig.KEY_HIDE_ARCHIVE, DialogAppearanceConfig.HIDE_ARCHIVE);
        items.add(SettingsItems.shadow(null));

        // 5. App Navigation & Main Settings Menu
        items.add(SettingsItems.header(getString(R.string.AppNavigation)));
        addRow(items, SettingsItems.action(ID_CUSTOMIZE_BOTTOM_BAR, R.drawable.ic_bottom_bar_customize,
                getString(R.string.CustomizeBottomBar)),
                ROW_CUSTOMIZE_BOTTOM_BAR, null);
        addRow(items, SettingsItems.toggle(ID_SHOW_STICKERS_TOPLEVEL, getString(R.string.ShowStickersRowToplevel),
                NavigationConfig.SHOW_STICKERS_ROW_TOPLEVEL.get()),
                NavigationConfig.KEY_SHOW_STICKERS_ROW_TOPLEVEL, NavigationConfig.SHOW_STICKERS_ROW_TOPLEVEL);
        addRow(items, SettingsItems.toggle(ID_HIDE_PREMIUM_SECTION, getString(R.string.HidePremiumSection),
                NavigationConfig.HIDE_PREMIUM_SECTION.get()),
                NavigationConfig.KEY_HIDE_PREMIUM_SECTION, NavigationConfig.HIDE_PREMIUM_SECTION);
        addRow(items, SettingsItems.toggle(ID_HIDE_HELP_SECTION, getString(R.string.HideHelpSection),
                NavigationConfig.HIDE_HELP_SECTION.get()),
                NavigationConfig.KEY_HIDE_HELP_SECTION, NavigationConfig.HIDE_HELP_SECTION);
        items.add(SettingsItems.shadow(null));

        // 6. Blur
        items.add(SettingsItems.header(getString(R.string.LiteOptionsBlur2)));
        addRow(items, SettingsItems.toggle(ID_STROKE_ON_VIEWS, getString(R.string.StrokeOnViews),
                ThemeConfig.STROKE_ON_VIEWS.get()),
                ThemeConfig.KEY_STROKE_ON_VIEWS, ThemeConfig.STROKE_ON_VIEWS);
        addRow(items, SettingsItems.toggle(ID_DISABLE_AVATAR_BLUR, getString(R.string.DisableAvatarBlur),
                AvatarConfig.DISABLE_AVATAR_BLUR.get()),
                AvatarConfig.KEY_DISABLE_AVATAR_BLUR, AvatarConfig.DISABLE_AVATAR_BLUR);
        items.add(SettingsItems.shadow(null));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item == null) {
            return;
        }
        switch (item.id) {
            case ID_UNIFIED_AVATAR_RADIUS:
                AvatarConfig.UNIFIED_AVATAR_RADIUS.set(!AvatarConfig.UNIFIED_AVATAR_RADIUS.get());
                updateItems(true);
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                getNotificationCenter().postNotificationName(NotificationCenter.dialogsNeedReload, true);
                break;

            case ID_ACTION_BAR_DECORATION:
                SettingsDialogs.showPopupSelector(view, getDecorationOptions(),
                        DialogAppearanceConfig.ACTION_BAR_DECORATION.get(), selected -> {
                            DialogAppearanceConfig.ACTION_BAR_DECORATION.set(selected);
                            refreshDialogsPreview();
                            updateItems(true);
                            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                        });
                break;

            case ID_CUSTOM_TITLE:
                showCustomTitleDialog();
                break;

            case ID_CUSTOM_TITLE_USER_NAME:
                DialogAppearanceConfig.CUSTOM_TITLE_USER_NAME.set(!DialogAppearanceConfig.CUSTOM_TITLE_USER_NAME.get());
                refreshDialogsPreview();
                updateItems(true);
                showRestartBulletin();
                break;

            case ID_FOLDER_NAME_AS_TITLE:
                DialogAppearanceConfig.FOLDER_NAME_AS_TITLE.set(!DialogAppearanceConfig.FOLDER_NAME_AS_TITLE.get());
                updateItems(true);
                break;

            case ID_CENTER_ACTION_BAR_TITLE:
                SettingsDialogs.showPopupSelector(view, getCenterTitleOptions(),
                        DialogAppearanceConfig.getEffectiveCenterActionBarTitleType(), selected -> {
                            boolean wasSettingsCentered = DialogAppearanceConfig.isSettingsTitleCentered();
                            DialogAppearanceConfig.setCenterActionBarTitleType(selected);
                            refreshDialogsPreview();
                            updateItems(true);
                            if (wasSettingsCentered != DialogAppearanceConfig.isSettingsTitleCentered()) {
                                rebuildParentFragments(INavigationLayout.REBUILD_FLAG_REBUILD_LAST);
                            } else {
                                rebuildParentFragments(0);
                            }
                        });
                break;

            case ID_ADAPTIVE_TITLE_GLASS_WIDTH:
                DialogAppearanceConfig.ADAPTIVE_TITLE_GLASS_WIDTH.set(!DialogAppearanceConfig.ADAPTIVE_TITLE_GLASS_WIDTH.get());
                updateItems(true);
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                break;

            case ID_SORT_BY_UNREAD:
                DialogAppearanceConfig.SORT_BY_UNREAD.set(!DialogAppearanceConfig.SORT_BY_UNREAD.get());
                updateItems(true);
                getMessagesController().sortDialogs(null);
                getNotificationCenter().postNotificationName(NotificationCenter.dialogsNeedReload, true);
                break;

            case ID_HIDE_DIALOGS_SEARCH_FIELD:
                DialogAppearanceConfig.HIDE_DIALOGS_SEARCH_FIELD.set(!DialogAppearanceConfig.HIDE_DIALOGS_SEARCH_FIELD.get());
                updateItems(true);
                rebuildParentFragments(0);
                break;

            case ID_MEDIA_PREVIEW:
                DialogAppearanceConfig.MEDIA_PREVIEW.set(!DialogAppearanceConfig.MEDIA_PREVIEW.get());
                updateItems(true);
                break;

            case ID_SHOW_AVATAR_IN_MESSAGE_PREVIEW:
                DialogAppearanceConfig.SHOW_AVATAR_IN_MESSAGE_PREVIEW.set(!DialogAppearanceConfig.SHOW_AVATAR_IN_MESSAGE_PREVIEW.get());
                updateItems(true);
                getNotificationCenter().postNotificationName(NotificationCenter.dialogsNeedReload, true);
                break;

            case ID_DISABLE_BOT_OPEN_BUTTON:
                DialogAppearanceConfig.DISABLE_BOT_OPEN_BUTTON.set(!DialogAppearanceConfig.DISABLE_BOT_OPEN_BUTTON.get());
                updateItems(true);
                showRestartBulletin();
                break;

            case ID_DISABLE_DIALOGS_FLOATING_BUTTON:
                DialogAppearanceConfig.DISABLE_DIALOGS_FLOATING_BUTTON.set(!DialogAppearanceConfig.DISABLE_DIALOGS_FLOATING_BUTTON.get());
                updateItems(true);
                showRestartBulletin();
                break;

            case ID_ICON_REPLACEMENTS:
                SettingsDialogs.showPopupSelector(view, getIconPackOptions(),
                        IconConfig.ICON_REPLACEMENTS.get(), selected -> {
                            IconConfig.ICON_REPLACEMENTS.set(selected);
                            updateItems(true);
                            showRestartBulletin();
                        });
                break;

            case ID_SWITCH_STYLE:
                SettingsDialogs.showPopupSelector(view, getControlStyleOptions(),
                        ThemeConfig.SWITCH_STYLE.get(), selected -> {
                            ThemeConfig.SWITCH_STYLE.set(selected);
                            updateItems(true);
                            rebuildParentFragments(INavigationLayout.REBUILD_FLAG_REBUILD_LAST);
                        });
                break;

            case ID_SLIDER_STYLE:
                SettingsDialogs.showPopupSelector(view, getControlStyleOptions(),
                        ThemeConfig.SLIDER_STYLE.get(), selected -> {
                            ThemeConfig.SLIDER_STYLE.set(selected);
                            updateItems(true);
                            rebuildParentFragments(INavigationLayout.REBUILD_FLAG_REBUILD_LAST);
                        });
                break;

            case ID_NOTIFICATION_ICON:
                SettingsDialogs.showPopupSelector(view, getNotificationIconOptions(),
                        IconConfig.NOTIFICATION_ICON.get(), selected -> {
                            IconConfig.NOTIFICATION_ICON.set(selected);
                            updateItems(true);
                            showRestartBulletin();
                        });
                break;

            case ID_CHAT_DECORATION:
                SettingsDialogs.showPopupSelector(view, getDecorationOptions(),
                        ThemeConfig.CHAT_DECORATION.get(), selected -> {
                            ThemeConfig.CHAT_DECORATION.set(selected);
                            updateItems(true);
                            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                        });
                break;

            case ID_TYPEFACE:
                FontConfig.USE_SYSTEM_TYPEFACE.set(!FontConfig.USE_SYSTEM_TYPEFACE.get());
                updateItems(true);
                showRestartBulletin();
                break;

            case ID_HIDE_DIVIDERS:
                ThemeConfig.HIDE_DIVIDERS.set(!ThemeConfig.HIDE_DIVIDERS.get());
                updateItems(true);
                showRestartBulletin();
                break;

            case ID_ALWAYS_SHOW_DOWNLOAD_ICON:
                ThemeConfig.ALWAYS_SHOW_DOWNLOAD_ICON.set(!ThemeConfig.ALWAYS_SHOW_DOWNLOAD_ICON.get());
                updateItems(true);
                showRestartBulletin();
                break;

            case ID_TABLET_MODE:
                SettingsDialogs.showPopupSelector(view, getTabletModeOptions(),
                        ThemeConfig.TABLET_MODE.get(), selected -> {
                            ThemeConfig.TABLET_MODE.set(selected);
                            updateItems(true);
                            showRestartBulletin();
                        });
                break;

            case ID_TAB_TITLE_TYPE:
                SettingsDialogs.showPopupSelector(view, getTabTitleTypeOptions(),
                        DialogAppearanceConfig.TAB_TITLE_TYPE.get(), selected -> {
                            DialogAppearanceConfig.TAB_TITLE_TYPE.set(selected);
                            refreshFolderPreview();
                            updateItems(true);
                            rebuildParentFragments(0);
                        });
                break;

            case ID_FOLDER_TAB_INDICATOR_STROKE:
                DialogAppearanceConfig.FOLDER_TAB_INDICATOR_STROKE.set(!DialogAppearanceConfig.FOLDER_TAB_INDICATOR_STROKE.get());
                refreshFolderPreview();
                updateItems(true);
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
                break;

            case ID_IGNORE_UNREAD_COUNT:
                SettingsDialogs.showPopupSelector(view, getIgnoreUnreadOptions(),
                        DialogAppearanceConfig.getIgnoreUnreadCount(), selected -> {
                            DialogAppearanceConfig.IGNORE_UNREAD_COUNT.set(selected);
                            refreshFolderPreview();
                            updateItems(true);
                            showRestartBulletin();
                        });
                break;

            case ID_HIDE_ALL_TAB:
                DialogAppearanceConfig.HIDE_ALL_TAB.set(!DialogAppearanceConfig.HIDE_ALL_TAB.get());
                refreshFolderPreview();
                updateItems(true);
                showRestartBulletin();
                break;

            case ID_FOLDER_TABS_AT_BOTTOM:
                DialogAppearanceConfig.FOLDER_TABS_AT_BOTTOM.set(!DialogAppearanceConfig.FOLDER_TABS_AT_BOTTOM.get());
                updateItems(true);
                rebuildParentFragments(0);
                break;

            case ID_DO_NOT_UNARCHIVE_BY_SWIPE:
                DialogAppearanceConfig.DO_NOT_UNARCHIVE_BY_SWIPE.set(!DialogAppearanceConfig.DO_NOT_UNARCHIVE_BY_SWIPE.get());
                updateItems(true);
                break;

            case ID_OPEN_ARCHIVE_ON_PULL:
                DialogAppearanceConfig.OPEN_ARCHIVE_ON_PULL.set(!DialogAppearanceConfig.OPEN_ARCHIVE_ON_PULL.get());
                updateItems(true);
                break;

            case ID_HIDE_ARCHIVE:
                DialogAppearanceConfig.HIDE_ARCHIVE.set(!DialogAppearanceConfig.HIDE_ARCHIVE.get());
                updateItems(true);
                showRestartBulletin();
                break;

            case ID_CUSTOMIZE_BOTTOM_BAR:
                presentFragment(new BottomBarSettingsActivity());
                break;

            case ID_SHOW_STICKERS_TOPLEVEL:
                NavigationConfig.SHOW_STICKERS_ROW_TOPLEVEL.set(!NavigationConfig.SHOW_STICKERS_ROW_TOPLEVEL.get());
                updateItems(true);
                showRestartBulletin();
                break;

            case ID_HIDE_PREMIUM_SECTION:
                NavigationConfig.HIDE_PREMIUM_SECTION.set(!NavigationConfig.HIDE_PREMIUM_SECTION.get());
                updateItems(true);
                showRestartBulletin();
                break;

            case ID_HIDE_HELP_SECTION:
                NavigationConfig.HIDE_HELP_SECTION.set(!NavigationConfig.HIDE_HELP_SECTION.get());
                updateItems(true);
                showRestartBulletin();
                break;

            case ID_STROKE_ON_VIEWS:
                ThemeConfig.STROKE_ON_VIEWS.set(!ThemeConfig.STROKE_ON_VIEWS.get());
                updateItems(true);
                break;

            case ID_DISABLE_AVATAR_BLUR:
                AvatarConfig.DISABLE_AVATAR_BLUR.set(!AvatarConfig.DISABLE_AVATAR_BLUR.get());
                updateItems(true);
                break;

            default:
                break;
        }
    }

    @Override
    protected void onConfigImported(String rowKey, Object value) {
        if (AvatarConfig.KEY_AVATAR_RADIUS.equals(rowKey)) {
            if (avatarRadiusPreviewCell != null) {
                avatarRadiusPreviewCell.updateVisualState();
            }
            if (fabStylePreviewCell != null) {
                fabStylePreviewCell.updateSelection();
            }
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
            getNotificationCenter().postNotificationName(NotificationCenter.dialogsNeedReload, true);
        } else if (AvatarConfig.KEY_UNIFIED_AVATAR_RADIUS.equals(rowKey)) {
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
            getNotificationCenter().postNotificationName(NotificationCenter.dialogsNeedReload, true);
        } else if (DialogAppearanceConfig.KEY_ACTION_BAR_DECORATION.equals(rowKey)) {
            refreshDialogsPreview();
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
        } else if (DialogAppearanceConfig.KEY_CUSTOM_TITLE.equals(rowKey)) {
            if (value instanceof String str) {
                DialogAppearanceConfig.setCustomTitle(str);
            }
            refreshDialogsPreview();
            showRestartBulletin();
        } else if (DialogAppearanceConfig.KEY_CUSTOM_TITLE_USER_NAME.equals(rowKey)) {
            refreshDialogsPreview();
            showRestartBulletin();
        } else if (DialogAppearanceConfig.KEY_CENTER_ACTION_BAR_TITLE_TYPE.equals(rowKey)) {
            if (value instanceof Integer type) {
                DialogAppearanceConfig.setCenterActionBarTitleType(type);
            }
            refreshDialogsPreview();
            rebuildParentFragments(INavigationLayout.REBUILD_FLAG_REBUILD_LAST);
        } else if (DialogAppearanceConfig.KEY_ADAPTIVE_TITLE_GLASS_WIDTH.equals(rowKey)
                || ThemeConfig.KEY_CHAT_DECORATION.equals(rowKey)) {
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
        } else if (DialogAppearanceConfig.KEY_SORT_BY_UNREAD.equals(rowKey)) {
            getMessagesController().sortDialogs(null);
            getNotificationCenter().postNotificationName(NotificationCenter.dialogsNeedReload, true);
        } else if (DialogAppearanceConfig.KEY_SHOW_AVATAR_IN_MESSAGE_PREVIEW.equals(rowKey)) {
            getNotificationCenter().postNotificationName(NotificationCenter.dialogsNeedReload, true);
        } else if (DialogAppearanceConfig.KEY_HIDE_DIALOGS_SEARCH_FIELD.equals(rowKey)
                || DialogAppearanceConfig.KEY_FOLDER_TABS_AT_BOTTOM.equals(rowKey)) {
            rebuildParentFragments(0);
        } else if (DialogAppearanceConfig.KEY_FAB_STYLE_SQUARE.equals(rowKey)) {
            if (fabStylePreviewCell != null) {
                fabStylePreviewCell.updateSelection();
            }
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
            rebuildParentFragments(0);
        } else if (DialogAppearanceConfig.KEY_TAB_TITLE_TYPE.equals(rowKey)) {
            refreshFolderPreview();
            rebuildParentFragments(0);
        } else if (DialogAppearanceConfig.KEY_FOLDER_TAB_INDICATOR_STROKE.equals(rowKey)) {
            refreshFolderPreview();
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.reloadInterface);
        } else if (DialogAppearanceConfig.KEY_IGNORE_UNREAD_COUNT.equals(rowKey)
                || DialogAppearanceConfig.KEY_HIDE_ALL_TAB.equals(rowKey)) {
            refreshFolderPreview();
            showRestartBulletin();
        } else if (ThemeConfig.KEY_SWITCH_STYLE.equals(rowKey)
                || ThemeConfig.KEY_SLIDER_STYLE.equals(rowKey)) {
            rebuildParentFragments(INavigationLayout.REBUILD_FLAG_REBUILD_LAST);
        } else if (DialogAppearanceConfig.KEY_DISABLE_BOT_OPEN_BUTTON.equals(rowKey)
                || DialogAppearanceConfig.KEY_DISABLE_DIALOGS_FLOATING_BUTTON.equals(rowKey)
                || IconConfig.KEY_ICON_REPLACEMENTS.equals(rowKey)
                || IconConfig.KEY_NOTIFICATION_ICON.equals(rowKey)
                || FontConfig.KEY_TYPEFACE_USE_DEFAULT.equals(rowKey)
                || ThemeConfig.KEY_HIDE_DIVIDERS.equals(rowKey)
                || ThemeConfig.KEY_ALWAYS_SHOW_DOWNLOAD_ICON.equals(rowKey)
                || ThemeConfig.KEY_TABLET_MODE.equals(rowKey)
                || DialogAppearanceConfig.KEY_HIDE_ARCHIVE.equals(rowKey)
                || NavigationConfig.KEY_SHOW_STICKERS_ROW_TOPLEVEL.equals(rowKey)
                || NavigationConfig.KEY_HIDE_PREMIUM_SECTION.equals(rowKey)
                || NavigationConfig.KEY_HIDE_HELP_SECTION.equals(rowKey)) {
            showRestartBulletin();
        }
    }

    private void showCustomTitleDialog() {
        Context context = getParentActivity();
        if (context == null) {
            return;
        }
        SettingsDialogs.showTextInputDialog(
                context,
                getString(R.string.CustomTitle),
                DialogAppearanceConfig.getEffectiveCustomTitle(),
                getString(R.string.CustomTitleHint),
                input -> {
                    DialogAppearanceConfig.setCustomTitle(input);
                    refreshDialogsPreview();
                    updateItems(true);
                    showRestartBulletin();
                }
        );
    }

    private void refreshDialogsPreview() {
        if (dialogsHeaderPreviewCell != null) {
            dialogsHeaderPreviewCell.updatePreview();
        }
    }

    private void refreshFolderPreview() {
        if (folderTabsPreviewCell != null) {
            folderTabsPreviewCell.updatePreview();
        }
    }

    private CharSequence[] getDecorationOptions() {
        return new CharSequence[]{
                getString(R.string.DependsOnDate),
                getString(R.string.Snowflakes),
                getString(R.string.Fireworks),
                getString(R.string.DecorationNone)
        };
    }

    private CharSequence[] getCenterTitleOptions() {
        return new CharSequence[]{
                getString(R.string.CenterActionBarTitleOff),
                getString(R.string.CenterActionBarTitleOn),
                getString(R.string.SettingsOnly),
                getString(R.string.ChatsOnly)
        };
    }

    private CharSequence[] getIconPackOptions() {
        return new CharSequence[]{
                getString(R.string.Default),
                getString(R.string.IconReplacementSolar)
        };
    }

    private CharSequence[] getControlStyleOptions() {
        return new CharSequence[]{
                getString(R.string.Default),
                getString(R.string.StyleModern),
                getString(R.string.StyleMaterialDesign3)
        };
    }

    private CharSequence[] getNotificationIconOptions() {
        return new CharSequence[]{
                getString(R.string.MapPreviewProviderTelegram),
                getString(R.string.NagramX)
        };
    }

    private CharSequence[] getTabletModeOptions() {
        return new CharSequence[]{
                getString(R.string.TabletModeDefault),
                getString(R.string.TabletModeOn),
                getString(R.string.TabletModeOff)
        };
    }

    private CharSequence[] getTabTitleTypeOptions() {
        return new CharSequence[]{
                getString(R.string.TabTitleTypeText),
                getString(R.string.TabTitleTypeIcon),
                getString(R.string.TabTitleTypeMix)
        };
    }

    private CharSequence[] getIgnoreUnreadOptions() {
        return new CharSequence[]{
                getString(R.string.Disable),
                getString(R.string.FilterMuted),
                getString(R.string.FilterAllChatsShort)
        };
    }

    private static CharSequence labelAt(CharSequence[] options, int index) {
        if (options == null || options.length == 0) {
            return "";
        }
        if (index < 0 || index >= options.length) {
            return options[0];
        }
        return options[index];
    }
}
