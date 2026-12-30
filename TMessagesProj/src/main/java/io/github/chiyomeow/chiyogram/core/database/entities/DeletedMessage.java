package io.github.chiyomeow.chiyogram.core.database.entities;

import androidx.room.Entity;
import androidx.room.Index;
import androidx.room.PrimaryKey;

@Entity(
        tableName = "DeletedMessage",
        indices = {
                @Index(value = {"userId", "dialogId", "messageId"}),
                @Index(value = {"userId", "dialogId", "topicId", "messageId"}),
                @Index(value = {"userId", "dialogId", "replyMessageId", "messageId"}),
                @Index(value = {"userId", "dialogId", "groupedId", "messageId"}),
                @Index(value = {"dialogId"})
        }
)
public class DeletedMessage extends MessageRecordBase {
    @PrimaryKey(autoGenerate = true)
    public long fakeId;
}
