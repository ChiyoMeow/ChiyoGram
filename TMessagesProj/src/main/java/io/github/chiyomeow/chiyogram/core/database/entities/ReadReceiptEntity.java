package io.github.chiyomeow.chiyogram.core.database.entities;

import androidx.room.Entity;
import androidx.room.Index;

@Entity(
        tableName = "ReadReceiptEntity",
        primaryKeys = {"userId", "dialogId", "minMessageId", "maxMessageId"},
        indices = {@Index(value = {"userId", "dialogId", "maxMessageId"})}
)
public class ReadReceiptEntity {
    public long userId;
    public long dialogId;
    public int minMessageId;
    public int maxMessageId;
    public int readDate;
}
