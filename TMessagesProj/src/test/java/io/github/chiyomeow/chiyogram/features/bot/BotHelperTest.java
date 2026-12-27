package io.github.chiyomeow.chiyogram.features.bot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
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
    public void normalizeReactionEmojiAndFreeStandardCatalogWorkConsistently() {
        assertEquals("", BotHelper.normalizeReactionEmoji(null));
        assertEquals("", BotHelper.normalizeReactionEmoji(""));
        assertEquals("\u2764", BotHelper.normalizeReactionEmoji("\u2764\uFE0F"));
        assertEquals("\u2764\u200D\uD83D\uDD25", BotHelper.normalizeReactionEmoji("\u2764\uFE0F\u200D\uD83D\uDD25"));
        assertEquals("\uD83D\uDC4D", BotHelper.normalizeReactionEmoji("\uD83D\uDC4D"));

        assertTrue(BotHelper.isFreeBotStandardReaction("\uD83D\uDC4D"));
        assertTrue(BotHelper.isFreeBotStandardReaction("\u2764\uFE0F"));
        assertTrue(BotHelper.isFreeBotStandardReaction("\u2764\uFE0F\u200D\uD83D\uDD25"));
        assertFalse(BotHelper.isFreeBotStandardReaction(null));
        assertFalse(BotHelper.isFreeBotStandardReaction(""));
        assertFalse(BotHelper.isFreeBotStandardReaction("not-an-emoji"));
    }

    @Test
    public void parseStickerPackShortNameHandlesUrlsSchemesQueriesAndRejectsInvalidNames() {
        assertEquals("Animals", BotHelper.parseStickerPackShortName("Animals"));
        assertEquals("in_CADHDC_by_NaiDrawBot",
                BotHelper.parseStickerPackShortName("https://t.me/addstickers/in_CADHDC_by_NaiDrawBot"));
        assertEquals("MyPack_123",
                BotHelper.parseStickerPackShortName("http://t.me/addstickers/MyPack_123/?foo=bar#baz"));
        assertEquals("MyPack_123",
                BotHelper.parseStickerPackShortName("tg://addstickers?set=MyPack_123"));
        assertEquals("MyPack_123",
                BotHelper.parseStickerPackShortName("  T.ME/ADDSTICKERS/MyPack_123///  "));

        assertNull(BotHelper.parseStickerPackShortName(null));
        assertNull(BotHelper.parseStickerPackShortName(""));
        assertNull(BotHelper.parseStickerPackShortName("   "));
        assertNull(BotHelper.parseStickerPackShortName("https://t.me/addstickers/"));
        assertNull(BotHelper.parseStickerPackShortName("bad-pack-name!"));
        assertNull(BotHelper.parseStickerPackShortName("../traversal"));
    }

    @Test
    public void dialogInputNormalizationAndSignedIntegerCheckHandleIdsAndLinks() {
        assertEquals("Chiyo_pm_bot", BotDialogHelper.normalizeChatInput("  https://t.me/Chiyo_pm_bot/123  "));
        assertEquals("Chiyo_pm_bot", BotDialogHelper.normalizeChatInput("http://t.me/Chiyo_pm_bot"));
        assertEquals("Chiyo_pm_bot", BotDialogHelper.normalizeChatInput("t.me/@Chiyo_pm_bot"));
        assertEquals("Chiyo_pm_bot", BotDialogHelper.normalizeChatInput("@Chiyo_pm_bot"));
        assertEquals("-1001234567890", BotDialogHelper.normalizeChatInput(" -1001234567890 "));
        assertEquals("", BotDialogHelper.normalizeChatInput(null));
        assertEquals("", BotDialogHelper.normalizeChatInput("   "));

        assertTrue(BotDialogHelper.isSignedInteger("123456"));
        assertTrue(BotDialogHelper.isSignedInteger("-1001234567890"));
        assertFalse(BotDialogHelper.isSignedInteger(null));
        assertFalse(BotDialogHelper.isSignedInteger(""));
        assertFalse(BotDialogHelper.isSignedInteger("-"));
        assertFalse(BotDialogHelper.isSignedInteger("+123456"));
        assertFalse(BotDialogHelper.isSignedInteger("123abc"));
    }
}
