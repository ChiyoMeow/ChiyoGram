package io.github.chiyomeow.chiyogram.core.config;

/**
 * Explicit backup & restore visibility policy declared on every {@link ConfigKey}.
 * Replaces fragile key-name heuristics with an explicit security contract.
 */
public enum BackupPolicy {
    /** Included in standard backup exports and accepted on restore. */
    NORMAL,
    /** Included only when the user explicitly opts into exporting sensitive keys/API credentials. */
    EXPLICIT_OPT_IN,
    /** Bound to the current device/installation (e.g. push registration, update caches); never exported or imported. */
    DEVICE_ONLY,
    /** High-sensitivity secrets/credentials (e.g. passcode credentials); never exported or imported. */
    NEVER
}
