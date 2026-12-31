package io.github.chiyomeow.chiyogram.settings.screens;

import static org.telegram.messenger.LocaleController.getString;

import android.content.Context;
import android.view.View;

import androidx.annotation.Nullable;

import org.telegram.messenger.BuildVars;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.SimpleActionBarMenu;
import org.telegram.ui.ActionBar.SimpleActionBarMenuItem;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.features.appearance.dialogs.DialogAppearanceConfig;
import io.github.chiyomeow.chiyogram.features.appearance.emoji.EmojiPackManager;
import io.github.chiyomeow.chiyogram.features.bookmarks.BookmarkConfig;
import io.github.chiyomeow.chiyogram.features.gestures.DoubleTapAction;
import io.github.chiyomeow.chiyogram.features.gestures.GestureConfig;
import io.github.chiyomeow.chiyogram.features.media.MediaConfig;
import io.github.chiyomeow.chiyogram.features.media.transcribe.TranscribeClient;
import io.github.chiyomeow.chiyogram.features.media.transcribe.TranscribeConfig;
import io.github.chiyomeow.chiyogram.features.messages.ChatBehaviorConfig;
import io.github.chiyomeow.chiyogram.features.messages.ChatInteractionConfig;
import io.github.chiyomeow.chiyogram.features.messages.ChatsHelper;
import io.github.chiyomeow.chiyogram.features.messages.MessageBehaviorConfig;
import io.github.chiyomeow.chiyogram.features.messages.menus.ChatMenuDefinitions;
import io.github.chiyomeow.chiyogram.features.messages.menus.DeleteMenuDefaults;
import io.github.chiyomeow.chiyogram.features.stickers.StickerDisplayConfig;
import io.github.chiyomeow.chiyogram.settings.base.BaseChiyoSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.components.EmojiSetCell;
import io.github.chiyomeow.chiyogram.settings.components.SettingsDialogs;
import io.github.chiyomeow.chiyogram.settings.components.SettingsItems;
import io.github.chiyomeow.chiyogram.settings.components.TranscribeDialogs;
import io.github.chiyomeow.chiyogram.settings.components.chat.ChatMenuDialogs;
import io.github.chiyomeow.chiyogram.settings.components.chat.ExpandableCheckGroup;
import io.github.chiyomeow.chiyogram.settings.components.chat.StickerSizeControlView;
import io.github.chiyomeow.chiyogram.settings.components.chat.TextStyleEditorDialog;
import io.github.chiyomeow.chiyogram.settings.search.SettingsSearchIndex;

/**
 * Modern Telegram-Core-native Chat Settings screen replacing legacy
 * {@code NekoChatSettingsActivity}. Built on {@link BaseChiyoSettingsActivity},
 * {@code UniversalFragment}, {@code SimpleActionBar}, and {@link UItem} with all 12 sections,
 * conditional rows, expandable check groups, live sticker preview, and safe deep-link handling.
 */
public class ChatSettingsActivity extends BaseChiyoSettingsActivity
        implements NotificationCenter.NotificationCenterDelegate, EmojiPackManager.EmojiPacksLoadedListener {

    public static final String SCREEN_KEY = "chat";
    public static final int BASE_GUID = 10000;

    // Preserved logical row keys
    public static final String ROW_STICKER_SIZE = "StickerSize";
    public static final String ROW_EMOJI_SETS = "EmojiSets";
    public static final String ROW_PREMIUM_ELEMENTS = "PremiumElements";
    public static final String ROW_DOUBLE_TAP_INCOMING = "DoubleTapIncoming";
    public static final String ROW_DOUBLE_TAP_OUTGOING = "DoubleTapOutgoing";
    public static final String ROW_TRANSCRIBE_PROVIDER = "TranscribeProviderShort";
    public static final String ROW_CLOUDFLARE_CREDENTIALS = "CloudflareCredentials";
    public static final String ROW_GEMINI_API_KEY = "LlmProviderGeminiKey";
    public static final String ROW_OPENAI_CREDENTIALS = "TranscribeProviderOpenAI";
    public static final String ROW_CHAT_MENU = "ChatMenu";
    public static final String ROW_MESSAGE_MENU = "MessageMenu";
    public static final String ROW_MEDIA_VIEWER_MENU = "MediaViewerMenu";
    public static final String ROW_ACTION_BAR_BUTTONS = "ActionBarButtons";
    public static final String ROW_DEFAULT_DELETE_MENU = DeleteMenuDefaults.KEY_DEFAULT_DELETE_MENU;
    public static final String ROW_TEXT_STYLE = "TextStyle";
    public static final String ROW_DISABLE_SWIPE_TO_NEXT = "DisableSwipeToNext";

    /** Visible menu order for {@code LeftBottomButtonAction} — persisted by action ID, NOT index. */
    public static final int[] LEFT_BOTTOM_BUTTON_ACTION_IDS = new int[]{
            ChatsHelper.LEFT_BUTTON_REPLY,          // 1
            ChatsHelper.LEFT_BUTTON_SAVE_MESSAGE,   // 2
            ChatsHelper.LEFT_BUTTON_DIRECT_SHARE,   // 3
            ChatsHelper.LEFT_BUTTON_SELECT_BETWEEN, // 4
            ChatsHelper.LEFT_BUTTON_NOCAPTION,      // 5
            ChatsHelper.LEFT_BUTTON_NOQUOTE         // 0
    };

    /** Double-tap action IDs for incoming messages (excludes {@link DoubleTapAction#EDIT}). */
    public static final int[] DOUBLE_TAP_INCOMING_IDS = new int[]{
            DoubleTapAction.NONE,
            DoubleTapAction.SEND_REACTIONS,
            DoubleTapAction.SHOW_REACTIONS,
            DoubleTapAction.TRANSLATE,
            DoubleTapAction.TRANSLATE_LLM,
            DoubleTapAction.REPLY,
            DoubleTapAction.SAVE,
            DoubleTapAction.REPEAT,
            DoubleTapAction.REPEAT_AS_COPY,
            DoubleTapAction.DELETE
    };

    /** Double-tap action IDs for outgoing messages (includes {@link DoubleTapAction#EDIT}). */
    public static final int[] DOUBLE_TAP_OUTGOING_IDS = new int[]{
            DoubleTapAction.NONE,
            DoubleTapAction.SEND_REACTIONS,
            DoubleTapAction.SHOW_REACTIONS,
            DoubleTapAction.TRANSLATE,
            DoubleTapAction.TRANSLATE_LLM,
            DoubleTapAction.REPLY,
            DoubleTapAction.SAVE,
            DoubleTapAction.REPEAT,
            DoubleTapAction.REPEAT_AS_COPY,
            DoubleTapAction.EDIT,
            DoubleTapAction.DELETE
    };

    private static final int MENU_RESET_STICKER_SIZE = 1;

    // UI item IDs (decoupled from persistent searchGuidOffset)
    private static final int ID_STICKER_SIZE = 1;
    private static final int ID_SHOW_TIME_HINT = 2;
    private static final int ID_HIDE_TIME_FOR_STICKER = 3;
    private static final int ID_MESSAGE_COLORED_BG = 4;

    private static final int ID_EMOJI_SETS = 10;
    private static final int ID_PREMIUM_ELEMENTS = 11;
    private static final int ID_PREMIUM_EMOJI_STATUS = 12;
    private static final int ID_PREMIUM_EMOJI_IN_REPLIES = 13;
    private static final int ID_PREMIUM_COLOR_IN_REPLIES = 14;
    private static final int ID_PREMIUM_WALLPAPER = 15;
    private static final int ID_PREMIUM_VIDEO_AVATAR = 16;
    private static final int ID_PREMIUM_STAR_REACTIONS = 17;
    private static final int ID_PREMIUM_STICKER_EFFECTS = 18;
    private static final int ID_PREMIUM_BOOSTS = 19;

    private static final int ID_UNREAD_BADGE_BACK = 20;
    private static final int ID_SEND_COMMENT_FORWARD = 21;
    private static final int ID_USE_CHAT_ATTACH_MENU = 22;
    private static final int ID_FIX_LINK_PREVIEW = 23;
    private static final int ID_DISABLE_LINK_PREVIEW = 24;
    private static final int ID_DELETE_CHAT_BOTH_SIDES = 25;
    private static final int ID_SHOW_MESSAGE_ID = 26;
    private static final int ID_SHOW_SECONDS = 27;
    private static final int ID_USE_EDITED_ICON = 28;
    private static final int ID_CUSTOM_EDITED_MESSAGE = 29;
    private static final int ID_DATE_OF_FORWARDED = 30;
    private static final int ID_SHOW_FULL_ABOUT = 31;
    private static final int ID_DISABLE_TRENDING = 32;
    private static final int ID_ZALGO_FILTER = 33;
    private static final int ID_SHOW_ONLINE_STATUS = 34;
    private static final int ID_LEFT_BOTTOM_BUTTON = 35;
    private static final int ID_MARKDOWN_PARSER = 36;

    private static final int ID_DOUBLE_TAP_INCOMING = 40;
    private static final int ID_DOUBLE_TAP_OUTGOING = 41;

    private static final int ID_DISABLE_INSTANT_CAMERA = 45;
    private static final int ID_CAMERA_IN_VIDEO_MESSAGES = 46;

    private static final int ID_SHOW_SMALL_GIF = 50;
    private static final int ID_TAKE_GIF_AS_VIDEO = 51;
    private static final int ID_AUTO_PAUSE_VIDEO = 52;
    private static final int ID_DISABLE_PREVIEW_SOUND = 53;
    private static final int ID_DONT_AUTO_PLAY_VOICE = 54;
    private static final int ID_SHOW_SPOILERS_DIRECTLY = 55;
    private static final int ID_KEEP_VIDEO_PLAYING_WHEN_SCREEN_OFF = 56;

    private static final int ID_DONT_SEND_GREETING_STICKER = 60;
    private static final int ID_HIDE_GROUP_STICKER = 61;
    private static final int ID_MAX_RECENT_STICKER_COUNT = 62;

    private static final int ID_TRANSCRIBE_PROVIDER = 65;
    private static final int ID_TRANSCRIBE_CF_CREDS = 66;
    private static final int ID_TRANSCRIBE_GEMINI_KEY = 67;
    private static final int ID_TRANSCRIBE_OPENAI_CREDS = 68;

    private static final int ID_CHAT_MENU = 70;
    private static final int ID_MESSAGE_MENU = 71;
    private static final int ID_MEDIA_VIEWER_MENU = 72;
    private static final int ID_ACTION_BAR_BUTTONS = 73;
    private static final int ID_DEFAULT_DELETE_MENU = 74;
    private static final int ID_TEXT_STYLE = 75;

    private static final int ID_GROUPED_MESSAGE_MENU = 80;
    private static final int ID_HIDE_KEYBOARD_SCROLL = 81;
    private static final int ID_DISABLE_VIBRATION = 82;
    private static final int ID_DISABLE_MARKDOWN = 83;
    private static final int ID_DISABLE_PROXIMITY = 84;
    private static final int ID_REMEMBER_BACK_MESSAGES = 85;
    private static final int ID_HINT_USE_GROUP_NAME = 86;
    private static final int ID_SHOW_SEND_AS_HINT = 87;
    private static final int ID_SHOW_QUICK_REPLY_BOT = 88;
    private static final int ID_HIDE_BOT_BUTTON_INPUT = 89;
    private static final int ID_HIDE_REACTIONS = 90;

    private static final int ID_HIDE_SEND_AS_CHANNEL = 95;
    private static final int ID_HIDE_SHARE_CHANNEL = 96;
    private static final int ID_DISABLE_CHANNEL_MUTE = 97;
    private static final int ID_DISABLE_SWIPE_TO_NEXT = 98;
    private static final int ID_DISABLE_SWIPE_CHANNEL = 99;
    private static final int ID_DISABLE_SWIPE_TOPIC = 100;

    private static final int ID_SKIP_OPEN_LINK_CONFIRM = 105;
    private static final int ID_ASK_BEFORE_CALLING = 106;
    private static final int ID_REPEAT_CONFIRM = 107;
    private static final int ID_DISABLE_CLICK_COMMAND = 108;
    private static final int ID_CONFIRM_AV_MESSAGE = 109;
    private static final int ID_CONFIRM_ALL_LINKS = 110;

    private static final int ID_SEARCH_HASHTAG_CHANNEL = 115;
    private static final int ID_SEARCH_HASHTAG_CHAT = 116;

    private static final List<ExpandableCheckGroup.ChildSpec> PREMIUM_CHILDREN =
            Collections.unmodifiableList(Arrays.asList(
                    new ExpandableCheckGroup.ChildSpec(ID_PREMIUM_EMOJI_STATUS, ChatBehaviorConfig.KEY_PREMIUM_ITEM_EMOJI_STATUS, ChatBehaviorConfig.PREMIUM_ITEM_EMOJI_STATUS, R.string.PremiumItemEmojiStatus),
                    new ExpandableCheckGroup.ChildSpec(ID_PREMIUM_EMOJI_IN_REPLIES, ChatBehaviorConfig.KEY_PREMIUM_ITEM_EMOJI_IN_REPLIES, ChatBehaviorConfig.PREMIUM_ITEM_EMOJI_IN_REPLIES, R.string.PremiumItemEmojiInReplies),
                    new ExpandableCheckGroup.ChildSpec(ID_PREMIUM_COLOR_IN_REPLIES, ChatBehaviorConfig.KEY_PREMIUM_ITEM_CUSTOM_COLOR_IN_REPLIES, ChatBehaviorConfig.PREMIUM_ITEM_CUSTOM_COLOR_IN_REPLIES, R.string.PremiumItemCustomColorInReplies),
                    new ExpandableCheckGroup.ChildSpec(ID_PREMIUM_WALLPAPER, ChatBehaviorConfig.KEY_PREMIUM_ITEM_CUSTOM_WALLPAPER, ChatBehaviorConfig.PREMIUM_ITEM_CUSTOM_WALLPAPER, R.string.PremiumItemCustomWallpaper),
                    new ExpandableCheckGroup.ChildSpec(ID_PREMIUM_VIDEO_AVATAR, ChatBehaviorConfig.KEY_PREMIUM_ITEM_VIDEO_AVATAR, ChatBehaviorConfig.PREMIUM_ITEM_VIDEO_AVATAR, R.string.PremiumItemVideoAvatar),
                    new ExpandableCheckGroup.ChildSpec(ID_PREMIUM_STAR_REACTIONS, ChatBehaviorConfig.KEY_PREMIUM_ITEM_STAR_IN_REACTIONS, ChatBehaviorConfig.PREMIUM_ITEM_STAR_IN_REACTIONS, R.string.PremiumItemStarInReactions),
                    new ExpandableCheckGroup.ChildSpec(ID_PREMIUM_STICKER_EFFECTS, ChatBehaviorConfig.KEY_PREMIUM_ITEM_STICKER_EFFECTS, ChatBehaviorConfig.PREMIUM_ITEM_STICKER_EFFECTS, R.string.PremiumItemStickerEffects),
                    new ExpandableCheckGroup.ChildSpec(ID_PREMIUM_BOOSTS, ChatBehaviorConfig.KEY_PREMIUM_ITEM_BOOSTS, ChatBehaviorConfig.PREMIUM_ITEM_BOOSTS, R.string.PremiumItemBoosts)
            ));

    private static final List<ExpandableCheckGroup.ChildSpec> DISABLE_SWIPE_CHILDREN =
            Collections.unmodifiableList(Arrays.asList(
                    new ExpandableCheckGroup.ChildSpec(ID_DISABLE_SWIPE_CHANNEL, MessageBehaviorConfig.KEY_DISABLE_SWIPE_TO_NEXT_CHANNEL, MessageBehaviorConfig.DISABLE_SWIPE_TO_NEXT_CHANNEL, R.string.ChannelsTab),
                    new ExpandableCheckGroup.ChildSpec(ID_DISABLE_SWIPE_TOPIC, MessageBehaviorConfig.KEY_DISABLE_SWIPE_TO_NEXT_TOPIC, MessageBehaviorConfig.DISABLE_SWIPE_TO_NEXT_TOPIC, R.string.Topics)
            ));

    private static final Set<String> PREMIUM_CHILD_KEYS;
    private static final Set<String> DISABLE_SWIPE_CHILD_KEYS;

    static {
        Set<String> prem = new HashSet<>();
        for (ExpandableCheckGroup.ChildSpec child : PREMIUM_CHILDREN) {
            prem.add(child.rowKey());
        }
        PREMIUM_CHILD_KEYS = Collections.unmodifiableSet(prem);

        Set<String> swipe = new HashSet<>();
        for (ExpandableCheckGroup.ChildSpec child : DISABLE_SWIPE_CHILDREN) {
            swipe.add(child.rowKey());
        }
        DISABLE_SWIPE_CHILD_KEYS = Collections.unmodifiableSet(swipe);
    }

    /**
     * Static search metadata preserving exact legacy {@code 10000 + defaultRowPosition} GUIDs
     * from {@code NekoChatSettingsActivity}'s default layout while assigning stable non-colliding
     * offsets ({@code >= 101}) to rows hidden under defaults.
     */
    public static final SettingsSearchIndex.ScreenDescriptor SEARCH_DESCRIPTOR =
            new SettingsSearchIndex.ScreenDescriptor(
                    SCREEN_KEY,
                    SettingsSearchIndex.aliases("chats", "c"),
                    BASE_GUID,
                    R.drawable.menu_chats,
                    R.string.Chat,
                    Arrays.asList(
                            // Sticker Size (default indices 1..4)
                            new SettingsSearchIndex.RowDescriptor(ROW_STICKER_SIZE, R.string.StickerSize, 1),
                            new SettingsSearchIndex.RowDescriptor(MessageBehaviorConfig.KEY_SHOW_TIME_HINT, R.string.ShowTimeHint, 2),
                            new SettingsSearchIndex.RowDescriptor(StickerDisplayConfig.KEY_HIDE_TIME_FOR_STICKER, R.string.HideTimeForSticker, 3),
                            new SettingsSearchIndex.RowDescriptor(MessageBehaviorConfig.KEY_MESSAGE_COLORED_BACKGROUND, R.string.MessageColoredBackground, 4),

                            // Chat (default indices 7..23 + conditional 101..102 + child 110..117)
                            new SettingsSearchIndex.RowDescriptor(ROW_EMOJI_SETS, R.string.EmojiSets, 7),
                            new SettingsSearchIndex.RowDescriptor(ROW_PREMIUM_ELEMENTS, R.string.PremiumElements, 8),
                            new SettingsSearchIndex.RowDescriptor(ChatBehaviorConfig.KEY_UNREAD_BADGE_ON_BACK_BUTTON, R.string.unreadBadgeOnBackButton, 9),
                            new SettingsSearchIndex.RowDescriptor(ChatBehaviorConfig.KEY_SEND_COMMENT_AFTER_FORWARD, R.string.SendCommentAfterForward, 10),
                            new SettingsSearchIndex.RowDescriptor(ChatBehaviorConfig.KEY_USE_CHAT_ATTACH_ENTER_MENU, R.string.UseChatAttachEnterMenu, 11),
                            new SettingsSearchIndex.RowDescriptor(ChatBehaviorConfig.KEY_FIX_LINK_PREVIEW, R.string.FixLinkPreview, 12),
                            new SettingsSearchIndex.RowDescriptor(ChatBehaviorConfig.KEY_DISABLE_LINK_PREVIEW_BY_DEFAULT, R.string.DisableLinkPreviewByDefault, 13),
                            new SettingsSearchIndex.RowDescriptor(ChatBehaviorConfig.KEY_DELETE_CHAT_FOR_BOTH_SIDES, R.string.DeleteChatForBothSides, 14),
                            new SettingsSearchIndex.RowDescriptor(ChatBehaviorConfig.KEY_SHOW_MESSAGE_ID, R.string.ShowMessageID, 15),
                            new SettingsSearchIndex.RowDescriptor(ChatBehaviorConfig.KEY_SHOW_SECONDS, R.string.showSeconds, 16),
                            new SettingsSearchIndex.RowDescriptor(MessageBehaviorConfig.KEY_USE_EDITED_ICON, R.string.UseEditedIcon, 17),
                            new SettingsSearchIndex.RowDescriptor(
                                    MessageBehaviorConfig.KEY_CUSTOM_EDITED_MESSAGE,
                                    R.string.CustomEditedMessage,
                                    101,
                                    () -> !MessageBehaviorConfig.USE_EDITED_ICON.get(),
                                    MessageBehaviorConfig.KEY_USE_EDITED_ICON
                            ),
                            new SettingsSearchIndex.RowDescriptor(ChatBehaviorConfig.KEY_DATE_OF_FORWARDED_MSG, R.string.DateOfForwardedMsg, 18),
                            new SettingsSearchIndex.RowDescriptor(ChatBehaviorConfig.KEY_SHOW_FULL_ABOUT, R.string.ShowFullAbout, 19),
                            new SettingsSearchIndex.RowDescriptor(ChatBehaviorConfig.KEY_DISABLE_TRENDING, R.string.DisableTrending, 20),
                            new SettingsSearchIndex.RowDescriptor(ChatBehaviorConfig.KEY_ZALGO_FILTER, R.string.ZalgoFilter, 21),
                            new SettingsSearchIndex.RowDescriptor(MessageBehaviorConfig.KEY_SHOW_ONLINE_STATUS, R.string.ShowOnlineStatus, 22),
                            new SettingsSearchIndex.RowDescriptor(MessageBehaviorConfig.KEY_LEFT_BOTTOM_BUTTON_ACTION, R.string.LeftBottomButtonAction, 23),
                            new SettingsSearchIndex.RowDescriptor(
                                    ChatBehaviorConfig.KEY_MARKDOWN_PARSER,
                                    R.string.MarkdownParser,
                                    102,
                                    () -> BuildVars.LOGS_ENABLED,
                                    MessageBehaviorConfig.KEY_LEFT_BOTTOM_BUTTON_ACTION
                            ),

                            // Double Tap (default indices 26..27)
                            new SettingsSearchIndex.RowDescriptor(ROW_DOUBLE_TAP_INCOMING, R.string.DoubleTapIncoming, 26),
                            new SettingsSearchIndex.RowDescriptor(ROW_DOUBLE_TAP_OUTGOING, R.string.DoubleTapOutgoing, 27),

                            // Camera (default indices 30..31)
                            new SettingsSearchIndex.RowDescriptor(MediaConfig.KEY_DISABLE_INSTANT_CAMERA, R.string.DisableInstantCamera, 30),
                            new SettingsSearchIndex.RowDescriptor(MediaConfig.KEY_CAMERA_IN_VIDEO_MESSAGES, R.string.CameraInVideoMessages, 31),

                            // Media (default indices 34..39 + Phase 6D screen-off video toggle 120)
                            new SettingsSearchIndex.RowDescriptor(MediaConfig.KEY_SHOW_SMALL_GIF, R.string.ShowSmallGIF, 34),
                            new SettingsSearchIndex.RowDescriptor(MediaConfig.KEY_TAKE_GIF_AS_VIDEO, R.string.TakeGIFasVideo, 35),
                            new SettingsSearchIndex.RowDescriptor(MediaConfig.KEY_AUTO_PAUSE_VIDEO, R.string.AutoPauseVideo, 36),
                            new SettingsSearchIndex.RowDescriptor(MediaConfig.KEY_KEEP_VIDEO_PLAYING_WHEN_SCREEN_OFF, R.string.KeepVideoPlayingWhenScreenOff, 120),
                            new SettingsSearchIndex.RowDescriptor(MediaConfig.KEY_DISABLE_PREVIEW_VIDEO_SOUND_SHORTCUT, R.string.DisablePreviewVideoSoundShortcut, 37),
                            new SettingsSearchIndex.RowDescriptor(MediaConfig.KEY_DONT_AUTO_PLAY_NEXT_VOICE, R.string.DontAutoPlayNextVoice, 38),
                            new SettingsSearchIndex.RowDescriptor(MediaConfig.KEY_SHOW_SPOILERS_DIRECTLY, R.string.showSpoilersDirectly, 39),

                            // Stickers (default indices 42..44)
                            new SettingsSearchIndex.RowDescriptor(StickerDisplayConfig.KEY_DONT_SEND_GREETING_STICKER, R.string.DontSendGreetingSticker, 42),
                            new SettingsSearchIndex.RowDescriptor(StickerDisplayConfig.KEY_HIDE_GROUP_STICKER, R.string.hideGroupSticker, 43),
                            new SettingsSearchIndex.RowDescriptor(StickerDisplayConfig.KEY_MAX_RECENT_STICKER_COUNT, R.string.maxRecentStickerCount, 44),

                            // Transcribe (default indices 47..49 + conditional 103)
                            new SettingsSearchIndex.RowDescriptor(ROW_TRANSCRIBE_PROVIDER, R.string.TranscribeProviderShort, 47),
                            new SettingsSearchIndex.RowDescriptor(ROW_CLOUDFLARE_CREDENTIALS, R.string.CloudflareCredentials, 48),
                            new SettingsSearchIndex.RowDescriptor(ROW_GEMINI_API_KEY, R.string.LlmProviderGeminiKey, 49),
                            new SettingsSearchIndex.RowDescriptor(
                                    ROW_OPENAI_CREDENTIALS,
                                    R.string.TranscribeProviderOpenAI,
                                    103,
                                    () -> TranscribeConfig.PROVIDER.get() == TranscribeConfig.TRANSCRIBE_OPENAI,
                                    ROW_TRANSCRIBE_PROVIDER
                            ),

                            // Menu & Buttons (default indices 52..57)
                            new SettingsSearchIndex.RowDescriptor(ROW_CHAT_MENU, R.string.ChatMenu, 52),
                            new SettingsSearchIndex.RowDescriptor(ROW_MESSAGE_MENU, R.string.MessageMenu, 53),
                            new SettingsSearchIndex.RowDescriptor(ROW_MEDIA_VIEWER_MENU, R.string.MediaViewerMenu, 54),
                            new SettingsSearchIndex.RowDescriptor(ROW_ACTION_BAR_BUTTONS, R.string.ActionBarButtons, 55),
                            new SettingsSearchIndex.RowDescriptor(ROW_DEFAULT_DELETE_MENU, R.string.DefaultDeleteMenu, 56),
                            new SettingsSearchIndex.RowDescriptor(ROW_TEXT_STYLE, R.string.TextStyle, 57),

                            // Interactions (default indices 60..70)
                            new SettingsSearchIndex.RowDescriptor(DialogAppearanceConfig.KEY_GROUPED_MESSAGE_MENU, R.string.GroupedMessageMenu, 60),
                            new SettingsSearchIndex.RowDescriptor(ChatInteractionConfig.KEY_HIDE_KEYBOARD_ON_CHAT_SCROLL, R.string.HideKeyboardOnChatScroll, 61),
                            new SettingsSearchIndex.RowDescriptor(ChatInteractionConfig.KEY_DISABLE_VIBRATION, R.string.DisableVibration, 62),
                            new SettingsSearchIndex.RowDescriptor(ChatInteractionConfig.KEY_DISABLE_MARKDOWN, R.string.DisableMarkdown, 63),
                            new SettingsSearchIndex.RowDescriptor(ChatInteractionConfig.KEY_DISABLE_PROXIMITY_EVENTS, R.string.DisableProximityEvents, 64),
                            new SettingsSearchIndex.RowDescriptor(ChatInteractionConfig.KEY_REMEMBER_ALL_BACK_MESSAGES, R.string.rememberAllBackMessages, 65),
                            new SettingsSearchIndex.RowDescriptor(ChatInteractionConfig.KEY_TYPE_MESSAGE_HINT_USE_GROUP_NAME, R.string.TypeMessageHintUseGroupName, 66),
                            new SettingsSearchIndex.RowDescriptor(ChatInteractionConfig.KEY_SHOW_SEND_AS_UNDER_MESSAGE_HINT, R.string.ShowSendAsUnderMessageHint, 67),
                            new SettingsSearchIndex.RowDescriptor(ChatInteractionConfig.KEY_SHOW_QUICK_REPLY_IN_BOT_COMMANDS, R.string.ShowQuickReplyInBotCommands, 68),
                            new SettingsSearchIndex.RowDescriptor(ChatInteractionConfig.KEY_HIDE_BOT_BUTTON_IN_INPUT_FIELD, R.string.HideBotButtonInInputField, 69),
                            new SettingsSearchIndex.RowDescriptor(ChatInteractionConfig.KEY_HIDE_REACTIONS, R.string.HideReactions, 70),

                            // Channels (default indices 73..76 + child 118..119)
                            new SettingsSearchIndex.RowDescriptor(ChatInteractionConfig.KEY_HIDE_SEND_AS_CHANNEL, R.string.hideSendAsChannel, 73),
                            new SettingsSearchIndex.RowDescriptor(ChatInteractionConfig.KEY_HIDE_SHARE_BUTTON_IN_CHANNEL, R.string.HideShareButtonInChannel, 74),
                            new SettingsSearchIndex.RowDescriptor(ChatInteractionConfig.KEY_DISABLE_CHANNEL_MUTE_BUTTON, R.string.DisableChannelMuteButton, 75),
                            new SettingsSearchIndex.RowDescriptor(ROW_DISABLE_SWIPE_TO_NEXT, R.string.DisableSwipeToNext, 76),

                            // Confirmations (default indices 79..83 + conditional 104)
                            new SettingsSearchIndex.RowDescriptor(
                                    ChatInteractionConfig.KEY_SKIP_OPEN_LINK_CONFIRM,
                                    R.string.SkipOpenLinkConfirm,
                                    79,
                                    ChatInteractionConfig::isSkipOpenLinkConfirmVisible,
                                    ChatInteractionConfig.KEY_CONFIRM_ALL_LINKS
                            ),
                            new SettingsSearchIndex.RowDescriptor(ChatInteractionConfig.KEY_ASK_BEFORE_CALLING, R.string.AskBeforeCalling, 80),
                            new SettingsSearchIndex.RowDescriptor(ChatInteractionConfig.KEY_REPEAT_CONFIRM, R.string.repeatConfirm, 81),
                            new SettingsSearchIndex.RowDescriptor(ChatInteractionConfig.KEY_DISABLE_CLICK_COMMAND_TO_SEND, R.string.DisableClickCommandToSend, 82),
                            new SettingsSearchIndex.RowDescriptor(
                                    ChatInteractionConfig.KEY_CONFIRM_AV_MESSAGE,
                                    R.string.ConfirmAVMessage,
                                    104,
                                    ChatInteractionConfig::isConfirmAVMessageVisible,
                                    ChatBehaviorConfig.KEY_USE_CHAT_ATTACH_ENTER_MENU
                            ),
                            new SettingsSearchIndex.RowDescriptor(ChatInteractionConfig.KEY_CONFIRM_ALL_LINKS, R.string.ConfirmAllLinks, 83),

                            // Hashtag Search (default indices 86..87)
                            new SettingsSearchIndex.RowDescriptor(ChatBehaviorConfig.KEY_SEARCH_HASHTAG_DEFAULT_PAGE_CHANNEL, R.string.SearchHashtagDefaultPageChannel, 86),
                            new SettingsSearchIndex.RowDescriptor(ChatBehaviorConfig.KEY_SEARCH_HASHTAG_DEFAULT_PAGE_CHAT, R.string.SearchHashtagDefaultPageChat, 87),

                            // Non-searchable expandable child deep-link descriptors (auto-expand parent)
                            new SettingsSearchIndex.RowDescriptor(ChatBehaviorConfig.KEY_PREMIUM_ITEM_EMOJI_STATUS, 0, 110, null, ROW_PREMIUM_ELEMENTS),
                            new SettingsSearchIndex.RowDescriptor(ChatBehaviorConfig.KEY_PREMIUM_ITEM_EMOJI_IN_REPLIES, 0, 111, null, ROW_PREMIUM_ELEMENTS),
                            new SettingsSearchIndex.RowDescriptor(ChatBehaviorConfig.KEY_PREMIUM_ITEM_CUSTOM_COLOR_IN_REPLIES, 0, 112, null, ROW_PREMIUM_ELEMENTS),
                            new SettingsSearchIndex.RowDescriptor(ChatBehaviorConfig.KEY_PREMIUM_ITEM_CUSTOM_WALLPAPER, 0, 113, null, ROW_PREMIUM_ELEMENTS),
                            new SettingsSearchIndex.RowDescriptor(ChatBehaviorConfig.KEY_PREMIUM_ITEM_VIDEO_AVATAR, 0, 114, null, ROW_PREMIUM_ELEMENTS),
                            new SettingsSearchIndex.RowDescriptor(ChatBehaviorConfig.KEY_PREMIUM_ITEM_STAR_IN_REACTIONS, 0, 115, null, ROW_PREMIUM_ELEMENTS),
                            new SettingsSearchIndex.RowDescriptor(ChatBehaviorConfig.KEY_PREMIUM_ITEM_STICKER_EFFECTS, 0, 116, null, ROW_PREMIUM_ELEMENTS),
                            new SettingsSearchIndex.RowDescriptor(ChatBehaviorConfig.KEY_PREMIUM_ITEM_BOOSTS, 0, 117, null, ROW_PREMIUM_ELEMENTS),
                            new SettingsSearchIndex.RowDescriptor(MessageBehaviorConfig.KEY_DISABLE_SWIPE_TO_NEXT_CHANNEL, 0, 118, null, ROW_DISABLE_SWIPE_TO_NEXT),
                            new SettingsSearchIndex.RowDescriptor(MessageBehaviorConfig.KEY_DISABLE_SWIPE_TO_NEXT_TOPIC, 0, 119, null, ROW_DISABLE_SWIPE_TO_NEXT)
                    ),
                    ChatSettingsActivity::new
            );

    private StickerSizeControlView stickerSizeControlView;
    private SimpleActionBarMenuItem resetMenuItem;
    private boolean premiumElementsExpanded = false;
    private boolean disableSwipeToNextExpanded = false;

    @Nullable
    public static String mapLegacyRowIndex(int legacyIndex) {
        return SEARCH_DESCRIPTOR.findRowKeyByGuidOffset(legacyIndex);
    }

    /**
     * Returns {@code true} if {@code rawKey} is a legacy non-negative numeric index using the same
     * strict ASCII unsigned integer parser as {@link BaseChiyoSettingsActivity}.
     */
    public static boolean isNumericLegacyIndex(@Nullable String rawKey) {
        return parseNonNegativeInt(rawKey) != null;
    }

    public static int indexOfLeftBottomAction(int actionId) {
        for (int i = 0; i < LEFT_BOTTOM_BUTTON_ACTION_IDS.length; i++) {
            if (LEFT_BOTTOM_BUTTON_ACTION_IDS[i] == actionId) {
                return i;
            }
        }
        return LEFT_BOTTOM_BUTTON_ACTION_IDS.length - 1;
    }

    public static int actionIdForLeftBottomIndex(int index) {
        if (index < 0 || index >= LEFT_BOTTOM_BUTTON_ACTION_IDS.length) {
            return ChatsHelper.LEFT_BUTTON_NOQUOTE;
        }
        return LEFT_BOTTOM_BUTTON_ACTION_IDS[index];
    }

    public static boolean isAllowedDoubleTapImport(@Nullable String rowKey, int actionId) {
        if (!DoubleTapAction.isValid(actionId)) {
            return false;
        }
        if (ROW_DOUBLE_TAP_INCOMING.equals(rowKey)) {
            return actionId != DoubleTapAction.EDIT;
        }
        return true;
    }

    @Override
    public boolean onFragmentCreate() {
        EmojiPackManager.getInstance().loadEmojisInfo(this);
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.emojiLoaded);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.emojiLoaded);
        if (stickerSizeControlView != null) {
            stickerSizeControlView.cleanup();
        }
        super.onFragmentDestroy();
    }

    @Override
    protected String getSettingsPrefix() {
        return SCREEN_KEY;
    }

    @Nullable
    @Override
    protected String resolveLegacyRowIndex(int legacyIndex) {
        return mapLegacyRowIndex(legacyIndex);
    }

    @Nullable
    @Override
    protected String resolveHiddenRowFallback(String rowKey) {
        SettingsSearchIndex.RowDescriptor descriptor = SEARCH_DESCRIPTOR.findRowByKey(rowKey);
        return descriptor != null ? descriptor.fallbackRowKey : null;
    }

    @Override
    protected CharSequence getTitle() {
        return getString(R.string.Chat);
    }

    @Override
    protected void onPrepareViews(Context context) {
        stickerSizeControlView = new StickerSizeControlView(context, this, this::updateResetMenuVisibility);
    }

    @Override
    protected void onViewCreated(Context context) {
        if (simpleActionBar != null) {
            SimpleActionBarMenu menu = simpleActionBar.createMenu();
            resetMenuItem = menu.addItem(0, R.drawable.ic_ab_other);
            resetMenuItem.setContentDescription(getString(R.string.AccDescrMoreOptions));
            resetMenuItem.addSubItem(MENU_RESET_STICKER_SIZE, R.drawable.msg_reset, getString(R.string.ResetStickerSize));
            updateResetMenuVisibility();
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        if (stickerSizeControlView != null) {
            stickerSizeControlView.updateColors();
            stickerSizeControlView.syncFromConfig();
        }
        updateResetMenuVisibility();
    }

    @Override
    protected void onActionBarItemClick(int id) {
        if (id == MENU_RESET_STICKER_SIZE) {
            StickerDisplayConfig.resetStickerSize();
            if (stickerSizeControlView != null) {
                stickerSizeControlView.syncFromConfig();
            }
            updateResetMenuVisibility();
        }
    }

    private void updateResetMenuVisibility() {
        if (resetMenuItem != null) {
            resetMenuItem.setVisibility(
                    StickerDisplayConfig.isDefaultStickerSize() ? View.GONE : View.VISIBLE);
        }
    }

    private void refreshStickerPreview() {
        if (stickerSizeControlView != null) {
            stickerSizeControlView.refreshPreview();
        }
    }

    private void expandParentIfNeeded(@Nullable String rawKey) {
        if (rawKey == null || rawKey.isEmpty()) {
            return;
        }
        boolean changed = false;
        if (PREMIUM_CHILD_KEYS.contains(rawKey) && !premiumElementsExpanded) {
            premiumElementsExpanded = true;
            changed = true;
        } else if (DISABLE_SWIPE_CHILD_KEYS.contains(rawKey) && !disableSwipeToNextExpanded) {
            disableSwipeToNextExpanded = true;
            changed = true;
        }
        if (changed) {
            updateItems(false);
        }
    }

    @Override
    public void scrollToRow(@Nullable String key, @Nullable Runnable unknown) {
        expandParentIfNeeded(key);
        super.scrollToRow(key, unknown);
    }

    public static boolean isAllowedChatSettingImport(
            @Nullable String rowKey,
            @Nullable ConfigKey<?> configKey,
            @Nullable Object parsedValue
    ) {
        return isAllowedChatSettingImport(
                rowKey,
                configKey,
                parsedValue,
                StickerDisplayConfig.MAX_ALLOWED_RECENT_STICKER_COUNT
        );
    }

    public static boolean isAllowedChatSettingImport(
            @Nullable String rowKey,
            @Nullable ConfigKey<?> configKey,
            @Nullable Object parsedValue,
            int serverMaxRecentStickersCount
    ) {
        if (rowKey == null || configKey == null || parsedValue == null) {
            return false;
        }
        // DefaultDeleteMenu controls four high-impact destructive checkboxes (ban, report spam,
        // delete all, common groups) via an opaque bitmask: keep it an action-only row and never
        // allow raw deep-link value imports to mutate it.
        if (ROW_DEFAULT_DELETE_MENU.equals(rowKey)
                || DeleteMenuDefaults.DEFAULT_DELETE_MENU.equals(configKey)) {
            return false;
        }
        if (ROW_DOUBLE_TAP_INCOMING.equals(rowKey) && parsedValue instanceof Integer actionId) {
            return isAllowedDoubleTapImport(rowKey, actionId);
        }
        if (StickerDisplayConfig.KEY_MAX_RECENT_STICKER_COUNT.equals(rowKey)
                && parsedValue instanceof Integer count) {
            return StickerDisplayConfig.getAvailableRecentStickerCounts(serverMaxRecentStickersCount)
                    .contains(count);
        }
        return true;
    }

    @Override
    protected boolean allowLegacyNumericImport() {
        return false;
    }

    @Override
    public void importToRow(@Nullable String key, @Nullable String value, @Nullable Runnable unknown) {
        // Only explicitly registered stable string rowKeys may enter config import on ChatSettings;
        // numeric or unrecognized keys navigate only and never overwrite an unrelated setting value.
        String importKey = resolveImportRowKey(key, false, null, SEARCH_DESCRIPTOR::hasRowKey);
        if (importKey == null) {
            scrollToRow(key, unknown);
            return;
        }
        expandParentIfNeeded(importKey);
        super.importToRow(importKey, value, unknown);
    }

    @Override
    protected boolean canImportConfig(String rowKey, ConfigKey<?> configKey, Object parsedValue) {
        int serverMaxRecent = getMessagesController().maxRecentStickersCount;
        if (!isAllowedChatSettingImport(rowKey, configKey, parsedValue, serverMaxRecent)) {
            return false;
        }
        return super.canImportConfig(rowKey, configKey, parsedValue);
    }

    @Override
    protected void onConfigImported(String rowKey, Object value) {
        if (ChatInteractionConfig.KEY_DISABLE_PROXIMITY_EVENTS.equals(rowKey)) {
            MediaController.getInstance().recreateProximityWakeLock();
        } else if (ChatBehaviorConfig.KEY_SHOW_SECONDS.equals(rowKey)) {
            showRestartBulletin();
        } else if (ROW_TRANSCRIBE_PROVIDER.equals(rowKey)) {
            TranscribeConfig.bumpConfigEpoch();
            TranscribeClient.cancelAll();
        } else if (ROW_STICKER_SIZE.equals(rowKey)) {
            if (stickerSizeControlView != null) {
                stickerSizeControlView.syncFromConfig();
            }
            updateResetMenuVisibility();
        } else if (StickerDisplayConfig.KEY_HIDE_TIME_FOR_STICKER.equals(rowKey)
                || MessageBehaviorConfig.KEY_MESSAGE_COLORED_BACKGROUND.equals(rowKey)
                || ChatBehaviorConfig.KEY_PREMIUM_ITEM_EMOJI_IN_REPLIES.equals(rowKey)
                || ChatBehaviorConfig.KEY_PREMIUM_ITEM_CUSTOM_COLOR_IN_REPLIES.equals(rowKey)) {
            refreshStickerPreview();
        }
    }

    @Override
    protected void buildItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        // 1. Sticker Size
        items.add(SettingsItems.header(getString(R.string.StickerSize)));
        if (stickerSizeControlView != null) {
            addRow(items, SettingsItems.custom(ID_STICKER_SIZE, stickerSizeControlView),
                    ROW_STICKER_SIZE, StickerDisplayConfig.STICKER_SIZE);
        }
        addRow(items, SettingsItems.toggle(ID_SHOW_TIME_HINT, getString(R.string.ShowTimeHint),
                        MessageBehaviorConfig.SHOW_TIME_HINT.get()),
                MessageBehaviorConfig.KEY_SHOW_TIME_HINT, MessageBehaviorConfig.SHOW_TIME_HINT);
        addRow(items, SettingsItems.toggle(ID_HIDE_TIME_FOR_STICKER, getString(R.string.HideTimeForSticker),
                        StickerDisplayConfig.HIDE_TIME_FOR_STICKER.get()),
                StickerDisplayConfig.KEY_HIDE_TIME_FOR_STICKER, StickerDisplayConfig.HIDE_TIME_FOR_STICKER);
        addRow(items, SettingsItems.toggle(ID_MESSAGE_COLORED_BG, getString(R.string.MessageColoredBackground),
                        MessageBehaviorConfig.MESSAGE_COLORED_BACKGROUND.get()),
                MessageBehaviorConfig.KEY_MESSAGE_COLORED_BACKGROUND, MessageBehaviorConfig.MESSAGE_COLORED_BACKGROUND);
        items.add(SettingsItems.shadow(null));

        // 2. Chat
        items.add(SettingsItems.header(getString(R.string.Chat)));
        addRow(items, EmojiSetCell.SummaryFactory.of(ID_EMOJI_SETS,
                        EmojiPackManager.getInstance().getCurrentEmojiPackInfo()),
                ROW_EMOJI_SETS, null);
        addRow(items, ExpandableCheckGroup.buildHeaderItem(
                        ID_PREMIUM_ELEMENTS,
                        getString(R.string.PremiumElements),
                        PREMIUM_CHILDREN,
                        premiumElementsExpanded,
                        () -> {
                            refreshStickerPreview();
                            updateItems(true);
                        }),
                ROW_PREMIUM_ELEMENTS, null);
        if (premiumElementsExpanded) {
            for (ExpandableCheckGroup.ChildSpec child : PREMIUM_CHILDREN) {
                addRow(items, ExpandableCheckGroup.buildChildItem(child, getString(child.titleResId())),
                        child.rowKey(), child.key());
            }
        }
        addRow(items, SettingsItems.toggle(ID_UNREAD_BADGE_BACK, getString(R.string.unreadBadgeOnBackButton),
                        ChatBehaviorConfig.UNREAD_BADGE_ON_BACK_BUTTON.get()),
                ChatBehaviorConfig.KEY_UNREAD_BADGE_ON_BACK_BUTTON, ChatBehaviorConfig.UNREAD_BADGE_ON_BACK_BUTTON);
        addRow(items, SettingsItems.toggle(ID_SEND_COMMENT_FORWARD, getString(R.string.SendCommentAfterForward),
                        ChatBehaviorConfig.SEND_COMMENT_AFTER_FORWARD.get()),
                ChatBehaviorConfig.KEY_SEND_COMMENT_AFTER_FORWARD, ChatBehaviorConfig.SEND_COMMENT_AFTER_FORWARD);
        addRow(items, SettingsItems.toggleWithSubtitle(ID_USE_CHAT_ATTACH_MENU,
                        getString(R.string.UseChatAttachEnterMenu), getString(R.string.UseChatAttachEnterMenuNotice),
                        ChatBehaviorConfig.USE_CHAT_ATTACH_ENTER_MENU.get()),
                ChatBehaviorConfig.KEY_USE_CHAT_ATTACH_ENTER_MENU, ChatBehaviorConfig.USE_CHAT_ATTACH_ENTER_MENU);
        addRow(items, SettingsItems.toggleWithSubtitle(ID_FIX_LINK_PREVIEW,
                        getString(R.string.FixLinkPreview), "x.com -> fixupx.com",
                        ChatBehaviorConfig.FIX_LINK_PREVIEW.get()),
                ChatBehaviorConfig.KEY_FIX_LINK_PREVIEW, ChatBehaviorConfig.FIX_LINK_PREVIEW);
        addRow(items, SettingsItems.toggle(ID_DISABLE_LINK_PREVIEW, getString(R.string.DisableLinkPreviewByDefault),
                        ChatBehaviorConfig.DISABLE_LINK_PREVIEW_BY_DEFAULT.get()),
                ChatBehaviorConfig.KEY_DISABLE_LINK_PREVIEW_BY_DEFAULT, ChatBehaviorConfig.DISABLE_LINK_PREVIEW_BY_DEFAULT);
        addRow(items, SettingsItems.toggle(ID_DELETE_CHAT_BOTH_SIDES, getString(R.string.DeleteChatForBothSides),
                        ChatBehaviorConfig.DELETE_CHAT_FOR_BOTH_SIDES.get()),
                ChatBehaviorConfig.KEY_DELETE_CHAT_FOR_BOTH_SIDES, ChatBehaviorConfig.DELETE_CHAT_FOR_BOTH_SIDES);
        addRow(items, SettingsItems.toggle(ID_SHOW_MESSAGE_ID, getString(R.string.ShowMessageID),
                        ChatBehaviorConfig.SHOW_MESSAGE_ID.get()),
                ChatBehaviorConfig.KEY_SHOW_MESSAGE_ID, ChatBehaviorConfig.SHOW_MESSAGE_ID);
        addRow(items, SettingsItems.toggle(ID_SHOW_SECONDS, getString(R.string.showSeconds),
                        ChatBehaviorConfig.SHOW_SECONDS.get()),
                ChatBehaviorConfig.KEY_SHOW_SECONDS, ChatBehaviorConfig.SHOW_SECONDS);
        addRow(items, SettingsItems.toggle(ID_USE_EDITED_ICON, getString(R.string.UseEditedIcon),
                        MessageBehaviorConfig.USE_EDITED_ICON.get()),
                MessageBehaviorConfig.KEY_USE_EDITED_ICON, MessageBehaviorConfig.USE_EDITED_ICON);
        if (!MessageBehaviorConfig.USE_EDITED_ICON.get()) {
            addRow(items, SettingsItems.textValue(ID_CUSTOM_EDITED_MESSAGE, getString(R.string.CustomEditedMessage),
                            MessageBehaviorConfig.CUSTOM_EDITED_MESSAGE.get()),
                    MessageBehaviorConfig.KEY_CUSTOM_EDITED_MESSAGE, MessageBehaviorConfig.CUSTOM_EDITED_MESSAGE);
        }
        addRow(items, SettingsItems.toggle(ID_DATE_OF_FORWARDED, getString(R.string.DateOfForwardedMsg),
                        ChatBehaviorConfig.DATE_OF_FORWARDED_MSG.get()),
                ChatBehaviorConfig.KEY_DATE_OF_FORWARDED_MSG, ChatBehaviorConfig.DATE_OF_FORWARDED_MSG);
        addRow(items, SettingsItems.toggle(ID_SHOW_FULL_ABOUT, getString(R.string.ShowFullAbout),
                        ChatBehaviorConfig.SHOW_FULL_ABOUT.get()),
                ChatBehaviorConfig.KEY_SHOW_FULL_ABOUT, ChatBehaviorConfig.SHOW_FULL_ABOUT);
        addRow(items, SettingsItems.toggle(ID_DISABLE_TRENDING, getString(R.string.DisableTrending),
                        ChatBehaviorConfig.DISABLE_TRENDING.get()),
                ChatBehaviorConfig.KEY_DISABLE_TRENDING, ChatBehaviorConfig.DISABLE_TRENDING);
        addRow(items, SettingsItems.toggleWithSubtitle(ID_ZALGO_FILTER,
                        getString(R.string.ZalgoFilter), getString(R.string.ZalgoFilterNotice),
                        ChatBehaviorConfig.ZALGO_FILTER.get()),
                ChatBehaviorConfig.KEY_ZALGO_FILTER, ChatBehaviorConfig.ZALGO_FILTER);
        addRow(items, SettingsItems.toggleWithSubtitle(ID_SHOW_ONLINE_STATUS,
                        getString(R.string.ShowOnlineStatus), getString(R.string.ShowOnlineStatusNotice),
                        MessageBehaviorConfig.SHOW_ONLINE_STATUS.get()),
                MessageBehaviorConfig.KEY_SHOW_ONLINE_STATUS, MessageBehaviorConfig.SHOW_ONLINE_STATUS);
        addRow(items, SettingsItems.select(ID_LEFT_BOTTOM_BUTTON, getString(R.string.LeftBottomButtonAction),
                        leftBottomButtonLabels()[indexOfLeftBottomAction(MessageBehaviorConfig.LEFT_BOTTOM_BUTTON_ACTION.get())]),
                MessageBehaviorConfig.KEY_LEFT_BOTTOM_BUTTON_ACTION, MessageBehaviorConfig.LEFT_BOTTOM_BUTTON_ACTION);
        if (BuildVars.LOGS_ENABLED) {
            addRow(items, SettingsItems.select(ID_MARKDOWN_PARSER, getString(R.string.MarkdownParser),
                            labelAt(markdownParserLabels(), ChatBehaviorConfig.MARKDOWN_PARSER.get())),
                    ChatBehaviorConfig.KEY_MARKDOWN_PARSER, ChatBehaviorConfig.MARKDOWN_PARSER);
        }
        items.add(SettingsItems.shadow(null));

        // 3. Double Tap
        items.add(SettingsItems.header(getString(R.string.DoubleTapAction)));
        addRow(items, SettingsItems.select(ID_DOUBLE_TAP_INCOMING, getString(R.string.DoubleTapIncoming),
                        DoubleTapAction.getActionLabel(GestureConfig.DOUBLE_TAP_ACTION.get())),
                ROW_DOUBLE_TAP_INCOMING, GestureConfig.DOUBLE_TAP_ACTION);
        addRow(items, SettingsItems.select(ID_DOUBLE_TAP_OUTGOING, getString(R.string.DoubleTapOutgoing),
                        DoubleTapAction.getActionLabel(GestureConfig.DOUBLE_TAP_ACTION_OUT.get())),
                ROW_DOUBLE_TAP_OUTGOING, GestureConfig.DOUBLE_TAP_ACTION_OUT);
        items.add(SettingsItems.shadow(null));

        // 4. Camera
        items.add(SettingsItems.header(getString(R.string.CameraSettings)));
        addRow(items, SettingsItems.toggle(ID_DISABLE_INSTANT_CAMERA, getString(R.string.DisableInstantCamera),
                        MediaConfig.DISABLE_INSTANT_CAMERA.get()),
                MediaConfig.KEY_DISABLE_INSTANT_CAMERA, MediaConfig.DISABLE_INSTANT_CAMERA);
        addRow(items, SettingsItems.select(ID_CAMERA_IN_VIDEO_MESSAGES, getString(R.string.CameraInVideoMessages),
                        labelAt(cameraInVideoLabels(), MediaConfig.CAMERA_IN_VIDEO_MESSAGES.get())),
                MediaConfig.KEY_CAMERA_IN_VIDEO_MESSAGES, MediaConfig.CAMERA_IN_VIDEO_MESSAGES);
        items.add(SettingsItems.shadow(null));

        // 5. Media
        items.add(SettingsItems.header(getString(R.string.MediaSettings)));
        addRow(items, SettingsItems.toggle(ID_SHOW_SMALL_GIF, getString(R.string.ShowSmallGIF),
                        MediaConfig.SHOW_SMALL_GIF.get()),
                MediaConfig.KEY_SHOW_SMALL_GIF, MediaConfig.SHOW_SMALL_GIF);
        addRow(items, SettingsItems.toggle(ID_TAKE_GIF_AS_VIDEO, getString(R.string.TakeGIFasVideo),
                        MediaConfig.TAKE_GIF_AS_VIDEO.get()),
                MediaConfig.KEY_TAKE_GIF_AS_VIDEO, MediaConfig.TAKE_GIF_AS_VIDEO);
        addRow(items, SettingsItems.toggleWithSubtitle(ID_AUTO_PAUSE_VIDEO,
                        getString(R.string.AutoPauseVideo), getString(R.string.AutoPauseVideoAbout),
                        MediaConfig.AUTO_PAUSE_VIDEO.get()),
                MediaConfig.KEY_AUTO_PAUSE_VIDEO, MediaConfig.AUTO_PAUSE_VIDEO);
        addRow(items, SettingsItems.toggleWithSubtitle(ID_KEEP_VIDEO_PLAYING_WHEN_SCREEN_OFF,
                        getString(R.string.KeepVideoPlayingWhenScreenOff),
                        MediaConfig.AUTO_PAUSE_VIDEO.get()
                                ? getString(R.string.KeepVideoPlayingWhenScreenOffOverridden)
                                : getString(R.string.KeepVideoPlayingWhenScreenOffAbout),
                        MediaConfig.KEEP_VIDEO_PLAYING_WHEN_SCREEN_OFF.get()),
                MediaConfig.KEY_KEEP_VIDEO_PLAYING_WHEN_SCREEN_OFF, MediaConfig.KEEP_VIDEO_PLAYING_WHEN_SCREEN_OFF);
        addRow(items, SettingsItems.toggleWithSubtitle(ID_DISABLE_PREVIEW_SOUND,
                        getString(R.string.DisablePreviewVideoSoundShortcut),
                        getString(R.string.DisablePreviewVideoSoundShortcutNotice),
                        MediaConfig.DISABLE_PREVIEW_VIDEO_SOUND_SHORTCUT.get()),
                MediaConfig.KEY_DISABLE_PREVIEW_VIDEO_SOUND_SHORTCUT, MediaConfig.DISABLE_PREVIEW_VIDEO_SOUND_SHORTCUT);
        addRow(items, SettingsItems.toggle(ID_DONT_AUTO_PLAY_VOICE, getString(R.string.DontAutoPlayNextVoice),
                        MediaConfig.DONT_AUTO_PLAY_NEXT_VOICE.get()),
                MediaConfig.KEY_DONT_AUTO_PLAY_NEXT_VOICE, MediaConfig.DONT_AUTO_PLAY_NEXT_VOICE);
        addRow(items, SettingsItems.toggle(ID_SHOW_SPOILERS_DIRECTLY, getString(R.string.showSpoilersDirectly),
                        MediaConfig.SHOW_SPOILERS_DIRECTLY.get()),
                MediaConfig.KEY_SHOW_SPOILERS_DIRECTLY, MediaConfig.SHOW_SPOILERS_DIRECTLY);
        items.add(SettingsItems.shadow(null));

        // 6. Stickers
        items.add(SettingsItems.header(getString(R.string.StickerSettings)));
        addRow(items, SettingsItems.toggle(ID_DONT_SEND_GREETING_STICKER, getString(R.string.DontSendGreetingSticker),
                        StickerDisplayConfig.DONT_SEND_GREETING_STICKER.get()),
                StickerDisplayConfig.KEY_DONT_SEND_GREETING_STICKER, StickerDisplayConfig.DONT_SEND_GREETING_STICKER);
        addRow(items, SettingsItems.toggle(ID_HIDE_GROUP_STICKER, getString(R.string.hideGroupSticker),
                        StickerDisplayConfig.HIDE_GROUP_STICKER.get()),
                StickerDisplayConfig.KEY_HIDE_GROUP_STICKER, StickerDisplayConfig.HIDE_GROUP_STICKER);
        addRow(items, SettingsItems.select(ID_MAX_RECENT_STICKER_COUNT, getString(R.string.maxRecentStickerCount),
                        String.valueOf(StickerDisplayConfig.MAX_RECENT_STICKER_COUNT.get())),
                StickerDisplayConfig.KEY_MAX_RECENT_STICKER_COUNT, StickerDisplayConfig.MAX_RECENT_STICKER_COUNT);
        items.add(SettingsItems.shadow(null));

        // 7. Voice-to-Text (Transcribe) — credential rows intentionally pass configKey=null
        items.add(SettingsItems.header(getString(R.string.PremiumPreviewVoiceToText)));
        addRow(items, SettingsItems.select(ID_TRANSCRIBE_PROVIDER, getString(R.string.TranscribeProviderShort),
                        labelAt(transcribeProviderLabels(), TranscribeConfig.PROVIDER.get())),
                ROW_TRANSCRIBE_PROVIDER, TranscribeConfig.PROVIDER);
        addRow(items, SettingsItems.textValue(ID_TRANSCRIBE_CF_CREDS, getString(R.string.CloudflareCredentials), ""),
                ROW_CLOUDFLARE_CREDENTIALS, null);
        addRow(items, SettingsItems.textValue(ID_TRANSCRIBE_GEMINI_KEY, getString(R.string.LlmProviderGeminiKey), ""),
                ROW_GEMINI_API_KEY, null);
        if (TranscribeConfig.PROVIDER.get() == TranscribeConfig.TRANSCRIBE_OPENAI) {
            addRow(items, SettingsItems.textValue(ID_TRANSCRIBE_OPENAI_CREDS, getString(R.string.TranscribeProviderOpenAI), ""),
                    ROW_OPENAI_CREDENTIALS, null);
        }
        items.add(SettingsItems.shadow(null));

        // 8. Menu & Buttons
        items.add(SettingsItems.header(getString(R.string.MenuAndButtons)));
        addRow(items, SettingsItems.action(ID_CHAT_MENU, R.drawable.menu_chats, getString(R.string.ChatMenu)),
                ROW_CHAT_MENU, null);
        addRow(items, SettingsItems.action(ID_MESSAGE_MENU, R.drawable.msg_list, getString(R.string.MessageMenu)),
                ROW_MESSAGE_MENU, null);
        addRow(items, SettingsItems.action(ID_MEDIA_VIEWER_MENU, R.drawable.msg_photos, getString(R.string.MediaViewerMenu)),
                ROW_MEDIA_VIEWER_MENU, null);
        addRow(items, SettingsItems.action(ID_ACTION_BAR_BUTTONS, R.drawable.msg_media, getString(R.string.ActionBarButtons)),
                ROW_ACTION_BAR_BUTTONS, null);
        addRow(items, SettingsItems.action(ID_DEFAULT_DELETE_MENU, R.drawable.msg_admins, getString(R.string.DefaultDeleteMenu)),
                ROW_DEFAULT_DELETE_MENU, null);
        addRow(items, SettingsItems.action(ID_TEXT_STYLE, R.drawable.msg_photo_text_framed3, getString(R.string.TextStyle)),
                ROW_TEXT_STYLE, null);
        items.add(SettingsItems.shadow(null));

        // 9. Interactions
        items.add(SettingsItems.header(getString(R.string.InteractionSettings)));
        addRow(items, SettingsItems.toggleWithSubtitle(ID_GROUPED_MESSAGE_MENU,
                        getString(R.string.GroupedMessageMenu), getString(R.string.GroupedMessageMenuNotice),
                        DialogAppearanceConfig.GROUPED_MESSAGE_MENU.get()),
                DialogAppearanceConfig.KEY_GROUPED_MESSAGE_MENU, DialogAppearanceConfig.GROUPED_MESSAGE_MENU);
        addRow(items, SettingsItems.toggle(ID_HIDE_KEYBOARD_SCROLL, getString(R.string.HideKeyboardOnChatScroll),
                        ChatInteractionConfig.HIDE_KEYBOARD_ON_CHAT_SCROLL.get()),
                ChatInteractionConfig.KEY_HIDE_KEYBOARD_ON_CHAT_SCROLL, ChatInteractionConfig.HIDE_KEYBOARD_ON_CHAT_SCROLL);
        addRow(items, SettingsItems.toggle(ID_DISABLE_VIBRATION, getString(R.string.DisableVibration),
                        ChatInteractionConfig.DISABLE_VIBRATION.get()),
                ChatInteractionConfig.KEY_DISABLE_VIBRATION, ChatInteractionConfig.DISABLE_VIBRATION);
        addRow(items, SettingsItems.toggle(ID_DISABLE_MARKDOWN, getString(R.string.DisableMarkdown),
                        ChatInteractionConfig.DISABLE_MARKDOWN.get()),
                ChatInteractionConfig.KEY_DISABLE_MARKDOWN, ChatInteractionConfig.DISABLE_MARKDOWN);
        addRow(items, SettingsItems.toggle(ID_DISABLE_PROXIMITY, getString(R.string.DisableProximityEvents),
                        ChatInteractionConfig.DISABLE_PROXIMITY_EVENTS.get()),
                ChatInteractionConfig.KEY_DISABLE_PROXIMITY_EVENTS, ChatInteractionConfig.DISABLE_PROXIMITY_EVENTS);
        addRow(items, SettingsItems.toggle(ID_REMEMBER_BACK_MESSAGES, getString(R.string.rememberAllBackMessages),
                        ChatInteractionConfig.REMEMBER_ALL_BACK_MESSAGES.get()),
                ChatInteractionConfig.KEY_REMEMBER_ALL_BACK_MESSAGES, ChatInteractionConfig.REMEMBER_ALL_BACK_MESSAGES);
        addRow(items, SettingsItems.toggle(ID_HINT_USE_GROUP_NAME, getString(R.string.TypeMessageHintUseGroupName),
                        ChatInteractionConfig.TYPE_MESSAGE_HINT_USE_GROUP_NAME.get()),
                ChatInteractionConfig.KEY_TYPE_MESSAGE_HINT_USE_GROUP_NAME, ChatInteractionConfig.TYPE_MESSAGE_HINT_USE_GROUP_NAME);
        addRow(items, SettingsItems.toggle(ID_SHOW_SEND_AS_HINT, getString(R.string.ShowSendAsUnderMessageHint),
                        ChatInteractionConfig.SHOW_SEND_AS_UNDER_MESSAGE_HINT.get()),
                ChatInteractionConfig.KEY_SHOW_SEND_AS_UNDER_MESSAGE_HINT, ChatInteractionConfig.SHOW_SEND_AS_UNDER_MESSAGE_HINT);
        addRow(items, SettingsItems.toggle(ID_SHOW_QUICK_REPLY_BOT, getString(R.string.ShowQuickReplyInBotCommands),
                        ChatInteractionConfig.SHOW_QUICK_REPLY_IN_BOT_COMMANDS.get()),
                ChatInteractionConfig.KEY_SHOW_QUICK_REPLY_IN_BOT_COMMANDS, ChatInteractionConfig.SHOW_QUICK_REPLY_IN_BOT_COMMANDS);
        addRow(items, SettingsItems.toggle(ID_HIDE_BOT_BUTTON_INPUT, getString(R.string.HideBotButtonInInputField),
                        ChatInteractionConfig.HIDE_BOT_BUTTON_IN_INPUT_FIELD.get()),
                ChatInteractionConfig.KEY_HIDE_BOT_BUTTON_IN_INPUT_FIELD, ChatInteractionConfig.HIDE_BOT_BUTTON_IN_INPUT_FIELD);
        addRow(items, SettingsItems.toggle(ID_HIDE_REACTIONS, getString(R.string.HideReactions),
                        ChatInteractionConfig.HIDE_REACTIONS.get()),
                ChatInteractionConfig.KEY_HIDE_REACTIONS, ChatInteractionConfig.HIDE_REACTIONS);
        items.add(SettingsItems.shadow(null));

        // 10. Channels
        items.add(SettingsItems.header(getString(R.string.ChannelsTab)));
        addRow(items, SettingsItems.toggle(ID_HIDE_SEND_AS_CHANNEL, getString(R.string.hideSendAsChannel),
                        ChatInteractionConfig.HIDE_SEND_AS_CHANNEL.get()),
                ChatInteractionConfig.KEY_HIDE_SEND_AS_CHANNEL, ChatInteractionConfig.HIDE_SEND_AS_CHANNEL);
        addRow(items, SettingsItems.toggle(ID_HIDE_SHARE_CHANNEL, getString(R.string.HideShareButtonInChannel),
                        ChatInteractionConfig.HIDE_SHARE_BUTTON_IN_CHANNEL.get()),
                ChatInteractionConfig.KEY_HIDE_SHARE_BUTTON_IN_CHANNEL, ChatInteractionConfig.HIDE_SHARE_BUTTON_IN_CHANNEL);
        addRow(items, SettingsItems.toggle(ID_DISABLE_CHANNEL_MUTE, getString(R.string.DisableChannelMuteButton),
                        ChatInteractionConfig.DISABLE_CHANNEL_MUTE_BUTTON.get()),
                ChatInteractionConfig.KEY_DISABLE_CHANNEL_MUTE_BUTTON, ChatInteractionConfig.DISABLE_CHANNEL_MUTE_BUTTON);
        addRow(items, ExpandableCheckGroup.buildHeaderItem(
                        ID_DISABLE_SWIPE_TO_NEXT,
                        getString(R.string.DisableSwipeToNext),
                        DISABLE_SWIPE_CHILDREN,
                        disableSwipeToNextExpanded,
                        () -> updateItems(true)),
                ROW_DISABLE_SWIPE_TO_NEXT, null);
        if (disableSwipeToNextExpanded) {
            for (ExpandableCheckGroup.ChildSpec child : DISABLE_SWIPE_CHILDREN) {
                addRow(items, ExpandableCheckGroup.buildChildItem(child, getString(child.titleResId())),
                        child.rowKey(), child.key());
            }
        }
        items.add(SettingsItems.shadow(null));

        // 11. Confirmations
        items.add(SettingsItems.header(getString(R.string.ConfirmSettings)));
        if (ChatInteractionConfig.isSkipOpenLinkConfirmVisible()) {
            addRow(items, SettingsItems.toggle(ID_SKIP_OPEN_LINK_CONFIRM, getString(R.string.SkipOpenLinkConfirm),
                            ChatInteractionConfig.SKIP_OPEN_LINK_CONFIRM.get()),
                    ChatInteractionConfig.KEY_SKIP_OPEN_LINK_CONFIRM, ChatInteractionConfig.SKIP_OPEN_LINK_CONFIRM);
        }
        addRow(items, SettingsItems.toggle(ID_ASK_BEFORE_CALLING, getString(R.string.AskBeforeCalling),
                        ChatInteractionConfig.ASK_BEFORE_CALLING.get()),
                ChatInteractionConfig.KEY_ASK_BEFORE_CALLING, ChatInteractionConfig.ASK_BEFORE_CALLING);
        addRow(items, SettingsItems.toggle(ID_REPEAT_CONFIRM, getString(R.string.repeatConfirm),
                        ChatInteractionConfig.REPEAT_CONFIRM.get()),
                ChatInteractionConfig.KEY_REPEAT_CONFIRM, ChatInteractionConfig.REPEAT_CONFIRM);
        addRow(items, SettingsItems.toggle(ID_DISABLE_CLICK_COMMAND, getString(R.string.DisableClickCommandToSend),
                        ChatInteractionConfig.DISABLE_CLICK_COMMAND_TO_SEND.get()),
                ChatInteractionConfig.KEY_DISABLE_CLICK_COMMAND_TO_SEND, ChatInteractionConfig.DISABLE_CLICK_COMMAND_TO_SEND);
        if (ChatInteractionConfig.isConfirmAVMessageVisible()) {
            addRow(items, SettingsItems.toggle(ID_CONFIRM_AV_MESSAGE, getString(R.string.ConfirmAVMessage),
                            ChatInteractionConfig.CONFIRM_AV_MESSAGE.get()),
                    ChatInteractionConfig.KEY_CONFIRM_AV_MESSAGE, ChatInteractionConfig.CONFIRM_AV_MESSAGE);
        }
        addRow(items, SettingsItems.toggleWithSubtitle(ID_CONFIRM_ALL_LINKS,
                        getString(R.string.ConfirmAllLinks), getString(R.string.ConfirmAllLinksDescription),
                        ChatInteractionConfig.CONFIRM_ALL_LINKS.get()),
                ChatInteractionConfig.KEY_CONFIRM_ALL_LINKS, ChatInteractionConfig.CONFIRM_ALL_LINKS);
        items.add(SettingsItems.shadow(null));

        // 12. Hashtag Search
        items.add(SettingsItems.header(getString(R.string.SavedTagSearchHint)));
        addRow(items, SettingsItems.select(ID_SEARCH_HASHTAG_CHANNEL, getString(R.string.SearchHashtagDefaultPageChannel),
                        labelAt(searchHashtagLabels(), ChatBehaviorConfig.SEARCH_HASHTAG_DEFAULT_PAGE_CHANNEL.get())),
                ChatBehaviorConfig.KEY_SEARCH_HASHTAG_DEFAULT_PAGE_CHANNEL, ChatBehaviorConfig.SEARCH_HASHTAG_DEFAULT_PAGE_CHANNEL);
        addRow(items, SettingsItems.select(ID_SEARCH_HASHTAG_CHAT, getString(R.string.SearchHashtagDefaultPageChat),
                        labelAt(searchHashtagLabels(), ChatBehaviorConfig.SEARCH_HASHTAG_DEFAULT_PAGE_CHAT.get())),
                ChatBehaviorConfig.KEY_SEARCH_HASHTAG_DEFAULT_PAGE_CHAT, ChatBehaviorConfig.SEARCH_HASHTAG_DEFAULT_PAGE_CHAT);
        items.add(SettingsItems.shadow(null));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item == null) {
            return;
        }
        switch (item.id) {
            // Sticker Size
            case ID_SHOW_TIME_HINT:
                MessageBehaviorConfig.SHOW_TIME_HINT.toggle();
                updateItems(true);
                break;
            case ID_HIDE_TIME_FOR_STICKER:
                StickerDisplayConfig.HIDE_TIME_FOR_STICKER.toggle();
                refreshStickerPreview();
                updateItems(true);
                break;
            case ID_MESSAGE_COLORED_BG:
                MessageBehaviorConfig.MESSAGE_COLORED_BACKGROUND.toggle();
                refreshStickerPreview();
                updateItems(true);
                break;

            // Chat
            case ID_EMOJI_SETS:
                presentFragment(new EmojiSettingsActivity());
                break;
            case ID_PREMIUM_ELEMENTS:
                premiumElementsExpanded = !premiumElementsExpanded;
                updateItems(true);
                break;
            case ID_PREMIUM_EMOJI_STATUS:
                ChatBehaviorConfig.PREMIUM_ITEM_EMOJI_STATUS.toggle();
                updateItems(true);
                break;
            case ID_PREMIUM_EMOJI_IN_REPLIES:
                ChatBehaviorConfig.PREMIUM_ITEM_EMOJI_IN_REPLIES.toggle();
                refreshStickerPreview();
                updateItems(true);
                break;
            case ID_PREMIUM_COLOR_IN_REPLIES:
                ChatBehaviorConfig.PREMIUM_ITEM_CUSTOM_COLOR_IN_REPLIES.toggle();
                refreshStickerPreview();
                updateItems(true);
                break;
            case ID_PREMIUM_WALLPAPER:
                ChatBehaviorConfig.PREMIUM_ITEM_CUSTOM_WALLPAPER.toggle();
                updateItems(true);
                break;
            case ID_PREMIUM_VIDEO_AVATAR:
                ChatBehaviorConfig.PREMIUM_ITEM_VIDEO_AVATAR.toggle();
                updateItems(true);
                break;
            case ID_PREMIUM_STAR_REACTIONS:
                ChatBehaviorConfig.PREMIUM_ITEM_STAR_IN_REACTIONS.toggle();
                updateItems(true);
                break;
            case ID_PREMIUM_STICKER_EFFECTS:
                ChatBehaviorConfig.PREMIUM_ITEM_STICKER_EFFECTS.toggle();
                updateItems(true);
                break;
            case ID_PREMIUM_BOOSTS:
                ChatBehaviorConfig.PREMIUM_ITEM_BOOSTS.toggle();
                updateItems(true);
                break;

            case ID_UNREAD_BADGE_BACK:
                ChatBehaviorConfig.UNREAD_BADGE_ON_BACK_BUTTON.toggle();
                updateItems(true);
                break;
            case ID_SEND_COMMENT_FORWARD:
                ChatBehaviorConfig.SEND_COMMENT_AFTER_FORWARD.toggle();
                updateItems(true);
                break;
            case ID_USE_CHAT_ATTACH_MENU:
                ChatBehaviorConfig.USE_CHAT_ATTACH_ENTER_MENU.toggle();
                updateItems(true);
                break;
            case ID_FIX_LINK_PREVIEW:
                ChatBehaviorConfig.FIX_LINK_PREVIEW.toggle();
                updateItems(true);
                break;
            case ID_DISABLE_LINK_PREVIEW:
                ChatBehaviorConfig.DISABLE_LINK_PREVIEW_BY_DEFAULT.toggle();
                updateItems(true);
                break;
            case ID_DELETE_CHAT_BOTH_SIDES:
                ChatBehaviorConfig.DELETE_CHAT_FOR_BOTH_SIDES.toggle();
                updateItems(true);
                break;
            case ID_SHOW_MESSAGE_ID:
                ChatBehaviorConfig.SHOW_MESSAGE_ID.toggle();
                updateItems(true);
                break;
            case ID_SHOW_SECONDS:
                ChatBehaviorConfig.SHOW_SECONDS.toggle();
                showRestartBulletin();
                updateItems(true);
                break;
            case ID_USE_EDITED_ICON:
                MessageBehaviorConfig.USE_EDITED_ICON.toggle();
                updateItems(true);
                break;
            case ID_CUSTOM_EDITED_MESSAGE:
                SettingsDialogs.showTextInputDialog(
                        getParentActivity(),
                        getString(R.string.CustomEditedMessage),
                        MessageBehaviorConfig.CUSTOM_EDITED_MESSAGE.get(),
                        "",
                        value -> {
                            MessageBehaviorConfig.CUSTOM_EDITED_MESSAGE.set(value);
                            updateItems(true);
                        });
                break;
            case ID_DATE_OF_FORWARDED:
                ChatBehaviorConfig.DATE_OF_FORWARDED_MSG.toggle();
                updateItems(true);
                break;
            case ID_SHOW_FULL_ABOUT:
                ChatBehaviorConfig.SHOW_FULL_ABOUT.toggle();
                updateItems(true);
                break;
            case ID_DISABLE_TRENDING:
                ChatBehaviorConfig.DISABLE_TRENDING.toggle();
                updateItems(true);
                break;
            case ID_ZALGO_FILTER:
                ChatBehaviorConfig.ZALGO_FILTER.toggle();
                updateItems(true);
                break;
            case ID_SHOW_ONLINE_STATUS:
                MessageBehaviorConfig.SHOW_ONLINE_STATUS.toggle();
                updateItems(true);
                break;
            case ID_LEFT_BOTTOM_BUTTON: {
                int selectedIdx = indexOfLeftBottomAction(MessageBehaviorConfig.LEFT_BOTTOM_BUTTON_ACTION.get());
                SettingsDialogs.showPopupSelector(view, leftBottomButtonLabels(), selectedIdx, idx -> {
                    MessageBehaviorConfig.LEFT_BOTTOM_BUTTON_ACTION.set(actionIdForLeftBottomIndex(idx));
                    updateItems(true);
                });
                break;
            }
            case ID_MARKDOWN_PARSER:
                SettingsDialogs.showPopupSelector(
                        view,
                        markdownParserLabels(),
                        ChatBehaviorConfig.MARKDOWN_PARSER.get(),
                        idx -> {
                            ChatBehaviorConfig.MARKDOWN_PARSER.set(idx);
                            updateItems(true);
                        });
                break;

            // Double Tap
            case ID_DOUBLE_TAP_INCOMING:
                showDoubleTapPopup(view, DOUBLE_TAP_INCOMING_IDS, GestureConfig.DOUBLE_TAP_ACTION);
                break;
            case ID_DOUBLE_TAP_OUTGOING:
                showDoubleTapPopup(view, DOUBLE_TAP_OUTGOING_IDS, GestureConfig.DOUBLE_TAP_ACTION_OUT);
                break;

            // Camera
            case ID_DISABLE_INSTANT_CAMERA:
                MediaConfig.DISABLE_INSTANT_CAMERA.toggle();
                updateItems(true);
                break;
            case ID_CAMERA_IN_VIDEO_MESSAGES:
                SettingsDialogs.showPopupSelector(
                        view,
                        cameraInVideoLabels(),
                        MediaConfig.CAMERA_IN_VIDEO_MESSAGES.get(),
                        idx -> {
                            MediaConfig.CAMERA_IN_VIDEO_MESSAGES.set(idx);
                            updateItems(true);
                        });
                break;

            // Media
            case ID_SHOW_SMALL_GIF:
                MediaConfig.SHOW_SMALL_GIF.toggle();
                updateItems(true);
                break;
            case ID_TAKE_GIF_AS_VIDEO:
                MediaConfig.TAKE_GIF_AS_VIDEO.toggle();
                updateItems(true);
                break;
            case ID_AUTO_PAUSE_VIDEO:
                MediaConfig.AUTO_PAUSE_VIDEO.toggle();
                updateItems(true);
                break;
            case ID_KEEP_VIDEO_PLAYING_WHEN_SCREEN_OFF:
                MediaConfig.KEEP_VIDEO_PLAYING_WHEN_SCREEN_OFF.toggle();
                updateItems(true);
                break;
            case ID_DISABLE_PREVIEW_SOUND:
                MediaConfig.DISABLE_PREVIEW_VIDEO_SOUND_SHORTCUT.toggle();
                updateItems(true);
                break;
            case ID_DONT_AUTO_PLAY_VOICE:
                MediaConfig.DONT_AUTO_PLAY_NEXT_VOICE.toggle();
                updateItems(true);
                break;
            case ID_SHOW_SPOILERS_DIRECTLY:
                MediaConfig.SHOW_SPOILERS_DIRECTLY.toggle();
                updateItems(true);
                break;

            // Stickers
            case ID_DONT_SEND_GREETING_STICKER:
                StickerDisplayConfig.DONT_SEND_GREETING_STICKER.toggle();
                updateItems(true);
                break;
            case ID_HIDE_GROUP_STICKER:
                StickerDisplayConfig.HIDE_GROUP_STICKER.toggle();
                updateItems(true);
                break;
            case ID_MAX_RECENT_STICKER_COUNT: {
                List<Integer> allowed = StickerDisplayConfig.getAvailableRecentStickerCounts(
                        getMessagesController().maxRecentStickersCount);
                if (allowed.isEmpty()) {
                    break;
                }
                CharSequence[] labels = new CharSequence[allowed.size()];
                int current = StickerDisplayConfig.MAX_RECENT_STICKER_COUNT.get();
                int selectedIdx = -1;
                for (int i = 0; i < allowed.size(); i++) {
                    labels[i] = String.valueOf(allowed.get(i));
                    if (allowed.get(i) == current) {
                        selectedIdx = i;
                    }
                }
                SettingsDialogs.showPopupSelector(view, labels, selectedIdx, idx -> {
                    if (idx >= 0 && idx < allowed.size()) {
                        StickerDisplayConfig.MAX_RECENT_STICKER_COUNT.set(allowed.get(idx));
                        updateItems(true);
                    }
                });
                break;
            }

            // Transcribe
            case ID_TRANSCRIBE_PROVIDER:
                SettingsDialogs.showPopupSelector(
                        view,
                        transcribeProviderLabels(),
                        TranscribeConfig.PROVIDER.get(),
                        idx -> {
                            TranscribeConfig.setProvider(idx);
                            updateItems(true);
                        });
                break;
            case ID_TRANSCRIBE_CF_CREDS:
                TranscribeDialogs.showCfCredentialsDialog(this);
                break;
            case ID_TRANSCRIBE_GEMINI_KEY:
                TranscribeDialogs.showGeminiApiKeyDialog(this);
                break;
            case ID_TRANSCRIBE_OPENAI_CREDS:
                TranscribeDialogs.showOpenAiCredentialsDialog(this);
                break;

            // Menu & Buttons
            case ID_CHAT_MENU:
                ChatMenuDialogs.showMenuToggleDialog(this, R.string.ChatMenu,
                        ChatMenuDefinitions.chatMenuItems(), null);
                break;
            case ID_MESSAGE_MENU:
                ChatMenuDialogs.showMenuToggleDialog(this, R.string.MessageMenu,
                        ChatMenuDefinitions.messageMenuItems(BookmarkConfig.SHOW_ADD_TO_BOOKMARK), null);
                break;
            case ID_MEDIA_VIEWER_MENU:
                ChatMenuDialogs.showMenuToggleDialog(this, R.string.MediaViewerMenu,
                        ChatMenuDefinitions.mediaViewerMenuItems(), null);
                break;
            case ID_ACTION_BAR_BUTTONS:
                ChatMenuDialogs.showMenuToggleDialog(this, R.string.ActionBarButtons,
                        ChatMenuDefinitions.actionBarButtonItems(), null);
                break;
            case ID_DEFAULT_DELETE_MENU:
                ChatMenuDialogs.showDeleteMenuDefaultsDialog(this, null);
                break;
            case ID_TEXT_STYLE:
                TextStyleEditorDialog.show(this, null);
                break;

            // Interactions
            case ID_GROUPED_MESSAGE_MENU:
                DialogAppearanceConfig.GROUPED_MESSAGE_MENU.toggle();
                updateItems(true);
                break;
            case ID_HIDE_KEYBOARD_SCROLL:
                ChatInteractionConfig.HIDE_KEYBOARD_ON_CHAT_SCROLL.toggle();
                updateItems(true);
                break;
            case ID_DISABLE_VIBRATION:
                ChatInteractionConfig.DISABLE_VIBRATION.toggle();
                updateItems(true);
                break;
            case ID_DISABLE_MARKDOWN:
                ChatInteractionConfig.DISABLE_MARKDOWN.toggle();
                updateItems(true);
                break;
            case ID_DISABLE_PROXIMITY:
                ChatInteractionConfig.DISABLE_PROXIMITY_EVENTS.toggle();
                MediaController.getInstance().recreateProximityWakeLock();
                updateItems(true);
                break;
            case ID_REMEMBER_BACK_MESSAGES:
                ChatInteractionConfig.REMEMBER_ALL_BACK_MESSAGES.toggle();
                updateItems(true);
                break;
            case ID_HINT_USE_GROUP_NAME:
                ChatInteractionConfig.TYPE_MESSAGE_HINT_USE_GROUP_NAME.toggle();
                updateItems(true);
                break;
            case ID_SHOW_SEND_AS_HINT:
                ChatInteractionConfig.SHOW_SEND_AS_UNDER_MESSAGE_HINT.toggle();
                updateItems(true);
                break;
            case ID_SHOW_QUICK_REPLY_BOT:
                ChatInteractionConfig.SHOW_QUICK_REPLY_IN_BOT_COMMANDS.toggle();
                updateItems(true);
                break;
            case ID_HIDE_BOT_BUTTON_INPUT:
                ChatInteractionConfig.HIDE_BOT_BUTTON_IN_INPUT_FIELD.toggle();
                updateItems(true);
                break;
            case ID_HIDE_REACTIONS:
                ChatInteractionConfig.HIDE_REACTIONS.toggle();
                updateItems(true);
                break;

            // Channels
            case ID_HIDE_SEND_AS_CHANNEL:
                ChatInteractionConfig.HIDE_SEND_AS_CHANNEL.toggle();
                updateItems(true);
                break;
            case ID_HIDE_SHARE_CHANNEL:
                ChatInteractionConfig.HIDE_SHARE_BUTTON_IN_CHANNEL.toggle();
                updateItems(true);
                break;
            case ID_DISABLE_CHANNEL_MUTE:
                ChatInteractionConfig.DISABLE_CHANNEL_MUTE_BUTTON.toggle();
                updateItems(true);
                break;
            case ID_DISABLE_SWIPE_TO_NEXT:
                disableSwipeToNextExpanded = !disableSwipeToNextExpanded;
                updateItems(true);
                break;
            case ID_DISABLE_SWIPE_CHANNEL:
                MessageBehaviorConfig.DISABLE_SWIPE_TO_NEXT_CHANNEL.toggle();
                updateItems(true);
                break;
            case ID_DISABLE_SWIPE_TOPIC:
                MessageBehaviorConfig.DISABLE_SWIPE_TO_NEXT_TOPIC.toggle();
                updateItems(true);
                break;

            // Confirmations
            case ID_SKIP_OPEN_LINK_CONFIRM:
                ChatInteractionConfig.SKIP_OPEN_LINK_CONFIRM.toggle();
                updateItems(true);
                break;
            case ID_ASK_BEFORE_CALLING:
                ChatInteractionConfig.ASK_BEFORE_CALLING.toggle();
                updateItems(true);
                break;
            case ID_REPEAT_CONFIRM:
                ChatInteractionConfig.REPEAT_CONFIRM.toggle();
                updateItems(true);
                break;
            case ID_DISABLE_CLICK_COMMAND:
                ChatInteractionConfig.DISABLE_CLICK_COMMAND_TO_SEND.toggle();
                updateItems(true);
                break;
            case ID_CONFIRM_AV_MESSAGE:
                ChatInteractionConfig.CONFIRM_AV_MESSAGE.toggle();
                updateItems(true);
                break;
            case ID_CONFIRM_ALL_LINKS:
                ChatInteractionConfig.CONFIRM_ALL_LINKS.toggle();
                updateItems(true);
                break;

            // Hashtag Search
            case ID_SEARCH_HASHTAG_CHANNEL:
                SettingsDialogs.showPopupSelector(
                        view,
                        searchHashtagLabels(),
                        ChatBehaviorConfig.SEARCH_HASHTAG_DEFAULT_PAGE_CHANNEL.get(),
                        idx -> {
                            ChatBehaviorConfig.SEARCH_HASHTAG_DEFAULT_PAGE_CHANNEL.set(idx);
                            updateItems(true);
                        });
                break;
            case ID_SEARCH_HASHTAG_CHAT:
                SettingsDialogs.showPopupSelector(
                        view,
                        searchHashtagLabels(),
                        ChatBehaviorConfig.SEARCH_HASHTAG_DEFAULT_PAGE_CHAT.get(),
                        idx -> {
                            ChatBehaviorConfig.SEARCH_HASHTAG_DEFAULT_PAGE_CHAT.set(idx);
                            updateItems(true);
                        });
                break;
            default:
                break;
        }
    }

    private void showDoubleTapPopup(View anchor, int[] actionIds, ConfigKey.IntKey targetKey) {
        CharSequence[] labels = new CharSequence[actionIds.length];
        int current = targetKey.get();
        int selectedIdx = 0;
        for (int i = 0; i < actionIds.length; i++) {
            labels[i] = DoubleTapAction.getActionLabel(actionIds[i]);
            if (actionIds[i] == current) {
                selectedIdx = i;
            }
        }
        SettingsDialogs.showPopupSelector(anchor, labels, selectedIdx, idx -> {
            if (idx >= 0 && idx < actionIds.length) {
                targetKey.set(actionIds[idx]);
                updateItems(true);
            }
        });
    }

    @Override
    public void emojiPacksLoaded(String error) {
        updateItems(false);
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.emojiLoaded) {
            updateItems(false);
        }
    }

    private static CharSequence[] leftBottomButtonLabels() {
        return new CharSequence[]{
                getString(R.string.Reply),
                getString(R.string.AddToSavedMessages),
                getString(R.string.DirectShare),
                getString(R.string.SelectBetween),
                getString(R.string.NoCaptionForward),
                getString(R.string.NoQuoteForward)
        };
    }

    private static CharSequence[] markdownParserLabels() {
        return new CharSequence[]{
                getString(R.string.Official),
                "Nekogram"
        };
    }

    private static CharSequence[] cameraInVideoLabels() {
        return new CharSequence[]{
                getString(R.string.CameraInVideoMessagesFront),
                getString(R.string.CameraInVideoMessagesRear),
                getString(R.string.CameraInVideoMessagesAsk)
        };
    }

    private static CharSequence[] transcribeProviderLabels() {
        return new CharSequence[]{
                getString(R.string.TranscribeProviderAuto),
                getString(R.string.TelegramPremium),
                getString(R.string.TranscribeProviderWorkersAI),
                getString(R.string.TranscribeProviderGemini),
                getString(R.string.TranscribeProviderOpenAI)
        };
    }

    private static CharSequence[] searchHashtagLabels() {
        return new CharSequence[]{
                getString(R.string.SearchThisChat),
                getString(R.string.SearchMyMessages),
                getString(R.string.SearchPublicPosts)
        };
    }

    private static CharSequence labelAt(CharSequence[] labels, int index) {
        if (labels == null || labels.length == 0) {
            return "";
        }
        int safe = Math.max(0, Math.min(index, labels.length - 1));
        return labels[safe];
    }
}
