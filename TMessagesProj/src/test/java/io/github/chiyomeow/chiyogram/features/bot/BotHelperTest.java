package io.github.chiyomeow.chiyogram.features.bot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_account;
import org.telegram.tgnet.tl.TL_bots;
import org.telegram.tgnet.tl.TL_stars;
import org.telegram.tgnet.tl.TL_stories;
import org.telegram.tgnet.tl.TL_wallet;

public class BotHelperTest {

    @Test
    public void isBlockedForBotRejectsUnsupportedUserOnlyRpcsAcrossCategories() {
        assertTrue(BotHelper.isBlockedForBot(new TL_account.registerDevice()));
        assertTrue(BotHelper.isBlockedForBot(new TL_account.unregisterDevice()));
        assertTrue(BotHelper.isBlockedForBot(new TL_account.updateStatus()));
        assertTrue(BotHelper.isBlockedForBot(new TL_account.getNotifySettings()));
        assertTrue(BotHelper.isBlockedForBot(new TL_bots.getBotRecommendations()));
        assertTrue(BotHelper.isBlockedForBot(new TL_stories.TL_stories_getAllStories()));
        assertTrue(BotHelper.isBlockedForBot(new TL_stars.TL_payments_getStarsStatus()));
        assertTrue(BotHelper.isBlockedForBot(new TL_wallet.getState()));
        assertTrue(BotHelper.isBlockedForBot(new TLRPC.TL_contacts_getContacts()));
        assertTrue(BotHelper.isBlockedForBot(new TLRPC.TL_messages_getDialogs()));
        assertTrue(BotHelper.isBlockedForBot(new TLRPC.TL_messages_getAvailableReactions()));
        assertTrue(BotHelper.isBlockedForBot(new TLRPC.TL_messages_installStickerSet()));
        assertTrue(BotHelper.isBlockedForBot(new TLRPC.TL_messages_uninstallStickerSet()));
        assertTrue(BotHelper.isBlockedForBot(new TLRPC.TL_messages_readHistory()));
        assertTrue(BotHelper.isBlockedForBot(new TLRPC.TL_reportMessagesDelivery()));
    }

    @Test
    public void isBlockedForBotAllowsCoreBotMessagingReactionsAndLookupRpcs() {
        assertFalse(BotHelper.isBlockedForBot(null));
        assertFalse(BotHelper.isBlockedForBot(new TLRPC.TL_messages_sendMessage()));
        assertFalse(BotHelper.isBlockedForBot(new TLRPC.TL_messages_sendReaction()));
        assertFalse(BotHelper.isBlockedForBot(new TLRPC.TL_messages_getStickerSet()));
        assertFalse(BotHelper.isBlockedForBot(new TLRPC.TL_users_getUsers()));
        assertFalse(BotHelper.isBlockedForBot(new TLRPC.TL_messages_getChats()));
        assertFalse(BotHelper.isBlockedForBot(new TLRPC.TL_channels_getChannels()));
        assertFalse(BotHelper.isBlockedForBot(new TLRPC.TL_updates_getDifference()));
    }

    @Test
    public void normalizeReactionEmojiStripsVariationSelectorAndHandlesNull() {
        assertEquals("", BotHelper.normalizeReactionEmoji(null));
        assertEquals("", BotHelper.normalizeReactionEmoji(""));
        assertEquals("\u2764", BotHelper.normalizeReactionEmoji("\u2764\uFE0F"));
        assertEquals("\u2764\u200D\uD83D\uDD25", BotHelper.normalizeReactionEmoji("\u2764\uFE0F\u200D\uD83D\uDD25"));
        assertEquals("\uD83D\uDC4D", BotHelper.normalizeReactionEmoji("\uD83D\uDC4D"));
    }
}
