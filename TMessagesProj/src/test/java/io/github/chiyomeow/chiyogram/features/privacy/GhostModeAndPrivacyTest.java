package io.github.chiyomeow.chiyogram.features.privacy;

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
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.Vector;
import org.telegram.tgnet.tl.TL_account;
import org.telegram.tgnet.tl.TL_stories;

import io.github.chiyomeow.chiyogram.core.config.ConfigStores;
import io.github.chiyomeow.chiyogram.features.privacy.exclusions.SaveDeletedConfig;
import io.github.chiyomeow.chiyogram.features.privacy.exclusions.SaveDeletedPreferences;
import io.github.chiyomeow.chiyogram.features.privacy.ghostmode.GhostConfig;
import io.github.chiyomeow.chiyogram.features.privacy.ghostmode.GhostModeController;
import io.github.chiyomeow.chiyogram.features.privacy.ghostmode.GhostModePreferences;
import io.github.chiyomeow.chiyogram.features.privacy.ghostmode.GhostState;
import io.github.chiyomeow.chiyogram.settings.backup.LegacyConfigPolicies;
import io.github.chiyomeow.chiyogram.settings.backup.SettingsBackupCodec;

/**
 * Unit tests for Phase 5B privacy & Ghost Mode core:
 * atomic GhostConfig toggle & lock invariants, versioned per-account/dialog exclusions,
 * request-bound read/delete permissions, and RPC interception callback contracts.
 */
public class GhostModeAndPrivacyTest {

    private ConfigStores.InMemoryConfigStore mainStore;

    @Before
    public void setUp() {
        Map<String, ConfigStores.InMemoryConfigStore> stores = new HashMap<>();
        mainStore = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAIN);
        stores.put(ConfigStores.STORE_MAIN, mainStore);
        ConfigStores.setFactoryForTesting(name ->
                stores.computeIfAbsent(name, ConfigStores.InMemoryConfigStore::new));
        GhostConfig.registerAll();
        SaveDeletedConfig.registerAll();
        GhostModePreferences.registerDynamicRules();
        SaveDeletedPreferences.registerDynamicRules();
        GhostModePreferences.invalidateCache();
        SaveDeletedPreferences.invalidateCache();
        GhostState.resetForTesting();
        LegacyConfigPolicies.registerAll();
    }

    @After
    public void tearDown() {
        GhostModePreferences.invalidateCache();
        SaveDeletedPreferences.invalidateCache();
        GhostState.resetForTesting();
        ConfigStores.resetForTesting();
    }

    @Test
    public void ghostConfigToggleLocksAndOfflineStatusCalculationBehaveCorrectly() {
        assertFalse(GhostConfig.isGhostModeActive());
        assertEquals(0, GhostConfig.getSelectedCoreSwitchCount());

        // Lock ONLINE_PACKETS at true (non-ghost), then enable Ghost Mode.
        assertTrue(GhostConfig.trySetLocked(GhostConfig.CoreSwitch.ONLINE_PACKETS, true));
        boolean enabled = GhostConfig.toggleGhostModeState();
        assertTrue(enabled);
        assertTrue(GhostConfig.isGhostModeActive());
        assertTrue("Locked ONLINE_PACKETS must remain true", GhostConfig.SEND_ONLINE_PACKETS.get());
        assertFalse(GhostConfig.SEND_READ_MESSAGE_PACKETS.get());
        assertFalse(GhostConfig.SEND_READ_STORIES_PACKETS.get());
        assertFalse(GhostConfig.SEND_UPLOAD_PROGRESS.get());
        assertTrue(GhostConfig.SEND_OFFLINE_PACKET_AFTER_ONLINE.get());
        assertTrue("Enabling Ghost Mode must request offline=true",
                GhostConfig.shouldSendOfflineAfterToggle(true));

        // Disable Ghost Mode -> unlocked switches restore, offline=false (go online).
        boolean disabled = GhostConfig.toggleGhostModeState();
        assertFalse(disabled);
        assertFalse(GhostConfig.isGhostModeActive());
        assertFalse("Disabling Ghost Mode with online packets enabled must request offline=false",
                GhostConfig.shouldSendOfflineAfterToggle(false));

        // Lock 4 switches -> 5th lock must be rejected.
        assertTrue(GhostConfig.trySetLocked(GhostConfig.CoreSwitch.READ_MESSAGE_PACKETS, true));
        assertTrue(GhostConfig.trySetLocked(GhostConfig.CoreSwitch.READ_STORIES_PACKETS, true));
        assertTrue(GhostConfig.trySetLocked(GhostConfig.CoreSwitch.UPLOAD_PROGRESS, true));
        assertEquals(4, GhostConfig.getLockedCoreSwitchCount());
        assertFalse("5th lock must be refused",
                GhostConfig.trySetLocked(GhostConfig.CoreSwitch.OFFLINE_AFTER_ONLINE, true));
        assertFalse(GhostConfig.canModifyKey(GhostConfig.KEY_SEND_ONLINE_PACKETS, false));
        assertFalse(GhostConfig.canModifyKey(GhostConfig.KEY_SEND_OFFLINE_PACKET_AFTER_ONLINE_LOCKED, true));

        // Edge case: even if external storage forcibly sets all 5 locks=true while all toggles are OFF,
        // isGhostModeActive() must NOT blindly return true.
        mainStore.putBoolean(GhostConfig.KEY_SEND_OFFLINE_PACKET_AFTER_ONLINE_LOCKED, true);
        assertFalse("All 5 locked & OFF must report ghost inactive", GhostConfig.isGhostModeActive());
    }

    @Test
    public void silentMessageModeMigrationDynamicEvaluationAndBackupReconciliation() {
        // Legacy boolean true migrates to SILENT_SEND_ALWAYS.
        mainStore.putBoolean(GhostConfig.KEY_SILENT_MESSAGE_BY_DEFAULT, true);
        GhostConfig.migrateLegacy();
        assertEquals(GhostConfig.SILENT_SEND_ALWAYS, GhostConfig.SILENT_MESSAGE_BY_DEFAULT_MODE.get().intValue());
        assertTrue(GhostConfig.isSilentMessageByDefaultEffective());

        // Dynamic IN_GHOST_MODE tracks GhostConfig.isGhostModeActive().
        GhostConfig.setSilentMessageByDefaultMode(GhostConfig.SILENT_SEND_IN_GHOST_MODE);
        assertFalse(GhostConfig.SILENT_MESSAGE_BY_DEFAULT.get());
        assertFalse(GhostConfig.isSilentMessageByDefaultEffective());
        GhostConfig.setGhostMode(true);
        assertTrue(GhostConfig.isSilentMessageByDefaultEffective());
        GhostConfig.setGhostMode(false);
        assertFalse(GhostConfig.isSilentMessageByDefaultEffective());

        // Crafted backup trying to lock all 5 switches must be clamped to <= 4 locks.
        JsonObject crafted = JsonParser.parseString(
                "{\"nkmrcfg\":{"
                        + "\"sendReadMessagePacketsLocked\":true,"
                        + "\"sendReadStoriesPacketsLocked\":true,"
                        + "\"sendOnlinePacketsLocked\":true,"
                        + "\"sendUploadProgressLocked\":true,"
                        + "\"sendOfflinePacketAfterOnlineLocked\":true,"
                        + "\"SilentMessageByDefaultMode\":2,"
                        + "\"SilentMessageByDefault\":false"
                        + "}}"
        ).getAsJsonObject();
        SettingsBackupCodec.ImportPlan plan = SettingsBackupCodec.planImport(
                crafted,
                Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                "PushServiceType",
                store -> Collections.emptyMap()
        );
        Map<String, Object> restored = plan.decodedByStore.get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertNotNull(restored);
        assertEquals(Boolean.TRUE, restored.get(GhostConfig.KEY_SILENT_MESSAGE_BY_DEFAULT));
        int lockedInRestored = 0;
        for (GhostConfig.CoreSwitch sw : GhostConfig.CoreSwitch.values()) {
            if (Boolean.TRUE.equals(restored.get(sw.lockedKey.getKey()))) {
                lockedInRestored++;
            }
        }
        assertTrue("Backup must never leave more than 4 core switches locked",
                lockedInRestored <= GhostConfig.MAX_LOCKED_SWITCHES);
    }

    @Test
    public void ghostAndSaveExclusionsIsolateAccountsDialogTypesAndOverrideLegacyV1() {
        long accountA = 10001L;
        long accountB = 20002L;
        long userDialog = 123L;
        long groupDialog = -123L;
        long secretDialog = 0x4000000000000000L | 123L;

        // 1. User 123 vs Group -123 vs Secret Chat 123 MUST NOT collide within or across accounts.
        GhostModePreferences.setReadExcludedForUser(accountA, userDialog, true);
        assertTrue(GhostModePreferences.isReadExcludedForUser(accountA, userDialog));
        assertFalse("Group -123 must not inherit User 123 exclusion",
                GhostModePreferences.isReadExcludedForUser(accountA, groupDialog));
        assertFalse("Secret chat 123 must not inherit User 123 exclusion",
                GhostModePreferences.isReadExcludedForUser(accountA, secretDialog));
        assertFalse("Account B must not inherit Account A exclusion",
                GhostModePreferences.isReadExcludedForUser(accountB, userDialog));

        SaveDeletedPreferences.setExcludedForUser(accountA, groupDialog, true);
        assertTrue(SaveDeletedPreferences.isExcludedForUser(accountA, groupDialog));
        assertFalse(SaveDeletedPreferences.isExcludedForUser(accountA, userDialog));
        assertFalse(SaveDeletedPreferences.isExcludedForUser(accountA, secretDialog));
        assertFalse(SaveDeletedPreferences.isExcludedForUser(accountB, groupDialog));

        // 2. Legacy v1 fallback works on read, and explicit v2=false overrides v1 ONLY for that account.
        mainStore.putBoolean(GhostModePreferences.LEGACY_READ_EXCLUSION_PREFIX + "777", true);
        mainStore.putBoolean(SaveDeletedPreferences.LEGACY_EXCLUSION_PREFIX + "888", true);
        GhostModePreferences.invalidateCache();
        SaveDeletedPreferences.invalidateCache();

        assertTrue("Account A falls back to legacy v1 read exclusion",
                GhostModePreferences.isReadExcludedForUser(accountA, -777L));
        assertTrue("Account B falls back to legacy v1 read exclusion",
                GhostModePreferences.isReadExcludedForUser(accountB, -777L));
        assertTrue(SaveDeletedPreferences.isExcludedForUser(accountA, -888L));
        assertTrue(SaveDeletedPreferences.isExcludedForUser(accountB, -888L));

        // Account A explicitly disables exclusion -> v2=false overrides v1 for Account A only!
        GhostModePreferences.setReadExcludedForUser(accountA, -777L, false);
        SaveDeletedPreferences.setExcludedForUser(accountA, -888L, false);

        assertFalse("Explicit v2=false must override legacy v1=true for Account A",
                GhostModePreferences.isReadExcludedForUser(accountA, -777L));
        assertTrue("Account B must still see legacy v1=true unaffected by Account A",
                GhostModePreferences.isReadExcludedForUser(accountB, -777L));

        assertFalse("Explicit v2=false must override legacy v1=true for Account A save exclusion",
                SaveDeletedPreferences.isExcludedForUser(accountA, -888L));
        assertTrue("Account B must still see legacy v1=true save exclusion",
                SaveDeletedPreferences.isExcludedForUser(accountB, -888L));

        // 3. Backup export + import round-trips v2 keys & cache invalidation reflects restored values.
        String exported = SettingsBackupCodec.exportSettingsToJson(
                store -> SettingsBackupCodec.STORE_NEKO_CONFIG.equals(store) ? mainStore.getAll() : Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                false,
                0,
                false
        );
        JsonObject root = JsonParser.parseString(exported).getAsJsonObject();
        Map<String, Map<String, Object>> decoded = SettingsBackupCodec.decodeImport(
                root,
                Collections.emptyMap(),
                LegacyConfigPolicies.getDeviceSpecificPushKeys(),
                "PushServiceType"
        );
        Map<String, Object> restored = decoded.get(SettingsBackupCodec.STORE_NEKO_CONFIG);
        assertNotNull(restored);
        assertEquals(Boolean.TRUE, restored.get(GhostModePreferences.v2ReadKey(accountA, userDialog)));
        assertEquals(Boolean.FALSE, restored.get(GhostModePreferences.v2ReadKey(accountA, -777L)));
        assertEquals(Boolean.TRUE, restored.get(SaveDeletedPreferences.v2Key(accountA, groupDialog)));
        assertEquals(Boolean.FALSE, restored.get(SaveDeletedPreferences.v2Key(accountA, -888L)));

        // Simulate in-place restore mutating backing store directly, then invalidating caches.
        mainStore.putBoolean(GhostModePreferences.v2ReadKey(accountB, userDialog), true);
        GhostModePreferences.invalidateCache();
        assertTrue("Cache invalidation must surface restored exclusion immediately",
                GhostModePreferences.isReadExcludedForUser(accountB, userDialog));
    }

    @Test
    public void ghostStateBindsReadPermissionsToExactRequestAndIsolatesAccountsOnDeleteAndLogout() {
        Object authorizedReq = new Object();
        Object interleavedReq = new Object();

        GhostState.ReadPermission permit = GhostState.allowReadRequest(0, -100555L, authorizedReq);

        // Interleaved unrelated request on same account/dialog MUST NOT steal the permit.
        assertFalse("Unrelated request must not consume request-bound permit",
                GhostState.consumeReadPermission(0, -100555L, interleavedReq));
        // Same request object on wrong account or wrong dialog MUST NOT consume it.
        assertFalse("Wrong account must not consume request-bound permit",
                GhostState.consumeReadPermission(1, -100555L, authorizedReq));
        assertFalse("Wrong dialog must not consume request-bound permit",
                GhostState.consumeReadPermission(0, -100999L, authorizedReq));

        // Exact (account, dialog, request) consumes it once; second attempt returns false.
        assertTrue("Exact authorized request must consume permit",
                GhostState.consumeReadPermission(0, -100555L, authorizedReq));
        assertFalse("Consumed permit must not be reusable",
                GhostState.consumeReadPermission(0, -100555L, authorizedReq));

        // Revocation cancels pending permit cleanly.
        Object revokedReq = new Object();
        GhostState.ReadPermission revokedPermit = GhostState.allowReadRequest(0, 42L, revokedReq);
        revokedPermit.revoke();
        assertFalse(GhostState.consumeReadPermission(0, 42L, revokedReq));

        // Scoped TTL content-read permit matches only exact (account, messageId).
        GhostState.allowReadMessageContent(0, 777L, 88);
        org.telegram.tgnet.TLRPC.TL_messages_readMessageContents otherContentReq =
                new org.telegram.tgnet.TLRPC.TL_messages_readMessageContents();
        otherContentReq.id.add(99);
        assertFalse(GhostState.consumeReadPermission(0, null, otherContentReq));

        org.telegram.tgnet.TLRPC.TL_messages_readMessageContents matchContentReq =
                new org.telegram.tgnet.TLRPC.TL_messages_readMessageContents();
        matchContentReq.id.add(88);
        assertFalse("Wrong account must not consume TTL content permit",
                GhostState.consumeReadPermission(1, null, matchContentReq));
        assertTrue("Exact account + messageId must consume TTL content permit",
                GhostState.consumeReadPermission(0, null, matchContentReq));
        assertFalse(GhostState.consumeReadPermission(0, null, matchContentReq));

        // Account-scoped delete permissions & logout cleanup.
        GhostState.permitDeleteMessage(0, -100555L, 500);
        assertTrue(GhostState.isDeletePermitted(0, -100555L, 500));
        assertTrue("Multiple checks during one delete flow remain permitted until messageDeleted",
                GhostState.isDeletePermitted(0, -100555L, 500));
        assertFalse("Account 1 must not see Account 0 delete permit",
                GhostState.isDeletePermitted(1, -100555L, 500));
        GhostState.messageDeleted(0, -100555L, 500);
        assertFalse(GhostState.isDeletePermitted(0, -100555L, 500));

        // Account logout clears all pending read, delete, and selection permits for that account only.
        Object reqAcc0 = new Object();
        Object reqAcc1 = new Object();
        GhostState.allowReadRequest(0, 10L, reqAcc0);
        GhostState.allowReadRequest(1, 10L, reqAcc1);
        GhostState.permitDeleteMessage(0, 10L, 1);
        GhostState.permitDeleteMessage(1, 10L, 1);
        GhostState.markHideSelection(0, 10L);
        GhostState.markHideSelection(1, 10L);

        GhostState.clearAccount(0);
        assertFalse(GhostState.consumeReadPermission(0, 10L, reqAcc0));
        assertFalse(GhostState.isDeletePermitted(0, 10L, 1));
        assertFalse(GhostState.consumeHideSelection(0, 10L));

        assertTrue("Account 1 permits must survive Account 0 logout",
                GhostState.consumeReadPermission(1, 10L, reqAcc1));
        assertTrue(GhostState.isDeletePermitted(1, 10L, 1));
        assertTrue(GhostState.consumeHideSelection(1, 10L));
        assertNotNull(permit);
    }

    @Test
    public void interceptedBlockedRpcsSynthesizeSchemaCompatibleResponsesWithoutLeaks() {
        GhostConfig.setGhostMode(true);
        long userId = 10001L;

        // 1. Blocked TL_messages_getMessagesViews (increment=true) MUST return TL_messages_messageViews,
        // NOT TL_messages_affectedMessages (which caused ClassCastException in MessagesController).
        TLRPC.TL_messages_getMessagesViews viewsReq = new TLRPC.TL_messages_getMessagesViews();
        TLRPC.TL_inputPeerChannel channelPeer = new TLRPC.TL_inputPeerChannel();
        channelPeer.channel_id = 987654L;
        viewsReq.peer = channelPeer;
        viewsReq.increment = true;
        AtomicReference<TLObject> viewsResp = new AtomicReference<>();
        GhostModeController.InterceptResult viewsRes = GhostModeController.evaluateInterception(
                0, userId, viewsReq, (r, e) -> viewsResp.set(r), Runnable::run, null, null);
        assertTrue(viewsRes.blockRequest());
        assertTrue("getMessagesViews callback MUST receive TL_messages_messageViews",
                viewsResp.get() instanceof TLRPC.TL_messages_messageViews);

        // Non-incrementing getMessagesViews must NOT be blocked.
        viewsReq.increment = false;
        GhostModeController.InterceptResult nonIncRes = GhostModeController.evaluateInterception(
                0, userId, viewsReq, null, Runnable::run, null, null);
        assertFalse(nonIncRes.blockRequest());

        // 2. Blocked typing requests MUST invoke callback with TL_boolTrue so sendingTypings never leaks.
        TLRPC.TL_messages_setTyping typingReq = new TLRPC.TL_messages_setTyping();
        TLRPC.TL_inputPeerUser userPeer = new TLRPC.TL_inputPeerUser();
        userPeer.user_id = 42L;
        typingReq.peer = userPeer;
        AtomicReference<TLObject> typingResp = new AtomicReference<>();
        GhostModeController.InterceptResult typingRes = GhostModeController.evaluateInterception(
                0, userId, typingReq, (r, e) -> typingResp.set(r), Runnable::run, null, null);
        assertTrue(typingRes.blockRequest());
        assertTrue("Blocked typing request must complete callback with TL_boolTrue",
                typingResp.get() instanceof TLRPC.TL_boolTrue);

        // 3. Blocked encrypted typing uses canonical encrypted dialogId and completes callback.
        TLRPC.TL_messages_setEncryptedTyping encTypingReq = new TLRPC.TL_messages_setEncryptedTyping();
        encTypingReq.peer = new TLRPC.TL_inputEncryptedChat();
        encTypingReq.peer.chat_id = 55;
        AtomicReference<TLObject> encTypingResp = new AtomicReference<>();
        GhostModeController.InterceptResult encTypingRes = GhostModeController.evaluateInterception(
                0, userId, encTypingReq, (r, e) -> encTypingResp.set(r), Runnable::run, null, null);
        assertTrue(encTypingRes.blockRequest());
        assertTrue(encTypingResp.get() instanceof TLRPC.TL_boolTrue);

        // 4. Blocked readHistory returns TL_messages_affectedMessages; blocked story read returns Vector.
        TLRPC.TL_messages_readHistory readReq = new TLRPC.TL_messages_readHistory();
        readReq.peer = userPeer;
        AtomicReference<TLObject> readResp = new AtomicReference<>();
        GhostModeController.InterceptResult readRes = GhostModeController.evaluateInterception(
                0, userId, readReq, (r, e) -> readResp.set(r), Runnable::run, null, null);
        assertTrue(readRes.blockRequest());
        assertTrue(readResp.get() instanceof TLRPC.TL_messages_affectedMessages);

        TL_stories.TL_stories_readStories storyReq = new TL_stories.TL_stories_readStories();
        storyReq.peer = userPeer;
        AtomicReference<TLObject> storyResp = new AtomicReference<>();
        GhostModeController.InterceptResult storyRes = GhostModeController.evaluateInterception(
                0, userId, storyReq, (r, e) -> storyResp.set(r), Runnable::run, null, null);
        assertTrue(storyRes.blockRequest());
        assertTrue(storyResp.get() instanceof Vector);
    }

    @Test
    public void interceptionRespectsRequestBoundPermitsPerAccountExclusionsAndOfflineHooks() {
        GhostConfig.setGhostMode(true);
        long accountA = 10001L;
        long accountB = 20002L;

        TLRPC.TL_inputPeerUser peer42 = new TLRPC.TL_inputPeerUser();
        peer42.user_id = 42L;

        // Request-bound permit allows ONLY the exact permitted request on account 0.
        TLRPC.TL_messages_readHistory permittedRead = new TLRPC.TL_messages_readHistory();
        permittedRead.peer = peer42;
        TLRPC.TL_messages_readHistory otherRead = new TLRPC.TL_messages_readHistory();
        otherRead.peer = peer42;
        GhostState.allowReadRequest(0, 42L, permittedRead);

        assertTrue("Unpermitted interleaved read MUST still be blocked",
                GhostModeController.evaluateInterception(0, accountA, otherRead, null, Runnable::run, null, null)
                        .blockRequest());
        assertFalse("Exact permitted read MUST proceed",
                GhostModeController.evaluateInterception(0, accountA, permittedRead, null, Runnable::run, null, null)
                        .blockRequest());

        // Per-account exclusion: Account A excludes peer 42 from read blocking, Account B does NOT.
        GhostModePreferences.setReadExcludedForUser(accountA, 42L, true);
        assertFalse(GhostModeController.evaluateInterception(0, accountA, otherRead, null, Runnable::run, null, null)
                .blockRequest());
        assertTrue("Account B must remain blocked for peer 42",
                GhostModeController.evaluateInterception(1, accountB, otherRead, null, Runnable::run, null, null)
                        .blockRequest());

        // updateStatus forces offline=true when SEND_ONLINE_PACKETS is false.
        TL_account.updateStatus status = new TL_account.updateStatus();
        status.offline = false;
        GhostModeController.evaluateInterception(0, accountA, status, null, Runnable::run, null, null);
        assertTrue(status.offline);

        // Sending a message invokes read-after-send (when not read-excluded) and offline-after-send hook.
        TLRPC.TL_messages_sendMessage sendMsg = new TLRPC.TL_messages_sendMessage();
        TLRPC.TL_inputPeerUser peer99 = new TLRPC.TL_inputPeerUser();
        peer99.user_id = 99L;
        sendMsg.peer = peer99;
        AtomicBoolean readAfterSendTriggered = new AtomicBoolean(false);
        AtomicBoolean offlineTriggered = new AtomicBoolean(false);
        AtomicBoolean origCallbackTriggered = new AtomicBoolean(false);
        GhostModeController.InterceptResult sendRes = GhostModeController.evaluateInterception(
                0,
                accountA,
                sendMsg,
                (r, e) -> origCallbackTriggered.set(true),
                Runnable::run,
                peer -> readAfterSendTriggered.set(true),
                () -> offlineTriggered.set(true)
        );
        assertFalse(sendRes.blockRequest());
        assertTrue(readAfterSendTriggered.get());
        sendRes.effectiveOnComplete().run(new TLRPC.TL_boolTrue(), null);
        assertTrue(origCallbackTriggered.get());
        assertTrue(offlineTriggered.get());
    }

    @Test
    public void encryptedDialogIdMappingProducesCanonicalEncryptedDialogBit() {
        TLRPC.TL_inputEncryptedChat encPeer = new TLRPC.TL_inputEncryptedChat();
        encPeer.chat_id = 12345;
        Long dialogId = GhostModeController.getDialogId(encPeer);
        assertNotNull(dialogId);
        assertEquals(0x4000000000000000L | 12345L, dialogId.longValue());
    }
}
