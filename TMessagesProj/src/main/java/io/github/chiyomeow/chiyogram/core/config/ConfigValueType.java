package io.github.chiyomeow.chiyogram.core.config;

/**
 * Supported configuration value types.
 * Legacy type codes stay aligned with {@code ConfigItem} constants for seamless backup interop.
 */
public enum ConfigValueType {
    BOOLEAN(0),
    INT(1),
    STRING(2),
    LONG(5),
    FLOAT(6);

    private final int legacyTypeCode;

    ConfigValueType(int legacyTypeCode) {
        this.legacyTypeCode = legacyTypeCode;
    }

    public int getLegacyTypeCode() {
        return legacyTypeCode;
    }
}
