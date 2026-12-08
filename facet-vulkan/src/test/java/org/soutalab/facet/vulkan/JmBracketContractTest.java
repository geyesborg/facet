package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The mask-shape predicate behind the JM bracket census (q-facet-v040-0777).
 * <p>
 * JourneyMap's minimap confinement is a depth mask: the mask draw writes depth and no
 * colour (glColorMask all false, depthMask true), and the tile and grid draws that follow
 * test against the depth it left. The bracket census counts a bracket group as mask-like
 * exactly when its decoded state writes no colour channel (state[11] == 0) and writes
 * depth (state[4] != 0) - the two slots {@code facet$stateFromSignature} fills from the
 * captured colour mask and depth mask. Each row below is one term of that conjunction,
 * plus the guards for the short and null arrays a pooled group can carry.
 */
class JmBracketContractTest {

    /** A decoded state with the given colour write mask and depth-write flag. */
    private static int[] state(int colorWriteMask, int depthWrite) {
        int[] state = new int[16];
        state[11] = colorWriteMask;
        state[4] = depthWrite;
        return state;
    }

    /** The mask shape itself: no colour written, depth written. */
    @Test
    void maskLikeWhenNoColourAndDepthWritten() {
        assertTrue(Lane2ImmediateRecorder.facet$jmMaskLike(state(0, 1)));
    }

    /** A tile/grid shape: colour written (any channel) is not a mask, even with depth on. */
    @Test
    void notMaskLikeWhenColourWritten() {
        assertFalse(Lane2ImmediateRecorder.facet$jmMaskLike(state(0x7, 1)));
        assertFalse(Lane2ImmediateRecorder.facet$jmMaskLike(state(0x8, 1)));
    }

    /** A confinement consumer (depth tested, not written) is not a mask. */
    @Test
    void notMaskLikeWhenDepthNotWritten() {
        assertFalse(Lane2ImmediateRecorder.facet$jmMaskLike(state(0, 0)));
    }

    /** Short and null states answer false instead of reading past the array. */
    @Test
    void notMaskLikeForShortOrNullState() {
        assertFalse(Lane2ImmediateRecorder.facet$jmMaskLike(new int[7]));
        assertFalse(Lane2ImmediateRecorder.facet$jmMaskLike(null));
    }
}
