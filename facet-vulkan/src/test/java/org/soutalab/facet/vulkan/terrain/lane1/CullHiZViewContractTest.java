package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The previous-frame Hi-Z occlusion wiring (issue #429 section 14): the uniform block's layout, the shader's
 * use of it, and the reduction direction the pyramid build takes.
 * <p>
 * The test is opt-in and its depth convention is a calibration parameter, so what is pinned here is that the
 * two halves of the pair agree: the block the host writes is the block the shader declares, and the pyramid's
 * reduction direction is the one the test's comparison assumes.
 */
class CullHiZViewContractTest {

    @Test
    void theUniformBlockIsMat4ThenVec4AtTheDocumentedOffsets() {
        assertEquals(80, CullHiZView.BYTES);
        assertEquals(0, CullHiZView.MATRIX_OFFSET);
        assertEquals(64, CullHiZView.PARAMS_OFFSET);
        assertEquals(8, CullHiZView.HIZ_PUSH_BYTES);
    }

    @Test
    void writePlacesTheMatrixThenTheFourParameters() {
        float[] viewProj = new float[16];
        for (int i = 0; i < 16; i++) {
            viewProj[i] = i + 0.5f;
        }
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment block = arena.allocate(CullHiZView.BYTES);

            CullHiZView.write(block, viewProj, true);

            for (int i = 0; i < 16; i++) {
                assertEquals(viewProj[i], block.get(ValueLayout.JAVA_FLOAT, i * 4L), "matrix element " + i);
            }
            assertEquals(CullHiZView.marginBlocks(), block.get(ValueLayout.JAVA_FLOAT, 64L));
            assertEquals(CullHiZView.depthSign(), block.get(ValueLayout.JAVA_FLOAT, 68L));
            assertEquals(0.0f, block.get(ValueLayout.JAVA_FLOAT, 72L), "the reserved word stays zero");
            assertEquals(1.0f, block.get(ValueLayout.JAVA_FLOAT, 76L), "a valid pyramid enables the test");

            CullHiZView.write(block, viewProj, false);
            assertEquals(0.0f, block.get(ValueLayout.JAVA_FLOAT, 76L), "no pyramid disables the test");
        }
    }

    @Test
    void aShortMatrixFillsTheRestWithZeroInsteadOfReadingPastIt() {
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment block = arena.allocate(CullHiZView.BYTES);
            CullHiZView.write(block, new float[] {1.0f, 2.0f}, false);

            assertEquals(1.0f, block.get(ValueLayout.JAVA_FLOAT, 0L));
            assertEquals(2.0f, block.get(ValueLayout.JAVA_FLOAT, 4L));
            assertEquals(0.0f, block.get(ValueLayout.JAVA_FLOAT, 8L));
            assertEquals(0.0f, block.get(ValueLayout.JAVA_FLOAT, 60L));
        }
    }

    @Test
    void theMarginIsNeverNegativeAndTheDepthSignIsAUnit() {
        assertTrue(CullHiZView.marginBlocks() >= 0.0f);
        assertEquals(1.0f, Math.abs(CullHiZView.depthSign()));
    }

    @Test
    void theReductionDirectionFollowsTheDepthSign() {
        assertEquals(CullHiZView.depthSign() < 0.0f, CullHiZView.reduceMax(),
                "a normal-Z projection reduces with MAX (the farthest occluder), reverse-Z with MIN");
    }

    @Test
    void theCullShaderDeclaresTheBlockAndAppliesTheTestAfterTheFrustum() {
        String shader = Lane1Shaders.CULL_COMPUTE;
        assertTrue(shader.contains("binding = 5) uniform HiZView"), "the uniform block is bound at 5");
        assertTrue(shader.contains("mat4 hiZViewProj;"));
        assertTrue(shader.contains("vec4 hiZParams;"));
        assertTrue(shader.contains("bool hiZOccluded(vec3 mn, vec3 mx)"));
        assertTrue(shader.contains("texelFetch(hiZ, ivec2(x, y), level).r"),
                "cells are fetched at the level the footprint selects");
        assertTrue(shader.contains("if (hiZView.hiZParams.w < 0.5) return false;"),
                "an invalid pyramid keeps the section");
        assertTrue(shader.contains("if (clip.w <= 1.0e-6) return false;"),
                "a corner behind the eye keeps the section");
        assertTrue(shader.indexOf("if (!frustumVisible(mn, mx)) return;")
                        < shader.indexOf("if (hiZOccluded(mn, mx)) return;"),
                "the frustum result stays the conservative floor");
        assertTrue(shader.contains("occluder > farDepth : occluder < farDepth"),
                "the comparison follows the documented depth sign");
    }

    @Test
    void theHiZBuildReducesInTheDirectionTheTestAssumes() {
        String shader = Lane1Shaders.HIZ_COMPUTE;
        assertTrue(shader.contains("int reduceMax;"));
        assertTrue(shader.contains("d = reduceMax ? max(d, s) : min(d, s);"),
                "the pyramid stores the farthest occluder in each cell");
        assertFalse(shader.contains("d = max(d, texelFetch"),
                "the unconditional MAX reduction the coverage proof cannot use is gone");
    }
}
