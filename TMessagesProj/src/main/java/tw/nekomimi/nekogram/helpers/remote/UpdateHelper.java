package tw.nekomimi.nekogram.helpers.remote;

import org.telegram.tgnet.TLRPC;

import tw.nekomimi.nekogram.updater.GitHubUpdateManager;

public class UpdateHelper {

    public static final int UPDATE_OFF = 0;
    public static final int UPDATE_CHANNEL_RELEASE = 1;
    public static final int UPDATE_CHANNEL_BETA = 2;

    public static UpdateHelper getInstance() {
        return InstanceHolder.instance;
    }

    public static void cleanAppUpdate() {
        GitHubUpdateManager.getInstance().cleanAppUpdate();
    }

    public void checkNewVersionAvailable(Delegate delegate) {
        checkNewVersionAvailable(delegate, false);
    }

    public void checkNewVersionAvailable(Delegate delegate, boolean updateAlways) {
        // Legacy Telegram metadata channel updates are removed.
        // GitHub Releases integration will be implemented in Phase 2.
        if (delegate != null) {
            delegate.onTLResponse(null, null);
        }
    }

    public interface Delegate {
        void onTLResponse(TLRPC.TL_help_appUpdate res, String error);
    }

    private static final class InstanceHolder {
        private static final UpdateHelper instance = new UpdateHelper();
    }
}
