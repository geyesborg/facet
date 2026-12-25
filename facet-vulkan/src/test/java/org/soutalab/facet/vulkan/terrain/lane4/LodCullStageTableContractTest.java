package org.soutalab.facet.vulkan.terrain.lane4;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.lod.LodTileDesc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link LodCullStage#cull} must refuse a desynced desc table / VisibleSet
 * before mutating the census, instead of stamping testedTiles and then
 * returning silently or throwing unnamed mid-loop with partial counts
 * already published.
 */
class LodCullStageTableContractTest {

    private static final CameraPose CAMERA = new CameraPose(0, 64, 0, 0, 0);

    private static LodTileDesc tile(int opaque, int translucent) {
        return new LodTileDesc(0, 0, 0,
                LodTileDesc.packLodAndFlags(1, true, 0x0000),
                0L, 0L, opaque, translucent, LodTileDesc.packYBounds(0, 64), 0);
    }

    @Test
    void desyncedTableIsRefusedBeforeTheCensusIsTouched() {
        LodTileDesc[] descs = {tile(10, 0)};
        LodCullStage.VisibleSet vis = new LodCullStage.VisibleSet();
        LodCullStage.cull(descs, 1, CAMERA, null, vis);
        assertEquals(1, vis.testedTiles);
        assertEquals(1, vis.visibleTiles);

        assertThrows(IllegalArgumentException.class,
                () -> LodCullStage.cull(descs, -1, CAMERA, null, vis));
        assertThrows(IllegalArgumentException.class,
                () -> LodCullStage.cull(null, 1, CAMERA, null, vis));
        assertThrows(IllegalArgumentException.class,
                () -> LodCullStage.cull(descs, 2, CAMERA, null, vis));
        assertThrows(IllegalArgumentException.class,
                () -> LodCullStage.cull(descs, 1, null, null, vis));
        assertThrows(IllegalArgumentException.class,
                () -> LodCullStage.cull(descs, 1, CAMERA, null, null));
        // The previous census survives every refusal untouched.
        assertEquals(1, vis.testedTiles);
        assertEquals(1, vis.visibleTiles);
        assertEquals(1, vis.opaqueCount);
    }

    @Test
    void driftedVisibleSetArraysAreRefusedBeforeTheCensusIsTouched() {
        LodTileDesc[] descs = {tile(10, 5)};
        LodCullStage.VisibleSet vis = new LodCullStage.VisibleSet();
        vis.translucentDistSq = new float[1];
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> LodCullStage.cull(descs, 1, CAMERA, null, vis));
        assertTrue(e.getMessage().contains("translucentDistSq"), e.getMessage());
        assertEquals(0, vis.testedTiles);

        vis.translucentDistSq = new float[256];
        vis.opaqueSlots = null;
        assertThrows(IllegalArgumentException.class,
                () -> LodCullStage.cull(descs, 1, CAMERA, null, vis));
        assertEquals(0, vis.testedTiles);
    }

    @Test
    void emptyTableAndZeroLengthSlotArraysStayLegal() {
        LodCullStage.VisibleSet vis = new LodCullStage.VisibleSet();
        LodCullStage.cull(null, 0, null, null, vis);
        assertEquals(0, vis.testedTiles);
        assertEquals(0, vis.visibleTiles);

        // Zero-length slot arrays grow instead of doubling zero forever.
        vis.opaqueSlots = new int[0];
        vis.translucentSlots = new int[0];
        vis.translucentDistSq = new float[0];
        LodCullStage.cull(new LodTileDesc[]{tile(10, 5), tile(3, 2)}, 2, CAMERA, null, vis);
        assertEquals(2, vis.testedTiles);
        assertEquals(2, vis.visibleTiles);
        assertEquals(2, vis.opaqueCount);
        assertEquals(13, vis.opaqueQuads);
        assertEquals(2, vis.translucentCount);
        assertEquals(7, vis.translucentQuads);
        assertEquals(vis.testedTiles,
                vis.inactiveTiles + vis.skippedFullOverlap + vis.frustumCulled + vis.visibleTiles);
    }
}
