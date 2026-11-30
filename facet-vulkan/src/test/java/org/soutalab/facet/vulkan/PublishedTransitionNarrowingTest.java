package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Which published names the attach-side hand-back still has to visit.
 * <p>
 * The walk over the published frame textures runs once per window - 33 a frame on the measured world scene - and on the
 * attach side it exists for exactly one reason: the pass declares {@code GENERAL} for attachment 0, so every published
 * name whose image that pass attaches has to be moved back before {@code vkCmdBeginRenderPass}
 * ({@code VUID-vkCmdBeginRenderPass-initialLayout-00900}). A name published over a different image is not attached by
 * that pass and is not moved by it.
 * <p>
 * What these tests prove: the decision table. They prove nothing about a frame - a green test here is not evidence that
 * a transition was recorded, or that the image the pass attached is the one the caller named.
 */
class PublishedTransitionNarrowingTest {

    private static final long PAIR = 0x1000L;
    private static final long OTHER = 0x2000L;

    @Test
    void theSamplingSideVisitsEveryName() {
        // The sampling side is the direction that has to cover every name a draw in the pass might sample, and that
        // set is not known at the walk: narrowing it would be a missing transition, not a saved one.
        assertTrue(PresentSwapchain.facet$attachHandBackNeeded(false, PAIR, PAIR),
                "a name over the attached image is visited on the sampling side");
        assertTrue(PresentSwapchain.facet$attachHandBackNeeded(false, PAIR, OTHER),
                "a name over another image is visited too: the pass may sample it");
        assertTrue(PresentSwapchain.facet$attachHandBackNeeded(false, 0L, OTHER),
                "the sampling side does not narrow even when no image was named");
    }

    @Test
    void theAttachSideVisitsOnlyTheAttachedImage() {
        assertTrue(PresentSwapchain.facet$attachHandBackNeeded(true, PAIR, PAIR),
                "the name that stands for the attached image is the one the hand-back exists for");
        assertFalse(PresentSwapchain.facet$attachHandBackNeeded(true, PAIR, OTHER),
                "a name over another image is neither attached nor moved by this pass");
    }

    @Test
    void anUnnamedAttachImageKeepsTheOldBehaviour() {
        // The post chain's own attach sites do not name an image, and they must keep the unconditional walk: a
        // narrowing that guessed there would be a transition dropped on a path this change did not measure.
        assertTrue(PresentSwapchain.facet$attachHandBackNeeded(true, 0L, PAIR),
                "no image named means no narrowing");
        assertTrue(PresentSwapchain.facet$attachHandBackNeeded(true, 0L, OTHER),
                "no image named means no narrowing, whatever the name stands for");
        assertTrue(PresentSwapchain.facet$attachHandBackNeeded(true, 0L, 0L),
                "a name with no image is still visited when the caller did not narrow");
    }

    @Test
    void aNameWithNoImageIsSkippedWhenTheAttachImageIsKnown() {
        // A published name whose image is 0 cannot be the image the pass attaches, so the hand-back has nothing to do
        // for it. This is the case that made the old walk pay a full lookup per name per window for nothing.
        assertFalse(PresentSwapchain.facet$attachHandBackNeeded(true, PAIR, 0L),
                "a name with no image is not the attached image");
    }

    @Test
    void aMultiTargetPassHandsBackEveryAttachedSlot() {
        // A multi-target window attaches the pair's whole tuple: a name standing for any slot's image carries the
        // same initialLayout precondition as slot 0's name, and a name over an image outside the tuple is skipped
        // exactly as in the one-image rule.
        long slot1 = 0x3000L;
        long[] tuple = {PAIR, slot1};
        assertTrue(PresentSwapchain.facet$attachHandBackNeeded(true, tuple, PAIR),
                "slot 0's name is handed back");
        assertTrue(PresentSwapchain.facet$attachHandBackNeeded(true, tuple, slot1),
                "slot 1's name is handed back by the same pass");
        assertFalse(PresentSwapchain.facet$attachHandBackNeeded(true, tuple, OTHER),
                "a name over an image the tuple does not hold is not attached by this pass");
        assertTrue(PresentSwapchain.facet$attachHandBackNeeded(false, tuple, OTHER),
                "the sampling side still visits every name");
        assertTrue(PresentSwapchain.facet$attachHandBackNeeded(true, (long[]) null, OTHER),
                "a null tuple is the unnarrowed walk");
    }
}
