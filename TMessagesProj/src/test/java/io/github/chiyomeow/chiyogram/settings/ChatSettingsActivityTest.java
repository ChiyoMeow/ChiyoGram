package io.github.chiyomeow.chiyogram.settings;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.features.gestures.DoubleTapAction;
import io.github.chiyomeow.chiyogram.features.media.transcribe.TranscribeConfig;
import io.github.chiyomeow.chiyogram.features.messages.ChatBehaviorConfig;
import io.github.chiyomeow.chiyogram.features.messages.ChatInteractionConfig;
import io.github.chiyomeow.chiyogram.features.messages.MessageBehaviorConfig;
import io.github.chiyomeow.chiyogram.settings.screens.ChatSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.screens.ChiyoSettingsRegistry;
import io.github.chiyomeow.chiyogram.settings.search.SettingsSearchIndex;

/**
 * Unit tests for Step 09 of Phase 5C.1: {@link ChatSettingsActivity#SEARCH_DESCRIPTOR},
 * legacy GUID alignment, hidden-row fallback mapping, numeric deep-link navigation-only guard,
 * left-bottom action ID ordering, and double-tap incoming/outgoing rules.
 */
public class ChatSettingsActivityTest {

    @Before
    public void setUp() {
        Map<String, ConfigStores.InMemoryConfigStore> stores = new HashMap<>();
        ConfigStores.setFactoryForTesting(name ->
                stores.computeIfAbsent(name, ConfigStores.InMemoryConfigStore::new));
        SettingsSearchIndex.clearForTesting();
        ChiyoSettingsRegistry.registerAll();
        SettingsSearchIndex.register(ChatSettingsActivity.SEARCH_DESCRIPTOR);
    }

    @After
    public void tearDown() {
        SettingsSearchIndex.clearForTesting();
        ConfigStores.resetForTesting();
    }

    @Test
    public void searchDescriptorPreservesAliasesBaseGuidAndHasZeroGlobalGuidCollisions() {
        SettingsSearchIndex.ScreenDescriptor chat = ChatSettingsActivity.SEARCH_DESCRIPTOR;
        assertEquals("chat", chat.screenKey);
        assertEquals(10000, chat.baseGuid);
        assertTrue(chat.aliases.contains("chat"));
        assertTrue(chat.aliases.contains("chats"));
        assertTrue(chat.aliases.contains("c"));
        assertEquals(chat, SettingsSearchIndex.findByAlias("chat"));
        assertEquals(chat, SettingsSearchIndex.findByAlias("chats"));
        assertEquals(chat, SettingsSearchIndex.findByAlias("c"));

        // Verify zero GUID collisions across ALL registered ChiyoGram screens.
        Set<Integer> seenGuids = new HashSet<>();
        for (SettingsSearchIndex.ScreenDescriptor screen : SettingsSearchIndex.getAllScreens()) {
            for (SettingsSearchIndex.RowDescriptor row : screen.rows) {
                int guid = screen.computeSearchGuid(row);
                assertTrue("Duplicate global search GUID " + guid + " for " + screen.screenKey + ":" + row.rowKey,
                        seenGuids.add(guid));
            }
        }

        // Key preserved logical row keys and default legacy offsets.
        assertEquals("StickerSize", ChatSettingsActivity.mapLegacyRowIndex(1));
        assertEquals("ShowTimeHint", ChatSettingsActivity.mapLegacyRowIndex(2));
        assertEquals("EmojiSets", ChatSettingsActivity.mapLegacyRowIndex(7));
        assertEquals("PremiumElements", ChatSettingsActivity.mapLegacyRowIndex(8));
        assertEquals("showSeconds", ChatSettingsActivity.mapLegacyRowIndex(16));
        assertEquals("DoubleTapIncoming", ChatSettingsActivity.mapLegacyRowIndex(26));
        assertEquals("DoubleTapOutgoing", ChatSettingsActivity.mapLegacyRowIndex(27));
        assertEquals("TranscribeProviderShort", ChatSettingsActivity.mapLegacyRowIndex(47));
        assertEquals("CloudflareCredentials", ChatSettingsActivity.mapLegacyRowIndex(48));
        assertEquals("LlmProviderGeminiKey", ChatSettingsActivity.mapLegacyRowIndex(49));
        assertEquals("ChatMenu", ChatSettingsActivity.mapLegacyRowIndex(52));
        assertEquals("TextStyle", ChatSettingsActivity.mapLegacyRowIndex(57));
        assertEquals("DisableSwipeToNext", ChatSettingsActivity.mapLegacyRowIndex(76));
        assertEquals("SearchHashtagDefaultPageChat", ChatSettingsActivity.mapLegacyRowIndex(87));
    }

    @Test
    public void conditionalRowsResolveVisibilityAndControllingParentFallbackKeys() {
        SettingsSearchIndex.ScreenDescriptor chat = ChatSettingsActivity.SEARCH_DESCRIPTOR;

        // 1. CustomEditedMessage hidden when UseEditedIcon=true -> fallback UseEditedIcon.
        SettingsSearchIndex.RowDescriptor customEdited = chat.findRowByKey(MessageBehaviorConfig.KEY_CUSTOM_EDITED_MESSAGE);
        assertNotNull(customEdited);
        assertFalse(customEdited.isVisible());
        assertEquals(MessageBehaviorConfig.KEY_USE_EDITED_ICON, customEdited.fallbackRowKey);
        MessageBehaviorConfig.USE_EDITED_ICON.set(false);
        assertTrue(customEdited.isVisible());

        // 2. TranscribeProviderOpenAI visible ONLY when provider == TRANSCRIBE_OPENAI -> fallback TranscribeProviderShort.
        SettingsSearchIndex.RowDescriptor openAi = chat.findRowByKey(ChatSettingsActivity.ROW_OPENAI_CREDENTIALS);
        assertNotNull(openAi);
        assertFalse(openAi.isVisible());
        assertEquals(ChatSettingsActivity.ROW_TRANSCRIBE_PROVIDER, openAi.fallbackRowKey);
        TranscribeConfig.PROVIDER.set(TranscribeConfig.TRANSCRIBE_OPENAI);
        assertTrue(openAi.isVisible());

        // 3. SkipOpenLinkConfirm hidden when ConfirmAllLinks=true -> fallback ConfirmAllLinks.
        SettingsSearchIndex.RowDescriptor skipLink = chat.findRowByKey(ChatInteractionConfig.KEY_SKIP_OPEN_LINK_CONFIRM);
        assertNotNull(skipLink);
        assertTrue(skipLink.isVisible());
        assertEquals(ChatInteractionConfig.KEY_CONFIRM_ALL_LINKS, skipLink.fallbackRowKey);
        ChatInteractionConfig.CONFIRM_ALL_LINKS.set(true);
        assertFalse(skipLink.isVisible());

        // 4. ConfirmAVMessage hidden when UseChatAttachEnterMenu=true -> fallback UseChatAttachEnterMenu.
        SettingsSearchIndex.RowDescriptor confirmAv = chat.findRowByKey(ChatInteractionConfig.KEY_CONFIRM_AV_MESSAGE);
        assertNotNull(confirmAv);
        assertFalse(confirmAv.isVisible());
        assertEquals(ChatBehaviorConfig.KEY_USE_CHAT_ATTACH_ENTER_MENU, confirmAv.fallbackRowKey);
        ChatBehaviorConfig.USE_CHAT_ATTACH_ENTER_MENU.set(false);
        assertTrue(confirmAv.isVisible());
    }

    @Test
    public void numericLegacyGuardLeftBottomOrderAndDoubleTapRulesAreEnforced() {
        assertTrue(ChatSettingsActivity.isNumericLegacyIndex("0"));
        assertTrue(ChatSettingsActivity.isNumericLegacyIndex("47"));
        assertFalse(ChatSettingsActivity.isNumericLegacyIndex("showSeconds"));
        assertFalse(ChatSettingsActivity.isNumericLegacyIndex("-1"));
        assertFalse(ChatSettingsActivity.isNumericLegacyIndex(""));
        assertFalse(ChatSettingsActivity.isNumericLegacyIndex(null));

        // LeftBottomButtonAction visible order maps to IDs [1, 2, 3, 4, 5, 0].
        assertArrayEquals(new int[]{1, 2, 3, 4, 5, 0}, ChatSettingsActivity.LEFT_BOTTOM_BUTTON_ACTION_IDS);
        assertEquals(5, ChatSettingsActivity.indexOfLeftBottomAction(0));
        assertEquals(0, ChatSettingsActivity.indexOfLeftBottomAction(1));
        assertEquals(0, ChatSettingsActivity.actionIdForLeftBottomIndex(5));
        assertEquals(1, ChatSettingsActivity.actionIdForLeftBottomIndex(0));

        // DoubleTapIncoming excludes EDIT (8); DoubleTapOutgoing allows EDIT (8).
        assertEquals(10, ChatSettingsActivity.DOUBLE_TAP_INCOMING_IDS.length);
        assertEquals(11, ChatSettingsActivity.DOUBLE_TAP_OUTGOING_IDS.length);
        assertFalse(ChatSettingsActivity.isAllowedDoubleTapImport(
                ChatSettingsActivity.ROW_DOUBLE_TAP_INCOMING, DoubleTapAction.EDIT));
        assertTrue(ChatSettingsActivity.isAllowedDoubleTapImport(
                ChatSettingsActivity.ROW_DOUBLE_TAP_OUTGOING, DoubleTapAction.EDIT));
        assertTrue(ChatSettingsActivity.isAllowedDoubleTapImport(
                ChatSettingsActivity.ROW_DOUBLE_TAP_INCOMING, DoubleTapAction.TRANSLATE));
        assertFalse(ChatSettingsActivity.isAllowedDoubleTapImport(
                ChatSettingsActivity.ROW_DOUBLE_TAP_OUTGOING, 99));
    }
}
