package io.github.chiyomeow.chiyogram.features.messages;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;

/**
 * Configuration keys for chat display, Premium visual elements, message behavior, Markdown
 * parser selection, and default hashtag search tabs persisted in {@code nkmrcfg}.
 */
public final class ChatBehaviorConfig {

    public static final int MARKDOWN_PARSER_TELEGRAM = 0;
    public static final int MARKDOWN_PARSER_NEKO = 1;

    public static final int SEARCH_HASHTAG_PAGE_THIS_CHAT = 0;
    public static final int SEARCH_HASHTAG_PAGE_MY_MESSAGES = 1;
    public static final int SEARCH_HASHTAG_PAGE_PUBLIC_POSTS = 2;

    public static final String KEY_PREMIUM_ITEM_EMOJI_STATUS = "PremiumItemEmojiStatus";
    public static final String KEY_PREMIUM_ITEM_EMOJI_IN_REPLIES = "PremiumItemEmojiInReplies";
    public static final String KEY_PREMIUM_ITEM_CUSTOM_COLOR_IN_REPLIES = "PremiumItemCustomColorInReplies";
    public static final String KEY_PREMIUM_ITEM_CUSTOM_WALLPAPER = "PremiumItemCustomWallpaper";
    public static final String KEY_PREMIUM_ITEM_VIDEO_AVATAR = "PremiumItemVideoAvatar";
    public static final String KEY_PREMIUM_ITEM_STAR_IN_REACTIONS = "PremiumItemStarInReactions";
    public static final String KEY_PREMIUM_ITEM_STICKER_EFFECTS = "PremiumItemStickerEffects";
    public static final String KEY_PREMIUM_ITEM_BOOSTS = "PremiumItemBoosts";

    public static final String KEY_UNREAD_BADGE_ON_BACK_BUTTON = "unreadBadgeOnBackButton";
    public static final String KEY_SEND_COMMENT_AFTER_FORWARD = "SendCommentAfterForward";
    public static final String KEY_USE_CHAT_ATTACH_ENTER_MENU = "UseChatAttachEnterMenu";
    public static final String KEY_FIX_LINK_PREVIEW = "FixLinkPreview";
    public static final String KEY_DISABLE_LINK_PREVIEW_BY_DEFAULT = "DisableLinkPreviewByDefault";
    public static final String KEY_DELETE_CHAT_FOR_BOTH_SIDES = "DeleteChatForBothSides";
    public static final String KEY_SHOW_MESSAGE_ID = "ShowMessageID";
    public static final String KEY_SHOW_SECONDS = "showSeconds";
    public static final String KEY_DATE_OF_FORWARDED_MSG = "DateOfForwardedMsg";
    public static final String KEY_SHOW_FULL_ABOUT = "ShowFullAbout";
    public static final String KEY_DISABLE_TRENDING = "DisableTrending";
    public static final String KEY_ZALGO_FILTER = "ZalgoFilter";
    public static final String KEY_MARKDOWN_PARSER = "MarkdownParser";
    public static final String KEY_SEARCH_HASHTAG_DEFAULT_PAGE_CHANNEL = "SearchHashtagDefaultPageChannel";
    public static final String KEY_SEARCH_HASHTAG_DEFAULT_PAGE_CHAT = "SearchHashtagDefaultPageChat";

    public static final ConfigKey.BooleanKey PREMIUM_ITEM_EMOJI_STATUS = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_PREMIUM_ITEM_EMOJI_STATUS,
            true,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey PREMIUM_ITEM_EMOJI_IN_REPLIES = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_PREMIUM_ITEM_EMOJI_IN_REPLIES,
            true,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey PREMIUM_ITEM_CUSTOM_COLOR_IN_REPLIES = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_PREMIUM_ITEM_CUSTOM_COLOR_IN_REPLIES,
            true,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey PREMIUM_ITEM_CUSTOM_WALLPAPER = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_PREMIUM_ITEM_CUSTOM_WALLPAPER,
            true,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey PREMIUM_ITEM_VIDEO_AVATAR = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_PREMIUM_ITEM_VIDEO_AVATAR,
            true,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey PREMIUM_ITEM_STAR_IN_REACTIONS = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_PREMIUM_ITEM_STAR_IN_REACTIONS,
            true,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey PREMIUM_ITEM_STICKER_EFFECTS = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_PREMIUM_ITEM_STICKER_EFFECTS,
            true,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey PREMIUM_ITEM_BOOSTS = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_PREMIUM_ITEM_BOOSTS,
            true,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey UNREAD_BADGE_ON_BACK_BUTTON = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_UNREAD_BADGE_ON_BACK_BUTTON,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey SEND_COMMENT_AFTER_FORWARD = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_SEND_COMMENT_AFTER_FORWARD,
            true,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey USE_CHAT_ATTACH_ENTER_MENU = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_USE_CHAT_ATTACH_ENTER_MENU,
            true,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey FIX_LINK_PREVIEW = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_FIX_LINK_PREVIEW,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey DISABLE_LINK_PREVIEW_BY_DEFAULT = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_DISABLE_LINK_PREVIEW_BY_DEFAULT,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey DELETE_CHAT_FOR_BOTH_SIDES = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_DELETE_CHAT_FOR_BOTH_SIDES,
            true,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey SHOW_MESSAGE_ID = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_SHOW_MESSAGE_ID,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey SHOW_SECONDS = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_SHOW_SECONDS,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey DATE_OF_FORWARDED_MSG = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_DATE_OF_FORWARDED_MSG,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey SHOW_FULL_ABOUT = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_SHOW_FULL_ABOUT,
            true,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey DISABLE_TRENDING = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_DISABLE_TRENDING,
            true,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey ZALGO_FILTER = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_ZALGO_FILTER,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.IntKey MARKDOWN_PARSER = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            KEY_MARKDOWN_PARSER,
            MARKDOWN_PARSER_NEKO,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            v -> v != null && (v == MARKDOWN_PARSER_TELEGRAM || v == MARKDOWN_PARSER_NEKO)
    );

    public static final ConfigKey.IntKey SEARCH_HASHTAG_DEFAULT_PAGE_CHANNEL = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            KEY_SEARCH_HASHTAG_DEFAULT_PAGE_CHANNEL,
            SEARCH_HASHTAG_PAGE_THIS_CHAT,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            v -> v != null && v >= SEARCH_HASHTAG_PAGE_THIS_CHAT && v <= SEARCH_HASHTAG_PAGE_PUBLIC_POSTS
    );

    public static final ConfigKey.IntKey SEARCH_HASHTAG_DEFAULT_PAGE_CHAT = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            KEY_SEARCH_HASHTAG_DEFAULT_PAGE_CHAT,
            SEARCH_HASHTAG_PAGE_THIS_CHAT,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            v -> v != null && v >= SEARCH_HASHTAG_PAGE_THIS_CHAT && v <= SEARCH_HASHTAG_PAGE_PUBLIC_POSTS
    );

    public static final List<ConfigKey.BooleanKey> PREMIUM_ELEMENT_KEYS =
            Collections.unmodifiableList(Arrays.asList(
                    PREMIUM_ITEM_EMOJI_STATUS,
                    PREMIUM_ITEM_EMOJI_IN_REPLIES,
                    PREMIUM_ITEM_CUSTOM_COLOR_IN_REPLIES,
                    PREMIUM_ITEM_CUSTOM_WALLPAPER,
                    PREMIUM_ITEM_VIDEO_AVATAR,
                    PREMIUM_ITEM_STAR_IN_REACTIONS,
                    PREMIUM_ITEM_STICKER_EFFECTS,
                    PREMIUM_ITEM_BOOSTS
            ));

    public static final List<ConfigKey<?>> ALL_KEYS = Collections.unmodifiableList(Arrays.asList(
            PREMIUM_ITEM_EMOJI_STATUS,
            PREMIUM_ITEM_EMOJI_IN_REPLIES,
            PREMIUM_ITEM_CUSTOM_COLOR_IN_REPLIES,
            PREMIUM_ITEM_CUSTOM_WALLPAPER,
            PREMIUM_ITEM_VIDEO_AVATAR,
            PREMIUM_ITEM_STAR_IN_REACTIONS,
            PREMIUM_ITEM_STICKER_EFFECTS,
            PREMIUM_ITEM_BOOSTS,
            UNREAD_BADGE_ON_BACK_BUTTON,
            SEND_COMMENT_AFTER_FORWARD,
            USE_CHAT_ATTACH_ENTER_MENU,
            FIX_LINK_PREVIEW,
            DISABLE_LINK_PREVIEW_BY_DEFAULT,
            DELETE_CHAT_FOR_BOTH_SIDES,
            SHOW_MESSAGE_ID,
            SHOW_SECONDS,
            DATE_OF_FORWARDED_MSG,
            SHOW_FULL_ABOUT,
            DISABLE_TRENDING,
            ZALGO_FILTER,
            MARKDOWN_PARSER,
            SEARCH_HASHTAG_DEFAULT_PAGE_CHANNEL,
            SEARCH_HASHTAG_DEFAULT_PAGE_CHAT
    ));

    static {
        registerAll();
    }

    private ChatBehaviorConfig() {
    }

    public static void registerAll() {
        for (ConfigKey<?> key : ALL_KEYS) {
            ConfigRegistry.register(key);
        }
    }

    public static int countEnabledPremiumElements() {
        int count = 0;
        for (ConfigKey.BooleanKey key : PREMIUM_ELEMENT_KEYS) {
            if (Boolean.TRUE.equals(key.get())) {
                count++;
            }
        }
        return count;
    }

    public static void setAllPremiumElements(boolean enabled) {
        ConfigStores.main().edit(editor -> {
            for (ConfigKey.BooleanKey key : PREMIUM_ELEMENT_KEYS) {
                editor.putBoolean(key.getKey(), enabled);
            }
        });
    }
}
