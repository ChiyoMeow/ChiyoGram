package io.github.chiyomeow.chiyogram.features.bot;

import android.os.SystemClock;

import org.telegram.messenger.ApplicationLoader;
import org.telegram.messenger.BuildVars;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.KeepAliveJob;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.ConnectionsManager;

/**
 * Coordinates foreground keep-alive and push-provider-agnostic wakeups for bot accounts.
 */
public final class BotConnectionManager {

    private static final Object BOT_KEEPALIVE_LOCK = new Object();
    private static final boolean[] botForegroundResumed = new boolean[UserConfig.MAX_ACCOUNT_COUNT];
    private static long lastBotPushWakeTime = 0L;

    private BotConnectionManager() {
    }

    public static void syncBotForegroundConnections(boolean appForeground, int activeAccount) {
        synchronized (BOT_KEEPALIVE_LOCK) {
            for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
                boolean shouldResume = appForeground
                        && a != activeAccount
                        && UserConfig.getInstance(a).isClientActivated()
                        && UserConfig.isBot(a);
                if (shouldResume && !botForegroundResumed[a]) {
                    botForegroundResumed[a] = true;
                    ConnectionsManager.getInstance(a).setAppPaused(false, false);
                    final int account = a;
                    Utilities.stageQueue.postRunnable(() -> MessagesController.getInstance(account).getDifference());
                    if (BuildVars.LOGS_ENABLED) {
                        FileLog.d("BotKeepAlive: foreground resumed bot account " + a);
                    }
                } else if (!shouldResume && botForegroundResumed[a]) {
                    botForegroundResumed[a] = false;
                    ConnectionsManager.getInstance(a).setAppPaused(true, false);
                    if (BuildVars.LOGS_ENABLED) {
                        FileLog.d("BotKeepAlive: foreground paused bot account " + a);
                    }
                }
            }
        }
    }

    public static void onScreenStateChanged(boolean screenOn) {
        synchronized (BOT_KEEPALIVE_LOCK) {
            for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
                if (botForegroundResumed[a]) {
                    ConnectionsManager.getInstance(a).setAppPaused(!screenOn, true);
                }
            }
        }
    }

    public static void wakeBotAccountsForPush() {
        long now = SystemClock.elapsedRealtime();
        synchronized (BOT_KEEPALIVE_LOCK) {
            if (now - lastBotPushWakeTime < 2000L) {
                return;
            }
            lastBotPushWakeTime = now;
        }
        boolean wokeAny = false;
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            UserConfig userConfig = UserConfig.getInstance(a);
            if (!userConfig.isClientActivated() || !userConfig.isBot()) {
                continue;
            }
            boolean alreadyActiveForeground;
            synchronized (BOT_KEEPALIVE_LOCK) {
                alreadyActiveForeground = botForegroundResumed[a];
            }
            if (alreadyActiveForeground || (a == UserConfig.selectedAccount && !ApplicationLoader.mainInterfacePaused)) {
                continue;
            }
            ConnectionsManager.getInstance(a).resumeNetworkMaybe();
            MessagesController.getInstance(a).getDifference();
            wokeAny = true;
            if (BuildVars.LOGS_ENABLED) {
                FileLog.d("BotKeepAlive: piggybacked push wakeup for bot account " + a);
            }
        }
        if (wokeAny) {
            KeepAliveJob.startJob();
        }
    }
}
