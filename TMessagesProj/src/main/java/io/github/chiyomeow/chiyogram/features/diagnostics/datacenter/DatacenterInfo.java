package io.github.chiyomeow.chiyogram.features.diagnostics.datacenter;

/**
 * Runtime diagnostic state for a single Telegram datacenter (DC 1..5).
 */
public final class DatacenterInfo {

    public final int id;

    public long pingId;
    public long ping;
    public boolean checking;
    public boolean available;
    public boolean hasChecked;
    public long availableCheckTime;

    public DatacenterInfo(int id) {
        this.id = id;
    }
}
