package org.soutalab.facet.impl.profile;

import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.FutureTask;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The scheduledTasks frame budget (q-facet-v040-2805) exists to remove gateleg16's 71-155ms drain spikes
 * structurally: vanilla drains the queue without limit, so a wave of SPacketChunkData tasks runs in one frame.
 * These cases execute the production budget decision and the production hold/restore queue surgery on real
 * {@code FutureTask} queues and judge by the returned values and the resulting order: the budget must never
 * starve the queue head (at least one task per frame), must never defer when disabled, and holding plus
 * restoring must preserve FIFO ahead of tasks enqueued in the meantime (chunk packets arriving late must not
 * overtake the ones that arrived early).
 */
class GameLoopTimingScheduledTaskBudgetContractTest {

    private static FutureTask<Object> task() {
        return new FutureTask<>(() -> null);
    }

    @Test
    void firstTaskOfAFrameAlwaysRuns() {
        assertFalse(GameLoopTiming.budgetExceeded(150_000_000L, 0, 3_000_000L));
    }

    @Test
    void budgetDefersOnceSpentAfterAtLeastOneTask() {
        assertTrue(GameLoopTiming.budgetExceeded(3_000_000L, 1, 3_000_000L));
        assertTrue(GameLoopTiming.budgetExceeded(80_000_000L, 26, 3_000_000L));
        assertFalse(GameLoopTiming.budgetExceeded(2_999_999L, 26, 3_000_000L));
    }

    @Test
    void disabledBudgetNeverDefers() {
        assertFalse(GameLoopTiming.budgetExceeded(150_000_000L, 141, 0L));
    }

    @Test
    void holdEmptiesTheQueueInFifoOrder() {
        FutureTask<Object> first = task();
        FutureTask<Object> second = task();
        FutureTask<Object> third = task();
        Queue<FutureTask<?>> queue = new ArrayDeque<>(List.of(second, third));
        ArrayDeque<FutureTask<?>> hold = new ArrayDeque<>();

        int held = GameLoopTiming.holdRemainingScheduledTasks(queue, hold, first);

        assertEquals(3, held);
        assertTrue(queue.isEmpty());
        assertEquals(List.of(first, second, third), new ArrayList<>(hold));
    }

    @Test
    void restorePutsHeldTasksAheadOfNewArrivals() {
        FutureTask<Object> first = task();
        FutureTask<Object> second = task();
        FutureTask<Object> late = task();
        ArrayDeque<FutureTask<?>> hold = new ArrayDeque<>(List.of(first, second));
        Queue<FutureTask<?>> queue = new ArrayDeque<>(List.of(late));

        GameLoopTiming.restoreHeldScheduledTasks(hold, queue);

        assertTrue(hold.isEmpty());
        assertEquals(List.of(first, second, late), new ArrayList<>(queue));
    }

    @Test
    void restoreAlsoWorksWhenTheQueueIsNotADeque() {
        FutureTask<Object> first = task();
        FutureTask<Object> late = task();
        ArrayDeque<FutureTask<?>> hold = new ArrayDeque<>(List.of(first));
        Queue<FutureTask<?>> queue = new ArrayBlockingQueue<>(4);
        queue.add(late);

        GameLoopTiming.restoreHeldScheduledTasks(hold, queue);

        assertTrue(hold.isEmpty());
        assertEquals(List.of(first, late), new ArrayList<>(queue));
    }

    @Test
    void holdAndRestoreRoundTripKeepsTheWholeWaveOrdered() {
        List<FutureTask<?>> wave = new ArrayList<>();
        for (int i = 0; i < 141; i++) {
            wave.add(task());
        }
        Queue<FutureTask<?>> queue = new ArrayDeque<>(wave.subList(1, wave.size()));
        ArrayDeque<FutureTask<?>> hold = new ArrayDeque<>();

        GameLoopTiming.holdRemainingScheduledTasks(queue, hold, wave.get(0));
        GameLoopTiming.restoreHeldScheduledTasks(hold, queue);

        assertEquals(wave, new ArrayList<>(queue));
    }

    @Test
    void deferralsAreReadableFromTheSummariesWithoutTheLog() {
        // q-facet-v040-2809: the gate2803 leg held 0 FACET_SCHED_BUDGET_DEFER log lines, so the deferred
        // amount was unreadable. The totals are permanent instruments now: baselines are captured first
        // because the accumulators are run-wide statics shared with the other cases in this class.
        long deferredBefore = GameLoopTiming.scheduledTasksDeferred();
        long eventsBefore = GameLoopTiming.scheduledBudgetDeferEvents();
        long drainBefore = GameLoopTiming.scheduledBudgetDeferredDrainMillis();
        GameLoopTiming.summaryDelta();

        GameLoopTiming.noteScheduledTasksDeferred(7);
        GameLoopTiming.noteScheduledTasksDeferred(5);
        GameLoopTiming.noteScheduledTasksDeferred(0);

        assertEquals(deferredBefore + 12, GameLoopTiming.scheduledTasksDeferred());
        assertEquals(eventsBefore + 2, GameLoopTiming.scheduledBudgetDeferEvents());
        assertTrue(GameLoopTiming.scheduledBudgetDeferredDrainMillis() >= drainBefore);

        String summary = GameLoopTiming.summary();
        assertTrue(summary.contains("scheduledTasksDeferred=" + (deferredBefore + 12)), summary);
        assertTrue(summary.contains("scheduledBudgetDeferEvents=" + (eventsBefore + 2)), summary);
        assertTrue(summary.contains("scheduledBudgetDeferredDrainMillisTotal="), summary);
        assertTrue(summary.contains("scheduledBudgetDeferredDrainMillisMean="), summary);

        String delta = GameLoopTiming.summaryDelta();
        assertTrue(delta.contains("schedDeferred=12"), delta);
        assertTrue(delta.contains("schedDeferEvents=2"), delta);
        assertTrue(delta.contains("schedDeferredDrainMean="), delta);
    }
}
