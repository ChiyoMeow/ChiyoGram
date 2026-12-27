package io.github.chiyomeow.chiyogram.core.config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

public class ConfigFrameworkTest {

    @Before
    public void setUp() {
        ConfigStores.setFactoryForTesting(ConfigStores.InMemoryConfigStore::new);
        ConfigRegistry.clearForTesting();
    }

    @After
    public void tearDown() {
        ConfigRegistry.clearForTesting();
        ConfigStores.resetForTesting();
    }

    @Test
    public void typedKeysReadWriteValidateAndResetAcrossMultipleStores() {
        ConfigKey.BooleanKey boolKey = ConfigRegistry.register(ConfigKey.booleanKey(
                ConfigStores.STORE_MAIN, "showSeconds", false, BackupPolicy.NORMAL, ConfigScope.GLOBAL));
        ConfigKey.IntKey intKey = ConfigRegistry.register(ConfigKey.intKey(
                ConfigStores.STORE_MAIN, "AutoUpdateChannel", 0, BackupPolicy.NORMAL, ConfigScope.GLOBAL,
                v -> v >= 0 && v <= 2));
        ConfigKey.LongKey longKey = ConfigRegistry.register(ConfigKey.longKey(
                ConfigStores.STORE_UPDATER, "last_check_time", 0L, BackupPolicy.DEVICE_ONLY, ConfigScope.DEVICE,
                v -> v >= 0L));
        ConfigKey.FloatKey floatKey = ConfigRegistry.register(ConfigKey.floatKey(
                ConfigStores.STORE_MAIN, "avatarRadius", 16.0f, BackupPolicy.NORMAL, ConfigScope.GLOBAL,
                v -> v >= 0f && v <= 32f));
        ConfigKey.StringKey apiKey = ConfigRegistry.register(ConfigKey.stringKey(
                ConfigStores.STORE_LEGACY_API, "custom_app_hash", "", BackupPolicy.NEVER, ConfigScope.DEVICE,
                null));

        assertFalse(boolKey.get());
        assertTrue(boolKey.toggle());
        assertTrue(boolKey.get());
        boolKey.reset();
        assertFalse(boolKey.get());

        assertEquals(Integer.valueOf(0), intKey.get());
        intKey.set(2);
        assertEquals(Integer.valueOf(2), intKey.get());
        try {
            intKey.set(99);
            fail("Expected invalid int value to throw IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
        }
        // Corrupted persisted value falls back to default.
        ConfigStores.main().putInt("AutoUpdateChannel", 42);
        assertEquals(Integer.valueOf(0), intKey.get());

        longKey.set(1735200000000L);
        assertEquals(Long.valueOf(1735200000000L), longKey.get());
        assertFalse(ConfigStores.main().contains("last_check_time"));

        floatKey.set(12.5f);
        assertEquals(12.5f, floatKey.get(), 0.0001f);

        apiKey.set("secret-hash");
        assertEquals("secret-hash", apiKey.get());
        assertFalse(ConfigStores.main().contains("custom_app_hash"));
        assertTrue(ConfigStores.legacyApi().contains("custom_app_hash"));
    }

    @Test
    public void registryEnforcesBackupPoliciesStoreAllowlistAndConflictDetection() {
        ConfigRegistry.register(ConfigKey.booleanKey(
                ConfigStores.STORE_MAIN, "normalPref", false, BackupPolicy.NORMAL, ConfigScope.GLOBAL));
        ConfigRegistry.register(ConfigKey.stringKey(
                ConfigStores.STORE_MAIN, "llmApiKey", "", BackupPolicy.EXPLICIT_OPT_IN, ConfigScope.GLOBAL, null));
        ConfigRegistry.register(ConfigKey.stringKey(
                ConfigStores.STORE_MAIN, "pushEndpoint", "", BackupPolicy.DEVICE_ONLY, ConfigScope.DEVICE, null));
        ConfigRegistry.register(ConfigKey.stringKey(
                ConfigStores.STORE_MAIN, "passcodeSecret", "", BackupPolicy.NEVER, ConfigScope.DEVICE, null));

        assertEquals(BackupPolicy.NORMAL, ConfigRegistry.findBackupPolicy(ConfigStores.STORE_MAIN, "normalPref"));
        assertEquals(BackupPolicy.EXPLICIT_OPT_IN, ConfigRegistry.findBackupPolicy(ConfigStores.STORE_MAIN, "llmApiKey"));
        assertEquals(BackupPolicy.DEVICE_ONLY, ConfigRegistry.findBackupPolicy(ConfigStores.STORE_MAIN, "pushEndpoint"));
        assertEquals(BackupPolicy.NEVER, ConfigRegistry.findBackupPolicy(ConfigStores.STORE_MAIN, "passcodeSecret"));
        assertNull(ConfigRegistry.findBackupPolicy(ConfigStores.STORE_MAIN, "unregistered"));

        Map<String, Integer> restorable = ConfigRegistry.getRestorableTypesForStore(ConfigStores.STORE_MAIN);
        assertTrue(restorable.containsKey("normalPref"));
        assertTrue(restorable.containsKey("llmApiKey"));
        assertFalse(restorable.containsKey("pushEndpoint"));
        assertFalse(restorable.containsKey("passcodeSecret"));

        // Store import allowlist
        assertTrue(ConfigRegistry.isStoreAllowedForBackupImport(ConfigStores.STORE_MAIN));
        assertTrue(ConfigRegistry.isStoreAllowedForBackupImport(ConfigStores.STORE_TG_MAIN));
        assertTrue(ConfigRegistry.isStoreAllowedForBackupImport(ConfigStores.STORE_TG_USER));
        assertTrue(ConfigRegistry.isStoreAllowedForBackupImport(ConfigStores.STORE_TG_THEME));
        assertFalse(ConfigRegistry.isStoreAllowedForBackupImport(ConfigStores.STORE_LEGACY_API));
        assertFalse(ConfigRegistry.isStoreAllowedForBackupImport(ConfigStores.STORE_UPDATER));
        assertFalse(ConfigRegistry.isStoreAllowedForBackupImport("arbitrary_prefs"));

        // Conflicting duplicate registration throws
        try {
            ConfigRegistry.register(ConfigKey.intKey(
                    ConfigStores.STORE_MAIN, "normalPref", 1, BackupPolicy.NEVER, ConfigScope.GLOBAL, null));
            fail("Expected conflicting ConfigKey registration to throw IllegalStateException");
        } catch (IllegalStateException expected) {
        }
    }

    @Test
    public void configMigrationRunsOrderedStepsOnceAndRemainsIdempotent() {
        ConfigStore store = ConfigStores.main();
        AtomicInteger runs = new AtomicInteger();

        ConfigMigration.Step step2 = new ConfigMigration.Step(2, "step2", () -> {
            assertEquals("v1", store.getString("marker", null));
            store.putString("marker", "v2");
            runs.incrementAndGet();
        });
        ConfigMigration.Step step1 = new ConfigMigration.Step(1, "step1", () -> {
            store.putString("marker", "v1");
            runs.incrementAndGet();
        });

        int firstRun = ConfigMigration.runPending(store, Arrays.asList(step2, step1));
        assertEquals(2, firstRun);
        assertEquals(2, runs.get());
        assertEquals("v2", store.getString("marker", null));
        assertEquals(2, store.getInt(ConfigMigration.SCHEMA_VERSION_KEY, 0));

        // Re-running must be a no-op.
        int secondRun = ConfigMigration.runPending(store, Arrays.asList(step1, step2));
        assertEquals(0, secondRun);
        assertEquals(2, runs.get());
        assertNotNull(store.getString("marker", null));
    }

    @Test
    public void registryAllowsSameInstanceReregistrationButRejectsDistinctDuplicateKeys() {
        ConfigKey.IntKey original = ConfigKey.intKey(
                ConfigStores.STORE_MAIN, "AutoUpdateChannel", 0, BackupPolicy.NORMAL, ConfigScope.GLOBAL,
                v -> v >= 0 && v <= 2);
        assertSame(original, ConfigRegistry.register(original));
        assertSame(original, ConfigRegistry.register(original));

        // Distinct instance with identical metadata (even differing validator) must throw.
        ConfigKey.IntKey distinctDuplicate = ConfigKey.intKey(
                ConfigStores.STORE_MAIN, "AutoUpdateChannel", 0, BackupPolicy.NORMAL, ConfigScope.GLOBAL,
                v -> v >= 0 && v <= 99);
        try {
            ConfigRegistry.register(distinctDuplicate);
            fail("Expected duplicate distinct ConfigKey registration to throw IllegalStateException");
        } catch (IllegalStateException expected) {
        }

        // DynamicKeyRule follows the same identity invariant.
        ConfigRegistry.DynamicKeyRule rule = new ConfigRegistry.DynamicKeyRule(
                ConfigStores.STORE_MAIN, "perChatLang", k -> k.startsWith("translateInputLang_"),
                ConfigValueType.STRING, BackupPolicy.NORMAL, ConfigScope.USER_DIALOG);
        assertSame(rule, ConfigRegistry.registerDynamicRule(rule));
        assertSame(rule, ConfigRegistry.registerDynamicRule(rule));

        ConfigRegistry.DynamicKeyRule duplicateRule = new ConfigRegistry.DynamicKeyRule(
                ConfigStores.STORE_MAIN, "perChatLang", k -> k.startsWith("other_"),
                ConfigValueType.STRING, BackupPolicy.NORMAL, ConfigScope.USER_DIALOG);
        try {
            ConfigRegistry.registerDynamicRule(duplicateRule);
            fail("Expected duplicate distinct DynamicKeyRule registration to throw IllegalStateException");
        } catch (IllegalStateException expected) {
        }
    }

    @Test
    public void configMigrationRejectsDuplicateTargetVersionsWithoutRunningAnyStep() {
        ConfigStore store = ConfigStores.main();
        AtomicInteger runs = new AtomicInteger();

        ConfigMigration.Step appearance = new ConfigMigration.Step(1, "migrateAppearance", runs::incrementAndGet);
        ConfigMigration.Step privacy = new ConfigMigration.Step(1, "migratePrivacy", runs::incrementAndGet);
        ConfigMigration.Step later = new ConfigMigration.Step(2, "migrateLater", runs::incrementAndGet);

        try {
            ConfigMigration.runPending(store, Arrays.asList(appearance, privacy, later));
            fail("Expected duplicate targetVersion to throw IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
        }

        assertEquals("No step may run when duplicate targetVersion is detected", 0, runs.get());
        assertEquals(0, store.getInt(ConfigMigration.SCHEMA_VERSION_KEY, 0));
    }
}
