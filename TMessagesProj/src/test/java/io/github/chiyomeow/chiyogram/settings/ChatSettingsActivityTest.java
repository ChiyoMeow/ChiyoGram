package io.github.chiyomeow.chiyogram.settings;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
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
import io.github.chiyomeow.chiyogram.features.media.MediaConfig;
import io.github.chiyomeow.chiyogram.features.media.transcribe.TranscribeConfig;
import io.github.chiyomeow.chiyogram.features.messages.ChatBehaviorConfig;
import io.github.chiyomeow.chiyogram.features.messages.ChatInteractionConfig;
import io.github.chiyomeow.chiyogram.features.messages.MessageBehaviorConfig;
import io.github.chiyomeow.chiyogram.features.messages.menus.DeleteMenuDefaults;
import io.github.chiyomeow.chiyogram.features.stickers.StickerDisplayConfig;
import io.github.chiyomeow.chiyogram.settings.base.BaseChiyoSettingsActivity;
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
        assertNotNull("KeepVideoPlayingWhenScreenOff must be indexed in ChatSettingsActivity",
                chat.findRowByKey(MediaConfig.KEY_KEEP_VIDEO_PLAYING_WHEN_SCREEN_OFF));
        assertEquals(MediaConfig.KEY_KEEP_VIDEO_PLAYING_WHEN_SCREEN_OFF,
                ChatSettingsActivity.mapLegacyRowIndex(120));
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

        // Base & ChatSettings numeric parsers MUST agree on +2, fullwidth '２', Arabic-Indic '٢', etc.,
        // and ChatSettings import resolution MUST accept ONLY explicitly registered stable string rowKeys.
        String[] ambiguousNumericInputs = {"2", "+2", "\uFF12", "\u0662", "0", "+0", "-1"};
        for (String raw : ambiguousNumericInputs) {
            boolean numericLegacy = ChatSettingsActivity.isNumericLegacyIndex(raw);
            Integer parsedBase = BaseChiyoSettingsActivity.parseNonNegativeInt(raw);
            assertEquals("Base and ChatSettings numeric classifiers must match for: " + raw,
                    numericLegacy, parsedBase != null);
            assertNull("Ambiguous numeric input must never resolve for ChatSettings import: " + raw,
                    BaseChiyoSettingsActivity.resolveImportRowKey(
                            raw, false, ChatSettingsActivity::mapLegacyRowIndex,
                            ChatSettingsActivity.SEARCH_DESCRIPTOR::hasRowKey));
        }
        assertNull("Non-ASCII and signed numeric strings must NOT resolve via resolveRowKey",
                BaseChiyoSettingsActivity.parseNonNegativeInt("+2"));
        assertNull(BaseChiyoSettingsActivity.parseNonNegativeInt("\uFF12"));
        assertNull(BaseChiyoSettingsActivity.parseNonNegativeInt("\u0662"));
        assertEquals("+2", BaseChiyoSettingsActivity.resolveRowKey("+2", ChatSettingsActivity::mapLegacyRowIndex));
        assertEquals("\uFF12", BaseChiyoSettingsActivity.resolveRowKey("\uFF12", ChatSettingsActivity::mapLegacyRowIndex));
        assertEquals("\u0662", BaseChiyoSettingsActivity.resolveRowKey("\u0662", ChatSettingsActivity::mapLegacyRowIndex));
        assertEquals(MessageBehaviorConfig.KEY_SHOW_TIME_HINT,
                BaseChiyoSettingsActivity.resolveImportRowKey(
                        MessageBehaviorConfig.KEY_SHOW_TIME_HINT, false,
                        ChatSettingsActivity::mapLegacyRowIndex,
                        ChatSettingsActivity.SEARCH_DESCRIPTOR::hasRowKey));

        // DefaultDeleteMenu is an action-only row: deep-link value import MUST be blocked (even for bitmask 15).
        assertFalse("DefaultDeleteMenu bitmask import must be rejected",
                ChatSettingsActivity.isAllowedChatSettingImport(
                        ChatSettingsActivity.ROW_DEFAULT_DELETE_MENU,
                        DeleteMenuDefaults.DEFAULT_DELETE_MENU,
                        15));
        assertTrue("Normal chat toggle row import remains permitted",
                ChatSettingsActivity.isAllowedChatSettingImport(
                        MessageBehaviorConfig.KEY_SHOW_TIME_HINT,
                        MessageBehaviorConfig.SHOW_TIME_HINT,
                        Boolean.TRUE));
    }

    @Test
    public void recentStickerCountImportMatchesServerLimitPickerOptions() {
        // When server cap is 30, UI picker offers [20, 30] — deep-link import must allow ONLY those.
        assertTrue(ChatSettingsActivity.isAllowedChatSettingImport(
                StickerDisplayConfig.KEY_MAX_RECENT_STICKER_COUNT,
                StickerDisplayConfig.MAX_RECENT_STICKER_COUNT,
                20,
                30));
        assertTrue(ChatSettingsActivity.isAllowedChatSettingImport(
                StickerDisplayConfig.KEY_MAX_RECENT_STICKER_COUNT,
                StickerDisplayConfig.MAX_RECENT_STICKER_COUNT,
                30,
                30));
        assertFalse("Arbitrary value 1 not in UI picker must be rejected",
                ChatSettingsActivity.isAllowedChatSettingImport(
                        StickerDisplayConfig.KEY_MAX_RECENT_STICKER_COUNT,
                        StickerDisplayConfig.MAX_RECENT_STICKER_COUNT,
                        1,
                        30));
        assertFalse("Non-option value 25 must be rejected",
                ChatSettingsActivity.isAllowedChatSettingImport(
                        StickerDisplayConfig.KEY_MAX_RECENT_STICKER_COUNT,
                        StickerDisplayConfig.MAX_RECENT_STICKER_COUNT,
                        25,
                        30));
        assertFalse("Value 40 exceeding server cap 30 must be rejected",
                ChatSettingsActivity.isAllowedChatSettingImport(
                        StickerDisplayConfig.KEY_MAX_RECENT_STICKER_COUNT,
                        StickerDisplayConfig.MAX_RECENT_STICKER_COUNT,
                        40,
                        30));
        assertTrue("Value 200 is allowed when server cap is 200",
                ChatSettingsActivity.isAllowedChatSettingImport(
                        StickerDisplayConfig.KEY_MAX_RECENT_STICKER_COUNT,
                        StickerDisplayConfig.MAX_RECENT_STICKER_COUNT,
                        200,
                        200));
    }
}
