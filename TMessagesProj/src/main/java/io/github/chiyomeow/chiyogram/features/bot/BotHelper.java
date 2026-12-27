package io.github.chiyomeow.chiyogram.features.bot;

import android.content.Context;
import android.graphics.drawable.Drawable;
import android.view.View;

import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_update;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;

import java.util.HashMap;
import java.util.List;

/**
 * Facade entry point for ChiyoGram's Bot account subsystem.
 * Delegates to focused collaborators for RPC filtering, connection keep-alive,
 * dialog resolution, reactions, and local sticker pack support.
 */
public final class BotHelper {

    public static final String SAMPLE_BOT_STICKER_PACK = BotStickerHelper.SAMPLE_BOT_STICKER_PACK;

    private BotHelper() {
    }

    public static boolean isBlockedForBot(TLObject object) {
        return BotRpcPolicy.isBlockedForBot(object);
    }

    public static void syncBotForegroundConnections(boolean appForeground, int activeAccount) {
        BotConnectionManager.syncBotForegroundConnections(appForeground, activeAccount);
    }

    public static void onScreenStateChanged(boolean screenOn) {
        BotConnectionManager.onScreenStateChanged(screenOn);
    }

    public static void wakeBotAccountsForPush() {
        BotConnectionManager.wakeBotAccountsForPush();
    }

    public static void showOpenChatByIdDialog(BaseFragment fragment) {
        BotDialogHelper.showOpenChatByIdDialog(fragment);
    }

    public static void openChatByInput(BaseFragment fragment, String rawInput) {
        BotDialogHelper.openChatByInput(fragment, rawInput);
    }

    public static String normalizeReactionEmoji(String emoticon) {
        return BotReactionHelper.normalizeReactionEmoji(emoticon);
    }

    public static boolean isFreeBotStandardReaction(String emoticon) {
        return BotReactionHelper.isFreeBotStandardReaction(emoticon);
    }

    public static List<TLRPC.TL_availableReaction> getBotAvailableReactions(int botAccount) {
        return BotReactionHelper.getBotAvailableReactions(botAccount);
    }

    public static HashMap<String, TLRPC.TL_availableReaction> getBotReactionsMap(int botAccount) {
        return BotReactionHelper.getBotReactionsMap(botAccount);
    }

    public static Drawable getReactionEmojiDrawable(String emoticon, int insetDp) {
        return BotReactionHelper.getReactionEmojiDrawable(emoticon, insetDp);
    }

    public static TL_update.TL_updateMessageReactions convertBotReactionUpdate(int currentAccount, TLRPC.Update baseUpdate) {
        return BotReactionHelper.convertBotReactionUpdate(currentAccount, baseUpdate);
    }

    public static String parseStickerPackShortName(String raw) {
        return BotStickerHelper.parseStickerPackShortName(raw);
    }

    public static void openStickerPackPreview(Context context, BaseFragment fragment, Theme.ResourcesProvider resourcesProvider, String shortName) {
        BotStickerHelper.openStickerPackPreview(context, fragment, resourcesProvider, shortName);
    }

    public static void showAddStickerPackDialog(Context context, BaseFragment fragment, Theme.ResourcesProvider resourcesProvider) {
        BotStickerHelper.showAddStickerPackDialog(context, fragment, resourcesProvider);
    }

    public static View createBotEmptyStickersView(Context context, BaseFragment fragment, Theme.ResourcesProvider resourcesProvider) {
        return BotStickerHelper.createBotEmptyStickersView(context, fragment, resourcesProvider);
    }
}
