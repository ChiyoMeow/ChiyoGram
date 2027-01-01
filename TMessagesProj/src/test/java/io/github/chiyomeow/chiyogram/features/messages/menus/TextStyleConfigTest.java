package io.github.chiyomeow.chiyogram.features.messages.menus;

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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.settings.backup.LegacyConfigPolicies;
import io.github.chiyomeow.chiyogram.settings.backup.SettingsBackupCodec;

/**
 * Unit tests for Step 06 of Phase 5C.1: 14 keys in {@link TextStyleConfig} and its shared
 * exact-token deduplicating order parser used by both settings and {@code ChatActivity}.
 */
public class TextStyleConfigTest {

    private ConfigStores.InMemoryConfigStore mainStore;

    @Before
    public void setUp() {
        Map<String, ConfigStores.InMemoryConfigStore> stores = new HashMap<>();
        mainStore = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAIN);
        stores.put(ConfigStores.STORE_MAIN, mainStore);
        ConfigStores.setFactoryForTesting(name ->
                stores.computeIfAbsent(name, ConfigStores.InMemoryConfigStore::new));
        TextStyleConfig.registerAll();
        LegacyConfigPolicies.registerAll();
    }

    @After
    public void tearDown() {
        ConfigStores.resetForTesting();
    }

    @Test
    public void all14KeysAreRegisteredWithExactDefaultsAndIdLookup() {
        assertEquals(14, TextStyleConfig.ALL_KEYS.size());
        assertEquals(13, TextStyleConfig.DEFAULT_ORDER_IDS.size());

        for (ConfigKey<?> key : TextStyleConfig.ALL_KEYS) {
            assertNotNull("Missing registration: " + key.getKey(),
                    ConfigRegistry.findKey(ConfigStores.STORE_MAIN, key.getKey()));
        }
        for (String styleId : TextStyleConfig.DEFAULT_ORDER_IDS) {
            assertNotNull("Missing toggle key for styleId: " + styleId,
                    TextStyleConfig.getToggleKeyForId(styleId));
            assertTrue("All text styles default to enabled: " + styleId,
                    TextStyleConfig.isStyleEnabled(styleId));
        }
        assertNull(TextStyleConfig.getToggleKeyForId("unknown"));
        assertFalse(TextStyleConfig.isStyleEnabled("unknown"));
        assertEquals(TextStyleConfig.DEFAULT_TEXT_STYLE_ORDER, TextStyleConfig.TEXT_STYLE_ORDER.get());
    }

    @Test
    public void parseOrderDeduplicatesByExactFullTokenSkipsUnknownAndCompletesMissingItems() {
        // Null and empty return exact default 13-item order.
        assertEquals(TextStyleConfig.DEFAULT_ORDER_IDS, TextStyleConfig.parseOrder(null));
        assertEquals(TextStyleConfig.DEFAULT_ORDER_IDS, TextStyleConfig.parseOrder(""));

        // Substring trap ("monocode") MUST NOT falsely satisfy "mono" or "code"!
        // Duplicates ("bold,bold") MUST collapse to one entry; whitespace trimmed; unknowns dropped.
        List<String> parsed = TextStyleConfig.parseOrder(
                " monocode , bold , unknown_style , bold , spoiler , italic , , spoiler "
        );
        assertEquals(13, parsed.size());
        assertEquals(Arrays.asList(
                "bold", "spoiler", "italic",
                "translate", "mono", "code", "strike", "underline", "quote", "link", "mention", "date", "regular"
        ), parsed);
    }

    @Test
    public void reorderConfirmCancelResetAndTogglePersistCleanly() {
        List<String> working = new ArrayList<>(TextStyleConfig.getOrderedStyleIds());
        // Simulate dragging "regular" to index 0, then canceling (not calling saveOrder).
        String moved = working.remove(working.size() - 1);
        working.add(0, moved);
        assertEquals("translate", TextStyleConfig.getOrderedStyleIds().get(0));

        // Confirm saves canonical order.
        TextStyleConfig.saveOrder(working);
        assertEquals("regular", TextStyleConfig.getOrderedStyleIds().get(0));
        assertEquals(13, TextStyleConfig.getOrderedStyleIds().size());

        // Toggle enabled state persists immediately.
        TextStyleConfig.SHOW_TEXT_MONO_CODE.set(false);
        assertFalse(TextStyleConfig.isStyleEnabled(TextStyleConfig.STYLE_CODE));
        assertTrue(TextStyleConfig.isStyleEnabled(TextStyleConfig.STYLE_MONO));

        // Reset restores exact default order without clobbering boolean toggles.
        TextStyleConfig.resetOrder();
        assertEquals(TextStyleConfig.DEFAULT_ORDER_IDS, TextStyleConfig.getOrderedStyleIds());
        assertFalse(TextStyleConfig.isStyleEnabled(TextStyleConfig.STYLE_CODE));
    }

    @Test
    public void all14KeysRoundTripBackupThroughConfigRegistryWithoutLegacyTypes() {
        Map<String, Object> neko = new LinkedHashMap<>();
        for (String id : TextStyleConfig.DEFAULT_ORDER_IDS) {
            neko.put(TextStyleConfig.getToggleKeyForId(id).getKey(), false);
        }
        String customOrder = "spoiler,bold,italic,translate,mono,code,strike,underline,quote,link,mention,date,regular";
        neko.put("TextStyleOrder", customOrder);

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
        assertEquals(14, decoded.size());
        assertEquals(customOrder, decoded.get("TextStyleOrder"));
        assertEquals(Boolean.FALSE, decoded.get("TextTranslate"));
        assertEquals(Boolean.FALSE, decoded.get("TextMonoCode"));
    }
}
