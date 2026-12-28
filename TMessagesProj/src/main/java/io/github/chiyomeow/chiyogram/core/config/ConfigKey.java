package io.github.chiyomeow.chiyogram.core.config;

import java.util.Objects;
import java.util.function.Predicate;

/**
 * Strongly-typed configuration key descriptor with explicit store, default value,
 * {@link BackupPolicy}, {@link ConfigScope}, and optional value validator.
 *
 * <p>Reads and writes directly against {@link ConfigStores} so each persisted key
 * has a single authoritative source of truth.
 */
public abstract class ConfigKey<T> {

    private final String storeName;
    private final String key;
    private final ConfigValueType valueType;
    private final T defaultValue;
    private final BackupPolicy backupPolicy;
    private final ConfigScope scope;
    private final Predicate<T> validator;
    private final Runnable onModified;

    protected ConfigKey(
            String storeName,
            String key,
            ConfigValueType valueType,
            T defaultValue,
            BackupPolicy backupPolicy,
            ConfigScope scope,
            Predicate<T> validator
    ) {
        this(storeName, key, valueType, defaultValue, backupPolicy, scope, validator, null);
    }

    protected ConfigKey(
            String storeName,
            String key,
            ConfigValueType valueType,
            T defaultValue,
            BackupPolicy backupPolicy,
            ConfigScope scope,
            Predicate<T> validator,
            Runnable onModified
    ) {
        if (storeName == null || storeName.isEmpty()) {
            throw new IllegalArgumentException("storeName must not be empty");
        }
        if (key == null || key.isEmpty()) {
            throw new IllegalArgumentException("key must not be empty");
        }
        this.storeName = storeName;
        this.key = key;
        this.valueType = Objects.requireNonNull(valueType, "valueType");
        this.defaultValue = defaultValue;
        this.backupPolicy = Objects.requireNonNull(backupPolicy, "backupPolicy");
        this.scope = Objects.requireNonNull(scope, "scope");
        this.validator = validator;
        this.onModified = onModified;
    }

    public final String getStoreName() {
        return storeName;
    }

    public final String getKey() {
        return key;
    }

    public final ConfigValueType getValueType() {
        return valueType;
    }

    public final T getDefaultValue() {
        return defaultValue;
    }

    public final BackupPolicy getBackupPolicy() {
        return backupPolicy;
    }

    public final ConfigScope getScope() {
        return scope;
    }

    public final boolean isValidValue(T candidate) {
        return validator == null || validator.test(candidate);
    }

    @SuppressWarnings("unchecked")
    public final boolean isValidRawObject(Object raw) {
        if (raw == null) {
            return defaultValue == null && isValidValue(null);
        }
        switch (valueType) {
            case BOOLEAN:
                return raw instanceof Boolean && isValidValue((T) raw);
            case INT:
                return raw instanceof Integer && isValidValue((T) raw);
            case LONG:
                return raw instanceof Long && isValidValue((T) raw);
            case FLOAT:
                return raw instanceof Float && isValidValue((T) raw);
            case STRING:
                return raw instanceof String && isValidValue((T) raw);
            default:
                return false;
        }
    }

    protected final ConfigStore store() {
        return ConfigStores.get(storeName);
    }

    protected final void notifyModified() {
        if (onModified != null) {
            onModified.run();
        }
    }

    public abstract T get();

    public abstract void set(T value);

    public final void reset() {
        store().remove(key);
        notifyModified();
    }

    public static BooleanKey booleanKey(
            String storeName,
            String key,
            boolean defaultValue,
            BackupPolicy backupPolicy,
            ConfigScope scope
    ) {
        return new BooleanKey(storeName, key, defaultValue, backupPolicy, scope, null);
    }

    public static BooleanKey booleanKey(
            String storeName,
            String key,
            boolean defaultValue,
            BackupPolicy backupPolicy,
            ConfigScope scope,
            Runnable onModified
    ) {
        return new BooleanKey(storeName, key, defaultValue, backupPolicy, scope, onModified);
    }

    public static IntKey intKey(
            String storeName,
            String key,
            int defaultValue,
            BackupPolicy backupPolicy,
            ConfigScope scope,
            Predicate<Integer> validator
    ) {
        return new IntKey(storeName, key, defaultValue, backupPolicy, scope, validator, null);
    }

    public static IntKey intKey(
            String storeName,
            String key,
            int defaultValue,
            BackupPolicy backupPolicy,
            ConfigScope scope,
            Predicate<Integer> validator,
            Runnable onModified
    ) {
        return new IntKey(storeName, key, defaultValue, backupPolicy, scope, validator, onModified);
    }

    public static LongKey longKey(
            String storeName,
            String key,
            long defaultValue,
            BackupPolicy backupPolicy,
            ConfigScope scope,
            Predicate<Long> validator
    ) {
        return new LongKey(storeName, key, defaultValue, backupPolicy, scope, validator, null);
    }

    public static LongKey longKey(
            String storeName,
            String key,
            long defaultValue,
            BackupPolicy backupPolicy,
            ConfigScope scope,
            Predicate<Long> validator,
            Runnable onModified
    ) {
        return new LongKey(storeName, key, defaultValue, backupPolicy, scope, validator, onModified);
    }

    public static FloatKey floatKey(
            String storeName,
            String key,
            float defaultValue,
            BackupPolicy backupPolicy,
            ConfigScope scope,
            Predicate<Float> validator
    ) {
        return new FloatKey(storeName, key, defaultValue, backupPolicy, scope, validator, null);
    }

    public static FloatKey floatKey(
            String storeName,
            String key,
            float defaultValue,
            BackupPolicy backupPolicy,
            ConfigScope scope,
            Predicate<Float> validator,
            Runnable onModified
    ) {
        return new FloatKey(storeName, key, defaultValue, backupPolicy, scope, validator, onModified);
    }

    public static StringKey stringKey(
            String storeName,
            String key,
            String defaultValue,
            BackupPolicy backupPolicy,
            ConfigScope scope,
            Predicate<String> validator
    ) {
        return new StringKey(storeName, key, defaultValue, backupPolicy, scope, validator, null);
    }

    public static StringKey stringKey(
            String storeName,
            String key,
            String defaultValue,
            BackupPolicy backupPolicy,
            ConfigScope scope,
            Predicate<String> validator,
            Runnable onModified
    ) {
        return new StringKey(storeName, key, defaultValue, backupPolicy, scope, validator, onModified);
    }

    public static final class BooleanKey extends ConfigKey<Boolean> {
        BooleanKey(String storeName, String key, boolean defaultValue, BackupPolicy policy, ConfigScope scope, Runnable onModified) {
            super(storeName, key, ConfigValueType.BOOLEAN, defaultValue, policy, scope, null, onModified);
        }

        @Override
        public Boolean get() {
            return store().getBoolean(getKey(), getDefaultValue());
        }

        @Override
        public void set(Boolean value) {
            store().putBoolean(getKey(), value != null ? value : getDefaultValue());
            notifyModified();
        }

        public boolean toggle() {
            boolean next = !get();
            set(next);
            return next;
        }
    }

    public static final class IntKey extends ConfigKey<Integer> {
        IntKey(String storeName, String key, int defaultValue, BackupPolicy policy, ConfigScope scope, Predicate<Integer> validator, Runnable onModified) {
            super(storeName, key, ConfigValueType.INT, defaultValue, policy, scope, validator, onModified);
        }

        @Override
        public Integer get() {
            int val = store().getInt(getKey(), getDefaultValue());
            return isValidValue(val) ? val : getDefaultValue();
        }

        @Override
        public void set(Integer value) {
            int candidate = value != null ? value : getDefaultValue();
            if (!isValidValue(candidate)) {
                throw new IllegalArgumentException("Invalid value for " + getKey() + ": " + candidate);
            }
            store().putInt(getKey(), candidate);
            notifyModified();
        }
    }

    public static final class LongKey extends ConfigKey<Long> {
        LongKey(String storeName, String key, long defaultValue, BackupPolicy policy, ConfigScope scope, Predicate<Long> validator, Runnable onModified) {
            super(storeName, key, ConfigValueType.LONG, defaultValue, policy, scope, validator, onModified);
        }

        @Override
        public Long get() {
            long val = store().getLong(getKey(), getDefaultValue());
            return isValidValue(val) ? val : getDefaultValue();
        }

        @Override
        public void set(Long value) {
            long candidate = value != null ? value : getDefaultValue();
            if (!isValidValue(candidate)) {
                throw new IllegalArgumentException("Invalid value for " + getKey() + ": " + candidate);
            }
            store().putLong(getKey(), candidate);
            notifyModified();
        }
    }

    public static final class FloatKey extends ConfigKey<Float> {
        FloatKey(String storeName, String key, float defaultValue, BackupPolicy policy, ConfigScope scope, Predicate<Float> validator, Runnable onModified) {
            super(storeName, key, ConfigValueType.FLOAT, defaultValue, policy, scope, validator, onModified);
        }

        @Override
        public Float get() {
            float val = store().getFloat(getKey(), getDefaultValue());
            return isValidValue(val) ? val : getDefaultValue();
        }

        @Override
        public void set(Float value) {
            float candidate = value != null ? value : getDefaultValue();
            if (!isValidValue(candidate)) {
                throw new IllegalArgumentException("Invalid value for " + getKey() + ": " + candidate);
            }
            store().putFloat(getKey(), candidate);
            notifyModified();
        }
    }

    public static final class StringKey extends ConfigKey<String> {
        StringKey(String storeName, String key, String defaultValue, BackupPolicy policy, ConfigScope scope, Predicate<String> validator, Runnable onModified) {
            super(storeName, key, ConfigValueType.STRING, defaultValue, policy, scope, validator, onModified);
        }

        @Override
        public String get() {
            String val = store().getString(getKey(), getDefaultValue());
            return isValidValue(val) ? val : getDefaultValue();
        }

        @Override
        public void set(String value) {
            String candidate = value != null ? value : getDefaultValue();
            if (!isValidValue(candidate)) {
                throw new IllegalArgumentException("Invalid value for " + getKey() + ": " + candidate);
            }
            store().putString(getKey(), candidate);
            notifyModified();
        }
    }
}
