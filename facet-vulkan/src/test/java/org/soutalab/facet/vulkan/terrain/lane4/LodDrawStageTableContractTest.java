package org.soutalab.facet.vulkan.terrain.lane4;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.lod.LodPassKind;
import org.soutalab.facet.core.lod.LodTileDesc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link LodDrawStage#recordPass} must refuse a desynced visible table by
 * name before writing any indirect command, instead of treating a null
 * kind as translucent, writing before the buffer for a negative base
 * index, or throwing unnamed after earlier commands are already in.
 * Every case passes a null command buffer / indirect buffer: a refusal
 * (or an empty pass) must never touch either.
 */
class LodDrawStageTableContractTest {

    private static LodTileDesc tile(int opaque, int translucent) {
        return new LodTileDesc(0, 0, 0,
                LodTileDesc.packLodAndFlags(1, true, 0x0000),
                0L, 0L, opaque, translucent, LodTileDesc.packYBounds(0, 64), 0);
    }

    private static LodCullStage.VisibleSet visible(int... opaqueSlots) {
        LodCullStage.VisibleSet vis = new LodCullStage.VisibleSet();
        vis.opaqueSlots = opaqueSlots;
        vis.opaqueCount = opaqueSlots.length;
        return vis;
    }

    @Test
    void nullKindVisibleAndDescsAreRefusedByName() {
        LodTileDesc[] descs = {tile(10, 0)};
        LodCullStage.VisibleSet vis = visible();
        IllegalArgumentException kind = assertThrows(IllegalArgumentException.class,
                () -> LodDrawStage.recordPass(null, null, 0, 2048, descs, vis, null));
        assertTrue(kind.getMessage().contains("kind"), kind.getMessage());
        IllegalArgumentException visible = assertThrows(IllegalArgumentException.class,
                () -> LodDrawStage.recordPass(null, null, 0, 2048, descs, null, LodPassKind.OPAQUE));
        assertTrue(visible.getMessage().contains("visible"), visible.getMessage());
        IllegalArgumentException table = assertThrows(IllegalArgumentException.class,
                () -> LodDrawStage.recordPass(null, null, 0, 2048, null, vis, LodPassKind.OPAQUE));
        assertTrue(table.getMessage().contains("descs"), table.getMessage());
    }

    @Test
    void commandWindowOutsideTheBufferIsRefusedByName() {
        LodTileDesc[] descs = {tile(10, 0)};
        LodCullStage.VisibleSet vis = visible();
        // A negative base used to address commands before the buffer.
        assertThrows(IllegalArgumentException.class,
                () -> LodDrawStage.recordPass(null, null, -1, 2048, descs, vis, LodPassKind.OPAQUE));
        assertThrows(IllegalArgumentException.class,
                () -> LodDrawStage.recordPass(null, null, 2049, 2048, descs, vis, LodPassKind.OPAQUE));
        assertThrows(IllegalArgumentException.class,
                () -> LodDrawStage.recordPass(null, null, 0, -1, descs, vis, LodPassKind.OPAQUE));
        // Empty pass at the exact end of the window stays legal.
        assertEquals(0, LodDrawStage.recordPass(null, null, 2048, 2048, descs, vis, LodPassKind.OPAQUE));
        assertEquals(0, LodDrawStage.recordPass(null, null, 0, 2048, descs, vis, LodPassKind.OPAQUE));
    }

    @Test
    void countDesyncedFromItsSlotsIsRefusedByName() {
        LodTileDesc[] descs = {tile(10, 0)};
        LodCullStage.VisibleSet vis = visible(0);
        vis.opaqueCount = 2;
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> LodDrawStage.recordPass(null, null, 0, 2048, descs, vis, LodPassKind.OPAQUE));
        assertTrue(e.getMessage().contains("desynced"), e.getMessage());
        vis.opaqueCount = -1;
        assertThrows(IllegalArgumentException.class,
                () -> LodDrawStage.recordPass(null, null, 0, 2048, descs, vis, LodPassKind.OPAQUE));
        vis.opaqueSlots = null;
        vis.opaqueCount = 0;
        assertThrows(IllegalArgumentException.class,
                () -> LodDrawStage.recordPass(null, null, 0, 2048, descs, vis, LodPassKind.OPAQUE));
    }

    @Test
    void slotOutsideTheDescTableIsRefusedBeforeAnyWrite() {
        LodTileDesc[] descs = {tile(10, 0)};
        // Second slot bad: the first command must not be written first.
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> LodDrawStage.recordPass(null, null, 0, 2048, descs,
                        visible(0, 9), LodPassKind.OPAQUE));
        assertTrue(e.getMessage().contains("slot 9"), e.getMessage());
        assertThrows(IllegalArgumentException.class,
                () -> LodDrawStage.recordPass(null, null, 0, 2048, descs,
                        visible(-1), LodPassKind.OPAQUE));
        LodTileDesc[] sparse = {null};
        IllegalArgumentException n = assertThrows(IllegalArgumentException.class,
                () -> LodDrawStage.recordPass(null, null, 0, 2048, sparse,
                        visible(0), LodPassKind.OPAQUE));
        assertTrue(n.getMessage().contains("null desc"), n.getMessage());
    }

    @Test
    void validTableWithNullCommandOrBufferIsRefusedByName() {
        LodTileDesc[] descs = {tile(10, 0)};
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> LodDrawStage.recordPass(null, null, 0, 2048, descs,
                        visible(0), LodPassKind.OPAQUE));
        assertTrue(e.getMessage().contains("cmd"), e.getMessage());
    }
}
