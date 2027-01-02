package io.github.chiyomeow.chiyogram.features.stickers;

import android.text.TextUtils;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MediaDataController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;
import org.telegram.tlgen.*;
import org.telegram.ui.Components.BulletinFactory;

import java.util.ArrayList;

/**
 * Pure-Java sticker pack duplication helper replacing legacy {@code StickerSetHelper.kt}.
 */
public final class StickerSetHelper {

    private static final String DEFAULT_EMOJI = "\uD83D\uDE00";

    private StickerSetHelper() {
    }

    public static void copyStickerSet(
            CharSequence shortName,
            CharSequence packName,
            TLRPC.TL_messages_stickerSet oldStickerSet,
            int currentAccount
    ) {
        if (oldStickerSet == null) {
            return;
        }
        ArrayList<TLRPC.TL_inputStickerSetItem> stickers = processOldStickerSet(oldStickerSet, currentAccount);
        createStickerSet(shortName, packName, stickers, currentAccount);
    }

    private static ArrayList<TLRPC.TL_inputStickerSetItem> processOldStickerSet(
            TLRPC.TL_messages_stickerSet oldStickerSet,
            int currentAccount
    ) {
        ArrayList<TLRPC.TL_inputStickerSetItem> stickers = new ArrayList<>();
        if (oldStickerSet.documents != null) {
            for (TLRPC.Document document : oldStickerSet.documents) {
                if (document != null) {
                    String emoji = MessageObject.findAnimatedEmojiEmoticon(document, DEFAULT_EMOJI, currentAccount);
                    if (TextUtils.isEmpty(emoji)) {
                        emoji = DEFAULT_EMOJI;
                    }
                    TLRPC.TL_inputStickerSetItem sticker = MediaDataController.getInputStickerSetItem(document, emoji);
                    stickers.add(sticker);
                }
            }
        }
        return stickers;
    }

    private static void createStickerSet(
            CharSequence shortName,
            CharSequence packName,
            ArrayList<TLRPC.TL_inputStickerSetItem> stickers,
            int currentAccount
    ) {
        TLMethod_stickers_createStickerSet req = new TLMethod_stickers_createStickerSet();
        req.user_id = new TLGen_InputUser_inputUserSelf();
        req.title = packName.toString();
        req.short_name = shortName.toString();
        req.stickers.addAll(stickers);
        ConnectionsManager.getInstance(currentAccount).sendRequest(req, (response, error) ->
                AndroidUtilities.runOnUIThread(() -> {
                    if (response instanceof TLRPC.TL_messages_stickerSet created) {
                        MediaDataController.getInstance(currentAccount)
                                .toggleStickerSet(null, created, 2, null, false, false);
                        AndroidUtilities.runOnUIThread(
                                () -> NotificationCenter.getInstance(UserConfig.selectedAccount)
                                        .postNotificationNameOnUIThread(
                                                NotificationCenter.customStickerCreated, false, created),
                                250
                        );
                    }
                    if (error != null) {
                        BulletinFactory.showError(error);
                    }
                })
        );
    }
}
