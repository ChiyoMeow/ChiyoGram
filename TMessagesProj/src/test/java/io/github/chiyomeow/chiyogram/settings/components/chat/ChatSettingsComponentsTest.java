package io.github.chiyomeow.chiyogram.settings.components.chat;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.features.messages.ChatBehaviorConfig;
import io.github.chiyomeow.chiyogram.features.messages.MessageBehaviorConfig;
import io.github.chiyomeow.chiyogram.features.messages.menus.DeleteMenuDefaults;
import io.github.chiyomeow.chiyogram.features.messages.menus.TextStyleConfig;

/**
 * Unit tests for Step 08 of Phase 5C.1: {@link ExpandableCheckGroup}, {@link TextStyleEditorDialog}
 * reorder semantics, and {@link ChatMenuDialogs#DELETE_MENU_FLAG_SPECS}.
 */
public class ChatSettingsComponentsTest {

    @Before
    public void setUp() {
        Map<String, ConfigStores.InMemoryConfigStore> stores = new HashMap<>();
        ConfigStores.setFactoryForTesting(name ->
                stores.computeIfAbsent(name, ConfigStores.InMemoryConfigStore::new));
        ChatBehaviorConfig.registerAll();
        MessageBehaviorConfig.registerAll();
        DeleteMenuDefaults.registerAll();
        TextStyleConfig.registerAll();
    }

    @After
    public void tearDown() {
        ConfigStores.resetForTesting();
    }

    @Test
    public void expandableCheckGroupMatchesLegacyBadgeAndBulkToggleSemantics() {
        List<ExpandableCheckGroup.ChildSpec> premiumChildren = Arrays.asList(
                new ExpandableCheckGroup.ChildSpec(1, ChatBehaviorConfig.KEY_PREMIUM_ITEM_EMOJI_STATUS, ChatBehaviorConfig.PREMIUM_ITEM_EMOJI_STATUS, 0),
                new ExpandableCheckGroup.ChildSpec(2, ChatBehaviorConfig.KEY_PREMIUM_ITEM_EMOJI_IN_REPLIES, ChatBehaviorConfig.PREMIUM_ITEM_EMOJI_IN_REPLIES, 0),
                new ExpandableCheckGroup.ChildSpec(3, ChatBehaviorConfig.KEY_PREMIUM_ITEM_CUSTOM_COLOR_IN_REPLIES, ChatBehaviorConfig.PREMIUM_ITEM_CUSTOM_COLOR_IN_REPLIES, 0),
                new ExpandableCheckGroup.ChildSpec(4, ChatBehaviorConfig.KEY_PREMIUM_ITEM_CUSTOM_WALLPAPER, ChatBehaviorConfig.PREMIUM_ITEM_CUSTOM_WALLPAPER, 0),
                new ExpandableCheckGroup.ChildSpec(5, ChatBehaviorConfig.KEY_PREMIUM_ITEM_VIDEO_AVATAR, ChatBehaviorConfig.PREMIUM_ITEM_VIDEO_AVATAR, 0),
                new ExpandableCheckGroup.ChildSpec(6, ChatBehaviorConfig.KEY_PREMIUM_ITEM_STAR_IN_REACTIONS, ChatBehaviorConfig.PREMIUM_ITEM_STAR_IN_REACTIONS, 0),
                new ExpandableCheckGroup.ChildSpec(7, ChatBehaviorConfig.KEY_PREMIUM_ITEM_STICKER_EFFECTS, ChatBehaviorConfig.PREMIUM_ITEM_STICKER_EFFECTS, 0),
                new ExpandableCheckGroup.ChildSpec(8, ChatBehaviorConfig.KEY_PREMIUM_ITEM_BOOSTS, ChatBehaviorConfig.PREMIUM_ITEM_BOOSTS, 0)
        );

        assertEquals("8/8", ExpandableCheckGroup.formatBadge(premiumChildren));
        assertTrue(ExpandableCheckGroup.isGroupChecked(premiumChildren));
        assertFalse(ExpandableCheckGroup.nextBulkToggleValue(premiumChildren));

        // Partial selection: switch remains checked, bulk toggle turns all OFF.
        ChatBehaviorConfig.PREMIUM_ITEM_EMOJI_IN_REPLIES.set(false);
        ChatBehaviorConfig.PREMIUM_ITEM_BOOSTS.set(false);
        assertEquals("6/8", ExpandableCheckGroup.formatBadge(premiumChildren));
        assertTrue(ExpandableCheckGroup.isGroupChecked(premiumChildren));
        assertFalse(ExpandableCheckGroup.applyBulkToggle(premiumChildren));
        assertEquals("0/8", ExpandableCheckGroup.formatBadge(premiumChildren));
        assertFalse(ExpandableCheckGroup.isGroupChecked(premiumChildren));

        // When 0 selected, bulk toggle turns all ON.
        assertTrue(ExpandableCheckGroup.applyBulkToggle(premiumChildren));
        assertEquals("8/8", ExpandableCheckGroup.formatBadge(premiumChildren));

        // 2-item DisableSwipeToNext group starts 0/2.
        List<ExpandableCheckGroup.ChildSpec> swipeChildren = Arrays.asList(
                new ExpandableCheckGroup.ChildSpec(10, MessageBehaviorConfig.KEY_DISABLE_SWIPE_TO_NEXT_CHANNEL, MessageBehaviorConfig.DISABLE_SWIPE_TO_NEXT_CHANNEL, 0),
                new ExpandableCheckGroup.ChildSpec(11, MessageBehaviorConfig.KEY_DISABLE_SWIPE_TO_NEXT_TOPIC, MessageBehaviorConfig.DISABLE_SWIPE_TO_NEXT_TOPIC, 0)
        );
        assertEquals("0/2", ExpandableCheckGroup.formatBadge(swipeChildren));
        assertFalse(ExpandableCheckGroup.isGroupChecked(swipeChildren));
        assertTrue(ExpandableCheckGroup.applyBulkToggle(swipeChildren));
        assertEquals("2/2", ExpandableCheckGroup.formatBadge(swipeChildren));
        MessageBehaviorConfig.DISABLE_SWIPE_TO_NEXT_TOPIC.set(false);
        assertEquals("1/2", ExpandableCheckGroup.formatBadge(swipeChildren));
        assertTrue(ExpandableCheckGroup.isGroupChecked(swipeChildren));
    }

    @Test
    public void textStyleEditorMoveItemAndDeleteMenuFlagSpecsAreExact() {
        List<String> order = new ArrayList<>(TextStyleConfig.DEFAULT_ORDER_IDS);
        assertTrue(TextStyleEditorDialog.moveItem(order, 0, 2));
        assertEquals("bold", order.get(0));
        assertEquals("italic", order.get(1));
        assertEquals("translate", order.get(2));
        assertFalse(TextStyleEditorDialog.moveItem(order, 2, 2));
        assertFalse(TextStyleEditorDialog.moveItem(order, -1, 2));
        assertFalse(TextStyleEditorDialog.moveItem(order, 0, 99));

        assertEquals(4, ChatMenuDialogs.DELETE_MENU_FLAG_SPECS.size());
        assertEquals(DeleteMenuDefaults.MASK_BAN_USERS, ChatMenuDialogs.DELETE_MENU_FLAG_SPECS.get(0).mask());
        assertEquals(DeleteMenuDefaults.MASK_REPORT_SPAM, ChatMenuDialogs.DELETE_MENU_FLAG_SPECS.get(1).mask());
        assertEquals(DeleteMenuDefaults.MASK_DELETE_ALL, ChatMenuDialogs.DELETE_MENU_FLAG_SPECS.get(2).mask());
        assertEquals(DeleteMenuDefaults.MASK_DO_ACTIONS_IN_COMMON_GROUPS, ChatMenuDialogs.DELETE_MENU_FLAG_SPECS.get(3).mask());
    }
}
