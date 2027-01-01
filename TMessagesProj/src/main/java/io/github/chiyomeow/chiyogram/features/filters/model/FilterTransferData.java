package io.github.chiyomeow.chiyogram.features.filters.model;

import com.google.gson.annotations.Expose;

import java.util.ArrayList;

/**
 * Clipboard import/export bundle for shared regex filters, per-chat filters, shadow-banned users,
 * and blocked channels. Replaces legacy {@code RegexFiltersSettingActivity$TransferData}.
 */
public class FilterTransferData {

    @Expose
    public ArrayList<FilterModel> shared;

    @Expose
    public ArrayList<ChatFilterEntry> chats;

    @Expose
    public ArrayList<CustomFilteredUser> customFilteredUsersData;

    @Expose
    public ArrayList<Long> customFilteredUsers;

    @Expose
    public ArrayList<Long> blockedChannels;
}
