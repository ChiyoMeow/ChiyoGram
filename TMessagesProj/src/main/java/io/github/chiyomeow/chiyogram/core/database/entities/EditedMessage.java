package io.github.chiyomeow.chiyogram.core.database.entities;

import androidx.room.Entity;
import androidx.room.Index;
import androidx.room.PrimaryKey;

@Entity(
        tableName = "EditedMessage",
        indices = {
                @Index(value = {"userId", "dialogId", "messageId", "entityCreateDate"}),
                @Index(value = {"userId", "entityCreateDate"}),
                @Index(value = {"dialogId", "messageId"})
        }
)
public class EditedMessage extends MessageRecordBase {
    @PrimaryKey(autoGenerate = true)
    public long fakeId;
}
