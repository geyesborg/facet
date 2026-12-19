package org.soutalab.facet.vulkan.hal;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Device-free pins for the #1878 Hi-Z serialization gate predicate
 * ({@link AsyncComputeQueue#previousComplete}): the gate in
 * {@code Lane1TerrainFrontend.submitHiZReduction} skips its bounded await only
 * when the pyramid's previous compute timeline value is already complete, so a
 * graphics batch can never be left waiting on a value the compute queue has
 * stopped signalling.
 */
class AsyncComputePreviousCompletionTest {

    @Test
    void noPreviousSubmissionNeedsNoWait() {
        assertTrue(AsyncComputeQueue.previousComplete(0L, 0L));
        assertTrue(AsyncComputeQueue.previousComplete(7L, 0L));
    }

    @Test
    void reachedOrPassedValueIsComplete() {
        // The seat's value: graphics waited on compute value 9.
        assertTrue(AsyncComputeQueue.previousComplete(9L, 9L));
        assertTrue(AsyncComputeQueue.previousComplete(10L, 9L));
    }

    @Test
    void unreachedValueIsNotComplete() {
        assertFalse(AsyncComputeQueue.previousComplete(8L, 9L));
        assertFalse(AsyncComputeQueue.previousComplete(0L, 9L));
        // -1 is the unreadable-counter sentinel used by the failure lines.
        assertFalse(AsyncComputeQueue.previousComplete(-1L, 9L));
    }
}
