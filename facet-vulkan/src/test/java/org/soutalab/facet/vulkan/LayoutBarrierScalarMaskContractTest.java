package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The #1822 next52 contract for the layout-barrier mask seats in
 * {@link GllessFrameTarget}: {@code recordLayoutBarriers} runs on every frame's
 * acquire and release and used to allocate three {@code int[2]} pairs per call
 * (colour, depth, and their self-transition union) only to read the elements
 * back as scalars. The production path now computes the masks through the
 * scalar {@code layoutBarrierSrcAccessMask} / {@code layoutBarrierDstAccessMask}
 * helpers. These tests execute those helpers and the pair-returning wrappers
 * for every (release, firstAcquire, depth) combination and judge by value:
 * the scalar helpers must reproduce the pair exactly, and the self-transition
 * pair must stay the element-wise union of the colour and depth pairs (the
 * issue #422 (a) full-mask rule). They prove nothing about a frame - only
 * that the scalar form the barrier recorder reads carries the same masks the
 * pair form always carried.
 */
class LayoutBarrierScalarMaskContractTest {

    @Test
    void theScalarHelpersReproduceThePairForEveryCombination() {
        for (boolean release : new boolean[] {false, true}) {
            for (boolean firstAcquire : new boolean[] {false, true}) {
                for (boolean depth : new boolean[] {false, true}) {
                    int[] pair = GllessFrameTarget.layoutBarrierAccessMasks(release, firstAcquire, depth);
                    assertEquals(pair[0],
                            GllessFrameTarget.layoutBarrierSrcAccessMask(release, firstAcquire, depth),
                            "src mismatch release=" + release + " first=" + firstAcquire + " depth=" + depth);
                    assertEquals(pair[1],
                            GllessFrameTarget.layoutBarrierDstAccessMask(release, firstAcquire, depth),
                            "dst mismatch release=" + release + " first=" + firstAcquire + " depth=" + depth);
                }
            }
        }
    }

    @Test
    void theSelfTransitionPairStaysTheUnionOfTheColourAndDepthPairs() {
        for (boolean release : new boolean[] {false, true}) {
            for (boolean firstAcquire : new boolean[] {false, true}) {
                int[] color = GllessFrameTarget.layoutBarrierAccessMasks(release, firstAcquire, false);
                int[] depth = GllessFrameTarget.layoutBarrierAccessMasks(release, firstAcquire, true);
                assertArrayEquals(
                        new int[] {color[0] | depth[0], color[1] | depth[1]},
                        GllessFrameTarget.selfTransitionBarrierMasks(release, firstAcquire));
            }
        }
    }
}
