package io.github.chiyomeow.chiyogram.core.config;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import io.github.chiyomeow.chiyogram.settings.backup.LegacyConfigPolicies;

/**
 * Step 6B.2 unit tests verifying {@link CustomApiConfig} credential persistence, validation,
 * fail-closed fallback on corrupt stored values, and conflict-free registration regardless of
 * initialization order with {@link LegacyConfigPolicies}.
 */
public class CustomApiConfigTest {

    private ConfigStores.InMemoryConfigStore apiStore;

    @Before
    public void setUp() {
        apiStore = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_LEGACY_API);
        ConfigStores.setFactoryForTesting(name ->
                ConfigStores.STORE_LEGACY_API.equals(name)
                        ? apiStore
                        : new ConfigStores.InMemoryConfigStore(name));
    }

    @After
    public void tearDown() {
        ConfigStores.resetForTesting();
    }

    @Test
    public void registrationIsIdempotentAcrossBothInitOrdersAndEnforcesBackupNever() {
        CustomApiConfig.registerAll();
        LegacyConfigPolicies.registerAll();
        CustomApiConfig.registerAll();

        assertSame(CustomApiConfig.CUSTOM_API,
                ConfigRegistry.findKey(ConfigStores.STORE_LEGACY_API, "custom_api"));
        assertSame(CustomApiConfig.CUSTOM_APP_ID,
                ConfigRegistry.findKey(ConfigStores.STORE_LEGACY_API, "custom_app_id"));
        assertSame(CustomApiConfig.CUSTOM_APP_HASH,
                ConfigRegistry.findKey(ConfigStores.STORE_LEGACY_API, "custom_app_hash"));

        assertEquals(BackupPolicy.NEVER, CustomApiConfig.CUSTOM_API.getBackupPolicy());
        assertEquals(BackupPolicy.NEVER, CustomApiConfig.CUSTOM_APP_ID.getBackupPolicy());
        assertEquals(BackupPolicy.NEVER, CustomApiConfig.CUSTOM_APP_HASH.getBackupPolicy());
    }

    @Test
    public void setCustomApiAndResetRoundTripUsingLegacyPhysicalKeys() {
        String validHash = "0123456789abcdef0123456789abcdef";
        assertEquals(42, CustomApiConfig.currentAppId(42));
        assertEquals("default-hash", CustomApiConfig.currentAppHash("default-hash"));
        assertFalse(CustomApiConfig.isCustomApiEnabled());

        CustomApiConfig.setCustomApi(987654, " " + validHash + " ");
        assertTrue(CustomApiConfig.isCustomApiEnabled());
        assertEquals(CustomApiConfig.API_TYPE_CUSTOM, apiStore.getInt("custom_api", 0));
        assertEquals(987654, apiStore.getInt("custom_app_id", 0));
        assertEquals(validHash, apiStore.getString("custom_app_hash", ""));
        assertEquals(987654, CustomApiConfig.currentAppId(42));
        assertEquals(validHash, CustomApiConfig.currentAppHash("default-hash"));

        CustomApiConfig.resetToDefault();
        assertFalse(CustomApiConfig.isCustomApiEnabled());
        assertEquals(CustomApiConfig.API_TYPE_DEFAULT, apiStore.getInt("custom_api", -1));
        assertEquals(0, apiStore.getInt("custom_app_id", -1));
        assertEquals("", apiStore.getString("custom_app_hash", "nonempty"));
        assertEquals(42, CustomApiConfig.currentAppId(42));
        assertEquals("default-hash", CustomApiConfig.currentAppHash("default-hash"));
    }

    @Test
    public void invalidInputsAreRejectedAndCorruptStoredCredentialsFallBackToDefaults() {
        try {
            CustomApiConfig.setCustomApi(0, "0123456789abcdef0123456789abcdef");
            fail("Expected IllegalArgumentException for zero appId");
        } catch (IllegalArgumentException expected) {
        }
        try {
            CustomApiConfig.setCustomApi(-5, "0123456789abcdef0123456789abcdef");
            fail("Expected IllegalArgumentException for negative appId");
        } catch (IllegalArgumentException expected) {
        }
        try {
            CustomApiConfig.setCustomApi(12345, "too-short");
            fail("Expected IllegalArgumentException for short appHash");
        } catch (IllegalArgumentException expected) {
        }

        // Corrupt stored preference: custom_api=3 but missing hash -> falls back to default safely!
        apiStore.putInt("custom_api", CustomApiConfig.API_TYPE_CUSTOM);
        apiStore.putInt("custom_app_id", 12345);
        apiStore.putString("custom_app_hash", "");
        assertFalse(CustomApiConfig.isCustomApiEnabled());
        assertEquals(99, CustomApiConfig.currentAppId(99));
        assertEquals("fallback-hash", CustomApiConfig.currentAppHash("fallback-hash"));
    }
}
