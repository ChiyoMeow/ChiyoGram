package io.github.chiyomeow.chiyogram.features.messages;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.Collections;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.settings.backup.SettingsBackupCodec;

public class LocalNameRepositoryTest {

    private ConfigStores.InMemoryConfigStore mainStore;

    @Before
    public void setUp() {
        mainStore = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAIN);
        ConfigStores.setFactoryForTesting(name -> ConfigStores.STORE_MAIN.equals(name)
                ? mainStore
                : new ConfigStores.InMemoryConfigStore(name));
        LocalNameConfig.registerAll();
        LocalNameRepository.setCacheInvalidationHookForTesting(null);
    }

    @After
    public void tearDown() {
        LocalNameRepository.setCacheInvalidationHookForTesting(null);
        ConfigStores.resetForTesting();
    }

    @Test
    public void positiveChatIdAndUserIdOverridesCrudAndClearAllWork() {
        long positiveChatId = 1892345678L;
        long userId = 777000L;

        LocalNameRepository.setChatNameOverride(positiveChatId, "Local Group Alias");
        LocalNameRepository.setUserNameOverride(userId, "Local Contact Alias");
        mainStore.putString("unrelatedKey", "keep-me");

        assertEquals("Local Group Alias", LocalNameRepository.getChatNameOverride(positiveChatId));
        assertEquals("Local Contact Alias", LocalNameRepository.getUserNameOverride(userId));

        LocalNameRepository.clearUserNameOverride(userId);
        assertNull(LocalNameRepository.getUserNameOverride(userId));
        assertEquals("Local Group Alias", LocalNameRepository.getChatNameOverride(positiveChatId));

        AtomicInteger invalidations = new AtomicInteger(0);
        LocalNameRepository.setCacheInvalidationHookForTesting(invalidations::incrementAndGet);
        LocalNameRepository.clearAllLocalNameOverrides();

        assertNull(LocalNameRepository.getChatNameOverride(positiveChatId));
        assertEquals("keep-me", mainStore.getString("unrelatedKey", null));
        assertEquals(1, invalidations.get());
    }

    @Test
    public void positiveChatIdAndSignedIdsRoundTripThroughBackupCodec() {
        LocalNameRepository.setChatNameOverride(1892345678L, "Real Positive Chat");
        LocalNameRepository.setChatNameOverride(-1001892345678L, "Signed Channel");
        LocalNameRepository.setUserNameOverride(42L, "User Alias");
        mainStore.putString("chatNameOverride_not_a_number", "Invalid");

        String json = SettingsBackupCodec.exportSettingsToJson(
                s -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(s) ? mainStore.getAll() : Collections.emptyMap(),
                Collections.emptySet(),
                false,
                0,
                false
        );
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        Map<String, Map<String, Object>> decoded = SettingsBackupCodec.decodeImport(
                root,
                Collections.emptyMap(),
                Collections.emptySet(),
                null
        );
        Map<String, Object> neko = decoded.get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertNotNull(neko);
        assertEquals("Real Positive Chat", neko.get("chatNameOverride_1892345678"));
        assertEquals("Signed Channel", neko.get("chatNameOverride_-1001892345678"));
        assertEquals("User Alias", neko.get("userNameOverride_42"));
        assertFalse(neko.containsKey("chatNameOverride_not_a_number"));
    }

    @Test
    public void invalidateCachesTriggersHookForRestoreRefresh() {
        AtomicInteger calls = new AtomicInteger(0);
        LocalNameRepository.setCacheInvalidationHookForTesting(calls::incrementAndGet);
        LocalNameRepository.invalidateCaches();
        assertTrue(calls.get() == 1);
    }
}
