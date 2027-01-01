package io.github.chiyomeow.chiyogram.features.privacy.lastseen;

import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.R;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ChatActivity;

import java.util.ArrayList;
import java.util.List;

import io.github.chiyomeow.chiyogram.features.privacy.SpyPrivacyConfig;

/**
 * Facade for local last-seen observation and formatting, delegating storage to
 * {@link LastSeenRepository}.
 */
public final class LastSeenController {

    private LastSeenController() {
    }

    public static void invalidatePendingAndCache() {
        LastSeenRepository existing = LastSeenRepository.getDefaultOrNull();
        if (existing != null) {
            existing.invalidatePendingAndCache();
        }
    }

    public static void preload() {
        LastSeenRepository.getInstance().preload();
    }

    public static void saveLastSeen(long userId, int timestamp) {
        LastSeenRepository.getInstance().saveLastSeen(userId, timestamp);
    }

    public static int getLastSeen(long userId) {
        return LastSeenRepository.getInstance().getLastSeen(userId);
    }

    public static String getFormattedLastSeenOrDefault(TLRPC.User user, boolean[] madeShorter, String defaultValue) {
        int savedLastSeen = getLastSeen(user.id);
        if (savedLastSeen > 0) {
            return LocaleController.formatDateOnline(savedLastSeen, madeShorter);
        }
        return defaultValue;
    }

    public static String formatRelativeLastSeen(long dateSeconds) {
        long nowSeconds = System.currentTimeMillis() / 1000L;
        long diff = Math.max(0L, nowSeconds - dateSeconds);
        String relative;
        if (diff < 60) {
            relative = LocaleController.getString(R.string.LessMinuteAgo);
        } else if (diff < 3600) {
            relative = LocaleController.formatPluralString("MinutesAgo", Math.max(1, (int) (diff / 60)));
        } else if (diff < 86400) {
            relative = LocaleController.formatPluralString("HoursAgo", Math.max(1, (int) (diff / 3600)));
        } else if (diff < 30L * 86400) {
            relative = LocaleController.formatPluralString("DaysAgo", Math.max(1, (int) (diff / 86400)));
        } else if (diff < 365L * 86400) {
            relative = LocaleController.formatPluralString("MonthsAgo", Math.max(1, (int) (diff / (30L * 86400))));
        } else {
            relative = LocaleController.formatPluralString("YearsAgo", Math.max(1, (int) (diff / (365L * 86400))));
        }
        return LocaleController.formatString(R.string.LastSeenFormatted, relative);
    }

    private static long getPeerId(TLRPC.Peer peer) {
        if (peer == null) {
            return 0;
        }
        if (peer.user_id != 0) {
            return peer.user_id;
        }
        if (peer.chat_id != 0) {
            return -peer.chat_id;
        }
        if (peer.channel_id != 0) {
            return -peer.channel_id;
        }
        return 0;
    }

    private static int getLastMessageDate(long userId, ArrayList<MessageObject> messageObjects) {
        int lastMessageDate = 0;
        for (int i = 0, size = messageObjects.size(); i < size; i++) {
            MessageObject messageObject = messageObjects.get(i);
            if (messageObject == null || messageObject.messageOwner == null) {
                continue;
            }
            if (messageObject.getFromChatId() != userId) {
                continue;
            }
            int date = messageObject.messageOwner.date;
            if (date > lastMessageDate) {
                lastMessageDate = date;
            }
        }
        return lastMessageDate;
    }

    private static int getLastReactionDate(long userId, ArrayList<MessageObject> messageObjects) {
        int lastReactionDate = 0;
        for (int i = 0, size = messageObjects.size(); i < size; i++) {
            MessageObject messageObject = messageObjects.get(i);
            if (messageObject == null || messageObject.messageOwner == null) {
                continue;
            }
            if (messageObject.messageOwner.reactions == null || messageObject.messageOwner.reactions.recent_reactions == null) {
                continue;
            }
            for (int j = 0, rSize = messageObject.messageOwner.reactions.recent_reactions.size(); j < rSize; j++) {
                TLRPC.MessagePeerReaction reaction = messageObject.messageOwner.reactions.recent_reactions.get(j);
                if (reaction == null || reaction.peer_id == null || reaction.date <= 0) {
                    continue;
                }
                if (MessageObject.getPeerId(reaction.peer_id) != userId) {
                    continue;
                }
                if (reaction.date > lastReactionDate) {
                    lastReactionDate = reaction.date;
                }
            }
        }
        return lastReactionDate;
    }

    public static void saveLastSeenFromLoadedMessages(
            long userId,
            long selfUserId,
            ArrayList<MessageObject> messages,
            ChatActivity.ChatActivityAdapter chatAdapter
    ) {
        if (!SpyPrivacyConfig.SAVE_LOCAL_LAST_SEEN.get()) {
            return;
        }
        if (userId <= 0 || userId == selfUserId) {
            return;
        }
        ArrayList<MessageObject> messageObjects = chatAdapter != null ? chatAdapter.getMessages() : messages;
        if (messageObjects == null) {
            return;
        }
        int lastMessageDate = getLastMessageDate(userId, messageObjects);
        if (lastMessageDate > 0) {
            saveLastSeen(userId, lastMessageDate);
        }
        int lastReactionDate = getLastReactionDate(userId, messageObjects);
        if (lastReactionDate > 0) {
            saveLastSeen(userId, lastReactionDate);
        }
    }

    public static void saveLastSeenFromMessageReactions(TLRPC.TL_messageReactions reactions, long selfUserId) {
        if (reactions == null || reactions.recent_reactions == null || reactions.recent_reactions.isEmpty()) {
            return;
        }
        saveLastSeenFromPeerReactions(reactions.recent_reactions, selfUserId);
    }

    public static void saveLastSeenFromPeerReactions(List<TLRPC.MessagePeerReaction> reactions, long selfUserId) {
        if (!SpyPrivacyConfig.SAVE_LOCAL_LAST_SEEN.get()) {
            return;
        }
        if (reactions == null || reactions.isEmpty()) {
            return;
        }
        for (int i = 0; i < reactions.size(); i++) {
            TLRPC.MessagePeerReaction reaction = reactions.get(i);
            if (reaction == null || reaction.peer_id == null || reaction.date <= 0) {
                continue;
            }
            long peerId = getPeerId(reaction.peer_id);
            if (peerId <= 0 || peerId == selfUserId) {
                continue;
            }
            saveLastSeen(peerId, reaction.date);
        }
    }
}
