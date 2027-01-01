package io.github.chiyomeow.chiyogram.features.history;

import org.telegram.tgnet.TLRPC;

/**
 * Local-path-backed {@link TLRPC.FileLocation} marker used to render archived history media from
 * local disk without invoking Telegram remote downloaders (migrated from {@code AyuFileLocation}).
 */
public class LocalFileLocation extends TLRPC.FileLocation {
    public String path;

    public LocalFileLocation(String path) {
        this.path = path;
    }
}
