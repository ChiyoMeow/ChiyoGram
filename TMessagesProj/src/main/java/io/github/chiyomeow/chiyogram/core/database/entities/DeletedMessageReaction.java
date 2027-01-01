package io.github.chiyomeow.chiyogram.core.database.entities;

import androidx.room.Entity;
import androidx.room.Index;
import androidx.room.PrimaryKey;

@Entity(
        tableName = "DeletedMessageReaction",
        indices = {
                @Index(value = {"deletedMessageId"})
        }
)
public class DeletedMessageReaction {
    @PrimaryKey(autoGenerate = true)
    public long fakeReactionId;

    public long deletedMessageId;

    public String emoticon;
    public long documentId;
    public boolean isCustom;

    public int count;
    public boolean selfSelected;
}
