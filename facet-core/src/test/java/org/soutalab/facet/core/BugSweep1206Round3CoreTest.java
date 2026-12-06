package org.soutalab.facet.core;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.HiZOcclusion;
import org.soutalab.facet.core.mcpatcher.Colormap;
import org.soutalab.facet.core.mcpatcher.McPatcherProperties;
import org.soutalab.facet.core.mcpatcher.TileRange;
import org.soutalab.facet.core.shader.PackMatrixMath;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BugSweep1206Round3CoreTest {

    private static final float[] ORTHO = {
            0.01f, 0, 0, 0,
            0, 0.01f, 0, 0,
            0, 0, 1.0f, 0,
            0, 0, 0, 1.0f
    };

    private static HiZOcclusion.DepthPyramid flat(float depth) {
        return new HiZOcclusion.DepthPyramid() {
            @Override public int size(int level) { return Math.max(1, 128 >> level); }
            @Override public float depth(int level, int x, int y) { return depth; }
        };
    }

    @Test
    void hiZOcclusionDoesNotCullBoxProtrudingInFrontOfOccluder() {
        // Box spans z in [10, 12], occluder wall is at z = 11 (between near and far faces).
        // Front face is visible in front of the wall -> must NOT be occluded in either Z convention!
        assertFalse(HiZOcclusion.occluded(ORTHO, -10, -10, 10, 10, 10, 12, 0.0f, false, flat(11.0f)),
                "Normal-Z: box near face (10) is in front of occluder (11)");
        assertFalse(HiZOcclusion.occluded(ORTHO, -10, -10, 10, 10, 10, 12, 0.0f, true, flat(11.0f)),
                "Reverse-Z: box near face (12) is in front of occluder (11)");
        // Fully behind occluder -> occluded
        assertTrue(HiZOcclusion.occluded(ORTHO, -10, -10, 10, 10, 10, 12, 0.0f, false, flat(9.0f)));
        assertTrue(HiZOcclusion.occluded(ORTHO, -10, -10, 10, 10, 10, 12, 0.0f, true, flat(13.0f)));
    }

    @Test
    void mcPatcherPropertiesHandlesSpacesBeforeEqualsAndColon() {
        McPatcherProperties props = McPatcherProperties.parse("""
                tiles = 0-46
                method : ctm
                matchBlocks   =   minecraft:glass
                """);
        assertEquals("0-46", props.get("tiles"));
        assertEquals("ctm", props.get("method"));
        assertEquals("minecraft:glass", props.get("matchBlocks"));
    }

    @Test
    void tileRangeRejectsHugeOrMaxIntRangeWithoutHanging() {
        List<Integer> expanded = TileRange.expand(List.of("0-2147483647", "1-3"));
        assertEquals(List.of(TileRange.SKIP, 1, 2, 3), expanded);
    }

    @Test
    void colormapRejectsIntOverflowDimensions() {
        assertThrows(IllegalArgumentException.class, () -> new Colormap(new int[1], 65536, 65536));
    }

    @Test
    void packMatrixMathInvertRejectsSubnormalDeterminantOverflow() {
        float[] tiny = new float[16];
        tiny[0] = 1e-12f;
        tiny[5] = 1e-12f;
        tiny[10] = 1e-12f;
        tiny[15] = 1e-12f;
        float[] out = new float[16];
        assertFalse(PackMatrixMath.invert(tiny, out));
        assertEquals(1.0f, out[0]);
        assertEquals(1.0f, out[15]);
    }
}
