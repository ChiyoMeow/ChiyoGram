package io.github.chiyomeow.chiyogram.features.diagnostics.datacenter;

import android.os.SystemClock;

import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.NotificationCenter;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.utils.proxy.ProxySettings;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Manages Telegram datacenter ping probing, 2-minute throttle state, and status classification.
 */
public final class DatacenterProbe {

    public static final long CHECK_THROTTLE_MS = 2 * 60 * 1000L;
    public static final long SLOW_PING_THRESHOLD_MS = 1000L;
    public static final String PING_PROXY_ADDRESS = "ping.neko";

    public enum Status {
        CHECKING,
        AVAILABLE,
        AVAILABLE_WITH_PING,
        SLOW,
        UNAVAILABLE
    }

    private static final List<DatacenterInfo> DATACENTERS = createInitialList();

    private DatacenterProbe() {
    }

    private static List<DatacenterInfo> createInitialList() {
        List<DatacenterInfo> list = new ArrayList<>(DatacenterNames.DC_COUNT);
        for (int dc = 1; dc <= DatacenterNames.DC_COUNT; dc++) {
            list.add(new DatacenterInfo(dc));
        }
        return Collections.unmodifiableList(list);
    }

    public static List<DatacenterInfo> getDatacenters() {
        return DATACENTERS;
    }

    @Nullable
    public static DatacenterInfo getDatacenter(int dcId) {
        if (dcId < 1 || dcId > DATACENTERS.size()) {
            return null;
        }
        return DATACENTERS.get(dcId - 1);
    }

    /**
     * Returns whether a probe should be started for {@code info} at {@code nowElapsedMs}.
     *
     * <p>An in-flight probe is never stacked even when {@code force} is true. Once a probe
     * finishes, automatic checks are throttled for {@link #CHECK_THROTTLE_MS} (2 minutes),
     * while explicit user taps ({@code force = true}) bypass the throttle.
     */
    public static boolean shouldProbe(@Nullable DatacenterInfo info, long nowElapsedMs, boolean force) {
        if (info == null || info.checking) {
            return false;
        }
        if (force || !info.hasChecked) {
            return true;
        }
        long elapsed = nowElapsedMs - info.availableCheckTime;
        return elapsed < 0 || elapsed >= CHECK_THROTTLE_MS;
    }

    /**
     * Atomically transitions {@code info} into {@code checking = true} when {@link #shouldProbe}
     * permits starting a new check.
     */
    public static boolean beginProbe(@Nullable DatacenterInfo info, long nowElapsedMs, boolean force) {
        if (!shouldProbe(info, nowElapsedMs, force)) {
            return false;
        }
        info.checking = true;
        return true;
    }

    /**
     * Applies the probe completion ping result ({@code -1} indicates unreachable) and records
     * the throttle timestamp.
     */
    public static void completeProbe(@Nullable DatacenterInfo info, long pingTimeMs, long completedElapsedMs) {
        if (info == null) {
            return;
        }
        info.availableCheckTime = completedElapsedMs;
        info.hasChecked = true;
        info.checking = false;
        if (pingTimeMs < 0) {
            info.available = false;
            info.ping = 0;
        } else {
            info.available = true;
            info.ping = pingTimeMs;
        }
    }

    public static Status classifyStatus(@Nullable DatacenterInfo info) {
        if (info == null) {
            return Status.UNAVAILABLE;
        }
        if (info.checking) {
            return Status.CHECKING;
        }
        if (!info.available) {
            return Status.UNAVAILABLE;
        }
        if (info.ping >= SLOW_PING_THRESHOLD_MS) {
            return Status.SLOW;
        }
        return info.ping > 0 ? Status.AVAILABLE_WITH_PING : Status.AVAILABLE;
    }

    /**
     * Triggers an asynchronous Telegram native ping check for {@code info} via {@code ping.neko}
     * proxy-check transport if permitted by {@link #beginProbe}.
     */
    public static boolean probe(
            int currentAccount,
            @Nullable DatacenterInfo info,
            boolean force,
            @Nullable Runnable onStarted
    ) {
        if (!beginProbe(info, SystemClock.elapsedRealtime(), force)) {
            return false;
        }
        if (onStarted != null) {
            onStarted.run();
        }
        ProxySettings pingProxy = ProxySettings.builder()
                .setAddress(PING_PROXY_ADDRESS)
                .setPort(info.id)
                .setType(ProxySettings.Type.SOCKS5)
                .build();
        info.pingId = ConnectionsManager.getInstance(currentAccount).checkProxy(
                pingProxy,
                time -> AndroidUtilities.runOnUIThread(() -> {
                    completeProbe(info, time, SystemClock.elapsedRealtime());
                    NotificationCenter.getGlobalInstance().postNotificationName(
                            NotificationCenter.proxyCheckDone, null, info.id);
                })
        );
        return true;
    }
}
