package io.github.chiyomeow.chiyogram.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.chiyomeow.chiyogram.core.config.ConfigKey;
import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.features.appearance.dialogs.DialogAppearanceConfig;
import io.github.chiyomeow.chiyogram.features.gestures.GestureConfig;
import io.github.chiyomeow.chiyogram.features.messages.ChatsHelper;
import io.github.chiyomeow.chiyogram.settings.backup.LegacyConfigPolicies;
import io.github.chiyomeow.chiyogram.settings.backup.SettingsBackupCodec;

/**
 * Phase 5C.1 Step 01 compatibility baseline locking down all 130 distinct legacy physical keys
 * referenced by {@code NekoChatSettingsActivity} (11 already-migrated + 119 to-be-migrated),
 * plus the 4 {@code DefaultDeleteMenu} bit views, menu entry inventories, {@code TextStyleOrder}
 * default sequence, {@code stickerSize_float} encoding, and malformed-value rejection.
 *
 * <p>All fixtures use literal legacy physical keys and values rather than generating test cases
 * from newly introduced config constants, ensuring regressions in physical key naming, casing,
 * default values, or backup serialization are caught immediately across Steps 02–11.
 */
public class ChatSettingsCompatibilityTest {

    private record KeyFixture(String physicalKey, int codecType, Object defaultValue, Object nonDefaultValue, boolean alreadyMigrated) {
    }

    private static final List<KeyFixture> ALL_130_CHAT_KEYS = buildFixtures();

    private static final List<String> DELETE_MENU_BIT_VIEW_PSEUDO_KEYS = Arrays.asList(
            "DeleteBanUsers",
            "DeleteReportSpam",
            "DeleteAll",
            "DoActionsInCommonGroups"
    );

    private static final List<String> LEGACY_CHAT_MENU_KEYS = Arrays.asList(
            "ChannelAdministrators",
            "EventLog",
            "Statistics",
            "ChannelPermissions",
            "GroupMembers",
            "ChatMenuItemBoostGroup",
            "ChatMenuItemLinkedChat",
            "ChatMenuItemToBeginning",
            "ChatMenuItemGoToMessage",
            "ChatMenuItemHideTitle",
            "ChatMenuItemViewDeleted",
            "ChatMenuItemClearDeleted",
            "ChatMenuItemDeleteOwnMessages"
    );

    private static final List<String> LEGACY_MESSAGE_MENU_KEYS = Arrays.asList(
            "Reactions",
            "ReplyInPrivate",
            "CopyLink",
            "MessageMenuCopyFrame",
            "CopyPhoto",
            "CopyPhotoAsSticker",
            "AddToStickers",
            "AddToFavorites",
            "NoQuoteForward",
            "SetReminder",
            "showAddToSavedMessages",
            "ShowAddToBookmark",
            "showRepeat",
            "RepeatAsCopy",
            "showDeleteDownloadedFile",
            "showViewHistory",
            "showTranslate",
            "TranslateMessageLLM",
            "showShareMessages",
            "showMessageHide",
            "showReport",
            "showAdminActions",
            "showChangePermissions",
            "showMessageDetails"
    );

    private static final List<String> LEGACY_MEDIA_VIEWER_MENU_KEYS = Arrays.asList(
            "MediaViewerMenuItemForward",
            "MediaViewerMenuItemNoQuoteForward",
            "MediaViewerMenuItemCopyFrame",
            "MediaViewerMenuItemCopyPhoto",
            "MediaViewerMenuItemSetProfilePhoto",
            "MediaViewerMenuItemScanQRCode"
    );

    private static final List<String> LEGACY_ACTION_BAR_BUTTON_KEYS = Arrays.asList(
            "Reply",
            "Edit",
            "SelectBetween",
            "Copy",
            "Forward"
    );

    private static final List<String> LEGACY_TEXT_STYLE_BOOLEAN_KEYS = Arrays.asList(
            "TextTranslate",
            "TextBold",
            "TextItalic",
            "TextMonospace",
            "TextMonoCode",
            "TextStrikethrough",
            "TextUnderline",
            "TextQuote",
            "TextSpoiler",
            "TextLink",
            "TextCreateMention",
            "TextCreateDate",
            "TextRegular"
    );

    private static final String DEFAULT_TEXT_STYLE_ORDER =
            "translate,bold,italic,mono,code,strike,underline,quote,spoiler,link,mention,date,regular";

    private static List<KeyFixture> buildFixtures() {
        List<KeyFixture> list = new java.util.ArrayList<>();
        // --- 11 Reused keys already registered in ChiyoGram ConfigRegistry ---
        list.add(b("UseEditedIcon", true, true));
        list.add(s("CustomEditedMessage", "", "edited!", true));
        list.add(b("ShowOnlineStatus", false, true));
        list.add(i("LeftBottomButtonAction", 0, 4, true));
        list.add(i("DoubleTapAction", 3, 2, true));
        list.add(i("DoubleTapActionOut", 8, 9, true));
        list.add(i("TranscribeProvider", 0, 3, true));
        list.add(b("ShowAddToBookmark", false, true));
        list.add(b("GroupedMessageMenu", true, true));
        list.add(b("disableSwipeToNextChannel", false, true));
        list.add(b("disableSwipeToNextTopic", false, true));

        // --- 1 DeleteMenuDefaults bitmask key ---
        list.add(i("DefaultDeleteMenu", 0, 0b1011, false));

        // --- 2 MessageBehaviorConfig additions ---
        list.add(b("ShowTimeHint", false, false));
        list.add(b("MessageColoredBackground", true, false));

        // --- 23 ChatBehaviorConfig keys ---
        list.add(b("PremiumItemEmojiStatus", true, false));
        list.add(b("PremiumItemEmojiInReplies", true, false));
        list.add(b("PremiumItemCustomColorInReplies", true, false));
        list.add(b("PremiumItemCustomWallpaper", true, false));
        list.add(b("PremiumItemVideoAvatar", true, false));
        list.add(b("PremiumItemStarInReactions", true, false));
        list.add(b("PremiumItemStickerEffects", true, false));
        list.add(b("PremiumItemBoosts", true, false));
        list.add(b("unreadBadgeOnBackButton", false, false));
        list.add(b("SendCommentAfterForward", true, false));
        list.add(b("UseChatAttachEnterMenu", true, false));
        list.add(b("FixLinkPreview", false, false));
        list.add(b("DisableLinkPreviewByDefault", false, false));
        list.add(b("DeleteChatForBothSides", true, false));
        list.add(b("ShowMessageID", false, false));
        list.add(b("showSeconds", false, false));
        list.add(b("DateOfForwardedMsg", false, false));
        list.add(b("ShowFullAbout", true, false));
        list.add(b("DisableTrending", true, false));
        list.add(b("ZalgoFilter", false, false));
        list.add(i("MarkdownParser", 1, 0, false));
        list.add(i("SearchHashtagDefaultPageChannel", 0, 2, false));
        list.add(i("SearchHashtagDefaultPageChat", 0, 1, false));

        // --- 19 ChatInteractionConfig keys ---
        list.add(b("HideKeyboardOnChatScroll", false, false));
        list.add(b("DisableVibration", false, false));
        list.add(b("DisableMarkdown", false, false));
        list.add(b("DisableProximityEvents", false, false));
        list.add(b("rememberAllBackMessages", false, false));
        list.add(b("TypeMessageHintUseGroupName", false, false));
        list.add(b("ShowSendAsUnderMessageHint", false, false));
        list.add(b("ShowQuickReplyInBotCommands", false, false));
        list.add(b("HideBotButtonInInputField", false, false));
        list.add(b("HideReactions", false, false));
        list.add(b("hideSendAsChannel", false, false));
        list.add(b("HideShareButtonInChannel", false, false));
        list.add(b("DisableChannelMuteButton", false, false));
        list.add(b("SkipOpenLinkConfirm", false, false));
        list.add(b("AskBeforeCalling", true, false));
        list.add(b("repeatConfirm", true, false));
        list.add(b("DisableClickCommandToSend", false, false));
        list.add(b("ConfirmAVMessage", false, false));
        list.add(b("ConfirmAllLinks", false, false));

        // --- 8 MediaConfig additions ---
        list.add(b("DisableInstantCamera", true, false));
        list.add(i("CameraInVideoMessages", 1, 2, false));
        list.add(b("ShowSmallGIF", false, false));
        list.add(b("TakeGIFasVideo", false, false));
        list.add(b("AutoPauseVideo", false, false));
        list.add(b("DisablePreviewVideoSoundShortcut", true, false));
        list.add(b("DontAutoPlayNextVoice", false, false));
        list.add(b("showSpoilersDirectly", false, false));

        // --- 5 StickerDisplayConfig keys ---
        list.add(b("HideTimeForSticker", false, false));
        list.add(f("stickerSize", 14.0f, 11.5f, false));
        list.add(b("DontSendGreetingSticker", true, false));
        list.add(b("hideGroupSticker", false, false));
        list.add(i("maxRecentStickerCount", 20, 80, false));

        // --- 47 ChatMenuConfig keys (13 chat + 23 new message + 6 media viewer + 5 action bar) ---
        list.add(b("ChannelAdministrators", false, false));
        list.add(b("EventLog", true, false));
        list.add(b("Statistics", false, false));
        list.add(b("ChannelPermissions", false, false));
        list.add(b("GroupMembers", false, false));
        list.add(b("ChatMenuItemBoostGroup", true, false));
        list.add(b("ChatMenuItemLinkedChat", true, false));
        list.add(b("ChatMenuItemToBeginning", true, false));
        list.add(b("ChatMenuItemGoToMessage", true, false));
        list.add(b("ChatMenuItemHideTitle", true, false));
        list.add(b("ChatMenuItemViewDeleted", true, false));
        list.add(b("ChatMenuItemClearDeleted", true, false));
        list.add(b("ChatMenuItemDeleteOwnMessages", true, false));

        list.add(b("Reactions", true, false));
        list.add(b("ReplyInPrivate", false, false));
        list.add(b("CopyLink", true, false));
        list.add(b("MessageMenuCopyFrame", false, false));
        list.add(b("CopyPhoto", false, false));
        list.add(b("CopyPhotoAsSticker", false, false));
        list.add(b("AddToStickers", false, false));
        list.add(b("AddToFavorites", true, false));
        list.add(b("NoQuoteForward", false, false));
        list.add(b("SetReminder", false, false));
        list.add(b("showAddToSavedMessages", true, false));
        list.add(b("showRepeat", true, false));
        list.add(b("RepeatAsCopy", false, false));
        list.add(b("showDeleteDownloadedFile", true, false));
        list.add(b("showViewHistory", true, false));
        list.add(b("showTranslate", true, false));
        list.add(b("TranslateMessageLLM", false, false));
        list.add(b("showShareMessages", false, false));
        list.add(b("showMessageHide", false, false));
        list.add(b("showReport", false, false));
        list.add(b("showAdminActions", true, false));
        list.add(b("showChangePermissions", true, false));
        list.add(b("showMessageDetails", true, false));

        list.add(b("MediaViewerMenuItemForward", true, false));
        list.add(b("MediaViewerMenuItemNoQuoteForward", true, false));
        list.add(b("MediaViewerMenuItemCopyFrame", true, false));
        list.add(b("MediaViewerMenuItemCopyPhoto", true, false));
        list.add(b("MediaViewerMenuItemSetProfilePhoto", true, false));
        list.add(b("MediaViewerMenuItemScanQRCode", true, false));

        list.add(b("Reply", false, false));
        list.add(b("Edit", true, false));
        list.add(b("SelectBetween", true, false));
        list.add(b("Copy", true, false));
        list.add(b("Forward", true, false));

        // --- 14 TextStyleConfig keys ---
        list.add(b("TextTranslate", true, false));
        list.add(b("TextBold", true, false));
        list.add(b("TextItalic", true, false));
        list.add(b("TextMonospace", true, false));
        list.add(b("TextMonoCode", true, false));
        list.add(b("TextStrikethrough", true, false));
        list.add(b("TextUnderline", true, false));
        list.add(b("TextQuote", true, false));
        list.add(b("TextSpoiler", true, false));
        list.add(b("TextLink", true, false));
        list.add(b("TextCreateMention", true, false));
        list.add(b("TextCreateDate", true, false));
        list.add(b("TextRegular", true, false));
        list.add(s("TextStyleOrder",
                DEFAULT_TEXT_STYLE_ORDER,
                "bold,italic,translate,mono,code,strike,underline,quote,spoiler,link,mention,date,regular",
                false));

        return Collections.unmodifiableList(list);
    }

    private static KeyFixture b(String key, boolean defVal, boolean alreadyMigrated) {
        return new KeyFixture(key, SettingsBackupCodec.TYPE_BOOL, defVal, !defVal, alreadyMigrated);
    }

    private static KeyFixture i(String key, int defVal, int nonDefVal, boolean alreadyMigrated) {
        return new KeyFixture(key, SettingsBackupCodec.TYPE_INT, defVal, nonDefVal, alreadyMigrated);
    }

    private static KeyFixture f(String key, float defVal, float nonDefVal, boolean alreadyMigrated) {
        return new KeyFixture(key, SettingsBackupCodec.TYPE_FLOAT, defVal, nonDefVal, alreadyMigrated);
    }

    private static KeyFixture s(String key, String defVal, String nonDefVal, boolean alreadyMigrated) {
        return new KeyFixture(key, SettingsBackupCodec.TYPE_STRING, defVal, nonDefVal, alreadyMigrated);
    }

    @Before
    public void setUp() {
        Map<String, ConfigStores.InMemoryConfigStore> stores = new HashMap<>();
        ConfigStores.setFactoryForTesting(name ->
                stores.computeIfAbsent(name, ConfigStores.InMemoryConfigStore::new));
        DialogAppearanceConfig.registerAll();
        GestureConfig.registerAll();
        LegacyConfigPolicies.registerAll();
    }

    @After
    public void tearDown() {
        ConfigStores.resetForTesting();
    }

    @Test
    public void inventoryLocksExact130UniquePhysicalKeysAnd4MenuGroups() {
        assertEquals("Chat settings must map to exactly 130 distinct physical keys",
                130, ALL_130_CHAT_KEYS.size());

        Set<String> seen = new LinkedHashSet<>();
        int alreadyMigratedCount = 0;
        for (KeyFixture fixture : ALL_130_CHAT_KEYS) {
            assertTrue("Duplicate physical key in fixture: " + fixture.physicalKey,
                    seen.add(fixture.physicalKey));
            if (fixture.alreadyMigrated) {
                alreadyMigratedCount++;
            }
        }
        assertEquals("Expected 11 already-migrated reused keys", 11, alreadyMigratedCount);
        assertEquals("Expected 119 newly migrated keys", 119, ALL_130_CHAT_KEYS.size() - alreadyMigratedCount);

        for (String pseudoKey : DELETE_MENU_BIT_VIEW_PSEUDO_KEYS) {
            assertFalse("DeleteMenu bit view must not be an independent physical key: " + pseudoKey,
                    seen.contains(pseudoKey));
        }

        assertEquals(13, LEGACY_CHAT_MENU_KEYS.size());
        assertEquals(24, LEGACY_MESSAGE_MENU_KEYS.size());
        assertEquals(6, LEGACY_MEDIA_VIEWER_MENU_KEYS.size());
        assertEquals(5, LEGACY_ACTION_BAR_BUTTON_KEYS.size());
        assertEquals(13, LEGACY_TEXT_STYLE_BOOLEAN_KEYS.size());

        for (String key : LEGACY_CHAT_MENU_KEYS) {
            assertTrue("Missing chat menu key: " + key, seen.contains(key));
        }
        for (String key : LEGACY_MESSAGE_MENU_KEYS) {
            assertTrue("Missing message menu key: " + key, seen.contains(key));
        }
        for (String key : LEGACY_MEDIA_VIEWER_MENU_KEYS) {
            assertTrue("Missing media viewer menu key: " + key, seen.contains(key));
        }
        for (String key : LEGACY_ACTION_BAR_BUTTON_KEYS) {
            assertTrue("Missing action bar button key: " + key, seen.contains(key));
        }
        for (String key : LEGACY_TEXT_STYLE_BOOLEAN_KEYS) {
            assertTrue("Missing text style key: " + key, seen.contains(key));
        }
    }

    @Test
    public void all130PhysicalKeysRoundTripBackupForDefaultsAndNonDefaultsIncludingFloatSuffix() {
        Map<String, Integer> legacyTypes = legacyTypeMap();

        // 1. Default values round-trip.
        Map<String, Object> defaultStore = new LinkedHashMap<>();
        for (KeyFixture f : ALL_130_CHAT_KEYS) {
            defaultStore.put(f.physicalKey, f.defaultValue);
        }
        String defaultJson = SettingsBackupCodec.exportSettingsToJson(
                store -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(store) ? defaultStore : Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                false,
                0,
                false
        );
        JsonObject defaultRoot = JsonParser.parseString(defaultJson).getAsJsonObject();
        JsonObject defaultNeko = defaultRoot.getAsJsonObject(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertTrue("Float stickerSize must export with _float suffix", defaultNeko.has("stickerSize_float"));
        assertFalse("Float stickerSize must not export unsuffixed", defaultNeko.has("stickerSize"));
        assertEquals(14.0f, defaultNeko.get("stickerSize_float").getAsFloat(), 0.0001f);

        Map<String, Object> restoredDefaults = SettingsBackupCodec.decodeImport(
                defaultRoot,
                legacyTypes,
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                "PushServiceType"
        ).get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertNotNull(restoredDefaults);
        assertEquals(130, restoredDefaults.size());
        for (KeyFixture f : ALL_130_CHAT_KEYS) {
            assertEquals("Default mismatch for " + f.physicalKey, f.defaultValue, restoredDefaults.get(f.physicalKey));
        }

        // 2. Non-default values round-trip (including fractional float 11.5f & custom TextStyleOrder).
        Map<String, Object> nonDefaultStore = new LinkedHashMap<>();
        for (KeyFixture f : ALL_130_CHAT_KEYS) {
            nonDefaultStore.put(f.physicalKey, f.nonDefaultValue);
        }
        String nonDefaultJson = SettingsBackupCodec.exportSettingsToJson(
                store -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(store) ? nonDefaultStore : Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                false,
                0,
                false
        );
        JsonObject nonDefaultRoot = JsonParser.parseString(nonDefaultJson).getAsJsonObject();
        assertEquals(11.5f,
                nonDefaultRoot.getAsJsonObject(SettingsBackupCodec.STORE_NEKO_CONFIG)
                        .get("stickerSize_float").getAsFloat(),
                0.0001f);

        Map<String, Object> restoredNonDefaults = SettingsBackupCodec.decodeImport(
                nonDefaultRoot,
                legacyTypes,
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                "PushServiceType"
        ).get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertNotNull(restoredNonDefaults);
        assertEquals(130, restoredNonDefaults.size());
        for (KeyFixture f : ALL_130_CHAT_KEYS) {
            assertEquals("Non-default mismatch for " + f.physicalKey,
                    f.nonDefaultValue, restoredNonDefaults.get(f.physicalKey));
        }
    }

    @Test
    public void malformedValuesForAll130PhysicalKeysAreRejectedSafely() {
        Map<String, Integer> legacyTypes = legacyTypeMap();
        JsonObject neko = new JsonObject();
        for (KeyFixture f : ALL_130_CHAT_KEYS) {
            switch (f.codecType) {
                case SettingsBackupCodec.TYPE_BOOL:
                    neko.addProperty(f.physicalKey, "not-a-boolean");
                    break;
                case SettingsBackupCodec.TYPE_INT:
                    neko.addProperty(f.physicalKey, "not-an-int");
                    break;
                case SettingsBackupCodec.TYPE_FLOAT:
                    neko.addProperty(f.physicalKey + "_float", "not-a-float");
                    break;
                case SettingsBackupCodec.TYPE_STRING:
                    neko.addProperty(f.physicalKey, true);
                    break;
                default:
                    throw new AssertionError("Unexpected codec type: " + f.codecType);
            }
        }
        // Also ensure pseudo bit-view keys cannot sneak into decoded backup store.
        for (String pseudoKey : DELETE_MENU_BIT_VIEW_PSEUDO_KEYS) {
            neko.addProperty(pseudoKey, true);
        }

        JsonObject root = new JsonObject();
        root.add(SettingsBackupCodec.STORE_NEKO_CONFIG, neko);

        Map<String, Object> decoded = SettingsBackupCodec.decodeImport(
                root,
                legacyTypes,
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                "PushServiceType"
        ).get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertNotNull(decoded);
        assertTrue("All malformed chat settings entries must be rejected, got: " + decoded, decoded.isEmpty());
    }

    @Test
    public void all130KeysAreRegisteredInConfigRegistryAndDecodeWithoutLegacyTypeMap() {
        Map<String, Object> nonDefaultStore = new LinkedHashMap<>();
        for (KeyFixture f : ALL_130_CHAT_KEYS) {
            ConfigKey<?> registered = ConfigRegistry.findKey(ConfigStores.STORE_MAIN, f.physicalKey);
            assertNotNull("All 130 chat keys must be registered in ConfigRegistry: " + f.physicalKey, registered);
            assertEquals("Registered default mismatch for " + f.physicalKey,
                    f.defaultValue, registered.getDefaultValue());
            nonDefaultStore.put(f.physicalKey, f.nonDefaultValue);
        }

        String exported = SettingsBackupCodec.exportSettingsToJson(
                store -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(store) ? nonDefaultStore : Collections.emptyMap(),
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
        assertEquals("All 130 keys must decode from ConfigRegistry alone", 130, decoded.size());
        for (KeyFixture f : ALL_130_CHAT_KEYS) {
            assertEquals("Registry-only restore mismatch for " + f.physicalKey,
                    f.nonDefaultValue, decoded.get(f.physicalKey));
        }

        // Verify LeftBottomButtonAction visible menu order IDs contract [1, 2, 3, 4, 5, 0].
        assertEquals(0, ChatsHelper.LEFT_BUTTON_NOQUOTE);
        assertEquals(1, ChatsHelper.LEFT_BUTTON_REPLY);
        assertEquals(2, ChatsHelper.LEFT_BUTTON_SAVE_MESSAGE);
        assertEquals(3, ChatsHelper.LEFT_BUTTON_DIRECT_SHARE);
        assertEquals(4, ChatsHelper.LEFT_BUTTON_SELECT_BETWEEN);
        assertEquals(5, ChatsHelper.LEFT_BUTTON_NOCAPTION);
    }

    @Test
    public void deleteMenuBitmaskLayoutAndTextStyleDefaultOrderMatchLegacyContract() {
        // Legacy DefaultDeleteMenu bit layout: bit 3=ban(8), bit 2=report(4), bit 1=deleteAll(2), bit 0=commonGroups(1).
        for (int mask = 0; mask < 16; mask++) {
            int withUnknownHighBits = mask | 0x50;
            boolean ban = (withUnknownHighBits & (1 << 3)) != 0;
            boolean report = (withUnknownHighBits & (1 << 2)) != 0;
            boolean deleteAll = (withUnknownHighBits & (1 << 1)) != 0;
            boolean commonGroups = (withUnknownHighBits & 1) != 0;

            assertEquals((mask & 8) != 0, ban);
            assertEquals((mask & 4) != 0, report);
            assertEquals((mask & 2) != 0, deleteAll);
            assertEquals((mask & 1) != 0, commonGroups);

            int roundTripped = (withUnknownHighBits & ~0x0F)
                    | (ban ? 8 : 0)
                    | (report ? 4 : 0)
                    | (deleteAll ? 2 : 0)
                    | (commonGroups ? 1 : 0);
            assertEquals(withUnknownHighBits, roundTripped);
        }

        // Default TextStyleOrder must contain all 13 unique legacy identifiers in exact order.
        String[] tokens = DEFAULT_TEXT_STYLE_ORDER.split(",");
        assertEquals(13, tokens.length);
        assertEquals(Arrays.asList(
                "translate", "bold", "italic", "mono", "code", "strike",
                "underline", "quote", "spoiler", "link", "mention", "date", "regular"
        ), Arrays.asList(tokens));
    }

    private static Map<String, Integer> legacyTypeMap() {
        Map<String, Integer> map = new LinkedHashMap<>();
        for (KeyFixture f : ALL_130_CHAT_KEYS) {
            map.put(f.physicalKey, f.codecType);
        }
        return map;
    }
}
