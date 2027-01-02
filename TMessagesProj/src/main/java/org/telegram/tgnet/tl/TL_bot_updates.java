package org.telegram.tgnet.tl;

import org.telegram.tgnet.InputSerializedData;
import org.telegram.tgnet.OutputSerializedData;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.Vector;
import org.telegram.tlgen.*;

import java.util.ArrayList;

/**
 * Bot-only MTProto Update constructors omitted from the regular user Android client schema.
 * Registered via {@code external} directives in {@code TMessagesProj/src/main/tlgen/classes.tlgen}
 * so {@link TLGen_Update#TLdeserialize} dispatches them directly and prevents TLParseException
 * from aborting Updates / Difference packets and stalling bot pts/qts synchronization.
 */
public class TL_bot_updates {

    public static TLGen_Update fromConstructor(int constructor) {
        switch (constructor) {
            case TL_updateBotInlineQuery.constructor:
                return new TL_updateBotInlineQuery();
            case TL_updateBotInlineSend.constructor:
                return new TL_updateBotInlineSend();
            case TL_updateBotCallbackQuery.constructor:
                return new TL_updateBotCallbackQuery();
            case TL_updateInlineBotCallbackQuery.constructor:
                return new TL_updateInlineBotCallbackQuery();
            case TL_updateBotWebhookJSON.constructor:
                return new TL_updateBotWebhookJSON();
            case TL_updateBotWebhookJSONQuery.constructor:
                return new TL_updateBotWebhookJSONQuery();
            case TL_updateBotShippingQuery.constructor:
                return new TL_updateBotShippingQuery();
            case TL_updateBotPrecheckoutQuery.constructor:
                return new TL_updateBotPrecheckoutQuery();
            case TL_updateChatParticipant.constructor:
                return new TL_updateChatParticipant();
            case TL_updateBotStopped.constructor:
                return new TL_updateBotStopped();
            case TL_updateBotChatInviteRequester.constructor:
                return new TL_updateBotChatInviteRequester();
            case TL_updateBotChatInviteRequester_legacy.constructor:
                return new TL_updateBotChatInviteRequester_legacy();
            case TL_updateBotChatBoost.constructor:
                return new TL_updateBotChatBoost();
            case TL_updateBotMessageReaction.constructor:
                return new TL_updateBotMessageReaction();
            case TL_updateBotMessageReactions.constructor:
                return new TL_updateBotMessageReactions();
            case TL_updateBotBusinessConnect.constructor:
                return new TL_updateBotBusinessConnect();
            case TL_updateBotNewBusinessMessage.constructor:
                return new TL_updateBotNewBusinessMessage();
            case TL_updateBotEditBusinessMessage.constructor:
                return new TL_updateBotEditBusinessMessage();
            case TL_updateBotDeleteBusinessMessage.constructor:
                return new TL_updateBotDeleteBusinessMessage();
            case TL_updateBusinessBotCallbackQuery.constructor:
                return new TL_updateBusinessBotCallbackQuery();
            case TL_updateBotGuestChatQuery.constructor:
                return new TL_updateBotGuestChatQuery();
            case TL_updateBotStarsSubscription.constructor:
                return new TL_updateBotStarsSubscription();
            default:
                return null;
        }
    }

    public static abstract class BotInputBotInlineMessageID extends TLObject {
        public int dc_id;
        public long owner_id;
        public long id;
        public int id32;
        public long access_hash;

        public static BotInputBotInlineMessageID TLdeserialize(InputSerializedData stream, int constructor, boolean exception) {
            BotInputBotInlineMessageID result = null;
            switch (constructor) {
                case TL_inputBotInlineMessageID32.constructor:
                    result = new TL_inputBotInlineMessageID32();
                    break;
                case TL_inputBotInlineMessageID64.constructor:
                    result = new TL_inputBotInlineMessageID64();
                    break;
            }
            return TLdeserialize(BotInputBotInlineMessageID.class, result, stream, constructor, exception);
        }
    }

    public static class TL_inputBotInlineMessageID32 extends BotInputBotInlineMessageID {
        public static final int constructor = 0x890c3d89;

        @Override
        public void readParams(InputSerializedData stream, boolean exception) {
            dc_id = stream.readInt32(exception);
            id = stream.readInt64(exception);
            access_hash = stream.readInt64(exception);
        }

        @Override
        public void serializeToStream(OutputSerializedData stream) {
            stream.writeInt32(constructor);
            stream.writeInt32(dc_id);
            stream.writeInt64(id);
            stream.writeInt64(access_hash);
        }
    }

    public static class TL_inputBotInlineMessageID64 extends BotInputBotInlineMessageID {
        public static final int constructor = 0xb6d915d7;

        @Override
        public void readParams(InputSerializedData stream, boolean exception) {
            dc_id = stream.readInt32(exception);
            owner_id = stream.readInt64(exception);
            id32 = stream.readInt32(exception);
            access_hash = stream.readInt64(exception);
        }

        @Override
        public void serializeToStream(OutputSerializedData stream) {
            stream.writeInt32(constructor);
            stream.writeInt32(dc_id);
            stream.writeInt64(owner_id);
            stream.writeInt32(id32);
            stream.writeInt64(access_hash);
        }
    }

    public static class TL_botBusinessConnection extends TLObject {
        public static final int constructor = 0x8f34b2f5;

        public int flags;
        public boolean disabled;
        public String connection_id;
        public long user_id;
        public int dc_id;
        public int date;
        public TL_account.TL_businessBotRights rights;

        public static TL_botBusinessConnection TLdeserialize(InputSerializedData stream, int constructor, boolean exception) {
            TL_botBusinessConnection result = constructor == TL_botBusinessConnection.constructor ? new TL_botBusinessConnection() : null;
            return TLdeserialize(TL_botBusinessConnection.class, result, stream, constructor, exception);
        }

        @Override
        public void readParams(InputSerializedData stream, boolean exception) {
            flags = stream.readInt32(exception);
            disabled = hasFlag(flags, FLAG_1);
            connection_id = stream.readString(exception);
            user_id = stream.readInt64(exception);
            dc_id = stream.readInt32(exception);
            date = stream.readInt32(exception);
            if (hasFlag(flags, FLAG_2)) {
                rights = TL_account.TL_businessBotRights.TLdeserialize(stream, stream.readInt32(exception), exception);
            }
        }

        @Override
        public void serializeToStream(OutputSerializedData stream) {
            stream.writeInt32(constructor);
            flags = setFlag(flags, FLAG_1, disabled);
            flags = setFlag(flags, FLAG_2, rights != null);
            stream.writeInt32(flags);
            stream.writeString(connection_id);
            stream.writeInt64(user_id);
            stream.writeInt32(dc_id);
            stream.writeInt32(date);
            if (rights != null) {
                rights.serializeToStream(stream);
            }
        }
    }

    public static class TL_updateBotInlineQuery extends TLGen_Update {
        public static final int constructor = 0x496f379c;

        public int flags;
        public long query_id;
        public long user_id;
        public String query;
        public TLGen_GeoPoint geo;
        public TLGen_InlineQueryPeerType peer_type;
        public String offset;

        @Override
        public void readParams(InputSerializedData stream, boolean exception) {
            flags = stream.readInt32(exception);
            query_id = stream.readInt64(exception);
            user_id = stream.readInt64(exception);
            query = stream.readString(exception);
            if (hasFlag(flags, FLAG_0)) {
                geo = TLGen_GeoPoint.TLdeserialize(stream, stream.readInt32(exception), exception);
            }
            if (hasFlag(flags, FLAG_1)) {
                peer_type = TLGen_InlineQueryPeerType.TLdeserialize(stream, stream.readInt32(exception), exception);
            }
            offset = stream.readString(exception);
        }

        @Override
        public void serializeToStream(OutputSerializedData stream) {
            stream.writeInt32(constructor);
            flags = setFlag(flags, FLAG_0, geo != null);
            flags = setFlag(flags, FLAG_1, peer_type != null);
            stream.writeInt32(flags);
            stream.writeInt64(query_id);
            stream.writeInt64(user_id);
            stream.writeString(query);
            if (geo != null) {
                geo.serializeToStream(stream);
            }
            if (peer_type != null) {
                peer_type.serializeToStream(stream);
            }
            stream.writeString(offset);
        }
    }

    public static class TL_updateBotInlineSend extends TLGen_Update {
        public static final int constructor = 0x12f12a07;

        public int flags;
        public long user_id;
        public String query;
        public TLGen_GeoPoint geo;
        public String id;
        public BotInputBotInlineMessageID msg_id;

        @Override
        public void readParams(InputSerializedData stream, boolean exception) {
            flags = stream.readInt32(exception);
            user_id = stream.readInt64(exception);
            query = stream.readString(exception);
            if (hasFlag(flags, FLAG_0)) {
                geo = TLGen_GeoPoint.TLdeserialize(stream, stream.readInt32(exception), exception);
            }
            id = stream.readString(exception);
            if (hasFlag(flags, FLAG_1)) {
                msg_id = BotInputBotInlineMessageID.TLdeserialize(stream, stream.readInt32(exception), exception);
            }
        }

        @Override
        public void serializeToStream(OutputSerializedData stream) {
            stream.writeInt32(constructor);
            flags = setFlag(flags, FLAG_0, geo != null);
            flags = setFlag(flags, FLAG_1, msg_id != null);
            stream.writeInt32(flags);
            stream.writeInt64(user_id);
            stream.writeString(query);
            if (geo != null) {
                geo.serializeToStream(stream);
            }
            stream.writeString(id);
            if (msg_id != null) {
                msg_id.serializeToStream(stream);
            }
        }
    }

    public static class TL_updateBotCallbackQuery extends TLGen_Update {
        public static final int constructor = 0xb9cfc48d;

        public int flags;
        public long query_id;
        public long user_id;
        public TLGen_Peer peer;
        public int msg_id;
        public long chat_instance;
        public byte[] data;
        public String game_short_name;

        @Override
        public void readParams(InputSerializedData stream, boolean exception) {
            flags = stream.readInt32(exception);
            query_id = stream.readInt64(exception);
            user_id = stream.readInt64(exception);
            peer = TLGen_Peer.TLdeserialize(stream, stream.readInt32(exception), exception);
            msg_id = stream.readInt32(exception);
            chat_instance = stream.readInt64(exception);
            if (hasFlag(flags, FLAG_0)) {
                data = stream.readByteArray(exception);
            }
            if (hasFlag(flags, FLAG_1)) {
                game_short_name = stream.readString(exception);
            }
        }

        @Override
        public void serializeToStream(OutputSerializedData stream) {
            stream.writeInt32(constructor);
            flags = setFlag(flags, FLAG_0, data != null);
            flags = setFlag(flags, FLAG_1, game_short_name != null);
            stream.writeInt32(flags);
            stream.writeInt64(query_id);
            stream.writeInt64(user_id);
            peer.serializeToStream(stream);
            stream.writeInt32(msg_id);
            stream.writeInt64(chat_instance);
            if (data != null) {
                stream.writeByteArray(data);
            }
            if (game_short_name != null) {
                stream.writeString(game_short_name);
            }
        }
    }

    public static class TL_updateInlineBotCallbackQuery extends TLGen_Update {
        public static final int constructor = 0x691e9052;

        public int flags;
        public long query_id;
        public long user_id;
        public BotInputBotInlineMessageID msg_id;
        public long chat_instance;
        public byte[] data;
        public String game_short_name;

        @Override
        public void readParams(InputSerializedData stream, boolean exception) {
            flags = stream.readInt32(exception);
            query_id = stream.readInt64(exception);
            user_id = stream.readInt64(exception);
            msg_id = BotInputBotInlineMessageID.TLdeserialize(stream, stream.readInt32(exception), exception);
            chat_instance = stream.readInt64(exception);
            if (hasFlag(flags, FLAG_0)) {
                data = stream.readByteArray(exception);
            }
            if (hasFlag(flags, FLAG_1)) {
                game_short_name = stream.readString(exception);
            }
        }

        @Override
        public void serializeToStream(OutputSerializedData stream) {
            stream.writeInt32(constructor);
            flags = setFlag(flags, FLAG_0, data != null);
            flags = setFlag(flags, FLAG_1, game_short_name != null);
            stream.writeInt32(flags);
            stream.writeInt64(query_id);
            stream.writeInt64(user_id);
            msg_id.serializeToStream(stream);
            stream.writeInt64(chat_instance);
            if (data != null) {
                stream.writeByteArray(data);
            }
            if (game_short_name != null) {
                stream.writeString(game_short_name);
            }
        }
    }

    public static class TL_updateBotWebhookJSON extends TLGen_Update {
        public static final int constructor = 0x8317c0c3;

        public TLGen_DataJSON data;

        @Override
        public void readParams(InputSerializedData stream, boolean exception) {
            data = TLGen_DataJSON.TLdeserialize(stream, stream.readInt32(exception), exception);
        }

        @Override
        public void serializeToStream(OutputSerializedData stream) {
            stream.writeInt32(constructor);
            data.serializeToStream(stream);
        }
    }

    public static class TL_updateBotWebhookJSONQuery extends TLGen_Update {
        public static final int constructor = 0x9b9240a6;

        public long query_id;
        public TLGen_DataJSON data;
        public int timeout;

        @Override
        public void readParams(InputSerializedData stream, boolean exception) {
            query_id = stream.readInt64(exception);
            data = TLGen_DataJSON.TLdeserialize(stream, stream.readInt32(exception), exception);
            timeout = stream.readInt32(exception);
        }

        @Override
        public void serializeToStream(OutputSerializedData stream) {
            stream.writeInt32(constructor);
            stream.writeInt64(query_id);
            data.serializeToStream(stream);
            stream.writeInt32(timeout);
        }
    }

    public static class TL_updateBotShippingQuery extends TLGen_Update {
        public static final int constructor = 0xb5aefd7d;

        public long query_id;
        public long user_id;
        public byte[] payload;
        public TLGen_PostAddress shipping_address;

        @Override
        public void readParams(InputSerializedData stream, boolean exception) {
            query_id = stream.readInt64(exception);
            user_id = stream.readInt64(exception);
            payload = stream.readByteArray(exception);
            shipping_address = TLGen_PostAddress.TLdeserialize(stream, stream.readInt32(exception), exception);
        }

        @Override
        public void serializeToStream(OutputSerializedData stream) {
            stream.writeInt32(constructor);
            stream.writeInt64(query_id);
            stream.writeInt64(user_id);
            stream.writeByteArray(payload);
            shipping_address.serializeToStream(stream);
        }
    }

    public static class TL_updateBotPrecheckoutQuery extends TLGen_Update {
        public static final int constructor = 0x8caa9a96;

        public int flags;
        public long query_id;
        public long user_id;
        public byte[] payload;
        public TLGen_PaymentRequestedInfo info;
        public String shipping_option_id;
        public String currency;
        public long total_amount;

        @Override
        public void readParams(InputSerializedData stream, boolean exception) {
            flags = stream.readInt32(exception);
            query_id = stream.readInt64(exception);
            user_id = stream.readInt64(exception);
            payload = stream.readByteArray(exception);
            if (hasFlag(flags, FLAG_0)) {
                info = TLGen_PaymentRequestedInfo.TLdeserialize(stream, stream.readInt32(exception), exception);
            }
            if (hasFlag(flags, FLAG_1)) {
                shipping_option_id = stream.readString(exception);
            }
            currency = stream.readString(exception);
            total_amount = stream.readInt64(exception);
        }

        @Override
        public void serializeToStream(OutputSerializedData stream) {
            stream.writeInt32(constructor);
            flags = setFlag(flags, FLAG_0, info != null);
            flags = setFlag(flags, FLAG_1, shipping_option_id != null);
            stream.writeInt32(flags);
            stream.writeInt64(query_id);
            stream.writeInt64(user_id);
            stream.writeByteArray(payload);
            if (info != null) {
                info.serializeToStream(stream);
            }
            if (shipping_option_id != null) {
                stream.writeString(shipping_option_id);
            }
            stream.writeString(currency);
            stream.writeInt64(total_amount);
        }
    }

    public static class TL_updateChatParticipant extends TLGen_Update {
        public static final int constructor = 0xd087663a;

        public int flags;
        public long chat_id;
        public int date;
        public long actor_id;
        public long user_id;
        public TLRPC.ChatParticipant prev_participant;
        public TLRPC.ChatParticipant new_participant;
        public TLGen_ExportedChatInvite invite;
        public int qts;

        @Override
        public void readParams(InputSerializedData stream, boolean exception) {
            flags = stream.readInt32(exception);
            chat_id = stream.readInt64(exception);
            date = stream.readInt32(exception);
            actor_id = stream.readInt64(exception);
            user_id = stream.readInt64(exception);
            if (hasFlag(flags, FLAG_0)) {
                prev_participant = TLRPC.ChatParticipant.TLdeserialize(stream, stream.readInt32(exception), exception);
            }
            if (hasFlag(flags, FLAG_1)) {
                new_participant = TLRPC.ChatParticipant.TLdeserialize(stream, stream.readInt32(exception), exception);
            }
            if (hasFlag(flags, FLAG_2)) {
                invite = TLGen_ExportedChatInvite.TLdeserialize(stream, stream.readInt32(exception), exception);
            }
            qts = stream.readInt32(exception);
        }

        @Override
        public void serializeToStream(OutputSerializedData stream) {
            stream.writeInt32(constructor);
            flags = setFlag(flags, FLAG_0, prev_participant != null);
            flags = setFlag(flags, FLAG_1, new_participant != null);
            flags = setFlag(flags, FLAG_2, invite != null);
            stream.writeInt32(flags);
            stream.writeInt64(chat_id);
            stream.writeInt32(date);
            stream.writeInt64(actor_id);
            stream.writeInt64(user_id);
            if (prev_participant != null) {
                prev_participant.serializeToStream(stream);
            }
            if (new_participant != null) {
                new_participant.serializeToStream(stream);
            }
            if (invite != null) {
                invite.serializeToStream(stream);
            }
            stream.writeInt32(qts);
        }
    }

    public static class TL_updateBotStopped extends TLGen_Update {
        public static final int constructor = 0xc4870a49;

        public long user_id;
        public int date;
        public boolean stopped;
        public int qts;

        @Override
        public void readParams(InputSerializedData stream, boolean exception) {
            user_id = stream.readInt64(exception);
            date = stream.readInt32(exception);
            stopped = stream.readBool(exception);
            qts = stream.readInt32(exception);
        }

        @Override
        public void serializeToStream(OutputSerializedData stream) {
            stream.writeInt32(constructor);
            stream.writeInt64(user_id);
            stream.writeInt32(date);
            stream.writeBool(stopped);
            stream.writeInt32(qts);
        }
    }

    public static class TL_updateBotChatInviteRequester extends TLGen_Update {
        public static final int constructor = 0x7cb34d79;

        public int flags;
        public TLGen_Peer peer;
        public int date;
        public long user_id;
        public String about;
        public TLGen_ExportedChatInvite invite;
        public int qts;
        public long query_id;

        @Override
        public void readParams(InputSerializedData stream, boolean exception) {
            flags = stream.readInt32(exception);
            peer = TLGen_Peer.TLdeserialize(stream, stream.readInt32(exception), exception);
            date = stream.readInt32(exception);
            user_id = stream.readInt64(exception);
            about = stream.readString(exception);
            invite = TLGen_ExportedChatInvite.TLdeserialize(stream, stream.readInt32(exception), exception);
            qts = stream.readInt32(exception);
            if (hasFlag(flags, FLAG_0)) {
                query_id = stream.readInt64(exception);
            }
        }

        @Override
        public void serializeToStream(OutputSerializedData stream) {
            stream.writeInt32(constructor);
            stream.writeInt32(flags);
            peer.serializeToStream(stream);
            stream.writeInt32(date);
            stream.writeInt64(user_id);
            stream.writeString(about);
            invite.serializeToStream(stream);
            stream.writeInt32(qts);
            if (hasFlag(flags, FLAG_0)) {
                stream.writeInt64(query_id);
            }
        }
    }

    public static class TL_updateBotChatInviteRequester_legacy extends TLGen_Update {
        public static final int constructor = 0x11dfa986;

        public TLGen_Peer peer;
        public int date;
        public long user_id;
        public String about;
        public TLGen_ExportedChatInvite invite;
        public int qts;

        @Override
        public void readParams(InputSerializedData stream, boolean exception) {
            peer = TLGen_Peer.TLdeserialize(stream, stream.readInt32(exception), exception);
            date = stream.readInt32(exception);
            user_id = stream.readInt64(exception);
            about = stream.readString(exception);
            invite = TLGen_ExportedChatInvite.TLdeserialize(stream, stream.readInt32(exception), exception);
            qts = stream.readInt32(exception);
        }

        @Override
        public void serializeToStream(OutputSerializedData stream) {
            stream.writeInt32(constructor);
            peer.serializeToStream(stream);
            stream.writeInt32(date);
            stream.writeInt64(user_id);
            stream.writeString(about);
            invite.serializeToStream(stream);
            stream.writeInt32(qts);
        }
    }

    public static class TL_updateBotChatBoost extends TLGen_Update {
        public static final int constructor = 0x904dd49c;

        public TLGen_Peer peer;
        public TL_stories.Boost boost;
        public int qts;

        @Override
        public void readParams(InputSerializedData stream, boolean exception) {
            peer = TLGen_Peer.TLdeserialize(stream, stream.readInt32(exception), exception);
            boost = TL_stories.Boost.TLdeserialize(stream, stream.readInt32(exception), exception);
            qts = stream.readInt32(exception);
        }

        @Override
        public void serializeToStream(OutputSerializedData stream) {
            stream.writeInt32(constructor);
            peer.serializeToStream(stream);
            boost.serializeToStream(stream);
            stream.writeInt32(qts);
        }
    }

    public static class TL_updateBotMessageReaction extends TLGen_Update {
        public static final int constructor = 0xac21d3ce;

        public TLGen_Peer peer;
        public int msg_id;
        public int date;
        public TLGen_Peer actor;
        public ArrayList<TLRPC.Reaction> old_reactions = new ArrayList<>();
        public ArrayList<TLRPC.Reaction> new_reactions = new ArrayList<>();
        public int qts;

        @Override
        public void readParams(InputSerializedData stream, boolean exception) {
            peer = TLGen_Peer.TLdeserialize(stream, stream.readInt32(exception), exception);
            msg_id = stream.readInt32(exception);
            date = stream.readInt32(exception);
            actor = TLGen_Peer.TLdeserialize(stream, stream.readInt32(exception), exception);
            old_reactions = Vector.deserialize(stream, TLRPC.Reaction::TLdeserialize, exception);
            new_reactions = Vector.deserialize(stream, TLRPC.Reaction::TLdeserialize, exception);
            qts = stream.readInt32(exception);
        }

        @Override
        public void serializeToStream(OutputSerializedData stream) {
            stream.writeInt32(constructor);
            peer.serializeToStream(stream);
            stream.writeInt32(msg_id);
            stream.writeInt32(date);
            actor.serializeToStream(stream);
            Vector.serialize(stream, old_reactions);
            Vector.serialize(stream, new_reactions);
            stream.writeInt32(qts);
        }
    }

    public static class TL_updateBotMessageReactions extends TLGen_Update {
        public static final int constructor = 0x09cb7759;

        public TLGen_Peer peer;
        public int msg_id;
        public int date;
        public ArrayList<TLRPC.ReactionCount> reactions = new ArrayList<>();
        public int qts;

        @Override
        public void readParams(InputSerializedData stream, boolean exception) {
            peer = TLGen_Peer.TLdeserialize(stream, stream.readInt32(exception), exception);
            msg_id = stream.readInt32(exception);
            date = stream.readInt32(exception);
            reactions = Vector.deserialize(stream, TLRPC.ReactionCount::TLdeserialize, exception);
            qts = stream.readInt32(exception);
        }

        @Override
        public void serializeToStream(OutputSerializedData stream) {
            stream.writeInt32(constructor);
            peer.serializeToStream(stream);
            stream.writeInt32(msg_id);
            stream.writeInt32(date);
            Vector.serialize(stream, reactions);
            stream.writeInt32(qts);
        }
    }

    public static class TL_updateBotBusinessConnect extends TLGen_Update {
        public static final int constructor = 0x8ae5c97a;

        public TL_botBusinessConnection connection;
        public int qts;

        @Override
        public void readParams(InputSerializedData stream, boolean exception) {
            connection = TL_botBusinessConnection.TLdeserialize(stream, stream.readInt32(exception), exception);
            qts = stream.readInt32(exception);
        }

        @Override
        public void serializeToStream(OutputSerializedData stream) {
            stream.writeInt32(constructor);
            connection.serializeToStream(stream);
            stream.writeInt32(qts);
        }
    }

    public static class TL_updateBotNewBusinessMessage extends TLGen_Update {
        public static final int constructor = 0x9ddb347c;

        public int flags;
        public String connection_id;
        public TLRPC.Message message;
        public TLRPC.Message reply_to_message;
        public int qts;

        @Override
        public void readParams(InputSerializedData stream, boolean exception) {
            flags = stream.readInt32(exception);
            connection_id = stream.readString(exception);
            message = TLRPC.Message.TLdeserialize(stream, stream.readInt32(exception), exception);
            if (hasFlag(flags, FLAG_0)) {
                reply_to_message = TLRPC.Message.TLdeserialize(stream, stream.readInt32(exception), exception);
            }
            qts = stream.readInt32(exception);
        }

        @Override
        public void serializeToStream(OutputSerializedData stream) {
            stream.writeInt32(constructor);
            flags = setFlag(flags, FLAG_0, reply_to_message != null);
            stream.writeInt32(flags);
            stream.writeString(connection_id);
            message.serializeToStream(stream);
            if (reply_to_message != null) {
                reply_to_message.serializeToStream(stream);
            }
            stream.writeInt32(qts);
        }
    }

    public static class TL_updateBotEditBusinessMessage extends TLGen_Update {
        public static final int constructor = 0x07df587c;

        public int flags;
        public String connection_id;
        public TLRPC.Message message;
        public TLRPC.Message reply_to_message;
        public int qts;

        @Override
        public void readParams(InputSerializedData stream, boolean exception) {
            flags = stream.readInt32(exception);
            connection_id = stream.readString(exception);
            message = TLRPC.Message.TLdeserialize(stream, stream.readInt32(exception), exception);
            if (hasFlag(flags, FLAG_0)) {
                reply_to_message = TLRPC.Message.TLdeserialize(stream, stream.readInt32(exception), exception);
            }
            qts = stream.readInt32(exception);
        }

        @Override
        public void serializeToStream(OutputSerializedData stream) {
            stream.writeInt32(constructor);
            flags = setFlag(flags, FLAG_0, reply_to_message != null);
            stream.writeInt32(flags);
            stream.writeString(connection_id);
            message.serializeToStream(stream);
            if (reply_to_message != null) {
                reply_to_message.serializeToStream(stream);
            }
            stream.writeInt32(qts);
        }
    }

    public static class TL_updateBotDeleteBusinessMessage extends TLGen_Update {
        public static final int constructor = 0xa02a982e;

        public String connection_id;
        public TLGen_Peer peer;
        public ArrayList<Integer> messages = new ArrayList<>();
        public int qts;

        @Override
        public void readParams(InputSerializedData stream, boolean exception) {
            connection_id = stream.readString(exception);
            peer = TLGen_Peer.TLdeserialize(stream, stream.readInt32(exception), exception);
            messages = Vector.deserializeInt(stream, exception);
            qts = stream.readInt32(exception);
        }

        @Override
        public void serializeToStream(OutputSerializedData stream) {
            stream.writeInt32(constructor);
            stream.writeString(connection_id);
            peer.serializeToStream(stream);
            Vector.serializeInt(stream, messages);
            stream.writeInt32(qts);
        }
    }

    public static class TL_updateBusinessBotCallbackQuery extends TLGen_Update {
        public static final int constructor = 0x1ea2fda7;

        public int flags;
        public long query_id;
        public long user_id;
        public String connection_id;
        public TLRPC.Message message;
        public TLRPC.Message reply_to_message;
        public long chat_instance;
        public byte[] data;

        @Override
        public void readParams(InputSerializedData stream, boolean exception) {
            flags = stream.readInt32(exception);
            query_id = stream.readInt64(exception);
            user_id = stream.readInt64(exception);
            connection_id = stream.readString(exception);
            message = TLRPC.Message.TLdeserialize(stream, stream.readInt32(exception), exception);
            if (hasFlag(flags, FLAG_2)) {
                reply_to_message = TLRPC.Message.TLdeserialize(stream, stream.readInt32(exception), exception);
            }
            chat_instance = stream.readInt64(exception);
            if (hasFlag(flags, FLAG_0)) {
                data = stream.readByteArray(exception);
            }
        }

        @Override
        public void serializeToStream(OutputSerializedData stream) {
            stream.writeInt32(constructor);
            flags = setFlag(flags, FLAG_0, data != null);
            flags = setFlag(flags, FLAG_2, reply_to_message != null);
            stream.writeInt32(flags);
            stream.writeInt64(query_id);
            stream.writeInt64(user_id);
            stream.writeString(connection_id);
            message.serializeToStream(stream);
            if (reply_to_message != null) {
                reply_to_message.serializeToStream(stream);
            }
            stream.writeInt64(chat_instance);
            if (data != null) {
                stream.writeByteArray(data);
            }
        }
    }

    public static class TL_updateBotGuestChatQuery extends TLGen_Update {
        public static final int constructor = 0xcdd4093d;

        public int flags;
        public long query_id;
        public TLRPC.Message message;
        public ArrayList<TLRPC.Message> reference_messages = new ArrayList<>();
        public int qts;

        @Override
        public void readParams(InputSerializedData stream, boolean exception) {
            flags = stream.readInt32(exception);
            query_id = stream.readInt64(exception);
            message = TLRPC.Message.TLdeserialize(stream, stream.readInt32(exception), exception);
            if (hasFlag(flags, FLAG_0)) {
                reference_messages = Vector.deserialize(stream, TLRPC.Message::TLdeserialize, exception);
            }
            qts = stream.readInt32(exception);
        }

        @Override
        public void serializeToStream(OutputSerializedData stream) {
            stream.writeInt32(constructor);
            flags = setFlag(flags, FLAG_0, reference_messages != null && !reference_messages.isEmpty());
            stream.writeInt32(flags);
            stream.writeInt64(query_id);
            message.serializeToStream(stream);
            if (hasFlag(flags, FLAG_0)) {
                Vector.serialize(stream, reference_messages);
            }
            stream.writeInt32(qts);
        }
    }

    public static class TL_updateBotStarsSubscription extends TLGen_Update {
        public static final int constructor = 0x6c0d8e23;

        public int flags;
        public boolean canceled;
        public boolean payment_failed;
        public boolean restored;
        public long user_id;
        public byte[] payload;
        public int qts;

        @Override
        public void readParams(InputSerializedData stream, boolean exception) {
            flags = stream.readInt32(exception);
            canceled = hasFlag(flags, FLAG_0);
            payment_failed = hasFlag(flags, FLAG_1);
            restored = hasFlag(flags, FLAG_2);
            user_id = stream.readInt64(exception);
            payload = stream.readByteArray(exception);
            qts = stream.readInt32(exception);
        }

        @Override
        public void serializeToStream(OutputSerializedData stream) {
            stream.writeInt32(constructor);
            flags = setFlag(flags, FLAG_0, canceled);
            flags = setFlag(flags, FLAG_1, payment_failed);
            flags = setFlag(flags, FLAG_2, restored);
            stream.writeInt32(flags);
            stream.writeInt64(user_id);
            stream.writeByteArray(payload);
            stream.writeInt32(qts);
        }
    }
}
