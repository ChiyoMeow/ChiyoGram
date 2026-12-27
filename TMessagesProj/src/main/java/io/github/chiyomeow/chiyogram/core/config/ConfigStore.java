package io.github.chiyomeow.chiyogram.core.config;

import java.util.Collection;
import java.util.Map;

/**
 * Key-value persistence store backing one named preferences namespace (e.g. {@code nkmrcfg},
 * {@code nekox_config}, {@code chiyo_updater}).
 */
public interface ConfigStore {

    String getName();

    boolean contains(String key);

    boolean getBoolean(String key, boolean defaultValue);

    void putBoolean(String key, boolean value);

    int getInt(String key, int defaultValue);

    void putInt(String key, int value);

    long getLong(String key, long defaultValue);

    void putLong(String key, long value);

    float getFloat(String key, float defaultValue);

    void putFloat(String key, float value);

    String getString(String key, String defaultValue);

    void putString(String key, String value);

    void remove(String key);

    void removeAll(Collection<String> keys);

    Map<String, ?> getAll();
}
