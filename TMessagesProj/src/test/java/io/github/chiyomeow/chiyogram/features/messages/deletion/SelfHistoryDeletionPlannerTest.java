package io.github.chiyomeow.chiyogram.features.messages.deletion;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.telegram.tgnet.TLRPC;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import io.github.chiyomeow.chiyogram.features.privacy.ghostmode.GhostState;

/**
 * Step 6C.3.5 unit tests for {@link SelfHistoryDeletionPlanner}: forum topic vs monoforum search
 * requests, merged-group collection, 100-item batching, undo cancellation leaving both dialogs &
 * {@link GhostState} untouched, and strict per-(account, dialogId, msgId) {@link GhostState}
 * delete permit scoping using fake RPC transports only.
 */
public class SelfHistoryDeletionPlannerTest {

    @Before
    public void setUp() {
        GhostState.resetForTesting();
    }

    @After
    public void tearDown() {
        GhostState.resetForTesting();
    }

    private static TLRPC.TL_message msg(int id, boolean out, boolean post, int date) {
        TLRPC.TL_message m = new TLRPC.TL_message();
        m.id = id;
        m.out = out;
        m.post = post;
        m.date = date;
        return m;
    }

    private static TLRPC.TL_inputPeerChannel channelPeer(long id) {
        TLRPC.TL_inputPeerChannel p = new TLRPC.TL_inputPeerChannel();
        p.channel_id = id;
        return p;
    }

    @Test
    public void buildSearchRequestDistinguishesForumTopicAndMonoForumFlags() {
        TLRPC.InputPeer peer = channelPeer(100L);
        TLRPC.InputPeer self = new TLRPC.TL_inputPeerSelf();
        TLRPC.InputPeer savedPeer = channelPeer(777L);

        TLRPC.TL_messages_search forumReq = SelfHistoryDeletionPlanner.buildSearchRequest(
                peer, self, 42, false, null, Integer.MAX_VALUE, 0L);
        assertEquals(self, forumReq.from_id);
        assertEquals(42, forumReq.top_msg_id);
        assertNull(forumReq.saved_peer_id);
        assertEquals(3, forumReq.flags); // flags |= 1 | 2

        TLRPC.TL_messages_search monoReq = SelfHistoryDeletionPlanner.buildSearchRequest(
                peer, self, 42, true, savedPeer, Integer.MAX_VALUE, 0L);
        assertNull(monoReq.from_id);
        assertEquals(0, monoReq.top_msg_id);
        assertEquals(savedPeer, monoReq.saved_peer_id);
        assertEquals(4, monoReq.flags); // flags |= 4 only
    }

    @Test
    public void plannerBatchesMergedGroupUndoCancelsBothAndScopesGhostPermitsByAccountAndDialog() {
        final int accountA = 0;
        final int accountB = 1;
        final long primaryDialogId = -10012345L;
        final long mergedDialogId = -67890L;
        final int beforeTs = 2000;

        // Build 105 eligible outgoing messages + 2 ineligible messages on primary dialog,
        // and 3 eligible messages on merged legacy group.
        List<TLRPC.Message> primaryPage1 = new ArrayList<>();
        for (int i = 205; i >= 106; i--) {
            primaryPage1.add(msg(i, true, false, 1500));
        }
        List<TLRPC.Message> primaryPage2 = new ArrayList<>();
        for (int i = 105; i >= 101; i--) {
            primaryPage2.add(msg(i, true, false, 1500));
        }
        primaryPage2.add(msg(99, false, false, 1500)); // incoming -> skipped
        primaryPage2.add(msg(98, true, true, 1500));   // channel post -> skipped
        primaryPage2.add(msg(97, true, false, 2000));  // date >= before -> skipped

        List<TLRPC.Message> mergedPage = new ArrayList<>();
        mergedPage.add(msg(10, true, false, 1000));
        mergedPage.add(msg(9, true, false, 1000));
        mergedPage.add(msg(8, true, false, 1000));

        SelfHistoryDeletionPlanner.PeerResolver resolver = new SelfHistoryDeletionPlanner.PeerResolver() {
            @Override
            public TLRPC.InputPeer getInputPeer(long did) {
                TLRPC.TL_inputPeerChannel p = new TLRPC.TL_inputPeerChannel();
                p.channel_id = Math.abs(did);
                return p;
            }

            @Override
            public boolean isMonoForum(long did) {
                return false;
            }
        };

        SelfHistoryDeletionPlanner.SearchTransport transport = (req, cb) -> {
            long peerChannel = ((TLRPC.TL_inputPeerChannel) req.peer).channel_id;
            if (peerChannel == Math.abs(primaryDialogId)) {
                if (req.offset_id == Integer.MAX_VALUE) {
                    cb.onResult(primaryPage1, false, null);
                } else if (req.offset_id == 106) {
                    cb.onResult(primaryPage2, false, null);
                } else {
                    cb.onResult(Collections.emptyList(), false, null);
                }
            } else if (peerChannel == Math.abs(mergedDialogId)) {
                if (req.offset_id == Integer.MAX_VALUE) {
                    cb.onResult(mergedPage, false, null);
                } else {
                    cb.onResult(Collections.emptyList(), false, null);
                }
            } else {
                cb.onResult(Collections.emptyList(), false, null);
            }
        };

        List<SelfHistoryDeletionPlanner.DialogDeleteBatch> executedBatches = new ArrayList<>();
        AtomicInteger reportedCount = new AtomicInteger(-1);
        AtomicReference<Runnable> pendingAction = new AtomicReference<>();

        SelfHistoryDeletionPlanner.searchAndPlanDeletionAsync(
                accountA,
                primaryDialogId,
                55, // forum topic
                mergedDialogId,
                beforeTs,
                new TLRPC.TL_inputPeerSelf(),
                resolver,
                transport,
                (did, ids) -> executedBatches.add(new SelfHistoryDeletionPlanner.DialogDeleteBatch(did, ids)),
                Runnable::run,
                Runnable::run,
                err -> {
                    throw new AssertionError("Unexpected error: " + err);
                },
                (totalCount, executeDelete) -> {
                    reportedCount.set(totalCount);
                    pendingAction.set(executeDelete);
                }
        );

        // 105 primary + 3 merged = 108 total
        assertEquals(108, reportedCount.get());
        assertNotNull(pendingAction.get());

        // BEFORE delayed undo action runs (simulating user clicking UNDO):
        // Neither dialog was deleted AND GhostState has ZERO permits!
        assertTrue("Undo window must not delete primary or merged messages prematurely", executedBatches.isEmpty());
        assertFalse(GhostState.isDeletePermitted(accountA, primaryDialogId, 205));
        assertFalse(GhostState.isDeletePermitted(accountA, mergedDialogId, 10));

        // Now confirm execution (Undo timer expires):
        pendingAction.get().run();

        // Expect 3 batches: 100 on primary, 5 on primary, 3 on merged
        assertEquals(3, executedBatches.size());
        assertEquals(primaryDialogId, executedBatches.get(0).dialogId);
        assertEquals(100, executedBatches.get(0).messageIds.size());
        assertEquals(primaryDialogId, executedBatches.get(1).dialogId);
        assertEquals(5, executedBatches.get(1).messageIds.size());
        assertEquals(mergedDialogId, executedBatches.get(2).dialogId);
        assertEquals(3, executedBatches.get(2).messageIds.size());

        // GhostState permits MUST match exact account, dialogId, and msgId ONLY:
        assertTrue(GhostState.isDeletePermitted(accountA, primaryDialogId, 205));
        assertTrue(GhostState.isDeletePermitted(accountA, primaryDialogId, 101));
        assertTrue(GhostState.isDeletePermitted(accountA, mergedDialogId, 10));
        assertFalse("Must NOT permit ineligible incoming msg", GhostState.isDeletePermitted(accountA, primaryDialogId, 99));
        assertFalse("Must NOT leak delete permit to account B", GhostState.isDeletePermitted(accountB, primaryDialogId, 205));
        assertFalse("Must NOT leak primary msg permit into merged dialog", GhostState.isDeletePermitted(accountA, mergedDialogId, 205));
    }
}
