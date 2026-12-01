package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The orientation contract at the composed-present seat: the pre-recorded blit in
 * {@code VulkanSwapchain.recordPresentBlit} reads the frame image back to front - its source Y is
 * inverted - so the swapchain image leaves upright.
 * <p>
 * The contract is the one the whole renderer states (PresentSwapchain: "the present flips once";
 * Lane2ImmediateRecorder: "the present blit reads it back to front to leave the swapchain image
 * upright"): every owned image is stored in GL texture order, row 0 = the picture's bottom, and the
 * present flips exactly once, at this blit. A display shows a swapchain image's row 0 at the top, so
 * a non-inverted copy here would present every composed frame upside down.
 * <p>
 * History: the fp2 present-flip fix (main {@code 9f5c050b9}) pinned the non-inverted form on the
 * derivation that the presented dump traverses this blit. The re-derivation
 * (FP2-FLIP-REDERIVATION-2026-12-01) showed from the rerun #13 log originals that the dumps never
 * traverse the composed present - they are read out of the direct (borrow) present, which has no
 * transform - so the non-inverted pin protected a seat the dump never reaches while inverting real
 * composed frames. This test pins the design form again; the dump-vs-display orientation question
 * stays open separately and is not decided by this seat.
 */
class PresentBlitOrientationContractTest {

    @Test
    void sourceYIsInvertedAtTheFixtureExtent() {
        int[] offsets = VulkanSwapchain.presentBlitSourceOffsets(1280, 720);
        assertEquals(720, offsets[1], "srcOffsets[0].y must be the image height: the blit starts at the frame image's last row");
        assertEquals(0, offsets[3], "srcOffsets[1].y must be 0: the blit ends at the frame image's first row");
        assertTrue(offsets[3] < offsets[1], "a negative source Y extent is the one designed flip at present");
    }

    @Test
    void sourceXIsNotInverted() {
        int[] offsets = VulkanSwapchain.presentBlitSourceOffsets(1280, 720);
        assertEquals(0, offsets[0]);
        assertEquals(1280, offsets[2]);
    }

    @Test
    void theDecisionScalesWithTheExtentRatherThanAHardcodedSize() {
        int[] small = VulkanSwapchain.presentBlitSourceOffsets(854, 480);
        assertEquals(0, small[0]);
        assertEquals(480, small[1]);
        assertEquals(854, small[2]);
        assertEquals(0, small[3]);
        int[] large = VulkanSwapchain.presentBlitSourceOffsets(1920, 1080);
        assertEquals(1080, large[1]);
        assertEquals(0, large[3]);
    }
}
