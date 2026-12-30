package io.github.chiyomeow.chiyogram.features.diagnostics.datacenter;

import io.github.chiyomeow.chiyogram.utils.TelegramDatacenterUtils;

/**
 * Canonical names and geographic regions for Telegram datacenters (DC 1..5).
 */
public final class DatacenterNames {

    public static final int DC_COUNT = TelegramDatacenterUtils.DC_COUNT;

    private DatacenterNames() {
    }

    public static String getDCName(int dc) {
        return TelegramDatacenterUtils.getDCName(dc);
    }

    public static String getDCLocation(int dc) {
        return TelegramDatacenterUtils.getDCLocation(dc);
    }

    public static String formatTitle(int dc) {
        return TelegramDatacenterUtils.formatTitle(dc);
    }
}
