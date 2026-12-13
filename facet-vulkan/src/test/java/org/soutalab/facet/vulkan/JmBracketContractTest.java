package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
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

    /** A decoded state with the given depth test/write/func slots (3, 4, 7). */
    private static int[] depthState(int depthTest, int depthWrite, int depthFunc) {
        int[] state = new int[16];
        state[3] = depthTest;
        state[4] = depthWrite;
        state[7] = depthFunc;
        return state;
    }

    /** The grid's recorded shape against its own effective shape: LEQUAL on both sides agrees. */
    @Test
    void noMismatchWhenEffectiveMatchesRecorded() {
        // VK_COMPARE_OP_LESS_OR_EQUAL = 3, the image of GL LEQUAL (515) under facet$vkCompareOp.
        assertFalse(Lane2ImmediateRecorder.facet$jmDepthMismatch(depthState(1, 0, 515),
                new int[] {1, 0, 3}));
        // The mask's recorded shape: test on with ALWAYS (519 -> VK ALWAYS = 7), writing depth.
        assertFalse(Lane2ImmediateRecorder.facet$jmDepthMismatch(depthState(1, 1, 519),
                new int[] {1, 1, 7}));
        // A test-off group agrees with a test-off pipeline whatever the func slots say.
        assertFalse(Lane2ImmediateRecorder.facet$jmDepthMismatch(depthState(0, 0, 515),
                new int[] {0, 0, 3}));
    }

    /** Each term of the comparison can disagree on its own, and each is a mismatch. */
    @Test
    void mismatchWhenAnyTermDisagrees() {
        // Recorded testing, effectively not testing: the grid escapes by construction.
        assertTrue(Lane2ImmediateRecorder.facet$jmDepthMismatch(depthState(1, 0, 515),
                new int[] {0, 0, 3}));
        // Recorded LEQUAL, effectively ALWAYS: the plane is never consulted.
        assertTrue(Lane2ImmediateRecorder.facet$jmDepthMismatch(depthState(1, 0, 515),
                new int[] {1, 0, 7}));
        // Recorded writing, effectively not writing: the mask leaves nothing behind.
        assertTrue(Lane2ImmediateRecorder.facet$jmDepthMismatch(depthState(1, 1, 519),
                new int[] {1, 0, 7}));
    }

    /** The extent-mode selector (q-facet-v040-1638): a well-formed {@code <w>x<h>} parses. */
    @Test
    void tileDumpExtentParsesWellFormed() {
        assertArrayEquals(new int[] {512, 512},
                Lane2ImmediateRecorder.jmParseTileDumpExtent("512x512"));
        assertArrayEquals(new int[] {256, 128},
                Lane2ImmediateRecorder.jmParseTileDumpExtent("256x128"));
    }

    /** Malformed extent values select nothing instead of guessing a size. */
    @Test
    void tileDumpExtentRejectsMalformed() {
        assertNull(Lane2ImmediateRecorder.jmParseTileDumpExtent(null));
        assertNull(Lane2ImmediateRecorder.jmParseTileDumpExtent("512"));
        assertNull(Lane2ImmediateRecorder.jmParseTileDumpExtent("x512"));
        assertNull(Lane2ImmediateRecorder.jmParseTileDumpExtent("512x"));
        assertNull(Lane2ImmediateRecorder.jmParseTileDumpExtent("0x512"));
        assertNull(Lane2ImmediateRecorder.jmParseTileDumpExtent("512x-1"));
        assertNull(Lane2ImmediateRecorder.jmParseTileDumpExtent("wide"));
    }

    /** The delayed dump (q-facet-v040-1642): frames before the threshold do not fire, frames at/after it do. */
    @Test
    void tileDumpMinFrameGatesEarlyFrames() {
        assertFalse(Lane2ImmediateRecorder.jmTileDumpFrameReached(5L, 390L));
        assertFalse(Lane2ImmediateRecorder.jmTileDumpFrameReached(389L, 390L));
        assertTrue(Lane2ImmediateRecorder.jmTileDumpFrameReached(390L, 390L));
        assertTrue(Lane2ImmediateRecorder.jmTileDumpFrameReached(402L, 390L));
        assertTrue(Lane2ImmediateRecorder.jmTileDumpFrameReached(5L, 0L));
    }

    /** An unpublished effective state is not judged: null and short inputs answer false. */
    @Test
    void noMismatchWhenEffectiveUnpublished() {
        assertFalse(Lane2ImmediateRecorder.facet$jmDepthMismatch(depthState(1, 0, 515), null));
        assertFalse(Lane2ImmediateRecorder.facet$jmDepthMismatch(null, new int[] {1, 0, 3}));
        assertFalse(Lane2ImmediateRecorder.facet$jmDepthMismatch(new int[7],
                new int[] {1, 0, 3}));
    }

    /** The GUI readback's disc statistics (#1608): an all-white opaque disc reads mean 255 / near-white 1. */
    @Test
    void discStatsReadsWhiteDisc() {
        int[] pixels = new int[9 * 9];
        java.util.Arrays.fill(pixels, 0xFFFFFFFF);
        double[] stats = Lane2ImmediateRecorder.jmDiscStats(pixels, 9, 9, 4, 4, 4);
        org.junit.jupiter.api.Assertions.assertEquals(49.0, stats[0], 0.0);
        org.junit.jupiter.api.Assertions.assertEquals(255.0, stats[1], 0.0);
        org.junit.jupiter.api.Assertions.assertEquals(1.0, stats[4], 0.0);
        org.junit.jupiter.api.Assertions.assertEquals(1.0, stats[5], 0.0);
    }

    /** A terrain-coloured transparent disc is neither near-white nor opaque. */
    @Test
    void discStatsReadsTerrainDisc() {
        int[] pixels = new int[9 * 9];
        java.util.Arrays.fill(pixels, 0x00513C28);
        double[] stats = Lane2ImmediateRecorder.jmDiscStats(pixels, 9, 9, 4, 4, 4);
        org.junit.jupiter.api.Assertions.assertEquals(0x51, (int) stats[1]);
        org.junit.jupiter.api.Assertions.assertEquals(0.0, stats[4], 0.0);
        org.junit.jupiter.api.Assertions.assertEquals(0.0, stats[5], 0.0);
    }

    /** The tile fill's colour parse (#1608): exactly eight hex digits arm the instrument. */
    @Test
    void tileFillArgbParsesEightHexDigits() {
        org.junit.jupiter.api.Assertions.assertEquals(0xFFFF0000L,
                VulkanImmediateTextureRecordsPipeline.parseTileFillArgb("FFFF0000"));
        org.junit.jupiter.api.Assertions.assertEquals(0xFF000000L,
                VulkanImmediateTextureRecordsPipeline.parseTileFillArgb("FF000000"));
        org.junit.jupiter.api.Assertions.assertEquals(0xFF000000L,
                VulkanImmediateTextureRecordsPipeline.parseTileFillArgb(" ff000000 "));
    }

    /** Anything else leaves the instrument off: null, short, long and non-hex values. */
    @Test
    void tileFillArgbRejectsMalformed() {
        org.junit.jupiter.api.Assertions.assertEquals(0L,
                VulkanImmediateTextureRecordsPipeline.parseTileFillArgb(null));
        org.junit.jupiter.api.Assertions.assertEquals(0L,
                VulkanImmediateTextureRecordsPipeline.parseTileFillArgb("FF0000"));
        org.junit.jupiter.api.Assertions.assertEquals(0L,
                VulkanImmediateTextureRecordsPipeline.parseTileFillArgb("FFFF00000"));
        org.junit.jupiter.api.Assertions.assertEquals(0L,
                VulkanImmediateTextureRecordsPipeline.parseTileFillArgb("ZZZZ0000"));
        org.junit.jupiter.api.Assertions.assertEquals(0L,
                VulkanImmediateTextureRecordsPipeline.parseTileFillArgb("00000000"));
    }

    /** The clear components are the colour's channels in R, G, B, A order, normalised. */
    @Test
    void tileFillClearComponentsOrderChannels() {
        float[] red = VulkanImmediateTextureRecordsPipeline.tileFillClearComponents(0xFFFF0000L);
        org.junit.jupiter.api.Assertions.assertArrayEquals(
                new float[] {1.0f, 0.0f, 0.0f, 1.0f}, red, 0.0f);
        float[] black = VulkanImmediateTextureRecordsPipeline.tileFillClearComponents(0xFF000000L);
        org.junit.jupiter.api.Assertions.assertArrayEquals(
                new float[] {0.0f, 0.0f, 0.0f, 1.0f}, black, 0.0f);
        float[] mixed = VulkanImmediateTextureRecordsPipeline.tileFillClearComponents(0x80513C28L);
        org.junit.jupiter.api.Assertions.assertArrayEquals(new float[] {
                0x51 / 255.0f, 0x3C / 255.0f, 0x28 / 255.0f, 0x80 / 255.0f}, mixed, 0.0f);
    }

    /** Null and degenerate inputs answer zeros instead of reading past the array. */
    @Test
    void discStatsDegenerateInputs() {
        org.junit.jupiter.api.Assertions.assertEquals(0.0,
                Lane2ImmediateRecorder.jmDiscStats(null, 9, 9, 4, 4, 4)[0], 0.0);
        org.junit.jupiter.api.Assertions.assertEquals(0.0,
                Lane2ImmediateRecorder.jmDiscStats(new int[4], 9, 9, 4, 4, 0)[0], 0.0);
    }
}
