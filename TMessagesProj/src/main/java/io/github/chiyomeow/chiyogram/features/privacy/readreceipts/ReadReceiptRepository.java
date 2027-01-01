package io.github.chiyomeow.chiyogram.features.privacy.readreceipts;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.ApplicationLoader;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

import io.github.chiyomeow.chiyogram.core.ChiyoQueues;
import io.github.chiyomeow.chiyogram.core.database.ChiyoDatabaseManager;
import io.github.chiyomeow.chiyogram.core.database.DatabaseUnavailableException;
import io.github.chiyomeow.chiyogram.core.database.entities.ReadReceiptEntity;
import io.github.chiyomeow.chiyogram.features.privacy.SpyPrivacyConfig;

/**
 * Domain repository for per-account local read receipts, isolating all Room queries off the main
 * thread via a bounded per-{@code (userId, dialogId)} range cache and generation-guarded async
 * reads/writes.
 */
public final class ReadReceiptRepository {

    private static final int MAX_CACHED_DIALOGS = 128;
    private static final Object SINGLETON_LOCK = new Object();
    private static volatile ReadReceiptRepository defaultInstance;

    @NonNull
    public static ReadReceiptRepository getInstance() {
        ReadReceiptRepository current = defaultInstance;
        if (current == null) {
            synchronized (SINGLETON_LOCK) {
                current = defaultInstance;
                if (current == null) {
                    current = new ReadReceiptRepository(
                            ChiyoDatabaseManager.initializeDefault(ApplicationLoader.applicationContext),
                            ChiyoQueues.lastSeenQueue::postRunnable
                    );
                    defaultInstance = current;
                }
            }
        }
        return current;
    }

    @Nullable
    public static ReadReceiptRepository getDefaultOrNull() {
        return defaultInstance;
    }

    private record DialogKey(long userId, long dialogId) {
    }

    private record ReceiptRange(int minMessageId, int maxMessageId, int readDate) {
    }

    private static final class DialogCache {
        final List<ReceiptRange> ranges = new ArrayList<>();
        boolean fullyLoaded;

        void addOrReplace(int minId, int maxId, int readDate) {
            for (int i = 0; i < ranges.size(); i++) {
                ReceiptRange existing = ranges.get(i);
                if (existing.minMessageId == minId && existing.maxMessageId == maxId) {
                    ranges.set(i, new ReceiptRange(minId, maxId, readDate));
                    return;
                }
            }
            ranges.add(new ReceiptRange(minId, maxId, readDate));
        }

        int findReadDate(int messageId) {
            int bestSpan = Integer.MAX_VALUE;
            int bestDate = 0;
            for (int i = 0; i < ranges.size(); i++) {
                ReceiptRange r = ranges.get(i);
                if (r.minMessageId <= messageId && r.maxMessageId >= messageId) {
                    int span = r.maxMessageId - r.minMessageId;
                    if (bestDate == 0 || span < bestSpan || (span == bestSpan && r.readDate < bestDate)) {
                        bestSpan = span;
                        bestDate = r.readDate;
                    }
                }
            }
            return bestDate;
        }
    }

    private final ChiyoDatabaseManager databaseManager;
    private final Consumer<Runnable> backgroundExecutor;
    private final BooleanSupplier enabledSupplier;
    private final AtomicLong globalEpoch = new AtomicLong(1L);
    private final ConcurrentHashMap<Long, AtomicLong> accountEpochs = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<Long, Object> accountLocks = new ConcurrentHashMap<>();
    private final Object cacheLock = new Object();
    private final LinkedHashMap<DialogKey, DialogCache> dialogCaches =
            new LinkedHashMap<>(32, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<DialogKey, DialogCache> eldest) {
                    return size() > MAX_CACHED_DIALOGS;
                }
            };
    private final Set<DialogKey> inflightPrefetches = new HashSet<>();

    public ReadReceiptRepository(
            @NonNull ChiyoDatabaseManager databaseManager,
            @NonNull Consumer<Runnable> backgroundExecutor
    ) {
        this(databaseManager, backgroundExecutor, SpyPrivacyConfig.SAVE_READ_RECEIPTS::get);
    }

    public ReadReceiptRepository(
            @NonNull ChiyoDatabaseManager databaseManager,
            @NonNull Consumer<Runnable> backgroundExecutor,
            @NonNull BooleanSupplier enabledSupplier
    ) {
        this.databaseManager = Objects.requireNonNull(databaseManager, "databaseManager");
        this.backgroundExecutor = Objects.requireNonNull(backgroundExecutor, "backgroundExecutor");
        this.enabledSupplier = Objects.requireNonNull(enabledSupplier, "enabledSupplier");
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

    private Object accountLock(long userId) {
        return accountLocks.computeIfAbsent(userId, ignored -> new Object());
    }

    private boolean isEpochStillValid(long userId, long expectedGlobalEpoch, long expectedAccountEpoch) {
        return globalEpoch.get() == expectedGlobalEpoch && currentAccountEpoch(userId) == expectedAccountEpoch;
    }

    public void invalidateAll() {
        globalEpoch.incrementAndGet();
        synchronized (cacheLock) {
            dialogCaches.clear();
            inflightPrefetches.clear();
        }
    }

    public void invalidateAccount(long userId) {
        if (userId == 0L) {
            return;
        }
        synchronized (accountLock(userId)) {
            accountEpochs.computeIfAbsent(userId, ignored -> new AtomicLong(0L)).incrementAndGet();
            synchronized (cacheLock) {
                Iterator<DialogKey> it = dialogCaches.keySet().iterator();
                while (it.hasNext()) {
                    if (it.next().userId() == userId) {
                        it.remove();
                    }
                }
                inflightPrefetches.removeIf(k -> k.userId() == userId);
            }
        }
    }

    public boolean isDialogWarmed(long userId, long dialogId) {
        if (userId == 0L || dialogId <= 0L) {
            return false;
        }
        synchronized (cacheLock) {
            DialogCache cache = dialogCaches.get(new DialogKey(userId, dialogId));
            return cache != null && cache.fullyLoaded;
        }
    }

    /**
     * Pure in-memory lookup safe on the main thread. Never touches SQLite.
     * Triggers an async prefetch on cache miss.
     */
    public int getCachedReadDate(long userId, long dialogId, int messageId) {
        if (!enabledSupplier.getAsBoolean() || userId == 0L || dialogId <= 0L || dialogId == userId || messageId <= 0) {
            return 0;
        }
        DialogKey key = new DialogKey(userId, dialogId);
        boolean shouldPrefetch = false;
        synchronized (cacheLock) {
            DialogCache cache = dialogCaches.get(key);
            if (cache != null) {
                int hit = cache.findReadDate(messageId);
                if (hit > 0 || cache.fullyLoaded) {
                    return hit;
                }
            }
            if (!inflightPrefetches.contains(key)) {
                shouldPrefetch = true;
            }
        }
        if (shouldPrefetch) {
            prefetchDialogAsync(userId, dialogId);
        }
        return 0;
    }

    public void prefetchDialogAsync(long userId, long dialogId) {
        if (!enabledSupplier.getAsBoolean() || userId == 0L || dialogId <= 0L || dialogId == userId) {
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
            DialogCache existing = dialogCaches.get(key);
            if ((existing != null && existing.fullyLoaded) || !inflightPrefetches.add(key)) {
                return;
            }
        }
        backgroundExecutor.accept(() -> {
            try {
                if (!enabledSupplier.getAsBoolean()
                        || !isEpochStillValid(userId, expectedGlobalEpoch, expectedAccountEpoch)) {
                    return;
                }
                List<ReadReceiptEntity> loaded = databaseManager.readIfGeneration(
                        expectedGeneration,
                        session -> session.readReceiptDao().getByDialog(userId, dialogId),
                        null
                );
                if (loaded == null
                        || !isEpochStillValid(userId, expectedGlobalEpoch, expectedAccountEpoch)
                        || databaseManager.getGeneration() != expectedGeneration) {
                    return;
                }
                synchronized (accountLock(userId)) {
                    if (!isEpochStillValid(userId, expectedGlobalEpoch, expectedAccountEpoch)) {
                        return;
                    }
                    synchronized (cacheLock) {
                        if (!isEpochStillValid(userId, expectedGlobalEpoch, expectedAccountEpoch)) {
                            return;
                        }
                        DialogCache cache = dialogCaches.computeIfAbsent(key, ignored -> new DialogCache());
                        for (ReadReceiptEntity entity : loaded) {
                            cache.addOrReplace(entity.minMessageId, entity.maxMessageId, entity.readDate);
                        }
                        cache.fullyLoaded = true;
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

    /**
     * Resolves the local read timestamp off the main thread. Serves immediately from cache when
     * warmed, or runs a generation-guarded Room query on the background executor on cache miss.
     */
    public void getReadDateAsync(long userId, long dialogId, int messageId, @NonNull IntConsumer callback) {
        Objects.requireNonNull(callback, "callback");
        if (!enabledSupplier.getAsBoolean() || userId == 0L || dialogId <= 0L || dialogId == userId || messageId <= 0) {
            callback.accept(0);
            return;
        }
        DialogKey key = new DialogKey(userId, dialogId);
        synchronized (cacheLock) {
            DialogCache cache = dialogCaches.get(key);
            if (cache != null) {
                int hit = cache.findReadDate(messageId);
                if (hit > 0 || cache.fullyLoaded) {
                    callback.accept(hit);
                    return;
                }
            }
        }
        long expectedGeneration = databaseManager.getGeneration();
        long expectedGlobalEpoch = globalEpoch.get();
        long expectedAccountEpoch = currentAccountEpoch(userId);
        if (expectedGeneration <= 0L) {
            callback.accept(0);
            return;
        }
        backgroundExecutor.accept(() -> {
            int date = 0;
            try {
                if (enabledSupplier.getAsBoolean()
                        && isEpochStillValid(userId, expectedGlobalEpoch, expectedAccountEpoch)) {
                    Integer res = databaseManager.readIfGeneration(
                            expectedGeneration,
                            session -> session.readReceiptDao().getReadDate(userId, dialogId, messageId),
                            null
                    );
                    if (res != null && res > 0
                            && isEpochStillValid(userId, expectedGlobalEpoch, expectedAccountEpoch)
                            && databaseManager.getGeneration() == expectedGeneration) {
                        date = res;
                        synchronized (accountLock(userId)) {
                            if (isEpochStillValid(userId, expectedGlobalEpoch, expectedAccountEpoch)) {
                                synchronized (cacheLock) {
                                    if (isEpochStillValid(userId, expectedGlobalEpoch, expectedAccountEpoch)) {
                                        DialogCache cache = dialogCaches.computeIfAbsent(key, ignored -> new DialogCache());
                                        cache.addOrReplace(messageId, messageId, date);
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (DatabaseUnavailableException ignored) {
            }
            callback.accept(date);
        });
    }

    public void saveReadRangeAsync(long userId, long dialogId, int minMessageId, int maxMessageId, int readDate) {
        if (!enabledSupplier.getAsBoolean() || userId == 0L || dialogId <= 0L || dialogId == userId
                || minMessageId <= 0 || maxMessageId < minMessageId || readDate <= 0) {
            return;
        }
        long expectedGeneration = databaseManager.getGeneration();
        long expectedGlobalEpoch = globalEpoch.get();
        long expectedAccountEpoch = currentAccountEpoch(userId);
        if (expectedGeneration <= 0L) {
            return;
        }
        backgroundExecutor.accept(() -> {
            synchronized (accountLock(userId)) {
                if (!enabledSupplier.getAsBoolean()
                        || !isEpochStillValid(userId, expectedGlobalEpoch, expectedAccountEpoch)) {
                    return;
                }
                ReadReceiptEntity entity = new ReadReceiptEntity();
                entity.userId = userId;
                entity.dialogId = dialogId;
                entity.minMessageId = minMessageId;
                entity.maxMessageId = maxMessageId;
                entity.readDate = readDate;
                try {
                    boolean written = databaseManager.writeIfGeneration(
                            expectedGeneration,
                            session -> session.readReceiptDao().upsert(entity)
                    );
                    if (written
                            && isEpochStillValid(userId, expectedGlobalEpoch, expectedAccountEpoch)
                            && databaseManager.getGeneration() == expectedGeneration) {
                        DialogKey key = new DialogKey(userId, dialogId);
                        synchronized (cacheLock) {
                            if (isEpochStillValid(userId, expectedGlobalEpoch, expectedAccountEpoch)) {
                                DialogCache cache = dialogCaches.computeIfAbsent(key, ignored -> new DialogCache());
                                cache.addOrReplace(minMessageId, maxMessageId, readDate);
                            }
                        }
                    }
                } catch (DatabaseUnavailableException ignored) {
                }
            }
        });
    }
}
