package io.github.chiyomeow.chiyogram.features.history;

import androidx.annotation.Nullable;

import io.github.chiyomeow.chiyogram.core.database.entities.DeletedMessageFull;

/**
 * Read-only history lookup contract allowing cross-feature readers (such as bookmarks) to inspect
 * archived deleted messages without depending on mutable history controllers or raw DAOs.
 */
public interface DeletedMessageReadStore {
    @Nullable
    DeletedMessageFull getDeletedMessage(long userId, long dialogId, int messageId);
}
