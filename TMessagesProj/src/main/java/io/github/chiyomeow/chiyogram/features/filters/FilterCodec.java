package io.github.chiyomeow.chiyogram.features.filters;

import androidx.annotation.Nullable;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.chiyomeow.chiyogram.features.filters.model.ChatFilterEntry;
import io.github.chiyomeow.chiyogram.features.filters.model.CustomFilteredUser;
import io.github.chiyomeow.chiyogram.features.filters.model.FilterModel;
import io.github.chiyomeow.chiyogram.features.filters.model.FilterTransferData;

/**
 * Pure-Java JSON serialization, migration, and import/export codec for regex filters and
 * shadow-ban lists. Tolerates corrupted JSON ({@code [null]}, truncated objects, invalid types),
 * performs legacy {@code enabledGroups}/{@code disabledGroups} migration, and never fails on
 * compiled {@link java.util.regex.Pattern} fields under JDK 21+.
 */
public final class FilterCodec {

    private static final Gson GSON = new GsonBuilder().create();

    public record DecodedList<T>(ArrayList<T> items, boolean migrated) {
    }

    public record DecodedCustomUsers(
            HashSet<Long> ids,
            HashMap<Long, CustomFilteredUser> dataById
    ) {
    }

    public record ParsedTransferBundle(
            ArrayList<FilterModel> shared,
            ArrayList<ChatFilterEntry> chats,
            ArrayList<CustomFilteredUser> customFilteredUsers,
            ArrayList<Long> blockedChannels
    ) {
        public boolean isEmpty() {
            return shared.isEmpty()
                    && chats.isEmpty()
                    && customFilteredUsers.isEmpty()
                    && blockedChannels.isEmpty();
        }
    }

    private FilterCodec() {
    }

    public static DecodedList<FilterModel> decodeSharedFilters(@Nullable String json) {
        ArrayList<FilterModel> result = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) {
            return new DecodedList<>(result, false);
        }
        boolean migrated = false;
        try {
            FilterModel[] arr = GSON.fromJson(json, FilterModel[].class);
            if (arr != null) {
                for (FilterModel model : arr) {
                    if (model == null || model.regex == null) {
                        migrated = true;
                        continue;
                    }
                    if (model.migrateFromLegacy(0L)) {
                        migrated = true;
                    }
                    model.buildPattern();
                    result.add(model);
                }
            }
        } catch (Exception ignored) {
            return new DecodedList<>(new ArrayList<>(), false);
        }
        return new DecodedList<>(result, migrated);
    }

    public static String encodeSharedFilters(@Nullable List<FilterModel> models) {
        ArrayList<FilterModel> sanitized = new ArrayList<>();
        if (models != null) {
            for (FilterModel model : models) {
                if (model != null && model.regex != null) {
                    sanitized.add(model);
                }
            }
        }
        return GSON.toJson(sanitized);
    }

    public static DecodedList<ChatFilterEntry> decodeChatFilterEntries(@Nullable String json) {
        ArrayList<ChatFilterEntry> result = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) {
            return new DecodedList<>(result, false);
        }
        boolean migrated = false;
        try {
            ChatFilterEntry[] arr = GSON.fromJson(json, ChatFilterEntry[].class);
            if (arr != null) {
                for (ChatFilterEntry entry : arr) {
                    if (entry == null) {
                        migrated = true;
                        continue;
                    }
                    ArrayList<FilterModel> cleanedFilters = new ArrayList<>();
                    if (entry.filters != null) {
                        for (FilterModel model : entry.filters) {
                            if (model == null || model.regex == null) {
                                migrated = true;
                                continue;
                            }
                            if (model.migrateFromLegacy(entry.dialogId)) {
                                migrated = true;
                            }
                            model.buildPattern();
                            cleanedFilters.add(model);
                        }
                    }
                    entry.filters = cleanedFilters;
                    result.add(entry);
                }
            }
        } catch (Exception ignored) {
            return new DecodedList<>(new ArrayList<>(), false);
        }
        return new DecodedList<>(result, migrated);
    }

    public static String encodeChatFilterEntries(@Nullable List<ChatFilterEntry> entries) {
        ArrayList<ChatFilterEntry> sanitized = new ArrayList<>();
        if (entries != null) {
            for (ChatFilterEntry entry : entries) {
                if (entry != null) {
                    sanitized.add(entry);
                }
            }
        }
        return GSON.toJson(sanitized);
    }

    public static HashSet<Long> decodeLongSet(@Nullable String json) {
        HashSet<Long> result = new HashSet<>();
        if (json == null || json.trim().isEmpty()) {
            return result;
        }
        try {
            Long[] arr = GSON.fromJson(json, Long[].class);
            if (arr != null) {
                for (Long id : arr) {
                    if (id != null) {
                        result.add(id);
                    }
                }
            }
        } catch (Exception ignored) {
            return new HashSet<>();
        }
        return result;
    }

    public static String encodeLongSet(@Nullable Set<Long> ids, boolean sorted, boolean negativeOnly) {
        ArrayList<Long> list = new ArrayList<>();
        if (ids != null) {
            for (Long id : ids) {
                if (id == null) {
                    continue;
                }
                if (negativeOnly && id >= 0L) {
                    continue;
                }
                list.add(id);
            }
        }
        if (sorted) {
            Collections.sort(list);
        }
        return GSON.toJson(list.toArray(new Long[0]));
    }

    public static DecodedCustomUsers decodeCustomFilteredUsers(@Nullable String json) {
        HashSet<Long> ids = new HashSet<>();
        HashMap<Long, CustomFilteredUser> data = new HashMap<>();
        if (json == null || json.trim().isEmpty()) {
            return new DecodedCustomUsers(ids, data);
        }
        try {
            CustomFilteredUser[] arr = GSON.fromJson(json, CustomFilteredUser[].class);
            if (arr != null) {
                for (CustomFilteredUser item : arr) {
                    if (item != null && item.id > 0L) {
                        ids.add(item.id);
                        data.put(item.id, item);
                    }
                }
            }
        } catch (Exception ignored) {
            return new DecodedCustomUsers(new HashSet<>(), new HashMap<>());
        }
        return new DecodedCustomUsers(ids, data);
    }

    public static String encodeCustomFilteredUsers(
            @Nullable Set<Long> ids,
            @Nullable Map<Long, CustomFilteredUser> dataMap
    ) {
        ArrayList<Long> sorted = new ArrayList<>();
        if (ids != null) {
            for (Long id : ids) {
                if (id != null && id > 0L) {
                    sorted.add(id);
                }
            }
        }
        Collections.sort(sorted);
        ArrayList<CustomFilteredUser> out = new ArrayList<>(sorted.size());
        for (Long id : sorted) {
            CustomFilteredUser user = dataMap != null ? dataMap.get(id) : null;
            if (user == null) {
                user = new CustomFilteredUser(id);
            }
            out.add(user);
        }
        return GSON.toJson(out.toArray(new CustomFilteredUser[0]));
    }

    public static String encodeTransferBundle(
            @Nullable ArrayList<FilterModel> shared,
            @Nullable ArrayList<ChatFilterEntry> chats,
            @Nullable ArrayList<CustomFilteredUser> customFilteredUsersData,
            @Nullable ArrayList<Long> blockedChannels
    ) {
        FilterTransferData data = new FilterTransferData();
        data.shared = shared;
        data.chats = chats;
        data.customFilteredUsersData = customFilteredUsersData;
        data.blockedChannels = blockedChannels;
        return GSON.toJson(data);
    }

    /**
     * Parses a clipboard import payload supporting both legacy JSON arrays ({@code FilterModel[]})
     * and full {@link FilterTransferData} JSON objects, normalizing entries and skipping
     * {@code null}/invalid items and {@code selfUserId}.
     */
    public static ParsedTransferBundle decodeTransferBundle(@Nullable String rawJson, long selfUserId) {
        ArrayList<FilterModel> sharedIncoming = new ArrayList<>();
        ArrayList<ChatFilterEntry> chatsIncoming = new ArrayList<>();
        ArrayList<CustomFilteredUser> usersIncoming = new ArrayList<>();
        ArrayList<Long> blockedChannelsIncoming = new ArrayList<>();

        if (rawJson == null) {
            return new ParsedTransferBundle(sharedIncoming, chatsIncoming, usersIncoming, blockedChannelsIncoming);
        }
        String json = rawJson.trim();
        if (json.isEmpty()) {
            return new ParsedTransferBundle(sharedIncoming, chatsIncoming, usersIncoming, blockedChannelsIncoming);
        }

        try {
            if (json.startsWith("[")) {
                FilterModel[] arr = GSON.fromJson(json, FilterModel[].class);
                if (arr != null) {
                    for (FilterModel m : arr) {
                        if (m == null || m.regex == null) {
                            continue;
                        }
                        m.migrateFromLegacy(0L);
                        m.buildPattern();
                        sharedIncoming.add(m);
                    }
                }
            } else {
                FilterTransferData data = GSON.fromJson(json, FilterTransferData.class);
                if (data != null) {
                    if (data.shared != null) {
                        for (FilterModel m : data.shared) {
                            if (m == null || m.regex == null) {
                                continue;
                            }
                            m.migrateFromLegacy(0L);
                            m.buildPattern();
                            sharedIncoming.add(m);
                        }
                    }
                    if (data.chats != null) {
                        for (ChatFilterEntry entry : data.chats) {
                            if (entry == null) {
                                continue;
                            }
                            ArrayList<FilterModel> fixed = new ArrayList<>();
                            if (entry.filters != null) {
                                for (FilterModel m : entry.filters) {
                                    if (m == null || m.regex == null) {
                                        continue;
                                    }
                                    m.migrateFromLegacy(entry.dialogId);
                                    m.buildPattern();
                                    fixed.add(m);
                                }
                            }
                            ChatFilterEntry copy = new ChatFilterEntry(entry.dialogId, fixed);
                            chatsIncoming.add(copy);
                        }
                    }
                    if (data.customFilteredUsersData != null) {
                        Map<Long, CustomFilteredUser> dedup = new LinkedHashMap<>();
                        for (CustomFilteredUser user : data.customFilteredUsersData) {
                            if (user == null || user.id <= 0L || user.id == selfUserId) {
                                continue;
                            }
                            CustomFilteredUser normalized = new CustomFilteredUser(user.id);
                            normalized.accessHash = user.accessHash;
                            normalized.username = user.username;
                            if (user.displayName != null) {
                                String trimmed = user.displayName.trim();
                                if (!trimmed.isEmpty()) {
                                    normalized.displayName = trimmed;
                                }
                            }
                            dedup.put(normalized.id, normalized);
                        }
                        usersIncoming.addAll(dedup.values());
                    } else if (data.customFilteredUsers != null) {
                        Set<Long> seen = new HashSet<>();
                        for (Long userId : data.customFilteredUsers) {
                            if (userId == null || userId <= 0L || userId == selfUserId || !seen.add(userId)) {
                                continue;
                            }
                            usersIncoming.add(new CustomFilteredUser(userId));
                        }
                    }
                    if (data.blockedChannels != null) {
                        for (Long dialogId : data.blockedChannels) {
                            if (dialogId != null && dialogId < 0L) {
                                blockedChannelsIncoming.add(dialogId);
                            }
                        }
                    }
                }
            }
        } catch (Exception ignored) {
            return new ParsedTransferBundle(new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        }

        return new ParsedTransferBundle(sharedIncoming, chatsIncoming, usersIncoming, blockedChannelsIncoming);
    }
}
