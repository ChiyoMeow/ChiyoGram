package io.github.chiyomeow.chiyogram.features.messages;

import android.graphics.Color;

import org.telegram.messenger.MessagesController;
import org.telegram.messenger.UserConfig;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.Theme;

/**
 * Computes the colored online-status dot shown on user avatars when enabled.
 */
public final class OnlineStatusHelper {

    private OnlineStatusHelper() {
    }

    public static int getOnlineColor(TLRPC.User user, Theme.ResourcesProvider resourcesProvider) {
        if (!MessageBehaviorConfig.SHOW_ONLINE_STATUS.get()) {
            return 0;
        }
        if (user == null || user.status == null || user.bot || user.self) {
            return 0;
        }
        int account = UserConfig.selectedAccount;
        if (user.status.expires <= 0
                && MessagesController.getInstance(account).onlinePrivacy.containsKey(user.id)) {
            return Theme.getColor(Theme.key_chats_onlineCircle, resourcesProvider);
        }
        final int diff = user.status.expires - ConnectionsManager.getInstance(account).getCurrentTime();
        if (diff > 0) {
            return Theme.getColor(Theme.key_chats_onlineCircle, resourcesProvider);
        } else if (diff > -15 * 60) {
            return Color.argb(255, 234, 234, 30);
        } else if (diff > -30 * 60) {
            return Color.argb(255, 234, 132, 30);
        } else if (diff > -60 * 60) {
            return Color.argb(255, 234, 30, 30);
        }
        return 0;
    }
}
