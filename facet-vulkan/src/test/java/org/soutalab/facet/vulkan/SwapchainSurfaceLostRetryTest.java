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
        assertTrue(VulkanSwapchain.creationRetriesAfterSurfaceLoss(true, false, 1),
                "the second retry asks SDL for the surface: re-reading the unchanged wl_surface recreates the dead one");
        assertFalse(VulkanSwapchain.creationRetriesAfterSurfaceLoss(true, false, 2),
                "a third identical answer stands as a wait for the next present, not an in-present spin");
    }

    @Test
    void presentUnsupportedRetriesOnceThenStandsAsTheBh19Refusal() {
        assertTrue(VulkanSwapchain.creationRetriesAfterSurfaceLoss(false, true, 0),
                "supported=0 on a rebuilt surface is the dead-surface state read through the support query");
        assertTrue(VulkanSwapchain.creationRetriesAfterSurfaceLoss(false, true, 1),
                "supported=0 after the re-read still earns the SDL-owned surface attempt");
        assertFalse(VulkanSwapchain.creationRetriesAfterSurfaceLoss(false, true, 2),
                "supported=0 on SDL's own surface too is the BH-19 refusal the escalation exists to catch");
    }

    @Test
    void supportedZeroAfterALossWaitsInsteadOfRefusing() {
        assertTrue(VulkanSwapchain.creationWaitsAfterSurfaceLoss(true, true),
                "issue #950 retest: 1 SURFACE_LOST then supported=0 forever; that terminal state is the wait");
        assertFalse(VulkanSwapchain.creationWaitsAfterSurfaceLoss(false, true),
                "supported=0 with no loss in this creation stays the BH-19 refusal");
        assertFalse(VulkanSwapchain.creationWaitsAfterSurfaceLoss(true, false));
    }

    @Test
    void supportedZeroWaitsForTheWholeSurfaceLossEpisode() {
        // Issue #950, #957 retest: the loss landed in one creation (the wait fired once), the next
        // nineteen creations read supported=0 with no loss of their own and refused. The episode
        // classification is what keeps those nineteen in the wait.
        assertTrue(VulkanSwapchain.creationWaitsInSurfaceLossEpisode(true, 0L),
                "the creation right after the loss waits");
        assertTrue(VulkanSwapchain.creationWaitsInSurfaceLossEpisode(true, 21_000L),
                "still waiting where the reporter's session was torn down");
        assertTrue(VulkanSwapchain.creationWaitsInSurfaceLossEpisode(true,
                VulkanSwapchain.SURFACE_LOSS_EPISODE_WAIT_MILLIS));
        assertFalse(VulkanSwapchain.creationWaitsInSurfaceLossEpisode(true,
                VulkanSwapchain.SURFACE_LOSS_EPISODE_WAIT_MILLIS + 1L),
                "past the bound the BH-19 refusal resumes");
        assertFalse(VulkanSwapchain.creationWaitsInSurfaceLossEpisode(true, -1L),
                "no open episode: supported=0 stays the refusal");
        assertFalse(VulkanSwapchain.creationWaitsInSurfaceLossEpisode(false, 0L),
                "other failures do not wait on the episode");
    }

    @Test
    void otherFailuresDoNotRetry() {
        assertFalse(VulkanSwapchain.creationRetriesAfterSurfaceLoss(false, false, 0));
    }

    @Test
    void waylandCompositorNamesAreMatchedCaseInsensitively() {
        // The SDL-owned-surface-first gate (issue #950 root cause: GL/EGL window on the NVIDIA
        // Wayland WSI) keys off this name; the loader reports it upper-case ("WAYLAND").
        assertTrue(VulkanSwapchain.isWaylandCompositor("WAYLAND"));
        assertTrue(VulkanSwapchain.isWaylandCompositor("wayland"));
        assertFalse(VulkanSwapchain.isWaylandCompositor("X11"));
        assertFalse(VulkanSwapchain.isWaylandCompositor("WIN32"));
        assertFalse(VulkanSwapchain.isWaylandCompositor(null),
                "GLFW line: no SDL compositor name, no SDL-owned attempt");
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
