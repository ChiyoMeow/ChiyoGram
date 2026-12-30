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
 * Configuration keys for message status timestamps, default schedule delay, bottom action button,
 * and channel/topic swipe navigation behavior.
 */
public final class MessageBehaviorConfig {

    public static final String KEY_CUSTOM_EDITED_MESSAGE = "CustomEditedMessage";
    public static final String KEY_CUSTOM_DELETED_MARK = "CustomDeletedMark";
    public static final String KEY_USE_DELETED_ICON = "UseDeletedIcon";
    public static final String KEY_USE_EDITED_ICON = "UseEditedIcon";
    public static final String KEY_DELETED_MARK_COLOR = "DeletedMarkColor";
    public static final String KEY_DEFAULT_SCHEDULED_TIME = "DefaultScheduledTime";
    public static final String KEY_LEFT_BOTTOM_BUTTON_ACTION = "LeftBottomButtonAction";
    public static final String KEY_DISABLE_SWIPE_TO_NEXT_CHANNEL = "disableSwipeToNextChannel";
    public static final String KEY_DISABLE_SWIPE_TO_NEXT_TOPIC = "disableSwipeToNextTopic";
    public static final String KEY_SHOW_ONLINE_STATUS = "ShowOnlineStatus";
    public static final String KEY_SHOW_TIME_HINT = "ShowTimeHint";
    public static final String KEY_MESSAGE_COLORED_BACKGROUND = "MessageColoredBackground";
    public static final String KEY_COMBINE_MESSAGE = "CombineMessage";
    public static final String KEY_IGNORE_CONTENT_RESTRICTIONS = "ignoreContentRestrictions";

    public static final ConfigKey.StringKey CUSTOM_EDITED_MESSAGE = ConfigKey.stringKey(
            ConfigStores.STORE_MAIN,
            KEY_CUSTOM_EDITED_MESSAGE,
            "",
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            null
    );

    public static final ConfigKey.StringKey CUSTOM_DELETED_MARK = ConfigKey.stringKey(
            ConfigStores.STORE_MAIN,
            KEY_CUSTOM_DELETED_MARK,
            "",
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            null
    );

    public static final ConfigKey.BooleanKey USE_DELETED_ICON = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_USE_DELETED_ICON,
            true,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey USE_EDITED_ICON = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_USE_EDITED_ICON,
            true,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.IntKey DELETED_MARK_COLOR = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            KEY_DELETED_MARK_COLOR,
            0,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            null
    );

    public static final ConfigKey.IntKey DEFAULT_SCHEDULED_TIME = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            KEY_DEFAULT_SCHEDULED_TIME,
            10,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            v -> v != null && v > 0
    );

    public static final ConfigKey.IntKey LEFT_BOTTOM_BUTTON_ACTION = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            KEY_LEFT_BOTTOM_BUTTON_ACTION,
            0,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            v -> v != null && v >= 0 && v <= 5
    );

    public static final ConfigKey.BooleanKey DISABLE_SWIPE_TO_NEXT_CHANNEL = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_DISABLE_SWIPE_TO_NEXT_CHANNEL,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey DISABLE_SWIPE_TO_NEXT_TOPIC = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_DISABLE_SWIPE_TO_NEXT_TOPIC,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey SHOW_ONLINE_STATUS = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_SHOW_ONLINE_STATUS,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey SHOW_TIME_HINT = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_SHOW_TIME_HINT,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.BooleanKey MESSAGE_COLORED_BACKGROUND = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_MESSAGE_COLORED_BACKGROUND,
            true,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.IntKey COMBINE_MESSAGE = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            KEY_COMBINE_MESSAGE,
            0,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            v -> v != null && v >= 0 && v <= 2
    );

    public static final ConfigKey.BooleanKey IGNORE_CONTENT_RESTRICTIONS = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_IGNORE_CONTENT_RESTRICTIONS,
            true,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final List<ConfigKey.BooleanKey> DISABLE_SWIPE_TO_NEXT_KEYS =
            Collections.unmodifiableList(Arrays.asList(
                    DISABLE_SWIPE_TO_NEXT_CHANNEL,
                    DISABLE_SWIPE_TO_NEXT_TOPIC
            ));

    public static final List<ConfigKey<?>> ALL_KEYS = Collections.unmodifiableList(Arrays.asList(
            CUSTOM_EDITED_MESSAGE,
            CUSTOM_DELETED_MARK,
            USE_DELETED_ICON,
            USE_EDITED_ICON,
            DELETED_MARK_COLOR,
            DEFAULT_SCHEDULED_TIME,
            LEFT_BOTTOM_BUTTON_ACTION,
            DISABLE_SWIPE_TO_NEXT_CHANNEL,
            DISABLE_SWIPE_TO_NEXT_TOPIC,
            SHOW_ONLINE_STATUS,
            SHOW_TIME_HINT,
            MESSAGE_COLORED_BACKGROUND,
            COMBINE_MESSAGE,
            IGNORE_CONTENT_RESTRICTIONS
    ));

    static {
        registerAll();
    }

    private MessageBehaviorConfig() {
    }

    public static void registerAll() {
        for (ConfigKey<?> key : ALL_KEYS) {
            ConfigRegistry.register(key);
        }
    }

    public static int countEnabledDisableSwipeToNext() {
        int count = 0;
        for (ConfigKey.BooleanKey key : DISABLE_SWIPE_TO_NEXT_KEYS) {
            if (Boolean.TRUE.equals(key.get())) {
                count++;
            }
        }
        return count;
    }

    public static void setAllDisableSwipeToNext(boolean enabled) {
        ConfigStores.main().edit(editor -> {
            for (ConfigKey.BooleanKey key : DISABLE_SWIPE_TO_NEXT_KEYS) {
                editor.putBoolean(key.getKey(), enabled);
            }
        });
    }
}
