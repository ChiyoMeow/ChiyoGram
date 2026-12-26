package tw.nekomimi.nekogram.helpers;

import static org.telegram.messenger.AndroidUtilities.dp;

import xyz.nextalone.nagram.NaConfig;

public final class AvatarRadiusHelper {
    public static final int MAX_RADIUS_DP = 28;
    public static final int MIN_RADIUS_DP = 0;

    private AvatarRadiusHelper() {
    }

    public static int getConfiguredRadiusDp() {
        int value = NaConfig.INSTANCE.getAvatarRadius().Int();
        if (value < MIN_RADIUS_DP) return MIN_RADIUS_DP;
        if (value > MAX_RADIUS_DP) return MAX_RADIUS_DP;
        return value;
    }

    public static boolean isUnifiedCornerRadius() {
        return NaConfig.INSTANCE.getUnifiedAvatarRadius().Bool();
    }

    public static int getRadiusPx(int diameterPx, boolean isForum, int forumDefaultDp) {
        if (isForum && !isUnifiedCornerRadius()) {
            return dp(forumDefaultDp);
        }
        int r = getConfiguredRadiusDp();
        if (r >= MAX_RADIUS_DP) {
            return diameterPx / 2;
        }
        return Math.round((diameterPx / 2f) * (r / (float) MAX_RADIUS_DP));
    }

    public static int getRadiusDpPx(float defaultRadiusDp, boolean isForum, float forumDefaultDp) {
        if (isForum && !isUnifiedCornerRadius()) {
            return dp(forumDefaultDp);
        }
        int r = getConfiguredRadiusDp();
        if (r >= MAX_RADIUS_DP) {
            return dp(defaultRadiusDp);
        }
        return Math.round(dp(defaultRadiusDp) * (r / (float) MAX_RADIUS_DP));
    }
}
