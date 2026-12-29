/*
 * This is the source code of AyuGram for Android.
 *
 * We do not and cannot prevent the use of our code,
 * but be respectful and credit the original author.
 *
 * Copyright @Radolyn, 2023
 */

package com.radolyn.ayugram.messages;

import org.telegram.messenger.MessageObject;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLRPC;

import java.util.List;

import io.github.chiyomeow.chiyogram.features.privacy.exclusions.SaveDeletedPreferences;

public class AyuSavePreferences {
    public static final String saveExclusionPrefix = SaveDeletedPreferences.LEGACY_EXCLUSION_PREFIX;

    private final TLRPC.Message message;
    private final int accountId;
    private final long userId;
    private long dialogId = -1;
    private long topicId = -1;
    private int messageId = -1;
    private int requestCatchTime = -1;

    public AyuSavePreferences(TLRPC.Message msg, int accountId, long dialogId, long topicId, int messageId, int requestCatchTime) {
        this.message = msg;
        this.accountId = accountId;
        this.userId = UserConfig.getInstance(accountId).getClientUserId();

        if (msg == null) {
            return;
        }

        this.dialogId = dialogId;
        this.topicId = topicId;
        this.messageId = messageId;
        this.requestCatchTime = requestCatchTime;
    }

    public AyuSavePreferences(TLRPC.Message msg, int accountId) {
        this.message = msg;
        this.accountId = accountId;
        this.userId = UserConfig.getInstance(accountId).getClientUserId();

        if (msg == null) {
            return;
        }

        this.dialogId = msg.dialog_id;
        this.topicId = MessageObject.getTopicId(accountId, msg, false);
        this.messageId = msg.id;
        this.requestCatchTime = (int) (System.currentTimeMillis() / 1000);
    }

    public static boolean saveDeletedMessageFor(int accountId, long dialogId, MessageObject messageObject) {
        return SaveDeletedPreferences.shouldSaveDeletedMessage(accountId, dialogId, messageObject);
    }

    public static boolean saveDeletedMessageFor(int accountId, long dialogId, long userId) {
        return SaveDeletedPreferences.shouldSaveDeletedMessage(accountId, dialogId, userId);
    }

    public static void setSaveDeletedExclusion(int accountId, long dialogId, boolean value) {
        SaveDeletedPreferences.setExcluded(accountId, dialogId, value);
    }

    public static List<Long> getExcludedChatIds(int accountId) {
        return SaveDeletedPreferences.getExcludedDialogIds(accountId);
    }

    public static int getExcludedCount(int accountId) {
        return SaveDeletedPreferences.getExcludedCount(accountId);
    }

    public static boolean getSaveDeletedExclusion(int accountId, long dialogId) {
        return SaveDeletedPreferences.isExcluded(accountId, dialogId);
    }

    public static void loadAllExclusions() {
        SaveDeletedPreferences.preloadAsync();
    }

    public TLRPC.Message getMessage() {
        return message;
    }

    public int getAccountId() {
        return accountId;
    }

    public long getUserId() {
        return userId;
    }

    public long getDialogId() {
        return dialogId;
    }

    public void setDialogId(long dialogId) {
        if (dialogId == 0) {
            return;
        }
        this.dialogId = dialogId;
    }

    public long getTopicId() {
        return topicId;
    }

    public int getMessageId() {
        return messageId;
    }

    public int getRequestCatchTime() {
        return requestCatchTime;
    }

    public long getFromUserId() {
        if (message == null || message.from_id == null) {
            return 0;
        }
        return message.from_id.user_id;
    }
}
