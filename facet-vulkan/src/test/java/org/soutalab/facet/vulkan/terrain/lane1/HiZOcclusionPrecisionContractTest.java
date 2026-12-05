package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the Hi-Z occlusion precision fix (ISA lever #4, q-facet-v040-0285): on hardware the
 * shared test culled nothing at all (FACET_OCCLUSION_CENSUS sectionTests=2,300,797 against
 * sectionGpuOccluded=0). Two independent defects compounded:
 *
 * <ul>
 *   <li>The +0.0005 NDC epsilon. With near = 0.05 the depth slope is ~near/d^2, so at 100 m
 *   the slack equals ~100 m of depth: past an occluder 100 m away, no box could ever be
 *   culled, however far behind it sat.</li>
 *   <li>The mip choice. Sampling only the rect's 4 corners at mip = ceil(log2(maxDim)) lets
 *   a texel nearly twice the rect per axis vote; its MAX footprint absorbs empty depth
 *   (1.0) from well outside the rect.</li>
 * </ul>
 *
 * The fix tightens the epsilon to 0.00001 and samples a 3x3 grid one mip finer, where the
 * rect spans &lt; 2 texels per axis and therefore overlaps at most 3x3 texels - the grid
 * hits every overlapped texel, so the MAX over exactly those texels stays conservative.
 */
class HiZOcclusionPrecisionContractTest {

    /** Vulkan [0,1] NDC depth of a point at view distance d (near/far as in the G1 scene). */
    private static double ndcZ(double d, double near, double far) {
        return far / (far - near) - (far * near / (far - near)) / d;
    }

    private static boolean visible(double boxMinZ, double occluderDepth, double epsilon) {
        return boxMinZ <= occluderDepth + epsilon;
    }

    @Test
    void bothConsumersCarryTheFixedTest() {
        for (String shader : new String[]{Lane1Shaders.CULL_COMPUTE, Lane1Shaders.OCCLUSION_BOX_COMPUTE}) {
            assertTrue(shader.contains("occluderDepth + 0.00001"), "tightened epsilon missing");
            assertFalse(shader.contains("occluderDepth + 0.0005"), "old epsilon still present");
            assertTrue(shader.contains("floor(log2(maxDim))"), "fine-mip selection missing");
            assertTrue(shader.contains("fineMip <= maxMip"), "coarse fallback branch missing");
        }
    }

    @Test
    void oldEpsilonMadeDistantOcclusionMathematicallyImpossible() {
        double near = 0.05, far = 600.0;
        double occluder = ndcZ(100.0, near, far);
        // A box whose nearest point is 90 m behind an occluder at 100 m: genuinely occluded,
        // yet the old slack read it visible - the measured 0-cull defect.
        assertTrue(visible(ndcZ(190.0, near, far), occluder, 0.0005));
        assertFalse(visible(ndcZ(190.0, near, far), occluder, 0.00001));
        // Near field: 1 m behind an occluder at 20 m is occluded under the new slack too.
        assertFalse(visible(ndcZ(21.0, near, far), ndcZ(20.0, near, far), 0.00001));
    }

    @Test
    void newEpsilonStaysAboveTheNoiseFloor() {
        double near = 0.05, far = 600.0;
        // Coplanar front (difference exactly 0) stays visible: no false cull of the surface
        // that produced the pyramid value.
        assertTrue(visible(ndcZ(100.0, near, far), ndcZ(100.0, near, far), 0.00001));
        // The slack is ~2 m of depth at 100 m: dz/dd = B/d^2 with B = far*near/(far-near).
        double b = far * near / (far - near);
        double slackMetersAt100 = 0.00001 / (b / (100.0 * 100.0));
        assertTrue(slackMetersAt100 > 1.0 && slackMetersAt100 < 3.0,
                "slack at 100 m should be ~2 m, was " + slackMetersAt100);
        // FP32 has ~1.2e-7 absolute resolution near z = 1; the slack is ~84x that.
        assertTrue(0.00001 > 50.0 * Math.ulp(1.0f));
    }

    /**
     * The coverage claim behind the 3x3 grid: a segment of length &lt; 2 texels overlaps at
     * most 3 texels, and the sample points at its start, midpoint and end land in every
     * overlapped texel. Swept over offsets and extents (deterministic, no randomness).
     */
    @Test
    void threeByThreeGridHitsEveryOverlappedTexel() {
        for (double offset = 0.0; offset < 1.0; offset += 0.01) {
            for (double extent = 0.05; extent < 2.0; extent += 0.07) {
                double start = 3.0 + offset; // arbitrary texel cell, fractional start
                double end = start + extent;
                int firstTexel = (int) Math.floor(start);
                int lastTexel = (int) Math.floor(Math.nextDown(end));
                assertTrue(lastTexel - firstTexel <= 2, "span must stay within 3 texels");
                boolean[] hit = new boolean[3];
                for (double t : new double[]{0.0, 0.5, 1.0}) {
                    double p = start + (end - start) * t;
                    int texel = (int) Math.floor(p) - firstTexel;
                    if (texel >= 0 && texel < 3) {
                        hit[texel] = true;
                    }
                }
                for (int texel = firstTexel; texel <= lastTexel; texel++) {
                    assertTrue(hit[texel - firstTexel],
                            "texel " + texel + " missed for start=" + start + " extent=" + extent);
                }
            }
        }
    }
}
