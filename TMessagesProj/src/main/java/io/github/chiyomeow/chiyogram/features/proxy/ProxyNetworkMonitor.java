package io.github.chiyomeow.chiyogram.features.proxy;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

import androidx.annotation.NonNull;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.SharedConfig;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Monitors Android default network changes to disable/re-enable the Telegram proxy automatically
 * when a system VPN transport becomes active or inactive. Extracted from legacy {@code ProxyUtil.kt}.
 */
public final class ProxyNetworkMonitor {

    private static final AtomicBoolean REGISTERED = new AtomicBoolean(false);

    private ProxyNetworkMonitor() {
    }

    public static void registerNetworkCallback() {
        if (!REGISTERED.compareAndSet(false, true)) {
            return;
        }
        ConnectivityManager connectivityManager = (ConnectivityManager) ApplicationLoader.applicationContext
                .getSystemService(Context.CONNECTIVITY_SERVICE);
        if (connectivityManager == null) {
            return;
        }
        ConnectivityManager.NetworkCallback networkCallback = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(@NonNull Network network) {
                NetworkCapabilities capabilities = connectivityManager.getNetworkCapabilities(network);
                if (capabilities == null) {
                    return;
                }
                boolean vpn = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
                if (!vpn && SharedConfig.currentProxy == null) {
                    if (!SharedConfig.proxyList.isEmpty()) {
                        SharedConfig.setCurrentProxy(SharedConfig.proxyList.get(0));
                    } else {
                        return;
                    }
                }
                if ((SharedConfig.isProxyEnabled() && vpn) || (!SharedConfig.isProxyEnabled() && !vpn)) {
                    SharedConfig.setProxyEnable(!vpn);
                    AndroidUtilities.runOnUIThread(() ->
                            NotificationCenter.getGlobalInstance()
                                    .postNotificationName(NotificationCenter.proxySettingsChanged));
                }
            }
        };

        try {
            connectivityManager.registerDefaultNetworkCallback(networkCallback);
        } catch (Exception ignored) {
        }
    }
}
