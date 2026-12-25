package org.soutalab.facet.vulkan.hud;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link HudPassPartition#partition} returned its live working list on
 * the multi-range path (the empty and single-pass returns were already
 * immutable). {@link HudScheduler} stores that list and indexes it
 * across the cycle's frames while handing the same list out from
 * {@code partition()}, so a holder could clear, drop or reorder a pass
 * mid-cycle and desync the passes {@code beginFrame}/{@code completePass}
 * walk - and the flip - from the cover that was planned. The returned
 * ranges are now a frozen snapshot: contents, order and cover are
 * unchanged, writes refuse.
 */
class HudPassPartitionFrozenRangesContractTest {

    @Test
    void multiRangePartitionRefusesWritesAndKeepsItsCover() {
        List<HudPassPartition.Range> ranges =
                HudPassPartition.partition(6, null, 100, 300, 8);
        List<HudPassPartition.Range> expected = List.of(
                new HudPassPartition.Range(0, 3),
                new HudPassPartition.Range(3, 6));
        assertEquals(expected, ranges);
        assertEquals(6, HudPassPartition.groupCover(ranges));

        assertThrows(UnsupportedOperationException.class,
                () -> ranges.add(new HudPassPartition.Range(6, 7)));
        assertThrows(UnsupportedOperationException.class, () -> ranges.remove(0));
        assertThrows(UnsupportedOperationException.class,
                () -> ranges.set(0, new HudPassPartition.Range(0, 6)));
        assertThrows(UnsupportedOperationException.class, ranges::clear);

        assertEquals(expected, ranges,
                "refused writes must not move the planned cover");

        // The paths that were already immutable stay that way.
        assertThrows(UnsupportedOperationException.class,
                () -> HudPassPartition.partition(9, null, 100, 0, 4).clear());
        assertTrue(HudPassPartition.partition(0, null, 100, 1000, 4).isEmpty());
        assertThrows(UnsupportedOperationException.class,
                () -> HudPassPartition.partition(0, null, 100, 1000, 4)
                        .add(new HudPassPartition.Range(0, 1)));
    }

    @Test
    void schedulerHandedOutPartitionRefusesWritesAndCycleStillFlips() {
        HudScheduler scheduler = new HudScheduler(100, 250, 8);
        int front = scheduler.frontFace();
        assertNotNull(scheduler.beginFrame(6, null));

        List<HudPassPartition.Range> handedOut = scheduler.partition();
        List<HudPassPartition.Range> expected = List.of(
                new HudPassPartition.Range(0, 2),
                new HudPassPartition.Range(2, 4),
                new HudPassPartition.Range(4, 6));
        assertEquals(expected, handedOut);

        assertThrows(UnsupportedOperationException.class, handedOut::clear);
        assertThrows(UnsupportedOperationException.class,
                () -> handedOut.add(new HudPassPartition.Range(6, 7)));
        assertThrows(UnsupportedOperationException.class,
                () -> handedOut.set(0, new HudPassPartition.Range(0, 6)));
        assertEquals(expected, scheduler.partition(),
                "refused writes must not move the in-flight cycle's passes");

        while (scheduler.cycleActive()) {
            scheduler.completePass(200);
            if (scheduler.cycleActive()) {
                assertNotNull(scheduler.beginFrame(6, null));
            }
        }
        assertEquals(1, scheduler.cyclesCompleted());
        assertNotEquals(front, scheduler.frontFace(),
                "the completed cycle still flips exactly once");
        assertEquals(expected, scheduler.partition());
    }
}
