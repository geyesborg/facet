package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.terrain.lane4.LodFogCurve;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * q-facet-v040-0822 (play-report item 2-継): with LOD enabled, Lane 1 (near
 * terrain) must be fed the same LodFogCurve-extended fog tuple Lane 4 uses, so
 * the near/LOD boundary carries no fog step. With LOD disabled the captured
 * vanilla tuple must pass through untouched (item 2's "no excess fog" verdict
 * is not reopened).
 */
class TerrainFogSharedCurveTest {

    @Test
    void lodDisabledPassesCapturedTupleThrough() {
        LodFogCurve.Effective eff = VulkanBackendAdapter.terrainFogForFrame(
                false, 128, 12, 1, 144.0f, 192.0f, 0.0f);
        assertEquals(1, eff.mode());
        assertEquals(144.0f, eff.start(), 0.001f);
        assertEquals(192.0f, eff.end(), 0.001f);
        assertEquals(0.0f, eff.density(), 0.0001f);
    }

    @Test
    void lodEnabledMatchesLane4ExtensionAtDistance128() {
        // RD12 near curve (144/192), LOD distance 128 chunks: Lane 4's far edge
        // is max(12*16+64, 128*16) = 2048, and Lane 1 must see the identical
        // extended tuple so both lanes agree on the fog factor at any distance.
        LodFogCurve.Effective lane1 = VulkanBackendAdapter.terrainFogForFrame(
                true, 128, 12, 1, 144.0f, 192.0f, 0.0f);
        LodFogCurve.Effective lane4 = LodFogCurve.extend(1, 144.0f, 192.0f, 0.0f, 2048.0f);
        assertEquals(lane4.mode(), lane1.mode());
        assertEquals(lane4.start(), lane1.start(), 0.001f);
        assertEquals(lane4.end(), lane1.end(), 0.001f);
        assertEquals(2048.0f, lane1.end(), 0.001f);
        assertEquals(1536.0f, lane1.start(), 0.001f);
    }

    @Test
    void lodEnabledExpDensityMatchesLane4() {
        // Horizon EXP (density 0.001, wall 3000) is past the far edge and
        // passes through identically on both lanes.
        LodFogCurve.Effective lane1 = VulkanBackendAdapter.terrainFogForFrame(
                true, 128, 12, 2, 0.0f, 0.0f, 0.001f);
        LodFogCurve.Effective lane4 = LodFogCurve.extend(2, 0.0f, 0.0f, 0.001f, 2048.0f);
        assertEquals(lane4.density(), lane1.density(), 0.000001f);
    }

    @Test
    void lodEnabledMediumExpFogPassesThroughUnstretched() {
        // Item 28 seat D1 (q-facet-v040-1121): underwater density 0.1 (wall
        // 30) is medium fog; neither lane may stretch it toward the LOD far
        // edge, or the underwater fog disappears.
        LodFogCurve.Effective lane1 = VulkanBackendAdapter.terrainFogForFrame(
                true, 128, 12, 2, 0.0f, 0.0f, 0.1f);
        assertEquals(0.1f, lane1.density(), 0.000001f);
    }

    @Test
    void lodEnabledShortRangeLinearFogPassesThroughUnstretched() {
        // Linear medium/effect fog (end inside the near scene) is the linear
        // form of the item 28 seat D1 exclusion: Lane 1 must keep the
        // captured curve even with LOD enabled.
        LodFogCurve.Effective lane1 = VulkanBackendAdapter.terrainFogForFrame(
                true, 128, 12, 1, 0.0f, 5.0f, 0.0f);
        assertEquals(1, lane1.mode());
        assertEquals(0.0f, lane1.start(), 0.001f);
        assertEquals(5.0f, lane1.end(), 0.001f);
    }

    @Test
    void farEdgeFloorUsesNearDistanceWhenLodDistanceIsSmall() {
        // LOD 16 chunks (=256) vs near RD 12: far edge floor is 12*16+64 = 256,
        // the same formula Lane4LodFrontend applies.
        LodFogCurve.Effective eff = VulkanBackendAdapter.terrainFogForFrame(
                true, 16, 12, 1, 144.0f, 192.0f, 0.0f);
        assertEquals(256.0f, eff.end(), 0.001f);
    }
}
