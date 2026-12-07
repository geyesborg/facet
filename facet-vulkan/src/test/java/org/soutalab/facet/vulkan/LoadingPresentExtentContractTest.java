package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The loading screen's present-extent contract (play report item 5, LOADSCREEN-SIZE-2026-12-07): while
 * the window is still settling into its real size, the splash must be blitted scaled over the swapchain's
 * whole current extent - never shown as a differently-sized picture whose overflow is clipped at the
 * window's edge - and a stale extent must be found on the first loading present, not the eighth.
 * <p>
 * The reported frame (the user's own desktop photo, 2026-12-07) is the signature this pins against: a
 * sway-tiled window whose Mojang logo, {@code Loading}/{@code PreInitialization} progress text and bars
 * and the memory bar ran off the window's right edge - the picture drawn at a larger size than the
 * window, presented without following the current extent.
 * <p>
 * A second photo the same day shows the resize arriving mid-load (at the CCL {@code ModelLoading}
 * 3060/4314 step) with the logo and progress text still clipped at the right edge afterwards, so the
 * contract is per-present, not a one-shot fix at the first present: every loading present re-asks the
 * live extent and the next one is laid out and blitted at it.
 * <p>
 * Two pure decisions carry the fix and are pinned here. The blit's destination is always the whole
 * swapchain extent ({@link VulkanSwapchain#presentBlitDestinationOffsets}), so the recorded blit scales
 * the source onto the presented image; and the loading present's live-extent verdict
 * ({@link VulkanSwapchain#loadingExtentDiffers}) fires on any usable fresh extent that disagrees with
 * the swapchain's, in either direction - a window that grew past the swapchain and a tiled window the
 * swapchain still overhangs are the same defect. The game frame's present path is not touched by either
 * decision: it keeps the shared blit recording and its throttled extent check.
 */
class LoadingPresentExtentContractTest {

    @Test
    void theBlitDestinationIsTheWholeSwapchainExtent() {
        assertArrayEquals(new int[] {0, 0, 1920, 1080},
                VulkanSwapchain.presentBlitDestinationOffsets(1920, 1080));
        assertArrayEquals(new int[] {0, 0, 854, 480},
                VulkanSwapchain.presentBlitDestinationOffsets(854, 480));
    }

    @Test
    void theBlitDestinationScalesWithTheExtentRatherThanAHardcodedSize() {
        // The tiled pane from the report's family of sizes: the destination follows whatever extent the
        // swapchain currently has, so a source laid out at any other size is scaled onto it whole.
        assertArrayEquals(new int[] {0, 0, 626, 1056},
                VulkanSwapchain.presentBlitDestinationOffsets(626, 1056));
    }

    @Test
    void aWindowThatGrewPastTheSwapchainDiffers() {
        assertTrue(VulkanSwapchain.loadingExtentDiffers(1920, 1080, 854, 480));
    }

    @Test
    void aSwapchainLargerThanTheTiledWindowDiffers() {
        // The reported sway case: the swapchain still holds the larger size, the window is the tile.
        assertTrue(VulkanSwapchain.loadingExtentDiffers(1280, 1080, 1920, 1080));
    }

    @Test
    void aHeightOnlyDifferenceDiffers() {
        assertTrue(VulkanSwapchain.loadingExtentDiffers(1280, 720, 1280, 1080));
    }

    @Test
    void aMatchingExtentDoesNotDiffer() {
        assertFalse(VulkanSwapchain.loadingExtentDiffers(1920, 1080, 1920, 1080));
    }

    @Test
    void anUnusableFreshExtentNeverDiffers() {
        // A failed capabilities query or a minimised window answers {0, 0} (or a negative extent): that
        // is not a resize, and rebuilding on it would churn the swapchain through the whole settle.
        assertFalse(VulkanSwapchain.loadingExtentDiffers(0, 0, 854, 480));
        assertFalse(VulkanSwapchain.loadingExtentDiffers(1920, 0, 854, 480));
        assertFalse(VulkanSwapchain.loadingExtentDiffers(0, 1080, 854, 480));
        assertFalse(VulkanSwapchain.loadingExtentDiffers(-1, -1, 854, 480));
    }
}
