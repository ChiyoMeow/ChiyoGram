package io.github.chiyomeow.chiyogram.features.privacy.lastseen;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.ApplicationLoader;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

import io.github.chiyomeow.chiyogram.core.ChiyoQueues;
import io.github.chiyomeow.chiyogram.core.database.ChiyoDatabaseManager;
import io.github.chiyomeow.chiyogram.core.database.dao.LastSeenDao;
import io.github.chiyomeow.chiyogram.core.database.entities.LastSeenEntity;
import io.github.chiyomeow.chiyogram.features.privacy.SpyPrivacyConfig;

/**
 * Domain repository for local last-seen tracking backed by {@link ChiyoDatabaseManager}.
 *
 * <p>Reads are strictly non-blocking in-memory lookups. Delayed flushes bind both database
 * generation and state epoch so DB close, import, reset, account switch, or logout invalidates
 * pending write-backs cleanly.
 */
public final class LastSeenRepository {

    public static final long FLUSH_DELAY_MS = 5000L;
    public static final int CLEANUP_DAYS = 7;

    private static final Object SINGLETON_LOCK = new Object();
    private static volatile LastSeenRepository defaultInstance;

    @NonNull
    public static LastSeenRepository getInstance() {
        LastSeenRepository current = defaultInstance;
        if (current == null) {
            synchronized (SINGLETON_LOCK) {
                current = defaultInstance;
                if (current == null) {
                    current = new LastSeenRepository(
                            ChiyoDatabaseManager.initializeDefault(ApplicationLoader.applicationContext),
                            ChiyoQueues.lastSeenQueue::postRunnable,
                            ChiyoQueues.lastSeenQueue::postRunnable
                    );
                    defaultInstance = current;
                }
            }
        }
        return current;
    }

    @Nullable
    public static LastSeenRepository getDefaultOrNull() {
        return defaultInstance;
    }

    private final ChiyoDatabaseManager databaseManager;
    private final Consumer<Runnable> backgroundExecutor;
    private final BiConsumer<Runnable, Long> delayedExecutor;
    private final BooleanSupplier enabledSupplier;
    private final LongSupplier clockMillisSupplier;

    private final Object cacheLock = new Object();
    private final Object pendingLock = new Object();
    private final HashMap<Long, Integer> cache = new HashMap<>();
    private final HashMap<Long, Integer> pending = new HashMap<>();
    private final AtomicLong stateEpoch = new AtomicLong(1L);

    private boolean flushScheduled;
    private long pendingGeneration;

    public LastSeenRepository(
            @NonNull ChiyoDatabaseManager databaseManager,
            @NonNull Consumer<Runnable> backgroundExecutor,
            @NonNull BiConsumer<Runnable, Long> delayedExecutor
    ) {
        this(databaseManager, backgroundExecutor, delayedExecutor,
                SpyPrivacyConfig.SAVE_LOCAL_LAST_SEEN::get, System::currentTimeMillis);
    }

    public LastSeenRepository(
            @NonNull ChiyoDatabaseManager databaseManager,
            @NonNull Consumer<Runnable> backgroundExecutor,
            @NonNull BiConsumer<Runnable, Long> delayedExecutor,
            @NonNull BooleanSupplier enabledSupplier,
            @NonNull LongSupplier clockMillisSupplier
    ) {
        this.databaseManager = Objects.requireNonNull(databaseManager, "databaseManager");
        this.backgroundExecutor = Objects.requireNonNull(backgroundExecutor, "backgroundExecutor");
        this.delayedExecutor = Objects.requireNonNull(delayedExecutor, "delayedExecutor");
        this.enabledSupplier = Objects.requireNonNull(enabledSupplier, "enabledSupplier");
        this.clockMillisSupplier = Objects.requireNonNull(clockMillisSupplier, "clockMillisSupplier");
        this.databaseManager.addLifecycleListener((event, prevGen, newGen) -> {
            if (event == ChiyoDatabaseManager.LifecycleEvent.CLOSED
                    || event == ChiyoDatabaseManager.LifecycleEvent.REPLACED
                    || event == ChiyoDatabaseManager.LifecycleEvent.CLEANED) {
                invalidatePendingAndCache();
            }
        });
    }

    public void invalidatePendingAndCache() {
        stateEpoch.incrementAndGet();
        synchronized (cacheLock) {
            cache.clear();
        }
        synchronized (pendingLock) {
            pending.clear();
            pendingGeneration = 0L;
            flushScheduled = false;
        }
    }

    public void preload() {
        if (!enabledSupplier.getAsBoolean()) {
            return;
        }
        long expectedGeneration = databaseManager.getGeneration();
        long expectedEpoch = stateEpoch.get();
        if (expectedGeneration <= 0L) {
            return;
        }
        backgroundExecutor.accept(() -> {
            if (!enabledSupplier.getAsBoolean() || stateEpoch.get() != expectedEpoch) {
                return;
            }
            int cutoff = (int) (clockMillisSupplier.getAsLong() / 1000L) - CLEANUP_DAYS * 24 * 60 * 60;
            List<LastSeenEntity> loaded = new ArrayList<>();
            boolean ok = databaseManager.runInTransactionIfGeneration(expectedGeneration, session -> {
                LastSeenDao dao = session.lastSeenDao();
                dao.deleteOlderThan(cutoff);
                List<LastSeenEntity> all = dao.getAll();
                if (all != null) {
                    loaded.addAll(all);
                }
            });
            if (!ok || stateEpoch.get() != expectedEpoch || databaseManager.getGeneration() != expectedGeneration) {
                return;
            }
            synchronized (cacheLock) {
                if (stateEpoch.get() != expectedEpoch) {
                    return;
                }
                for (LastSeenEntity e : loaded) {
                    Integer cached = cache.get(e.userId);
                    if (cached == null || cached < e.lastSeen) {
                        cache.put(e.userId, e.lastSeen);
                    }
                }
                Iterator<Map.Entry<Long, Integer>> it = cache.entrySet().iterator();
                while (it.hasNext()) {
                    if (it.next().getValue() < cutoff) {
                        it.remove();
                    }
                }
            }
        });
    }

    public void saveLastSeen(long userId, int timestamp) {
        if (!enabledSupplier.getAsBoolean() || userId <= 0L || timestamp <= 0) {
            return;
        }
        long currentGeneration = databaseManager.getGeneration();
        if (currentGeneration <= 0L) {
            return;
        }
        synchronized (cacheLock) {
            Integer cached = cache.get(userId);
            if (cached != null && cached >= timestamp) {
                return;
            }
            cache.put(userId, timestamp);
        }
        long expectedEpoch;
        boolean shouldSchedule = false;
        synchronized (pendingLock) {
            if (pendingGeneration != 0L && pendingGeneration != currentGeneration) {
                pending.clear();
            }
            pendingGeneration = currentGeneration;
            Integer existing = pending.get(userId);
            if (existing == null || existing < timestamp) {
                pending.put(userId, timestamp);
            }
            expectedEpoch = stateEpoch.get();
            if (!flushScheduled) {
                flushScheduled = true;
                shouldSchedule = true;
            }
        }
        if (shouldSchedule) {
            final long scheduleGen = currentGeneration;
            final long scheduleEpoch = expectedEpoch;
            delayedExecutor.accept(() -> flushPending(scheduleGen, scheduleEpoch), FLUSH_DELAY_MS);
        }
    }

    public int getLastSeen(long userId) {
        if (!enabledSupplier.getAsBoolean() || userId <= 0L) {
            return 0;
        }
        synchronized (cacheLock) {
            Integer value = cache.get(userId);
            return value != null ? value : 0;
        }
    }

    private void flushPending(long expectedGeneration, long expectedEpoch) {
        if (!enabledSupplier.getAsBoolean()) {
            synchronized (pendingLock) {
                pending.clear();
                pendingGeneration = 0L;
                flushScheduled = false;
            }
            return;
        }

        List<LastSeenEntity> toWrite;
        long batchGeneration;
        synchronized (pendingLock) {
            if (stateEpoch.get() != expectedEpoch
                    || pending.isEmpty()
                    || pendingGeneration != expectedGeneration) {
                flushScheduled = false;
                return;
            }
            batchGeneration = pendingGeneration;
            toWrite = new ArrayList<>(pending.size());
            for (Map.Entry<Long, Integer> entry : pending.entrySet()) {
                LastSeenEntity entity = new LastSeenEntity();
                entity.userId = entry.getKey();
                entity.lastSeen = entry.getValue();
                toWrite.add(entity);
            }
            pending.clear();
        }

        boolean written = false;
        boolean generationStillCurrent = true;
        try {
            written = databaseManager.writeIfGeneration(batchGeneration, session -> session.lastSeenDao().upsertAll(toWrite));
            if (!written) {
                generationStillCurrent = false;
            }
        } catch (RuntimeException ignored) {
            generationStillCurrent = databaseManager.getGeneration() == batchGeneration
                    && stateEpoch.get() == expectedEpoch;
        }
        if (!written && generationStillCurrent) {
            requeuePending(toWrite, batchGeneration, expectedEpoch);
        }

        long nextGen = 0L;
        long nextEpoch = 0L;
        synchronized (pendingLock) {
            if (!pending.isEmpty() && pendingGeneration > 0L) {
                nextGen = pendingGeneration;
                nextEpoch = stateEpoch.get();
            } else {
                flushScheduled = false;
            }
        }
        if (nextGen > 0L) {
            final long scheduleGen = nextGen;
            final long scheduleEpoch = nextEpoch;
            delayedExecutor.accept(() -> flushPending(scheduleGen, scheduleEpoch), FLUSH_DELAY_MS);
        }
    }

    private void requeuePending(List<LastSeenEntity> toRequeue, long batchGeneration, long expectedEpoch) {
        synchronized (pendingLock) {
            if (stateEpoch.get() != expectedEpoch) {
                return;
            }
            if (pendingGeneration != 0L && pendingGeneration != batchGeneration) {
                return;
            }
            pendingGeneration = batchGeneration;
            for (LastSeenEntity entity : toRequeue) {
                Integer existing = pending.get(entity.userId);
                if (existing == null || existing < entity.lastSeen) {
                    pending.put(entity.userId, entity.lastSeen);
                }
            }
        }
    }
}
