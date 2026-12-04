package org.soutalab.facet.forge.terrain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The #429 section 10 duplicate-quad contract on the mesh path: a signed duplicate quad of
 * one state is emitted once, translated states keep their duplicates (blending the same quad
 * twice is not the same as once), and a table without the mask keeps every quad - the rule
 * removes duplicate submissions only, never a face the record needs.
 */
class SectionMesherDuplicateQuadCullTest {

    private static final int QUAD_STATE = 12;
    private static final int TRANSLUCENT_STATE = 13;
    private static final int SOLID_LAYER = TerrainLayer.SOLID.ordinal();
    private static final int TRANSLUCENT_LAYER = TerrainLayer.TRANSLUCENT.ordinal();

    /** A plane quad at y = 1 of the unit cell. */
    private static final float[] FACE = {0, 1, 0, 1, 1, 0, 1, 1, 1, 0, 1, 1};

    private static SectionMesherTest.Stub stub(boolean markDuplicate) {
        SectionMesherTest.Stub stub = new SectionMesherTest.Stub();
        SectionMesherTest.Stub.Row row = stub.rows[QUAD_STATE];
        row.fullCube = false;
        row.occludes = false;
        row.quads = new float[][]{FACE, FACE};
        row.quadTexture = 60;
        row.quadDuplicates = new boolean[]{false, markDuplicate};

        SectionMesherTest.Stub.Row translucent = stub.rows[TRANSLUCENT_STATE];
        translucent.fullCube = false;
        translucent.occludes = false;
        translucent.layer = TRANSLUCENT_LAYER;
        translucent.translucent = true;
        translucent.quads = new float[][]{FACE, FACE};
        translucent.quadTexture = 61;
        translucent.quadDuplicates = new boolean[]{false, true};
        return stub;
    }

    private static WorldSectionSnapshot snapshot() {
        WorldSectionSnapshot snap = new WorldSectionSnapshot();
        snap.fill(0, 0, 0);
        java.util.Arrays.fill(snap.skyLight(), (byte) 15);
        java.util.Arrays.fill(snap.blockLight(), (byte) 0);
        return snap;
    }

    private static void set(WorldSectionSnapshot snap, int x, int y, int z, int state) {
        snap.states()[WorldSectionSnapshot.index(x + 1, y + 1, z + 1)] = state;
    }

    private static MeshBuffers mesh(WorldSectionSnapshot snap, BlockFaceData data) {
        MeshBuffers out = new MeshBuffers();
        new SectionMesher().mesh(snap, data, MesherOptions.PACK_OFF, out);
        return out;
    }

    @Test
    void duplicateQuadIsEmittedOnce() {
        WorldSectionSnapshot snap = snapshot();
        set(snap, 3, 4, 5, QUAD_STATE);
        MeshBuffers out = mesh(snap, stub(true));
        assertEquals(1, out.generalCount(SOLID_LAYER),
                "two identical quads are one submission");
    }

    @Test
    void withoutTheMaskBothQuadsAreEmitted() {
        // The control arm: the same geometry with the mask clear emits twice, so the byte the
        // test above reads is the thing that decided it.
        WorldSectionSnapshot snap = snapshot();
        set(snap, 3, 4, 5, QUAD_STATE);
        MeshBuffers out = mesh(snap, stub(false));
        assertEquals(2, out.generalCount(SOLID_LAYER),
                "the control keeps both quads");
    }

    @Test
    void translucentDuplicatesAreKept() {
        WorldSectionSnapshot snap = snapshot();
        set(snap, 3, 4, 5, TRANSLUCENT_STATE);
        MeshBuffers out = mesh(snap, stub(true));
        assertEquals(2, out.generalCount(TRANSLUCENT_LAYER),
                "a translucent state's duplicate still blends twice: the mask must not drop it");
    }
}
