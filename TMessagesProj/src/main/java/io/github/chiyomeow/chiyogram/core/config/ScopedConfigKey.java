package io.github.chiyomeow.chiyogram.core.config;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * Scope-aware strongly-typed configuration key enforcing the six-tier ownership model
 * defined by {@link ConfigScope}.
 *
 * <p>Physical storage key layout:
 * <ul>
 *     <li>{@link ConfigScope#GLOBAL} / {@link ConfigScope#DEVICE}: {@code <baseKey>}</li>
 *     <li>{@link ConfigScope#ACCOUNT_SLOT}: {@code <baseKey>_slot_<accountSlot>}</li>
 *     <li>{@link ConfigScope#USER_ID}: {@code <baseKey>_u<userId>}</li>
 *     <li>{@link ConfigScope#USER_DIALOG}: {@code <baseKey>_u<userId>_d<dialogId>}</li>
 *     <li>{@link ConfigScope#USER_DIALOG_MESSAGE}: {@code <baseKey>_u<userId>_d<dialogId>_m<messageId>}</li>
 * </ul>
 *
 * <p>Calling an accessor that does not match the key's declared {@link ConfigScope} fails fast
 * with {@link IllegalStateException}. Ephemeral {@link ConfigScope#ACCOUNT_SLOT} state can be
 * wiped atomically on logout / slot reuse via {@link #clearAllForAccountSlot(String, int)} without
 * disturbing durable {@link ConfigScope#USER_ID} entries.
 */
public final class ScopedConfigKey<T> {

    private static final String SLOT_MARKER = "_slot_";
    private static final String USER_MARKER = "_u";
    private static final String DIALOG_MARKER = "_d";
    private static final String MESSAGE_MARKER = "_m";

    private final String storeName;
    private final String baseKey;
    private final ConfigValueType valueType;
    private final T defaultValue;
    private final BackupPolicy backupPolicy;
    private final ConfigScope scope;
    private final Predicate<T> validator;

    private ScopedConfigKey(
            String storeName,
            String baseKey,
            ConfigValueType valueType,
            T defaultValue,
            BackupPolicy backupPolicy,
            ConfigScope scope,
            Predicate<T> validator
    ) {
        if (storeName == null || storeName.isEmpty()) {
            throw new IllegalArgumentException("storeName must not be empty");
        }
        if (baseKey == null || baseKey.isEmpty()) {
            throw new IllegalArgumentException("baseKey must not be empty");
        }
        this.storeName = storeName;
        this.baseKey = baseKey;
        this.valueType = Objects.requireNonNull(valueType, "valueType");
        this.defaultValue = defaultValue;
        this.backupPolicy = Objects.requireNonNull(backupPolicy, "backupPolicy");
        this.scope = Objects.requireNonNull(scope, "scope");
        this.validator = validator;
    }

    public static ScopedConfigKey<Boolean> booleanKey(
            String storeName,
            String baseKey,
            boolean defaultValue,
            BackupPolicy backupPolicy,
            ConfigScope scope
    ) {
        return new ScopedConfigKey<>(storeName, baseKey, ConfigValueType.BOOLEAN, defaultValue, backupPolicy, scope, null);
    }

    public static ScopedConfigKey<Integer> intKey(
            String storeName,
            String baseKey,
            int defaultValue,
            BackupPolicy backupPolicy,
            ConfigScope scope,
            Predicate<Integer> validator
    ) {
        return new ScopedConfigKey<>(storeName, baseKey, ConfigValueType.INT, defaultValue, backupPolicy, scope, validator);
    }

    public static ScopedConfigKey<Long> longKey(
            String storeName,
            String baseKey,
            long defaultValue,
            BackupPolicy backupPolicy,
            ConfigScope scope,
            Predicate<Long> validator
    ) {
        return new ScopedConfigKey<>(storeName, baseKey, ConfigValueType.LONG, defaultValue, backupPolicy, scope, validator);
    }

    public static ScopedConfigKey<Float> floatKey(
            String storeName,
            String baseKey,
            float defaultValue,
            BackupPolicy backupPolicy,
            ConfigScope scope,
            Predicate<Float> validator
    ) {
        return new ScopedConfigKey<>(storeName, baseKey, ConfigValueType.FLOAT, defaultValue, backupPolicy, scope, validator);
    }

    public static ScopedConfigKey<String> stringKey(
            String storeName,
            String baseKey,
            String defaultValue,
            BackupPolicy backupPolicy,
            ConfigScope scope,
            Predicate<String> validator
    ) {
        return new ScopedConfigKey<>(storeName, baseKey, ConfigValueType.STRING, defaultValue, backupPolicy, scope, validator);
    }

    public String getStoreName() {
        return storeName;
    }

    public String getBaseKey() {
        return baseKey;
    }

    public ConfigValueType getValueType() {
        return valueType;
    }

    public T getDefaultValue() {
        return defaultValue;
    }

    public BackupPolicy getBackupPolicy() {
        return backupPolicy;
    }

    public ConfigScope getScope() {
        return scope;
    }

    public boolean isValidValue(T value) {
        return validator == null || validator.test(value);
    }

    // ---- Key Resolution ----

    public String keyForAccountSlot(int accountSlot) {
        requireScope(ConfigScope.ACCOUNT_SLOT);
        validateAccountSlot(accountSlot);
        return baseKey + SLOT_MARKER + accountSlot;
    }

    public String keyForUser(long userId) {
        requireScope(ConfigScope.USER_ID);
        validateUserId(userId);
        return baseKey + USER_MARKER + userId;
    }

    public String keyForUserDialog(long userId, long dialogId) {
        requireScope(ConfigScope.USER_DIALOG);
        validateUserId(userId);
        return baseKey + USER_MARKER + userId + DIALOG_MARKER + dialogId;
    }

    public String keyForUserDialogMessage(long userId, long dialogId, int messageId) {
        requireScope(ConfigScope.USER_DIALOG_MESSAGE);
        validateUserId(userId);
        validateMessageId(messageId);
        return baseKey + USER_MARKER + userId + DIALOG_MARKER + dialogId + MESSAGE_MARKER + messageId;
    }

    // ---- GLOBAL / DEVICE accessors ----

    public T getGlobalOrDevice() {
        if (scope != ConfigScope.GLOBAL && scope != ConfigScope.DEVICE) {
            throw new IllegalStateException("Key " + baseKey + " has scope " + scope + ", not GLOBAL/DEVICE");
        }
        return readKey(baseKey);
    }

    public void setGlobalOrDevice(T value) {
        if (scope != ConfigScope.GLOBAL && scope != ConfigScope.DEVICE) {
            throw new IllegalStateException("Key " + baseKey + " has scope " + scope + ", not GLOBAL/DEVICE");
        }
        writeKey(baseKey, value);
    }

    public void removeGlobalOrDevice() {
        if (scope != ConfigScope.GLOBAL && scope != ConfigScope.DEVICE) {
            throw new IllegalStateException("Key " + baseKey + " has scope " + scope + ", not GLOBAL/DEVICE");
        }
        store().remove(baseKey);
    }

    // ---- ACCOUNT_SLOT accessors ----

    public T getForAccountSlot(int accountSlot) {
        return readKey(keyForAccountSlot(accountSlot));
    }

    public void setForAccountSlot(int accountSlot, T value) {
        writeKey(keyForAccountSlot(accountSlot), value);
    }

    public void removeForAccountSlot(int accountSlot) {
        store().remove(keyForAccountSlot(accountSlot));
    }

    // ---- USER_ID accessors ----

    public T getForUser(long userId) {
        return readKey(keyForUser(userId));
    }

    public void setForUser(long userId, T value) {
        writeKey(keyForUser(userId), value);
    }

    public void removeForUser(long userId) {
        store().remove(keyForUser(userId));
    }

    // ---- USER_DIALOG accessors ----

    public T getForUserDialog(long userId, long dialogId) {
        return readKey(keyForUserDialog(userId, dialogId));
    }

    public void setForUserDialog(long userId, long dialogId, T value) {
        writeKey(keyForUserDialog(userId, dialogId), value);
    }

    public void removeForUserDialog(long userId, long dialogId) {
        store().remove(keyForUserDialog(userId, dialogId));
    }

    // ---- USER_DIALOG_MESSAGE accessors ----

    public T getForUserDialogMessage(long userId, long dialogId, int messageId) {
        return readKey(keyForUserDialogMessage(userId, dialogId, messageId));
    }

    public void setForUserDialogMessage(long userId, long dialogId, int messageId, T value) {
        writeKey(keyForUserDialogMessage(userId, dialogId, messageId), value);
    }

    public void removeForUserDialogMessage(long userId, long dialogId, int messageId) {
        store().remove(keyForUserDialogMessage(userId, dialogId, messageId));
    }

    // ---- Dynamic Rule & Lifecycle Cleanup ----

    public ConfigRegistry.DynamicKeyRule asDynamicKeyRule(String ruleName) {
        return new ConfigRegistry.DynamicKeyRule(
                storeName,
                ruleName,
                this::matchesPhysicalKey,
                valueType,
                backupPolicy,
                scope
        );
    }

    public boolean matchesPhysicalKey(String physicalKey) {
        if (physicalKey == null) {
            return false;
        }
        switch (scope) {
            case GLOBAL:
            case DEVICE:
                return baseKey.equals(physicalKey);
            case ACCOUNT_SLOT:
                if (!physicalKey.startsWith(baseKey + SLOT_MARKER)) {
                    return false;
                }
                return parseNonNegativeInt(physicalKey.substring(baseKey.length() + SLOT_MARKER.length())) != null;
            case USER_ID:
                if (!physicalKey.startsWith(baseKey + USER_MARKER)) {
                    return false;
                }
                return parsePositiveLong(physicalKey.substring(baseKey.length() + USER_MARKER.length())) != null;
            case USER_DIALOG: {
                String prefix = baseKey + USER_MARKER;
                if (!physicalKey.startsWith(prefix)) {
                    return false;
                }
                String rest = physicalKey.substring(prefix.length());
                int dIdx = rest.indexOf(DIALOG_MARKER);
                if (dIdx <= 0) {
                    return false;
                }
                String userPart = rest.substring(0, dIdx);
                String dialogPart = rest.substring(dIdx + DIALOG_MARKER.length());
                return parsePositiveLong(userPart) != null && parseSignedLong(dialogPart) != null;
            }
            case USER_DIALOG_MESSAGE: {
                String prefix = baseKey + USER_MARKER;
                if (!physicalKey.startsWith(prefix)) {
                    return false;
                }
                String rest = physicalKey.substring(prefix.length());
                int dIdx = rest.indexOf(DIALOG_MARKER);
                if (dIdx <= 0) {
                    return false;
                }
                int mIdx = rest.indexOf(MESSAGE_MARKER, dIdx + DIALOG_MARKER.length());
                if (mIdx <= dIdx + DIALOG_MARKER.length()) {
                    return false;
                }
                String userPart = rest.substring(0, dIdx);
                String dialogPart = rest.substring(dIdx + DIALOG_MARKER.length(), mIdx);
                String msgPart = rest.substring(mIdx + MESSAGE_MARKER.length());
                return parsePositiveLong(userPart) != null
                        && parseSignedLong(dialogPart) != null
                        && parsePositiveInt(msgPart) != null;
            }
            default:
                return false;
        }
    }

    /**
     * Atomically clears all {@link ConfigScope#ACCOUNT_SLOT} keys bound to {@code accountSlot}
     * inside {@code storeName}. Call when an account logs out or a slot is reassigned so a new
     * account cannot inherit the previous occupant's ephemeral slot state.
     */
    public static int clearAllForAccountSlot(String storeName, int accountSlot) {
        validateAccountSlot(accountSlot);
        String suffix = SLOT_MARKER + accountSlot;
        ConfigStore store = ConfigStores.get(storeName);
        List<String> keysToRemove = new ArrayList<>();
        for (Map.Entry<String, ?> entry : store.getAll().entrySet()) {
            String key = entry.getKey();
            if (key != null && key.endsWith(suffix) && key.length() > suffix.length()) {
                keysToRemove.add(key);
            }
        }
        if (!keysToRemove.isEmpty()) {
            store.edit(editor -> editor.removeAll(keysToRemove));
        }
        return keysToRemove.size();
    }

    /**
     * Atomically clears all durable user-scoped keys ({@code USER_ID}, {@code USER_DIALOG},
     * {@code USER_DIALOG_MESSAGE}) belonging to {@code userId} inside {@code storeName}.
     */
    public static int clearAllForUser(String storeName, long userId) {
        validateUserId(userId);
        String exactSuffix = USER_MARKER + userId;
        String nestedMarker = exactSuffix + DIALOG_MARKER;
        ConfigStore store = ConfigStores.get(storeName);
        List<String> keysToRemove = new ArrayList<>();
        for (Map.Entry<String, ?> entry : store.getAll().entrySet()) {
            String key = entry.getKey();
            if (key == null) {
                continue;
            }
            if ((key.endsWith(exactSuffix) && key.length() > exactSuffix.length())
                    || matchesUserDialogSegment(key, nestedMarker)) {
                keysToRemove.add(key);
            }
        }
        if (!keysToRemove.isEmpty()) {
            store.edit(editor -> editor.removeAll(keysToRemove));
        }
        return keysToRemove.size();
    }

    private static boolean matchesUserDialogSegment(String key, String nestedMarker) {
        int idx = key.indexOf(nestedMarker);
        if (idx <= 0) {
            return false;
        }
        String tail = key.substring(idx + nestedMarker.length());
        int mIdx = tail.indexOf(MESSAGE_MARKER);
        if (mIdx < 0) {
            return parseSignedLong(tail) != null;
        }
        String dialogPart = tail.substring(0, mIdx);
        String msgPart = tail.substring(mIdx + MESSAGE_MARKER.length());
        return parseSignedLong(dialogPart) != null && parsePositiveInt(msgPart) != null;
    }

    // ---- Internals ----

    private ConfigStore store() {
        return ConfigStores.get(storeName);
    }

    private void requireScope(ConfigScope expected) {
        if (scope != expected) {
            throw new IllegalStateException(
                    "Key " + baseKey + " has scope " + scope + ", cannot be accessed as " + expected);
        }
    }

    @SuppressWarnings("unchecked")
    private T readKey(String physicalKey) {
        ConfigStore s = store();
        switch (valueType) {
            case BOOLEAN:
                return (T) Boolean.valueOf(s.getBoolean(physicalKey, (Boolean) defaultValue));
            case INT: {
                int v = s.getInt(physicalKey, (Integer) defaultValue);
                T boxed = (T) Integer.valueOf(v);
                return isValidValue(boxed) ? boxed : defaultValue;
            }
            case LONG: {
                long v = s.getLong(physicalKey, (Long) defaultValue);
                T boxed = (T) Long.valueOf(v);
                return isValidValue(boxed) ? boxed : defaultValue;
            }
            case FLOAT: {
                float v = s.getFloat(physicalKey, (Float) defaultValue);
                T boxed = (T) Float.valueOf(v);
                return isValidValue(boxed) ? boxed : defaultValue;
            }
            case STRING: {
                String v = s.getString(physicalKey, (String) defaultValue);
                T boxed = (T) v;
                return isValidValue(boxed) ? boxed : defaultValue;
            }
            default:
                return defaultValue;
        }
    }

    private void writeKey(String physicalKey, T value) {
        if (value == null && valueType != ConfigValueType.STRING) {
            throw new IllegalArgumentException("Null value not allowed for " + valueType + " key " + baseKey);
        }
        if (!isValidValue(value)) {
            throw new IllegalArgumentException("Invalid value for key " + baseKey + ": " + value);
        }
        ConfigStore s = store();
        switch (valueType) {
            case BOOLEAN:
                s.putBoolean(physicalKey, (Boolean) value);
                break;
            case INT:
                s.putInt(physicalKey, (Integer) value);
                break;
            case LONG:
                s.putLong(physicalKey, (Long) value);
                break;
            case FLOAT:
                s.putFloat(physicalKey, (Float) value);
                break;
            case STRING:
                s.putString(physicalKey, (String) value);
                break;
            default:
                throw new IllegalStateException("Unsupported type: " + valueType);
        }
    }

    private static void validateAccountSlot(int accountSlot) {
        if (accountSlot < 0) {
            throw new IllegalArgumentException("accountSlot must be >= 0: " + accountSlot);
        }
    }

    private static void validateUserId(long userId) {
        if (userId <= 0L) {
            throw new IllegalArgumentException("userId must be > 0: " + userId);
        }
    }

    private static void validateMessageId(int messageId) {
        if (messageId <= 0) {
            throw new IllegalArgumentException("messageId must be > 0: " + messageId);
        }
    }

    private static Integer parseNonNegativeInt(String value) {
        if (value == null || value.isEmpty() || value.charAt(0) == '+' || value.charAt(0) == '-') {
            return null;
        }
        try {
            int v = Integer.parseInt(value);
            return v >= 0 ? v : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Integer parsePositiveInt(String value) {
        Integer v = parseNonNegativeInt(value);
        return v != null && v > 0 ? v : null;
    }

    private static Long parsePositiveLong(String value) {
        if (value == null || value.isEmpty() || value.charAt(0) == '+' || value.charAt(0) == '-') {
            return null;
        }
        try {
            long v = Long.parseLong(value);
            return v > 0L ? v : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Long parseSignedLong(String value) {
        if (value == null || value.isEmpty() || value.charAt(0) == '+') {
            return null;
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
