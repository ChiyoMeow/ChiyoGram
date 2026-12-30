package io.github.chiyomeow.chiyogram.core.config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Central registry of ChiyoGram {@link ConfigKey} definitions, dynamic key rules,
 * and allowed backup store namespaces.
 *
 * <p>Decouples feature-owned config declarations from backup/restore metadata lookup
 * without re-creating a monolithic config class.
 */
public final class ConfigRegistry {

    /**
     * Explicit allowlist of SharedPreferences namespaces permitted during settings backup import.
     * Excludes {@code nekox_config} (custom API credentials) and {@code chiyo_updater} (device cache).
     */
    public static final Set<String> ALLOWED_BACKUP_IMPORT_STORES = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            ConfigStores.STORE_TG_USER,
            ConfigStores.STORE_TG_MAIN,
            ConfigStores.STORE_TG_THEME,
            ConfigStores.STORE_MAIN
    )));

    private static final Object LOCK = new Object();
    private static final Map<String, Map<String, ConfigKey<?>>> KEYS_BY_STORE = new HashMap<>();
    private static final Map<String, List<DynamicKeyRule>> DYNAMIC_RULES_BY_STORE = new HashMap<>();

    private ConfigRegistry() {
    }

    public static final class DynamicKeyRule {
        public final String storeName;
        public final String name;
        public final Predicate<String> keyMatcher;
        public final ConfigValueType valueType;
        public final BackupPolicy backupPolicy;
        public final ConfigScope scope;
        public final Predicate<Object> valueValidator;

        public DynamicKeyRule(
                String storeName,
                String name,
                Predicate<String> keyMatcher,
                ConfigValueType valueType,
                BackupPolicy backupPolicy,
                ConfigScope scope
        ) {
            this(storeName, name, keyMatcher, valueType, backupPolicy, scope, null);
        }

        public DynamicKeyRule(
                String storeName,
                String name,
                Predicate<String> keyMatcher,
                ConfigValueType valueType,
                BackupPolicy backupPolicy,
                ConfigScope scope,
                Predicate<Object> valueValidator
        ) {
            this.storeName = Objects.requireNonNull(storeName, "storeName");
            this.name = Objects.requireNonNull(name, "name");
            this.keyMatcher = Objects.requireNonNull(keyMatcher, "keyMatcher");
            this.valueType = Objects.requireNonNull(valueType, "valueType");
            this.backupPolicy = Objects.requireNonNull(backupPolicy, "backupPolicy");
            this.scope = Objects.requireNonNull(scope, "scope");
            this.valueValidator = valueValidator;
        }

        public boolean isValidRawObject(Object value) {
            return valueValidator == null || valueValidator.test(value);
        }
    }

    public static <K extends ConfigKey<?>> K register(K configKey) {
        Objects.requireNonNull(configKey, "configKey");
        synchronized (LOCK) {
            Map<String, ConfigKey<?>> storeMap = KEYS_BY_STORE.computeIfAbsent(
                    configKey.getStoreName(), k -> new LinkedHashMap<>());
            ConfigKey<?> existing = storeMap.get(configKey.getKey());
            if (existing != null) {
                if (existing == configKey) {
                    return configKey;
                }
                throw new IllegalStateException(
                        "Duplicate ConfigKey registration for " + configKey.getStoreName() + ":" + configKey.getKey());
            }
            storeMap.put(configKey.getKey(), configKey);
            return configKey;
        }
    }

    public static DynamicKeyRule registerDynamicRule(DynamicKeyRule rule) {
        Objects.requireNonNull(rule, "rule");
        synchronized (LOCK) {
            List<DynamicKeyRule> list = DYNAMIC_RULES_BY_STORE.computeIfAbsent(rule.storeName, k -> new ArrayList<>());
            for (DynamicKeyRule existing : list) {
                if (existing == rule) {
                    return rule;
                }
                if (existing.name.equals(rule.name)) {
                    throw new IllegalStateException(
                            "Duplicate DynamicKeyRule registration for " + rule.storeName + ":" + rule.name);
                }
            }
            list.add(rule);
            return rule;
        }
    }

    public static ConfigKey<?> findKey(String storeName, String key) {
        if (storeName == null || key == null) {
            return null;
        }
        synchronized (LOCK) {
            Map<String, ConfigKey<?>> storeMap = KEYS_BY_STORE.get(storeName);
            return storeMap != null ? storeMap.get(key) : null;
        }
    }

    public static DynamicKeyRule findDynamicRule(String storeName, String key) {
        if (storeName == null || key == null) {
            return null;
        }
        List<DynamicKeyRule> snapshot;
        synchronized (LOCK) {
            List<DynamicKeyRule> rules = DYNAMIC_RULES_BY_STORE.get(storeName);
            if (rules == null || rules.isEmpty()) {
                return null;
            }
            snapshot = new ArrayList<>(rules);
        }
        // Evaluate keyMatcher predicates outside LOCK on a snapshot so lazy class initialization
        // (e.g. a feature config's static registerAll()) can safely re-enter registerDynamicRule
        // without causing ConcurrentModificationException or lock-ordering deadlocks.
        for (DynamicKeyRule rule : snapshot) {
            if (rule.keyMatcher.test(key)) {
                return rule;
            }
        }
        return null;
    }

    /**
     * Returns the declared {@link BackupPolicy} for a registered static or dynamic key,
     * or {@code null} if the key is not yet registered in {@link ConfigRegistry}.
     */
    public static BackupPolicy findBackupPolicy(String storeName, String key) {
        ConfigKey<?> staticKey = findKey(storeName, key);
        if (staticKey != null) {
            return staticKey.getBackupPolicy();
        }
        DynamicKeyRule dynamicRule = findDynamicRule(storeName, key);
        return dynamicRule != null ? dynamicRule.backupPolicy : null;
    }

    public static boolean isStoreAllowedForBackupImport(String storeName) {
        return storeName != null && ALLOWED_BACKUP_IMPORT_STORES.contains(storeName);
    }

    /**
     * Returns legacy {@code ConfigItem} integer type codes for all static keys registered
     * under {@code storeName} whose policy permits backup/restore ({@link BackupPolicy#NORMAL}
     * or {@link BackupPolicy#EXPLICIT_OPT_IN}).
     */
    public static Map<String, Integer> getRestorableTypesForStore(String storeName) {
        synchronized (LOCK) {
            Map<String, ConfigKey<?>> storeMap = KEYS_BY_STORE.get(storeName);
            if (storeMap == null || storeMap.isEmpty()) {
                return Collections.emptyMap();
            }
            Map<String, Integer> result = new LinkedHashMap<>();
            for (ConfigKey<?> key : storeMap.values()) {
                if (key.getBackupPolicy() == BackupPolicy.NORMAL
                        || key.getBackupPolicy() == BackupPolicy.EXPLICIT_OPT_IN) {
                    result.put(key.getKey(), key.getValueType().getLegacyTypeCode());
                }
            }
            return result;
        }
    }

    /**
     * Snapshot of all registered static keys for a store (for backup/policy evaluation).
     */
    public static Map<String, ConfigKey<?>> getKeysForStore(String storeName) {
        synchronized (LOCK) {
            Map<String, ConfigKey<?>> storeMap = KEYS_BY_STORE.get(storeName);
            if (storeMap == null || storeMap.isEmpty()) {
                return Collections.emptyMap();
            }
            return Collections.unmodifiableMap(new LinkedHashMap<>(storeMap));
        }
    }

    public static void clearForTesting() {
        synchronized (LOCK) {
            KEYS_BY_STORE.clear();
            DYNAMIC_RULES_BY_STORE.clear();
        }
    }
}
