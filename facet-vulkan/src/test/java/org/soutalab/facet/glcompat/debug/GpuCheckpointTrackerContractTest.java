package org.soutalab.facet.glcompat.debug;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.hooks.GpuCheckpointType;
import org.soutalab.facet.glcompat.hooks.GpuCommandPhase;
import org.soutalab.facet.glcompat.hooks.GpuCommandRecorder;
import org.soutalab.facet.glcompat.hooks.GpuCommandType;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The checkpoint tracker's fence ledger under failure, pinned without a device.
 * <p>
 * Retiring a fence deletes it outside the ledger, so the ledger must move with each
 * deletion: a poll, delete or recorder failure part-way through a retire pass used to
 * leave head/size pointing at fences already deleted, and the next checkpoint polled
 * and deleted them a second time. A fence whose own poll or delete throws is not
 * deleted, so it stays at the head for retry. The overflow event is recorded only
 * once it is actually out, so a throwing recorder does not suppress its retry, and
 * a null context or sync is refused before any queue, id or fence moves.
 */
class GpuCheckpointTrackerContractTest {

    private static final Object CONTEXT = new Object();

    /** Scripted sync: fences are handed out in order, polls/deletes are recorded. */
    private static final class FakeSync implements GpuCheckpointTracker.GpuSyncOperations {
        final List<Long> polls = new ArrayList<>();
        final List<Long> deleteAttempts = new ArrayList<>();
        final List<Long> deleted = new ArrayList<>();
        long nextHandle = 11L;
        GpuCheckpointTracker.GpuSyncStatus pollStatus = GpuCheckpointTracker.GpuSyncStatus.PENDING;
        long throwOnPollOf = -1L;
        long throwOnDeleteOf = -1L;
        boolean deleteThrowArmed;

        @Override
        public long fence() {
            return nextHandle++;
        }

        @Override
        public GpuCheckpointTracker.GpuSyncStatus poll(long sync) {
            polls.add(sync);
            if (sync == throwOnPollOf) {
                throwOnPollOf = -1L;
                throw new IllegalStateException("poll failed for " + sync);
            }
            return pollStatus;
        }

        @Override
        public void delete(long sync) {
            deleteAttempts.add(sync);
            if (sync == throwOnDeleteOf && deleteThrowArmed) {
                deleteThrowArmed = false;
                throw new IllegalStateException("delete failed for " + sync);
            }
            deleted.add(sync);
        }
    }

    private static final class FakeRecorder implements GpuCommandRecorder {
        final List<String> events = new ArrayList<>();
        GpuCheckpointType throwOn;
        boolean throwArmed;

        @Override
        public void record(GpuCommandType type, GpuCommandPhase phase,
                           int program, int drawFramebuffer, int operand0, int operand1) {
        }

        @Override
        public void checkpoint(GpuCheckpointType type, long checkpointId, int commandCode) {
            events.add(type + ":" + checkpointId);
            if (type == throwOn && throwArmed) {
                throwArmed = false;
                throw new IllegalStateException("recorder failed on " + type);
            }
        }

        long count(GpuCheckpointType type) {
            return events.stream().filter(e -> e.startsWith(type + ":")).count();
        }
    }

    private static void queueFences(GpuCheckpointTracker.State state, FakeRecorder recorder,
                                    FakeSync sync, int count) {
        sync.pollStatus = GpuCheckpointTracker.GpuSyncStatus.PENDING;
        for (int i = 0; i < count; i++) {
            state.checkpoint(recorder, 7, CONTEXT, sync);
        }
    }

    @Test
    void aPollFailureMidRetireDoesNotRePollOrReDeleteEarlierFences() {
        GpuCheckpointTracker.State state = new GpuCheckpointTracker.State();
        FakeRecorder recorder = new FakeRecorder();
        FakeSync sync = new FakeSync();
        queueFences(state, recorder, sync, 3); // handles 11, 12, 13 pending
        sync.polls.clear();

        sync.pollStatus = GpuCheckpointTracker.GpuSyncStatus.COMPLETED;
        sync.throwOnPollOf = 12L;
        assertThrows(IllegalStateException.class, () -> state.checkpoint(recorder, 7, CONTEXT, sync));
        assertEquals(List.of(11L), sync.deleted);

        // The retry retires 12 and 13 and issues a new fence; 11 is gone for good.
        sync.polls.clear();
        state.checkpoint(recorder, 7, CONTEXT, sync);
        assertEquals(List.of(12L, 13L), sync.polls);
        assertEquals(List.of(11L, 12L, 13L), sync.deleted);
    }

    @Test
    void aRecorderFailureAfterDeleteDoesNotDeleteTheFenceTwice() {
        GpuCheckpointTracker.State state = new GpuCheckpointTracker.State();
        FakeRecorder recorder = new FakeRecorder();
        FakeSync sync = new FakeSync();
        queueFences(state, recorder, sync, 1); // handle 11 pending

        sync.pollStatus = GpuCheckpointTracker.GpuSyncStatus.COMPLETED;
        recorder.throwOn = GpuCheckpointType.DELETE_CALL_RETURNED;
        recorder.throwArmed = true;
        assertThrows(IllegalStateException.class, () -> state.checkpoint(recorder, 7, CONTEXT, sync));
        assertEquals(List.of(11L), sync.deleted);

        sync.polls.clear();
        state.checkpoint(recorder, 7, CONTEXT, sync);
        assertEquals(List.of(), sync.polls);
        assertEquals(List.of(11L), sync.deleted);
        assertEquals(List.of(11L), sync.deleteAttempts);
    }

    @Test
    void aDeleteFailureKeepsItsFenceAtTheHeadForRetry() {
        GpuCheckpointTracker.State state = new GpuCheckpointTracker.State();
        FakeRecorder recorder = new FakeRecorder();
        FakeSync sync = new FakeSync();
        queueFences(state, recorder, sync, 2); // handles 11, 12 pending

        sync.pollStatus = GpuCheckpointTracker.GpuSyncStatus.COMPLETED;
        sync.throwOnDeleteOf = 11L;
        sync.deleteThrowArmed = true;
        assertThrows(IllegalStateException.class, () -> state.checkpoint(recorder, 7, CONTEXT, sync));
        assertEquals(List.of(), sync.deleted);

        state.checkpoint(recorder, 7, CONTEXT, sync);
        assertEquals(List.of(11L, 11L, 12L), sync.deleteAttempts);
        assertEquals(List.of(11L, 12L), sync.deleted);
    }

    @Test
    void aNullContextOrSyncIsRefusedBeforeAnyStateMoves() {
        GpuCheckpointTracker.State state = new GpuCheckpointTracker.State();
        FakeRecorder recorder = new FakeRecorder();
        FakeSync sync = new FakeSync();

        assertThrows(NullPointerException.class, () -> state.checkpoint(recorder, 7, null, sync));
        assertThrows(NullPointerException.class, () -> state.checkpoint(recorder, 7, CONTEXT, null));
        assertEquals(11L, sync.nextHandle);
        assertEquals(List.of(), recorder.events);

        // The first real checkpoint still takes id 0 and the first fence handle.
        state.checkpoint(recorder, 7, CONTEXT, sync);
        assertEquals(1L, recorder.count(GpuCheckpointType.ISSUED));
        assertEquals("ISSUED:0", recorder.events.get(recorder.events.size() - 1));
    }

    @Test
    void anOverflowEventLostToARecorderFailureIsRetried() {
        GpuCheckpointTracker.State state = new GpuCheckpointTracker.State();
        FakeRecorder recorder = new FakeRecorder();
        FakeSync sync = new FakeSync();
        queueFences(state, recorder, sync, GpuCheckpointTracker.CHECKPOINT_CAPACITY);

        recorder.throwOn = GpuCheckpointType.OVERFLOW;
        recorder.throwArmed = true;
        assertThrows(IllegalStateException.class, () -> state.checkpoint(recorder, 7, CONTEXT, sync));

        // Still full and still pending at the head: the overflow event goes out now,
        // and only once - the next full checkpoint does not repeat it.
        state.checkpoint(recorder, 7, CONTEXT, sync);
        state.checkpoint(recorder, 7, CONTEXT, sync);
        assertEquals(2L, recorder.count(GpuCheckpointType.OVERFLOW));
    }

    @Test
    void aPendingHeadStopsRetireAndLaterFencesStayQueued() {
        GpuCheckpointTracker.State state = new GpuCheckpointTracker.State();
        FakeRecorder recorder = new FakeRecorder();
        FakeSync sync = new FakeSync();
        queueFences(state, recorder, sync, 2); // handles 11, 12 pending
        sync.polls.clear();

        state.checkpoint(recorder, 7, CONTEXT, sync);
        assertEquals(List.of(11L), sync.polls);
        assertEquals(List.of(), sync.deleted);
        assertEquals(3L, recorder.count(GpuCheckpointType.ISSUED));
    }
}
