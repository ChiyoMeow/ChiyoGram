package io.github.chiyomeow.chiyogram.features.diagnostics.datacenter;

import java.util.Locale;

/**
 * Canonical names and geographic regions for Telegram datacenters (DC 1..5).
 */
public final class DatacenterNames {

    public static final int DC_COUNT = 5;

    private DatacenterNames() {
    }

    public static String getDCName(int dc) {
        return switch (dc) {
            case 1 -> "Pluto";
            case 2 -> "Venus";
            case 3 -> "Aurora";
            case 4 -> "Vesta";
            case 5 -> "Flora";
            default -> "Unknown";
        };
    }

    public static String getDCLocation(int dc) {
        return switch (dc) {
            case 1, 3 -> "Miami";
            case 2, 4 -> "Amsterdam";
            case 5 -> "Singapore";
            default -> "Unknown";
        };
    }

    public static String formatTitle(int dc) {
        return String.format(Locale.US, "DC%d %s, %s", dc, getDCName(dc), getDCLocation(dc));
    }
}
