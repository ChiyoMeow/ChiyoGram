package io.github.chiyomeow.chiyogram.features.proxy;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.SharedConfig;

/**
 * Monitors Android default network changes to pause the Telegram proxy while a system VPN
 * transport is active, and restore it ONLY if it was paused by this monitor and the user still
 * has {@link ProxyConfig#DISABLE_PROXY_WHEN_VPN_ENABLED} enabled.
 *
 * <p>Unregisters its {@link ConnectivityManager.NetworkCallback} whenever the preference is
 * disabled and never overrides a user's manual decision to keep proxy disabled or auto-selects
 * an arbitrary proxy from {@code SharedConfig.proxyList}.
 */
public final class ProxyNetworkMonitor {

    interface ProxyHost {
        boolean isProxyEnabled();

        boolean hasCurrentProxy();

        void setProxyEnabled(boolean enabled);

        void notifyProxySettingsChanged();
    }

    /**
     * Pure-JVM testable state machine deciding whether a VPN transport transition should pause
     * or restore the Telegram proxy without clobbering manual user intent.
     */
    static final class PolicyController {
        private boolean pausedByMonitor = false;

        synchronized boolean isPausedByMonitor() {
            return pausedByMonitor;
        }

        synchronized void reset() {
            pausedByMonitor = false;
        }

        /**
         * Handles a network transport update.
         *
         * @return {@code true} if monitoring should remain active, or {@code false} if the
         * feature setting is now disabled and the OS callback should be unregistered.
         */
        synchronized boolean onVpnStateChanged(boolean vpnActive, boolean featureEnabled, ProxyHost host) {
            if (!featureEnabled) {
                pausedByMonitor = false;
                return false;
            }
            if (vpnActive) {
                if (host.isProxyEnabled()) {
                    pausedByMonitor = true;
                    host.setProxyEnabled(false);
                    host.notifyProxySettingsChanged();
                }
            } else if (pausedByMonitor) {
                pausedByMonitor = false;
                if (!host.isProxyEnabled() && host.hasCurrentProxy()) {
                    host.setProxyEnabled(true);
                    host.notifyProxySettingsChanged();
                }
            }
            return true;
        }
    }

    private static final Object LOCK = new Object();
    private static final PolicyController CONTROLLER = new PolicyController();
    @Nullable
    private static ConnectivityManager.NetworkCallback registeredCallback;

    private static final ProxyHost ANDROID_HOST = new ProxyHost() {
        @Override
        public boolean isProxyEnabled() {
            return SharedConfig.isProxyEnabled();
        }

        @Override
        public boolean hasCurrentProxy() {
            return SharedConfig.currentProxy != null;
        }

        @Override
        public void setProxyEnabled(boolean enabled) {
            SharedConfig.setProxyEnable(enabled);
        }

        @Override
        public void notifyProxySettingsChanged() {
            AndroidUtilities.runOnUIThread(() ->
                    NotificationCenter.getGlobalInstance()
                            .postNotificationName(NotificationCenter.proxySettingsChanged));
        }
    };

    private ProxyNetworkMonitor() {
    }

    /**
     * Synchronizes Android callback registration with {@link ProxyConfig#DISABLE_PROXY_WHEN_VPN_ENABLED}.
     */
    public static void syncRegistration() {
        if (ProxyConfig.DISABLE_PROXY_WHEN_VPN_ENABLED.get()) {
            registerNetworkCallback();
        } else {
            unregisterNetworkCallback();
        }
    }

    public static void registerNetworkCallback() {
        if (!ProxyConfig.DISABLE_PROXY_WHEN_VPN_ENABLED.get()) {
            unregisterNetworkCallback();
            return;
        }
        synchronized (LOCK) {
            if (registeredCallback != null) {
                return;
            }
            ConnectivityManager connectivityManager = getConnectivityManager();
            if (connectivityManager == null) {
                return;
            }
            ConnectivityManager.NetworkCallback callback = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(@NonNull Network network) {
                    handleCapabilities(connectivityManager.getNetworkCapabilities(network));
                }

                @Override
                public void onCapabilitiesChanged(
                        @NonNull Network network,
                        @NonNull NetworkCapabilities networkCapabilities
                ) {
                    handleCapabilities(networkCapabilities);
                }
            };
            try {
                connectivityManager.registerDefaultNetworkCallback(callback);
                registeredCallback = callback;
            } catch (Exception ignored) {
            }
        }
    }

    public static void unregisterNetworkCallback() {
        synchronized (LOCK) {
            CONTROLLER.reset();
            ConnectivityManager.NetworkCallback callback = registeredCallback;
            registeredCallback = null;
            if (callback == null) {
                return;
            }
            ConnectivityManager connectivityManager = getConnectivityManager();
            if (connectivityManager != null) {
                try {
                    connectivityManager.unregisterNetworkCallback(callback);
                } catch (Exception ignored) {
                }
            }
        }
    }

    private static void handleCapabilities(@Nullable NetworkCapabilities capabilities) {
        if (capabilities == null) {
            return;
        }
        boolean vpn = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
        boolean keepRegistered = CONTROLLER.onVpnStateChanged(
                vpn,
                ProxyConfig.DISABLE_PROXY_WHEN_VPN_ENABLED.get(),
                ANDROID_HOST
        );
        if (!keepRegistered) {
            unregisterNetworkCallback();
        }
    }

    @Nullable
    private static ConnectivityManager getConnectivityManager() {
        if (ApplicationLoader.applicationContext == null) {
            return null;
        }
        return (ConnectivityManager) ApplicationLoader.applicationContext
                .getSystemService(Context.CONNECTIVITY_SERVICE);
    }
}
