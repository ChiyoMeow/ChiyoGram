package com.radolyn.ayugram.database.entities;

import androidx.room.Entity;
import androidx.room.Index;

@Entity(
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
