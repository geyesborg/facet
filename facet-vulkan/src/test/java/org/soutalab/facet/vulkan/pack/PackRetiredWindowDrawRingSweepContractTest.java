package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the #1822 retired window draw ring sweep in
 * {@link PackFrameExecutor}: a ring is retired exactly when
 * {@code currentSerial - retiredAtSerial > framesInFlight} (the predicate
 * the pre-change {@code removeIf} lambda in {@code beginWindowFrame}
 * used), expired rings are closed in list order as they are removed,
 * surviving rings keep their order, and an empty or unexpired list is
 * left untouched. Executes the production helper; the rings carry a null
 * buffer because the recording closer stands in for the device close, so
 * no device is used.
 */
class PackRetiredWindowDrawRingSweepContractTest {

    private static PackFrameExecutor.RetiredWindowDrawRing ring(long retiredAtSerial) {
        return new PackFrameExecutor.RetiredWindowDrawRing(null, retiredAtSerial);
    }

    @Test
    void emptyListRemovesNothingAndClosesNothing() {
        List<PackFrameExecutor.RetiredWindowDrawRing> rings = new ArrayList<>();
        List<PackFrameExecutor.RetiredWindowDrawRing> closed = new ArrayList<>();
        int removed = PackFrameExecutor.retireExpiredWindowDrawRings(rings, 100L, 3, closed::add);
        assertEquals(0, removed);
        assertTrue(rings.isEmpty());
        assertTrue(closed.isEmpty());
    }

    @Test
    void boundaryIsStrictlyGreaterThanFramesInFlight() {
        PackFrameExecutor.RetiredWindowDrawRing atBoundary = ring(10L);
        List<PackFrameExecutor.RetiredWindowDrawRing> rings =
                new ArrayList<>(List.of(atBoundary));
        List<PackFrameExecutor.RetiredWindowDrawRing> closed = new ArrayList<>();
        // 13 - 10 == 3, not > 3: the ring survives its framesInFlight-th frame.
        assertEquals(0, PackFrameExecutor.retireExpiredWindowDrawRings(rings, 13L, 3, closed::add));
        assertEquals(List.of(atBoundary), rings);
        assertTrue(closed.isEmpty());
        // 14 - 10 == 4 > 3: now it is closed and removed.
        assertEquals(1, PackFrameExecutor.retireExpiredWindowDrawRings(rings, 14L, 3, closed::add));
        assertTrue(rings.isEmpty());
        assertEquals(List.of(atBoundary), closed);
    }

    @Test
    void expiredRingsCloseInListOrderAndSurvivorsKeepOrder() {
        PackFrameExecutor.RetiredWindowDrawRing expiredFirst = ring(0L);
        PackFrameExecutor.RetiredWindowDrawRing survivor = ring(95L);
        PackFrameExecutor.RetiredWindowDrawRing expiredLast = ring(50L);
        List<PackFrameExecutor.RetiredWindowDrawRing> rings =
                new ArrayList<>(List.of(expiredFirst, survivor, expiredLast));
        List<PackFrameExecutor.RetiredWindowDrawRing> closed = new ArrayList<>();
        int removed = PackFrameExecutor.retireExpiredWindowDrawRings(rings, 100L, 3, closed::add);
        assertEquals(2, removed);
        assertEquals(List.of(expiredFirst, expiredLast), closed);
        assertEquals(1, rings.size());
        assertSame(survivor, rings.get(0));
    }

    @Test
    void allExpiredRemovesAndClosesEveryRing() {
        List<PackFrameExecutor.RetiredWindowDrawRing> rings =
                new ArrayList<>(List.of(ring(0L), ring(1L), ring(2L)));
        List<PackFrameExecutor.RetiredWindowDrawRing> closed = new ArrayList<>();
        int removed = PackFrameExecutor.retireExpiredWindowDrawRings(rings, 100L, 3, closed::add);
        assertEquals(3, removed);
        assertTrue(rings.isEmpty());
        assertEquals(3, closed.size());
    }
}
