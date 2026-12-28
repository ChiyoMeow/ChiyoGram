package io.github.chiyomeow.chiyogram.settings.screens.filters;

import static org.telegram.messenger.LocaleController.getString;

import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.View;

import androidx.annotation.NonNull;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.ActionBarMenuSubItem;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.SimpleActionBarMenu;
import org.telegram.ui.ActionBar.SimpleActionBarMenuItem;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.DialogsActivity;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;

import io.github.chiyomeow.chiyogram.features.filters.FilterCodec;
import io.github.chiyomeow.chiyogram.features.filters.FilterConfig;
import io.github.chiyomeow.chiyogram.features.filters.FilterEngine;
import io.github.chiyomeow.chiyogram.features.filters.model.ChatFilterEntry;
import io.github.chiyomeow.chiyogram.features.filters.model.CustomFilteredUser;
import io.github.chiyomeow.chiyogram.features.filters.model.FilterModel;
import io.github.chiyomeow.chiyogram.settings.base.BaseChiyoSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.components.SettingsItems;
import io.github.chiyomeow.chiyogram.settings.components.filters.FiltersChatCell;
import io.github.chiyomeow.chiyogram.settings.search.SettingsSearchIndex;
import io.github.chiyomeow.chiyogram.ui.dialogs.AlertHelper;

/**
 * Modern Telegram-Core-native Regex Filters & Shadow-Ban settings screen built on
 * {@link BaseChiyoSettingsActivity} ({@code UniversalFragment} + {@code SimpleActionBar} +
 * sectioned cards), replacing legacy {@code RegexFiltersSettingActivity}.
 */
public class RegexFiltersSettingsActivity extends BaseChiyoSettingsActivity {

    public static final String SCREEN_KEY = "filters";
    public static final int BASE_GUID = 19700;

    private static final int MENU_IMPORT = 1;
    private static final int MENU_EXPORT = 2;
    private static final int MENU_CLEAR = 3;

    private static final int ID_REGEX_FILTERS_ENABLED = 1;
    private static final int ID_REGEX_FILTERS_ENABLE_IN_CHATS = 2;
    private static final int ID_IGNORE_BLOCKED = 3;
    private static final int ID_SHARED_FILTERS_PAGE = 4;
    private static final int ID_SHADOW_BAN_PAGE = 5;
    private static final int ID_ADD_CHAT_FILTER = 6;
    private static final int ID_CHAT_FILTER_BASE = 1000;

    public static final SettingsSearchIndex.ScreenDescriptor SEARCH_DESCRIPTOR =
            new SettingsSearchIndex.ScreenDescriptor(
                    SCREEN_KEY,
                    Collections.emptyList(),
                    BASE_GUID,
                    R.drawable.msg_block,
                    R.string.RegexFilters,
                    Arrays.asList(
                            new SettingsSearchIndex.RowDescriptor(FilterConfig.KEY_REGEX_FILTERS_ENABLED, R.string.RegexFilters, 1),
                            new SettingsSearchIndex.RowDescriptor(FilterConfig.KEY_REGEX_FILTERS_ENABLE_IN_CHATS, R.string.RegexFiltersEnableInChats, 2),
                            new SettingsSearchIndex.RowDescriptor(FilterConfig.KEY_IGNORE_BLOCKED, R.string.IgnoreBlocked, 3),
                            new SettingsSearchIndex.RowDescriptor("RegexFiltersSharedHeader", R.string.RegexFiltersSharedHeader, 4),
                            new SettingsSearchIndex.RowDescriptor("ShadowBan", R.string.ShadowBan, 5)
                    ),
                    RegexFiltersSettingsActivity::new
            );

    @Override
    protected String getSettingsPrefix() {
        return SCREEN_KEY;
    }

    @Override
    protected CharSequence getTitle() {
        return getString(R.string.RegexFilters);
    }

    @Override
    protected void onViewCreated(Context context) {
        if (simpleActionBar != null) {
            SimpleActionBarMenu menu = simpleActionBar.createMenu();
            SimpleActionBarMenuItem menuItem = menu.addItem(0, R.drawable.ic_ab_other);
            menuItem.addSubItem(MENU_IMPORT, R.drawable.msg_photo_settings_solar, getString(R.string.RegexFiltersImport));
            menuItem.addSubItem(MENU_EXPORT, R.drawable.msg_instant_link_solar, getString(R.string.RegexFiltersExport));
            menuItem.addColoredGap();
            ActionBarMenuSubItem clearSub = menuItem.addSubItem(MENU_CLEAR, R.drawable.msg_clear, getString(R.string.ClearRegexFilters));
            int red = Theme.getColor(Theme.key_text_RedRegular);
            clearSub.setColors(red, red);
            clearSub.setSelectorColor(Theme.multAlpha(red, .12f));
        }
    }

    @Override
    protected void onActionBarItemClick(int id) {
        if (id == MENU_IMPORT) {
            importFromClipboard();
        } else if (id == MENU_EXPORT) {
            exportToClipboard();
        } else if (id == MENU_CLEAR) {
            confirmClearAll();
        }
    }

    @Override
    protected void buildItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        items.add(SettingsItems.header(getString(R.string.General)));
        addRow(items,
                SettingsItems.toggle(ID_REGEX_FILTERS_ENABLED, getString(R.string.RegexFilters),
                        FilterConfig.REGEX_FILTERS_ENABLED.get()),
                FilterConfig.KEY_REGEX_FILTERS_ENABLED,
                FilterConfig.REGEX_FILTERS_ENABLED);
        addRow(items,
                SettingsItems.toggle(ID_REGEX_FILTERS_ENABLE_IN_CHATS, getString(R.string.RegexFiltersEnableInChats),
                        FilterConfig.REGEX_FILTERS_ENABLE_IN_CHATS.get()),
                FilterConfig.KEY_REGEX_FILTERS_ENABLE_IN_CHATS,
                FilterConfig.REGEX_FILTERS_ENABLE_IN_CHATS);
        addRow(items,
                SettingsItems.toggle(ID_IGNORE_BLOCKED, getString(R.string.IgnoreBlocked),
                        FilterConfig.IGNORE_BLOCKED.get()),
                FilterConfig.KEY_IGNORE_BLOCKED,
                FilterConfig.IGNORE_BLOCKED);
        items.add(SettingsItems.shadow(null));

        items.add(SettingsItems.header(getString(R.string.RegexFiltersGlobalHeader)));
        addRow(items,
                SettingsItems.textValue(ID_SHARED_FILTERS_PAGE, getString(R.string.RegexFiltersSharedHeader),
                        String.valueOf(FilterEngine.getRegexFilters().size())),
                "RegexFiltersSharedHeader",
                null);
        int shadowBanCount = FilterEngine.getCustomFilteredUsersList().size() + FilterEngine.getBlockedChannelsCount();
        addRow(items,
                SettingsItems.textValue(ID_SHADOW_BAN_PAGE, getString(R.string.ShadowBan),
                        String.valueOf(shadowBanCount)),
                "ShadowBan",
                null);
        items.add(SettingsItems.shadow(null));

        items.add(SettingsItems.header(getString(R.string.RegexFiltersChatHeader)));
        items.add(UItem.asButton(ID_ADD_CHAT_FILTER, R.drawable.msg_add, getString(R.string.RegexFiltersAdd)).accent());

        ArrayList<ChatFilterEntry> chatEntries = checkChatFilters(FilterEngine.getChatFilterEntries());
        for (int i = 0; i < chatEntries.size(); i++) {
            ChatFilterEntry entry = chatEntries.get(i);
            int count = entry.filters != null ? entry.filters.size() : 0;
            items.add(FiltersChatCell.Factory.of(ID_CHAT_FILTER_BASE + i, entry.dialogId, count));
        }
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item == null) {
            return;
        }
        if (item.id == ID_REGEX_FILTERS_ENABLED) {
            FilterConfig.REGEX_FILTERS_ENABLED.set(!FilterConfig.REGEX_FILTERS_ENABLED.get());
            FilterEngine.invalidateFilteredCache();
            updateItems(true);
        } else if (item.id == ID_REGEX_FILTERS_ENABLE_IN_CHATS) {
            FilterConfig.REGEX_FILTERS_ENABLE_IN_CHATS.set(!FilterConfig.REGEX_FILTERS_ENABLE_IN_CHATS.get());
            FilterEngine.invalidateFilteredCache();
            updateItems(true);
        } else if (item.id == ID_IGNORE_BLOCKED) {
            FilterConfig.IGNORE_BLOCKED.set(!FilterConfig.IGNORE_BLOCKED.get());
            updateItems(true);
        } else if (item.id == ID_SHARED_FILTERS_PAGE) {
            presentFragment(new RegexSharedFiltersListActivity());
        } else if (item.id == ID_SHADOW_BAN_PAGE) {
            presentFragment(new ShadowBanListActivity());
        } else if (item.id == ID_ADD_CHAT_FILTER) {
            presentFragment(createDialogsPicker());
        } else if (item.id >= ID_CHAT_FILTER_BASE && item.object instanceof Long dialogId) {
            presentFragment(new RegexChatFiltersListActivity(dialogId));
        }
    }

    @Override
    protected void onConfigImported(String rowKey, Object value) {
        FilterEngine.invalidateFilteredCache();
    }

    private void importFromClipboard() {
        Context context = getContext();
        if (context == null) {
            return;
        }
        try {
            ClipboardManager clipboard = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
            CharSequence text = null;
            if (clipboard != null && clipboard.hasPrimaryClip()
                    && clipboard.getPrimaryClip() != null
                    && clipboard.getPrimaryClip().getItemCount() > 0) {
                text = clipboard.getPrimaryClip().getItemAt(0).coerceToText(context);
            }
            if (text == null) {
                AlertHelper.showToast("empty data");
                return;
            }
            long selfUserId = getUserConfig().getClientUserId();
            FilterCodec.ParsedTransferBundle bundle = FilterCodec.decodeTransferBundle(text.toString(), selfUserId);
            if (bundle.isEmpty()) {
                BulletinFactory.of(this).createSimpleBulletin(R.raw.error, getString(R.string.RegexFiltersImportError)).show();
                return;
            }

            if (!bundle.shared().isEmpty()) {
                ArrayList<FilterModel> currentShared = new ArrayList<>(FilterEngine.getRegexFilters());
                for (FilterModel incoming : bundle.shared()) {
                    boolean found = false;
                    for (FilterModel existing : currentShared) {
                        if (existing != null && existing.regex != null
                                && existing.regex.equals(incoming.regex)
                                && existing.caseInsensitive == incoming.caseInsensitive) {
                            existing.enabled = incoming.enabled;
                            found = true;
                            break;
                        }
                    }
                    if (!found) {
                        currentShared.add(incoming);
                    }
                }
                FilterEngine.saveFilter(currentShared);
            }

            if (!bundle.chats().isEmpty()) {
                ArrayList<ChatFilterEntry> currentChats = new ArrayList<>(checkChatFilters(FilterEngine.getChatFilterEntries()));
                for (ChatFilterEntry incomingEntry : bundle.chats()) {
                    ChatFilterEntry target = null;
                    for (ChatFilterEntry existingEntry : currentChats) {
                        if (existingEntry != null && existingEntry.dialogId == incomingEntry.dialogId) {
                            target = existingEntry;
                            break;
                        }
                    }
                    if (target == null) {
                        target = new ChatFilterEntry(incomingEntry.dialogId, new ArrayList<>());
                        currentChats.add(target);
                    }
                    if (target.filters == null) {
                        target.filters = new ArrayList<>();
                    }
                    if (incomingEntry.filters != null) {
                        for (FilterModel incoming : incomingEntry.filters) {
                            boolean found = false;
                            for (FilterModel existing : target.filters) {
                                if (existing != null && existing.regex != null
                                        && existing.regex.equals(incoming.regex)
                                        && existing.caseInsensitive == incoming.caseInsensitive) {
                                    existing.enabled = incoming.enabled;
                                    found = true;
                                    break;
                                }
                            }
                            if (!found) {
                                target.filters.add(incoming);
                            }
                        }
                    }
                }
                FilterEngine.saveChatFilterEntries(currentChats);
            }

            if (!bundle.customFilteredUsers().isEmpty()) {
                HashMap<Long, CustomFilteredUser> merged = new HashMap<>();
                for (CustomFilteredUser existing : FilterEngine.getCustomFilteredUsersDataList()) {
                    if (existing != null && existing.id > 0L && existing.id != selfUserId) {
                        merged.put(existing.id, existing);
                    }
                }
                for (CustomFilteredUser incoming : bundle.customFilteredUsers()) {
                    CustomFilteredUser target = merged.get(incoming.id);
                    if (target == null) {
                        target = new CustomFilteredUser(incoming.id);
                    }
                    if (incoming.accessHash != 0L) {
                        target.accessHash = incoming.accessHash;
                    }
                    if (!TextUtils.isEmpty(incoming.username)) {
                        target.username = incoming.username;
                    }
                    if (!TextUtils.isEmpty(incoming.displayName)) {
                        target.displayName = incoming.displayName;
                    }
                    merged.put(target.id, target);
                }
                FilterEngine.setCustomFilteredUsersData(new ArrayList<>(merged.values()));
            }

            if (!bundle.blockedChannels().isEmpty()) {
                HashSet<Long> merged = new HashSet<>(FilterEngine.getAllBlockedChannelsList());
                merged.addAll(bundle.blockedChannels());
                FilterEngine.setBlockedChannels(new ArrayList<>(merged));
            }

            updateItems(true);
            BulletinFactory.of(this).createSimpleBulletin(R.raw.done, getString(R.string.RegexFiltersImportSuccess)).show();
        } catch (Exception e) {
            FileLog.e(e);
            BulletinFactory.of(this).createSimpleBulletin(R.raw.error, getString(R.string.RegexFiltersImportError)).show();
        }
    }

    private void exportToClipboard() {
        try {
            String json = FilterCodec.encodeTransferBundle(
                    FilterEngine.getRegexFilters(),
                    checkChatFilters(FilterEngine.getChatFilterEntries()),
                    FilterEngine.getCustomFilteredUsersDataList(),
                    FilterEngine.getAllBlockedChannelsList()
            );
            AndroidUtilities.addToClipboard(json);
            BulletinFactory.of(this).createCopyLinkBulletin().show();
        } catch (Exception e) {
            FileLog.e(e);
            BulletinFactory.of(this).createSimpleBulletin(R.raw.error, getString(R.string.RegexFiltersExportError)).show();
        }
    }

    private void confirmClearAll() {
        Context context = getContext();
        if (context == null) {
            return;
        }
        new AlertDialog.Builder(context, getResourceProvider())
                .setTitle(getString(R.string.ClearRegexFilters))
                .setMessage(getString(R.string.ClearRegexFiltersAlertMessage))
                .setNegativeButton(getString(R.string.Cancel), null)
                .setPositiveButton(getString(R.string.Clear), (dialog, which) -> {
                    FilterEngine.clearAllFilters();
                    updateItems(true);
                })
                .makeRed(AlertDialog.BUTTON_POSITIVE)
                .show();
    }

    @NonNull
    private DialogsActivity createDialogsPicker() {
        Bundle b = new Bundle();
        b.putBoolean("onlySelect", true);
        b.putBoolean("allowGlobalSearch", false);
        b.putBoolean("checkCanWrite", false);
        DialogsActivity activity = new DialogsActivity(b);
        activity.setDelegate((fragment, did, message, param, notify, scheduleDate, scheduleRepeatPeriod, topicsFragment) -> {
            if (did != null && !did.isEmpty()) {
                long dialogId = did.get(0).dialogId;
                parentLayout.removeFragmentFromStack(fragment, true);
                presentFragment(new RegexFilterEditActivity(dialogId));
                return true;
            }
            return false;
        });
        return activity;
    }

    private ArrayList<ChatFilterEntry> checkChatFilters(ArrayList<ChatFilterEntry> chatEntries) {
        if (chatEntries == null || chatEntries.isEmpty()) {
            return new ArrayList<>();
        }
        ArrayList<ChatFilterEntry> valid = new ArrayList<>();
        MessagesController mc = MessagesController.getInstance(UserConfig.selectedAccount);
        for (ChatFilterEntry entry : chatEntries) {
            if (entry == null) {
                continue;
            }
            if (entry.dialogId > 0) {
                if (mc.getUser(entry.dialogId) != null) {
                    valid.add(entry);
                }
            } else if (mc.getChat(-entry.dialogId) != null) {
                valid.add(entry);
            }
        }
        return valid;
    }
}
