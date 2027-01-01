package io.github.chiyomeow.chiyogram.features.messages.menus;

import org.telegram.messenger.R;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import io.github.chiyomeow.chiyogram.core.config.ConfigKey;

/**
 * Authoritative menu-item presentation definitions (order, localized label resource, icon
 * resource, and optional section divider) for the four configurable chat menu groups.
 */
public final class ChatMenuDefinitions {

    public record MenuToggleSpec(
            ConfigKey.BooleanKey key,
            int titleResId,
            int iconResId,
            boolean dividerAfter
    ) {
        public MenuToggleSpec(ConfigKey.BooleanKey key, int titleResId, int iconResId) {
            this(key, titleResId, iconResId, false);
        }
    }

    private static final List<MenuToggleSpec> CHAT_MENU_SPECS = Collections.unmodifiableList(Arrays.asList(
            new MenuToggleSpec(ChatMenuConfig.SHORTCUTS_ADMINISTRATORS, R.string.ChannelAdministrators, R.drawable.msg_admins),
            new MenuToggleSpec(ChatMenuConfig.SHORTCUTS_RECENT_ACTIONS, R.string.EventLog, R.drawable.msg_log),
            new MenuToggleSpec(ChatMenuConfig.SHORTCUTS_STATISTICS, R.string.Statistics, R.drawable.msg_stats),
            new MenuToggleSpec(ChatMenuConfig.SHORTCUTS_PERMISSIONS, R.string.ChannelPermissions, R.drawable.msg_permissions),
            new MenuToggleSpec(ChatMenuConfig.SHORTCUTS_MEMBERS, R.string.GroupMembers, R.drawable.msg_groups, true),
            new MenuToggleSpec(ChatMenuConfig.CHAT_MENU_BOOST_GROUP, R.string.BoostingBoostGroupMenu, R.drawable.boost_channel_solar),
            new MenuToggleSpec(ChatMenuConfig.CHAT_MENU_LINKED_CHAT, R.string.LinkedGroupChat, R.drawable.msg_discussion),
            new MenuToggleSpec(ChatMenuConfig.CHAT_MENU_TO_BEGINNING, R.string.ToTheBeginning, R.drawable.ic_upward),
            new MenuToggleSpec(ChatMenuConfig.CHAT_MENU_GO_TO_MESSAGE, R.string.ToTheMessage, R.drawable.msg_go_up),
            new MenuToggleSpec(ChatMenuConfig.CHAT_MENU_HIDE_TITLE, R.string.HideTitle, R.drawable.hide_title),
            new MenuToggleSpec(ChatMenuConfig.CHAT_MENU_VIEW_DELETED, R.string.ViewDeleted, R.drawable.msg_view_file),
            new MenuToggleSpec(ChatMenuConfig.CHAT_MENU_CLEAR_DELETED, R.string.ClearDeleted, R.drawable.msg_clear),
            new MenuToggleSpec(ChatMenuConfig.CHAT_MENU_DELETE_OWN_MESSAGES, R.string.DeleteAllFromSelf, R.drawable.msg_delete)
    ));

    private static final List<MenuToggleSpec> MEDIA_VIEWER_MENU_SPECS = Collections.unmodifiableList(Arrays.asList(
            new MenuToggleSpec(ChatMenuConfig.MEDIA_VIEWER_FORWARD, R.string.Forward, R.drawable.msg_forward),
            new MenuToggleSpec(ChatMenuConfig.MEDIA_VIEWER_NO_QUOTE_FORWARD, R.string.NoQuoteForward, R.drawable.msg_forward_noquote),
            new MenuToggleSpec(ChatMenuConfig.MEDIA_VIEWER_COPY_FRAME, R.string.CopyVideoFrame, R.drawable.msg_copy_photo),
            new MenuToggleSpec(ChatMenuConfig.MEDIA_VIEWER_COPY_PHOTO, R.string.CopyPhoto, R.drawable.msg_copy_photo),
            new MenuToggleSpec(ChatMenuConfig.MEDIA_VIEWER_SET_PROFILE_PHOTO, R.string.SetProfilePhoto, R.drawable.msg_openprofile),
            new MenuToggleSpec(ChatMenuConfig.MEDIA_VIEWER_SCAN_QR_CODE, R.string.ScanQRCode, R.drawable.msg_qrcode)
    ));

    private static final List<MenuToggleSpec> ACTION_BAR_BUTTON_SPECS = Collections.unmodifiableList(Arrays.asList(
            new MenuToggleSpec(ChatMenuConfig.ACTION_BAR_REPLY, R.string.Reply, R.drawable.menu_reply),
            new MenuToggleSpec(ChatMenuConfig.ACTION_BAR_EDIT, R.string.Edit, R.drawable.msg_edit),
            new MenuToggleSpec(ChatMenuConfig.ACTION_BAR_SELECT_BETWEEN, R.string.SelectBetween, R.drawable.ic_select_between),
            new MenuToggleSpec(ChatMenuConfig.ACTION_BAR_COPY, R.string.Copy, R.drawable.msg_copy),
            new MenuToggleSpec(ChatMenuConfig.ACTION_BAR_FORWARD, R.string.Forward, R.drawable.msg_forward_noquote)
    ));

    private ChatMenuDefinitions() {
    }

    public static List<MenuToggleSpec> chatMenuItems() {
        return CHAT_MENU_SPECS;
    }

    /**
     * Builds the ordered 24-item Message Menu specification list. {@code addToBookmarkKey} is
     * supplied by the caller (e.g. {@code BookmarkConfig.SHOW_ADD_TO_BOOKMARK}) to avoid a
     * cross-feature import from {@code features.messages} to {@code features.bookmarks}.
     */
    public static List<MenuToggleSpec> messageMenuItems(ConfigKey.BooleanKey addToBookmarkKey) {
        List<MenuToggleSpec> specs = new ArrayList<>(24);
        specs.add(new MenuToggleSpec(ChatMenuConfig.SHOW_REACTIONS, R.string.Reactions, R.drawable.msg_reactions2));
        specs.add(new MenuToggleSpec(ChatMenuConfig.SHOW_REPLY_IN_PRIVATE, R.string.ReplyInPrivate, R.drawable.menu_reply));
        specs.add(new MenuToggleSpec(ChatMenuConfig.SHOW_COPY_LINK, R.string.CopyLink, R.drawable.msg_link));
        specs.add(new MenuToggleSpec(ChatMenuConfig.SHOW_COPY_FRAME, R.string.CopyVideoFrame, R.drawable.msg_copy_photo));
        specs.add(new MenuToggleSpec(ChatMenuConfig.SHOW_COPY_PHOTO, R.string.CopyPhoto, R.drawable.msg_copy_photo));
        specs.add(new MenuToggleSpec(ChatMenuConfig.SHOW_COPY_AS_STICKER, R.string.CopyPhotoAsSticker, R.drawable.msg_copy_photo));
        specs.add(new MenuToggleSpec(ChatMenuConfig.SHOW_ADD_TO_STICKERS, R.string.AddToStickers, R.drawable.msg_sticker));
        specs.add(new MenuToggleSpec(ChatMenuConfig.SHOW_ADD_TO_FAVORITES, R.string.AddToFavorites, R.drawable.msg_fave));
        specs.add(new MenuToggleSpec(ChatMenuConfig.SHOW_NO_QUOTE_FORWARD, R.string.NoQuoteForward, R.drawable.msg_forward_noquote));
        specs.add(new MenuToggleSpec(ChatMenuConfig.SHOW_SET_REMINDER, R.string.SetReminder, R.drawable.msg_calendar2));
        specs.add(new MenuToggleSpec(ChatMenuConfig.SHOW_ADD_TO_SAVED_MESSAGES, R.string.AddToSavedMessages, R.drawable.msg_saved));
        if (addToBookmarkKey != null) {
            specs.add(new MenuToggleSpec(addToBookmarkKey, R.string.AddBookmark, R.drawable.msg_fave));
        }
        specs.add(new MenuToggleSpec(ChatMenuConfig.SHOW_REPEAT, R.string.Repeat, R.drawable.msg_repeat));
        specs.add(new MenuToggleSpec(ChatMenuConfig.SHOW_REPEAT_AS_COPY, R.string.RepeatAsCopy, R.drawable.msg_repeat));
        specs.add(new MenuToggleSpec(ChatMenuConfig.SHOW_DELETE_DOWNLOADED_FILE, R.string.DeleteDownloadedFile, R.drawable.msg_clear));
        specs.add(new MenuToggleSpec(ChatMenuConfig.SHOW_VIEW_HISTORY, R.string.ViewHistory, R.drawable.menu_recent));
        specs.add(new MenuToggleSpec(ChatMenuConfig.SHOW_TRANSLATE, R.string.Translate, R.drawable.msg_translate));
        specs.add(new MenuToggleSpec(ChatMenuConfig.SHOW_TRANSLATE_MESSAGE_LLM, R.string.TranslateMessageLLM, R.drawable.magic_stick_solar));
        specs.add(new MenuToggleSpec(ChatMenuConfig.SHOW_SHARE_MESSAGES, R.string.ShareMessages, R.drawable.msg_shareout));
        specs.add(new MenuToggleSpec(ChatMenuConfig.SHOW_MESSAGE_HIDE, R.string.Hide, R.drawable.msg_disable));
        specs.add(new MenuToggleSpec(ChatMenuConfig.SHOW_REPORT, R.string.ReportChat, R.drawable.msg_report));
        specs.add(new MenuToggleSpec(ChatMenuConfig.SHOW_ADMIN_ACTIONS, R.string.EditAdminRights, R.drawable.profile_admin));
        specs.add(new MenuToggleSpec(ChatMenuConfig.SHOW_CHANGE_PERMISSIONS, R.string.ChangePermissions, R.drawable.msg_permissions));
        specs.add(new MenuToggleSpec(ChatMenuConfig.SHOW_MESSAGE_DETAILS, R.string.MessageDetails, R.drawable.msg_info));
        return Collections.unmodifiableList(specs);
    }

    public static List<MenuToggleSpec> mediaViewerMenuItems() {
        return MEDIA_VIEWER_MENU_SPECS;
    }

    public static List<MenuToggleSpec> actionBarButtonItems() {
        return ACTION_BAR_BUTTON_SPECS;
    }
}
