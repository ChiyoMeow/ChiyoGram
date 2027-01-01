package io.github.chiyomeow.chiyogram.settings.screens.privacy;

import static org.telegram.messenger.LocaleController.getString;

import android.view.View;

import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Locale;

import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.features.privacy.ghostmode.GhostConfig;
import io.github.chiyomeow.chiyogram.features.privacy.ghostmode.GhostModeController;
import io.github.chiyomeow.chiyogram.features.privacy.ghostmode.GhostState;
import io.github.chiyomeow.chiyogram.settings.base.BaseChiyoSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.components.SettingsDialogs;
import io.github.chiyomeow.chiyogram.settings.components.SettingsItems;
import io.github.chiyomeow.chiyogram.settings.search.SettingsSearchIndex;

/**
 * Modern Telegram-Core-native Ghost Mode settings screen built on
 * {@link BaseChiyoSettingsActivity} ({@code UniversalFragment} + {@code SimpleActionBar} +
 * sectioned cards), replacing legacy {@code GhostModeActivity}.
 */
public class GhostModeSettingsActivity extends BaseChiyoSettingsActivity {

    public static final String SCREEN_KEY = "ghost";
    public static final int BASE_GUID = 19800;

    public static final String ROW_GHOST_MODE = "GhostMode";

    private static final int ID_GHOST_MODE_TOGGLE = 1;
    private static final int ID_SEND_READ_MESSAGES = 2;
    private static final int ID_SEND_READ_STORIES = 3;
    private static final int ID_SEND_ONLINE = 4;
    private static final int ID_SEND_UPLOAD_PROGRESS = 5;
    private static final int ID_SEND_OFFLINE_AFTER_ONLINE = 6;
    private static final int ID_MARK_READ_AFTER_SEND = 7;
    private static final int ID_USE_SCHEDULED_MESSAGES = 8;
    private static final int ID_SILENT_MESSAGE_MODE = 9;
    private static final int ID_PROMPT_GHOST_BEFORE_STORY = 10;
    private static final int ID_SHOW_GHOST_IN_DRAWER = 11;
    private static final int ID_SHOW_GHOST_MODE_STATUS = 12;

    public static final SettingsSearchIndex.ScreenDescriptor SEARCH_DESCRIPTOR =
            new SettingsSearchIndex.ScreenDescriptor(
                    SCREEN_KEY,
                    Collections.emptyList(),
                    BASE_GUID,
                    R.drawable.ayu_ghost,
                    R.string.GhostMode,
                    Arrays.asList(
                            new SettingsSearchIndex.RowDescriptor(ROW_GHOST_MODE, R.string.GhostMode, 1),
                            new SettingsSearchIndex.RowDescriptor(
                                    GhostConfig.KEY_SEND_READ_MESSAGE_PACKETS, R.string.DontSendReadMessagePackets, 2, null, ROW_GHOST_MODE),
                            new SettingsSearchIndex.RowDescriptor(
                                    GhostConfig.KEY_SEND_READ_STORIES_PACKETS, R.string.DontReadStoriesPackets, 3, null, ROW_GHOST_MODE),
                            new SettingsSearchIndex.RowDescriptor(
                                    GhostConfig.KEY_SEND_ONLINE_PACKETS, R.string.DontSendOnlinePackets, 4, null, ROW_GHOST_MODE),
                            new SettingsSearchIndex.RowDescriptor(
                                    GhostConfig.KEY_SEND_UPLOAD_PROGRESS, R.string.DontSendUploadProgress, 5, null, ROW_GHOST_MODE),
                            new SettingsSearchIndex.RowDescriptor(
                                    GhostConfig.KEY_SEND_OFFLINE_PACKET_AFTER_ONLINE, R.string.SendOfflinePacketAfterOnline, 6, null, ROW_GHOST_MODE),
                            new SettingsSearchIndex.RowDescriptor(
                                    GhostConfig.KEY_MARK_READ_AFTER_SEND, R.string.MarkReadAfterSend, 7),
                            new SettingsSearchIndex.RowDescriptor(
                                    GhostConfig.KEY_USE_SCHEDULED_MESSAGES, R.string.UseScheduledMessages, 8),
                            new SettingsSearchIndex.RowDescriptor(
                                    GhostConfig.KEY_SILENT_MESSAGE_BY_DEFAULT_MODE, R.string.SilentMessageByDefault, 9),
                            new SettingsSearchIndex.RowDescriptor(
                                    GhostConfig.KEY_PROMPT_GHOST_BEFORE_STORY, R.string.PromptGhostBeforeStory, 10),
                            new SettingsSearchIndex.RowDescriptor(
                                    GhostConfig.KEY_SHOW_GHOST_IN_DRAWER, R.string.GhostModeInDrawer, 11),
                            new SettingsSearchIndex.RowDescriptor(
                                    GhostConfig.KEY_SHOW_GHOST_MODE_STATUS, R.string.GhostModeStatusIndicator, 12)
                    ),
                    GhostModeSettingsActivity::new
            );

    private boolean ghostModeMenuExpanded;

    @Override
    protected String getSettingsPrefix() {
        return SCREEN_KEY;
    }

    @Override
    protected CharSequence getTitle() {
        return getString(R.string.GhostMode);
    }

    @Override
    public void scrollToRow(@Nullable String key, @Nullable Runnable unknown) {
        ensureExpandedForRowKey(key);
        super.scrollToRow(key, unknown);
    }

    @Override
    public void importToRow(@Nullable String key, @Nullable String value, @Nullable Runnable unknown) {
        ensureExpandedForRowKey(key);
        super.importToRow(key, value, unknown);
    }

    private void ensureExpandedForRowKey(@Nullable String key) {
        if (!ghostModeMenuExpanded && key != null && GhostConfig.findCoreSwitchByToggleKey(key) != null) {
            ghostModeMenuExpanded = true;
            updateItems(false);
        }
    }

    @Override
    protected boolean canImportConfig(String rowKey, ConfigKey<?> configKey, Object parsedValue) {
        if (configKey == null) {
            return false;
        }
        return GhostConfig.canModifyKey(configKey.getKey(), parsedValue);
    }

    @Override
    protected void onConfigImported(String rowKey, Object value) {
        if (GhostConfig.KEY_SILENT_MESSAGE_BY_DEFAULT_MODE.equals(rowKey) && value instanceof Integer mode) {
            GhostConfig.setSilentMessageByDefaultMode(mode);
        } else if (GhostConfig.KEY_SEND_READ_MESSAGE_PACKETS.equals(rowKey)
                || GhostConfig.KEY_MARK_READ_AFTER_SEND.equals(rowKey)) {
            GhostState.revokeAllReadPermissions();
        }
        NotificationCenter.getInstance(currentAccount).postNotificationName(NotificationCenter.mainUserInfoChanged);
    }

    @Override
    protected void buildItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        items.add(SettingsItems.header(getString(R.string.GhostEssentialsHeader)));

        int selectedCount = GhostConfig.getSelectedCoreSwitchCount();
        boolean isActive = GhostConfig.isGhostModeActive();
        UItem masterSwitch = UItem.asExpandableSwitch(
                        ID_GHOST_MODE_TOGGLE,
                        getString(R.string.GhostMode),
                        String.format(Locale.US, "%d/5", selectedCount)
                )
                .setChecked(isActive)
                .setCollapsed(!ghostModeMenuExpanded)
                .setClickCallback(v -> {
                    boolean newState = GhostModeController.toggleGhostMode(currentAccount);
                    String msg = newState
                            ? getString(R.string.GhostModeEnabled)
                            : getString(R.string.GhostModeDisabled);
                    BulletinFactory.of(this).createSuccessBulletin(msg).show();
                    NotificationCenter.getInstance(currentAccount).postNotificationName(NotificationCenter.mainUserInfoChanged);
                    updateItems(true);
                });
        addRow(items, masterSwitch, ROW_GHOST_MODE, null);

        if (ghostModeMenuExpanded) {
            addCoreSwitchRow(items, ID_SEND_READ_MESSAGES,
                    GhostConfig.CoreSwitch.READ_MESSAGE_PACKETS,
                    getString(R.string.DontSendReadMessagePackets));
            addCoreSwitchRow(items, ID_SEND_READ_STORIES,
                    GhostConfig.CoreSwitch.READ_STORIES_PACKETS,
                    getString(R.string.DontReadStoriesPackets));
            addCoreSwitchRow(items, ID_SEND_ONLINE,
                    GhostConfig.CoreSwitch.ONLINE_PACKETS,
                    getString(R.string.DontSendOnlinePackets));
            addCoreSwitchRow(items, ID_SEND_UPLOAD_PROGRESS,
                    GhostConfig.CoreSwitch.UPLOAD_PROGRESS,
                    getString(R.string.DontSendUploadProgress));
            addCoreSwitchRow(items, ID_SEND_OFFLINE_AFTER_ONLINE,
                    GhostConfig.CoreSwitch.OFFLINE_AFTER_ONLINE,
                    getString(R.string.SendOfflinePacketAfterOnline));
            items.add(SettingsItems.shadow(getString(R.string.GhostModeNotice)));
        } else {
            items.add(SettingsItems.shadow(null));
        }

        addRow(items,
                SettingsItems.toggle(ID_MARK_READ_AFTER_SEND,
                        getString(R.string.MarkReadAfterSend),
                        GhostConfig.MARK_READ_AFTER_SEND.get()),
                GhostConfig.KEY_MARK_READ_AFTER_SEND,
                GhostConfig.MARK_READ_AFTER_SEND);
        items.add(SettingsItems.shadow(getString(R.string.MarkReadAfterSendNotice)));

        addRow(items,
                SettingsItems.toggle(ID_USE_SCHEDULED_MESSAGES,
                        getString(R.string.UseScheduledMessages),
                        GhostConfig.USE_SCHEDULED_MESSAGES.get()),
                GhostConfig.KEY_USE_SCHEDULED_MESSAGES,
                GhostConfig.USE_SCHEDULED_MESSAGES);
        items.add(SettingsItems.shadow(getString(R.string.UseScheduledMessagesNotice)));

        addRow(items,
                SettingsItems.select(ID_SILENT_MESSAGE_MODE,
                        getString(R.string.SilentMessageByDefault),
                        getSilentModeLabel(GhostConfig.SILENT_MESSAGE_BY_DEFAULT_MODE.get())),
                GhostConfig.KEY_SILENT_MESSAGE_BY_DEFAULT_MODE,
                GhostConfig.SILENT_MESSAGE_BY_DEFAULT_MODE);
        items.add(SettingsItems.shadow(getString(R.string.SilentMessageByDefaultNotice)));

        addRow(items,
                SettingsItems.toggle(ID_PROMPT_GHOST_BEFORE_STORY,
                        getString(R.string.PromptGhostBeforeStory),
                        GhostConfig.PROMPT_GHOST_BEFORE_STORY.get()),
                GhostConfig.KEY_PROMPT_GHOST_BEFORE_STORY,
                GhostConfig.PROMPT_GHOST_BEFORE_STORY);
        items.add(SettingsItems.shadow(getString(R.string.PromptGhostBeforeStoryNotice)));

        addRow(items,
                SettingsItems.toggle(ID_SHOW_GHOST_IN_DRAWER,
                        getString(R.string.GhostModeInDrawer),
                        GhostConfig.SHOW_GHOST_IN_DRAWER.get()),
                GhostConfig.KEY_SHOW_GHOST_IN_DRAWER,
                GhostConfig.SHOW_GHOST_IN_DRAWER);
        addRow(items,
                SettingsItems.toggle(ID_SHOW_GHOST_MODE_STATUS,
                        getString(R.string.GhostModeStatusIndicator),
                        GhostConfig.SHOW_GHOST_MODE_STATUS.get()),
                GhostConfig.KEY_SHOW_GHOST_MODE_STATUS,
                GhostConfig.SHOW_GHOST_MODE_STATUS);
    }

    private void addCoreSwitchRow(
            ArrayList<UItem> items,
            int id,
            GhostConfig.CoreSwitch sw,
            CharSequence title
    ) {
        UItem item = UItem.asRoundCheckbox(id, title)
                .setChecked(sw.isInGhostState())
                .setLocked(sw.isLocked())
                .setPad(1);
        addRow(items, item, sw.toggleKey.getKey(), sw.toggleKey);
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item == null) {
            return;
        }
        if (item.id == ID_GHOST_MODE_TOGGLE) {
            ghostModeMenuExpanded = !ghostModeMenuExpanded;
            updateItems(true);
            return;
        }

        GhostConfig.CoreSwitch coreSwitch = mapCoreSwitch(item.id);
        if (coreSwitch != null) {
            if (coreSwitch.isLocked()) {
                AndroidUtilities.shakeViewSpring(view, -4);
                return;
            }
            coreSwitch.toggleKey.set(!coreSwitch.toggleKey.get());
            if (coreSwitch == GhostConfig.CoreSwitch.READ_MESSAGE_PACKETS) {
                GhostState.revokeAllReadPermissions();
            }
            NotificationCenter.getInstance(currentAccount).postNotificationName(NotificationCenter.mainUserInfoChanged);
            updateItems(true);
            return;
        }

        if (item.id == ID_MARK_READ_AFTER_SEND) {
            GhostConfig.MARK_READ_AFTER_SEND.set(!GhostConfig.MARK_READ_AFTER_SEND.get());
            GhostState.revokeAllReadPermissions();
            updateItems(true);
        } else if (item.id == ID_USE_SCHEDULED_MESSAGES) {
            GhostConfig.USE_SCHEDULED_MESSAGES.set(!GhostConfig.USE_SCHEDULED_MESSAGES.get());
            updateItems(true);
        } else if (item.id == ID_SILENT_MESSAGE_MODE) {
            SettingsDialogs.showPopupSelector(
                    view,
                    new CharSequence[]{
                            getString(R.string.SilentMessageNever),
                            getString(R.string.SilentMessageInGhostMode),
                            getString(R.string.SilentMessageAlways)
                    },
                    GhostConfig.SILENT_MESSAGE_BY_DEFAULT_MODE.get(),
                    selected -> {
                        GhostConfig.setSilentMessageByDefaultMode(selected);
                        updateItems(true);
                    }
            );
        } else if (item.id == ID_PROMPT_GHOST_BEFORE_STORY) {
            GhostConfig.PROMPT_GHOST_BEFORE_STORY.set(!GhostConfig.PROMPT_GHOST_BEFORE_STORY.get());
            updateItems(true);
        } else if (item.id == ID_SHOW_GHOST_IN_DRAWER) {
            GhostConfig.SHOW_GHOST_IN_DRAWER.set(!GhostConfig.SHOW_GHOST_IN_DRAWER.get());
            NotificationCenter.getInstance(currentAccount).postNotificationName(NotificationCenter.mainUserInfoChanged);
            updateItems(true);
        } else if (item.id == ID_SHOW_GHOST_MODE_STATUS) {
            GhostConfig.SHOW_GHOST_MODE_STATUS.set(!GhostConfig.SHOW_GHOST_MODE_STATUS.get());
            NotificationCenter.getInstance(currentAccount).postNotificationName(NotificationCenter.mainUserInfoChanged);
            updateItems(true);
        }
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        if (item != null) {
            GhostConfig.CoreSwitch coreSwitch = mapCoreSwitch(item.id);
            if (coreSwitch != null) {
                boolean nextLocked = !coreSwitch.isLocked();
                if (!GhostConfig.trySetLocked(coreSwitch, nextLocked)) {
                    AndroidUtilities.shakeViewSpring(view, -4);
                    return true;
                }
                updateItems(true);
                return true;
            }
        }
        return super.onLongClick(item, view, position, x, y);
    }

    @Nullable
    private static GhostConfig.CoreSwitch mapCoreSwitch(int id) {
        return switch (id) {
            case ID_SEND_READ_MESSAGES -> GhostConfig.CoreSwitch.READ_MESSAGE_PACKETS;
            case ID_SEND_READ_STORIES -> GhostConfig.CoreSwitch.READ_STORIES_PACKETS;
            case ID_SEND_ONLINE -> GhostConfig.CoreSwitch.ONLINE_PACKETS;
            case ID_SEND_UPLOAD_PROGRESS -> GhostConfig.CoreSwitch.UPLOAD_PROGRESS;
            case ID_SEND_OFFLINE_AFTER_ONLINE -> GhostConfig.CoreSwitch.OFFLINE_AFTER_ONLINE;
            default -> null;
        };
    }

    private static String getSilentModeLabel(int mode) {
        return switch (mode) {
            case GhostConfig.SILENT_SEND_IN_GHOST_MODE -> getString(R.string.SilentMessageInGhostMode);
            case GhostConfig.SILENT_SEND_ALWAYS -> getString(R.string.SilentMessageAlways);
            default -> getString(R.string.SilentMessageNever);
        };
    }
}
