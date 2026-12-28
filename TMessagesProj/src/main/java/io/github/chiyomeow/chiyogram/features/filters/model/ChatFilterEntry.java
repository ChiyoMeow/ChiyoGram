package io.github.chiyomeow.chiyogram.features.filters.model;

import com.google.gson.annotations.Expose;

import java.util.ArrayList;

/**
 * Per-dialog regex filter rule group persisted in {@code RegexChatFiltersData}.
 */
public class ChatFilterEntry {

    @Expose
    public long dialogId;

    @Expose
    public ArrayList<FilterModel> filters;

    public ChatFilterEntry() {
    }

    public ChatFilterEntry(long dialogId, ArrayList<FilterModel> filters) {
        this.dialogId = dialogId;
        this.filters = filters;
    }
}
