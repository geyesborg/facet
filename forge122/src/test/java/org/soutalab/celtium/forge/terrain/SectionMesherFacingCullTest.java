package org.soutalab.celtium.forge.terrain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The D11-a candidate A-4 contract for facing culling in the general emitter
 * (candidate A-2): a state whose general quads carry cull facings - the shape of a
 * full cube whose faces escaped the axis path, or of an ordinary model's per-facing
 * quads - emits nothing at all for a section buried in occluders, and loses exactly
 * the quads whose facing neighbour occludes.
 */
class SectionMesherFacingCullTest {

    private static final int ESCAPED = 9;
    private static final int SOLID_LAYER = TerrainLayer.SOLID.ordinal();

    /** A full-cube occluder whose six faces live in the general pool, one quad per facing. */
    private static SectionMesherTest.Stub stub() {
        SectionMesherTest.Stub stub = new SectionMesherTest.Stub();
        SectionMesherTest.Stub.Row row = stub.rows[ESCAPED];
        row.fullCube = true;
        row.occludes = true;
        float[] face = {0, 1, 0, 0, 1, 1, 1, 1, 1, 1, 1, 0};
        row.quads = new float[][]{face, face, face, face, face, face};
        row.quadCullFaces = new int[]{0, 1, 2, 3, 4, 5};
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
    void buriedSectionEmitsNoGeneralAndNoAxisQuads() {
        WorldSectionSnapshot snap = snapshot();
        java.util.Arrays.fill(snap.states(), ESCAPED);
        MeshBuffers out = mesh(snap, stub());
        assertEquals(0, out.generalCount(SOLID_LAYER),
                "every general quad's facing neighbour occludes: nothing may emit");
        assertEquals(0, out.axisCount(SOLID_LAYER),
                "a fully occluded section exposes no axis faces either");
    }

    @Test
    void exposedCellEmitsAllSixFacingQuads() {
        WorldSectionSnapshot snap = snapshot();
        set(snap, 8, 8, 8, ESCAPED);
        MeshBuffers out = mesh(snap, stub());
        assertEquals(6, out.generalCount(SOLID_LAYER),
                "against air no cull facing fires: all six quads emit");
    }

    @Test
    void onlyTheOccludedFacingIsCulled() {
        WorldSectionSnapshot snap = snapshot();
        set(snap, 8, 8, 8, ESCAPED);
        // Stub state 1 is the opaque stone row: it occludes the centre cell's EAST face.
        set(snap, 9, 8, 8, 1);
        MeshBuffers out = mesh(snap, stub());
        assertEquals(5, out.generalCount(SOLID_LAYER),
                "exactly the EAST-facing quad is dropped");
    }
}
