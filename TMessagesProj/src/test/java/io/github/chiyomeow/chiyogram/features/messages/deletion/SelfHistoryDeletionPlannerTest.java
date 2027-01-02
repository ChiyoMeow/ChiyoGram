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
import org.telegram.tlgen.*;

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

    private static TLGen_InputPeer_inputPeerChannel channelPeer(long id) {
        TLGen_InputPeer_inputPeerChannel p = new TLGen_InputPeer_inputPeerChannel();
        p.channel_id = id;
        return p;
    }

    @Test
    public void buildSearchRequestDistinguishesForumTopicAndMonoForumFlags() {
        TLGen_InputPeer peer = channelPeer(100L);
        TLGen_InputPeer self = new TLGen_InputPeer_inputPeerSelf();
        TLGen_InputPeer savedPeer = channelPeer(777L);

        TLMethod_messages_search forumReq = SelfHistoryDeletionPlanner.buildSearchRequest(
                peer, self, 42, false, null, Integer.MAX_VALUE, 0L);
        assertEquals(self, forumReq.from_id);
        assertEquals(42, forumReq.top_msg_id);
        assertNull(forumReq.saved_peer_id);
        assertEquals(3, forumReq.flags); // flags |= 1 | 2

        TLMethod_messages_search monoReq = SelfHistoryDeletionPlanner.buildSearchRequest(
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
            public TLGen_InputPeer getInputPeer(long did) {
                TLGen_InputPeer_inputPeerChannel p = new TLGen_InputPeer_inputPeerChannel();
                p.channel_id = Math.abs(did);
                return p;
            }

            @Override
            public boolean isMonoForum(long did) {
                return false;
            }
        };

        SelfHistoryDeletionPlanner.SearchTransport transport = (req, cb) -> {
            long peerChannel = ((TLGen_InputPeer_inputPeerChannel) req.peer).channel_id;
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
                new TLGen_InputPeer_inputPeerSelf(),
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

    private static final SelfHistoryDeletionPlanner.PeerResolver reviewPeers =
            new SelfHistoryDeletionPlanner.PeerResolver() {
                @Override
                public TLGen_InputPeer getInputPeer(long id) {
                    return channelPeer(Math.abs(id));
                }

                @Override
                public boolean isMonoForum(long id) {
                    return false;
                }
            };

    @Test
    public void searchErrorMustNotArmPartialDeletion() {
        AtomicInteger errors = new AtomicInteger();
        AtomicInteger armed = new AtomicInteger();
        SelfHistoryDeletionPlanner.searchAndPlanDeletionAsync(
                0, -100L, 0, 0L, 200, new TLGen_InputPeer_inputPeerSelf(), reviewPeers,
                (req, callback) -> {
                    if (req.offset_id == Integer.MAX_VALUE) {
                        callback.onResult(Collections.singletonList(msg(12, true, false, 100)),
                                false, null);
                    } else {
                        callback.onResult(null, false, "OFFLINE");
                    }
                }, (id, ids) -> {
                    throw new AssertionError("no actual delete");
                },
                Runnable::run, Runnable::run, error -> errors.incrementAndGet(),
                (count, action) -> armed.set(count));
        assertEquals(1, errors.get());
        assertEquals("Unexpected deletion plan after failed second page", 0, armed.get());
    }

    @Test
    public void stalledOffsetMustNotDuplicateIds() {
        var plan = SelfHistoryDeletionPlanner.collectPlan(
                0, -100L, 0, 0L, 200, new TLGen_InputPeer_inputPeerSelf(), reviewPeers,
                (req, callback) -> callback.onResult(
                        Collections.singletonList(msg(12, true, false, 100)), false, null),
                error -> {
                });
        assertEquals(SelfHistoryDeletionPlanner.PlanStatus.FAILED, plan.status);
        assertFalse(plan.isExecutable());
        assertTrue("Message 12 counted " + plan.totalMessageCount + " times",
                plan.totalMessageCount <= 1);
    }

    @Test
    public void mergedDialogFailureAbortsPrimaryMessagesAndDeduplicatesOverlappingPages() {
        // 1) Primary succeeds, merged dialog fails -> entire plan aborted, 0 armed!
        AtomicInteger errors = new AtomicInteger();
        AtomicInteger armed = new AtomicInteger();
        SelfHistoryDeletionPlanner.searchAndPlanDeletionAsync(
                0, -100L, 0, -200L, 200, new TLGen_InputPeer_inputPeerSelf(), reviewPeers,
                (req, callback) -> {
                    long ch = ((TLGen_InputPeer_inputPeerChannel) req.peer).channel_id;
                    if (ch == 100L) {
                        if (req.offset_id == Integer.MAX_VALUE) {
                            callback.onResult(Collections.singletonList(msg(50, true, false, 100)), false, null);
                        } else {
                            callback.onResult(Collections.emptyList(), false, null);
                        }
                    } else {
                        callback.onResult(null, false, "MERGED_NETWORK_ERROR");
                    }
                },
                (id, ids) -> {
                    throw new AssertionError("no actual delete");
                },
                Runnable::run, Runnable::run,
                err -> errors.incrementAndGet(),
                (count, action) -> armed.set(count));
        assertEquals(1, errors.get());
        assertEquals("Merged dialog error must abort primary dialog deletion too", 0, armed.get());

        // 2) Overlapping IDs across advancing pages are deduplicated cleanly.
        var dedupPlan = SelfHistoryDeletionPlanner.collectPlan(
                0, -100L, 0, 0L, 200, new TLGen_InputPeer_inputPeerSelf(), reviewPeers,
                (req, callback) -> {
                    if (req.offset_id == Integer.MAX_VALUE) {
                        callback.onResult(java.util.Arrays.asList(msg(20, true, false, 100), msg(15, true, false, 100)), false, null);
                    } else if (req.offset_id == 15) {
                        callback.onResult(java.util.Arrays.asList(msg(15, true, false, 100), msg(10, true, false, 100)), false, null);
                    } else {
                        callback.onResult(Collections.emptyList(), false, null);
                    }
                },
                err -> {
                    throw new AssertionError("Unexpected error: " + err);
                });
        assertTrue(dedupPlan.isExecutable());
        assertEquals(3, dedupPlan.totalMessageCount);
        assertEquals(java.util.Arrays.asList(20, 15, 10), dedupPlan.batches.get(0).messageIds);
    }

    @Test
    public void detachedFragmentOrLateCallbackAbortsPlanWithoutDeleting() {
        java.util.concurrent.atomic.AtomicBoolean stillActive = new java.util.concurrent.atomic.AtomicBoolean(true);
        AtomicReference<SelfHistoryDeletionPlanner.SearchPageCallback> savedCb = new AtomicReference<>();
        AtomicInteger armed = new AtomicInteger();

        SelfHistoryDeletionPlanner.searchAndPlanDeletionAsync(
                0, -100L, 0, 0L, 200, new TLGen_InputPeer_inputPeerSelf(), reviewPeers,
                (req, callback) -> savedCb.set(callback),
                (id, ids) -> {
                    throw new AssertionError("Detached fragment must not delete");
                },
                Runnable::run, Runnable::run,
                stillActive::get,
                err -> {
                    throw new AssertionError("Cancelled/detached must not report error");
                },
                (count, action) -> armed.set(count));

        // User leaves fragment before RPC returns -> late response must NOT arm deletion!
        stillActive.set(false);
        assertNotNull(savedCb.get());
        savedCb.get().onResult(Collections.singletonList(msg(12, true, false, 100)), false, null);
        // Duplicate late callback is also ignored.
        savedCb.get().onResult(Collections.emptyList(), false, null);
        assertEquals(0, armed.get());

        // Bulletin delivery guard refuses detached or finishing fragments.
        assertTrue(SelfHistoryDeletionDialog.shouldDeliverDeletionBulletin(true, false));
        assertFalse(SelfHistoryDeletionDialog.shouldDeliverDeletionBulletin(false, false));
        assertFalse(SelfHistoryDeletionDialog.shouldDeliverDeletionBulletin(true, true));
    }

    @Test
    public void detachedAfterArmingMustNotRunDelayedDelete() {
        var active = new java.util.concurrent.atomic.AtomicBoolean(true);
        var pending = new AtomicReference<Runnable>();
        var deleted = new AtomicInteger();
        SelfHistoryDeletionPlanner.searchAndPlanDeletionAsync(
                0, -100L, 0, 0L, 200, new TLGen_InputPeer_inputPeerSelf(), reviewPeers,
                (req, cb) -> cb.onResult(req.offset_id == Integer.MAX_VALUE
                        ? Collections.singletonList(msg(12, true, false, 100))
                        : Collections.emptyList(), false, null),
                (id, ids) -> deleted.addAndGet(ids.size()),
                Runnable::run, Runnable::run, active::get,
                err -> {
                    throw new AssertionError(err);
                },
                (n, action) -> pending.set(action));
        assertNotNull(pending.get());
        active.set(false);
        pending.get().run();
        assertEquals("owner became invalid after plan delivery", 0, deleted.get());
        assertFalse("GhostState permit must NOT be granted when delayed delete aborts",
                GhostState.isDeletePermitted(0, -100L, 12));

        // Flipping validity back to true must NOT revive an already-consumed action.
        active.set(true);
        pending.get().run();
        assertEquals(0, deleted.get());
        assertFalse(GhostState.isDeletePermitted(0, -100L, 12));
    }

    @Test
    public void delayedDeleteExecutesAtMostOnceWhenTriggeredRepeatedly() {
        var active = new java.util.concurrent.atomic.AtomicBoolean(true);
        var pending = new AtomicReference<Runnable>();
        var batchCalls = new AtomicInteger();
        var deletedCount = new AtomicInteger();
        SelfHistoryDeletionPlanner.searchAndPlanDeletionAsync(
                0, -100L, 0, 0L, 200, new TLGen_InputPeer_inputPeerSelf(), reviewPeers,
                (req, cb) -> cb.onResult(req.offset_id == Integer.MAX_VALUE
                        ? Collections.singletonList(msg(42, true, false, 100))
                        : Collections.emptyList(), false, null),
                (id, ids) -> {
                    batchCalls.incrementAndGet();
                    deletedCount.addAndGet(ids.size());
                },
                Runnable::run, Runnable::run, active::get,
                err -> {
                    throw new AssertionError(err);
                },
                (n, action) -> pending.set(action));
        assertNotNull(pending.get());
        pending.get().run();
        pending.get().run();
        assertEquals("Delayed delete must execute at most once", 1, batchCalls.get());
        assertEquals(1, deletedCount.get());
        assertTrue(GhostState.isDeletePermitted(0, -100L, 42));
    }
}
