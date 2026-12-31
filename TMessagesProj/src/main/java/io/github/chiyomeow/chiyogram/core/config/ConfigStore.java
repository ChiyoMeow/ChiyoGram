package io.github.chiyomeow.chiyogram.core.config;

import java.util.Collection;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Key-value persistence store backing one named preferences namespace (e.g. {@code nkmrcfg},
 * {@code nekox_config}, {@code chiyo_updater}).
 */
public interface ConfigStore {

    /**
     * Scoped batch mutation handle committed atomically when {@link #edit(Consumer)} finishes.
     */
    interface BatchEditor {
        BatchEditor putBoolean(String key, boolean value);

        BatchEditor putInt(String key, int value);

        BatchEditor putLong(String key, long value);

        BatchEditor putFloat(String key, float value);

        BatchEditor putString(String key, String value);

        BatchEditor remove(String key);

        BatchEditor removeAll(Collection<String> keys);
    }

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

    /**
     * Synchronously persists {@code value} for {@code key} and returns whether the commit
     * succeeded. Implementations backed by {@code SharedPreferences} use {@code Editor.commit()}
     * instead of asynchronous {@code apply()}.
     */
    default boolean putStringCommit(String key, String value) {
        putString(key, value);
        return true;
    }

    void remove(String key);

    /**
     * Synchronously removes {@code key} and returns whether the commit succeeded.
     */
    default boolean removeCommit(String key) {
        remove(key);
        return true;
    }

    void removeAll(Collection<String> keys);

    Map<String, ?> getAll();

    /**
     * Applies multiple mutations as a single synchronous commit and returns whether persistence
     * succeeded. Implementations backed by {@code SharedPreferences} use {@code Editor.commit()}.
     */
    default boolean editCommit(Consumer<BatchEditor> mutations) {
        edit(mutations);
        return true;
    }

    /**
     * Applies multiple mutations as a single batch commit. Implementations backed by
     * {@code SharedPreferences} commit via a single {@code Editor.apply()} call.
     */
    default void edit(Consumer<BatchEditor> mutations) {
        if (mutations == null) {
            return;
        }
        mutations.accept(new BatchEditor() {
            @Override
            public BatchEditor putBoolean(String key, boolean value) {
                ConfigStore.this.putBoolean(key, value);
                return this;
            }

            @Override
            public BatchEditor putInt(String key, int value) {
                ConfigStore.this.putInt(key, value);
                return this;
            }

            @Override
            public BatchEditor putLong(String key, long value) {
                ConfigStore.this.putLong(key, value);
                return this;
            }

            @Override
            public BatchEditor putFloat(String key, float value) {
                ConfigStore.this.putFloat(key, value);
                return this;
            }

            @Override
            public BatchEditor putString(String key, String value) {
                ConfigStore.this.putString(key, value);
                return this;
            }

            @Override
            public BatchEditor remove(String key) {
                ConfigStore.this.remove(key);
                return this;
            }

            @Override
            public BatchEditor removeAll(Collection<String> keys) {
                ConfigStore.this.removeAll(keys);
                return this;
            }
        });
    }
}
