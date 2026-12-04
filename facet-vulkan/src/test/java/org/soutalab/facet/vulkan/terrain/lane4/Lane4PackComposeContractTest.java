package org.soutalab.facet.vulkan.terrain.lane4;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.lod.LodTileDesc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contracts for Pack ON (Tier 1 compose) mid-band continuity:
 * <ul>
 *   <li>{@code LOD_FRAGMENT_PACK} relies on per-pixel {@code depthtex1 < 0.999999} masking and
 *       must not additionally discard on {@code nearOverlapMask16} or {@code nearFade} (while
 *       {@code LOD_FRAGMENT_VANILLA} retains both for the Option A pre-pass).</li>
 *   <li>{@code LodCullStage.cull(..., skipFullNearOverlap = false)} retains {@code 0xFFFF}-overlap
 *       L1 tiles so Pack compose fills any pixel left sky by partial-section residency or Lane 1
 *       Hi-Z gaps.</li>
 *   <li>{@code Lane4LodFrontend.buildFarMvp(..., packCompose = true, ...)} uses an 8 m near plane
 *       so near-edge and mid-band tiles are not clipped by the Option A {@code RD*16 - 48} plane.</li>
 * </ul>
 */
class Lane4PackComposeContractTest {

    @Test
    void packFragmentUsesDepthtex1WithoutRedundantOverlapOrNearFadeDiscard() {
        String packFrag = Lane4Shaders.LOD_FRAGMENT_PACK;
        String packMain = packFrag.substring(packFrag.indexOf("void main()"));
        assertTrue(packMain.contains("if (nearDepth < 0.999999)"),
                "Pack compose must protect near opaque geometry via depthtex1");
        assertFalse(packMain.contains("overlapMask"),
                "Pack compose must not stack chunk-level overlapMask discard on top of depthtex1");
        assertFalse(packMain.contains("bayer4x4("),
                "Pack compose must not stack nearFade Bayer discard on top of depthtex1");

        String vanillaFrag = Lane4Shaders.LOD_FRAGMENT_VANILLA;
        String vanillaMain = vanillaFrag.substring(vanillaFrag.indexOf("void main()"));
        assertTrue(vanillaMain.contains("overlapMask"),
                "Option A vanilla pre-pass still needs overlapMask discard");
        assertTrue(vanillaMain.contains("bayer4x4("),
                "Option A vanilla pre-pass still needs nearFade Bayer dither");
    }

    @Test
    void packComposeCullKeepsFullOverlapL1Tiles() {
        LodTileDesc fullOverlapL1 = new LodTileDesc(0, 0, 0,
                LodTileDesc.packLodAndFlags(1, true, 0xFFFF),
                0L, 0L, 12, 0, LodTileDesc.packYBounds(60, 120), 0);
        LodTileDesc[] descs = {fullOverlapL1};
        LodCullStage.VisibleSet vis = new LodCullStage.VisibleSet();

        LodCullStage.cull(descs, 1, new CameraPose(0, 100, 0, 0, 0), null, vis, true);
        assertEquals(0, vis.visibleTiles, "Option A skips 0xFFFF-overlap L1 tiles");

        LodCullStage.cull(descs, 1, new CameraPose(0, 100, 0, 0, 0), null, vis, false);
        assertEquals(1, vis.visibleTiles, "Pack compose retains 0xFFFF-overlap L1 tiles for depthtex1");
        assertEquals(1, vis.opaqueCount);
    }

    @Test
    void packComposeFarMvpUsesShortNearPlane() {
        float[] proj = {
                1.0f, 0, 0, 0,
                0, 1.5f, 0, 0,
                0, 0, -1.0005f, -1.0f,
                0, 0, -0.1f, 0
        };
        float[] mv = {
                1, 0, 0, 0,
                0, 1, 0, 0,
                0, 0, 1, 0,
                0, 0, 0, 1
        };
        float[] packMvp = new float[16];
        float[] optionAMvp = new float[16];
        Lane4LodFrontend.buildFarMvp(proj, mv, 12, 64, true, packMvp);
        Lane4LodFrontend.buildFarMvp(proj, mv, 12, 64, false, optionAMvp);

        // Point at z = -100m (inside RD 12 Option A nearLod=144m, outside Pack nearLod=8m)
        float zPack = (packMvp[10] * (-100.0f) + packMvp[14]) / 100.0f;
        float zOptA = (optionAMvp[10] * (-100.0f) + optionAMvp[14]) / 100.0f;
        assertTrue(zPack > 0.0f && zPack < 1.0f,
                "Pack compose must keep z=-100m inside Vulkan [0,1] depth, got " + zPack);
        assertTrue(zOptA < 0.0f,
                "Option A clips z=-100m ahead of RD*16-48=144m, got " + zOptA);
    }
}
