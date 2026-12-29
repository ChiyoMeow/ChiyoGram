package io.github.chiyomeow.chiyogram.features.messages.menus;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.features.bookmarks.BookmarkConfig;
import io.github.chiyomeow.chiyogram.settings.backup.LegacyConfigPolicies;
import io.github.chiyomeow.chiyogram.settings.backup.SettingsBackupCodec;

/**
 * Unit tests for Step 05 of Phase 5C.1: 47 menu visibility keys in {@link ChatMenuConfig} and
 * the 4 grouped menu definitions in {@link ChatMenuDefinitions}.
 */
public class ChatMenuConfigTest {

    private ConfigStores.InMemoryConfigStore mainStore;

    @Before
    public void setUp() {
        Map<String, ConfigStores.InMemoryConfigStore> stores = new HashMap<>();
        mainStore = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAIN);
        stores.put(ConfigStores.STORE_MAIN, mainStore);
        ConfigStores.setFactoryForTesting(name ->
                stores.computeIfAbsent(name, ConfigStores.InMemoryConfigStore::new));
        ChatMenuConfig.registerAll();
        BookmarkConfig.registerAll();
        LegacyConfigPolicies.registerAll();
    }

    @After
    public void tearDown() {
        ConfigStores.resetForTesting();
    }

    @Test
    public void all47MenuKeysAreRegisteredAndGroupedAcrossFourEntries() {
        assertEquals(13, ChatMenuConfig.CHAT_MENU_KEYS.size());
        assertEquals(23, ChatMenuConfig.MESSAGE_MENU_KEYS.size());
        assertEquals(6, ChatMenuConfig.MEDIA_VIEWER_MENU_KEYS.size());
        assertEquals(5, ChatMenuConfig.ACTION_BAR_BUTTON_KEYS.size());
        assertEquals(47, ChatMenuConfig.ALL_KEYS.size());

        for (ConfigKey<?> key : ChatMenuConfig.ALL_KEYS) {
            assertNotNull("Unregistered menu key: " + key.getKey(),
                    ConfigRegistry.findKey(ConfigStores.STORE_MAIN, key.getKey()));
        }

        // Bookmark toggle stays owned by BookmarkConfig, not duplicated into ChatMenuConfig.
        assertFalse(ChatMenuConfig.ALL_KEYS.contains(BookmarkConfig.SHOW_ADD_TO_BOOKMARK));
        assertNotNull(ConfigRegistry.findKey(ConfigStores.STORE_MAIN, BookmarkConfig.KEY_SHOW_ADD_TO_BOOKMARK));
    }

    @Test
    public void menuDefinitionsPreserveExactLegacyOrderDividersAndBookmarkPlacement() {
        List<ChatMenuDefinitions.MenuToggleSpec> chatItems = ChatMenuDefinitions.chatMenuItems();
        assertEquals(13, chatItems.size());
        assertEquals(ChatMenuConfig.SHORTCUTS_ADMINISTRATORS, chatItems.get(0).key());
        assertEquals(ChatMenuConfig.SHORTCUTS_MEMBERS, chatItems.get(4).key());
        assertTrue("GroupMembers item must have dividerAfter=true matching legacy ChatMenu",
                chatItems.get(4).dividerAfter());
        assertFalse(chatItems.get(5).dividerAfter());
        assertEquals(ChatMenuConfig.CHAT_MENU_DELETE_OWN_MESSAGES, chatItems.get(12).key());

        List<ChatMenuDefinitions.MenuToggleSpec> messageItems =
                ChatMenuDefinitions.messageMenuItems(BookmarkConfig.SHOW_ADD_TO_BOOKMARK);
        assertEquals(24, messageItems.size());
        assertEquals(ChatMenuConfig.SHOW_REACTIONS, messageItems.get(0).key());
        assertEquals(ChatMenuConfig.SHOW_ADD_TO_SAVED_MESSAGES, messageItems.get(10).key());
        assertEquals("ShowAddToBookmark must appear immediately after showAddToSavedMessages",
                BookmarkConfig.SHOW_ADD_TO_BOOKMARK, messageItems.get(11).key());
        assertEquals(ChatMenuConfig.SHOW_MESSAGE_DETAILS, messageItems.get(23).key());

        List<ChatMenuDefinitions.MenuToggleSpec> mediaItems = ChatMenuDefinitions.mediaViewerMenuItems();
        assertEquals(6, mediaItems.size());
        assertEquals(ChatMenuConfig.MEDIA_VIEWER_FORWARD, mediaItems.get(0).key());
        assertEquals(ChatMenuConfig.MEDIA_VIEWER_SCAN_QR_CODE, mediaItems.get(5).key());

        List<ChatMenuDefinitions.MenuToggleSpec> actionBarItems = ChatMenuDefinitions.actionBarButtonItems();
        assertEquals(5, actionBarItems.size());
        assertEquals(ChatMenuConfig.ACTION_BAR_REPLY, actionBarItems.get(0).key());
        assertEquals(ChatMenuConfig.ACTION_BAR_FORWARD, actionBarItems.get(4).key());
    }

    @Test
    public void all47MenuKeysRoundTripBackupThroughConfigRegistryWithoutLegacyTypes() {
        Map<String, Object> neko = new LinkedHashMap<>();
        for (ConfigKey<?> key : ChatMenuConfig.ALL_KEYS) {
            boolean flipped = !Boolean.TRUE.equals(key.getDefaultValue());
            neko.put(key.getKey(), flipped);
        }

        String exported = SettingsBackupCodec.exportSettingsToJson(
                store -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(store) ? neko : Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                false,
                0,
                false
        );
        JsonObject root = JsonParser.parseString(exported).getAsJsonObject();
        Map<String, Object> decoded = SettingsBackupCodec.decodeImport(
                root,
                Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                "PushServiceType"
        ).get(SettingsBackupCodec.STORE_NEKO_CONFIG);

        assertNotNull(decoded);
        assertEquals(47, decoded.size());
        for (ConfigKey<?> key : ChatMenuConfig.ALL_KEYS) {
            boolean expected = !Boolean.TRUE.equals(key.getDefaultValue());
            assertEquals("Mismatch for " + key.getKey(), expected, decoded.get(key.getKey()));
        }
    }
}
