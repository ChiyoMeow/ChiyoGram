package tw.nekomimi.nekogram.helpers;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigValueType;
import io.github.chiyomeow.chiyogram.integrations.telegram.TelegramBackupSchema;

/**
 * Pure-Java stateless codec for settings backup export and import filtering.
 *
 * <p>Separated from {@link SettingsBackupHelper} so backup serialization, key filtering,
 * and type validation can be tested offline on the JVM without Android framework stubs.
 */
public final class SettingsBackupCodec {

    public static final String STORE_USER_CONFIG = "userconfing";
    public static final String STORE_MAIN_CONFIG = "mainconfig";
    public static final String STORE_THEME_CONFIG = "themeconfig";
    public static final String STORE_NEKO_CONFIG = "nkmrcfg";
    public static final String TRANSLATE_INPUT_LANG_PREFIX = "translateInputLang_";

    // Must stay aligned with tw.nekomimi.nekogram.config.ConfigItem constants.
    public static final int TYPE_BOOL = 0;
    public static final int TYPE_INT = 1;
    public static final int TYPE_STRING = 2;
    public static final int TYPE_SET_INT = 3;
    public static final int TYPE_MAP_INT_INT = 4;
    public static final int TYPE_LONG = 5;
    public static final int TYPE_FLOAT = 6;
    public static final int TYPE_BOOL_LINK_INT = 7;

    private static final Set<String> USER_CONFIG_KEYS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "saveIncomingPhotos",
            "passcodeHash",
            "passcodeType",
            "autoLockIn",
            "useFingerprint"
    )));

    private static final Set<String> MAIN_CONFIG_BASE_KEYS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "saveToGallery",
            "autoplayGifs",
            "autoplayVideo",
            "mapPreviewType",
            "raiseToSpeak",
            "customTabs",
            "directShare",
            "shuffleMusic",
            "playOrderReversed",
            "inappCamera",
            "repeatMode",
            "fontSize",
            "bubbleRadius",
            "ivFontSize",
            "allowBigEmoji",
            "streamMedia",
            "saveStreamMedia",
            "smoothKeyboard",
            "pauseMusicOnRecord",
            "streamAllVideo",
            "streamMkv",
            "suggestStickers",
            "sortContactsByName",
            "sortFilesByName",
            "noSoundHintShowed",
            "directShareHash",
            "useThreeLinesLayout",
            "archiveHidden",
            "distanceSystemType",
            "loopStickers",
            "keepMedia",
            "noStatusBar",
            "lastKeepMediaCheckTime",
            "searchMessagesAsListHintShows",
            "searchMessagesAsListUsed",
            "stickersReorderingHintUsed",
            "textSelectionHintShows",
            "scheduledOrNoSoundHintShows",
            "lockRecordAudioVideoHint",
            "disableVoiceAudioEffects",
            "chatSwipeAction",
            "selectedAutoNightType",
            "autoNightScheduleByLocation",
            "autoNightBrighnessThreshold",
            "autoNightDayStartTime",
            "autoNightDayEndTime",
            "autoNightSunriseTime",
            "autoNightCityName",
            "autoNightSunsetTime",
            "autoNightLocationLatitude3",
            "autoNightLocationLongitude3",
            "autoNightLastSunCheckDay",
            "lang_code",
            "web_restricted_domains2"
    )));

    private static final Gson COMPACT_GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final Gson PRETTY_GSON = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create();

    private SettingsBackupCodec() {
    }

    public static String exportSettingsToJson(
            Function<String, Map<String, ?>> storeReader,
            Set<String> deviceSpecificPushKeys,
            boolean isCloud,
            int indentSpaces
    ) {
        return exportSettingsToJson(storeReader, deviceSpecificPushKeys, isCloud, indentSpaces, false);
    }

    public static String exportSettingsToJson(
            Function<String, Map<String, ?>> storeReader,
            Set<String> deviceSpecificPushKeys,
            boolean isCloud,
            int indentSpaces,
            boolean includeApiKeys
    ) {
        JsonObject configJson = new JsonObject();

        Set<String> mainConfigKeys = new HashSet<>(MAIN_CONFIG_BASE_KEYS);
        if (!isCloud) {
            mainConfigKeys.add("theme");
        }

        exportStore(STORE_USER_CONFIG, storeReader.apply(STORE_USER_CONFIG), configJson,
                USER_CONFIG_KEYS::contains, deviceSpecificPushKeys, false);
        exportStore(STORE_MAIN_CONFIG, storeReader.apply(STORE_MAIN_CONFIG), configJson,
                mainConfigKeys::contains, deviceSpecificPushKeys, true);
        if (!isCloud) {
            exportStore(STORE_THEME_CONFIG, storeReader.apply(STORE_THEME_CONFIG), configJson,
                    null, deviceSpecificPushKeys, true);
        }
        exportStore(STORE_NEKO_CONFIG, storeReader.apply(STORE_NEKO_CONFIG), configJson,
                null, deviceSpecificPushKeys, includeApiKeys);

        return indentSpaces > 0 ? PRETTY_GSON.toJson(configJson) : COMPACT_GSON.toJson(configJson);
    }

    private static void exportStore(
            String storeName,
            Map<String, ?> entries,
            JsonObject targetRoot,
            Predicate<String> filter,
            Set<String> deviceSpecificPushKeys,
            boolean includeApiKeys
    ) {
        JsonObject jsonConfig = new JsonObject();
        if (entries != null) {
            for (Map.Entry<String, ?> entry : entries.entrySet()) {
                String key = entry.getKey();
                Object value = entry.getValue();
                if (key == null || value == null) {
                    continue;
                }
                if (STORE_NEKO_CONFIG.equals(storeName)
                        && deviceSpecificPushKeys != null
                        && deviceSpecificPushKeys.contains(key)) {
                    continue;
                }
                BackupPolicy declaredPolicy = ConfigRegistry.findBackupPolicy(storeName, key);
                if (declaredPolicy == null && TelegramBackupSchema.isTelegramStore(storeName)) {
                    TelegramBackupSchema.KeySpec tgSpec = TelegramBackupSchema.findKeySpec(storeName, key);
                    if (tgSpec != null) {
                        declaredPolicy = tgSpec.backupPolicy;
                    }
                }
                if (declaredPolicy != null) {
                    if (declaredPolicy == BackupPolicy.DEVICE_ONLY || declaredPolicy == BackupPolicy.NEVER) {
                        continue;
                    }
                    if (declaredPolicy == BackupPolicy.EXPLICIT_OPT_IN && !includeApiKeys) {
                        continue;
                    }
                } else if (!includeApiKeys && isSensitiveApiKey(key)) {
                    continue;
                }
                if (filter != null && !filter.test(key)) {
                    continue;
                }
                String outKey = key;
                if (value instanceof Long) {
                    outKey = key + "_long";
                } else if (value instanceof Float) {
                    outKey = key + "_float";
                }
                putJsonValue(jsonConfig, outKey, value);
            }
        }
        targetRoot.add(storeName, jsonConfig);
    }

    private static void putJsonValue(JsonObject obj, String key, Object value) {
        if (value instanceof Boolean) {
            obj.addProperty(key, (Boolean) value);
        } else if (value instanceof Number) {
            obj.addProperty(key, (Number) value);
        } else if (value instanceof String) {
            obj.addProperty(key, (String) value);
        } else if (value instanceof Collection<?>) {
            JsonArray arr = new JsonArray();
            for (Object item : (Collection<?>) value) {
                if (item != null) {
                    arr.add(item.toString());
                }
            }
            obj.add(key, arr);
        } else {
            obj.addProperty(key, value.toString());
        }
    }

    public static boolean isSensitiveApiKey(String key) {
        return key != null && (key.endsWith("Key") || key.contains("Token") || key.contains("AccountID"));
    }

    public static Map<String, Map<String, Object>> decodeImport(
            JsonObject configJson,
            Map<String, Integer> configTypes,
            String[] preservePrefixes,
            Set<String> deviceSpecificPushKeys,
            String pushServiceTypeKey
    ) {
        Map<String, Map<String, Object>> decodedByStore = new LinkedHashMap<>();
        if (configJson == null) {
            return decodedByStore;
        }

        for (Map.Entry<String, JsonElement> element : configJson.entrySet()) {
            String spName = element.getKey();
            if (!ConfigRegistry.isStoreAllowedForBackupImport(spName)) {
                continue;
            }
            if (element.getValue() == null || !element.getValue().isJsonObject()) {
                continue;
            }
            Map<String, Object> storeValues = new LinkedHashMap<>();
            for (Map.Entry<String, JsonElement> config : element.getValue().getAsJsonObject().entrySet()) {
                String key = config.getKey();
                if (STORE_NEKO_CONFIG.equals(spName)
                        && deviceSpecificPushKeys != null
                        && deviceSpecificPushKeys.contains(key)) {
                    continue;
                }
                if (config.getValue() == null || !config.getValue().isJsonPrimitive()) {
                    continue;
                }
                JsonPrimitive value = config.getValue().getAsJsonPrimitive();
                String actualKey = stripTypedSuffix(key);
                ConfigKey<?> registeredKey = ConfigRegistry.findKey(spName, actualKey);
                BackupPolicy declaredPolicy = registeredKey != null
                        ? registeredKey.getBackupPolicy()
                        : ConfigRegistry.findBackupPolicy(spName, actualKey);
                if (declaredPolicy == BackupPolicy.DEVICE_ONLY || declaredPolicy == BackupPolicy.NEVER) {
                    continue;
                }
                if (STORE_NEKO_CONFIG.equals(spName)) {
                    boolean shouldSkip = true;
                    if (preservePrefixes != null) {
                        for (String prefix : preservePrefixes) {
                            if (prefix != null && key.startsWith(prefix)) {
                                shouldSkip = false;
                                break;
                            }
                        }
                    }
                    if (shouldSkip) {
                        if (isValidPerChatTranslateLangKey(key)) {
                            shouldSkip = !value.isString();
                        } else if (registeredKey != null) {
                            shouldSkip = !isCompatibleConfigValue(
                                    key, value, registeredKey.getValueType().getLegacyTypeCode(), pushServiceTypeKey);
                        } else {
                            Integer type = configTypes != null ? configTypes.get(actualKey) : null;
                            shouldSkip = type == null || !isCompatibleConfigValue(key, value, type, pushServiceTypeKey);
                        }
                    }
                    if (shouldSkip) {
                        continue;
                    }

                    Object decodedValue = decodePrimitiveValue(key, value);
                    if (decodedValue == null) {
                        continue;
                    }
                    if (registeredKey != null && !registeredKey.isValidRawObject(decodedValue)) {
                        continue;
                    }
                    storeValues.put(actualKey, decodedValue);
                    continue;
                }

                if (TelegramBackupSchema.isTelegramStore(spName)) {
                    TelegramBackupSchema.KeySpec tgSpec = TelegramBackupSchema.findKeySpec(spName, actualKey);
                    if (tgSpec == null || !tgSpec.isRestorable()) {
                        continue;
                    }
                    Object decodedValue = decodeTypedValue(key, value, tgSpec.valueType);
                    if (decodedValue == null || !tgSpec.isValidValue(decodedValue)) {
                        continue;
                    }
                    storeValues.put(actualKey, decodedValue);
                }
            }
            decodedByStore.put(spName, storeValues);
        }

        return decodedByStore;
    }

    public static boolean isValidPerChatTranslateLangKey(String key) {
        if (key == null || !key.startsWith(TRANSLATE_INPUT_LANG_PREFIX)) {
            return false;
        }
        String suffix = key.substring(TRANSLATE_INPUT_LANG_PREFIX.length());
        if (suffix.isEmpty() || suffix.charAt(0) == '+') {
            return false;
        }
        try {
            Long.parseLong(suffix);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    static boolean isCompatibleConfigValue(
            String key,
            JsonPrimitive value,
            int type,
            String pushServiceTypeKey
    ) {
        if (pushServiceTypeKey != null && pushServiceTypeKey.equals(key)) {
            Integer v = parseExactInt(value);
            return v != null && v >= 0 && v <= 3;
        }
        if (type == TYPE_BOOL || type == TYPE_BOOL_LINK_INT) {
            return value.isBoolean() && !hasTypedSuffix(key);
        }
        if (type == TYPE_INT) {
            return !hasTypedSuffix(key) && parseExactInt(value) != null;
        }
        if (type == TYPE_LONG) {
            return key.endsWith("_long") && parseExactLong(value) != null;
        }
        if (type == TYPE_FLOAT) {
            return key.endsWith("_float") && parseFiniteFloat(value) != null;
        }
        return value.isString() && !hasTypedSuffix(key);
    }

    private static Object decodeTypedValue(String rawKey, JsonPrimitive value, ConfigValueType expectedType) {
        if (value == null || expectedType == null) {
            return null;
        }
        switch (expectedType) {
            case BOOLEAN:
                return value.isBoolean() && !hasTypedSuffix(rawKey) ? value.getAsBoolean() : null;
            case INT:
                return !hasTypedSuffix(rawKey) ? parseExactInt(value) : null;
            case LONG:
                return rawKey.endsWith("_long") ? parseExactLong(value) : null;
            case FLOAT:
                return rawKey.endsWith("_float") ? parseFiniteFloat(value) : null;
            case STRING:
                return value.isString() && !hasTypedSuffix(rawKey) ? value.getAsString() : null;
            default:
                return null;
        }
    }

    private static Object decodePrimitiveValue(String rawKey, JsonPrimitive value) {
        if (value.isBoolean()) {
            return hasTypedSuffix(rawKey) ? null : value.getAsBoolean();
        }
        if (value.isNumber()) {
            if (rawKey.endsWith("_long")) {
                return parseExactLong(value);
            }
            if (rawKey.endsWith("_float")) {
                return parseFiniteFloat(value);
            }
            return parseExactInt(value);
        }
        return hasTypedSuffix(rawKey) ? null : value.getAsString();
    }

    private static Integer parseExactInt(JsonPrimitive value) {
        if (value == null || !value.isNumber()) {
            return null;
        }
        try {
            BigDecimal decimal = value.getAsBigDecimal();
            return decimal.intValueExact();
        } catch (NumberFormatException | ArithmeticException e) {
            return null;
        }
    }

    private static Long parseExactLong(JsonPrimitive value) {
        if (value == null || !value.isNumber()) {
            return null;
        }
        try {
            BigDecimal decimal = value.getAsBigDecimal();
            return decimal.longValueExact();
        } catch (NumberFormatException | ArithmeticException e) {
            return null;
        }
    }

    private static Float parseFiniteFloat(JsonPrimitive value) {
        if (value == null || !value.isNumber()) {
            return null;
        }
        try {
            float parsed = value.getAsFloat();
            return (Float.isNaN(parsed) || Float.isInfinite(parsed)) ? null : parsed;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static boolean hasTypedSuffix(String key) {
        return key.endsWith("_long") || key.endsWith("_float");
    }

    private static String stripTypedSuffix(String key) {
        if (key.endsWith("_long")) {
            return stripSuffix(key, "_long");
        }
        if (key.endsWith("_float")) {
            return stripSuffix(key, "_float");
        }
        return key;
    }

    private static String stripSuffix(String key, String suffix) {
        return key.substring(0, key.length() - suffix.length());
    }
}
