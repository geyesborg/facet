package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The orientation decision at the composed-present seat: the pre-recorded blit in
 * {@code VulkanSwapchain.recordPresentBlit} copies the frame image into the swapchain image in image
 * order, with no vertical inversion.
 * <p>
 * The measured case is the fp2 acceptance legs (#10/#11/#12, 2026-12-01): the presented frame was the
 * EXACT vertical mirror of the game's own screenshot of the same frame (mean abs pixel diff 0.0 after
 * mirroring, 1280x720) - hotbar at the top, sky below the terrain. The dump path copies the swapchain
 * image in image order and the game's readback returns the frame image in image order, so the one flip
 * in the chain was the blit's inverted source Y, recorded on the premise that the frame image is stored
 * in GL texture order. At the present boundary it is not: its row 0 is already the picture's top. A
 * re-inversion here re-mirrors every composed present, so the offsets are pinned as a pure function.
 */
class PresentBlitOrientationContractTest {

    @Test
    void sourceYIsNotInvertedAtTheFixtureExtent() {
        int[] offsets = VulkanSwapchain.presentBlitSourceOffsets(1280, 720);
        assertEquals(0, offsets[1], "srcOffsets[0].y must be the image's first row, not its last");
        assertEquals(720, offsets[3], "srcOffsets[1].y must be the image height, not 0");
        assertTrue(offsets[3] > offsets[1], "a negative source Y extent is the mirror this test forbids");
    }

    @Test
    void sourceXIsNotInvertedEither() {
        int[] offsets = VulkanSwapchain.presentBlitSourceOffsets(1280, 720);
        assertEquals(0, offsets[0]);
        assertEquals(1280, offsets[2]);
    }

    @Test
    void theDecisionScalesWithTheExtentRatherThanAHardcodedSize() {
        int[] small = VulkanSwapchain.presentBlitSourceOffsets(854, 480);
        assertEquals(0, small[0]);
        assertEquals(0, small[1]);
        assertEquals(854, small[2]);
        assertEquals(480, small[3]);
        int[] large = VulkanSwapchain.presentBlitSourceOffsets(1920, 1080);
        assertEquals(0, large[1]);
        assertEquals(1080, large[3]);
    }
}
