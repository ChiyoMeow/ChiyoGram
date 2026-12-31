package io.github.chiyomeow.chiyogram.features.general;

import android.content.SharedPreferences;

import org.telegram.messenger.MessagesController;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigScope;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;

/**
 * Owns push service selection preferences and device-specific UnifiedPush/WebPush credential keys,
 * and coordinates switching between In-App, FCM, UnifiedPush, and MicroG push backends (lives in
 * {@code features.general} so settings screens do not violate {@code settings -/-> integrations}).
 */
public final class PushServiceCoordinator {

    public static final int PUSH_UNKNOWN = -1;
    public static final int PUSH_IN_APP = 0;
    public static final int PUSH_FCM = 1;
    public static final int PUSH_UNIFIED = 2;
    public static final int PUSH_MICROG = 3;

    public static final String KEY_PUSH_SERVICE_TYPE = "PushServiceType";
    public static final String KEY_PUSH_SERVICE_TYPE_IN_APP_DIALOG = "PushServiceTypeInAppDialog";
    public static final String KEY_PUSH_SERVICE_TYPE_UNIFIED_GATEWAY = "PushServiceTypeUnifiedGateway";
    public static final String KEY_PUSH_UNIFIED_SIMPLE = "PushServiceTypeUnifiedSimple";
    public static final String KEY_PUSH_UNIFIED_WEB_PUSH_PRIVATE_KEY = "PushServiceTypeUnifiedWebPushPrivateKey";
    public static final String KEY_PUSH_UNIFIED_WEB_PUSH_PUBLIC_KEY = "PushServiceTypeUnifiedWebPushPublicKey";
    public static final String KEY_PUSH_UNIFIED_WEB_PUSH_AUTH_SECRET = "PushServiceTypeUnifiedWebPushAuthSecret";

    public static final Set<String> DEVICE_SPECIFIC_PUSH_KEYS = Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(
            KEY_PUSH_UNIFIED_SIMPLE,
            KEY_PUSH_UNIFIED_WEB_PUSH_PRIVATE_KEY,
            KEY_PUSH_UNIFIED_WEB_PUSH_PUBLIC_KEY,
            KEY_PUSH_UNIFIED_WEB_PUSH_AUTH_SECRET
    )));

    public static final ConfigKey.IntKey PUSH_SERVICE_TYPE = ConfigKey.intKey(
            ConfigStores.STORE_MAIN,
            KEY_PUSH_SERVICE_TYPE,
            PUSH_FCM,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            v -> v != null && v >= PUSH_IN_APP && v <= PUSH_MICROG
    );

    public static final ConfigKey.BooleanKey PUSH_SERVICE_TYPE_IN_APP_DIALOG = ConfigKey.booleanKey(
            ConfigStores.STORE_MAIN,
            KEY_PUSH_SERVICE_TYPE_IN_APP_DIALOG,
            false,
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL
    );

    public static final ConfigKey.StringKey PUSH_SERVICE_TYPE_UNIFIED_GATEWAY = ConfigKey.stringKey(
            ConfigStores.STORE_MAIN,
            KEY_PUSH_SERVICE_TYPE_UNIFIED_GATEWAY,
            "",
            BackupPolicy.NORMAL,
            ConfigScope.GLOBAL,
            null
    );

    public static final ConfigKey.StringKey PUSH_SERVICE_TYPE_UNIFIED_SIMPLE = ConfigKey.stringKey(
            ConfigStores.STORE_MAIN,
            KEY_PUSH_UNIFIED_SIMPLE,
            "",
            BackupPolicy.DEVICE_ONLY,
            ConfigScope.DEVICE,
            null
    );

    public static final ConfigKey.StringKey PUSH_SERVICE_TYPE_UNIFIED_WEB_PUSH_PRIVATE_KEY = ConfigKey.stringKey(
            ConfigStores.STORE_MAIN,
            KEY_PUSH_UNIFIED_WEB_PUSH_PRIVATE_KEY,
            "",
            BackupPolicy.DEVICE_ONLY,
            ConfigScope.DEVICE,
            null
    );

    public static final ConfigKey.StringKey PUSH_SERVICE_TYPE_UNIFIED_WEB_PUSH_PUBLIC_KEY = ConfigKey.stringKey(
            ConfigStores.STORE_MAIN,
            KEY_PUSH_UNIFIED_WEB_PUSH_PUBLIC_KEY,
            "",
            BackupPolicy.DEVICE_ONLY,
            ConfigScope.DEVICE,
            null
    );

    public static final ConfigKey.StringKey PUSH_SERVICE_TYPE_UNIFIED_WEB_PUSH_AUTH_SECRET = ConfigKey.stringKey(
            ConfigStores.STORE_MAIN,
            KEY_PUSH_UNIFIED_WEB_PUSH_AUTH_SECRET,
            "",
            BackupPolicy.DEVICE_ONLY,
            ConfigScope.DEVICE,
            null
    );

    private PushServiceCoordinator() {
    }

    public static void registerAll() {
        ConfigRegistry.register(PUSH_SERVICE_TYPE);
        ConfigRegistry.register(PUSH_SERVICE_TYPE_IN_APP_DIALOG);
        ConfigRegistry.register(PUSH_SERVICE_TYPE_UNIFIED_GATEWAY);
        ConfigRegistry.register(PUSH_SERVICE_TYPE_UNIFIED_SIMPLE);
        ConfigRegistry.register(PUSH_SERVICE_TYPE_UNIFIED_WEB_PUSH_PRIVATE_KEY);
        ConfigRegistry.register(PUSH_SERVICE_TYPE_UNIFIED_WEB_PUSH_PUBLIC_KEY);
        ConfigRegistry.register(PUSH_SERVICE_TYPE_UNIFIED_WEB_PUSH_AUTH_SECRET);
    }

    /**
     * Resolves the persisted push service type for background delivery and registration gates.
     *
     * <p>Only an absent {@link #KEY_PUSH_SERVICE_TYPE} key falls back to the legacy default
     * ({@link #PUSH_FCM}). An explicitly persisted out-of-range or non-integer value fails closed
     * to {@link #PUSH_UNKNOWN} so corrupted or downgraded configs never silently enable FCM or
     * UnifiedPush callbacks.
     */
    public static int getEffectiveBackendPushServiceType() {
        Map<String, ?> snapshot = ConfigStores.main().getAll();
        if (!snapshot.containsKey(KEY_PUSH_SERVICE_TYPE)) {
            return PUSH_FCM;
        }
        Object raw = snapshot.get(KEY_PUSH_SERVICE_TYPE);
        if (!(raw instanceof Integer)) {
            return PUSH_UNKNOWN;
        }
        int value = (Integer) raw;
        return (value >= PUSH_IN_APP && value <= PUSH_MICROG) ? value : PUSH_UNKNOWN;
    }

    /** Returns {@code true} only when background FCM / MicroG push delivery and registration are enabled. */
    public static boolean isGooglePushEnabled() {
        int type = getEffectiveBackendPushServiceType();
        return type == PUSH_FCM || type == PUSH_MICROG;
    }

    /** Returns {@code true} only when background UnifiedPush delivery and registration are enabled. */
    public static boolean isUnifiedPushEnabled() {
        return getEffectiveBackendPushServiceType() == PUSH_UNIFIED;
    }

    public static void setPushService(boolean fcm) {
        if (fcm) {
            ConfigStores.main().edit(editor -> {
                editor.putInt(KEY_PUSH_SERVICE_TYPE, PUSH_FCM);
                editor.putBoolean(KEY_PUSH_SERVICE_TYPE_IN_APP_DIALOG, false);
            });
        } else {
            try {
                SharedPreferences.Editor editor = MessagesController.getGlobalNotificationsSettings().edit();
                editor.putBoolean("pushService", true).apply();
                editor.putBoolean("pushConnection", true).apply();
            } catch (Throwable ignore) {
            }
            ConfigStores.main().edit(editor -> {
                editor.putInt(KEY_PUSH_SERVICE_TYPE, PUSH_IN_APP);
                editor.putBoolean(KEY_PUSH_SERVICE_TYPE_IN_APP_DIALOG, true);
            });
        }
    }
}
