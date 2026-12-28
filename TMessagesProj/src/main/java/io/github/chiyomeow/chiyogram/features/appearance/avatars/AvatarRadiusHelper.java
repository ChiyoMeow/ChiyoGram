package io.github.chiyomeow.chiyogram.features.appearance.avatars;

import static org.telegram.messenger.AndroidUtilities.dp;

public final class AvatarRadiusHelper {
    public static final int MAX_RADIUS_DP = AvatarConfig.MAX_RADIUS_DP;
    public static final int MIN_RADIUS_DP = AvatarConfig.MIN_RADIUS_DP;

    private AvatarRadiusHelper() {
    }

    public static int getConfiguredRadiusDp() {
        return AvatarConfig.getAvatarRadiusDp();
    }

    public static boolean isUnifiedCornerRadius() {
        return AvatarConfig.isUnifiedAvatarRadius();
    }

    public static int computeRadiusPx(int diameterPx, int configuredRadiusDp) {
        int r = AvatarConfig.clampRadiusDp(configuredRadiusDp);
        if (r >= MAX_RADIUS_DP) {
            return diameterPx / 2;
        }
        return Math.round((diameterPx / 2f) * (r / (float) MAX_RADIUS_DP));
    }

    public static int getRadiusPx(int diameterPx, boolean isForum, int forumDefaultDp) {
        if (isForum && !isUnifiedCornerRadius()) {
            return dp(forumDefaultDp);
        }
        return computeRadiusPx(diameterPx, getConfiguredRadiusDp());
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
