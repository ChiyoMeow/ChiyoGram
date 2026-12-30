package com.radolyn.ayugram.utils;

import com.radolyn.ayugram.database.AyuData;
import io.github.chiyomeow.chiyogram.core.database.ChiyoDatabaseManager;
import io.github.chiyomeow.chiyogram.core.database.dao.LastSeenDao;
import io.github.chiyomeow.chiyogram.core.database.entities.LastSeenEntity;

import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.R;
import org.telegram.messenger.support.LongSparseIntArray;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ChatActivity;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import io.github.chiyomeow.chiyogram.core.ChiyoQueues;
import xyz.nextalone.nagram.NaConfig;

public class LastSeenHelper {
    private static final int FLUSH_DELAY_MS = 5000;
    private static final int CLEANUP_DAYS = 7;

    private static final LongSparseIntArray cache = new LongSparseIntArray();
    private static final LongSparseIntArray pending = new LongSparseIntArray();
    private static final AtomicLong stateEpoch = new AtomicLong(1L);
    private static final AtomicBoolean listenerRegistered = new AtomicBoolean(false);
    private static volatile boolean flushScheduled;
    private static volatile long pendingGeneration;

    private static ChiyoDatabaseManager getDatabaseManager() {
        ChiyoDatabaseManager manager = AyuData.getDatabaseManager();
        if (listenerRegistered.compareAndSet(false, true)) {
            manager.addLifecycleListener((event, previousGeneration, newGeneration) -> {
                if (event == ChiyoDatabaseManager.LifecycleEvent.CLOSED
                        || event == ChiyoDatabaseManager.LifecycleEvent.REPLACED
                        || event == ChiyoDatabaseManager.LifecycleEvent.CLEANED) {
                    invalidatePendingAndCache();
                }
            });
        }
        return manager;
    }

    public static void invalidatePendingAndCache() {
        stateEpoch.incrementAndGet();
        synchronized (cache) {
            cache.clear();
        }
        synchronized (pending) {
            pending.clear();
            pendingGeneration = 0L;
            flushScheduled = false;
        }
    }

    public static void preload() {
        if (!NaConfig.INSTANCE.getSaveLocalLastSeen().Bool()) {
            return;
        }
        ChiyoDatabaseManager manager = getDatabaseManager();
        long expectedGeneration = manager.getGeneration();
        long expectedEpoch = stateEpoch.get();
        if (expectedGeneration <= 0L) {
            return;
        }
        ChiyoQueues.lastSeenQueue.postRunnable(() -> {
            if (stateEpoch.get() != expectedEpoch) {
                return;
            }
            int cutoff = (int) (System.currentTimeMillis() / 1000) - CLEANUP_DAYS * 24 * 60 * 60;
            List<LastSeenEntity> loaded = new ArrayList<>();
            boolean ok = manager.runInTransactionIfGeneration(expectedGeneration, session -> {
                LastSeenDao dao = session.lastSeenDao();
                dao.deleteOlderThan(cutoff);
                loaded.addAll(dao.getAll());
            });
            if (!ok || stateEpoch.get() != expectedEpoch || manager.getGeneration() != expectedGeneration) {
                return;
            }
            synchronized (cache) {
                if (stateEpoch.get() != expectedEpoch) {
                    return;
                }
                for (LastSeenEntity e : loaded) {
                    int cached = cache.get(e.userId, 0);
                    if (cached < e.lastSeen) {
                        cache.put(e.userId, e.lastSeen);
                    }
                }
                for (int i = cache.size() - 1; i >= 0; i--) {
                    if (cache.valueAt(i) < cutoff) {
                        cache.removeAt(i);
                    }
                }
            }
        });
    }

    public static void saveLastSeen(long userId, int timestamp) {
        if (!NaConfig.INSTANCE.getSaveLocalLastSeen().Bool() || timestamp <= 0) {
            return;
        }
        ChiyoDatabaseManager manager = getDatabaseManager();
        long currentGeneration = manager.getGeneration();
        if (currentGeneration <= 0L) {
            return;
        }
        synchronized (cache) {
            int cached = cache.get(userId, 0);
            if (cached >= timestamp) return;
            cache.put(userId, timestamp);
        }
        long expectedEpoch;
        synchronized (pending) {
            if (pendingGeneration != 0L && pendingGeneration != currentGeneration) {
                pending.clear();
            }
            pendingGeneration = currentGeneration;
            pending.put(userId, timestamp);
            expectedEpoch = stateEpoch.get();
        }
        scheduleFlush(currentGeneration, expectedEpoch);
    }

    private static void scheduleFlush(long expectedGeneration, long expectedEpoch) {
        synchronized (pending) {
            if (flushScheduled) {
                return;
            }
            flushScheduled = true;
        }
        ChiyoQueues.lastSeenQueue.postRunnable(() -> flushPending(expectedGeneration, expectedEpoch), FLUSH_DELAY_MS);
    }

    private static void flushPending(long expectedGeneration, long expectedEpoch) {
        if (!NaConfig.INSTANCE.getSaveLocalLastSeen().Bool()) {
            synchronized (pending) {
                pending.clear();
                pendingGeneration = 0L;
                flushScheduled = false;
            }
            return;
        }

        List<LastSeenEntity> toWrite;
        long batchGeneration;
        synchronized (pending) {
            if (stateEpoch.get() != expectedEpoch
                    || pending.size() == 0
                    || pendingGeneration != expectedGeneration) {
                flushScheduled = false;
                return;
            }
            batchGeneration = pendingGeneration;
            toWrite = new ArrayList<>(pending.size());
            for (int i = 0; i < pending.size(); i++) {
                LastSeenEntity e = new LastSeenEntity();
                e.userId = pending.keyAt(i);
                e.lastSeen = pending.valueAt(i);
                toWrite.add(e);
            }
            pending.clear();
        }

        ChiyoDatabaseManager manager = getDatabaseManager();
        boolean written = false;
        boolean generationStillCurrent = true;
        try {
            written = manager.writeIfGeneration(batchGeneration, session -> session.lastSeenDao().upsertAll(toWrite));
            if (!written) {
                generationStillCurrent = false;
            }
        } catch (Exception e) {
            FileLog.e(e);
            generationStillCurrent = manager.getGeneration() == batchGeneration && stateEpoch.get() == expectedEpoch;
        }
        if (!written && generationStillCurrent) {
            requeuePending(toWrite, batchGeneration, expectedEpoch);
        }

        long nextGen = 0L;
        long nextEpoch = 0L;
        synchronized (pending) {
            if (pending.size() > 0 && pendingGeneration > 0L) {
                nextGen = pendingGeneration;
                nextEpoch = stateEpoch.get();
            } else {
                flushScheduled = false;
            }
        }
        if (nextGen > 0L) {
            final long scheduleGen = nextGen;
            final long scheduleEpoch = nextEpoch;
            ChiyoQueues.lastSeenQueue.postRunnable(() -> flushPending(scheduleGen, scheduleEpoch), FLUSH_DELAY_MS);
        }
    }

    private static void requeuePending(List<LastSeenEntity> toRequeue, long batchGeneration, long expectedEpoch) {
        synchronized (pending) {
            if (stateEpoch.get() != expectedEpoch) {
                return;
            }
            if (pendingGeneration != 0L && pendingGeneration != batchGeneration) {
                return;
            }
            pendingGeneration = batchGeneration;
            for (int i = 0; i < toRequeue.size(); i++) {
                LastSeenEntity e = toRequeue.get(i);
                int existing = pending.get(e.userId, 0);
                if (existing < e.lastSeen) {
                    pending.put(e.userId, e.lastSeen);
                }
            }
        }
    }

    public static int getLastSeen(long userId) {
        if (!NaConfig.INSTANCE.getSaveLocalLastSeen().Bool()) {
            return 0;
        }
        synchronized (cache) {
            return cache.get(userId, 0);
        }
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

    public static void saveLastSeenFromLoadedMessages(long userId, long selfUserId, ArrayList<MessageObject> messages, ChatActivity.ChatActivityAdapter chatAdapter) {
        if (!NaConfig.INSTANCE.getSaveLocalLastSeen().Bool()) {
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
            LastSeenHelper.saveLastSeen(userId, lastMessageDate);
        }
        int lastReactionDate = getLastReactionDate(userId, messageObjects);
        if (lastReactionDate > 0) {
            LastSeenHelper.saveLastSeen(userId, lastReactionDate);
        }
    }

    public static void saveLastSeenFromMessageReactions(TLRPC.TL_messageReactions reactions, long selfUserId) {
        if (reactions == null || reactions.recent_reactions == null || reactions.recent_reactions.isEmpty()) {
            return;
        }
        saveLastSeenFromPeerReactions(reactions.recent_reactions, selfUserId);
    }

    public static void saveLastSeenFromPeerReactions(List<TLRPC.MessagePeerReaction> reactions, long selfUserId) {
        if (!NaConfig.INSTANCE.getSaveLocalLastSeen().Bool()) {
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
