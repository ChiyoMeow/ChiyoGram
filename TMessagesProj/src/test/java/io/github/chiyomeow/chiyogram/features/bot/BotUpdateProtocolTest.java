package io.github.chiyomeow.chiyogram.features.bot;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;
import org.telegram.tgnet.SerializedData;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_account;
import org.telegram.tgnet.tl.TL_bot_updates;
import org.telegram.tgnet.tl.TL_stories;
import org.telegram.tlgen.*;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import io.github.chiyomeow.chiyogram.features.translator.PollTranslationUpdater;

/**
 * Fixed-sample wire-format deserialization tests for Telegram 13.5.0 {@link TLGen_Update}
 * dispatch of all 22 custom {@link TL_bot_updates} constructors, generated {@code updateSmsJob},
 * {@link TLMethod_auth_importBotAuthorization}, and custom generated schema fields.
 */
public class BotUpdateProtocolTest {

    private static TLGen_Update roundTripUpdate(TLGen_Update update) {
        SerializedData out = new SerializedData();
        update.serializeToStream(out);
        byte[] bytes = out.toByteArray();
        out.cleanup();

        SerializedData in = new SerializedData(bytes);
        try {
            int constructor = in.readInt32(true);
            TLGen_Update parsed = TLGen_Update.TLdeserialize(in, constructor, true);
            assertNotNull("TLGen_Update.TLdeserialize returned null for " + update.getClass().getSimpleName(), parsed);
            assertEquals("Remaining unread bytes for " + update.getClass().getSimpleName(), 0, in.remaining());
            return parsed;
        } finally {
            in.cleanup();
        }
    }

    private static TLGen_Peer_peerUser peerUser(long userId) {
        TLGen_Peer_peerUser p = new TLGen_Peer_peerUser();
        p.user_id = userId;
        return p;
    }

    private static TLGen_Peer_peerChannel peerChannel(long channelId) {
        TLGen_Peer_peerChannel p = new TLGen_Peer_peerChannel();
        p.channel_id = channelId;
        return p;
    }

    private static TLGen_ExportedChatInvite_chatInviteExported sampleInvite() {
        TLGen_ExportedChatInvite_chatInviteExported invite = new TLGen_ExportedChatInvite_chatInviteExported();
        invite.link = "https://t.me/+sampleInvite";
        invite.admin_id = 1001L;
        invite.date = 1700000000;
        return invite;
    }

    private static TLRPC.Message sampleMessage(int id, long peerUserId) {
        TLRPC.TL_messageEmpty msg = new TLRPC.TL_messageEmpty();
        msg.flags = 1;
        msg.id = id;
        msg.peer_id = peerUser(peerUserId);
        return msg;
    }

    @Test
    public void tlGenUpdateDeserializesAll22BotConstructorsAndGeneratedUpdateSmsJobWithoutDuplicates() {
        Set<Integer> seenConstructors = new HashSet<>();

        // 1. updateBotInlineQuery
        TL_bot_updates.TL_updateBotInlineQuery u1 = new TL_bot_updates.TL_updateBotInlineQuery();
        u1.query_id = 11L;
        u1.user_id = 101L;
        u1.query = "cats";
        u1.offset = "0";
        assertTrue(seenConstructors.add(TL_bot_updates.TL_updateBotInlineQuery.constructor));
        TL_bot_updates.TL_updateBotInlineQuery p1 = (TL_bot_updates.TL_updateBotInlineQuery) roundTripUpdate(u1);
        assertEquals(11L, p1.query_id);
        assertEquals("cats", p1.query);

        // 2. updateBotInlineSend
        TL_bot_updates.TL_updateBotInlineSend u2 = new TL_bot_updates.TL_updateBotInlineSend();
        u2.user_id = 102L;
        u2.query = "dogs";
        u2.id = "res_1";
        TL_bot_updates.TL_inputBotInlineMessageID32 inlineMsg = new TL_bot_updates.TL_inputBotInlineMessageID32();
        inlineMsg.dc_id = 2;
        inlineMsg.id = 999L;
        inlineMsg.access_hash = 888L;
        u2.msg_id = inlineMsg;
        assertTrue(seenConstructors.add(TL_bot_updates.TL_updateBotInlineSend.constructor));
        TL_bot_updates.TL_updateBotInlineSend p2 = (TL_bot_updates.TL_updateBotInlineSend) roundTripUpdate(u2);
        assertEquals("res_1", p2.id);
        assertEquals(2, p2.msg_id.dc_id);

        // 3. updateBotCallbackQuery
        TL_bot_updates.TL_updateBotCallbackQuery u3 = new TL_bot_updates.TL_updateBotCallbackQuery();
        u3.query_id = 33L;
        u3.user_id = 103L;
        u3.peer = peerUser(103L);
        u3.msg_id = 42;
        u3.chat_instance = 777L;
        u3.data = "btn_ok".getBytes(StandardCharsets.UTF_8);
        assertTrue(seenConstructors.add(TL_bot_updates.TL_updateBotCallbackQuery.constructor));
        TL_bot_updates.TL_updateBotCallbackQuery p3 = (TL_bot_updates.TL_updateBotCallbackQuery) roundTripUpdate(u3);
        assertEquals(42, p3.msg_id);
        assertArrayEquals("btn_ok".getBytes(StandardCharsets.UTF_8), p3.data);

        // 4. updateInlineBotCallbackQuery
        TL_bot_updates.TL_updateInlineBotCallbackQuery u4 = new TL_bot_updates.TL_updateInlineBotCallbackQuery();
        u4.query_id = 44L;
        u4.user_id = 104L;
        TL_bot_updates.TL_inputBotInlineMessageID64 inlineMsg64 = new TL_bot_updates.TL_inputBotInlineMessageID64();
        inlineMsg64.dc_id = 4;
        inlineMsg64.owner_id = 500L;
        inlineMsg64.id32 = 12;
        inlineMsg64.access_hash = 600L;
        u4.msg_id = inlineMsg64;
        u4.chat_instance = 778L;
        assertTrue(seenConstructors.add(TL_bot_updates.TL_updateInlineBotCallbackQuery.constructor));
        TL_bot_updates.TL_updateInlineBotCallbackQuery p4 = (TL_bot_updates.TL_updateInlineBotCallbackQuery) roundTripUpdate(u4);
        assertEquals(500L, p4.msg_id.owner_id);

        // 5. updateBotWebhookJSON
        TL_bot_updates.TL_updateBotWebhookJSON u5 = new TL_bot_updates.TL_updateBotWebhookJSON();
        u5.data = new TLGen_DataJSON();
        u5.data.data = "{\"ok\":true}";
        assertTrue(seenConstructors.add(TL_bot_updates.TL_updateBotWebhookJSON.constructor));
        TL_bot_updates.TL_updateBotWebhookJSON p5 = (TL_bot_updates.TL_updateBotWebhookJSON) roundTripUpdate(u5);
        assertEquals("{\"ok\":true}", p5.data.data);

        // 6. updateBotWebhookJSONQuery
        TL_bot_updates.TL_updateBotWebhookJSONQuery u6 = new TL_bot_updates.TL_updateBotWebhookJSONQuery();
        u6.query_id = 66L;
        u6.data = new TLGen_DataJSON();
        u6.data.data = "{}";
        u6.timeout = 10;
        assertTrue(seenConstructors.add(TL_bot_updates.TL_updateBotWebhookJSONQuery.constructor));
        TL_bot_updates.TL_updateBotWebhookJSONQuery p6 = (TL_bot_updates.TL_updateBotWebhookJSONQuery) roundTripUpdate(u6);
        assertEquals(10, p6.timeout);

        // 7. updateBotShippingQuery
        TL_bot_updates.TL_updateBotShippingQuery u7 = new TL_bot_updates.TL_updateBotShippingQuery();
        u7.query_id = 77L;
        u7.user_id = 107L;
        u7.payload = new byte[]{1, 2, 3};
        u7.shipping_address = new TLGen_PostAddress();
        u7.shipping_address.street_line1 = "Line 1";
        u7.shipping_address.street_line2 = "";
        u7.shipping_address.city = "Tokyo";
        u7.shipping_address.state = "";
        u7.shipping_address.country_iso2 = "JP";
        u7.shipping_address.post_code = "100-0001";
        assertTrue(seenConstructors.add(TL_bot_updates.TL_updateBotShippingQuery.constructor));
        TL_bot_updates.TL_updateBotShippingQuery p7 = (TL_bot_updates.TL_updateBotShippingQuery) roundTripUpdate(u7);
        assertEquals("JP", p7.shipping_address.country_iso2);

        // 8. updateBotPrecheckoutQuery
        TL_bot_updates.TL_updateBotPrecheckoutQuery u8 = new TL_bot_updates.TL_updateBotPrecheckoutQuery();
        u8.query_id = 88L;
        u8.user_id = 108L;
        u8.payload = new byte[]{4, 5};
        u8.currency = "XTR";
        u8.total_amount = 500L;
        assertTrue(seenConstructors.add(TL_bot_updates.TL_updateBotPrecheckoutQuery.constructor));
        TL_bot_updates.TL_updateBotPrecheckoutQuery p8 = (TL_bot_updates.TL_updateBotPrecheckoutQuery) roundTripUpdate(u8);
        assertEquals("XTR", p8.currency);
        assertEquals(500L, p8.total_amount);

        // 9. updateChatParticipant
        TL_bot_updates.TL_updateChatParticipant u9 = new TL_bot_updates.TL_updateChatParticipant();
        u9.chat_id = 900L;
        u9.date = 1700000200;
        u9.actor_id = 1L;
        u9.user_id = 2L;
        u9.qts = 9;
        assertTrue(seenConstructors.add(TL_bot_updates.TL_updateChatParticipant.constructor));
        TL_bot_updates.TL_updateChatParticipant p9 = (TL_bot_updates.TL_updateChatParticipant) roundTripUpdate(u9);
        assertEquals(900L, p9.chat_id);
        assertEquals(9, p9.qts);

        // 10. updateBotStopped
        TL_bot_updates.TL_updateBotStopped u10 = new TL_bot_updates.TL_updateBotStopped();
        u10.user_id = 110L;
        u10.date = 1700000300;
        u10.stopped = true;
        u10.qts = 10;
        assertTrue(seenConstructors.add(TL_bot_updates.TL_updateBotStopped.constructor));
        TL_bot_updates.TL_updateBotStopped p10 = (TL_bot_updates.TL_updateBotStopped) roundTripUpdate(u10);
        assertTrue(p10.stopped);

        // 11. updateBotChatInviteRequester (current)
        TL_bot_updates.TL_updateBotChatInviteRequester u11 = new TL_bot_updates.TL_updateBotChatInviteRequester();
        u11.flags = 1;
        u11.peer = peerChannel(1111L);
        u11.date = 1700000400;
        u11.user_id = 111L;
        u11.about = "hi";
        u11.invite = sampleInvite();
        u11.qts = 11;
        u11.query_id = 11111L;
        assertTrue(seenConstructors.add(TL_bot_updates.TL_updateBotChatInviteRequester.constructor));
        TL_bot_updates.TL_updateBotChatInviteRequester p11 = (TL_bot_updates.TL_updateBotChatInviteRequester) roundTripUpdate(u11);
        assertEquals(11111L, p11.query_id);

        // 12. updateBotChatInviteRequester_legacy (0x11dfa986 compatibility)
        TL_bot_updates.TL_updateBotChatInviteRequester_legacy u12 = new TL_bot_updates.TL_updateBotChatInviteRequester_legacy();
        u12.peer = peerChannel(1212L);
        u12.date = 1700000500;
        u12.user_id = 112L;
        u12.about = "legacy";
        u12.invite = sampleInvite();
        u12.qts = 12;
        assertTrue(seenConstructors.add(TL_bot_updates.TL_updateBotChatInviteRequester_legacy.constructor));
        TL_bot_updates.TL_updateBotChatInviteRequester_legacy p12 =
                (TL_bot_updates.TL_updateBotChatInviteRequester_legacy) roundTripUpdate(u12);
        assertEquals("legacy", p12.about);

        // 13. updateBotChatBoost
        TL_bot_updates.TL_updateBotChatBoost u13 = new TL_bot_updates.TL_updateBotChatBoost();
        u13.peer = peerChannel(1313L);
        u13.boost = new TL_stories.TL_boost();
        u13.boost.id = "boost_1";
        u13.boost.date = 1700000600;
        u13.boost.expires = 1700099999;
        u13.qts = 13;
        assertTrue(seenConstructors.add(TL_bot_updates.TL_updateBotChatBoost.constructor));
        TL_bot_updates.TL_updateBotChatBoost p13 = (TL_bot_updates.TL_updateBotChatBoost) roundTripUpdate(u13);
        assertEquals("boost_1", p13.boost.id);

        // 14. updateBotMessageReaction
        TL_bot_updates.TL_updateBotMessageReaction u14 = new TL_bot_updates.TL_updateBotMessageReaction();
        u14.peer = peerChannel(1414L);
        u14.msg_id = 140;
        u14.date = 1700000700;
        u14.actor = peerUser(114L);
        TLRPC.TL_reactionEmoji thumbsUp = new TLRPC.TL_reactionEmoji();
        thumbsUp.emoticon = "\uD83D\uDC4D";
        u14.new_reactions.add(thumbsUp);
        u14.qts = 14;
        assertTrue(seenConstructors.add(TL_bot_updates.TL_updateBotMessageReaction.constructor));
        TL_bot_updates.TL_updateBotMessageReaction p14 = (TL_bot_updates.TL_updateBotMessageReaction) roundTripUpdate(u14);
        assertEquals(140, p14.msg_id);
        assertEquals(1, p14.new_reactions.size());

        // 15. updateBotMessageReactions
        TL_bot_updates.TL_updateBotMessageReactions u15 = new TL_bot_updates.TL_updateBotMessageReactions();
        u15.peer = peerChannel(1515L);
        u15.msg_id = 150;
        u15.date = 1700000800;
        TLRPC.TL_reactionCount rc = new TLRPC.TL_reactionCount();
        rc.reaction = thumbsUp;
        rc.count = 3;
        u15.reactions.add(rc);
        u15.qts = 15;
        assertTrue(seenConstructors.add(TL_bot_updates.TL_updateBotMessageReactions.constructor));
        TL_bot_updates.TL_updateBotMessageReactions p15 = (TL_bot_updates.TL_updateBotMessageReactions) roundTripUpdate(u15);
        assertEquals(1, p15.reactions.size());
        assertEquals(3, p15.reactions.get(0).count);

        // 16. updateBotBusinessConnect
        TL_bot_updates.TL_updateBotBusinessConnect u16 = new TL_bot_updates.TL_updateBotBusinessConnect();
        u16.connection = new TL_bot_updates.TL_botBusinessConnection();
        u16.connection.connection_id = "conn_1";
        u16.connection.user_id = 116L;
        u16.connection.dc_id = 2;
        u16.connection.date = 1700000900;
        u16.connection.rights = new TL_account.TL_businessBotRights();
        u16.connection.rights.reply = true;
        u16.qts = 16;
        assertTrue(seenConstructors.add(TL_bot_updates.TL_updateBotBusinessConnect.constructor));
        TL_bot_updates.TL_updateBotBusinessConnect p16 = (TL_bot_updates.TL_updateBotBusinessConnect) roundTripUpdate(u16);
        assertEquals("conn_1", p16.connection.connection_id);
        assertTrue(p16.connection.rights.reply);

        // 17. updateBotNewBusinessMessage
        TL_bot_updates.TL_updateBotNewBusinessMessage u17 = new TL_bot_updates.TL_updateBotNewBusinessMessage();
        u17.connection_id = "conn_2";
        u17.message = sampleMessage(170, 117L);
        u17.qts = 17;
        assertTrue(seenConstructors.add(TL_bot_updates.TL_updateBotNewBusinessMessage.constructor));
        TL_bot_updates.TL_updateBotNewBusinessMessage p17 = (TL_bot_updates.TL_updateBotNewBusinessMessage) roundTripUpdate(u17);
        assertEquals(170, p17.message.id);
        assertEquals(117L, p17.message.peer_id.user_id);

        // 18. updateBotEditBusinessMessage
        TL_bot_updates.TL_updateBotEditBusinessMessage u18 = new TL_bot_updates.TL_updateBotEditBusinessMessage();
        u18.connection_id = "conn_3";
        u18.message = sampleMessage(180, 118L);
        u18.qts = 18;
        assertTrue(seenConstructors.add(TL_bot_updates.TL_updateBotEditBusinessMessage.constructor));
        TL_bot_updates.TL_updateBotEditBusinessMessage p18 = (TL_bot_updates.TL_updateBotEditBusinessMessage) roundTripUpdate(u18);
        assertEquals(180, p18.message.id);

        // 19. updateBotDeleteBusinessMessage
        TL_bot_updates.TL_updateBotDeleteBusinessMessage u19 = new TL_bot_updates.TL_updateBotDeleteBusinessMessage();
        u19.connection_id = "conn_4";
        u19.peer = peerUser(119L);
        u19.messages.addAll(Arrays.asList(1, 2, 3));
        u19.qts = 19;
        assertTrue(seenConstructors.add(TL_bot_updates.TL_updateBotDeleteBusinessMessage.constructor));
        TL_bot_updates.TL_updateBotDeleteBusinessMessage p19 = (TL_bot_updates.TL_updateBotDeleteBusinessMessage) roundTripUpdate(u19);
        assertEquals(Arrays.asList(1, 2, 3), p19.messages);

        // 20. updateBusinessBotCallbackQuery
        TL_bot_updates.TL_updateBusinessBotCallbackQuery u20 = new TL_bot_updates.TL_updateBusinessBotCallbackQuery();
        u20.query_id = 200L;
        u20.user_id = 120L;
        u20.connection_id = "conn_5";
        u20.message = sampleMessage(201, 120L);
        u20.chat_instance = 999L;
        u20.data = new byte[]{9};
        assertTrue(seenConstructors.add(TL_bot_updates.TL_updateBusinessBotCallbackQuery.constructor));
        TL_bot_updates.TL_updateBusinessBotCallbackQuery p20 = (TL_bot_updates.TL_updateBusinessBotCallbackQuery) roundTripUpdate(u20);
        assertEquals("conn_5", p20.connection_id);
        assertEquals(201, p20.message.id);

        // 21. updateBotGuestChatQuery
        TL_bot_updates.TL_updateBotGuestChatQuery u21 = new TL_bot_updates.TL_updateBotGuestChatQuery();
        u21.query_id = 210L;
        u21.message = sampleMessage(211, 121L);
        u21.qts = 21;
        assertTrue(seenConstructors.add(TL_bot_updates.TL_updateBotGuestChatQuery.constructor));
        TL_bot_updates.TL_updateBotGuestChatQuery p21 = (TL_bot_updates.TL_updateBotGuestChatQuery) roundTripUpdate(u21);
        assertEquals(211, p21.message.id);

        // 22. updateBotStarsSubscription
        TL_bot_updates.TL_updateBotStarsSubscription u22 = new TL_bot_updates.TL_updateBotStarsSubscription();
        u22.canceled = true;
        u22.user_id = 122L;
        u22.payload = new byte[]{7, 8};
        u22.qts = 22;
        assertTrue(seenConstructors.add(TL_bot_updates.TL_updateBotStarsSubscription.constructor));
        TL_bot_updates.TL_updateBotStarsSubscription p22 = (TL_bot_updates.TL_updateBotStarsSubscription) roundTripUpdate(u22);
        assertTrue(p22.canceled);

        // 23. Generated official updateSmsJob (must resolve via generated TLGen_Update_updateSmsJob with no duplicate ID)
        TLGen_Update_updateSmsJob u23 = new TLGen_Update_updateSmsJob();
        u23.job_id = "sms_job_42";
        assertTrue(seenConstructors.add(TLGen_Update_updateSmsJob.constructor));
        TLGen_Update_updateSmsJob p23 = (TLGen_Update_updateSmsJob) roundTripUpdate(u23);
        assertEquals("sms_job_42", p23.job_id);

        assertEquals(23, seenConstructors.size());
    }

    @Test
    public void tlGenUpdatePreservesUpstreamUnknownConstructorContract() {
        SerializedData empty = new SerializedData(new byte[0]);
        assertNull(TLGen_Update.TLdeserialize(empty, 0x13572468, false));
        try {
            TLGen_Update.TLdeserialize(empty, 0x13572468, true);
            fail("Expected RuntimeException for unknown constructor when exception=true");
        } catch (RuntimeException expected) {
            assertTrue(expected.getMessage().contains("can't parse magic"));
        } finally {
            empty.cleanup();
        }
    }

    @Test
    public void generatedImportBotAuthorizationMethodMatchesWireContract() {
        TLMethod_auth_importBotAuthorization req = new TLMethod_auth_importBotAuthorization();
        req.flags = 0;
        req.api_id = 12345;
        req.api_hash = "0123456789abcdef0123456789abcdef";
        req.bot_auth_token = "123456:ABCDEF";
        assertEquals(0x67a3ff2c, TLMethod_auth_importBotAuthorization.constructor);
        assertEquals("auth.importBotAuthorization", req.getName());

        SerializedData out = new SerializedData();
        req.serializeToStream(out);
        byte[] bytes = out.toByteArray();
        out.cleanup();

        SerializedData in = new SerializedData(bytes);
        try {
            assertEquals(0x67a3ff2c, in.readInt32(true));
            assertEquals(0, in.readInt32(true));
            assertEquals(12345, in.readInt32(true));
            assertEquals("0123456789abcdef0123456789abcdef", in.readString(true));
            assertEquals("123456:ABCDEF", in.readString(true));
            assertEquals(0, in.remaining());
        } finally {
            in.cleanup();
        }
    }

    @Test
    public void customSchemaFieldsOnGeneratedPollAndDialogFilterWork() {
        TLGen_Poll_poll sourcePoll = new TLGen_Poll_poll();
        sourcePoll.translatedQuestion = "Translated Q";
        TLRPC.TL_pollAnswer ans = new TLRPC.TL_pollAnswer();
        ans.option = new byte[]{1};
        ans.text = new TLRPC.TL_textWithEntities();
        ans.text.text = "A";
        ans.translatedText = "Translated A";
        sourcePoll.answers.add(ans);

        TLRPC.TL_messageMediaPoll sourceMedia = new TLRPC.TL_messageMediaPoll();
        sourceMedia.poll = sourcePoll;

        TLGen_Poll targetPoll = new TLGen_Poll_poll();
        TLRPC.TL_pollAnswer targetAns = new TLRPC.TL_pollAnswer();
        targetAns.option = new byte[]{1};
        targetAns.text = new TLRPC.TL_textWithEntities();
        targetAns.text.text = "A";
        targetPoll.answers.add(targetAns);

        PollTranslationUpdater.applyPollTranslations(sourceMedia, targetPoll);
        assertEquals("Translated Q", targetPoll.translatedQuestion);
        assertEquals("Translated A", targetPoll.answers.get(0).translatedText);

        TLGen_DialogFilter filter = new TLGen_DialogFilter_dialogFilter();
        filter.emoticon = "\uD83D\uDCAC";
        assertEquals("\uD83D\uDCAC", filter.emoticon);
    }
}
