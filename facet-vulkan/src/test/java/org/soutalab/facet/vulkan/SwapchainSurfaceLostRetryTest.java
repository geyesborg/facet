package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the issue #950 recovery classification: Linux/Wayland/NVIDIA, the compositor replaced the
 * wl_surface under fractional scaling, the first vkCreateSwapchainKHR answered SURFACE_LOST and
 * every rebuild from the same pointers then read queue-family supported=0, freezing the window at
 * presented=0. The fix retries once inside the same present after pumping SDL events and re-reading
 * the native handles, prefers the loader wrapper's live wl_surface over a stale SDL property, and
 * treats a repeated SURFACE_LOST as a wait rather than feeding the creation escalation.
 */
class SwapchainSurfaceLostRetryTest {

    @Test
    void surfaceLostRetriesOnceFromReReadHandles() {
        assertTrue(VulkanSwapchain.creationRetriesAfterSurfaceLoss(true, false, 0));
        assertFalse(VulkanSwapchain.creationRetriesAfterSurfaceLoss(true, false, 1),
                "a second SURFACE_LOST stands as a wait for the next present, not an in-present spin");
    }

    @Test
    void presentUnsupportedRetriesOnceThenStandsAsTheBh19Refusal() {
        assertTrue(VulkanSwapchain.creationRetriesAfterSurfaceLoss(false, true, 0),
                "supported=0 on a rebuilt surface is the dead-surface state read through the support query");
        assertFalse(VulkanSwapchain.creationRetriesAfterSurfaceLoss(false, true, 1),
                "a repeated supported=0 is the BH-19 refusal the escalation exists to catch");
    }

    @Test
    void otherFailuresDoNotRetry() {
        assertFalse(VulkanSwapchain.creationRetriesAfterSurfaceLoss(false, false, 0));
    }

    @Test
    void theLiveNativeHandleWinsOverAStaleWaylandProperty() {
        assertEquals(0xBEEFL, VulkanSwapchain.chooseWaylandSurface(0xDEADL, 0xBEEFL));
        assertEquals(0xDEADL, VulkanSwapchain.chooseWaylandSurface(0xDEADL, 0L),
                "no wrapper handle: the property stands");
        assertEquals(0xDEADL, VulkanSwapchain.chooseWaylandSurface(0xDEADL, 0xDEADL),
                "agreement: either name is the same surface");
        assertEquals(0xBEEFL, VulkanSwapchain.chooseWaylandSurface(0L, 0xBEEFL));
    }
}
