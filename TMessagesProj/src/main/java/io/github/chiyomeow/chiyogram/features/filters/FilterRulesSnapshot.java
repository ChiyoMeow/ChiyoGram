package io.github.chiyomeow.chiyogram.features.filters;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.chiyomeow.chiyogram.features.filters.model.ChatFilterEntry;
import io.github.chiyomeow.chiyogram.features.filters.model.CustomFilteredUser;
import io.github.chiyomeow.chiyogram.features.filters.model.FilterModel;

/**
 * Immutable, deep-copied point-in-time snapshot of all regex filter rules, excluded dialogs,
 * blocked channels, and shadow-banned users.
 *
 * <p>Published atomically by {@link FilterEngine} so concurrent readers and message matchers
 * never observe {@code null} collections during {@link FilterEngine#rebuildCache()} or
 * {@link java.util.ConcurrentModificationException} while rules are edited.
 */
final class FilterRulesSnapshot {

    final long generation;
    final List<FilterModel> sharedFilters;
    final List<ChatFilterEntry> chatFilterEntries;
    final Map<Long, List<FilterModel>> chatFiltersByDialog;
    final Set<Long> excludedDialogs;
    final Set<Long> blockedChannels;
    final Set<Long> customFilteredUsers;
    final Map<Long, CustomFilteredUser> customFilteredUsersData;

    FilterRulesSnapshot(
            long generation,
            @Nullable List<FilterModel> sharedFilters,
            @Nullable List<ChatFilterEntry> chatFilterEntries,
            @Nullable Set<Long> excludedDialogs,
            @Nullable Set<Long> blockedChannels,
            @Nullable Set<Long> customFilteredUsers,
            @Nullable Map<Long, CustomFilteredUser> customFilteredUsersData
    ) {
        this.generation = generation;
        this.sharedFilters = Collections.unmodifiableList(deepCopyFilterModels(sharedFilters));

        List<ChatFilterEntry> copiedChats = deepCopyChatFilterEntries(chatFilterEntries);
        Map<Long, List<FilterModel>> byDialog = new HashMap<>(copiedChats.size());
        for (ChatFilterEntry entry : copiedChats) {
            List<FilterModel> filters = entry.filters != null
                    ? Collections.unmodifiableList(entry.filters)
                    : Collections.emptyList();
            byDialog.putIfAbsent(entry.dialogId, filters);
        }
        this.chatFilterEntries = Collections.unmodifiableList(copiedChats);
        this.chatFiltersByDialog = Collections.unmodifiableMap(byDialog);

        this.excludedDialogs = excludedDialogs == null
                ? Collections.emptySet()
                : Collections.unmodifiableSet(new HashSet<>(excludedDialogs));
        this.blockedChannels = blockedChannels == null
                ? Collections.emptySet()
                : Collections.unmodifiableSet(new HashSet<>(blockedChannels));

        Set<Long> userIds = new HashSet<>();
        Map<Long, CustomFilteredUser> userData = new HashMap<>();
        if (customFilteredUsers != null) {
            for (Long id : customFilteredUsers) {
                if (id != null && id > 0L) {
                    userIds.add(id);
                }
            }
        }
        if (customFilteredUsersData != null) {
            for (Map.Entry<Long, CustomFilteredUser> e : customFilteredUsersData.entrySet()) {
                Long id = e.getKey();
                CustomFilteredUser src = e.getValue();
                if (id != null && id > 0L) {
                    userIds.add(id);
                    userData.put(id, copyCustomFilteredUser(src != null ? src : new CustomFilteredUser(id)));
                }
            }
        }
        for (Long id : userIds) {
            userData.computeIfAbsent(id, CustomFilteredUser::new);
        }
        this.customFilteredUsers = Collections.unmodifiableSet(userIds);
        this.customFilteredUsersData = Collections.unmodifiableMap(userData);
    }

    ArrayList<FilterModel> copySharedFilters() {
        return deepCopyFilterModels(sharedFilters);
    }

    ArrayList<ChatFilterEntry> copyChatFilterEntries() {
        return deepCopyChatFilterEntries(chatFilterEntries);
    }

    ArrayList<FilterModel> copyChatFiltersForDialog(long dialogId) {
        List<FilterModel> list = chatFiltersByDialog.get(dialogId);
        return list == null ? new ArrayList<>() : deepCopyFilterModels(list);
    }

    @Nullable
    CustomFilteredUser copyCustomFilteredUser(long userId) {
        CustomFilteredUser src = customFilteredUsersData.get(userId);
        return src == null ? null : copyCustomFilteredUser(src);
    }

    FilterRulesSnapshot withSharedFilters(long nextGeneration, List<FilterModel> nextShared) {
        return new FilterRulesSnapshot(
                nextGeneration,
                nextShared,
                this.chatFilterEntries,
                this.excludedDialogs,
                this.blockedChannels,
                this.customFilteredUsers,
                this.customFilteredUsersData
        );
    }

    FilterRulesSnapshot withChatFilterEntries(long nextGeneration, List<ChatFilterEntry> nextChats) {
        return new FilterRulesSnapshot(
                nextGeneration,
                this.sharedFilters,
                nextChats,
                this.excludedDialogs,
                this.blockedChannels,
                this.customFilteredUsers,
                this.customFilteredUsersData
        );
    }

    FilterRulesSnapshot withExcludedDialogs(long nextGeneration, Set<Long> nextExcluded) {
        return new FilterRulesSnapshot(
                nextGeneration,
                this.sharedFilters,
                this.chatFilterEntries,
                nextExcluded,
                this.blockedChannels,
                this.customFilteredUsers,
                this.customFilteredUsersData
        );
    }

    FilterRulesSnapshot withBlockedChannels(long nextGeneration, Set<Long> nextBlocked) {
        return new FilterRulesSnapshot(
                nextGeneration,
                this.sharedFilters,
                this.chatFilterEntries,
                this.excludedDialogs,
                nextBlocked,
                this.customFilteredUsers,
                this.customFilteredUsersData
        );
    }

    FilterRulesSnapshot withCustomFilteredUsers(
            long nextGeneration,
            Set<Long> nextUserIds,
            Map<Long, CustomFilteredUser> nextUserData
    ) {
        return new FilterRulesSnapshot(
                nextGeneration,
                this.sharedFilters,
                this.chatFilterEntries,
                this.excludedDialogs,
                this.blockedChannels,
                nextUserIds,
                nextUserData
        );
    }

    static FilterModel copyFilterModel(FilterModel src) {
        FilterModel copy = new FilterModel(src.regex, src.caseInsensitive, src.enabled);
        if (src.pattern != null) {
            copy.pattern = src.pattern;
        } else {
            copy.buildPattern();
        }
        return copy;
    }

    static ArrayList<FilterModel> deepCopyFilterModels(@Nullable List<FilterModel> src) {
        ArrayList<FilterModel> out = new ArrayList<>();
        if (src == null) {
            return out;
        }
        for (FilterModel model : src) {
            if (model != null && model.regex != null) {
                out.add(copyFilterModel(model));
            }
        }
        return out;
    }

    static ArrayList<ChatFilterEntry> deepCopyChatFilterEntries(@Nullable List<ChatFilterEntry> src) {
        ArrayList<ChatFilterEntry> out = new ArrayList<>();
        if (src == null) {
            return out;
        }
        for (ChatFilterEntry entry : src) {
            if (entry != null) {
                out.add(new ChatFilterEntry(entry.dialogId, deepCopyFilterModels(entry.filters)));
            }
        }
        return out;
    }

    static CustomFilteredUser copyCustomFilteredUser(CustomFilteredUser src) {
        CustomFilteredUser copy = new CustomFilteredUser(src.id);
        copy.accessHash = src.accessHash;
        copy.username = src.username;
        copy.displayName = src.displayName;
        return copy;
    }
}
