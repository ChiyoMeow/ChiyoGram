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
 * Configuration keys for chat input interactions, channel controls, and confirmation prompts
 * persisted in {@code nkmrcfg}.
 */
public final class ChatInteractionConfig {

    public static final String KEY_HIDE_KEYBOARD_ON_CHAT_SCROLL = "HideKeyboardOnChatScroll";
    public static final String KEY_DISABLE_VIBRATION = "DisableVibration";
    public static final String KEY_DISABLE_MARKDOWN = "DisableMarkdown";
    public static final String KEY_DISABLE_PROXIMITY_EVENTS = "DisableProximityEvents";
    public static final String KEY_REMEMBER_ALL_BACK_MESSAGES = "rememberAllBackMessages";
    public static final String KEY_TYPE_MESSAGE_HINT_USE_GROUP_NAME = "TypeMessageHintUseGroupName";
    public static final String KEY_SHOW_SEND_AS_UNDER_MESSAGE_HINT = "ShowSendAsUnderMessageHint";
    public static final String KEY_SHOW_QUICK_REPLY_IN_BOT_COMMANDS = "ShowQuickReplyInBotCommands";
    public static final String KEY_HIDE_BOT_BUTTON_IN_INPUT_FIELD = "HideBotButtonInInputField";
    public static final String KEY_HIDE_REACTIONS = "HideReactions";

    public static final String KEY_HIDE_SEND_AS_CHANNEL = "hideSendAsChannel";
    public static final String KEY_HIDE_SHARE_BUTTON_IN_CHANNEL = "HideShareButtonInChannel";
    public static final String KEY_DISABLE_CHANNEL_MUTE_BUTTON = "DisableChannelMuteButton";

    public static final String KEY_SKIP_OPEN_LINK_CONFIRM = "SkipOpenLinkConfirm";
    public static final String KEY_ASK_BEFORE_CALLING = "AskBeforeCalling";
    public static final String KEY_REPEAT_CONFIRM = "repeatConfirm";
    public static final String KEY_DISABLE_CLICK_COMMAND_TO_SEND = "DisableClickCommandToSend";
    public static final String KEY_CONFIRM_AV_MESSAGE = "ConfirmAVMessage";
    public static final String KEY_CONFIRM_ALL_LINKS = "ConfirmAllLinks";

    public static final ConfigKey.BooleanKey HIDE_KEYBOARD_ON_CHAT_SCROLL = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_HIDE_KEYBOARD_ON_CHAT_SCROLL,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey DISABLE_VIBRATION = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_DISABLE_VIBRATION,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey DISABLE_MARKDOWN = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_DISABLE_MARKDOWN,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey DISABLE_PROXIMITY_EVENTS = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_DISABLE_PROXIMITY_EVENTS,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey REMEMBER_ALL_BACK_MESSAGES = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_REMEMBER_ALL_BACK_MESSAGES,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey TYPE_MESSAGE_HINT_USE_GROUP_NAME = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_TYPE_MESSAGE_HINT_USE_GROUP_NAME,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey SHOW_SEND_AS_UNDER_MESSAGE_HINT = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_SHOW_SEND_AS_UNDER_MESSAGE_HINT,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey SHOW_QUICK_REPLY_IN_BOT_COMMANDS = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_SHOW_QUICK_REPLY_IN_BOT_COMMANDS,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey HIDE_BOT_BUTTON_IN_INPUT_FIELD = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_HIDE_BOT_BUTTON_IN_INPUT_FIELD,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey HIDE_REACTIONS = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_HIDE_REACTIONS,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey HIDE_SEND_AS_CHANNEL = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_HIDE_SEND_AS_CHANNEL,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey HIDE_SHARE_BUTTON_IN_CHANNEL = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_HIDE_SHARE_BUTTON_IN_CHANNEL,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey DISABLE_CHANNEL_MUTE_BUTTON = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_DISABLE_CHANNEL_MUTE_BUTTON,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey SKIP_OPEN_LINK_CONFIRM = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_SKIP_OPEN_LINK_CONFIRM,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey ASK_BEFORE_CALLING = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_ASK_BEFORE_CALLING,
            true,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey REPEAT_CONFIRM = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_REPEAT_CONFIRM,
            true,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey DISABLE_CLICK_COMMAND_TO_SEND = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_DISABLE_CLICK_COMMAND_TO_SEND,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey CONFIRM_AV_MESSAGE = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_CONFIRM_AV_MESSAGE,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey CONFIRM_ALL_LINKS = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_CONFIRM_ALL_LINKS,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final List<ConfigKey<?>> ALL_KEYS = Collections.unmodifiableList(Arrays.asList(
            HIDE_KEYBOARD_ON_CHAT_SCROLL,
            DISABLE_VIBRATION,
            DISABLE_MARKDOWN,
            DISABLE_PROXIMITY_EVENTS,
            REMEMBER_ALL_BACK_MESSAGES,
            TYPE_MESSAGE_HINT_USE_GROUP_NAME,
            SHOW_SEND_AS_UNDER_MESSAGE_HINT,
            SHOW_QUICK_REPLY_IN_BOT_COMMANDS,
            HIDE_BOT_BUTTON_IN_INPUT_FIELD,
            HIDE_REACTIONS,
            HIDE_SEND_AS_CHANNEL,
            HIDE_SHARE_BUTTON_IN_CHANNEL,
            DISABLE_CHANNEL_MUTE_BUTTON,
            SKIP_OPEN_LINK_CONFIRM,
            ASK_BEFORE_CALLING,
            REPEAT_CONFIRM,
            DISABLE_CLICK_COMMAND_TO_SEND,
            CONFIRM_AV_MESSAGE,
            CONFIRM_ALL_LINKS
    ));

    static {
        registerAll();
    }

    private ChatInteractionConfig() {
    }

    public static void registerAll() {
        for (ConfigKey<?> key : ALL_KEYS) {
            ConfigRegistry.register(key);
        }
    }

    public static boolean isSkipOpenLinkConfirmVisible() {
        return !Boolean.TRUE.equals(CONFIRM_ALL_LINKS.get());
    }

    public static boolean isConfirmAVMessageVisible() {
        return !Boolean.TRUE.equals(ChatBehaviorConfig.USE_CHAT_ATTACH_ENTER_MENU.get());
    }
}
