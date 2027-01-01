package io.github.chiyomeow.chiyogram.core.database;

/**
 * Physical storage and Room schema compatibility constants for the ChiyoGram local database.
 *
 * <p>Physical database names and schema versions remain compatible with existing {@code ayu-data}
 * installations across {@code v21 -> v27}.
 */
public final class ChiyoDatabaseConstants {
    public static final String DATABASE_NAME = "ayu-data";
    public static final String IMPORT_DATABASE_NAME = DATABASE_NAME + "-import";
    public static final String EXPORT_FILE_NAME = DATABASE_NAME + ".db";

    public static final int MIN_SUPPORTED_VERSION = 21;
    public static final int VERSION = 27;
    public static final String EXPECTED_V27_IDENTITY_HASH = "1e197d410b9667a754842c000a3f87c5";

    private ChiyoDatabaseConstants() {
    }
}
