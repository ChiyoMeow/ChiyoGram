package io.github.chiyomeow.chiyogram.core;

import android.os.Process;

import org.telegram.messenger.DispatchQueue;

/**
 * Shared background dispatch queues for ChiyoGram subsystems (migrated from legacy
 * {@code com.radolyn.ayugram.utils.AyuQueues}).
 */
public final class ChiyoQueues {
    public static final DispatchQueue lastSeenQueue =
            new DispatchQueue("lastSeenQueue", true, Process.THREAD_PRIORITY_BACKGROUND);

    private ChiyoQueues() {
    }
}
