package com.radolyn.ayugram.utils;

import org.telegram.messenger.MessagesController;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLRPC;

import java.util.function.IntConsumer;

import io.github.chiyomeow.chiyogram.features.privacy.SpyPrivacyConfig;
import io.github.chiyomeow.chiyogram.features.privacy.exclusions.SaveDeletedPreferences;
import io.github.chiyomeow.chiyogram.features.privacy.readreceipts.ReadReceiptRepository;

public class ReadReceiptHelper {

    public static void onOutboxRead(int account, long dialogId, int prevMaxId, int newMaxId, int readDate) {
        if (!SpyPrivacyConfig.SAVE_READ_RECEIPTS.get()) {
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
        int minMsgId = prevMaxId > 0 ? (prevMaxId + 1) : newMaxId;
        ReadReceiptRepository.getInstance().saveReadRangeAsync(selfUserId, dialogId, minMsgId, newMaxId, readDate);
    }

    public static void saveExactReadDate(int account, long dialogId, int messageId, int readDate) {
        if (!SpyPrivacyConfig.SAVE_READ_RECEIPTS.get()) {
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
        ReadReceiptRepository.getInstance().saveReadRangeAsync(selfUserId, dialogId, messageId, messageId, readDate);
    }

    public static void prefetchDialogAsync(int account, long dialogId) {
        if (!SpyPrivacyConfig.SAVE_READ_RECEIPTS.get() || UserConfig.isBot(account) || dialogId <= 0) {
            return;
        }
        long selfUserId = UserConfig.getInstance(account).getClientUserId();
        if (selfUserId == 0 || dialogId == selfUserId) {
            return;
        }
        ReadReceiptRepository.getInstance().prefetchDialogAsync(selfUserId, dialogId);
    }

    /**
     * Pure in-memory lookup safe on the main thread (never touches SQLite).
     */
    public static int getCachedReadDate(int account, long dialogId, int messageId) {
        if (!SpyPrivacyConfig.SAVE_READ_RECEIPTS.get() || UserConfig.isBot(account) || dialogId <= 0 || messageId <= 0) {
            return 0;
        }
        long selfUserId = UserConfig.getInstance(account).getClientUserId();
        if (selfUserId == 0 || dialogId == selfUserId) {
            return 0;
        }
        return ReadReceiptRepository.getInstance().getCachedReadDate(selfUserId, dialogId, messageId);
    }

    public static void getReadDateAsync(int account, long dialogId, int messageId, IntConsumer callback) {
        if (callback == null) {
            return;
        }
        if (!SpyPrivacyConfig.SAVE_READ_RECEIPTS.get() || UserConfig.isBot(account) || dialogId <= 0 || messageId <= 0) {
            callback.accept(0);
            return;
        }
        long selfUserId = UserConfig.getInstance(account).getClientUserId();
        if (selfUserId == 0 || dialogId == selfUserId) {
            callback.accept(0);
            return;
        }
        ReadReceiptRepository.getInstance().getReadDateAsync(selfUserId, dialogId, messageId, callback);
    }

    /**
     * Compatibility alias: returns the cached read timestamp without blocking the main thread.
     */
    public static int getReadDate(int account, long dialogId, int messageId) {
        return getCachedReadDate(account, dialogId, messageId);
    }
}
