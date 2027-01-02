package io.github.chiyomeow.chiyogram.core.config;

import android.content.Context;
import android.content.SharedPreferences;

import org.telegram.messenger.ApplicationLoader;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Multi-store registry and factory for named {@link ConfigStore} namespaces.
 *
 * <p>Preserves exact legacy {@link SharedPreferences} file names ({@code nkmrcfg},
 * {@code nekox_config}, {@code chiyo_updater}) so existing user settings survive upgrades
 * with zero data loss.
 */
public final class ConfigStores {

    /** Primary ChiyoGram / Neko / Nagram preferences file. */
    public static final String STORE_MAIN = "nkmrcfg";
    /** Legacy custom API credentials store (never exported by default). */
    public static final String STORE_LEGACY_API = "nekox_config";
    /** Device-local GitHub updater cache and rate-limit store. */
    public static final String STORE_UPDATER = "chiyo_updater";
    /** Device-local custom emoji font selection store (legacy file name preserved). */
    public static final String STORE_EMOJI_PACKS = "nekoemojis";
    /** Device-local maintenance state (e.g. pending attachment quarantines), never reset or backed up. */
    public static final String STORE_MAINTENANCE = "chiyogram_maintenance";
    /** Telegram core user config store (legacy typo preserved for compatibility). */
    public static final String STORE_TG_USER = "userconfing";
    /** Telegram core main config store. */
    public static final String STORE_TG_MAIN = "mainconfig";
    /** Telegram core theme config store. */
    public static final String STORE_TG_THEME = "themeconfig";

    private static final ConcurrentHashMap<String, ConfigStore> CACHE = new ConcurrentHashMap<>();
    private static final AtomicInteger STORE_GENERATION = new AtomicInteger(0);
    private static volatile Function<String, ConfigStore> factory = AndroidSharedPrefsConfigStore::new;

    private ConfigStores() {
    }

    public static ConfigStore get(String storeName) {
        if (storeName == null || storeName.isEmpty()) {
            throw new IllegalArgumentException("storeName must not be empty");
        }
        return CACHE.computeIfAbsent(storeName, name -> factory.apply(name));
    }

    public static ConfigStore main() {
        return get(STORE_MAIN);
    }

    public static ConfigStore legacyApi() {
        return get(STORE_LEGACY_API);
    }

    public static ConfigStore updater() {
        return get(STORE_UPDATER);
    }

    public static ConfigStore emojiPacks() {
        return get(STORE_EMOJI_PACKS);
    }

    public static ConfigStore maintenance() {
        return get(STORE_MAINTENANCE);
    }

    /**
     * Monotonic generation incremented only when test code swaps or resets the store factory via
     * {@link #setFactoryForTesting} or {@link #resetForTesting}. Always constant in production.
     */
    public static int getStoreGeneration() {
        return STORE_GENERATION.get();
    }

    /**
     * Replaces the backing store factory for offline JVM unit tests.
     */
    public static void setFactoryForTesting(Function<String, ConfigStore> testFactory) {
        if (testFactory == null) {
            throw new IllegalArgumentException("testFactory must not be null");
        }
        STORE_GENERATION.incrementAndGet();
        CACHE.clear();
        factory = testFactory;
    }

    public static void resetForTesting() {
        STORE_GENERATION.incrementAndGet();
        CACHE.clear();
        factory = AndroidSharedPrefsConfigStore::new;
    }

    public static final class InMemoryConfigStore implements ConfigStore {
        private final String name;
        private final Map<String, Object> values = new LinkedHashMap<>();

        public InMemoryConfigStore(String name) {
            this.name = name;
        }

        @Override
        public String getName() {
            return name;
        }

        @Override
        public synchronized boolean contains(String key) {
            return values.containsKey(key);
        }

        @Override
        public synchronized boolean getBoolean(String key, boolean defaultValue) {
            Object v = values.get(key);
            return v instanceof Boolean ? (Boolean) v : defaultValue;
        }

        @Override
        public synchronized void putBoolean(String key, boolean value) {
            values.put(key, value);
        }

        @Override
        public synchronized int getInt(String key, int defaultValue) {
            Object v = values.get(key);
            return v instanceof Integer ? (Integer) v : defaultValue;
        }

        @Override
        public synchronized void putInt(String key, int value) {
            values.put(key, value);
        }

        @Override
        public synchronized long getLong(String key, long defaultValue) {
            Object v = values.get(key);
            return v instanceof Long ? (Long) v : defaultValue;
        }

        @Override
        public synchronized void putLong(String key, long value) {
            values.put(key, value);
        }

        @Override
        public synchronized float getFloat(String key, float defaultValue) {
            Object v = values.get(key);
            return v instanceof Float ? (Float) v : defaultValue;
        }

        @Override
        public synchronized void putFloat(String key, float value) {
            values.put(key, value);
        }

        @Override
        public synchronized String getString(String key, String defaultValue) {
            Object v = values.get(key);
            return v instanceof String ? (String) v : defaultValue;
        }

        @Override
        public synchronized void putString(String key, String value) {
            if (value == null) {
                values.remove(key);
            } else {
                values.put(key, value);
            }
        }

        @Override
        public synchronized void remove(String key) {
            values.remove(key);
        }

        @Override
        public synchronized void removeAll(Collection<String> keys) {
            if (keys != null) {
                for (String key : keys) {
                    values.remove(key);
                }
            }
        }

        @Override
        public synchronized Map<String, ?> getAll() {
            return Collections.unmodifiableMap(new LinkedHashMap<>(values));
        }

        @Override
        public synchronized void edit(Consumer<BatchEditor> mutations) {
            if (mutations == null) {
                return;
            }
            Map<String, Object> staged = new LinkedHashMap<>(values);
            mutations.accept(new BatchEditor() {
                @Override
                public BatchEditor putBoolean(String key, boolean value) {
                    staged.put(key, value);
                    return this;
                }

                @Override
                public BatchEditor putInt(String key, int value) {
                    staged.put(key, value);
                    return this;
                }

                @Override
                public BatchEditor putLong(String key, long value) {
                    staged.put(key, value);
                    return this;
                }

                @Override
                public BatchEditor putFloat(String key, float value) {
                    staged.put(key, value);
                    return this;
                }

                @Override
                public BatchEditor putString(String key, String value) {
                    if (value == null) {
                        staged.remove(key);
                    } else {
                        staged.put(key, value);
                    }
                    return this;
                }

                @Override
                public BatchEditor remove(String key) {
                    staged.remove(key);
                    return this;
                }

                @Override
                public BatchEditor removeAll(Collection<String> keys) {
                    if (keys != null) {
                        for (String key : keys) {
                            staged.remove(key);
                        }
                    }
                    return this;
                }
            });
            values.clear();
            values.putAll(staged);
        }
    }

    private static final class AndroidSharedPrefsConfigStore implements ConfigStore {
        private final String name;
        private volatile SharedPreferences prefs;

        AndroidSharedPrefsConfigStore(String name) {
            this.name = name;
        }

        private SharedPreferences prefs() {
            SharedPreferences local = prefs;
            if (local == null) {
                synchronized (this) {
                    local = prefs;
                    if (local == null) {
                        local = ApplicationLoader.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE);
                        prefs = local;
                    }
                }
            }
            return local;
        }

        @Override
        public String getName() {
            return name;
        }

        @Override
        public boolean contains(String key) {
            return prefs().contains(key);
        }

        @Override
        public boolean getBoolean(String key, boolean defaultValue) {
            try {
                return prefs().getBoolean(key, defaultValue);
            } catch (ClassCastException e) {
                return defaultValue;
            }
        }

        @Override
        public void putBoolean(String key, boolean value) {
            prefs().edit().putBoolean(key, value).apply();
        }

        @Override
        public int getInt(String key, int defaultValue) {
            try {
                return prefs().getInt(key, defaultValue);
            } catch (ClassCastException e) {
                return defaultValue;
            }
        }

        @Override
        public void putInt(String key, int value) {
            prefs().edit().putInt(key, value).apply();
        }

        @Override
        public long getLong(String key, long defaultValue) {
            try {
                return prefs().getLong(key, defaultValue);
            } catch (ClassCastException e) {
                return defaultValue;
            }
        }

        @Override
        public void putLong(String key, long value) {
            prefs().edit().putLong(key, value).apply();
        }

        @Override
        public float getFloat(String key, float defaultValue) {
            try {
                return prefs().getFloat(key, defaultValue);
            } catch (ClassCastException e) {
                return defaultValue;
            }
        }

        @Override
        public void putFloat(String key, float value) {
            prefs().edit().putFloat(key, value).apply();
        }

        @Override
        public String getString(String key, String defaultValue) {
            try {
                return prefs().getString(key, defaultValue);
            } catch (ClassCastException e) {
                return defaultValue;
            }
        }

        @Override
        public void putString(String key, String value) {
            if (value == null) {
                prefs().edit().remove(key).apply();
            } else {
                prefs().edit().putString(key, value).apply();
            }
        }

        @Override
        public boolean putStringCommit(String key, String value) {
            if (value == null) {
                return prefs().edit().remove(key).commit();
            }
            return prefs().edit().putString(key, value).commit();
        }

        @Override
        public void remove(String key) {
            prefs().edit().remove(key).apply();
        }

        @Override
        public boolean removeCommit(String key) {
            return prefs().edit().remove(key).commit();
        }

        @Override
        public void removeAll(Collection<String> keys) {
            if (keys == null || keys.isEmpty()) {
                return;
            }
            SharedPreferences.Editor editor = prefs().edit();
            for (String key : keys) {
                editor.remove(key);
            }
            editor.apply();
        }

        @Override
        public Map<String, ?> getAll() {
            return prefs().getAll();
        }

        @Override
        public void edit(Consumer<BatchEditor> mutations) {
            if (mutations == null) {
                return;
            }
            SharedPreferences.Editor editor = buildBatchEditor(mutations);
            editor.apply();
        }

        @Override
        public boolean editCommit(Consumer<BatchEditor> mutations) {
            if (mutations == null) {
                return true;
            }
            SharedPreferences.Editor editor = buildBatchEditor(mutations);
            return editor.commit();
        }

        private SharedPreferences.Editor buildBatchEditor(Consumer<BatchEditor> mutations) {
            SharedPreferences.Editor editor = prefs().edit();
            mutations.accept(new BatchEditor() {
                @Override
                public BatchEditor putBoolean(String key, boolean value) {
                    editor.putBoolean(key, value);
                    return this;
                }

                @Override
                public BatchEditor putInt(String key, int value) {
                    editor.putInt(key, value);
                    return this;
                }

                @Override
                public BatchEditor putLong(String key, long value) {
                    editor.putLong(key, value);
                    return this;
                }

                @Override
                public BatchEditor putFloat(String key, float value) {
                    editor.putFloat(key, value);
                    return this;
                }

                @Override
                public BatchEditor putString(String key, String value) {
                    if (value == null) {
                        editor.remove(key);
                    } else {
                        editor.putString(key, value);
                    }
                    return this;
                }

                @Override
                public BatchEditor remove(String key) {
                    editor.remove(key);
                    return this;
                }

                @Override
                public BatchEditor removeAll(Collection<String> keys) {
                    if (keys != null) {
                        for (String key : keys) {
                            editor.remove(key);
                        }
                    }
                    return this;
                }
            });
            return editor;
        }
    }
}
