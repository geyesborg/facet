package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.lwjgl.vulkan.VK10.VK_QUEUE_GRAPHICS_BIT;
import static org.lwjgl.vulkan.VK10.VK_QUEUE_TRANSFER_BIT;

/**
 * {@link QueueFamilySelection#chooseQueueFamily} reads its arrays the way its
 * dedicated-compute sibling does: null or truncated inputs choose from what is
 * actually described instead of throwing, and a present entry that is missing
 * or outside the tri-state is "not probed", never a driver's "no".
 */
class QueueFamilySelectionArrayContractTest {
    private static final int GT = VK_QUEUE_GRAPHICS_BIT | VK_QUEUE_TRANSFER_BIT;
    private static final int YES = QueueFamilySelection.PRESENT_SUPPORTED;
    private static final int NO = QueueFamilySelection.PRESENT_UNSUPPORTED;

    @Test
    void nullFlagsOrCountsChooseNothing() {
        assertEquals(-1, QueueFamilySelection.chooseQueueFamily(null, new int[]{1}, null));
        assertEquals(-1, QueueFamilySelection.chooseQueueFamily(new int[]{GT}, null, null));
    }

    @Test
    void onlyFamiliesBothArraysDescribeAreCandidates() {
        // The qualifying family has no count entry, so it is not a candidate.
        assertEquals(-1, QueueFamilySelection.chooseQueueFamily(
                new int[]{VK_QUEUE_GRAPHICS_BIT, GT}, new int[]{1}, null));
        // A described qualifying family still wins over the truncated tail.
        assertEquals(0, QueueFamilySelection.chooseQueueFamily(
                new int[]{GT, GT}, new int[]{1}, null));
    }

    @Test
    void missingPresentEntryReadsAsNotProbed() {
        assertEquals(1, QueueFamilySelection.chooseQueueFamily(
                new int[]{GT, GT}, new int[]{1, 1}, new int[]{NO}));
        // The first unprobed family is the fallback, as with an all-unknown array.
        assertEquals(1, QueueFamilySelection.chooseQueueFamily(
                new int[]{GT, GT, GT}, new int[]{1, 1, 1}, new int[]{NO}));
    }

    @Test
    void outOfTriStatePresentValueReadsAsNotProbed() {
        assertEquals(0, QueueFamilySelection.chooseQueueFamily(
                new int[]{GT}, new int[]{1}, new int[]{3}));
        assertEquals(1, QueueFamilySelection.chooseQueueFamily(
                new int[]{GT, GT}, new int[]{1, 1}, new int[]{NO, -1}));
        // ...but a real supported family still wins over it.
        assertEquals(1, QueueFamilySelection.chooseQueueFamily(
                new int[]{GT, GT}, new int[]{1, 1}, new int[]{3, YES}));
    }
}
