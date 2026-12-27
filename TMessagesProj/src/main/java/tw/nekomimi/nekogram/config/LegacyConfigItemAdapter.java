package tw.nekomimi.nekogram.config;

import java.util.Objects;

import io.github.chiyomeow.chiyogram.core.config.ConfigKey;

/**
 * Stateless legacy {@link ConfigItem} adapter backed directly by a ChiyoGram {@link ConfigKey}.
 *
 * <p>Preserves stable singleton reference identity ({@code ==}) for legacy settings screens
 * such as {@code NekoTranslatorSettingsActivity} while keeping {@link ConfigKey} / {@code ConfigStore}
 * as the single authoritative source of truth (no dual cached state).
 *
 * <p>Exit condition: remove once legacy settings screens migrate off {@link ConfigItem} in Phase 4.
 */
public final class LegacyConfigItemAdapter<T> extends ConfigItem {

    private final ConfigKey<T> backingKey;

    private LegacyConfigItemAdapter(ConfigKey<T> backingKey, int legacyType) {
        super(backingKey.getKey(), legacyType, backingKey.getDefaultValue());
        this.backingKey = Objects.requireNonNull(backingKey, "backingKey");
    }

    public static LegacyConfigItemAdapter<Boolean> forBoolean(ConfigKey.BooleanKey key) {
        return new LegacyConfigItemAdapter<>(key, configTypeBool);
    }

    public static LegacyConfigItemAdapter<Integer> forInt(ConfigKey.IntKey key) {
        return new LegacyConfigItemAdapter<>(key, configTypeInt);
    }

    public static LegacyConfigItemAdapter<Long> forLong(ConfigKey.LongKey key) {
        return new LegacyConfigItemAdapter<>(key, configTypeLong);
    }

    public static LegacyConfigItemAdapter<Float> forFloat(ConfigKey.FloatKey key) {
        return new LegacyConfigItemAdapter<>(key, configTypeFloat);
    }

    public static LegacyConfigItemAdapter<String> forString(ConfigKey.StringKey key) {
        return new LegacyConfigItemAdapter<>(key, configTypeString);
    }

    public ConfigKey<T> getBackingKey() {
        return backingKey;
    }

    @Override
    public boolean Bool() {
        Boolean v = (Boolean) backingKey.get();
        boolean result = v != null && v;
        this.value = result;
        return result;
    }

    @Override
    public int Int() {
        Integer v = (Integer) backingKey.get();
        int result = v != null ? v : 0;
        this.value = result;
        return result;
    }

    @Override
    public Long Long() {
        Long v = (Long) backingKey.get();
        long result = v != null ? v : 0L;
        this.value = result;
        return result;
    }

    @Override
    public Float Float() {
        Float v = (Float) backingKey.get();
        float result = v != null ? v : 0f;
        this.value = result;
        return result;
    }

    @Override
    public String String() {
        String v = (String) backingKey.get();
        String result = v != null ? v : "";
        this.value = result;
        return result;
    }

    @Override
    public boolean toggleConfigBool() {
        boolean next = !Bool();
        setConfigBool(next);
        return next;
    }

    @Override
    @SuppressWarnings("unchecked")
    public void setConfigBool(boolean v) {
        backingKey.set((T) Boolean.valueOf(v));
        this.value = v;
    }

    @Override
    @SuppressWarnings("unchecked")
    public void setConfigInt(int v) {
        backingKey.set((T) Integer.valueOf(v));
        this.value = v;
    }

    @Override
    @SuppressWarnings("unchecked")
    public void setConfigLong(Long v) {
        long safe = v != null ? v : 0L;
        backingKey.set((T) Long.valueOf(safe));
        this.value = safe;
    }

    @Override
    @SuppressWarnings("unchecked")
    public void setConfigFloat(Float v) {
        float safe = v != null ? v : 0f;
        backingKey.set((T) Float.valueOf(safe));
        this.value = safe;
    }

    @Override
    @SuppressWarnings("unchecked")
    public void setConfigString(String v) {
        String safe = v != null ? v : "";
        backingKey.set((T) safe);
        this.value = safe;
    }

    @Override
    @SuppressWarnings("unchecked")
    public void changed(Object o) {
        if (o != null && backingKey.isValidRawObject(o)) {
            backingKey.set((T) o);
            this.value = o;
        }
    }

    @Override
    public void saveConfig() {
        // Backing ConfigKey persists immediately on every write.
    }
}
