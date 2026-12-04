package org.soutalab.facet.core.frame;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The previous-frame Hi-Z occlusion reference (issue #429 section 14). The shader mirrors this rule cell for
 * cell, so the pins here are the rule: a dropped box must be provably covered, and every approximation widens
 * the box rather than the cull.
 */
class HiZOcclusionTest {

    /** Column-major identity projection with a 1/50 screen scale: ndc = (x/50, y/50, z), w = 1. */
    private static float[] projection() {
        float[] matrix = new float[16];
        matrix[0] = 1.0f / 50.0f;
        matrix[5] = 1.0f / 50.0f;
        matrix[10] = 1.0f;
        matrix[15] = 1.0f;
        return matrix;
    }

    /** A pyramid whose cells all hold one depth value; {@code size(0)} is 100, halving each level. */
    private static HiZOcclusion.DepthPyramid flatPyramid(float depth) {
        return new HiZOcclusion.DepthPyramid() {
            @Override
            public int size(int level) {
                return Math.max(1, 100 >> level);
            }

            @Override
            public float depth(int level, int x, int y) {
                return depth;
            }
        };
    }

    /** A pyramid with per-cell depths; a missing cell reads as {@code absent}. */
    private static HiZOcclusion.DepthPyramid cellPyramid(int baseSize, Map<Long, Float> depths, float absent) {
        return new HiZOcclusion.DepthPyramid() {
            @Override
            public int size(int level) {
                return Math.max(1, baseSize >> level);
            }

            @Override
            public float depth(int level, int x, int y) {
                return depths.getOrDefault(((long) level << 40) ^ ((long) x << 20) ^ y, absent);
            }
        };
    }

    private static final float[] PROJECTION = projection();

    @Test
    void withoutAPyramidNothingIsEverOccluded() {
        assertFalse(HiZOcclusion.occluded(PROJECTION, -10, -10, 10, 10, 10, 12, 0.0f, false, null));
    }

    @Test
    void aBoxBehindAFullyCoveringOccluderIsDropped() {
        // Normal-Z: the stored depth is the farthest occluder in the cell; 5 is in front of the box's far face 12.
        assertTrue(HiZOcclusion.occluded(PROJECTION, -10, -10, 10, 10, 10, 12, 0.0f, false, flatPyramid(5.0f)));
    }

    @Test
    void aBoxTheOccluderDoesNotReachIsKept() {
        // The farthest occluder (20) is behind the box's far face, so the cell is not covered.
        assertFalse(HiZOcclusion.occluded(PROJECTION, -10, -10, 10, 10, 10, 12, 0.0f, false, flatPyramid(20.0f)));
    }

    @Test
    void oneUncoveredCellKeepsTheBox() {
        Map<Long, Float> depths = new HashMap<>();
        // Cell (0,0) at the level the footprint selects is covered; the next cell along is not.
        HiZOcclusion.DepthPyramid pyramid = cellPyramid(100, depths, 20.0f);
        assertFalse(HiZOcclusion.occluded(PROJECTION, -40, -10, 10, 10, 10, 12, 0.0f, false, pyramid),
                "a partially covered footprint is not a covered one");
    }

    /** A perspective projection whose clip w is the corner's depth, so a corner behind the eye has w <= 0. */
    private static float[] perspective() {
        float[] matrix = new float[16];
        matrix[0] = 1.0f / 50.0f;
        matrix[5] = 1.0f / 50.0f;
        matrix[10] = 1.0f;
        matrix[11] = 1.0f; // w = z
        matrix[15] = 0.0f;
        return matrix;
    }

    @Test
    void aCornerBehindTheEyePlaneKeepsTheBox() {
        // The box straddles the camera plane (z from -5 to 12 on the near side): no screen test is meaningful.
        assertFalse(HiZOcclusion.occluded(perspective(), -10, -10, -5, 10, 10, 12, 0.0f, false,
                flatPyramid(0.0f)));
        // A box wholly in front of the eye is still testable with the same projection.
        assertTrue(HiZOcclusion.occluded(perspective(), -10, -10, 10, 10, 10, 12, 0.0f, false,
                flatPyramid(-100.0f)));
    }

    @Test
    void theMotionMarginWidensTheBoxRatherThanTheCull() {
        // With no margin the footprint covers one cell; a cell in the widened footprint is uncovered, so the
        // margin can only take a drop away.
        HiZOcclusion.DepthPyramid pyramid = cellPyramid(100, Map.of(), 5.0f);
        assertTrue(HiZOcclusion.occluded(PROJECTION, -40, -10, 10, 10, 10, 12, 0.0f, false, pyramid));
        assertEquals(0, HiZOcclusion.levelForExtent(1, 100));
    }

    @Test
    void theReverseZBranchMirrorsTheComparison() {
        // Reverse-Z: larger depth is nearer, so the box's farthest face is its smallest corner depth (10) and a
        // covering cell stores a larger value.
        assertTrue(HiZOcclusion.occluded(PROJECTION, -10, -10, 10, 10, 10, 12, 0.0f, true, flatPyramid(15.0f)));
        assertFalse(HiZOcclusion.occluded(PROJECTION, -10, -10, 10, 10, 10, 12, 0.0f, true, flatPyramid(2.0f)),
                "an occluder behind the box's far face does not cover it");
    }

    @Test
    void theLevelIsTheOneWhereTheFootprintIsOneTexelWide() {
        assertEquals(0, HiZOcclusion.levelForExtent(1, 2048));
        assertEquals(3, HiZOcclusion.levelForExtent(256, 2048));
        assertEquals(0, HiZOcclusion.levelForExtent(2048, 2048), "the footprint already spans the pyramid");
        assertEquals(0, HiZOcclusion.levelForExtent(2048, 1), "a one-texel pyramid has one level");
        assertEquals(0, HiZOcclusion.levelForExtent(0, 100), "an empty footprint needs no reduction");
        assertEquals(1, HiZOcclusion.levelForExtent(64, 128));
    }

    @Test
    void anOffscreenFootprintClampsToThePyramidInsteadOfReadingOutside() {
        // The box projects far to the right of the screen; the clamp keeps the cell read inside the pyramid.
        boolean occluded = HiZOcclusion.occluded(PROJECTION, 400, -10, 10, 600, 10, 12, 0.0f, false,
                flatPyramid(5.0f));
        assertTrue(occluded, "the clamped cell is still a covered one");
    }

    @Test
    void anEmptyPyramidKeepsEverything() {
        HiZOcclusion.DepthPyramid empty = new HiZOcclusion.DepthPyramid() {
            @Override
            public int size(int level) {
                return 0;
            }

            @Override
            public float depth(int level, int x, int y) {
                return 0.0f;
            }
        };
        assertFalse(HiZOcclusion.occluded(PROJECTION, -10, -10, 10, 10, 10, 12, 0.0f, false, empty));
    }
}
