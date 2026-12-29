package io.github.chiyomeow.chiyogram.features.messages.menus;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;

/**
 * Visibility configuration keys for the four chat UI menu surfaces persisted in {@code nkmrcfg}:
 * Chat Menu (13), Message Menu (23 owned here; {@code ShowAddToBookmark} remains in
 * {@code BookmarkConfig}), Media Viewer Menu (6), and Action Bar Buttons (5) — 47 keys total.
 */
public final class ChatMenuConfig {

    // --- Chat Menu (13 keys) ---
    public static final String KEY_SHORTCUTS_ADMINISTRATORS = "ChannelAdministrators";
    public static final String KEY_SHORTCUTS_RECENT_ACTIONS = "EventLog";
    public static final String KEY_SHORTCUTS_STATISTICS = "Statistics";
    public static final String KEY_SHORTCUTS_PERMISSIONS = "ChannelPermissions";
    public static final String KEY_SHORTCUTS_MEMBERS = "GroupMembers";
    public static final String KEY_CHAT_MENU_BOOST_GROUP = "ChatMenuItemBoostGroup";
    public static final String KEY_CHAT_MENU_LINKED_CHAT = "ChatMenuItemLinkedChat";
    public static final String KEY_CHAT_MENU_TO_BEGINNING = "ChatMenuItemToBeginning";
    public static final String KEY_CHAT_MENU_GO_TO_MESSAGE = "ChatMenuItemGoToMessage";
    public static final String KEY_CHAT_MENU_HIDE_TITLE = "ChatMenuItemHideTitle";
    public static final String KEY_CHAT_MENU_VIEW_DELETED = "ChatMenuItemViewDeleted";
    public static final String KEY_CHAT_MENU_CLEAR_DELETED = "ChatMenuItemClearDeleted";
    public static final String KEY_CHAT_MENU_DELETE_OWN_MESSAGES = "ChatMenuItemDeleteOwnMessages";

    // --- Message Menu (23 keys owned here) ---
    public static final String KEY_SHOW_REACTIONS = "Reactions";
    public static final String KEY_SHOW_REPLY_IN_PRIVATE = "ReplyInPrivate";
    public static final String KEY_SHOW_COPY_LINK = "CopyLink";
    public static final String KEY_SHOW_COPY_FRAME = "MessageMenuCopyFrame";
    public static final String KEY_SHOW_COPY_PHOTO = "CopyPhoto";
    public static final String KEY_SHOW_COPY_AS_STICKER = "CopyPhotoAsSticker";
    public static final String KEY_SHOW_ADD_TO_STICKERS = "AddToStickers";
    public static final String KEY_SHOW_ADD_TO_FAVORITES = "AddToFavorites";
    public static final String KEY_SHOW_NO_QUOTE_FORWARD = "NoQuoteForward";
    public static final String KEY_SHOW_SET_REMINDER = "SetReminder";
    public static final String KEY_SHOW_ADD_TO_SAVED_MESSAGES = "showAddToSavedMessages";
    public static final String KEY_SHOW_REPEAT = "showRepeat";
    public static final String KEY_SHOW_REPEAT_AS_COPY = "RepeatAsCopy";
    public static final String KEY_SHOW_DELETE_DOWNLOADED_FILE = "showDeleteDownloadedFile";
    public static final String KEY_SHOW_VIEW_HISTORY = "showViewHistory";
    public static final String KEY_SHOW_TRANSLATE = "showTranslate";
    public static final String KEY_SHOW_TRANSLATE_MESSAGE_LLM = "TranslateMessageLLM";
    public static final String KEY_SHOW_SHARE_MESSAGES = "showShareMessages";
    public static final String KEY_SHOW_MESSAGE_HIDE = "showMessageHide";
    public static final String KEY_SHOW_REPORT = "showReport";
    public static final String KEY_SHOW_ADMIN_ACTIONS = "showAdminActions";
    public static final String KEY_SHOW_CHANGE_PERMISSIONS = "showChangePermissions";
    public static final String KEY_SHOW_MESSAGE_DETAILS = "showMessageDetails";

    // --- Media Viewer Menu (6 keys) ---
    public static final String KEY_MEDIA_VIEWER_FORWARD = "MediaViewerMenuItemForward";
    public static final String KEY_MEDIA_VIEWER_NO_QUOTE_FORWARD = "MediaViewerMenuItemNoQuoteForward";
    public static final String KEY_MEDIA_VIEWER_COPY_FRAME = "MediaViewerMenuItemCopyFrame";
    public static final String KEY_MEDIA_VIEWER_COPY_PHOTO = "MediaViewerMenuItemCopyPhoto";
    public static final String KEY_MEDIA_VIEWER_SET_PROFILE_PHOTO = "MediaViewerMenuItemSetProfilePhoto";
    public static final String KEY_MEDIA_VIEWER_SCAN_QR_CODE = "MediaViewerMenuItemScanQRCode";

    // --- Action Bar Buttons (5 keys) ---
    public static final String KEY_ACTION_BAR_REPLY = "Reply";
    public static final String KEY_ACTION_BAR_EDIT = "Edit";
    public static final String KEY_ACTION_BAR_SELECT_BETWEEN = "SelectBetween";
    public static final String KEY_ACTION_BAR_COPY = "Copy";
    public static final String KEY_ACTION_BAR_FORWARD = "Forward";

    // Chat Menu ConfigKeys
    public static final ConfigKey.BooleanKey SHORTCUTS_ADMINISTRATORS = bool(KEY_SHORTCUTS_ADMINISTRATORS, false);
    public static final ConfigKey.BooleanKey SHORTCUTS_RECENT_ACTIONS = bool(KEY_SHORTCUTS_RECENT_ACTIONS, true);
    public static final ConfigKey.BooleanKey SHORTCUTS_STATISTICS = bool(KEY_SHORTCUTS_STATISTICS, false);
    public static final ConfigKey.BooleanKey SHORTCUTS_PERMISSIONS = bool(KEY_SHORTCUTS_PERMISSIONS, false);
    public static final ConfigKey.BooleanKey SHORTCUTS_MEMBERS = bool(KEY_SHORTCUTS_MEMBERS, false);
    public static final ConfigKey.BooleanKey CHAT_MENU_BOOST_GROUP = bool(KEY_CHAT_MENU_BOOST_GROUP, true);
    public static final ConfigKey.BooleanKey CHAT_MENU_LINKED_CHAT = bool(KEY_CHAT_MENU_LINKED_CHAT, true);
    public static final ConfigKey.BooleanKey CHAT_MENU_TO_BEGINNING = bool(KEY_CHAT_MENU_TO_BEGINNING, true);
    public static final ConfigKey.BooleanKey CHAT_MENU_GO_TO_MESSAGE = bool(KEY_CHAT_MENU_GO_TO_MESSAGE, true);
    public static final ConfigKey.BooleanKey CHAT_MENU_HIDE_TITLE = bool(KEY_CHAT_MENU_HIDE_TITLE, true);
    public static final ConfigKey.BooleanKey CHAT_MENU_VIEW_DELETED = bool(KEY_CHAT_MENU_VIEW_DELETED, true);
    public static final ConfigKey.BooleanKey CHAT_MENU_CLEAR_DELETED = bool(KEY_CHAT_MENU_CLEAR_DELETED, true);
    public static final ConfigKey.BooleanKey CHAT_MENU_DELETE_OWN_MESSAGES = bool(KEY_CHAT_MENU_DELETE_OWN_MESSAGES, true);

    // Message Menu ConfigKeys
    public static final ConfigKey.BooleanKey SHOW_REACTIONS = bool(KEY_SHOW_REACTIONS, true);
    public static final ConfigKey.BooleanKey SHOW_REPLY_IN_PRIVATE = bool(KEY_SHOW_REPLY_IN_PRIVATE, false);
    public static final ConfigKey.BooleanKey SHOW_COPY_LINK = bool(KEY_SHOW_COPY_LINK, true);
    public static final ConfigKey.BooleanKey SHOW_COPY_FRAME = bool(KEY_SHOW_COPY_FRAME, false);
    public static final ConfigKey.BooleanKey SHOW_COPY_PHOTO = bool(KEY_SHOW_COPY_PHOTO, false);
    public static final ConfigKey.BooleanKey SHOW_COPY_AS_STICKER = bool(KEY_SHOW_COPY_AS_STICKER, false);
    public static final ConfigKey.BooleanKey SHOW_ADD_TO_STICKERS = bool(KEY_SHOW_ADD_TO_STICKERS, false);
    public static final ConfigKey.BooleanKey SHOW_ADD_TO_FAVORITES = bool(KEY_SHOW_ADD_TO_FAVORITES, true);
    public static final ConfigKey.BooleanKey SHOW_NO_QUOTE_FORWARD = bool(KEY_SHOW_NO_QUOTE_FORWARD, false);
    public static final ConfigKey.BooleanKey SHOW_SET_REMINDER = bool(KEY_SHOW_SET_REMINDER, false);
    public static final ConfigKey.BooleanKey SHOW_ADD_TO_SAVED_MESSAGES = bool(KEY_SHOW_ADD_TO_SAVED_MESSAGES, true);
    public static final ConfigKey.BooleanKey SHOW_REPEAT = bool(KEY_SHOW_REPEAT, true);
    public static final ConfigKey.BooleanKey SHOW_REPEAT_AS_COPY = bool(KEY_SHOW_REPEAT_AS_COPY, false);
    public static final ConfigKey.BooleanKey SHOW_DELETE_DOWNLOADED_FILE = bool(KEY_SHOW_DELETE_DOWNLOADED_FILE, true);
    public static final ConfigKey.BooleanKey SHOW_VIEW_HISTORY = bool(KEY_SHOW_VIEW_HISTORY, true);
    public static final ConfigKey.BooleanKey SHOW_TRANSLATE = bool(KEY_SHOW_TRANSLATE, true);
    public static final ConfigKey.BooleanKey SHOW_TRANSLATE_MESSAGE_LLM = bool(KEY_SHOW_TRANSLATE_MESSAGE_LLM, false);
    public static final ConfigKey.BooleanKey SHOW_SHARE_MESSAGES = bool(KEY_SHOW_SHARE_MESSAGES, false);
    public static final ConfigKey.BooleanKey SHOW_MESSAGE_HIDE = bool(KEY_SHOW_MESSAGE_HIDE, false);
    public static final ConfigKey.BooleanKey SHOW_REPORT = bool(KEY_SHOW_REPORT, false);
    public static final ConfigKey.BooleanKey SHOW_ADMIN_ACTIONS = bool(KEY_SHOW_ADMIN_ACTIONS, true);
    public static final ConfigKey.BooleanKey SHOW_CHANGE_PERMISSIONS = bool(KEY_SHOW_CHANGE_PERMISSIONS, true);
    public static final ConfigKey.BooleanKey SHOW_MESSAGE_DETAILS = bool(KEY_SHOW_MESSAGE_DETAILS, true);

    // Media Viewer Menu ConfigKeys
    public static final ConfigKey.BooleanKey MEDIA_VIEWER_FORWARD = bool(KEY_MEDIA_VIEWER_FORWARD, true);
    public static final ConfigKey.BooleanKey MEDIA_VIEWER_NO_QUOTE_FORWARD = bool(KEY_MEDIA_VIEWER_NO_QUOTE_FORWARD, true);
    public static final ConfigKey.BooleanKey MEDIA_VIEWER_COPY_FRAME = bool(KEY_MEDIA_VIEWER_COPY_FRAME, true);
    public static final ConfigKey.BooleanKey MEDIA_VIEWER_COPY_PHOTO = bool(KEY_MEDIA_VIEWER_COPY_PHOTO, true);
    public static final ConfigKey.BooleanKey MEDIA_VIEWER_SET_PROFILE_PHOTO = bool(KEY_MEDIA_VIEWER_SET_PROFILE_PHOTO, true);
    public static final ConfigKey.BooleanKey MEDIA_VIEWER_SCAN_QR_CODE = bool(KEY_MEDIA_VIEWER_SCAN_QR_CODE, true);

    // Action Bar Button ConfigKeys
    public static final ConfigKey.BooleanKey ACTION_BAR_REPLY = bool(KEY_ACTION_BAR_REPLY, false);
    public static final ConfigKey.BooleanKey ACTION_BAR_EDIT = bool(KEY_ACTION_BAR_EDIT, true);
    public static final ConfigKey.BooleanKey ACTION_BAR_SELECT_BETWEEN = bool(KEY_ACTION_BAR_SELECT_BETWEEN, true);
    public static final ConfigKey.BooleanKey ACTION_BAR_COPY = bool(KEY_ACTION_BAR_COPY, true);
    public static final ConfigKey.BooleanKey ACTION_BAR_FORWARD = bool(KEY_ACTION_BAR_FORWARD, true);

    public static final List<ConfigKey.BooleanKey> CHAT_MENU_KEYS = Collections.unmodifiableList(Arrays.asList(
            SHORTCUTS_ADMINISTRATORS,
            SHORTCUTS_RECENT_ACTIONS,
            SHORTCUTS_STATISTICS,
            SHORTCUTS_PERMISSIONS,
            SHORTCUTS_MEMBERS,
            CHAT_MENU_BOOST_GROUP,
            CHAT_MENU_LINKED_CHAT,
            CHAT_MENU_TO_BEGINNING,
            CHAT_MENU_GO_TO_MESSAGE,
            CHAT_MENU_HIDE_TITLE,
            CHAT_MENU_VIEW_DELETED,
            CHAT_MENU_CLEAR_DELETED,
            CHAT_MENU_DELETE_OWN_MESSAGES
    ));

    public static final List<ConfigKey.BooleanKey> MESSAGE_MENU_KEYS = Collections.unmodifiableList(Arrays.asList(
            SHOW_REACTIONS,
            SHOW_REPLY_IN_PRIVATE,
            SHOW_COPY_LINK,
            SHOW_COPY_FRAME,
            SHOW_COPY_PHOTO,
            SHOW_COPY_AS_STICKER,
            SHOW_ADD_TO_STICKERS,
            SHOW_ADD_TO_FAVORITES,
            SHOW_NO_QUOTE_FORWARD,
            SHOW_SET_REMINDER,
            SHOW_ADD_TO_SAVED_MESSAGES,
            SHOW_REPEAT,
            SHOW_REPEAT_AS_COPY,
            SHOW_DELETE_DOWNLOADED_FILE,
            SHOW_VIEW_HISTORY,
            SHOW_TRANSLATE,
            SHOW_TRANSLATE_MESSAGE_LLM,
            SHOW_SHARE_MESSAGES,
            SHOW_MESSAGE_HIDE,
            SHOW_REPORT,
            SHOW_ADMIN_ACTIONS,
            SHOW_CHANGE_PERMISSIONS,
            SHOW_MESSAGE_DETAILS
    ));

    public static final List<ConfigKey.BooleanKey> MEDIA_VIEWER_MENU_KEYS = Collections.unmodifiableList(Arrays.asList(
            MEDIA_VIEWER_FORWARD,
            MEDIA_VIEWER_NO_QUOTE_FORWARD,
            MEDIA_VIEWER_COPY_FRAME,
            MEDIA_VIEWER_COPY_PHOTO,
            MEDIA_VIEWER_SET_PROFILE_PHOTO,
            MEDIA_VIEWER_SCAN_QR_CODE
    ));

    public static final List<ConfigKey.BooleanKey> ACTION_BAR_BUTTON_KEYS = Collections.unmodifiableList(Arrays.asList(
            ACTION_BAR_REPLY,
            ACTION_BAR_EDIT,
            ACTION_BAR_SELECT_BETWEEN,
            ACTION_BAR_COPY,
            ACTION_BAR_FORWARD
    ));

    public static final List<ConfigKey<?>> ALL_KEYS;

    static {
        java.util.ArrayList<ConfigKey<?>> all = new java.util.ArrayList<>(47);
        all.addAll(CHAT_MENU_KEYS);
        all.addAll(MESSAGE_MENU_KEYS);
        all.addAll(MEDIA_VIEWER_MENU_KEYS);
        all.addAll(ACTION_BAR_BUTTON_KEYS);
        ALL_KEYS = Collections.unmodifiableList(all);
        registerAll();
    }

    private ChatMenuConfig() {
    }

    public static void registerAll() {
        for (ConfigKey<?> key : ALL_KEYS) {
            ConfigRegistry.register(key);
        }
    }

    private static ConfigKey.BooleanKey bool(String key, boolean defaultValue) {
        return ConfigKey.booleanKey(
                ConfigStores.STORE_MAIN,
                key,
                defaultValue,
                BackupPolicy.NORMAL,
                ConfigScope.GLOBAL
        );
    }
}
