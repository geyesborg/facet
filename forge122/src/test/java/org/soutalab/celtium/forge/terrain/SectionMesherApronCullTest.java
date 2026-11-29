package org.soutalab.celtium.forge.terrain;

import org.junit.jupiter.api.Test;
import org.soutalab.celtium.core.geometry.PackedAxisQuad;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * R-124 path 3 regression: the same-state correction read its neighbour over the
 * whole 18^3 candidate board - apron included - with no range check, so a
 * same-state-culling full cube (the stub's glass row, {@code BlockBreakable} in the
 * real table) sitting in the apron layer a direction points out of made the read
 * leave the snapshot array and the whole build completed exceptionally. In a built
 * world, glass spans section borders, so most sections carried such a cell in their
 * top or bottom apron and most builds died; in natural terrain the apron is
 * glass-free and nothing failed. These tests pin the apron seats and the unchanged
 * inner behaviour (an apron neighbour of the same state still culls the inner face).
 */
class SectionMesherApronCullTest {

    private static final int STONE = 1;
    private static final int GLASS = 3;

    private static WorldSectionSnapshot snapshot() {
        WorldSectionSnapshot snap = new WorldSectionSnapshot();
        snap.fill(0, 0, 0);
        java.util.Arrays.fill(snap.skyLight(), (byte) 15);
        java.util.Arrays.fill(snap.blockLight(), (byte) 0);
        return snap;
    }

    /** Sets a cell by section-local coordinates (0..15). */
    private static void set(WorldSectionSnapshot snap, int x, int y, int z, int state) {
        snap.states()[WorldSectionSnapshot.index(x + 1, y + 1, z + 1)] = state;
    }

    /** Sets a cell by raw snapshot coordinates (0..17), apron included. */
    private static void setApron(WorldSectionSnapshot snap, int x, int y, int z, int state) {
        snap.states()[WorldSectionSnapshot.index(x, y, z)] = state;
    }

    private static MeshBuffers mesh(WorldSectionSnapshot snap, BlockFaceData data) {
        MeshBuffers out = new MeshBuffers();
        new SectionMesher().mesh(snap, data, MesherOptions.PACK_OFF, out);
        return out;
    }

    /** Total unit-face area of one texture's quads in a layer (greedy-proof). */
    private static int faceArea(MeshBuffers out, int layer, int texture) {
        int area = 0;
        for (int i = 0; i < out.axisCount(layer); i++) {
            PackedAxisQuad quad = out.axisQuad(layer, i);
            if (quad.textureIndex() == texture) {
                area += quad.extentU() * quad.extentV();
            }
        }
        return area;
    }

    @Test
    void glassAcrossTheBottomApronLayerDoesNotFailTheBuild() {
        WorldSectionSnapshot snap = snapshot();
        for (int x = 0; x < WorldSectionSnapshot.SIZE; x++) {
            for (int z = 0; z < WorldSectionSnapshot.SIZE; z++) {
                setApron(snap, x, 0, z, GLASS);
            }
        }
        set(snap, 8, 8, 8, STONE);
        MeshBuffers out = mesh(snap, new SectionMesherTest.Stub());
        assertEquals(6, faceArea(out, TerrainLayer.SOLID.ordinal(), 10),
                "the inner stone keeps all six faces");
        assertEquals(0, out.axisCount(TerrainLayer.CUTOUT.ordinal()),
                "apron cells never emit faces of their own");
    }

    @Test
    void glassAcrossTheTopApronLayerDoesNotFailTheBuild() {
        WorldSectionSnapshot snap = snapshot();
        for (int x = 0; x < WorldSectionSnapshot.SIZE; x++) {
            for (int z = 0; z < WorldSectionSnapshot.SIZE; z++) {
                setApron(snap, x, WorldSectionSnapshot.SIZE - 1, z, GLASS);
            }
        }
        set(snap, 8, 8, 8, STONE);
        MeshBuffers out = mesh(snap, new SectionMesherTest.Stub());
        assertEquals(6, faceArea(out, TerrainLayer.SOLID.ordinal(), 10));
        assertEquals(0, out.axisCount(TerrainLayer.CUTOUT.ordinal()));
    }

    @Test
    void glassAtTheSnapshotCornersDoesNotFailTheBuild() {
        WorldSectionSnapshot snap = snapshot();
        setApron(snap, 0, 0, 0, GLASS);
        setApron(snap, 17, 17, 17, GLASS);
        MeshBuffers out = mesh(snap, new SectionMesherTest.Stub());
        assertEquals(0, out.axisTotal());
        assertEquals(0, out.generalTotal());
    }

    @Test
    void apronGlassBelowStillCullsTheInnerGlassDownFace() {
        WorldSectionSnapshot snap = snapshot();
        set(snap, 8, 0, 8, GLASS);
        // The apron cell directly below the inner glass (snapshot (9, 0, 9)).
        setApron(snap, 9, 0, 9, GLASS);
        MeshBuffers out = mesh(snap, new SectionMesherTest.Stub());
        assertEquals(5, faceArea(out, TerrainLayer.CUTOUT.ordinal(), 20),
                "the shared face is culled by the same-state rule, as before the fix");
    }

    @Test
    void apronGlassAboveStillCullsTheInnerGlassUpFace() {
        WorldSectionSnapshot snap = snapshot();
        set(snap, 8, 15, 8, GLASS);
        // The apron cell directly above the inner glass (snapshot (9, 17, 9)).
        setApron(snap, 9, 17, 9, GLASS);
        MeshBuffers out = mesh(snap, new SectionMesherTest.Stub());
        assertEquals(5, faceArea(out, TerrainLayer.CUTOUT.ordinal(), 20),
                "the shared face is culled by the same-state rule, as before the fix");
    }
}
