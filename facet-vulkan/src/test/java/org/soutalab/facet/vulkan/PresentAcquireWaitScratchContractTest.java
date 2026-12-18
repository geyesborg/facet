package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * The #1822 next53 scratch contract for {@link FrameCoordinator#facet$presentAcquireWait()}:
 * the one-element wait array carrying a borrowed present image's acquire semaphore is a
 * per-frame-slot scratch row refilled in place, not a fresh allocation on every
 * borrowed-present frame. These tests execute the production fill helper the seat calls
 * and judge by the returned state: the same array instance comes back, its length stays
 * exactly one, and the single element is overwritten, so no stale handle survives a
 * refill. Rows are independent instances, which is what keeps two slots' outstanding
 * deferred entries from aliasing each other's wait. They prove nothing about a frame -
 * only that the fill the seat performs produces exactly the array the deferred submit
 * entry reads at the batch flush.
 */
class PresentAcquireWaitScratchContractTest {

    @Test
    void theFillReturnsTheScratchCarryingOnlyTheNewHandle() {
        long[] scratch = {12345L};
        long[] filled = FrameCoordinator.fillPresentAcquireWait(scratch, 6789L);
        assertSame(scratch, filled);
        assertEquals(1, filled.length);
        assertArrayEquals(new long[] {6789L}, filled);
    }

    @Test
    void aRefillAfterARestoreLeavesNothingOfTheEarlierValue() {
        long[] scratch = new long[1];
        FrameCoordinator.fillPresentAcquireWait(scratch, 4242L);
        long[] filled = FrameCoordinator.fillPresentAcquireWait(scratch, 4242L);
        assertArrayEquals(new long[] {4242L}, filled);
        filled = FrameCoordinator.fillPresentAcquireWait(scratch, 777L);
        assertArrayEquals(new long[] {777L}, filled);
    }

    @Test
    void distinctSlotRowsDoNotAlias() {
        long[] slotA = new long[1];
        long[] slotB = new long[1];
        assertNotSame(slotA, slotB);
        FrameCoordinator.fillPresentAcquireWait(slotA, 111L);
        FrameCoordinator.fillPresentAcquireWait(slotB, 222L);
        assertArrayEquals(new long[] {111L}, slotA);
        assertArrayEquals(new long[] {222L}, slotB);
    }
}
