package io.github.chiyomeow.chiyogram.features.privacy.simbind;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.tlgen.TLGen_InputSimStatus;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStore;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;

/**
 * Privacy policy for Telegram 13.5.0 SIM binding optional telemetry and local diagnostic logs.
 *
 * <p>Telegram separates required SIM verification RPCs ({@code account.getSimBindState},
 * {@code account.reportSimStatus}, {@code account.requestSimBindNative},
 * {@code account.confirmSimBindNative}) from optional observational telemetry
 * ({@code account.reportSimBindDiagnostics}). Per ChiyoGram's privacy-first defaults:
 * <ul>
 *   <li>Optional {@code account.reportSimBindDiagnostics} collection and upload are disabled by
 *       default even when the server app config advertises {@code sim_bind_diagnostics=true}.</li>
 *   <li>Required SIM binding verification protocols remain intact so affected accounts continue
 *       to function normally.</li>
 *   <li>Local debug logs redact carrier MCC/MNC codes, carrier names, subscription IDs, and
 *       network/VPN/airplane environment flags.</li>
 * </ul>
 */
public final class SimBindPrivacyPolicy {

    public static final String KEY_SIM_BIND_DIAGNOSTICS_ENABLED = "SimBindDiagnosticsEnabled";

    public static final ConfigKey.BooleanKey SIM_BIND_DIAGNOSTICS_ENABLED = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_SIM_BIND_DIAGNOSTICS_ENABLED,
            false,
            BackupPolicy.DEVICE_ONLY,
            ConfigScope.DEVICE
    );

    static {
        registerAll();
    }

    private SimBindPrivacyPolicy() {
    }

    public static void registerAll() {
        ConfigRegistry.register(SIM_BIND_DIAGNOSTICS_ENABLED);
    }

    /**
     * Returns whether the user has explicitly opted in locally to optional SIM bind diagnostics.
     * Defaults to {@code false}.
     */
    public static boolean isLocalDiagnosticsOptInEnabled() {
        return isLocalDiagnosticsOptInEnabled(ConfigStores.main());
    }

    public static boolean isLocalDiagnosticsOptInEnabled(@Nullable ConfigStore mainStore) {
        if (mainStore == null) {
            return false;
        }
        try {
            return mainStore.getBoolean(KEY_SIM_BIND_DIAGNOSTICS_ENABLED, false);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /**
     * Returns {@code true} only when BOTH the local privacy opt-in AND Telegram's server-side
     * {@code sim_bind_diagnostics} flag are enabled.
     */
    public static boolean isDiagnosticsUploadAllowed(boolean serverAppConfigEnabled) {
        return isDiagnosticsUploadAllowed(ConfigStores.main(), serverAppConfigEnabled);
    }

    public static boolean isDiagnosticsUploadAllowed(
            @Nullable ConfigStore mainStore,
            boolean serverAppConfigEnabled
    ) {
        return serverAppConfigEnabled && isLocalDiagnosticsOptInEnabled(mainStore);
    }

    /**
     * Produces a redacted one-line log summary for {@link TLGen_InputSimStatus} that excludes
     * subscription IDs, carrier MCC/MNC codes, and network/VPN/airplane environment flags.
     */
    @NonNull
    public static String formatRedactedSimStatus(@Nullable TLGen_InputSimStatus status) {
        if (status == null) {
            return "null";
        }
        int slotCount = status.slots != null ? status.slots.size() : 0;
        return status.status
                + " seq=" + status.seq
                + " ambiguous=" + status.ambiguous
                + " activeCount=" + status.active_subscription_count
                + " slots=" + slotCount;
    }

    /**
     * Produces a redacted one-line log summary for {@code SimInfoReader.Snapshot} that excludes
     * carrier names and subscription IDs.
     */
    @NonNull
    public static String formatRedactedSimSnapshot(int status, int subscriptionCount) {
        return "sim{status=" + status + ", count=" + Math.max(0, subscriptionCount) + "}";
    }
}
