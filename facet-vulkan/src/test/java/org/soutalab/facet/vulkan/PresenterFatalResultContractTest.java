package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.vulkan.KHRSwapchain.VK_ERROR_OUT_OF_DATE_KHR;
import static org.lwjgl.vulkan.VK10.VK_ERROR_DEVICE_LOST;
import static org.lwjgl.vulkan.VK10.VK_ERROR_OUT_OF_DEVICE_MEMORY;
import static org.lwjgl.vulkan.VK10.VK_SUCCESS;

/**
 * The present path's fatal-result contract (0.3 harvest S5-T08), in the current path's vocabulary.
 * <p>
 * The 0.3 form named one predicate ({@code presenterResultIsFatal}); the current path answers the same
 * questions at three seams, and each is pinned here: a lost device is completion-equivalent for pending
 * ownership but never a licence to reclaim (reset/recycle) a deferred submission - only
 * {@code VK_SUCCESS} is, at {@link VulkanContext#canReclaimDeferred}; a swapchain whose surface died is
 * recreated with its surface, never merely rebuilt, at {@link VulkanSwapchain#rebuildDecision}; and the
 * submit planner's grouping - semaphore boundaries preserve order while plain buffers coalesce - is the
 * {@link VulkanContext#planSubmitGroupsInto} the 0.3 test already drove. A device loss is answered by
 * aborting through the context's loss funnel ({@code facet$reportDeviceLost}), never by recreating the
 * swapchain; the recoverable verdicts (success, suboptimal, out-of-date) reach the rebuild decision
 * instead, which is why they are the {@code rebuildDecision} cases below.
 */
class PresenterFatalResultContractTest {

    @Test
    void aLostDeviceFenceMustNotReachResetOrRecycling() {
        assertTrue(VulkanContext.canReclaimDeferred(VK_SUCCESS));
        assertFalse(VulkanContext.canReclaimDeferred(VK_ERROR_DEVICE_LOST),
                "native vkResetFences on a lost device is the crash this guard exists to keep out");
        assertFalse(VulkanContext.canReclaimDeferred(VK_ERROR_OUT_OF_DEVICE_MEMORY));
        assertFalse(VulkanContext.canReclaimDeferred(VK_ERROR_OUT_OF_DATE_KHR));
    }

    @Test
    void surfaceLossRecreatesRatherThanRebuilds() {
        assertEquals("recreate-surface", VulkanSwapchain.rebuildDecision(true, true),
                "a lost surface wins over a plain rebuild: reusing a dead surface is the failure avoided");
        assertEquals("recreate-surface", VulkanSwapchain.rebuildDecision(true, false));
        assertEquals("rebuild", VulkanSwapchain.rebuildDecision(false, true),
                "the recoverable verdicts (suboptimal, out-of-date) rebuild; they never abort the device");
        assertEquals("keep", VulkanSwapchain.rebuildDecision(false, false));
    }

    /** The planner writes into a caller's array and answers the count, as {@code submitChunk} consumes it. */
    private static int[] plan(boolean[] barriers) {
        int[] sizes = new int[barriers.length];
        int written = VulkanContext.planSubmitGroupsInto(barriers, barriers.length, sizes);
        return java.util.Arrays.copyOf(sizes, written);
    }

    @Test
    void semaphoreBoundariesPreserveOrderWhilePlainBuffersCoalesce() {
        assertArrayEquals(new int[] {128}, plan(new boolean[128]));
        assertArrayEquals(new int[] {1, 1, 1}, plan(new boolean[] {true, true, true}));
        assertArrayEquals(new int[] {2, 1, 3, 1, 1},
                plan(new boolean[] {false, false, true, false, false, false, true, false}));
        assertArrayEquals(new int[0], plan(new boolean[0]));
    }

    @Test
    void aDeviceLossReportNamesItsOperationGenerationAndTime() {
        String report = VulkanContext.facet$deviceLossReport("present image: acquire", 7L, 123456789L);
        assertTrue(report.contains("present image: acquire"), report);
        assertTrue(report.contains("context generation 7"), report);
        assertTrue(report.contains("123456789"), report);
    }
}
