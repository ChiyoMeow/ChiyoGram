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
import java.util.List;
import java.util.Set;

import io.github.chiyomeow.chiyogram.features.filters.model.ChatFilterEntry;
import io.github.chiyomeow.chiyogram.features.filters.model.CustomFilteredUser;
import io.github.chiyomeow.chiyogram.features.filters.model.FilterModel;
import io.github.chiyomeow.chiyogram.utils.text.MessagePlainTextExtractor;

/**
 * Regex message filter, dialog exclusion, and shadow-ban engine replacing legacy
 * {@code tw.nekomimi.nekogram.filters.AyuFilter}.
 *
 * <p>Uses immutable {@link FilterRulesSnapshot} publications and generation-guarded cache commits
 * under a single synchronization boundary so concurrent reads, rule edits, cache rebuilds,
 * message edits, and account logouts never trigger {@link NullPointerException},
 * {@link java.util.ConcurrentModificationException}, or stale cache writes.
 */
public final class FilterEngine {

    private static final Object STATE_LOCK = new Object();
    private static final FilterCache FILTER_CACHE = new FilterCache();

    private static volatile FilterRulesSnapshot currentSnapshot;
    private static long cacheEpoch = 0L;

    // Package-private deterministic interleaving hooks for JVM concurrency tests.
    static volatile Runnable onBeforeRuleMatchForTesting;
    static volatile Runnable onAfterRuleMatchBeforeCacheCommitForTesting;

    private FilterEngine() {
    }

    private static FilterRulesSnapshot getSnapshot() {
        FilterRulesSnapshot snap = currentSnapshot;
        if (snap != null) {
            return snap;
        }
        synchronized (STATE_LOCK) {
            return ensureSnapshotLocked();
        }
    }

    private static FilterRulesSnapshot ensureSnapshotLocked() {
        FilterRulesSnapshot snap = currentSnapshot;
        if (snap != null) {
            return snap;
        }
        FilterCodec.DecodedList<FilterModel> sharedDecoded =
                FilterCodec.decodeSharedFilters(FilterConfig.REGEX_FILTERS_DATA.get());
        if (sharedDecoded.migrated()) {
            FilterConfig.REGEX_FILTERS_DATA.set(FilterCodec.encodeSharedFilters(sharedDecoded.items()));
        }

        FilterCodec.DecodedList<ChatFilterEntry> chatsDecoded =
                FilterCodec.decodeChatFilterEntries(FilterConfig.REGEX_CHAT_FILTERS_DATA.get());
        if (chatsDecoded.migrated()) {
            FilterConfig.REGEX_CHAT_FILTERS_DATA.set(FilterCodec.encodeChatFilterEntries(chatsDecoded.items()));
        }

        HashSet<Long> excluded = FilterCodec.decodeLongSet(FilterConfig.REGEX_FILTERS_EXCLUDED_DIALOGS.get());
        HashSet<Long> blocked = FilterCodec.decodeLongSet(FilterConfig.BLOCKED_CHANNELS_DATA.get());
        FilterCodec.DecodedCustomUsers customUsers =
                FilterCodec.decodeCustomFilteredUsers(FilterConfig.CUSTOM_FILTERED_USERS_DATA.get());

        snap = new FilterRulesSnapshot(
                cacheEpoch,
                sharedDecoded.items(),
                chatsDecoded.items(),
                excluded,
                blocked,
                customUsers.ids(),
                customUsers.dataById()
        );
        currentSnapshot = snap;
        return snap;
    }

    public static ArrayList<FilterModel> getRegexFilters() {
        return getSnapshot().copySharedFilters();
    }

    public static void addFilter(String text, boolean caseInsensitive) {
        synchronized (STATE_LOCK) {
            FilterRulesSnapshot snap = ensureSnapshotLocked();
            ArrayList<FilterModel> list = snap.copySharedFilters();
            FilterModel created = new FilterModel(text, caseInsensitive, true);
            created.buildPattern();
            list.add(0, created);
            saveFilterLocked(snap, list);
        }
    }

    public static void editFilter(int filterIdx, String text, boolean caseInsensitive) {
        synchronized (STATE_LOCK) {
            FilterRulesSnapshot snap = ensureSnapshotLocked();
            ArrayList<FilterModel> list = snap.copySharedFilters();
            if (filterIdx < 0 || filterIdx >= list.size()) {
                return;
            }
            FilterModel filterModel = list.get(filterIdx);
            filterModel.regex = text;
            filterModel.caseInsensitive = caseInsensitive;
            filterModel.buildPattern();
            saveFilterLocked(snap, list);
        }
    }

    public static void saveFilter(ArrayList<FilterModel> models) {
        synchronized (STATE_LOCK) {
            FilterRulesSnapshot snap = ensureSnapshotLocked();
            saveFilterLocked(snap, models);
        }
    }

    private static void saveFilterLocked(FilterRulesSnapshot snap, @Nullable List<FilterModel> models) {
        ArrayList<FilterModel> sanitized = FilterRulesSnapshot.deepCopyFilterModels(models);
        for (FilterModel model : sanitized) {
            model.buildPattern();
        }
        FilterConfig.REGEX_FILTERS_DATA.set(FilterCodec.encodeSharedFilters(sanitized));
        cacheEpoch++;
        currentSnapshot = snap.withSharedFilters(cacheEpoch, sanitized);
        FILTER_CACHE.clearAll();
    }

    public static void removeFilter(int filterIdx) {
        synchronized (STATE_LOCK) {
            FilterRulesSnapshot snap = ensureSnapshotLocked();
            ArrayList<FilterModel> list = snap.copySharedFilters();
            if (filterIdx < 0 || filterIdx >= list.size()) {
                return;
            }
            list.remove(filterIdx);
            saveFilterLocked(snap, list);
        }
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
        CharSequence buttonsText = null;
        if (selectedObjectGroup != null && selectedObjectGroup.messages != null && !selectedObjectGroup.messages.isEmpty()) {
            List<MessagePlainTextExtractor.IndexedText> buttonParts = new ArrayList<>(selectedObjectGroup.messages.size());
            for (MessageObject member : selectedObjectGroup.messages) {
                if (member != null) {
                    buttonParts.add(new MessagePlainTextExtractor.IndexedText(
                            member.getId(),
                            MessagePlainTextExtractor.getInlineKeyboardText(member.messageOwner)
                    ));
                }
            }
            MessagePlainTextExtractor.IndexedText selectedButtons = new MessagePlainTextExtractor.IndexedText(
                    selectedObject.getId(),
                    MessagePlainTextExtractor.getInlineKeyboardText(selectedObject.messageOwner)
            );
            String combinedButtons = MessagePlainTextExtractor.normalizeAlbumTexts(buttonParts, selectedButtons);
            if (!combinedButtons.isEmpty()) {
                buttonsText = combinedButtons;
            }
        } else {
            buttonsText = MessagePlainTextExtractor.getInlineKeyboardText(selectedObject.messageOwner);
        }
        if (TextUtils.isEmpty(messageText)) {
            return buttonsText;
        }
        if (TextUtils.isEmpty(buttonsText)) {
            return messageText;
        }
        return new StringBuilder(messageText).append('\n').append(buttonsText);
    }

    public static void rebuildCache() {
        synchronized (STATE_LOCK) {
            cacheEpoch++;
            currentSnapshot = null;
            FILTER_CACHE.clearAll();
        }
    }

    public static void invalidateFilteredCache() {
        synchronized (STATE_LOCK) {
            cacheEpoch++;
            FILTER_CACHE.clearAll();
        }
    }

    public static void onAccountLogout(int accountId) {
        synchronized (STATE_LOCK) {
            cacheEpoch++;
            FILTER_CACHE.clearAccount(accountId);
        }
    }

    public static void onMessageEdited(int accountId, long dialogId, int msgId) {
        synchronized (STATE_LOCK) {
            cacheEpoch++;
            FILTER_CACHE.invalidateMessage(accountId, dialogId, msgId);
        }
    }

    public static void onMessageEdited(int msgId, long dialogId) {
        synchronized (STATE_LOCK) {
            cacheEpoch++;
            FILTER_CACHE.invalidateMessageAllAccounts(dialogId, msgId);
        }
    }

    /**
     * Pure-JVM testable evaluation path backed by {@link FilterConfig}, immutable
     * {@link FilterRulesSnapshot}, and epoch-guarded {@link FilterCache}.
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

        boolean isAlbum = albumMemberIds != null && albumMemberIds.length > 0;
        FilterRulesSnapshot snap;
        long capturedEpoch;
        boolean enableInChats;
        synchronized (STATE_LOCK) {
            snap = ensureSnapshotLocked();
            capturedEpoch = cacheEpoch;
            enableInChats = FilterConfig.REGEX_FILTERS_ENABLE_IN_CHATS.get();

            if (snap.excludedDialogs.contains(dialogId)) {
                return false;
            }

            Boolean cached = isAlbum
                    ? FILTER_CACHE.getAlbum(accountId, dialogId, albumMemberIds)
                    : FILTER_CACHE.getSingle(accountId, dialogId, msgId);
            if (cached != null) {
                return cached;
            }
        }

        Runnable beforeMatch = onBeforeRuleMatchForTesting;
        if (beforeMatch != null) {
            beforeMatch.run();
        }

        boolean matched = matchesActiveRules(snap, enableInChats, text, dialogId);

        Runnable beforeCommit = onAfterRuleMatchBeforeCacheCommitForTesting;
        if (beforeCommit != null) {
            beforeCommit.run();
        }

        synchronized (STATE_LOCK) {
            if (cacheEpoch == capturedEpoch) {
                if (isAlbum) {
                    FILTER_CACHE.putAlbum(accountId, dialogId, albumMemberIds, matched);
                } else {
                    FILTER_CACHE.putSingle(accountId, dialogId, msgId, matched);
                }
            }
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

    private static boolean matchesActiveRules(
            FilterRulesSnapshot snap,
            boolean enableInChats,
            CharSequence text,
            long dialogId
    ) {
        List<FilterModel> chatFilters = snap.chatFiltersByDialog.get(dialogId);
        if (chatFilters != null) {
            for (FilterModel model : chatFilters) {
                if (!model.enabled) {
                    continue;
                }
                if (model.pattern != null && model.pattern.matcher(text).find()) {
                    return true;
                }
            }
        }

        boolean isPrivateDialog = dialogId > 0;
        if (isPrivateDialog && !enableInChats) {
            return false;
        }

        for (FilterModel model : snap.sharedFilters) {
            if (!model.enabled) {
                continue;
            }
            if (model.pattern != null && model.pattern.matcher(text).find()) {
                return true;
            }
        }
        return false;
    }

    public static ArrayList<ChatFilterEntry> getChatFilterEntries() {
        return getSnapshot().copyChatFilterEntries();
    }

    public static void saveChatFilterEntries(ArrayList<ChatFilterEntry> entries) {
        synchronized (STATE_LOCK) {
            FilterRulesSnapshot snap = ensureSnapshotLocked();
            saveChatFilterEntriesLocked(snap, entries);
        }
    }

    private static void saveChatFilterEntriesLocked(
            FilterRulesSnapshot snap,
            @Nullable List<ChatFilterEntry> entries
    ) {
        ArrayList<ChatFilterEntry> sanitized = FilterRulesSnapshot.deepCopyChatFilterEntries(entries);
        for (ChatFilterEntry entry : sanitized) {
            if (entry.filters != null) {
                for (FilterModel model : entry.filters) {
                    model.buildPattern();
                }
            }
        }
        FilterConfig.REGEX_CHAT_FILTERS_DATA.set(FilterCodec.encodeChatFilterEntries(sanitized));
        cacheEpoch++;
        currentSnapshot = snap.withChatFilterEntries(cacheEpoch, sanitized);
        FILTER_CACHE.clearAll();
    }

    public static ArrayList<FilterModel> getChatFiltersForDialog(long dialogId) {
        return getSnapshot().copyChatFiltersForDialog(dialogId);
    }

    public static void addChatFilter(long dialogId, String text, boolean caseInsensitive) {
        synchronized (STATE_LOCK) {
            FilterRulesSnapshot snap = ensureSnapshotLocked();
            ArrayList<ChatFilterEntry> entries = snap.copyChatFilterEntries();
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
            FilterModel created = new FilterModel(text, caseInsensitive, true);
            created.buildPattern();
            target.filters.add(0, created);
            saveChatFilterEntriesLocked(snap, entries);
        }
    }

    public static void editChatFilter(long dialogId, int filterIdx, String text, boolean caseInsensitive) {
        synchronized (STATE_LOCK) {
            FilterRulesSnapshot snap = ensureSnapshotLocked();
            ArrayList<ChatFilterEntry> entries = snap.copyChatFilterEntries();
            for (ChatFilterEntry entry : entries) {
                if (entry.dialogId == dialogId) {
                    if (entry.filters != null && filterIdx >= 0 && filterIdx < entry.filters.size()) {
                        FilterModel fm = entry.filters.get(filterIdx);
                        fm.regex = text;
                        fm.caseInsensitive = caseInsensitive;
                        fm.buildPattern();
                        saveChatFilterEntriesLocked(snap, entries);
                    }
                    return;
                }
            }
        }
    }

    public static void removeChatFilter(long dialogId, int filterIdx) {
        synchronized (STATE_LOCK) {
            FilterRulesSnapshot snap = ensureSnapshotLocked();
            ArrayList<ChatFilterEntry> entries = snap.copyChatFilterEntries();
            for (int i = 0; i < entries.size(); i++) {
                ChatFilterEntry entry = entries.get(i);
                if (entry.dialogId == dialogId) {
                    if (entry.filters != null && filterIdx >= 0 && filterIdx < entry.filters.size()) {
                        entry.filters.remove(filterIdx);
                        if (entry.filters.isEmpty()) {
                            entries.remove(i);
                        }
                        saveChatFilterEntriesLocked(snap, entries);
                    }
                    return;
                }
            }
        }
    }

    public static boolean isDialogExcluded(long dialogId) {
        return getSnapshot().excludedDialogs.contains(dialogId);
    }

    public static void setDialogExcluded(long dialogId, boolean excluded) {
        synchronized (STATE_LOCK) {
            FilterRulesSnapshot snap = ensureSnapshotLocked();
            HashSet<Long> set = new HashSet<>(snap.excludedDialogs);
            boolean changed = excluded ? set.add(dialogId) : set.remove(dialogId);
            if (changed) {
                FilterConfig.REGEX_FILTERS_EXCLUDED_DIALOGS.set(FilterCodec.encodeLongSet(set, false, false));
                cacheEpoch++;
                currentSnapshot = snap.withExcludedDialogs(cacheEpoch, set);
                FILTER_CACHE.invalidateDialogAllAccounts(dialogId);
            }
        }
    }

    public static void clearAllFilters() {
        synchronized (STATE_LOCK) {
            FilterConfig.REGEX_FILTERS_DATA.set("[]");
            FilterConfig.REGEX_CHAT_FILTERS_DATA.set("[]");
            FilterConfig.REGEX_FILTERS_EXCLUDED_DIALOGS.set("[]");
            FilterConfig.CUSTOM_FILTERED_USERS_DATA.set("[]");
            cacheEpoch++;
            currentSnapshot = null;
            FILTER_CACHE.clearAll();
        }
    }

    private static void saveBlockedChannelsLocked(FilterRulesSnapshot snap, @Nullable Set<Long> ids) {
        HashSet<Long> normalized = new HashSet<>();
        if (ids != null) {
            for (Long id : ids) {
                if (id != null && id < 0L) {
                    normalized.add(id);
                }
            }
        }
        FilterConfig.BLOCKED_CHANNELS_DATA.set(FilterCodec.encodeLongSet(normalized, true, true));
        cacheEpoch++;
        currentSnapshot = snap.withBlockedChannels(cacheEpoch, normalized);
    }

    public static boolean isBlockedChannel(long dialogId) {
        return FilterConfig.IGNORE_BLOCKED.get() && getSnapshot().blockedChannels.contains(dialogId);
    }

    public static boolean isCustomFilteredPeer(long peerId) {
        return FilterConfig.IGNORE_BLOCKED.get() && peerId > 0L && getSnapshot().customFilteredUsers.contains(peerId);
    }

    public static void blockPeer(long dialogId) {
        synchronized (STATE_LOCK) {
            FilterRulesSnapshot snap = ensureSnapshotLocked();
            HashSet<Long> set = new HashSet<>(snap.blockedChannels);
            if (set.add(dialogId)) {
                saveBlockedChannelsLocked(snap, set);
            }
        }
    }

    public static void unblockPeer(long dialogId) {
        synchronized (STATE_LOCK) {
            FilterRulesSnapshot snap = ensureSnapshotLocked();
            HashSet<Long> set = new HashSet<>(snap.blockedChannels);
            if (set.remove(dialogId)) {
                saveBlockedChannelsLocked(snap, set);
            }
        }
    }

    public static ArrayList<Long> getBlockedChannelsList() {
        return checkBlockedChannels(new HashSet<>(getSnapshot().blockedChannels));
    }

    public static ArrayList<Long> getAllBlockedChannelsList() {
        ArrayList<Long> list = new ArrayList<>(getSnapshot().blockedChannels);
        Collections.sort(list);
        return list;
    }

    public static int getBlockedChannelsCount() {
        return getSnapshot().blockedChannels.size();
    }

    public static void clearBlockedChannels() {
        synchronized (STATE_LOCK) {
            FilterRulesSnapshot snap = ensureSnapshotLocked();
            saveBlockedChannelsLocked(snap, Collections.emptySet());
        }
    }

    public static void setBlockedChannels(ArrayList<Long> dialogIds) {
        synchronized (STATE_LOCK) {
            FilterRulesSnapshot snap = ensureSnapshotLocked();
            HashSet<Long> set = new HashSet<>();
            if (dialogIds != null) {
                for (Long dialogId : dialogIds) {
                    if (dialogId != null && dialogId < 0L) {
                        set.add(dialogId);
                    }
                }
            }
            saveBlockedChannelsLocked(snap, set);
        }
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

    private static void saveCustomFilteredUsersLocked(
            FilterRulesSnapshot snap,
            @Nullable Set<Long> ids,
            @Nullable HashMap<Long, CustomFilteredUser> dataMap
    ) {
        HashMap<Long, CustomFilteredUser> resultMap = new HashMap<>();
        if (ids != null) {
            for (Long id : ids) {
                if (id == null || id <= 0L) {
                    continue;
                }
                CustomFilteredUser user = dataMap != null ? dataMap.get(id) : null;
                if (user == null) {
                    user = new CustomFilteredUser(id);
                } else {
                    user = FilterRulesSnapshot.copyCustomFilteredUser(user);
                }
                resultMap.put(user.id, user);
            }
        }
        FilterConfig.CUSTOM_FILTERED_USERS_DATA.set(
                FilterCodec.encodeCustomFilteredUsers(resultMap.keySet(), resultMap));
        cacheEpoch++;
        currentSnapshot = snap.withCustomFilteredUsers(cacheEpoch, resultMap.keySet(), resultMap);
    }

    public static ArrayList<Long> getCustomFilteredUsersList() {
        ArrayList<Long> list = new ArrayList<>(getSnapshot().customFilteredUsers);
        Collections.sort(list);
        return list;
    }

    public static ArrayList<CustomFilteredUser> getCustomFilteredUsersDataList() {
        FilterRulesSnapshot snap = getSnapshot();
        ArrayList<Long> sortedIds = new ArrayList<>(snap.customFilteredUsers);
        Collections.sort(sortedIds);
        ArrayList<CustomFilteredUser> list = new ArrayList<>(sortedIds.size());
        for (Long id : sortedIds) {
            if (id == null || id <= 0L) {
                continue;
            }
            CustomFilteredUser item = snap.copyCustomFilteredUser(id);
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
        return getSnapshot().copyCustomFilteredUser(userId);
    }

    public static void setCustomFilteredUsersData(ArrayList<CustomFilteredUser> users) {
        synchronized (STATE_LOCK) {
            FilterRulesSnapshot snap = ensureSnapshotLocked();
            HashSet<Long> ids = new HashSet<>();
            HashMap<Long, CustomFilteredUser> map = new HashMap<>();
            if (users != null) {
                for (CustomFilteredUser item : users) {
                    if (item != null && item.id > 0L) {
                        ids.add(item.id);
                        map.put(item.id, FilterRulesSnapshot.copyCustomFilteredUser(item));
                    }
                }
            }
            saveCustomFilteredUsersLocked(snap, ids, map);
        }
    }

    public static void setCustomFilteredUsers(ArrayList<Long> ids) {
        synchronized (STATE_LOCK) {
            FilterRulesSnapshot snap = ensureSnapshotLocked();
            HashSet<Long> set = new HashSet<>();
            HashMap<Long, CustomFilteredUser> data = new HashMap<>();
            if (ids != null) {
                for (Long id : ids) {
                    if (id != null && id > 0L) {
                        set.add(id);
                        CustomFilteredUser existing = snap.copyCustomFilteredUser(id);
                        data.put(id, existing != null ? existing : new CustomFilteredUser(id));
                    }
                }
            }
            saveCustomFilteredUsersLocked(snap, set, data);
        }
    }

    public static void updateCustomFilteredUserFromLocalUser(@Nullable TLRPC.User user) {
        if (user == null || user.id <= 0L) {
            return;
        }
        synchronized (STATE_LOCK) {
            FilterRulesSnapshot snap = ensureSnapshotLocked();
            if (!snap.customFilteredUsers.contains(user.id)) {
                return;
            }
            HashSet<Long> ids = new HashSet<>(snap.customFilteredUsers);
            HashMap<Long, CustomFilteredUser> map = new HashMap<>();
            for (Long id : ids) {
                CustomFilteredUser existing = snap.copyCustomFilteredUser(id);
                map.put(id, existing != null ? existing : new CustomFilteredUser(id));
            }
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
                saveCustomFilteredUsersLocked(snap, ids, map);
            }
        }
    }

    /**
     * Encodes the complete persisted filter dataset (including chat filters belonging to other
     * accounts or dialogs not currently cached in {@code MessagesController}) for clipboard export.
     */
    public static String exportTransferBundleJson() {
        FilterRulesSnapshot snap = getSnapshot();
        ArrayList<Long> sortedBlocked = new ArrayList<>(snap.blockedChannels);
        Collections.sort(sortedBlocked);
        ArrayList<Long> sortedUsers = new ArrayList<>(snap.customFilteredUsers);
        Collections.sort(sortedUsers);
        ArrayList<CustomFilteredUser> userList = new ArrayList<>(sortedUsers.size());
        for (Long id : sortedUsers) {
            if (id != null && id > 0L) {
                CustomFilteredUser copy = snap.copyCustomFilteredUser(id);
                userList.add(copy != null ? copy : new CustomFilteredUser(id));
            }
        }
        return FilterCodec.encodeTransferBundle(
                snap.copySharedFilters(),
                snap.copyChatFilterEntries(),
                userList,
                sortedBlocked
        );
    }

    /**
     * Merges a parsed import bundle directly into the complete persisted snapshot without
     * discarding chat filters from other accounts or unloaded dialogs.
     */
    public static void importTransferBundle(
            @Nullable FilterCodec.ParsedTransferBundle bundle,
            long selfUserId
    ) {
        if (bundle == null || bundle.isEmpty()) {
            return;
        }
        synchronized (STATE_LOCK) {
            FilterRulesSnapshot snap = ensureSnapshotLocked();

            if (!bundle.shared().isEmpty()) {
                ArrayList<FilterModel> currentShared = snap.copySharedFilters();
                for (FilterModel incoming : bundle.shared()) {
                    if (incoming == null || incoming.regex == null) {
                        continue;
                    }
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
                        currentShared.add(FilterRulesSnapshot.copyFilterModel(incoming));
                    }
                }
                saveFilterLocked(snap, currentShared);
                snap = ensureSnapshotLocked();
            }

            if (!bundle.chats().isEmpty()) {
                ArrayList<ChatFilterEntry> currentChats = snap.copyChatFilterEntries();
                for (ChatFilterEntry incomingEntry : bundle.chats()) {
                    if (incomingEntry == null) {
                        continue;
                    }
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
                            if (incoming == null || incoming.regex == null) {
                                continue;
                            }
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
                                target.filters.add(FilterRulesSnapshot.copyFilterModel(incoming));
                            }
                        }
                    }
                }
                saveChatFilterEntriesLocked(snap, currentChats);
                snap = ensureSnapshotLocked();
            }

            if (!bundle.customFilteredUsers().isEmpty()) {
                HashMap<Long, CustomFilteredUser> merged = new HashMap<>();
                for (Long id : snap.customFilteredUsers) {
                    if (id != null && id > 0L && id != selfUserId) {
                        CustomFilteredUser copy = snap.copyCustomFilteredUser(id);
                        merged.put(id, copy != null ? copy : new CustomFilteredUser(id));
                    }
                }
                for (CustomFilteredUser incoming : bundle.customFilteredUsers()) {
                    if (incoming == null || incoming.id <= 0L || incoming.id == selfUserId) {
                        continue;
                    }
                    CustomFilteredUser target = merged.get(incoming.id);
                    if (target == null) {
                        target = new CustomFilteredUser(incoming.id);
                    }
                    if (incoming.accessHash != 0L) {
                        target.accessHash = incoming.accessHash;
                    }
                    if (incoming.username != null && !incoming.username.isEmpty()) {
                        target.username = incoming.username;
                    }
                    if (incoming.displayName != null && !incoming.displayName.isEmpty()) {
                        target.displayName = incoming.displayName;
                    }
                    merged.put(target.id, target);
                }
                saveCustomFilteredUsersLocked(snap, merged.keySet(), merged);
                snap = ensureSnapshotLocked();
            }

            if (!bundle.blockedChannels().isEmpty()) {
                HashSet<Long> merged = new HashSet<>(snap.blockedChannels);
                for (Long id : bundle.blockedChannels()) {
                    if (id != null && id < 0L) {
                        merged.add(id);
                    }
                }
                saveBlockedChannelsLocked(snap, merged);
            }
        }
    }
}
