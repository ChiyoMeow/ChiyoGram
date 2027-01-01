package io.github.chiyomeow.chiyogram.features.filters.model;

import com.google.gson.annotations.Expose;

/**
 * Shadow-banned user metadata entry persisted in {@code CustomFilteredUsersData}.
 */
public class CustomFilteredUser {

    @Expose
    public long id;

    @Expose
    public long accessHash;

    @Expose
    public String username;

    @Expose
    public String displayName;

    public CustomFilteredUser() {
    }

    public CustomFilteredUser(long id) {
        this.id = id;
    }
}
