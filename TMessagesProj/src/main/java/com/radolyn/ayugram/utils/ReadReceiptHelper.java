package com.radolyn.ayugram.utils;

import com.radolyn.ayugram.database.AyuData;
import io.github.chiyomeow.chiyogram.core.database.ChiyoDatabaseManager;
import io.github.chiyomeow.chiyogram.core.database.DatabaseUnavailableException;
import io.github.chiyomeow.chiyogram.core.database.entities.ReadReceiptEntity;

import org.telegram.messenger.FileLog;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;

import io.github.chiyomeow.chiyogram.core.ChiyoQueues;
import io.github.chiyomeow.chiyogram.features.privacy.exclusions.SaveDeletedPreferences;
import xyz.nextalone.nagram.NaConfig;

public class ReadReceiptHelper {

    public static void onOutboxRead(int account, long dialogId, int prevMaxId, int newMaxId, int readDate) {
        if (!NaConfig.INSTANCE.getSaveReadReceipts().Bool()) {
            return;
        }
        if (UserConfig.isBot(account) || dialogId <= 0 || newMaxId <= 0 || readDate <= 0) {
            return;
        }
        long selfUserId = UserConfig.getInstance(account).getClientUserId();
        if (selfUserId == 0 || dialogId == selfUserId) {
            return;
        }
        if (newMaxId <= prevMaxId) {
            return;
        }
        if (SaveDeletedPreferences.isExcludedForUser(selfUserId, dialogId)) {
            return;
        }
        TLRPC.User peerUser = MessagesController.getInstance(account).getUser(dialogId);
        if (peerUser != null && (peerUser.bot || peerUser.support || UserObject.isReplyUser(peerUser) || UserObject.isService(peerUser.id))) {
            return;
        }

        ChiyoDatabaseManager manager = AyuData.getDatabaseManager();
        long expectedGeneration = manager.getGeneration();
        if (expectedGeneration <= 0L) {
            return;
        }
        int minMsgId = prevMaxId > 0 ? (prevMaxId + 1) : newMaxId;
        ChiyoQueues.lastSeenQueue.postRunnable(() -> {
            try {
                ReadReceiptEntity entity = new ReadReceiptEntity();
                entity.userId = selfUserId;
                entity.dialogId = dialogId;
                entity.minMessageId = minMsgId;
                entity.maxMessageId = newMaxId;
                entity.readDate = readDate;
                manager.writeIfGeneration(expectedGeneration, session -> session.readReceiptDao().upsert(entity));
            } catch (Exception e) {
                FileLog.e("ReadReceiptHelper.onOutboxRead", e);
            }
        });
    }

    public static void saveExactReadDate(int account, long dialogId, int messageId, int readDate) {
        if (!NaConfig.INSTANCE.getSaveReadReceipts().Bool()) {
            return;
        }
        if (UserConfig.isBot(account) || dialogId <= 0 || messageId <= 0 || readDate <= 0) {
            return;
        }
        long selfUserId = UserConfig.getInstance(account).getClientUserId();
        if (selfUserId == 0 || dialogId == selfUserId) {
            return;
        }
        if (SaveDeletedPreferences.isExcludedForUser(selfUserId, dialogId)) {
            return;
        }
        ChiyoDatabaseManager manager = AyuData.getDatabaseManager();
        long expectedGeneration = manager.getGeneration();
        if (expectedGeneration <= 0L) {
            return;
        }
        ChiyoQueues.lastSeenQueue.postRunnable(() -> {
            try {
                ReadReceiptEntity entity = new ReadReceiptEntity();
                entity.userId = selfUserId;
                entity.dialogId = dialogId;
                entity.minMessageId = messageId;
                entity.maxMessageId = messageId;
                entity.readDate = readDate;
                manager.writeIfGeneration(expectedGeneration, session -> session.readReceiptDao().upsert(entity));
            } catch (Exception e) {
                FileLog.e("ReadReceiptHelper.saveExactReadDate", e);
            }
        });
    }

    public static int getReadDate(int account, long dialogId, int messageId) {
        if (!NaConfig.INSTANCE.getSaveReadReceipts().Bool()) {
            return 0;
        }
        if (UserConfig.isBot(account) || dialogId <= 0 || messageId <= 0) {
            return 0;
        }
        long selfUserId = UserConfig.getInstance(account).getClientUserId();
        if (selfUserId == 0 || dialogId == selfUserId) {
            return 0;
        }
        try {
            Integer result = AyuData.getDatabaseManager().read(
                    session -> session.readReceiptDao().getReadDate(selfUserId, dialogId, messageId));
            return result != null ? result : 0;
        } catch (DatabaseUnavailableException e) {
            return 0;
        } catch (Exception e) {
            FileLog.e("ReadReceiptHelper.getReadDate", e);
            return 0;
        }
    }
}
