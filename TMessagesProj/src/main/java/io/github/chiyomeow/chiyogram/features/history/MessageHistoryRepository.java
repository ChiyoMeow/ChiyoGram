package io.github.chiyomeow.chiyogram.features.history;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.Utilities;

import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

import io.github.chiyomeow.chiyogram.core.database.ChiyoDatabaseManager;
import io.github.chiyomeow.chiyogram.core.database.DatabaseUnavailableException;
import io.github.chiyomeow.chiyogram.core.database.entities.DeletedMessageFull;
import io.github.chiyomeow.chiyogram.core.database.entities.EditedMessage;

/**
 * Domain repository for deleted-message and edit-revision queries, backed by
 * {@link ChiyoDatabaseManager} and a bounded per-{@code (userId, dialogId)} edit-revision index
 * cache so UI callers (e.g., chat context menus) never query SQLite on the main thread.
 */
public final class MessageHistoryRepository implements DeletedMessageReadStore {

    private static final int MAX_CACHED_DIALOGS = 96;
    private static final Object SINGLETON_LOCK = new Object();
    private static volatile MessageHistoryRepository defaultInstance;

    private record DialogKey(long userId, long dialogId) {
    }

    @NonNull
    public static MessageHistoryRepository getInstance() {
        MessageHistoryRepository current = defaultInstance;
        if (current == null) {
            synchronized (SINGLETON_LOCK) {
                current = defaultInstance;
                if (current == null) {
                    current = new MessageHistoryRepository(
                            ChiyoDatabaseManager.initializeDefault(ApplicationLoader.applicationContext),
                            Utilities.globalQueue::postRunnable
                    );
                    defaultInstance = current;
                }
            }
        }
        return current;
    }

    @Nullable
    public static MessageHistoryRepository getDefaultOrNull() {
        return defaultInstance;
    }

    private final ChiyoDatabaseManager databaseManager;
    private final Consumer<Runnable> backgroundExecutor;
    private final AtomicLong globalEpoch = new AtomicLong(1L);
    private final ConcurrentHashMap<Long, AtomicLong> accountEpochs = new ConcurrentHashMap<>();
    private final Object cacheLock = new Object();
    private final LinkedHashMap<DialogKey, Set<Integer>> editedIdsCache =
            new LinkedHashMap<>(32, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<DialogKey, Set<Integer>> eldest) {
                    return size() > MAX_CACHED_DIALOGS;
                }
            };
    private final Set<DialogKey> inflightPrefetches = new HashSet<>();

    public MessageHistoryRepository(
            @NonNull ChiyoDatabaseManager databaseManager,
            @NonNull Consumer<Runnable> backgroundExecutor
    ) {
        this.databaseManager = Objects.requireNonNull(databaseManager, "databaseManager");
        this.backgroundExecutor = Objects.requireNonNull(backgroundExecutor, "backgroundExecutor");
        this.databaseManager.addLifecycleListener((event, prevGen, newGen) -> {
            if (event == ChiyoDatabaseManager.LifecycleEvent.CLOSED
                    || event == ChiyoDatabaseManager.LifecycleEvent.REPLACED
                    || event == ChiyoDatabaseManager.LifecycleEvent.CLEANED) {
                invalidateAll();
            }
        });
    }

    private long currentAccountEpoch(long userId) {
        AtomicLong counter = accountEpochs.get(userId);
        return counter != null ? counter.get() : 0L;
    }

    private boolean isEpochStillValid(long userId, long expectedGlobalEpoch, long expectedAccountEpoch) {
        return globalEpoch.get() == expectedGlobalEpoch && currentAccountEpoch(userId) == expectedAccountEpoch;
    }

    public void invalidateAll() {
        globalEpoch.incrementAndGet();
        synchronized (cacheLock) {
            editedIdsCache.clear();
            inflightPrefetches.clear();
        }
    }

    public void invalidateAccount(long userId) {
        if (userId == 0L) {
            return;
        }
        accountEpochs.computeIfAbsent(userId, ignored -> new AtomicLong(0L)).incrementAndGet();
        synchronized (cacheLock) {
            Iterator<DialogKey> it = editedIdsCache.keySet().iterator();
            while (it.hasNext()) {
                if (it.next().userId() == userId) {
                    it.remove();
                }
            }
            inflightPrefetches.removeIf(k -> k.userId() == userId);
        }
    }

    public void invalidateDialog(long userId, long dialogId) {
        if (userId == 0L || dialogId == 0L) {
            return;
        }
        DialogKey key = new DialogKey(userId, dialogId);
        synchronized (cacheLock) {
            editedIdsCache.remove(key);
            inflightPrefetches.remove(key);
        }
    }

    /**
     * Records a newly saved edit revision in the in-memory cache so UI menus see it immediately
     * without re-querying SQLite.
     */
    public void recordEditedMessage(long userId, long dialogId, int messageId) {
        if (userId == 0L || dialogId == 0L || messageId == 0) {
            return;
        }
        DialogKey key = new DialogKey(userId, dialogId);
        synchronized (cacheLock) {
            Set<Integer> ids = editedIdsCache.get(key);
            if (ids != null) {
                ids.add(messageId);
            }
        }
    }

    public void recordEditedMessagesRemoved(long userId, long dialogId, List<Integer> messageIds) {
        if (userId == 0L || dialogId == 0L || messageIds == null || messageIds.isEmpty()) {
            return;
        }
        DialogKey key = new DialogKey(userId, dialogId);
        synchronized (cacheLock) {
            Set<Integer> ids = editedIdsCache.get(key);
            if (ids != null) {
                ids.removeAll(messageIds);
            }
        }
    }

    public boolean isEditedDialogWarmed(long userId, long dialogId) {
        if (userId == 0L || dialogId == 0L) {
            return false;
        }
        synchronized (cacheLock) {
            return editedIdsCache.containsKey(new DialogKey(userId, dialogId));
        }
    }

    /**
     * Non-blocking O(1) lookup safe on the main thread. If the dialog has not been warmed yet,
     * schedules an async background prefetch and returns {@code false} without touching SQLite.
     */
    public boolean hasAnyRevisionsCached(long userId, long dialogId, int messageId) {
        if (userId == 0L || dialogId == 0L || messageId == 0) {
            return false;
        }
        DialogKey key = new DialogKey(userId, dialogId);
        boolean shouldPrefetch = false;
        synchronized (cacheLock) {
            Set<Integer> ids = editedIdsCache.get(key);
            if (ids != null) {
                return ids.contains(messageId);
            }
            if (!inflightPrefetches.contains(key)) {
                shouldPrefetch = true;
            }
        }
        if (shouldPrefetch) {
            prefetchEditedMessageIdsAsync(userId, dialogId);
        }
        return false;
    }

    public void prefetchEditedMessageIdsAsync(long userId, long dialogId) {
        if (userId == 0L || dialogId == 0L) {
            return;
        }
        long expectedGeneration = databaseManager.getGeneration();
        if (expectedGeneration <= 0L) {
            return;
        }
        DialogKey key = new DialogKey(userId, dialogId);
        long expectedGlobalEpoch = globalEpoch.get();
        long expectedAccountEpoch = currentAccountEpoch(userId);
        synchronized (cacheLock) {
            if (editedIdsCache.containsKey(key) || !inflightPrefetches.add(key)) {
                return;
            }
        }
        backgroundExecutor.accept(() -> {
            try {
                if (!isEpochStillValid(userId, expectedGlobalEpoch, expectedAccountEpoch)) {
                    return;
                }
                List<Integer> loaded = databaseManager.readIfGeneration(
                        expectedGeneration,
                        session -> session.editedMessageDao().getEditedMessageIdsByDialog(userId, dialogId),
                        null
                );
                if (loaded == null
                        || !isEpochStillValid(userId, expectedGlobalEpoch, expectedAccountEpoch)
                        || databaseManager.getGeneration() != expectedGeneration) {
                    return;
                }
                synchronized (cacheLock) {
                    if (isEpochStillValid(userId, expectedGlobalEpoch, expectedAccountEpoch)) {
                        Set<Integer> existing = editedIdsCache.get(key);
                        if (existing != null) {
                            existing.addAll(loaded);
                        } else {
                            editedIdsCache.put(key, new HashSet<>(loaded));
                        }
                    }
                }
            } catch (DatabaseUnavailableException ignored) {
            } finally {
                synchronized (cacheLock) {
                    inflightPrefetches.remove(key);
                }
            }
        });
    }

    public void isDeletedMessageAsync(long userId, long dialogId, int messageId, @NonNull Consumer<Boolean> callback) {
        Objects.requireNonNull(callback, "callback");
        if (userId == 0L || dialogId == 0L || messageId == 0) {
            callback.accept(false);
            return;
        }
        long expectedGeneration = databaseManager.getGeneration();
        long expectedGlobalEpoch = globalEpoch.get();
        long expectedAccountEpoch = currentAccountEpoch(userId);
        if (expectedGeneration <= 0L) {
            callback.accept(false);
            return;
        }
        backgroundExecutor.accept(() -> {
            boolean found = false;
            try {
                if (isEpochStillValid(userId, expectedGlobalEpoch, expectedAccountEpoch)) {
                    Boolean res = databaseManager.readIfGeneration(
                            expectedGeneration,
                            session -> session.deletedMessageDao().getMessage(userId, dialogId, messageId) != null,
                            Boolean.FALSE
                    );
                    found = Boolean.TRUE.equals(res)
                            && isEpochStillValid(userId, expectedGlobalEpoch, expectedAccountEpoch);
                }
            } catch (DatabaseUnavailableException ignored) {
            }
            callback.accept(found);
        });
    }

    public void getRevisionsAsync(
            long userId,
            long dialogId,
            int messageId,
            @NonNull Consumer<List<EditedMessage>> callback
    ) {
        Objects.requireNonNull(callback, "callback");
        if (userId == 0L || dialogId == 0L || messageId == 0) {
            callback.accept(Collections.emptyList());
            return;
        }
        long expectedGeneration = databaseManager.getGeneration();
        long expectedGlobalEpoch = globalEpoch.get();
        long expectedAccountEpoch = currentAccountEpoch(userId);
        if (expectedGeneration <= 0L) {
            callback.accept(Collections.emptyList());
            return;
        }
        backgroundExecutor.accept(() -> {
            List<EditedMessage> result = Collections.emptyList();
            try {
                if (isEpochStillValid(userId, expectedGlobalEpoch, expectedAccountEpoch)) {
                    List<EditedMessage> loaded = databaseManager.readIfGeneration(
                            expectedGeneration,
                            session -> session.editedMessageDao().getAllRevisions(userId, dialogId, messageId),
                            null
                    );
                    if (loaded != null && isEpochStillValid(userId, expectedGlobalEpoch, expectedAccountEpoch)) {
                        result = loaded;
                    }
                }
            } catch (DatabaseUnavailableException ignored) {
            }
            callback.accept(result);
        });
    }

    @Override
    @Nullable
    public DeletedMessageFull getDeletedMessage(long userId, long dialogId, int messageId) {
        if (userId == 0L || dialogId == 0L || messageId == 0) {
            return null;
        }
        try {
            return databaseManager.read(session -> session.deletedMessageDao().getMessage(userId, dialogId, messageId));
        } catch (DatabaseUnavailableException e) {
            return null;
        }
    }
}
