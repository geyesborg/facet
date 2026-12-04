package org.soutalab.facet.vulkan.terrain.lane4;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.frame.FrustumPlanes;
import org.soutalab.facet.core.lod.LodTileDesc;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * DIAG-LANE4 seat #2: the near scene's FAR plane (192 m at RD 12) must not cull Lane 4
 * tiles — LOD exists beyond that plane. Tiles at 300 m and 500 m in view must survive
 * {@link LodCullStage#cull}; the side planes must still cull, and the FAR-plane count is
 * kept as an instrument only.
 */
class LodCullStageFarPlaneTest {

    /** Camera at origin looking down +X; far plane at x = 192; left plane keeps x >= -10. */
    private static FrustumPlanes frustumFar192() {
        float[] c = new float[FrustumPlanes.FLOAT_COUNT];
        // LEFT (0): x + 10 >= 0
        c[0] = 1.0f;
        c[3] = 10.0f;
        // RIGHT (1), BOTTOM (2), TOP (3), NEAR (4): permissive (all zero)
        // FAR (5): -x + 192 >= 0
        c[FrustumPlanes.FAR * 4] = -1.0f;
        c[FrustumPlanes.FAR * 4 + 3] = 192.0f;
        return FrustumPlanes.of(c);
    }

    private static LodTileDesc tileAt(int originX) {
        return new LodTileDesc(originX, 0, 0,
                LodTileDesc.packLodAndFlags(1, true, 0x0000),
                0L, 0L, 10, 0, LodTileDesc.packYBounds(0, 64), 0);
    }

    @Test
    void tilesBeyondTheNearFarPlaneSurviveCulling() {
        LodTileDesc[] descs = {tileAt(300), tileAt(500), tileAt(-500)};
        LodCullStage.VisibleSet vis = new LodCullStage.VisibleSet();
        LodCullStage.cull(descs, 3, new CameraPose(0, 64, 0, 0, 0), frustumFar192(), vis);

        assertEquals(3, vis.testedTiles);
        assertEquals(2, vis.visibleTiles,
                "the 300 m and 500 m tiles are beyond the near FAR plane but must be visible");
        assertEquals(2, vis.opaqueCount);
        assertEquals(20, vis.opaqueQuads);
        assertEquals(2, vis.culledByFarPlane,
                "instrument: both surviving tiles fail the near FAR plane test");
        assertEquals(2, vis.visibleTilesL1);
    }

    @Test
    void sidePlanesStillCull() {
        LodTileDesc[] descs = {tileAt(-500)};
        LodCullStage.VisibleSet vis = new LodCullStage.VisibleSet();
        LodCullStage.cull(descs, 1, new CameraPose(0, 64, 0, 0, 0), frustumFar192(), vis);
        assertEquals(0, vis.visibleTiles, "a tile outside the LEFT plane is still culled");
    }
}
