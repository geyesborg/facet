package org.soutalab.facet.vulkan.terrain.lane1;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.shader.ModShaderCompiler;

/**
 * Issue #1752, group 4 (tinted half): the terrain light-grid evaluation
 * carries the tinted coloured-light branch alongside the two older record
 * kinds. The branch's shape is the contract the Lux feed's encoding is
 * written against (red below -1.5 marks a tinted record, the channel is
 * recovered as -red - 2, brightness is level minus distance with the
 * brightest tinted source winning), so the GLSL is pinned here and every
 * stage that carries it is compiled end to end through the real compiler.
 */
class TintedColoredLightContractTest {

    @Test
    void vertexStagesCarryTheTintedBranchAndCompile() {
        for (String source : List.of(Lane1Shaders.AXIS_VERTEX, Lane1Shaders.GENERAL_VERTEX)) {
            assertTrue(source.contains("light.color.r < -1.5"),
                    "a tinted record is recognised by its red marker");
            assertTrue(source.contains("vec3(-light.color.r - 2.0, light.color.g, light.color.b)"),
                    "the tinted colour is recovered from the marker encoding");
            assertTrue(source.contains("candidate > tintedLevel"),
                    "among tinted sources the brightest wins, never a sum");
            assertTrue(source.contains("(tintedColor / peak) * (tintedLevel / 15.0)"),
                    "brightness comes from the level alone; the colour only tints");
            // Compiles end to end (the compile call is the check).
            compile(source, true);
        }
    }

    @Test
    void fragmentStagesStillCompileWithTheSharedLightGrid() {
        for (String source : List.of(Lane1Shaders.TERRAIN_FRAGMENT, Lane1Shaders.GENERAL_FRAGMENT)) {
            compile(source, false);
        }
    }

    private static void compile(String source, boolean vertex) {
        ByteBuffer.wrap(ModShaderCompiler.compile(source, vertex))
                .order(ByteOrder.LITTLE_ENDIAN);
    }
}
