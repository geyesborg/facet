package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the flicker sampler's present-count rule (q-facet-v040-1101): the first frame of a
 * pair must be reachable for every {@code flickerEvery} spelling a leg can pass, including 1
 * (consecutive presents), which the previous {@code (seen - from) % every == 1} test made
 * unreachable and left the instrument silent on a complete run (leg q-facet-v040-1070 arm1-r5).
 */
class VulkanSwapchainFlickerDueTest {

    @Test
    void everyOneSamplesConsecutivePresentsPastFrom() {
        // The leg1070c spelling: from=5, every=1, pairs=64.
        assertFalse(VulkanSwapchain.flickerPairDue(5, 5, 1, false));
        assertTrue(VulkanSwapchain.flickerPairDue(6, 5, 1, false));
        assertTrue(VulkanSwapchain.flickerPairDue(7, 5, 1, true));
        assertTrue(VulkanSwapchain.flickerPairDue(8, 5, 1, false));
        assertTrue(VulkanSwapchain.flickerPairDue(72, 5, 1, false));
    }

    @Test
    void defaultEveryKeepsThePreviousPairStarts() {
        // from=150, every=30: pairs start at 151, 181, ... and complete on the next present,
        // exactly where the pre-fix rule put them.
        assertFalse(VulkanSwapchain.flickerPairDue(150, 150, 30, false));
        assertTrue(VulkanSwapchain.flickerPairDue(151, 150, 30, false));
        assertTrue(VulkanSwapchain.flickerPairDue(152, 150, 30, true));
        assertFalse(VulkanSwapchain.flickerPairDue(153, 150, 30, false));
        assertFalse(VulkanSwapchain.flickerPairDue(180, 150, 30, false));
        assertTrue(VulkanSwapchain.flickerPairDue(181, 150, 30, false));
    }

    @Test
    void nonPositiveEveryBehavesAsOne() {
        assertTrue(VulkanSwapchain.flickerPairDue(6, 5, 0, false));
        assertTrue(VulkanSwapchain.flickerPairDue(6, 5, -3, false));
    }
}
