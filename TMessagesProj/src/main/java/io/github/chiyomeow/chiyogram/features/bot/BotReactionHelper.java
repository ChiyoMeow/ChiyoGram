package io.github.chiyomeow.chiyogram.features.bot;

import static org.telegram.messenger.AndroidUtilities.dp;

import android.graphics.drawable.Drawable;
import android.graphics.drawable.InsetDrawable;

import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_bot_updates;
import org.telegram.tlgen.*;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Standard free bot reactions catalog, emoji normalization, drawable rendering, and bot reaction update conversion.
 */
public final class BotReactionHelper {

    private static final String[] BOT_STANDARD_REACTIONS = new String[]{
            "👍", "👎", "❤", "🔥", "🥰", "👏", "😁", "🤔", "🤯", "😱", "🤬", "😢", "🎉", "🤩", "🤮", "💩",
            "🙏", "👌", "🕊", "🤡", "🥱", "🥴", "😍", "🐳", "❤‍🔥", "🌚", "🌭", "💯", "🤣", "⚡", "🍌", "🏆",
            "💔", "🤨", "😐", "🍓", "🍾", "💋", "🖕", "😈", "😴", "😭", "🤓", "👻", "👨‍💻", "👀", "🎃", "🙈",
            "😇", "😨", "🤝", "✍", "🤗", "🫡", "🎅", "🎄", "☃", "💅", "🤪", "🗿", "🆒", "💘", "🙉", "🦄",
            "😘", "💊", "🙊", "😎", "👾", "🤷‍♂", "🤷", "🤷‍♀", "😡"
    };

    private static final Set<String> BOT_STANDARD_REACTION_SET = new HashSet<>();
    private static List<TLGen_AvailableReaction> fallbackBotReactionsList;
    private static HashMap<String, TLGen_AvailableReaction> fallbackBotReactionsMap;

    static {
        for (String emoji : BOT_STANDARD_REACTIONS) {
            BOT_STANDARD_REACTION_SET.add(normalizeReactionEmoji(emoji));
        }
    }

    private BotReactionHelper() {
    }

    public static String normalizeReactionEmoji(String emoticon) {
        return emoticon == null ? "" : emoticon.replace("\uFE0F", "");
    }

    public static boolean isFreeBotStandardReaction(String emoticon) {
        return emoticon != null && !emoticon.isEmpty()
                && BOT_STANDARD_REACTION_SET.contains(normalizeReactionEmoji(emoticon));
    }

    private static synchronized void ensureFallbackBotReactions() {
        if (fallbackBotReactionsList != null) {
            return;
        }
        ArrayList<TLGen_AvailableReaction> list = new ArrayList<>(BOT_STANDARD_REACTIONS.length);
        HashMap<String, TLGen_AvailableReaction> map = new HashMap<>(BOT_STANDARD_REACTIONS.length * 2);
        for (int i = 0; i < BOT_STANDARD_REACTIONS.length; i++) {
            String emoji = BOT_STANDARD_REACTIONS[i];
            TLGen_AvailableReaction r = new TLGen_AvailableReaction();
            r.reaction = emoji;
            r.title = emoji;
            r.inactive = false;
            r.premium = false;
            r.positionInList = i;
            list.add(r);
            map.put(emoji, r);
            if (i < 16) {
                org.telegram.messenger.Emoji.preloadEmoji(emoji);
            }
        }
        fallbackBotReactionsList = Collections.unmodifiableList(list);
        fallbackBotReactionsMap = map;
    }

    /**
     * Returns only official, free, non-inactive standard reactions usable by bots.
     * Uses local Emoji drawables (null TGS document refs) so bots never fail on
     * cross-account file_references or render blank/grey circles in the picker.
     */
    public static List<TLGen_AvailableReaction> getBotAvailableReactions(int botAccount) {
        ensureFallbackBotReactions();
        return fallbackBotReactionsList;
    }

    public static HashMap<String, TLGen_AvailableReaction> getBotReactionsMap(int botAccount) {
        ensureFallbackBotReactions();
        return fallbackBotReactionsMap;
    }

    public static Drawable getReactionEmojiDrawable(String emoticon, int insetDp) {
        if (emoticon == null || emoticon.isEmpty()) {
            return null;
        }
        Drawable d = org.telegram.messenger.Emoji.getEmojiBigDrawable(emoticon);
        if (d instanceof org.telegram.messenger.Emoji.EmojiDrawable) {
            ((org.telegram.messenger.Emoji.EmojiDrawable) d).fullSize = false;
        }
        if (d != null && insetDp > 0) {
            return new InsetDrawable(d, dp(insetDp));
        }
        return d;
    }

    private static boolean sameReaction(TLRPC.Reaction a, TLRPC.Reaction b) {
        if (a == b) {
            return true;
        }
        if (a == null || b == null) {
            return false;
        }
        if (a instanceof TLRPC.TL_reactionEmoji && b instanceof TLRPC.TL_reactionEmoji) {
            return normalizeReactionEmoji(((TLRPC.TL_reactionEmoji) a).emoticon)
                    .equals(normalizeReactionEmoji(((TLRPC.TL_reactionEmoji) b).emoticon));
        }
        if (a instanceof TLRPC.TL_reactionCustomEmoji && b instanceof TLRPC.TL_reactionCustomEmoji) {
            return ((TLRPC.TL_reactionCustomEmoji) a).document_id == ((TLRPC.TL_reactionCustomEmoji) b).document_id;
        }
        return a instanceof TLRPC.TL_reactionPaid && b instanceof TLRPC.TL_reactionPaid;
    }

    private static TLRPC.ReactionCount findReactionCount(TLGen_MessageReactions mr, TLRPC.Reaction target) {
        if (mr == null || mr.results == null || target == null) {
            return null;
        }
        for (int i = 0; i < mr.results.size(); i++) {
            TLRPC.ReactionCount rc = mr.results.get(i);
            if (rc != null && sameReaction(rc.reaction, target)) {
                return rc;
            }
        }
        return null;
    }

    /**
     * Converts Telegram bot-only reaction updates (updateBotMessageReaction / updateBotMessageReactions)
     * into a standard TL_updateMessageReactions merged with locally cached message reactions.
     * Must be called on stageQueue (same thread as MessagesController.processUpdateArray).
     */
    public static TLGen_Update_updateMessageReactions convertBotReactionUpdate(int currentAccount, TLGen_Update baseUpdate) {
        if (baseUpdate instanceof TL_bot_updates.TL_updateBotMessageReactions) {
            TL_bot_updates.TL_updateBotMessageReactions upd = (TL_bot_updates.TL_updateBotMessageReactions) baseUpdate;
            if (upd.peer == null) {
                return null;
            }
            long dialogId = MessageObject.getPeerId(upd.peer);
            TLRPC.Message existingMsg = MessagesStorage.getInstance(currentAccount).getMessage(dialogId, upd.msg_id);
            TLGen_MessageReactions existingReactions = existingMsg != null ? existingMsg.reactions : null;

            TLGen_MessageReactions_messageReactions mr = new TLGen_MessageReactions_messageReactions();
            mr.results = new ArrayList<>();
            if (upd.reactions != null) {
                for (int i = 0; i < upd.reactions.size(); i++) {
                    TLRPC.ReactionCount incoming = upd.reactions.get(i);
                    if (incoming == null || incoming.reaction == null || incoming.count <= 0) {
                        continue;
                    }
                    TLRPC.ReactionCount prev = findReactionCount(existingReactions, incoming.reaction);
                    if (prev != null && prev.chosen) {
                        incoming.chosen = true;
                        incoming.flags |= 1;
                        incoming.chosen_order = prev.chosen_order;
                    }
                    mr.results.add(incoming);
                }
            }
            TLGen_Update_updateMessageReactions synthetic = new TLGen_Update_updateMessageReactions();
            synthetic.peer = upd.peer;
            synthetic.msg_id = upd.msg_id;
            synthetic.reactions = mr;
            synthetic.updateUnreadState = false;
            return synthetic;
        }

        if (baseUpdate instanceof TL_bot_updates.TL_updateBotMessageReaction) {
            TL_bot_updates.TL_updateBotMessageReaction upd = (TL_bot_updates.TL_updateBotMessageReaction) baseUpdate;
            if (upd.peer == null) {
                return null;
            }
            long dialogId = MessageObject.getPeerId(upd.peer);
            long actorId = upd.actor != null ? MessageObject.getPeerId(upd.actor) : 0;
            long selfId = UserConfig.getInstance(currentAccount).getClientUserId();
            boolean isSelf = actorId != 0 && actorId == selfId;

            TLRPC.Message existingMsg = MessagesStorage.getInstance(currentAccount).getMessage(dialogId, upd.msg_id);
            TLGen_MessageReactions_messageReactions mr;
            if (existingMsg != null && existingMsg.reactions instanceof TLGen_MessageReactions_messageReactions) {
                mr = (TLGen_MessageReactions_messageReactions) existingMsg.reactions;
            } else {
                mr = new TLGen_MessageReactions_messageReactions();
                if (existingMsg != null && existingMsg.reactions != null) {
                    if (existingMsg.reactions.results != null) {
                        mr.results.addAll(existingMsg.reactions.results);
                    }
                    if (existingMsg.reactions.recent_reactions != null) {
                        mr.recent_reactions.addAll(existingMsg.reactions.recent_reactions);
                    }
                }
            }
            mr.can_see_list = true;
            mr.flags |= 4;

            if (upd.old_reactions != null) {
                for (int i = 0; i < upd.old_reactions.size(); i++) {
                    TLRPC.Reaction oldR = upd.old_reactions.get(i);
                    if (oldR == null) {
                        continue;
                    }
                    boolean removedRecent = false;
                    if (actorId != 0 && mr.recent_reactions != null) {
                        for (int j = 0; j < mr.recent_reactions.size(); j++) {
                            TLGen_MessagePeerReaction pr = mr.recent_reactions.get(j);
                            if (pr != null && pr.peer_id != null && MessageObject.getPeerId(pr.peer_id) == actorId && sameReaction(pr.reaction, oldR)) {
                                mr.recent_reactions.remove(j);
                                removedRecent = true;
                                j--;
                            }
                        }
                    }
                    TLRPC.ReactionCount rc = findReactionCount(mr, oldR);
                    if (rc != null) {
                        if (isSelf) {
                            if (rc.chosen) {
                                rc.chosen = false;
                                rc.flags &= ~1;
                                rc.count--;
                            }
                        } else if (removedRecent || rc.count > 0) {
                            rc.count--;
                        }
                        if (rc.count <= 0) {
                            mr.results.remove(rc);
                        }
                    }
                }
            }

            if (upd.new_reactions != null) {
                for (int i = 0; i < upd.new_reactions.size(); i++) {
                    TLRPC.Reaction newR = upd.new_reactions.get(i);
                    if (newR == null) {
                        continue;
                    }
                    boolean alreadyTrackedForActor = false;
                    if (actorId != 0 && mr.recent_reactions != null) {
                        for (int j = 0; j < mr.recent_reactions.size(); j++) {
                            TLGen_MessagePeerReaction pr = mr.recent_reactions.get(j);
                            if (pr != null && pr.peer_id != null && MessageObject.getPeerId(pr.peer_id) == actorId && sameReaction(pr.reaction, newR)) {
                                alreadyTrackedForActor = true;
                                break;
                            }
                        }
                    }
                    TLRPC.ReactionCount rc = findReactionCount(mr, newR);
                    if (isSelf) {
                        if (rc == null) {
                            rc = new TLRPC.TL_reactionCount();
                            rc.reaction = newR;
                            rc.count = 1;
                            rc.chosen = true;
                            rc.flags |= 1;
                            mr.results.add(rc);
                        } else if (!rc.chosen) {
                            rc.chosen = true;
                            rc.flags |= 1;
                            rc.count++;
                        }
                    } else if (!alreadyTrackedForActor) {
                        if (rc == null) {
                            rc = new TLRPC.TL_reactionCount();
                            rc.reaction = newR;
                            rc.count = 1;
                            mr.results.add(rc);
                        } else {
                            rc.count++;
                        }
                    }
                    if (upd.actor != null && !alreadyTrackedForActor) {
                        TLGen_MessagePeerReaction_messagePeerReaction pr = new TLGen_MessagePeerReaction_messagePeerReaction();
                        pr.peer_id = upd.actor;
                        pr.date = upd.date;
                        pr.reaction = newR;
                        mr.recent_reactions.add(0, pr);
                        while (mr.recent_reactions.size() > 10) {
                            mr.recent_reactions.remove(mr.recent_reactions.size() - 1);
                        }
                    }
                }
            }

            if (!mr.recent_reactions.isEmpty()) {
                mr.flags |= 2;
            } else {
                mr.flags &= ~2;
            }

            TLGen_Update_updateMessageReactions synthetic = new TLGen_Update_updateMessageReactions();
            synthetic.peer = upd.peer;
            synthetic.msg_id = upd.msg_id;
            synthetic.reactions = mr;
            synthetic.updateUnreadState = false;
            return synthetic;
        }
        return null;
    }
}
