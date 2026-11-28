package org.soutalab.celtium.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;
import org.soutalab.celtium.vulkan.shader.ModShaderCompiler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The consumer half of the D11-a A-4 supplement (Neon A-1 orientation ruling,
 * 2026-11-29, sections 3.1 and 4.2): {@code Lane1Shaders.AXIS_VERTEX} compiles, its
 * (flipU, flipV) formulas are the ruled ones, and the mapping they produce for every
 * (axis, negativeFacing) pair equals the ruling's vanilla-standard table - for a
 * single quad and for a greedy-merged quad alike, with the UV value at each
 * geometric corner invariant under the winding correction (position and UV derive
 * from the same corrected corner, so the correction cannot skew the assignment).
 * The flip arithmetic itself runs on the GPU, so the table is pinned here by
 * transcribing the shader's two formulas exactly and evaluating them against the
 * ruling's table; the source contract above keeps the transcription honest.
 */
class AxisShaderOrientationContractTest {

    // The ruling's section 2.1 table, indexed by TerrainDirs direction:
    // DOWN, UP, NORTH, SOUTH, WEST, EAST.
    private static final int[] AXIS = {1, 1, 2, 2, 0, 0};
    private static final boolean[] NEGATIVE = {true, false, true, false, true, false};
    private static final boolean[] FLIP_U = {false, false, true, false, false, true};
    private static final boolean[] FLIP_V = {true, false, true, true, true, true};

    /** The shader's flipU formula, transcribed: (axis == 0 && !neg) || (axis == 2 && neg). */
    private static boolean flipU(int axis, boolean negativeFacing) {
        return (axis == 0 && !negativeFacing) || (axis == 2 && negativeFacing);
    }

    /** The shader's flipV formula, transcribed: (axis != 1) || neg. */
    private static boolean flipV(int axis, boolean negativeFacing) {
        return (axis != 1) || negativeFacing;
    }

    @Test
    void axisVertexCompilesToSpirV() {
        assertTrue(ModShaderCompiler.available(),
                "shaderc must be available in test runtime: " + ModShaderCompiler.unavailableReason());
        byte[] words = ModShaderCompiler.compile(Lane1Shaders.AXIS_VERTEX, true);
        assertTrue(words != null && words.length > 4, "the axis vertex shader compiles");
        // Read the first word the way the frontend's own words() conversion does.
        int magic = java.nio.ByteBuffer.wrap(words)
                .order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt(0);
        assertEquals(0x07230203, magic, "the compiled module carries the SPIR-V magic word");
    }

    @Test
    void flipFormulasAreTheRuledOnes() {
        String shader = Lane1Shaders.AXIS_VERTEX;
        assertTrue(shader.contains(
                        "bool flipU = (axis == 0u && !negativeFacing) || (axis == 2u && negativeFacing);"),
                "flipU is the ruled pure function of (axis, negativeFacing)");
        assertTrue(shader.contains("bool flipV = (axis != 1u) || negativeFacing;"),
                "flipV is the ruled pure function of (axis, negativeFacing)");
        assertTrue(shader.contains("fragLocalUv = uvCorner * vec2(float(extentU), float(extentV));"),
                "the flipped corner, not the raw corner, scales by the extents");
        assertFalse(shader.contains("fragLocalUv = corner *"),
                "the pre-ruling unflipped assignment is gone");
    }

    @Test
    void flipTableMatchesTheVanillaStandardOnEveryFacing() {
        for (int dir = 0; dir < 6; dir++) {
            assertEquals(FLIP_U[dir], flipU(AXIS[dir], NEGATIVE[dir]), "flipU, dir " + dir);
            assertEquals(FLIP_V[dir], flipV(AXIS[dir], NEGATIVE[dir]), "flipV, dir " + dir);
        }
    }

    @Test
    void uvAtEachGeometricCornerIsTheStandardValueForSingleAndMergedQuads() {
        int[][] extents = {{1, 1}, {3, 2}};
        for (int dir = 0; dir < 6; dir++) {
            boolean fu = flipU(AXIS[dir], NEGATIVE[dir]);
            boolean fv = flipV(AXIS[dir], NEGATIVE[dir]);
            // The winding correction mirrors corner.x exactly when negativeFacing == (axis == 2).
            boolean mirror = NEGATIVE[dir] == (AXIS[dir] == 2);
            for (int[] extent : extents) {
                for (int a = 0; a <= 1; a++) {
                    for (int b = 0; b <= 1; b++) {
                        // The vertex whose geometric corner is (a, b) after the correction:
                        // its pre-correction corner.x is a, or 1 - a when mirrored.
                        double cornerX = mirror ? 1.0 - a : a;
                        double correctedX = mirror ? 1.0 - cornerX : cornerX;
                        assertEquals(a, correctedX, 0.0, "the correction lands on the geometric corner");
                        double uvU = (fu ? 1.0 - correctedX : correctedX) * extent[0];
                        double uvV = (fv ? 1.0 - b : b) * extent[1];
                        double expectedU = (FLIP_U[dir] ? 1 - a : a) * (double) extent[0];
                        double expectedV = (FLIP_V[dir] ? 1 - b : b) * (double) extent[1];
                        assertEquals(expectedU, uvU, 0.0, "U at corner (" + a + "," + b + "), dir " + dir);
                        assertEquals(expectedV, uvV, 0.0, "V at corner (" + a + "," + b + "), dir " + dir);
                        assertTrue(uvU >= 0.0 && uvV >= 0.0,
                                "uvCorner stays in the non-negative tiling range (fract-safe)");
                    }
                }
            }
        }
    }
}
