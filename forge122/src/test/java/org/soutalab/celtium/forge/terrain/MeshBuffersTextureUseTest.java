package org.soutalab.celtium.forge.terrain;

import org.junit.jupiter.api.Test;
import org.soutalab.celtium.core.geometry.PackedAxisQuad;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The mesh buffers' distinct-texture record: the one funnel every quad of a section
 * passes through (axis-packed and general alike, fluids and LittleTiles included) is
 * what feeds the animation gate's residency ledger, so both add paths must note their
 * texture index, duplicates must collapse, and a reset must start the record over -
 * a stale record would register the previous build's sprites under the new build.
 */
class MeshBuffersTextureUseTest {

    private static PackedAxisQuad axisQuad(int textureIndex) {
        return PackedAxisQuad.of(0, 0, 0, 0, false, 16, 16, textureIndex,
                0, 0, 15, 0, 255, 255, 255, 255, 0);
    }

    private static void generalQuad(MeshBuffers buffers, int textureIndex) {
        buffers.addGeneralQuad(TerrainLayer.SOLID.ordinal(), new float[12], textureIndex, 0,
                0, 0, new int[4], 255, 0, 0, 0.0f, 0.0f);
    }

    private static List<Integer> distinct(MeshBuffers buffers) {
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < buffers.distinctTextureCount(); i++) {
            out.add(buffers.distinctTextureAt(i));
        }
        return out;
    }

    @Test
    void bothAddPathsNoteTheirTextureInFirstUseOrder() {
        MeshBuffers buffers = new MeshBuffers();
        buffers.reset(false, false);
        buffers.addAxisQuad(TerrainLayer.SOLID.ordinal(), axisQuad(7), (short) 0, 0, 0, 0.0f, 0.0f);
        generalQuad(buffers, 9);
        buffers.addAxisQuad(TerrainLayer.SOLID.ordinal(), axisQuad(7), (short) 0, 0, 0, 0.0f, 0.0f);
        generalQuad(buffers, 9);
        buffers.addAxisQuad(TerrainLayer.CUTOUT.ordinal(), axisQuad(11), (short) 0, 0, 0, 0.0f, 0.0f);
        assertEquals(List.of(7, 9, 11), distinct(buffers),
                "each texture once, in first-use order, across layers and quad kinds");
    }

    @Test
    void resetStartsTheRecordOver() {
        MeshBuffers buffers = new MeshBuffers();
        buffers.reset(false, false);
        buffers.addAxisQuad(TerrainLayer.SOLID.ordinal(), axisQuad(7), (short) 0, 0, 0, 0.0f, 0.0f);
        assertEquals(List.of(7), distinct(buffers));
        buffers.reset(false, false);
        assertEquals(List.of(), distinct(buffers), "the previous build's record is gone");
        buffers.addAxisQuad(TerrainLayer.SOLID.ordinal(), axisQuad(7), (short) 0, 0, 0, 0.0f, 0.0f);
        assertEquals(List.of(7), distinct(buffers),
                "the same index is recorded again for the new build, not stamp-suppressed");
    }

    @Test
    void largeTextureIndicesAreRecorded() {
        MeshBuffers buffers = new MeshBuffers();
        buffers.reset(false, false);
        buffers.addAxisQuad(TerrainLayer.SOLID.ordinal(), axisQuad(5000), (short) 0, 0, 0, 0.0f, 0.0f);
        generalQuad(buffers, 70000);
        assertEquals(List.of(5000, 70000), distinct(buffers));
    }
}
