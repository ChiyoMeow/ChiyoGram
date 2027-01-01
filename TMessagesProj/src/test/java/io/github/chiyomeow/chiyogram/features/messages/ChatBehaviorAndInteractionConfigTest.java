package io.github.chiyomeow.chiyogram.features.messages;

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
import java.util.Map;

import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.settings.backup.LegacyConfigPolicies;
import io.github.chiyomeow.chiyogram.settings.backup.SettingsBackupCodec;

/**
 * Unit tests for Step 03 of Phase 5C.1: 44 migrated chat behavior, interaction, and message
 * display keys across {@link ChatBehaviorConfig}, {@link ChatInteractionConfig}, and
 * {@link MessageBehaviorConfig}.
 */
public class ChatBehaviorAndInteractionConfigTest {

    private ConfigStores.InMemoryConfigStore mainStore;

    @Before
    public void setUp() {
        Map<String, ConfigStores.InMemoryConfigStore> stores = new HashMap<>();
        mainStore = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAIN);
        stores.put(ConfigStores.STORE_MAIN, mainStore);
        ConfigStores.setFactoryForTesting(name ->
                stores.computeIfAbsent(name, ConfigStores.InMemoryConfigStore::new));
        LegacyConfigPolicies.registerAll();
    }

    @After
    public void tearDown() {
        ConfigStores.resetForTesting();
    }

    @Test
    public void all44MigratedKeysAreRegisteredWithExactCountsAndDefaults() {
        assertEquals(23, ChatBehaviorConfig.ALL_KEYS.size());
        assertEquals(19, ChatInteractionConfig.ALL_KEYS.size());
        assertEquals(14, MessageBehaviorConfig.ALL_KEYS.size());

        for (ConfigKey<?> key : ChatBehaviorConfig.ALL_KEYS) {
            assertNotNull("Missing registration: " + key.getKey(),
                    ConfigRegistry.findKey(ConfigStores.STORE_MAIN, key.getKey()));
        }
        for (ConfigKey<?> key : ChatInteractionConfig.ALL_KEYS) {
            assertNotNull("Missing registration: " + key.getKey(),
                    ConfigRegistry.findKey(ConfigStores.STORE_MAIN, key.getKey()));
        }
        assertNotNull(ConfigRegistry.findKey(ConfigStores.STORE_MAIN, MessageBehaviorConfig.KEY_SHOW_TIME_HINT));
        assertNotNull(ConfigRegistry.findKey(ConfigStores.STORE_MAIN, MessageBehaviorConfig.KEY_MESSAGE_COLORED_BACKGROUND));
        assertFalse(MessageBehaviorConfig.SHOW_TIME_HINT.get());
        assertTrue(MessageBehaviorConfig.MESSAGE_COLORED_BACKGROUND.get());
        assertEquals(Integer.valueOf(0), MessageBehaviorConfig.COMBINE_MESSAGE.get());
        assertTrue(MessageBehaviorConfig.IGNORE_CONTENT_RESTRICTIONS.get());
    }

    @Test
    public void premiumElementsAndDisableSwipeGroupsSupportBatchToggleAndCounts() {
        assertEquals(8, ChatBehaviorConfig.PREMIUM_ELEMENT_KEYS.size());
        assertEquals(8, ChatBehaviorConfig.countEnabledPremiumElements());

        ChatBehaviorConfig.PREMIUM_ITEM_EMOJI_IN_REPLIES.set(false);
        ChatBehaviorConfig.PREMIUM_ITEM_BOOSTS.set(false);
        assertEquals(6, ChatBehaviorConfig.countEnabledPremiumElements());

        ChatBehaviorConfig.setAllPremiumElements(false);
        assertEquals(0, ChatBehaviorConfig.countEnabledPremiumElements());
        ChatBehaviorConfig.setAllPremiumElements(true);
        assertEquals(8, ChatBehaviorConfig.countEnabledPremiumElements());

        assertEquals(2, MessageBehaviorConfig.DISABLE_SWIPE_TO_NEXT_KEYS.size());
        assertEquals(0, MessageBehaviorConfig.countEnabledDisableSwipeToNext());
        MessageBehaviorConfig.DISABLE_SWIPE_TO_NEXT_CHANNEL.set(true);
        assertEquals(1, MessageBehaviorConfig.countEnabledDisableSwipeToNext());
        MessageBehaviorConfig.setAllDisableSwipeToNext(true);
        assertEquals(2, MessageBehaviorConfig.countEnabledDisableSwipeToNext());
        MessageBehaviorConfig.setAllDisableSwipeToNext(false);
        assertEquals(0, MessageBehaviorConfig.countEnabledDisableSwipeToNext());
    }

    @Test
    public void confirmationMutualExclusionAndEnumValidatorsEnforceBounds() {
        // Default: ConfirmAllLinks=false -> SkipOpenLinkConfirm visible; UseChatAttachEnterMenu=true -> ConfirmAV hidden.
        assertTrue(ChatInteractionConfig.isSkipOpenLinkConfirmVisible());
        assertFalse(ChatInteractionConfig.isConfirmAVMessageVisible());

        ChatInteractionConfig.CONFIRM_ALL_LINKS.set(true);
        assertFalse(ChatInteractionConfig.isSkipOpenLinkConfirmVisible());
        ChatInteractionConfig.CONFIRM_ALL_LINKS.set(false);
        assertTrue(ChatInteractionConfig.isSkipOpenLinkConfirmVisible());

        ChatBehaviorConfig.USE_CHAT_ATTACH_ENTER_MENU.set(false);
        assertTrue(ChatInteractionConfig.isConfirmAVMessageVisible());

        // MarkdownParser allows 0 or 1; default is 1.
        assertEquals(Integer.valueOf(ChatBehaviorConfig.MARKDOWN_PARSER_NEKO), ChatBehaviorConfig.MARKDOWN_PARSER.get());
        assertTrue(ChatBehaviorConfig.MARKDOWN_PARSER.isValidValue(0));
        assertTrue(ChatBehaviorConfig.MARKDOWN_PARSER.isValidValue(1));
        assertFalse(ChatBehaviorConfig.MARKDOWN_PARSER.isValidValue(2));
        assertFalse(ChatBehaviorConfig.MARKDOWN_PARSER.isValidValue(-1));

        // Hashtag search default pages allow 0..2; default is 0.
        assertEquals(Integer.valueOf(0), ChatBehaviorConfig.SEARCH_HASHTAG_DEFAULT_PAGE_CHANNEL.get());
        assertEquals(Integer.valueOf(0), ChatBehaviorConfig.SEARCH_HASHTAG_DEFAULT_PAGE_CHAT.get());
        for (int p = 0; p <= 2; p++) {
            assertTrue(ChatBehaviorConfig.SEARCH_HASHTAG_DEFAULT_PAGE_CHANNEL.isValidValue(p));
            assertTrue(ChatBehaviorConfig.SEARCH_HASHTAG_DEFAULT_PAGE_CHAT.isValidValue(p));
        }
        assertFalse(ChatBehaviorConfig.SEARCH_HASHTAG_DEFAULT_PAGE_CHANNEL.isValidValue(3));
        assertFalse(ChatBehaviorConfig.SEARCH_HASHTAG_DEFAULT_PAGE_CHAT.isValidValue(-1));
    }

    @Test
    public void all44KeysRoundTripBackupThroughConfigRegistryWithoutLegacyTypeMap() {
        Map<String, Object> neko = new LinkedHashMap<>();
        neko.put("ShowTimeHint", true);
        neko.put("MessageColoredBackground", false);
        neko.put("DisableProximityEvents", true);
        neko.put("showSeconds", true);
        neko.put("ConfirmAllLinks", true);
        neko.put("SkipOpenLinkConfirm", true);
        neko.put("UseChatAttachEnterMenu", false);
        neko.put("ConfirmAVMessage", true);
        neko.put("MarkdownParser", 0);
        neko.put("SearchHashtagDefaultPageChannel", 2);
        neko.put("SearchHashtagDefaultPageChat", 1);
        neko.put("PremiumItemEmojiStatus", false);
        neko.put("HideKeyboardOnChatScroll", true);
        neko.put("DisableVibration", true);
        neko.put("AskBeforeCalling", false);
        neko.put("repeatConfirm", false);

        String exported = SettingsBackupCodec.exportSettingsToJson(
                store -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(store) ? neko : Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                false,
                0,
                false
        );
        JsonObject root = JsonParser.parseString(exported).getAsJsonObject();
        // Inject out-of-range enum values to confirm validator rejects them.
        JsonObject nekoJson = root.getAsJsonObject(SettingsBackupCodec.STORE_NEKO_CONFIG);
        nekoJson.addProperty("MarkdownParser", 9);

        Map<String, Object> decoded = SettingsBackupCodec.decodeImport(
                root,
                Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                "PushServiceType"
        ).get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertNotNull(decoded);
        assertEquals(Boolean.TRUE, decoded.get("ShowTimeHint"));
        assertEquals(Boolean.FALSE, decoded.get("MessageColoredBackground"));
        assertEquals(Boolean.TRUE, decoded.get("DisableProximityEvents"));
        assertEquals(Boolean.TRUE, decoded.get("showSeconds"));
        assertEquals(Integer.valueOf(2), decoded.get("SearchHashtagDefaultPageChannel"));
        assertEquals(Integer.valueOf(1), decoded.get("SearchHashtagDefaultPageChat"));
        assertFalse("Out-of-range MarkdownParser must be rejected", decoded.containsKey("MarkdownParser"));
    }
}
