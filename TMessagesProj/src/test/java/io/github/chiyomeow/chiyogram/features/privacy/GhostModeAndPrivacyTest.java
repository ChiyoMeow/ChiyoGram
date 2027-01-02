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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.Vector;
import org.telegram.tgnet.TLEnumObject;
import org.telegram.tlgen.*;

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
        TLMethod_messages_readMessageContents otherContentReq =
                new TLMethod_messages_readMessageContents();
        otherContentReq.id.add(99);
        assertFalse(GhostState.consumeReadPermission(0, null, otherContentReq));

        TLMethod_messages_readMessageContents matchContentReq =
                new TLMethod_messages_readMessageContents();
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
        TLMethod_messages_getMessagesViews viewsReq = new TLMethod_messages_getMessagesViews();
        TLGen_InputPeer_inputPeerChannel channelPeer = new TLGen_InputPeer_inputPeerChannel();
        channelPeer.channel_id = 987654L;
        viewsReq.peer = channelPeer;
        viewsReq.increment = true;
        AtomicReference<TLObject> viewsResp = new AtomicReference<>();
        GhostModeController.InterceptResult viewsRes = GhostModeController.evaluateInterception(
                0, userId, viewsReq, (r, e) -> viewsResp.set(r), Runnable::run, null, null);
        assertTrue(viewsRes.blockRequest());
        assertTrue("getMessagesViews callback MUST receive TL_messages_messageViews",
                viewsResp.get() instanceof TLGen_messages_MessageViews);

        // Non-incrementing getMessagesViews must NOT be blocked.
        viewsReq.increment = false;
        GhostModeController.InterceptResult nonIncRes = GhostModeController.evaluateInterception(
                0, userId, viewsReq, null, Runnable::run, null, null);
        assertFalse(nonIncRes.blockRequest());

        // 2. Blocked typing requests MUST invoke callback with TL_boolTrue so sendingTypings never leaks.
        TLMethod_messages_setTyping typingReq = new TLMethod_messages_setTyping();
        TLGen_InputPeer_inputPeerUser userPeer = new TLGen_InputPeer_inputPeerUser();
        userPeer.user_id = 42L;
        typingReq.peer = userPeer;
        AtomicReference<TLObject> typingResp = new AtomicReference<>();
        GhostModeController.InterceptResult typingRes = GhostModeController.evaluateInterception(
                0, userId, typingReq, (r, e) -> typingResp.set(r), Runnable::run, null, null);
        assertTrue(typingRes.blockRequest());
        assertTrue("Blocked typing request must complete callback with TLGen_Bool.boolTrue",
                TLGen_Bool.boolTrue.is(typingResp.get()));

        // 3. Blocked encrypted typing uses canonical encrypted dialogId and completes callback.
        TLMethod_messages_setEncryptedTyping encTypingReq = new TLMethod_messages_setEncryptedTyping();
        encTypingReq.peer = new TLGen_InputEncryptedChat();
        encTypingReq.peer.chat_id = 55;
        AtomicReference<TLObject> encTypingResp = new AtomicReference<>();
        GhostModeController.InterceptResult encTypingRes = GhostModeController.evaluateInterception(
                0, userId, encTypingReq, (r, e) -> encTypingResp.set(r), Runnable::run, null, null);
        assertTrue(encTypingRes.blockRequest());
        assertTrue(TLGen_Bool.boolTrue.is(encTypingResp.get()));

        // 4. Blocked readHistory & messages.readMessageContents return TL_messages_affectedMessages;
        //    blocked channels.readMessageContents returns TL_boolTrue; blocked story read returns Vector.
        TLMethod_messages_readHistory readReq = new TLMethod_messages_readHistory();
        readReq.peer = userPeer;
        AtomicReference<TLObject> readResp = new AtomicReference<>();
        GhostModeController.InterceptResult readRes = GhostModeController.evaluateInterception(
                0, userId, readReq, (r, e) -> readResp.set(r), Runnable::run, null, null);
        assertTrue(readRes.blockRequest());
        assertTrue(readResp.get() instanceof TLGen_messages_AffectedMessages);

        TLMethod_messages_readMessageContents msgContentReq = new TLMethod_messages_readMessageContents();
        msgContentReq.id.add(17);
        AtomicReference<TLObject> msgContentResp = new AtomicReference<>();
        GhostModeController.InterceptResult msgContentRes = GhostModeController.evaluateInterception(
                0, userId, msgContentReq, (r, e) -> msgContentResp.set(r), Runnable::run, null, null);
        assertTrue(msgContentRes.blockRequest());
        assertTrue(msgContentResp.get() instanceof TLGen_messages_AffectedMessages);

        TLMethod_channels_readMessageContents chanContentReq = new TLMethod_channels_readMessageContents();
        chanContentReq.channel = new TLGen_InputChannel_inputChannel();
        chanContentReq.channel.channel_id = 987654L;
        chanContentReq.id.add(17);
        AtomicReference<TLObject> chanContentResp = new AtomicReference<>();
        GhostModeController.InterceptResult chanContentRes = GhostModeController.evaluateInterception(
                0, userId, chanContentReq, (r, e) -> chanContentResp.set(r), Runnable::run, null, null);
        assertTrue(chanContentRes.blockRequest());
        assertTrue("TLMethod_channels_readMessageContents MUST synthesize TLGen_Bool.boolTrue per TLRPC schema",
                TLGen_Bool.boolTrue.is(chanContentResp.get()));

        TLMethod_stories_readStories storyReq = new TLMethod_stories_readStories();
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

        TLGen_InputPeer_inputPeerUser peer42 = new TLGen_InputPeer_inputPeerUser();
        peer42.user_id = 42L;

        // Request-bound permit allows ONLY the exact permitted request on account 0.
        TLMethod_messages_readHistory permittedRead = new TLMethod_messages_readHistory();
        permittedRead.peer = peer42;
        TLMethod_messages_readHistory otherRead = new TLMethod_messages_readHistory();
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
        TLMethod_account_updateStatus status = new TLMethod_account_updateStatus();
        status.offline = false;
        GhostModeController.evaluateInterception(0, accountA, status, null, Runnable::run, null, null);
        assertTrue(status.offline);

        // Sending a message triggers read-after-send ONLY on successful completion (not before send or on error).
        TLRPC.TL_messages_sendMessage sendMsg = new TLRPC.TL_messages_sendMessage();
        TLGen_InputPeer_inputPeerUser peer99 = new TLGen_InputPeer_inputPeerUser();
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
        assertFalse("Read-after-send must NOT fire before send completes", readAfterSendTriggered.get());

        // Failed send must NOT trigger read-after-send.
        TLRPC.TL_error sendErr = new TLRPC.TL_error();
        sendErr.code = 400;
        sendErr.text = "CHAT_WRITE_FORBIDDEN";
        sendRes.effectiveOnComplete().run(null, sendErr);
        assertTrue(origCallbackTriggered.get());
        assertFalse("Failed send must NOT trigger read-after-send", readAfterSendTriggered.get());

        // Successful send triggers read-after-send and offline-after-send.
        origCallbackTriggered.set(false);
        offlineTriggered.set(false);
        GhostModeController.InterceptResult sendOkRes = GhostModeController.evaluateInterception(
                0,
                accountA,
                sendMsg,
                (r, e) -> origCallbackTriggered.set(true),
                Runnable::run,
                peer -> readAfterSendTriggered.set(true),
                () -> offlineTriggered.set(true)
        );
        assertFalse(sendOkRes.blockRequest());
        assertFalse(readAfterSendTriggered.get());
        sendOkRes.effectiveOnComplete().run(new TLEnumObject<>(TLGen_Bool.boolTrue), null);
        assertTrue(origCallbackTriggered.get());
        assertTrue("Successful send MUST trigger read-after-send", readAfterSendTriggered.get());
        assertTrue(offlineTriggered.get());

        // Reaction read-after-send follows the same success-only contract.
        assertFalse("Failed reaction must not trigger read-after-send",
                GhostModeController.shouldMarkReadAfterReactionSuccess(false, 10, peer99, accountA, null, sendErr));
        assertFalse("Bot reaction must not trigger read-after-send",
                GhostModeController.shouldMarkReadAfterReactionSuccess(true, 10, peer99, accountA, new TLEnumObject<>(TLGen_Bool.boolTrue), null));
        assertTrue("Successful user reaction triggers read-after-send",
                GhostModeController.shouldMarkReadAfterReactionSuccess(false, 10, peer99, accountA, new TLEnumObject<>(TLGen_Bool.boolTrue), null));
    }

    @Test
    public void batchContentReadRequiresPermitForEveryMessageIdAndPreservesPermitsOnRejection() {
        GhostConfig.setGhostMode(true);
        long accountUserId = 10001L;

        // Grant permit ONLY for message 17, then request batch [17, 18].
        GhostState.allowReadMessageContent(0, 777L, 17);
        TLMethod_messages_readMessageContents partialBatch = new TLMethod_messages_readMessageContents();
        partialBatch.id.add(17);
        partialBatch.id.add(18);
        GhostModeController.InterceptResult partialRes = GhostModeController.evaluateInterception(
                0, accountUserId, partialBatch, null, Runnable::run, null, null);
        assertTrue("Batch [17, 18] with permit only for [17] MUST be blocked", partialRes.blockRequest());

        // Prior permit for 17 must NOT have been consumed by the rejected batch.
        TLMethod_messages_readMessageContents single17 = new TLMethod_messages_readMessageContents();
        single17.id.add(17);
        GhostModeController.InterceptResult singleRes = GhostModeController.evaluateInterception(
                0, accountUserId, single17, null, Runnable::run, null, null);
        assertFalse("Preserved permit for [17] MUST allow exact single request [17]", singleRes.blockRequest());
        // Consumed once -> cannot be reused.
        assertTrue(GhostModeController.evaluateInterception(
                0, accountUserId, single17, null, Runnable::run, null, null).blockRequest());

        // Channel batch [21, 22]: permit both -> allowed and both atomically consumed.
        long channelId = -555000L;
        GhostState.allowReadMessageContent(0, channelId, 21);
        GhostState.allowReadMessageContent(0, channelId, 22);
        TLMethod_channels_readMessageContents fullChannelBatch = new TLMethod_channels_readMessageContents();
        fullChannelBatch.channel = new TLGen_InputChannel_inputChannel();
        fullChannelBatch.channel.channel_id = 555000L;
        fullChannelBatch.id.add(21);
        fullChannelBatch.id.add(22);
        assertFalse("Fully authorized channel batch [21, 22] MUST proceed",
                GhostModeController.evaluateInterception(
                        0, accountUserId, fullChannelBatch, null, Runnable::run, null, null).blockRequest());
        // Both 21 and 22 must now be consumed.
        TLMethod_channels_readMessageContents check22 = new TLMethod_channels_readMessageContents();
        check22.channel = fullChannelBatch.channel;
        check22.id.add(22);
        assertTrue("Second message ID 22 must also be consumed with the batch",
                GhostModeController.evaluateInterception(
                        0, accountUserId, check22, null, Runnable::run, null, null).blockRequest());
    }

    @Test
    public void encryptedDialogIdMappingProducesCanonicalEncryptedDialogBit() {
        TLGen_InputEncryptedChat encPeer = new TLGen_InputEncryptedChat();
        encPeer.chat_id = 12345;
        Long dialogId = GhostModeController.getDialogId(encPeer);
        assertNotNull(dialogId);
        assertEquals(0x4000000000000000L | 12345L, dialogId.longValue());
    }

    @Test
    public void saveDeletedLegacyExclusionsStayConsistentAcrossUserGroupSupergroupAndEncryptedDialogs() {
        long accountA = 10001L;
        long accountB = 20002L;
        long userId = 123L;
        long groupId = -123L;
        long secretId = 0x4000000000000000L | 123L;

        // Case 1: Legacy v1 exclusion exists; removing group -123 makes list empty AND clears sibling
        // fallback for positive user +123 and secret chat 123 on accountA, while accountB stays unaffected.
        mainStore.putBoolean(SaveDeletedPreferences.LEGACY_EXCLUSION_PREFIX + "123", true);
        SaveDeletedPreferences.invalidateCache();
        assertEquals(Collections.singletonList(123L), SaveDeletedPreferences.getExcludedDialogIdsForUser(accountA));
        assertTrue(SaveDeletedPreferences.isExcludedForUser(accountA, userId));
        assertTrue(SaveDeletedPreferences.isExcludedForUser(accountA, groupId));
        assertTrue(SaveDeletedPreferences.isExcludedForUser(accountA, secretId));

        SaveDeletedPreferences.setExcludedForUser(accountA, groupId, false);
        assertTrue("List must be empty after removing legacy group exclusion",
                SaveDeletedPreferences.getExcludedDialogIdsForUser(accountA).isEmpty());
        assertFalse("Group -123 must be cleared", SaveDeletedPreferences.isExcludedForUser(accountA, groupId));
        assertFalse("Positive user +123 must not silently remain excluded when list is empty",
                SaveDeletedPreferences.isExcludedForUser(accountA, userId));
        assertFalse("Secret chat 123 must not silently remain excluded when list is empty",
                SaveDeletedPreferences.isExcludedForUser(accountA, secretId));
        assertTrue("Account B legacy fallback must remain intact",
                SaveDeletedPreferences.isExcludedForUser(accountB, groupId));
        assertTrue("Account B legacy fallback must remain intact",
                SaveDeletedPreferences.isExcludedForUser(accountB, secretId));

        // Case 2: Legacy v1 exclusion exists; removing positive legacy entry 123 from list UI clears
        // positive, negative, AND secret chat fallback on accountB without leaving secret excluded.
        SaveDeletedPreferences.setExcludedForUser(accountB, userId, false);
        assertTrue(SaveDeletedPreferences.getExcludedDialogIdsForUser(accountB).isEmpty());
        assertFalse(SaveDeletedPreferences.isExcludedForUser(accountB, userId));
        assertFalse(SaveDeletedPreferences.isExcludedForUser(accountB, groupId));
        assertFalse("Secret chat 123 must not remain excluded after removing legacy 123",
                SaveDeletedPreferences.isExcludedForUser(accountB, secretId));

        // Case 3: Re-adding ONLY group -123 excludes ONLY -123 (list=[-123]), leaving +123 & secret false.
        SaveDeletedPreferences.setExcludedForUser(accountA, groupId, true);
        assertEquals(Collections.singletonList(groupId), SaveDeletedPreferences.getExcludedDialogIdsForUser(accountA));
        assertTrue(SaveDeletedPreferences.isExcludedForUser(accountA, groupId));
        assertFalse(SaveDeletedPreferences.isExcludedForUser(accountA, userId));
        assertFalse(SaveDeletedPreferences.isExcludedForUser(accountA, secretId));

        // Case 4: Legacy exact encrypted dialogId key is covered cleanly when removed.
        long secret456 = 0x4000000000000000L | 456L;
        mainStore.putBoolean(SaveDeletedPreferences.LEGACY_EXCLUSION_PREFIX + secret456, true);
        SaveDeletedPreferences.invalidateCache();
        assertTrue(SaveDeletedPreferences.isExcludedForUser(accountA, secret456));
        SaveDeletedPreferences.setExcludedForUser(accountA, secret456, false);
        assertFalse(SaveDeletedPreferences.isExcludedForUser(accountA, secret456));
        assertFalse(SaveDeletedPreferences.getExcludedDialogIdsForUser(accountA).contains(secret456));
    }

    @Test
    public void mergedSupergroupDeletePermitsResolveAndMatchMergeDialogIdConsistently() {
        long supergroupId = -1001234567890L;
        long mergeGroupId = -7654321L;

        // Pre-migration basic group message has peer_id.chat_id == -mergeGroupId.
        long preMigrationTarget = GhostState.resolveDeleteDialogId(supergroupId, mergeGroupId, 7654321L);
        assertEquals(mergeGroupId, preMigrationTarget);
        // Post-migration supergroup message keeps supergroupId.
        long postMigrationTarget = GhostState.resolveDeleteDialogId(supergroupId, mergeGroupId, 0L);
        assertEquals(supergroupId, postMigrationTarget);
        // Multi-select / ChatActivity loadIndex==1 bucket resolves to mergeGroupId, loadIndex==0 to supergroupId.
        assertEquals(mergeGroupId, GhostState.resolveMergedBucketDialogId(supergroupId, mergeGroupId, true));
        assertEquals(supergroupId, GhostState.resolveMergedBucketDialogId(supergroupId, mergeGroupId, false));

        // Permit issued via AlertsCreator for pre-migration message matches ChatActivity & MessagesController check.
        GhostState.permitDeleteMessage(0, preMigrationTarget, 88);
        assertFalse("Primary supergroup ID must not accidentally match pre-migration permit",
                GhostState.isDeletePermitted(0, supergroupId, 88));
        long chatCheckDialogId = GhostState.resolveMergedBucketDialogId(supergroupId, mergeGroupId, true);
        assertTrue("ChatActivity loadIndex=1 check MUST match mergeGroupId permit",
                GhostState.isDeletePermitted(0, chatCheckDialogId, 88));
        GhostState.messageDeleted(0, chatCheckDialogId, 88);
        assertFalse(GhostState.isDeletePermitted(0, mergeGroupId, 88));
    }

    @Test
    public void readAfterSendFreezesUpperBoundAtInterceptTimeAndVerifiesAccountOwnerOnCompletion() {
        GhostConfig.setGhostMode(true);
        long accountA = 10001L;
        long accountB = 20002L;

        TLRPC.TL_messages_sendMessage sendMsg = new TLRPC.TL_messages_sendMessage();
        TLGen_InputPeer_inputPeerUser peer99 = new TLGen_InputPeer_inputPeerUser();
        peer99.user_id = 99L;
        sendMsg.peer = peer99;

        // 1. Incoming message 101 arrives while send is in flight -> read-after-send MUST stay
        //    strictly bounded at 100 (frozen at intercept time), NEVER marking 101 read.
        AtomicInteger liveDialogMaxId = new AtomicInteger(100);
        AtomicInteger markedReadMaxId = new AtomicInteger(-1);
        AtomicLong currentOwner = new AtomicLong(accountA);
        GhostModeController.InterceptResult res = GhostModeController.evaluateInterception(
                0,
                accountA,
                sendMsg,
                null,
                Runnable::run,
                currentOwner::get,
                peer -> CompletableFuture.completedFuture(liveDialogMaxId.get()),
                (peer, maxId) -> markedReadMaxId.set(maxId),
                null
        );
        assertFalse(res.blockRequest());
        // Simulate new incoming message arriving before send completes!
        liveDialogMaxId.set(101);
        res.effectiveOnComplete().run(new TLEnumObject<>(TLGen_Bool.boolTrue), null);
        assertEquals("Read-after-send MUST use upper bound frozen before send completed",
                100, markedReadMaxId.get());

        // 2. Async upper-bound capture resolving after send completes still respects frozen value.
        CompletableFuture<Integer> asyncBound = new CompletableFuture<>();
        markedReadMaxId.set(-1);
        GhostModeController.InterceptResult asyncRes = GhostModeController.evaluateInterception(
                0,
                accountA,
                sendMsg,
                null,
                Runnable::run,
                currentOwner::get,
                peer -> asyncBound,
                (peer, maxId) -> markedReadMaxId.set(maxId),
                null
        );
        asyncRes.effectiveOnComplete().run(new TLEnumObject<>(TLGen_Bool.boolTrue), null);
        assertEquals("Should wait for frozen bound future", -1, markedReadMaxId.get());
        asyncBound.complete(100);
        assertEquals(100, markedReadMaxId.get());

        // 3. Frozen upper bound <= 0 must NOT dispatch readHistory(max_id=0) (which reads everything).
        markedReadMaxId.set(-1);
        GhostModeController.InterceptResult zeroBoundRes = GhostModeController.evaluateInterception(
                0,
                accountA,
                sendMsg,
                null,
                Runnable::run,
                currentOwner::get,
                peer -> CompletableFuture.completedFuture(0),
                (peer, maxId) -> markedReadMaxId.set(maxId),
                null
        );
        zeroBoundRes.effectiveOnComplete().run(new TLEnumObject<>(TLGen_Bool.boolTrue), null);
        assertEquals("Non-positive frozen bound MUST NOT dispatch readHistory", -1, markedReadMaxId.get());

        // 4. Account logout or owner switch mid-flight MUST block read-after-send AND reaction read.
        markedReadMaxId.set(-1);
        GhostModeController.InterceptResult logoutRes = GhostModeController.evaluateInterception(
                0,
                accountA,
                sendMsg,
                null,
                Runnable::run,
                currentOwner::get,
                peer -> CompletableFuture.completedFuture(100),
                (peer, maxId) -> markedReadMaxId.set(maxId),
                null
        );
        currentOwner.set(accountB);
        logoutRes.effectiveOnComplete().run(new TLEnumObject<>(TLGen_Bool.boolTrue), null);
        assertEquals("Switched account owner MUST block read-after-send", -1, markedReadMaxId.get());

        assertFalse("Switched owner must block reaction read-after-send",
                GhostModeController.shouldMarkReadAfterReactionSuccess(
                        false, 50, peer99, accountA, accountB, new TLEnumObject<>(TLGen_Bool.boolTrue), null));
        assertFalse("Logged-out owner (0) must block reaction read-after-send",
                GhostModeController.shouldMarkReadAfterReactionSuccess(
                        false, 50, peer99, accountA, 0L, new TLEnumObject<>(TLGen_Bool.boolTrue), null));
    }

    @Test
    public void mergedSupergroupSaveExclusionsApplyBidirectionallyAndClearTogether() {
        long accountA = 10001L;
        long accountB = 20002L;
        long supergroupId = -1001234567890L;
        long basicGroupId = -7654321L;

        // Excluding pre-migration basic group excludes upgraded supergroup (and vice versa) for accountA only.
        SaveDeletedPreferences.setExcludedForUser(accountA, basicGroupId, true);
        assertTrue(SaveDeletedPreferences.isExcludedWithLinkedDialog(accountA, supergroupId, basicGroupId));
        assertTrue(SaveDeletedPreferences.isExcludedWithLinkedDialog(accountA, basicGroupId, supergroupId));
        assertFalse("Account B must remain isolated",
                SaveDeletedPreferences.isExcludedWithLinkedDialog(accountB, supergroupId, basicGroupId));

        // Clearing exclusion on the upgraded supergroup clears the linked basic group too so UI & DB agree.
        SaveDeletedPreferences.setExcludedWithLinkedDialog(accountA, supergroupId, basicGroupId, false);
        assertFalse(SaveDeletedPreferences.isExcludedWithLinkedDialog(accountA, supergroupId, basicGroupId));
        assertFalse(SaveDeletedPreferences.isExcludedForUser(accountA, basicGroupId));

        // Reverse direction: excluding upgraded supergroup also excludes pre-migration basic group.
        SaveDeletedPreferences.setExcludedForUser(accountA, supergroupId, true);
        assertTrue(SaveDeletedPreferences.isExcludedWithLinkedDialog(accountA, basicGroupId, supergroupId));
        assertTrue(SaveDeletedPreferences.isExcludedWithLinkedDialog(accountA, supergroupId, basicGroupId));
    }

    @Test
    public void persistedMigratedGroupExclusionsSurviveColdStartDeduplicateUiAndIsolateAccounts() {
        long accountA = 10001L;
        long accountB = 20002L;
        long basicGroupId = -7654321L;
        long supergroupId = -1001234567890L;

        // 1. User excludes basic group before migration; migration relationship is later discovered.
        SaveDeletedPreferences.setExcludedForUser(accountA, basicGroupId, true);
        SaveDeletedPreferences.recordMigratedDialogLink(accountA, basicGroupId, supergroupId);

        // Simulate cold restart (all in-memory caches cleared, ChatFull NOT loaded so linkedDialogId == 0).
        SaveDeletedPreferences.invalidateCache();
        assertEquals(basicGroupId, SaveDeletedPreferences.getPersistedLinkedDialogId(accountA, supergroupId));
        assertEquals(supergroupId, SaveDeletedPreferences.getPersistedLinkedDialogId(accountA, basicGroupId));
        assertTrue("Upgraded supergroup must stay excluded on cold start without ChatFull metadata",
                SaveDeletedPreferences.isExcludedWithLinkedDialog(accountA, supergroupId, 0L));
        assertTrue("Basic group must stay excluded on cold start without ChatFull metadata",
                SaveDeletedPreferences.isExcludedWithLinkedDialog(accountA, basicGroupId, 0L));

        // 2. Account B must NEVER inherit Account A's persisted migration link or exclusion.
        assertEquals(0L, SaveDeletedPreferences.getPersistedLinkedDialogId(accountB, supergroupId));
        assertEquals(0L, SaveDeletedPreferences.getPersistedLinkedDialogId(accountB, basicGroupId));
        assertFalse(SaveDeletedPreferences.isExcludedWithLinkedDialog(accountB, supergroupId, 0L));
        assertFalse(SaveDeletedPreferences.isExcludedWithLinkedDialog(accountB, basicGroupId, 0L));

        // 3. Exclusion list UI must deduplicate the migrated pair and show only the upgraded supergroup once.
        assertEquals(Collections.singletonList(supergroupId),
                SaveDeletedPreferences.getExcludedDialogIdsForUser(accountA));

        // 4. Backup export & import round-trips persisted migration link keys cleanly.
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
        assertEquals(supergroupId, restored.get(SaveDeletedPreferences.migratedToKey(accountA, basicGroupId)));
        assertEquals(basicGroupId, restored.get(SaveDeletedPreferences.migratedFromKey(accountA, supergroupId)));

        // 5. Clearing exclusion on the supergroup on cold start (linkedDialogId == 0) atomically clears BOTH sides.
        SaveDeletedPreferences.setExcludedWithLinkedDialog(accountA, supergroupId, 0L, false);
        SaveDeletedPreferences.invalidateCache();
        assertFalse(SaveDeletedPreferences.isExcludedWithLinkedDialog(accountA, supergroupId, 0L));
        assertFalse(SaveDeletedPreferences.isExcludedWithLinkedDialog(accountA, basicGroupId, 0L));
        assertTrue(SaveDeletedPreferences.getExcludedDialogIdsForUser(accountA).isEmpty());

        // 6. Re-excluding the supergroup on cold start atomically syncs BOTH sides and keeps UI deduplicated.
        SaveDeletedPreferences.setExcludedWithLinkedDialog(accountA, supergroupId, 0L, true);
        SaveDeletedPreferences.invalidateCache();
        assertTrue(SaveDeletedPreferences.isExcludedForUser(accountA, supergroupId));
        assertTrue(SaveDeletedPreferences.isExcludedForUser(accountA, basicGroupId));
        assertEquals(Collections.singletonList(supergroupId),
                SaveDeletedPreferences.getExcludedDialogIdsForUser(accountA));
    }

    @Test
    public void passiveMigrationDiscoveryPreservesLegacyV1ExclusionsForSameIdUserAndSecretChat() {
        long accountA = 100L;
        long accountB = 200L;
        long user123 = 123L;
        long secret123 = 0x4000000000000000L | 123L;
        long basicGroup123 = -123L;
        long supergroup456 = -456L;

        // Legacy v1 exclusion without dialog-type distinction covers user 123, secret 123, and group -123.
        mainStore.putBoolean(SaveDeletedPreferences.LEGACY_EXCLUSION_PREFIX + "123", true);
        SaveDeletedPreferences.invalidateCache();

        assertTrue(SaveDeletedPreferences.isExcludedForUser(accountA, user123));
        assertTrue(SaveDeletedPreferences.isExcludedForUser(accountA, secret123));
        assertTrue(SaveDeletedPreferences.isExcludedForUser(accountA, basicGroup123));
        assertFalse(SaveDeletedPreferences.isExcludedWithLinkedDialog(accountA, supergroup456, 0L));

        // Passive discovery of -123 -> -456 MUST NOT write v2_-123 and MUST NOT drop user 123 / secret 123.
        SaveDeletedPreferences.recordMigratedDialogLink(accountA, basicGroup123, supergroup456);
        assertFalse("Passive link discovery must not synthesize v2 exclusion for basic group",
                mainStore.contains(SaveDeletedPreferences.v2Key(accountA, basicGroup123)));
        assertFalse("Passive link discovery must not synthesize v2 exclusion for supergroup",
                mainStore.contains(SaveDeletedPreferences.v2Key(accountA, supergroup456)));

        // Verify both warm and cold-start (cache cleared) reads.
        for (int pass = 0; pass < 2; pass++) {
            if (pass == 1) {
                SaveDeletedPreferences.invalidateCache();
            }
            assertTrue("Same-ID user 123 MUST remain excluded after passive migration discovery",
                    SaveDeletedPreferences.isExcludedForUser(accountA, user123));
            assertTrue("Same-ID secret chat 123 MUST remain excluded after passive migration discovery",
                    SaveDeletedPreferences.isExcludedForUser(accountA, secret123));
            assertTrue("Basic group -123 MUST remain excluded",
                    SaveDeletedPreferences.isExcludedForUser(accountA, basicGroup123));
            assertTrue("Upgraded supergroup -456 MUST inherit legacy exclusion via persisted link",
                    SaveDeletedPreferences.isExcludedWithLinkedDialog(accountA, supergroup456, 0L));
            assertTrue("Account B remains unaffected on legacy 123",
                    SaveDeletedPreferences.isExcludedForUser(accountB, user123));
            assertFalse("Account B must not inherit Account A's persisted migration link",
                    SaveDeletedPreferences.isExcludedWithLinkedDialog(accountB, supergroup456, 0L));
        }

        // Reverse direction: legacy v1 on supergroup side (saveDeletedExclusion_789=true) + link -321 -> -789.
        long user789 = 789L;
        long secret789 = 0x4000000000000000L | 789L;
        long basic321 = -321L;
        long super789 = -789L;
        mainStore.putBoolean(SaveDeletedPreferences.LEGACY_EXCLUSION_PREFIX + "789", true);
        SaveDeletedPreferences.invalidateCache();
        SaveDeletedPreferences.recordMigratedDialogLink(accountA, basic321, super789);
        SaveDeletedPreferences.invalidateCache();
        assertTrue(SaveDeletedPreferences.isExcludedForUser(accountA, user789));
        assertTrue(SaveDeletedPreferences.isExcludedForUser(accountA, secret789));
        assertTrue(SaveDeletedPreferences.isExcludedWithLinkedDialog(accountA, basic321, 0L));
        assertTrue(SaveDeletedPreferences.isExcludedWithLinkedDialog(accountA, super789, 0L));

        // Explicit v2=false override on basic group -123 still stops supergroup -456 from inheriting exclusion.
        SaveDeletedPreferences.setExcludedWithLinkedDialog(accountA, supergroup456, 0L, false);
        SaveDeletedPreferences.invalidateCache();
        assertFalse(SaveDeletedPreferences.isExcludedWithLinkedDialog(accountA, supergroup456, 0L));
        assertFalse(SaveDeletedPreferences.isExcludedForUser(accountA, basicGroup123));
        assertTrue("Account B remains isolated after Account A explicit removal",
                SaveDeletedPreferences.isExcludedForUser(accountB, basicGroup123));
    }

    @Test
    public void staleCacheMissReadCannotOverwriteConcurrentExclusionOrLinkWrite() throws Exception {
        long account = 500L;
        long dialog = -100555L;
        long superDialog = -100999L;

        // Deterministic dual-latch store that pauses a designated miss-read thread AFTER reading
        // the old store state and BEFORE SaveDeletedPreferences attempts to backfill its cache.
        java.util.concurrent.CountDownLatch exclReaderPaused = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch allowExclReaderResume = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch linkReaderPaused = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch allowLinkReaderResume = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicReference<Thread> exclReaderThread = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicReference<Thread> linkReaderThread = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicBoolean pausedExclOnce = new java.util.concurrent.atomic.AtomicBoolean(false);
        java.util.concurrent.atomic.AtomicBoolean pausedLinkOnce = new java.util.concurrent.atomic.AtomicBoolean(false);

        ConfigStores.InMemoryConfigStore backing = new ConfigStores.InMemoryConfigStore(ConfigStores.STORE_MAIN);
        io.github.chiyomeow.chiyogram.core.config.ConfigStore interceptingStore =
                new io.github.chiyomeow.chiyogram.core.config.ConfigStore() {
                    @Override
                    public String getName() {
                        return backing.getName();
                    }

                    @Override
                    public boolean contains(String key) {
                        boolean res = backing.contains(key);
                        if (Thread.currentThread() == exclReaderThread.get()
                                && SaveDeletedPreferences.v2Key(account, dialog).equals(key)
                                && pausedExclOnce.compareAndSet(false, true)) {
                            exclReaderPaused.countDown();
                            try {
                                allowExclReaderResume.await(5, java.util.concurrent.TimeUnit.SECONDS);
                            } catch (InterruptedException ignore) {
                            }
                        } else if (Thread.currentThread() == linkReaderThread.get()
                                && SaveDeletedPreferences.migratedFromKey(account, dialog).equals(key)
                                && pausedLinkOnce.compareAndSet(false, true)) {
                            linkReaderPaused.countDown();
                            try {
                                allowLinkReaderResume.await(5, java.util.concurrent.TimeUnit.SECONDS);
                            } catch (InterruptedException ignore) {
                            }
                        }
                        return res;
                    }

                    @Override public boolean getBoolean(String k, boolean d) { return backing.getBoolean(k, d); }
                    @Override public void putBoolean(String k, boolean v) { backing.putBoolean(k, v); }
                    @Override public int getInt(String k, int d) { return backing.getInt(k, d); }
                    @Override public void putInt(String k, int v) { backing.putInt(k, v); }
                    @Override public long getLong(String k, long d) { return backing.getLong(k, d); }
                    @Override public void putLong(String k, long v) { backing.putLong(k, v); }
                    @Override public float getFloat(String k, float d) { return backing.getFloat(k, d); }
                    @Override public void putFloat(String k, float v) { backing.putFloat(k, v); }
                    @Override public String getString(String k, String d) { return backing.getString(k, d); }
                    @Override public void putString(String k, String v) { backing.putString(k, v); }
                    @Override public void remove(String k) { backing.remove(k); }
                    @Override public void removeAll(java.util.Collection<String> keys) { backing.removeAll(keys); }
                    @Override public Map<String, ?> getAll() { return backing.getAll(); }
                };

        ConfigStores.setFactoryForTesting(name -> interceptingStore);
        SaveDeletedPreferences.invalidateCache();

        // 1. Interleave exclusion cache-miss read (sees false) with concurrent setExcludedForUser(..., true).
        Thread reader1 = new Thread(() -> SaveDeletedPreferences.isExcludedForUser(account, dialog));
        exclReaderThread.set(reader1);
        reader1.start();
        assertTrue(exclReaderPaused.await(5, java.util.concurrent.TimeUnit.SECONDS));

        SaveDeletedPreferences.setExcludedForUser(account, dialog, true);
        allowExclReaderResume.countDown();
        reader1.join(5000);
        assertFalse(reader1.isAlive());
        assertTrue("Persisted exclusion must be true",
                backing.getBoolean(SaveDeletedPreferences.v2Key(account, dialog), false));
        assertTrue("Stale miss-read MUST NOT poison exclusion cache with false",
                SaveDeletedPreferences.isExcludedForUser(account, dialog));

        // 2. Interleave link cache-miss read (sees 0) with concurrent recordMigratedDialogLink(..., -100555, -100999).
        Thread reader2 = new Thread(() -> SaveDeletedPreferences.getPersistedLinkedDialogId(account, dialog));
        linkReaderThread.set(reader2);
        reader2.start();
        assertTrue(linkReaderPaused.await(5, java.util.concurrent.TimeUnit.SECONDS));

        SaveDeletedPreferences.recordMigratedDialogLink(account, dialog, superDialog);
        allowLinkReaderResume.countDown();
        reader2.join(5000);
        assertFalse(reader2.isAlive());
        assertEquals(superDialog, backing.getLong(SaveDeletedPreferences.migratedToKey(account, dialog), 0L));
        assertEquals("Stale miss-read MUST NOT poison link cache with 0",
                superDialog, SaveDeletedPreferences.getPersistedLinkedDialogId(account, dialog));
    }
}
