package io.github.chiyomeow.chiyogram.settings.backup;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;

import io.github.chiyomeow.chiyogram.core.config.BackupPolicy;
import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigValueType;
import io.github.chiyomeow.chiyogram.core.network.NetworkConfig;
import io.github.chiyomeow.chiyogram.features.appearance.AppearanceConfig;
import io.github.chiyomeow.chiyogram.features.bookmarks.BookmarkConfig;
import io.github.chiyomeow.chiyogram.features.experimental.ExperimentalConfig;
import io.github.chiyomeow.chiyogram.features.general.GeneralConfig;
import io.github.chiyomeow.chiyogram.features.llm.LlmConfig;
import io.github.chiyomeow.chiyogram.features.llm.LlmUrlNormalizer;
import io.github.chiyomeow.chiyogram.features.media.transcribe.TranscribeConfig;
import io.github.chiyomeow.chiyogram.features.privacy.exclusions.SaveDeletedPreferences;
import io.github.chiyomeow.chiyogram.features.privacy.ghostmode.GhostConfig;
import io.github.chiyomeow.chiyogram.features.translator.TranslationLocaleUtils;
import io.github.chiyomeow.chiyogram.settings.backup.telegram.TelegramBackupSchema;

/**
 * Pure-Java stateless codec for settings backup export and import filtering.
 *
 * <p>Separated from Android {@code SettingsBackupHelper} so backup serialization, key filtering,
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

        exportStore(STORE_USER_CONFIG, storeReader.apply(STORE_USER_CONFIG), configJson,
                key -> TelegramBackupSchema.isExportableKey(STORE_USER_CONFIG, key, isCloud),
                deviceSpecificPushKeys, false);
        exportStore(STORE_MAIN_CONFIG, storeReader.apply(STORE_MAIN_CONFIG), configJson,
                key -> TelegramBackupSchema.isExportableKey(STORE_MAIN_CONFIG, key, isCloud),
                deviceSpecificPushKeys, false);
        if (!isCloud) {
            exportStore(STORE_THEME_CONFIG, storeReader.apply(STORE_THEME_CONFIG), configJson,
                    key -> TelegramBackupSchema.isExportableKey(STORE_THEME_CONFIG, key, false),
                    deviceSpecificPushKeys, false);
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
        boolean customUrlInvalidInSource = false;
        boolean transcribeOpenAiUrlInvalidInSource = false;
        if (STORE_NEKO_CONFIG.equals(storeName) && entries != null) {
            if (entries.containsKey(LlmConfig.KEY_LLM_API_URL)) {
                Object rawSourceUrl = entries.get(LlmConfig.KEY_LLM_API_URL);
                if (rawSourceUrl != null) {
                    if (!(rawSourceUrl instanceof String)) {
                        customUrlInvalidInSource = true;
                    } else if (LlmUrlNormalizer.sanitizeForBackupExport((String) rawSourceUrl) == null) {
                        customUrlInvalidInSource = true;
                    }
                }
            }
            if (entries.containsKey(TranscribeConfig.KEY_OPENAI_API_BASE)) {
                Object rawTranscribeUrl = entries.get(TranscribeConfig.KEY_OPENAI_API_BASE);
                if (rawTranscribeUrl != null) {
                    if (!(rawTranscribeUrl instanceof String)) {
                        transcribeOpenAiUrlInvalidInSource = true;
                    } else if (LlmUrlNormalizer.sanitizeForBackupExport((String) rawTranscribeUrl) == null) {
                        transcribeOpenAiUrlInvalidInSource = true;
                    }
                }
            }
        }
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
                if (STORE_NEKO_CONFIG.equals(storeName)
                        && (BookmarkConfig.matchesBookmarkKey(key, BookmarkConfig.LEGACY_KEY_PREFIX, true)
                        || BookmarkConfig.matchesBookmarkKey(key, BookmarkConfig.ORPHANED_LEGACY_KEY_PREFIX, true))) {
                    // Slot-indexed v1 and orphaned bookmark keys lack verifiable account ownership across devices/reinstalls.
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
                Object valueToExport = value;
                if (STORE_NEKO_CONFIG.equals(storeName) && LlmConfig.KEY_LLM_API_URL.equals(key)) {
                    if (customUrlInvalidInSource) {
                        continue;
                    }
                    valueToExport = LlmUrlNormalizer.sanitizeForBackupExport((String) value);
                } else if (STORE_NEKO_CONFIG.equals(storeName)
                        && LlmConfig.KEY_LLM_API_KEY.equals(key)
                        && customUrlInvalidInSource) {
                    // Never export a custom API key whose paired custom URL is invalid or corrupted.
                    continue;
                } else if (STORE_NEKO_CONFIG.equals(storeName) && TranscribeConfig.KEY_OPENAI_API_BASE.equals(key)) {
                    if (transcribeOpenAiUrlInvalidInSource) {
                        continue;
                    }
                    valueToExport = LlmUrlNormalizer.sanitizeForBackupExport((String) value);
                } else if (STORE_NEKO_CONFIG.equals(storeName)
                        && TranscribeConfig.KEY_OPENAI_API_KEY.equals(key)
                        && transcribeOpenAiUrlInvalidInSource) {
                    // Never export a transcribe OpenAI API key whose paired endpoint URL is invalid or corrupted.
                    continue;
                }
                String outKey = key;
                if (valueToExport instanceof Long) {
                    outKey = key + "_long";
                } else if (valueToExport instanceof Float) {
                    outKey = key + "_float";
                }
                putJsonValue(jsonConfig, outKey, valueToExport);
            }
        }
        // When explicitly exporting a non-empty custom LlmApiKey and the source endpoint is valid/unset,
        // include explicit LlmApiUrl="" so the endpoint+credential pair stays self-describing without
        // ever converting an invalid/corrupted custom URL into the default endpoint.
        if (STORE_NEKO_CONFIG.equals(storeName)
                && includeApiKeys
                && !customUrlInvalidInSource
                && jsonConfig.has(LlmConfig.KEY_LLM_API_KEY)
                && jsonConfig.get(LlmConfig.KEY_LLM_API_KEY).isJsonPrimitive()
                && !jsonConfig.get(LlmConfig.KEY_LLM_API_KEY).getAsString().trim().isEmpty()
                && !jsonConfig.has(LlmConfig.KEY_LLM_API_URL)) {
            jsonConfig.addProperty(LlmConfig.KEY_LLM_API_URL, "");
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
            Map<String, Object> retiredNekoValues = STORE_NEKO_CONFIG.equals(spName)
                    ? new LinkedHashMap<>()
                    : null;
            for (Map.Entry<String, JsonElement> config : element.getValue().getAsJsonObject().entrySet()) {
                String key = config.getKey();
                if (config.getValue() == null || !config.getValue().isJsonPrimitive()) {
                    continue;
                }
                JsonPrimitive value = config.getValue().getAsJsonPrimitive();
                String actualKey = stripTypedSuffix(key);
                if (STORE_NEKO_CONFIG.equals(spName)
                        && deviceSpecificPushKeys != null
                        && (deviceSpecificPushKeys.contains(key) || deviceSpecificPushKeys.contains(actualKey))) {
                    continue;
                }
                if (STORE_NEKO_CONFIG.equals(spName)
                        && (BookmarkConfig.matchesBookmarkKey(actualKey, BookmarkConfig.LEGACY_KEY_PREFIX, true)
                        || BookmarkConfig.matchesBookmarkKey(actualKey, BookmarkConfig.ORPHANED_LEGACY_KEY_PREFIX, true))) {
                    // Never import slot-indexed v1 or orphaned bookmarks blindly into active storage: doing so
                    // would auto-migrate them to whichever account happens to occupy that slot.
                    continue;
                }
                if (STORE_NEKO_CONFIG.equals(spName) && retiredNekoValues != null) {
                    ConfigValueType retiredType = RetiredBackupKeyMigrations.findRetiredNekoKeyType(actualKey);
                    if (retiredType != null) {
                        Object decodedRetired = decodeTypedValue(key, value, retiredType);
                        if (decodedRetired != null) {
                            retiredNekoValues.put(actualKey, decodedRetired);
                        }
                        continue;
                    }
                }
                ConfigKey<?> registeredKey = ConfigRegistry.findKey(spName, actualKey);
                ConfigRegistry.DynamicKeyRule dynamicRule = registeredKey == null
                        ? ConfigRegistry.findDynamicRule(spName, actualKey)
                        : null;
                BackupPolicy declaredPolicy = registeredKey != null
                        ? registeredKey.getBackupPolicy()
                        : (dynamicRule != null ? dynamicRule.backupPolicy : null);
                if (declaredPolicy == BackupPolicy.DEVICE_ONLY || declaredPolicy == BackupPolicy.NEVER) {
                    continue;
                }
                if (STORE_NEKO_CONFIG.equals(spName)) {
                    Object decodedValue;
                    if (registeredKey != null) {
                        decodedValue = decodeTypedValue(key, value, registeredKey.getValueType());
                        if (decodedValue == null || !registeredKey.isValidRawObject(decodedValue)) {
                            continue;
                        }
                    } else if (dynamicRule != null) {
                        decodedValue = decodeTypedValue(key, value, dynamicRule.valueType);
                        if (decodedValue == null || !dynamicRule.isValidRawObject(decodedValue)) {
                            continue;
                        }
                    } else if (isValidPerChatTranslateLangKey(key)) {
                        decodedValue = decodeTypedValue(key, value, ConfigValueType.STRING);
                        if (!(decodedValue instanceof String)
                                || !TranslationLocaleUtils.isValidOptionalLanguageCode((String) decodedValue)) {
                            continue;
                        }
                    } else {
                        Integer type = configTypes != null ? configTypes.get(actualKey) : null;
                        if (type == null || !isCompatibleConfigValue(key, value, type, pushServiceTypeKey)) {
                            continue;
                        }
                        decodedValue = decodePrimitiveValue(key, value);
                        if (decodedValue == null) {
                            continue;
                        }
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
            if (STORE_NEKO_CONFIG.equals(spName)) {
                if (retiredNekoValues != null && !retiredNekoValues.isEmpty()) {
                    RetiredBackupKeyMigrations.applyToDecodedNeko(storeValues, retiredNekoValues);
                }
                SaveDeletedPreferences.sanitizeMigratedLinksInDecodedStore(storeValues);
            }
            decodedByStore.put(spName, storeValues);
        }

        return decodedByStore;
    }

    public static final class ImportPlan {
        public final Map<String, Map<String, Object>> decodedByStore;
        public final Map<String, Set<String>> keysToRemoveByStore;
        public final boolean customLlmKeyCleared;
        public final boolean unpairedCustomLlmKeySkipped;
        public final boolean transcribeOpenAiKeyCleared;
        public final boolean unpairedTranscribeOpenAiKeySkipped;
        public final boolean ambiguousLegacyBookmarksSkipped;
        public final int skippedLegacyBookmarkCount;

        public ImportPlan(
                Map<String, Map<String, Object>> decodedByStore,
                Map<String, Set<String>> keysToRemoveByStore,
                boolean customLlmKeyCleared,
                boolean unpairedCustomLlmKeySkipped
        ) {
            this(decodedByStore, keysToRemoveByStore, customLlmKeyCleared, unpairedCustomLlmKeySkipped, false, false, 0);
        }

        public ImportPlan(
                Map<String, Map<String, Object>> decodedByStore,
                Map<String, Set<String>> keysToRemoveByStore,
                boolean customLlmKeyCleared,
                boolean unpairedCustomLlmKeySkipped,
                boolean transcribeOpenAiKeyCleared,
                boolean unpairedTranscribeOpenAiKeySkipped
        ) {
            this(decodedByStore, keysToRemoveByStore, customLlmKeyCleared, unpairedCustomLlmKeySkipped,
                    transcribeOpenAiKeyCleared, unpairedTranscribeOpenAiKeySkipped, 0);
        }

        public ImportPlan(
                Map<String, Map<String, Object>> decodedByStore,
                Map<String, Set<String>> keysToRemoveByStore,
                boolean customLlmKeyCleared,
                boolean unpairedCustomLlmKeySkipped,
                boolean transcribeOpenAiKeyCleared,
                boolean unpairedTranscribeOpenAiKeySkipped,
                int skippedLegacyBookmarkCount
        ) {
            this.decodedByStore = decodedByStore;
            this.keysToRemoveByStore = keysToRemoveByStore;
            this.customLlmKeyCleared = customLlmKeyCleared;
            this.unpairedCustomLlmKeySkipped = unpairedCustomLlmKeySkipped;
            this.transcribeOpenAiKeyCleared = transcribeOpenAiKeyCleared;
            this.unpairedTranscribeOpenAiKeySkipped = unpairedTranscribeOpenAiKeySkipped;
            this.skippedLegacyBookmarkCount = Math.max(0, skippedLegacyBookmarkCount);
            this.ambiguousLegacyBookmarksSkipped = this.skippedLegacyBookmarkCount > 0;
        }
    }

    /**
     * Builds a complete, bidirectional-safe import plan pairing endpoint URLs and API keys for
     * both custom LLM ({@code LlmApiUrl}/{@code LlmApiKey}) and OpenAI-compatible voice
     * transcription ({@code TranscribeProviderOpenAiApiBase}/{@code TranscribeProviderOpenAiApiKey}).
     */
    public static ImportPlan planImport(
            JsonObject configJson,
            Map<String, Integer> configTypes,
            Set<String> deviceSpecificPushKeys,
            String pushServiceTypeKey,
            Function<String, Map<String, ?>> existingStoreReader
    ) {
        Map<String, Map<String, Object>> decodedByStore = decodeImport(
                configJson, configTypes, deviceSpecificPushKeys, pushServiceTypeKey);
        Map<String, Object> importedNeko = decodedByStore.get(STORE_NEKO_CONFIG);
        Map<String, ?> existingNeko = existingStoreReader != null
                ? existingStoreReader.apply(STORE_NEKO_CONFIG)
                : null;
        Object rawExistingUrl = existingNeko != null ? existingNeko.get(LlmConfig.KEY_LLM_API_URL) : null;
        boolean existingUrlCorrupted = rawExistingUrl != null && !(rawExistingUrl instanceof String);
        String existingUrl = rawExistingUrl instanceof String ? (String) rawExistingUrl : "";

        Object rawExistingTranscribeUrl = existingNeko != null
                ? existingNeko.get(TranscribeConfig.KEY_OPENAI_API_BASE)
                : null;
        boolean existingTranscribeUrlCorrupted =
                rawExistingTranscribeUrl != null && !(rawExistingTranscribeUrl instanceof String);
        String existingTranscribeUrl =
                rawExistingTranscribeUrl instanceof String ? (String) rawExistingTranscribeUrl : "";

        boolean rawBackupDeclaredUrl = false;
        boolean rawBackupDeclaredTranscribeUrl = false;
        int skippedLegacyBookmarkCount = 0;
        if (configJson != null
                && configJson.has(STORE_NEKO_CONFIG)
                && configJson.get(STORE_NEKO_CONFIG).isJsonObject()) {
            JsonObject rawNekoObj = configJson.getAsJsonObject(STORE_NEKO_CONFIG);
            rawBackupDeclaredUrl = rawNekoObj.has(LlmConfig.KEY_LLM_API_URL);
            rawBackupDeclaredTranscribeUrl = rawNekoObj.has(TranscribeConfig.KEY_OPENAI_API_BASE);
            for (Map.Entry<String, JsonElement> entry : rawNekoObj.entrySet()) {
                String rawKey = entry.getKey();
                JsonElement rawVal = entry.getValue();
                if (BookmarkConfig.matchesBookmarkKey(rawKey, BookmarkConfig.LEGACY_KEY_PREFIX, true)
                        && rawVal != null
                        && rawVal.isJsonPrimitive()
                        && rawVal.getAsJsonPrimitive().isString()
                        && !rawVal.getAsString().trim().isEmpty()) {
                    skippedLegacyBookmarkCount++;
                }
            }
        }

        boolean unpairedCustomLlmKeySkipped = false;
        if (importedNeko != null && importedNeko.containsKey(LlmConfig.KEY_LLM_API_KEY)) {
            Object rawImportedKey = importedNeko.get(LlmConfig.KEY_LLM_API_KEY);
            boolean importedKeyNonEmpty = rawImportedKey instanceof String
                    && !((String) rawImportedKey).trim().isEmpty();
            boolean backupHasValidUrl = importedNeko.containsKey(LlmConfig.KEY_LLM_API_URL);
            boolean backupHadInvalidUrl = rawBackupDeclaredUrl && !backupHasValidUrl;
            if (importedKeyNonEmpty && ((existingUrlCorrupted && !backupHasValidUrl)
                    || LlmConfig.shouldSkipUnpairedCustomApiKeyOnRestore(
                            existingUrl, backupHasValidUrl, backupHadInvalidUrl))) {
                importedNeko.remove(LlmConfig.KEY_LLM_API_KEY);
                unpairedCustomLlmKeySkipped = true;
            }
        }

        boolean unpairedTranscribeOpenAiKeySkipped = false;
        if (importedNeko != null && importedNeko.containsKey(TranscribeConfig.KEY_OPENAI_API_KEY)) {
            Object rawImportedKey = importedNeko.get(TranscribeConfig.KEY_OPENAI_API_KEY);
            boolean importedKeyNonEmpty = rawImportedKey instanceof String
                    && !((String) rawImportedKey).trim().isEmpty();
            boolean backupHasValidUrl = importedNeko.containsKey(TranscribeConfig.KEY_OPENAI_API_BASE);
            boolean backupHadInvalidUrl = rawBackupDeclaredTranscribeUrl && !backupHasValidUrl;
            if (importedKeyNonEmpty && ((existingTranscribeUrlCorrupted && !backupHasValidUrl)
                    || TranscribeConfig.shouldSkipUnpairedOpenAiApiKeyOnRestore(
                            existingTranscribeUrl, backupHasValidUrl, backupHadInvalidUrl))) {
                importedNeko.remove(TranscribeConfig.KEY_OPENAI_API_KEY);
                unpairedTranscribeOpenAiKeySkipped = true;
            }
        }

        if (importedNeko != null) {
            AppearanceConfig.reconcileImportedPreferences(importedNeko, existingNeko);
            GeneralConfig.reconcileImportedPreferences(importedNeko, existingNeko);
            ExperimentalConfig.reconcileImportedPreferences(importedNeko, existingNeko);
            NetworkConfig.reconcileImportedPreferences(importedNeko, existingNeko);
            GhostConfig.reconcileImportedPreferences(importedNeko, existingNeko);
        }

        Map<String, Set<String>> removals = computeKeysToRemoveOnImport(decodedByStore, existingStoreReader);
        Set<String> nekoRemovals = removals.get(STORE_NEKO_CONFIG);
        boolean customLlmKeyCleared = nekoRemovals != null && nekoRemovals.contains(LlmConfig.KEY_LLM_API_KEY);
        boolean transcribeOpenAiKeyCleared = nekoRemovals != null
                && nekoRemovals.contains(TranscribeConfig.KEY_OPENAI_API_KEY);

        return new ImportPlan(
                decodedByStore,
                removals,
                customLlmKeyCleared,
                unpairedCustomLlmKeySkipped,
                transcribeOpenAiKeyCleared,
                unpairedTranscribeOpenAiKeySkipped,
                skippedLegacyBookmarkCount
        );
    }

    /**
     * Computes pre-existing local keys that must be removed when applying {@code decodedByStore}
     * on top of the device's current preferences.
     *
     * <p>Specifically prevents credential exfiltration when a backup changes {@code LlmApiUrl}
     * or {@code TranscribeProviderOpenAiApiBase} without explicitly carrying its paired API key.
     */
    public static Map<String, Set<String>> computeKeysToRemoveOnImport(
            Map<String, Map<String, Object>> decodedByStore,
            Function<String, Map<String, ?>> existingStoreReader
    ) {
        Map<String, Set<String>> removals = new LinkedHashMap<>();
        if (decodedByStore == null) {
            return removals;
        }
        Map<String, Object> importedNeko = decodedByStore.get(STORE_NEKO_CONFIG);
        if (importedNeko == null) {
            return removals;
        }
        Map<String, ?> existingNeko = existingStoreReader != null
                ? existingStoreReader.apply(STORE_NEKO_CONFIG)
                : null;
        Set<String> nekoRemovals = new LinkedHashSet<>();

        if (importedNeko.containsKey(LlmConfig.KEY_LLM_API_URL)) {
            Object rawImportedUrl = importedNeko.get(LlmConfig.KEY_LLM_API_URL);
            if (rawImportedUrl instanceof String) {
                boolean importedKeyPresent = importedNeko.containsKey(LlmConfig.KEY_LLM_API_KEY);
                Object rawExistingUrl = existingNeko != null ? existingNeko.get(LlmConfig.KEY_LLM_API_URL) : null;
                boolean existingUrlCorrupted = rawExistingUrl != null && !(rawExistingUrl instanceof String);
                String existingUrl = rawExistingUrl instanceof String ? (String) rawExistingUrl : "";
                if ((existingUrlCorrupted && !importedKeyPresent)
                        || LlmConfig.shouldClearLocalCustomApiKeyOnRestore(
                                existingUrl, (String) rawImportedUrl, importedKeyPresent)) {
                    nekoRemovals.add(LlmConfig.KEY_LLM_API_KEY);
                }
            }
        }

        if (importedNeko.containsKey(TranscribeConfig.KEY_OPENAI_API_BASE)) {
            Object rawImportedUrl = importedNeko.get(TranscribeConfig.KEY_OPENAI_API_BASE);
            if (rawImportedUrl instanceof String) {
                boolean importedKeyPresent = importedNeko.containsKey(TranscribeConfig.KEY_OPENAI_API_KEY);
                Object rawExistingUrl = existingNeko != null
                        ? existingNeko.get(TranscribeConfig.KEY_OPENAI_API_BASE)
                        : null;
                boolean existingUrlCorrupted = rawExistingUrl != null && !(rawExistingUrl instanceof String);
                String existingUrl = rawExistingUrl instanceof String ? (String) rawExistingUrl : "";
                if ((existingUrlCorrupted && !importedKeyPresent)
                        || TranscribeConfig.shouldClearLocalOpenAiApiKeyOnRestore(
                                existingUrl, (String) rawImportedUrl, importedKeyPresent)) {
                    nekoRemovals.add(TranscribeConfig.KEY_OPENAI_API_KEY);
                }
            }
        }

        if (!nekoRemovals.isEmpty()) {
            removals.put(STORE_NEKO_CONFIG, nekoRemovals);
        }
        return removals;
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
