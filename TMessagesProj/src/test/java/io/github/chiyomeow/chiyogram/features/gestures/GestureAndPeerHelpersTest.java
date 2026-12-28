package io.github.chiyomeow.chiyogram.features.gestures;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.JsonParser;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.telegram.messenger.R;
import org.telegram.tgnet.TLRPC;

import java.util.Collections;
import java.util.Map;

import io.github.chiyomeow.chiyogram.core.config.ConfigRegistry;
import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.features.appearance.peer.LocalPeerAppearanceConfig;
import io.github.chiyomeow.chiyogram.features.appearance.peer.LocalPeerColorHelper;
import io.github.chiyomeow.chiyogram.features.appearance.peer.LocalPremiumStatusHelper;
import io.github.chiyomeow.chiyogram.settings.backup.LegacyConfigPolicies;
import io.github.chiyomeow.chiyogram.settings.backup.SettingsBackupCodec;

/**
 * Pure-JVM tests for {@link DoubleTapAction}, {@link GestureConfig},
 * {@link LocalPeerColorHelper}, and {@link LocalPremiumStatusHelper}.
 */
public class GestureAndPeerHelpersTest {

    private ConfigStores.InMemoryConfigStore mainStore;

    @Before
    public void setUp() {
        mainStore = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAIN);
        ConfigStores.setFactoryForTesting(name -> mainStore);
        ConfigRegistry.clearForTesting();
        GestureConfig.registerAll();
        LocalPeerAppearanceConfig.registerAll();
        LegacyConfigPolicies.registerAll();
        LocalPeerColorHelper.clearCacheForTesting();
        LocalPremiumStatusHelper.clearCacheForTesting();
    }

    @After
    public void tearDown() {
        LocalPeerColorHelper.clearCacheForTesting();
        LocalPremiumStatusHelper.clearCacheForTesting();
        ConfigRegistry.clearForTesting();
        ConfigStores.resetForTesting();
    }

    @Test
    public void doubleTapActionValidatesBoundsAndMapsResources() {
        assertTrue(DoubleTapAction.isValid(DoubleTapAction.NONE));
        assertTrue(DoubleTapAction.isValid(DoubleTapAction.DELETE));
        assertFalse(DoubleTapAction.isValid(-1));
        assertFalse(DoubleTapAction.isValid(11));

        assertEquals(R.string.TranslateMessage, DoubleTapAction.getActionNameResId(DoubleTapAction.TRANSLATE));
        assertEquals(R.string.Edit, DoubleTapAction.getActionNameResId(DoubleTapAction.EDIT));
        assertEquals(R.string.TranslateMessageLLM, DoubleTapAction.getActionNameResId(DoubleTapAction.TRANSLATE_LLM));
        assertEquals(DoubleTapAction.TRANSLATE, GestureConfig.DOUBLE_TAP_ACTION.get().intValue());
        assertEquals(DoubleTapAction.EDIT, GestureConfig.DOUBLE_TAP_ACTION_OUT.get().intValue());
    }

    @Test
    public void localPeerColorHelperIsolatesUsersAndMigratesLegacyKey() {
        LocalPeerColorHelper.saveForUser(101L, new LocalPeerColorHelper.LocalQuoteColorData(5, 9001L, 2, 9002L));
        LocalPeerColorHelper.clearCacheForTesting();

        LocalPeerColorHelper.LocalQuoteColorData u1 = LocalPeerColorHelper.getDataForUser(101L);
        assertNotNull(u1);
        assertEquals(Integer.valueOf(5), u1.colorId());
        assertEquals(Long.valueOf(9001L), u1.emojiId());
        assertEquals(Integer.valueOf(2), u1.profileColorId());
        assertEquals(Long.valueOf(9002L), u1.profileEmojiId());

        // User 202 has no per-user key, so it migrates from legacy key ONCE and consumes legacy key.
        LocalPeerAppearanceConfig.LEGACY_LOCAL_QUOTE_COLOR_DATA.set("{\"colorId\":3,\"profileColorId\":7}");
        LocalPeerColorHelper.LocalQuoteColorData u2 = LocalPeerColorHelper.getDataForUser(202L);
        assertNotNull(u2);
        assertEquals(Integer.valueOf(3), u2.colorId());
        assertNull(u2.emojiId());
        assertEquals(Integer.valueOf(7), u2.profileColorId());
        assertTrue(mainStore.contains("useLocalQuoteColorData_202"));

        // Clearing User 202 persists empty string and MUST NOT resurrect legacy data on cold restart,
        // and another account (User 203) MUST NOT inherit User 202's migrated legacy data.
        LocalPeerColorHelper.saveForUser(202L, null);
        LocalPeerColorHelper.clearCacheForTesting();
        assertNull(LocalPeerColorHelper.getDataForUser(202L));
        assertNull(LocalPeerColorHelper.getDataForUser(203L));
    }

    @Test
    public void localPremiumStatusHelperHonorsExpiryEmptyClearAndLegacyMigration() {
        TLRPC.TL_emojiStatus status = new TLRPC.TL_emojiStatus();
        status.document_id = 555666777L;
        status.flags = 1;
        status.until = 2000;
        LocalPremiumStatusHelper.saveForUser(303L, status);
        LocalPremiumStatusHelper.clearCacheForTesting();

        assertEquals(Long.valueOf(555666777L), LocalPremiumStatusHelper.getActiveDocumentIdForUser(303L, 1999L));
        assertNull(LocalPremiumStatusHelper.getActiveDocumentIdForUser(303L, 2000L));
        assertNull(LocalPremiumStatusHelper.getActiveDocumentIdForUser(303L, 2500L));

        // Empty status clears per-user entry.
        LocalPremiumStatusHelper.saveForUser(303L, new TLRPC.TL_emojiStatusEmpty());
        LocalPremiumStatusHelper.clearCacheForTesting();
        assertNull(LocalPremiumStatusHelper.getActiveDocumentIdForUser(303L, 1000L));

        // Legacy migration populates User 404 ONCE and clears the legacy global slot.
        LocalPeerAppearanceConfig.LEGACY_LOCAL_EMOJI_STATUS_DATA.set("{\"documentId\":12}");
        assertEquals(Long.valueOf(12L), LocalPremiumStatusHelper.getActiveDocumentIdForUser(404L, 5000L));
        assertTrue(mainStore.contains("useLocalEmojiStatusData_404"));

        // Clearing User 404 MUST survive cold start (never resurrects legacy 12) and User 505 stays null.
        LocalPremiumStatusHelper.saveForUser(404L, new TLRPC.TL_emojiStatusEmpty());
        LocalPremiumStatusHelper.clearCacheForTesting();
        assertNull("Cleared status must not resurrect after cold start",
                LocalPremiumStatusHelper.getActiveDocumentIdForUser(404L, 5000L));
        assertNull("Other account must not inherit consumed legacy status",
                LocalPremiumStatusHelper.getActiveDocumentIdForUser(505L, 5000L));

        // Even if legacy data still existed when a user explicitly cleared before first read,
        // store.contains(userKey) prevents resurrection after restart.
        LocalPeerAppearanceConfig.LEGACY_LOCAL_EMOJI_STATUS_DATA.set("{\"documentId\":99}");
        LocalPremiumStatusHelper.saveForUser(606L, null);
        LocalPremiumStatusHelper.clearCacheForTesting();
        assertNull(LocalPremiumStatusHelper.getActiveDocumentIdForUser(606L, 5000L));
    }

    @Test
    public void localPeerDynamicKeysValidateInBackupImport() {
        String json = "{\"nkmrcfg\":{"
                + "\"useLocalQuoteColorData_777\":\"{\\\"colorId\\\":4}\","
                + "\"useLocalEmojiStatusData_777\":\"{\\\"documentId\\\":123}\","
                + "\"useLocalQuoteColorData_bad\":\"{}\","
                + "\"useLocalEmojiStatusData_888\":999"
                + "}}";
        Map<String, Object> restored = SettingsBackupCodec.decodeImport(
                JsonParser.parseString(json).getAsJsonObject(),
                Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                "PushServiceType"
        ).get(ConfigStores.STORE_MAIN);

        assertEquals("{\"colorId\":4}", restored.get("useLocalQuoteColorData_777"));
        assertEquals("{\"documentId\":123}", restored.get("useLocalEmojiStatusData_777"));
        assertFalse(restored.containsKey("useLocalQuoteColorData_bad"));
        assertFalse(restored.containsKey("useLocalEmojiStatusData_888"));
    }
}
