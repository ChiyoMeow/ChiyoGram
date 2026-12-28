package io.github.chiyomeow.chiyogram.features.filters;

import android.text.TextUtils;

import androidx.annotation.Nullable;

import org.telegram.messenger.Emoji;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;

import io.github.chiyomeow.chiyogram.features.filters.model.ChatFilterEntry;
import io.github.chiyomeow.chiyogram.features.filters.model.CustomFilteredUser;
import io.github.chiyomeow.chiyogram.features.filters.model.FilterModel;
import io.github.chiyomeow.chiyogram.utils.text.MessagePlainTextExtractor;

/**
 * Regex message filter, dialog exclusion, and shadow-ban engine replacing legacy
 * {@code tw.nekomimi.nekogram.filters.AyuFilter}.
 *
 * <p>Uses {@link FilterCodec} (JDK 21 Gson-safe, corrupted-JSON tolerant) and {@link FilterCache}
 * (account-isolated, single-vs-album isolated, and sibling-edit aware).
 */
public final class FilterEngine {

    private static final Object CACHE_LOCK = new Object();
    private static final FilterCache FILTER_CACHE = new FilterCache();

    private static volatile ArrayList<FilterModel> filterModels;
    private static volatile ArrayList<ChatFilterEntry> chatFilterEntries;
    private static volatile HashSet<Long> excludedDialogs;
    private static volatile HashSet<Long> blockedChannels;
    private static volatile HashSet<Long> customFilteredUsers;
    private static volatile HashMap<Long, CustomFilteredUser> customFilteredUsersData;

    private FilterEngine() {
    }

    public static ArrayList<FilterModel> getRegexFilters() {
        ArrayList<FilterModel> current = filterModels;
        if (current == null) {
            synchronized (CACHE_LOCK) {
                current = filterModels;
                if (current == null) {
                    FilterCodec.DecodedList<FilterModel> decoded =
                            FilterCodec.decodeSharedFilters(FilterConfig.REGEX_FILTERS_DATA.get());
                    current = decoded.items();
                    if (decoded.migrated()) {
                        FilterConfig.REGEX_FILTERS_DATA.set(FilterCodec.encodeSharedFilters(current));
                    }
                    filterModels = current;
                }
            }
        }
        return current;
    }

    public static void addFilter(String text, boolean caseInsensitive) {
        ArrayList<FilterModel> list = new ArrayList<>(getRegexFilters());
        list.add(0, new FilterModel(text, caseInsensitive, true));
        saveFilter(list);
    }

    public static void editFilter(int filterIdx, String text, boolean caseInsensitive) {
        ArrayList<FilterModel> list = new ArrayList<>(getRegexFilters());
        if (filterIdx < 0 || filterIdx >= list.size()) {
            return;
        }
        FilterModel filterModel = list.get(filterIdx);
        filterModel.regex = text;
        filterModel.caseInsensitive = caseInsensitive;
        saveFilter(list);
    }

    public static void saveFilter(ArrayList<FilterModel> models) {
        FilterConfig.REGEX_FILTERS_DATA.set(FilterCodec.encodeSharedFilters(models));
        rebuildCache();
    }

    public static void removeFilter(int filterIdx) {
        ArrayList<FilterModel> list = new ArrayList<>(getRegexFilters());
        if (filterIdx < 0 || filterIdx >= list.size()) {
            return;
        }
        list.remove(filterIdx);
        saveFilter(list);
    }

    @Nullable
    public static CharSequence getMessageText(
            @Nullable MessageObject selectedObject,
            @Nullable MessageObject.GroupedMessages selectedObjectGroup
    ) {
        if (selectedObject == null) {
            return null;
        }
        CharSequence messageText = null;
        if (selectedObject.type != MessageObject.TYPE_EMOJIS
                && selectedObject.type != MessageObject.TYPE_ANIMATED_STICKER
                && selectedObject.type != MessageObject.TYPE_STICKER) {
            messageText = MessagePlainTextExtractor.getMessagePlainTextFull(selectedObject, selectedObjectGroup);
            if (TextUtils.isEmpty(messageText) || Emoji.fullyConsistsOfEmojis(messageText)) {
                messageText = null;
            }
            if (selectedObject.translated || selectedObject.isRestrictedMessage) {
                messageText = null;
            }
        }
        CharSequence buttonsText = MessagePlainTextExtractor.getInlineKeyboardText(selectedObject.messageOwner);
        if (TextUtils.isEmpty(messageText)) {
            return buttonsText;
        }
        if (TextUtils.isEmpty(buttonsText)) {
            return messageText;
        }
        return new StringBuilder(messageText).append('\n').append(buttonsText);
    }

    public static void rebuildCache() {
        synchronized (CACHE_LOCK) {
            filterModels = null;
            chatFilterEntries = null;
            excludedDialogs = null;
            blockedChannels = null;
            customFilteredUsers = null;
            customFilteredUsersData = null;
            FILTER_CACHE.clearAll();
        }
    }

    public static void invalidateFilteredCache() {
        synchronized (CACHE_LOCK) {
            FILTER_CACHE.clearAll();
        }
    }

    public static void onAccountLogout(int accountId) {
        FILTER_CACHE.clearAccount(accountId);
    }

    public static void onMessageEdited(int accountId, long dialogId, int msgId) {
        FILTER_CACHE.invalidateMessage(accountId, dialogId, msgId);
    }

    public static void onMessageEdited(int msgId, long dialogId) {
        FILTER_CACHE.invalidateMessageAllAccounts(dialogId, msgId);
    }

    /**
     * Pure-JVM testable evaluation path backed by {@link FilterConfig} and {@link FilterCache}.
     * When {@code albumMemberIds} is non-null and non-empty, uses the album cache namespace so
     * single-message evaluations never pollute grouped-album results.
     */
    public static boolean evaluateText(
            int accountId,
            long dialogId,
            int msgId,
            @Nullable int[] albumMemberIds,
            @Nullable CharSequence text
    ) {
        if (!FilterConfig.REGEX_FILTERS_ENABLED.get()) {
            return false;
        }
        if (text == null || text.length() == 0) {
            return false;
        }

        getRegexFilters();
        getChatFilterEntries();

        if (isDialogExcluded(dialogId)) {
            return false;
        }

        boolean isAlbum = albumMemberIds != null && albumMemberIds.length > 0;
        Boolean cached = isAlbum
                ? FILTER_CACHE.getAlbum(accountId, dialogId, albumMemberIds)
                : FILTER_CACHE.getSingle(accountId, dialogId, msgId);
        if (cached != null) {
            return cached;
        }

        boolean matched = matchesActiveRules(text, dialogId);
        if (isAlbum) {
            FILTER_CACHE.putAlbum(accountId, dialogId, albumMemberIds, matched);
        } else {
            FILTER_CACHE.putSingle(accountId, dialogId, msgId, matched);
        }
        return matched;
    }

    public static boolean isFiltered(
            @Nullable MessageObject msg,
            @Nullable MessageObject.GroupedMessages group
    ) {
        if (!FilterConfig.REGEX_FILTERS_ENABLED.get()) {
            return false;
        }
        if (msg == null || msg.isOutOwner()) {
            return false;
        }
        CharSequence text = getMessageText(msg, group);
        if (TextUtils.isEmpty(text)) {
            return false;
        }
        int[] albumMemberIds = null;
        if (group != null && group.messages != null && !group.messages.isEmpty()) {
            albumMemberIds = new int[group.messages.size()];
            for (int i = 0; i < group.messages.size(); i++) {
                albumMemberIds[i] = group.messages.get(i).getId();
            }
        }
        return evaluateText(msg.currentAccount, msg.getDialogId(), msg.getId(), albumMemberIds, text);
    }

    private static boolean matchesActiveRules(CharSequence text, long dialogId) {
        ArrayList<ChatFilterEntry> chats = chatFilterEntries;
        if (chats != null) {
            for (ChatFilterEntry entry : chats) {
                if (entry.dialogId == dialogId) {
                    if (entry.filters != null) {
                        for (FilterModel model : entry.filters) {
                            if (!model.enabled) {
                                continue;
                            }
                            if (model.pattern != null && model.pattern.matcher(text).find()) {
                                return true;
                            }
                        }
                    }
                    break;
                }
            }
        }

        boolean isPrivateDialog = dialogId > 0;
        if (isPrivateDialog && !FilterConfig.REGEX_FILTERS_ENABLE_IN_CHATS.get()) {
            return false;
        }

        ArrayList<FilterModel> globals = filterModels;
        if (globals != null) {
            for (FilterModel model : globals) {
                if (!model.enabled) {
                    continue;
                }
                if (model.pattern != null && model.pattern.matcher(text).find()) {
                    return true;
                }
            }
        }
        return false;
    }

    public static ArrayList<ChatFilterEntry> getChatFilterEntries() {
        ArrayList<ChatFilterEntry> current = chatFilterEntries;
        if (current == null) {
            synchronized (CACHE_LOCK) {
                current = chatFilterEntries;
                if (current == null) {
                    FilterCodec.DecodedList<ChatFilterEntry> decoded =
                            FilterCodec.decodeChatFilterEntries(FilterConfig.REGEX_CHAT_FILTERS_DATA.get());
                    current = decoded.items();
                    if (decoded.migrated()) {
                        FilterConfig.REGEX_CHAT_FILTERS_DATA.set(FilterCodec.encodeChatFilterEntries(current));
                    }
                    chatFilterEntries = current;
                }
            }
        }
        return current;
    }

    public static void saveChatFilterEntries(ArrayList<ChatFilterEntry> entries) {
        FilterConfig.REGEX_CHAT_FILTERS_DATA.set(FilterCodec.encodeChatFilterEntries(entries));
        rebuildCache();
    }

    public static ArrayList<FilterModel> getChatFiltersForDialog(long dialogId) {
        for (ChatFilterEntry entry : getChatFilterEntries()) {
            if (entry.dialogId == dialogId) {
                return entry.filters != null ? entry.filters : new ArrayList<>();
            }
        }
        return new ArrayList<>();
    }

    public static void addChatFilter(long dialogId, String text, boolean caseInsensitive) {
        ArrayList<ChatFilterEntry> entries = new ArrayList<>(getChatFilterEntries());
        ChatFilterEntry target = null;
        for (ChatFilterEntry entry : entries) {
            if (entry.dialogId == dialogId) {
                target = entry;
                break;
            }
        }
        if (target == null) {
            target = new ChatFilterEntry(dialogId, new ArrayList<>());
            entries.add(target);
        }
        if (target.filters == null) {
            target.filters = new ArrayList<>();
        }
        target.filters.add(0, new FilterModel(text, caseInsensitive, true));
        saveChatFilterEntries(entries);
    }

    public static void editChatFilter(long dialogId, int filterIdx, String text, boolean caseInsensitive) {
        ArrayList<ChatFilterEntry> entries = new ArrayList<>(getChatFilterEntries());
        for (ChatFilterEntry entry : entries) {
            if (entry.dialogId == dialogId) {
                if (entry.filters != null && filterIdx >= 0 && filterIdx < entry.filters.size()) {
                    FilterModel fm = entry.filters.get(filterIdx);
                    fm.regex = text;
                    fm.caseInsensitive = caseInsensitive;
                    saveChatFilterEntries(entries);
                }
                return;
            }
        }
    }

    public static void removeChatFilter(long dialogId, int filterIdx) {
        ArrayList<ChatFilterEntry> entries = new ArrayList<>(getChatFilterEntries());
        for (int i = 0; i < entries.size(); i++) {
            ChatFilterEntry entry = entries.get(i);
            if (entry.dialogId == dialogId) {
                if (entry.filters != null && filterIdx >= 0 && filterIdx < entry.filters.size()) {
                    entry.filters.remove(filterIdx);
                    if (entry.filters.isEmpty()) {
                        entries.remove(i);
                    }
                    saveChatFilterEntries(entries);
                }
                return;
            }
        }
    }

    private static HashSet<Long> getExcludedDialogs() {
        HashSet<Long> current = excludedDialogs;
        if (current == null) {
            synchronized (CACHE_LOCK) {
                current = excludedDialogs;
                if (current == null) {
                    current = FilterCodec.decodeLongSet(FilterConfig.REGEX_FILTERS_EXCLUDED_DIALOGS.get());
                    excludedDialogs = current;
                }
            }
        }
        return current;
    }

    public static boolean isDialogExcluded(long dialogId) {
        return getExcludedDialogs().contains(dialogId);
    }

    public static void setDialogExcluded(long dialogId, boolean excluded) {
        HashSet<Long> set = new HashSet<>(getExcludedDialogs());
        boolean changed = excluded ? set.add(dialogId) : set.remove(dialogId);
        if (changed) {
            FilterConfig.REGEX_FILTERS_EXCLUDED_DIALOGS.set(FilterCodec.encodeLongSet(set, false, false));
            synchronized (CACHE_LOCK) {
                excludedDialogs = set;
            }
            FILTER_CACHE.invalidateDialogAllAccounts(dialogId);
        }
    }

    public static void clearAllFilters() {
        FilterConfig.REGEX_FILTERS_DATA.set("[]");
        FilterConfig.REGEX_CHAT_FILTERS_DATA.set("[]");
        FilterConfig.REGEX_FILTERS_EXCLUDED_DIALOGS.set("[]");
        FilterConfig.CUSTOM_FILTERED_USERS_DATA.set("[]");
        rebuildCache();
    }

    private static HashSet<Long> getBlockedChannels() {
        HashSet<Long> current = blockedChannels;
        if (current == null) {
            synchronized (CACHE_LOCK) {
                current = blockedChannels;
                if (current == null) {
                    current = FilterCodec.decodeLongSet(FilterConfig.BLOCKED_CHANNELS_DATA.get());
                    blockedChannels = current;
                }
            }
        }
        return current;
    }

    private static void saveBlockedChannels(HashSet<Long> ids) {
        HashSet<Long> normalized = new HashSet<>();
        if (ids != null) {
            for (Long id : ids) {
                if (id != null && id < 0L) {
                    normalized.add(id);
                }
            }
        }
        FilterConfig.BLOCKED_CHANNELS_DATA.set(FilterCodec.encodeLongSet(normalized, true, true));
        synchronized (CACHE_LOCK) {
            blockedChannels = normalized;
        }
    }

    public static boolean isBlockedChannel(long dialogId) {
        return FilterConfig.IGNORE_BLOCKED.get() && getBlockedChannels().contains(dialogId);
    }

    public static boolean isCustomFilteredPeer(long peerId) {
        return FilterConfig.IGNORE_BLOCKED.get() && peerId > 0L && getCustomFilteredUsers().contains(peerId);
    }

    public static void blockPeer(long dialogId) {
        HashSet<Long> set = new HashSet<>(getBlockedChannels());
        if (set.add(dialogId)) {
            saveBlockedChannels(set);
        }
    }

    public static void unblockPeer(long dialogId) {
        HashSet<Long> set = new HashSet<>(getBlockedChannels());
        if (set.remove(dialogId)) {
            saveBlockedChannels(set);
        }
    }

    public static ArrayList<Long> getBlockedChannelsList() {
        return checkBlockedChannels(getBlockedChannels());
    }

    public static ArrayList<Long> getAllBlockedChannelsList() {
        ArrayList<Long> list = new ArrayList<>(getBlockedChannels());
        Collections.sort(list);
        return list;
    }

    public static int getBlockedChannelsCount() {
        return getBlockedChannels().size();
    }

    public static void clearBlockedChannels() {
        saveBlockedChannels(new HashSet<>());
    }

    public static void setBlockedChannels(ArrayList<Long> dialogIds) {
        HashSet<Long> set = new HashSet<>();
        if (dialogIds != null) {
            for (Long dialogId : dialogIds) {
                if (dialogId != null && dialogId < 0L) {
                    set.add(dialogId);
                }
            }
        }
        saveBlockedChannels(set);
    }

    public static ArrayList<Long> checkBlockedChannels(HashSet<Long> blockedChannelsSet) {
        if (blockedChannelsSet == null || blockedChannelsSet.isEmpty()) {
            return new ArrayList<>();
        }
        ArrayList<Long> filtered = new ArrayList<>();
        try {
            MessagesController mc = MessagesController.getInstance(UserConfig.selectedAccount);
            MessagesStorage ms = MessagesStorage.getInstance(UserConfig.selectedAccount);
            for (Long did : blockedChannelsSet) {
                if (did == null || did >= 0L) {
                    continue;
                }
                TLRPC.Chat chat = mc.getChat(-did);
                if (chat == null) {
                    chat = ms.getChatSync(-did);
                }
                if (chat != null) {
                    filtered.add(did);
                    mc.putChat(chat, true);
                }
            }
        } catch (Exception e) {
            FileLog.e(e);
        }
        return filtered;
    }

    private static void ensureCustomFilteredUsersLoaded() {
        if (customFilteredUsers != null && customFilteredUsersData != null) {
            return;
        }
        synchronized (CACHE_LOCK) {
            if (customFilteredUsers != null && customFilteredUsersData != null) {
                return;
            }
            FilterCodec.DecodedCustomUsers decoded =
                    FilterCodec.decodeCustomFilteredUsers(FilterConfig.CUSTOM_FILTERED_USERS_DATA.get());
            customFilteredUsers = decoded.ids();
            customFilteredUsersData = decoded.dataById();
        }
    }

    private static HashSet<Long> getCustomFilteredUsers() {
        ensureCustomFilteredUsersLoaded();
        return customFilteredUsers;
    }

    private static HashMap<Long, CustomFilteredUser> getCustomFilteredUsersDataMap() {
        ensureCustomFilteredUsersLoaded();
        return customFilteredUsersData;
    }

    private static void saveCustomFilteredUsers(HashSet<Long> ids, HashMap<Long, CustomFilteredUser> dataMap) {
        HashMap<Long, CustomFilteredUser> resultMap = new HashMap<>();
        if (ids != null) {
            for (Long id : ids) {
                if (id == null || id <= 0L) {
                    continue;
                }
                CustomFilteredUser user = dataMap != null ? dataMap.get(id) : null;
                if (user == null) {
                    user = new CustomFilteredUser(id);
                }
                resultMap.put(user.id, user);
            }
        }
        FilterConfig.CUSTOM_FILTERED_USERS_DATA.set(
                FilterCodec.encodeCustomFilteredUsers(resultMap.keySet(), resultMap));
        synchronized (CACHE_LOCK) {
            customFilteredUsers = new HashSet<>(resultMap.keySet());
            customFilteredUsersData = resultMap;
        }
    }

    public static ArrayList<Long> getCustomFilteredUsersList() {
        ArrayList<Long> list = new ArrayList<>(getCustomFilteredUsers());
        Collections.sort(list);
        return list;
    }

    public static ArrayList<CustomFilteredUser> getCustomFilteredUsersDataList() {
        HashMap<Long, CustomFilteredUser> map = getCustomFilteredUsersDataMap();
        ArrayList<Long> sortedIds = getCustomFilteredUsersList();
        ArrayList<CustomFilteredUser> list = new ArrayList<>(sortedIds.size());
        for (Long id : sortedIds) {
            if (id == null || id <= 0L) {
                continue;
            }
            CustomFilteredUser item = map.get(id);
            if (item == null) {
                item = new CustomFilteredUser(id);
            }
            list.add(item);
        }
        return list;
    }

    @Nullable
    public static CustomFilteredUser getCustomFilteredUser(long userId) {
        if (userId <= 0L) {
            return null;
        }
        return getCustomFilteredUsersDataMap().get(userId);
    }

    public static void setCustomFilteredUsersData(ArrayList<CustomFilteredUser> users) {
        HashSet<Long> ids = new HashSet<>();
        HashMap<Long, CustomFilteredUser> map = new HashMap<>();
        if (users != null) {
            for (CustomFilteredUser item : users) {
                if (item != null && item.id > 0L) {
                    ids.add(item.id);
                    map.put(item.id, item);
                }
            }
        }
        saveCustomFilteredUsers(ids, map);
    }

    public static void setCustomFilteredUsers(ArrayList<Long> ids) {
        HashSet<Long> set = new HashSet<>();
        HashMap<Long, CustomFilteredUser> current = new HashMap<>(getCustomFilteredUsersDataMap());
        HashMap<Long, CustomFilteredUser> data = new HashMap<>();
        if (ids != null) {
            for (Long id : ids) {
                if (id != null && id > 0L) {
                    set.add(id);
                    CustomFilteredUser item = current.get(id);
                    if (item == null) {
                        item = new CustomFilteredUser(id);
                    }
                    data.put(id, item);
                }
            }
        }
        saveCustomFilteredUsers(set, data);
    }

    public static void updateCustomFilteredUserFromLocalUser(@Nullable TLRPC.User user) {
        if (user == null || user.id <= 0L || !getCustomFilteredUsers().contains(user.id)) {
            return;
        }
        HashSet<Long> ids = new HashSet<>(getCustomFilteredUsers());
        HashMap<Long, CustomFilteredUser> map = new HashMap<>(getCustomFilteredUsersDataMap());
        CustomFilteredUser current = map.get(user.id);
        if (current == null) {
            current = new CustomFilteredUser(user.id);
        }
        boolean changed = false;
        String username = UserObject.getPublicUsername(user);
        String displayName = UserObject.getUserName(user);
        if (user.access_hash != 0L && current.accessHash != user.access_hash) {
            current.accessHash = user.access_hash;
            changed = true;
        }
        if (!TextUtils.equals(current.username, username)) {
            current.username = username;
            changed = true;
        }
        if (!TextUtils.equals(current.displayName, displayName)) {
            current.displayName = displayName;
            changed = true;
        }
        if (changed) {
            map.put(user.id, current);
            saveCustomFilteredUsers(ids, map);
        }
    }
}
