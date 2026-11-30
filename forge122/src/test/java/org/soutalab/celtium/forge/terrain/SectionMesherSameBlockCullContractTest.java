package org.soutalab.celtium.forge.terrain;

import org.junit.jupiter.api.Test;
import org.soutalab.celtium.core.geometry.PackedAxisQuad;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The contract for same-block culling across states (ZFIGHT-STATIC-HUNT-2026-11-30
 * section 5-2a, the minimal form): vanilla {@code BlockBreakable.shouldSideBeRendered}
 * drops the face against the same block whatever the state, so two states of one
 * non-glass breakable (a same-block cull group in the table) thin each other across
 * states - on the axis path and on the general path alike. The glass family is the
 * exception: its states carry no group, so a different state of the same glass block
 * keeps the shared faces, exactly as vanilla's identity special case does. Different
 * blocks never thin each other under this rule.
 */
class SectionMesherSameBlockCullContractTest {

    private static final int VARIANT_A = 10;
    private static final int VARIANT_B = 11;
    private static final int GLASSLIKE_A = 12;
    private static final int GLASSLIKE_B = 13;
    private static final int OTHER_BLOCK = 14;
    private static final int CUTOUT = TerrainLayer.CUTOUT.ordinal();

    /** Axis-path rows: full cubes that occlude nothing and cull against themselves. */
    private static SectionMesherTest.Stub axisStub() {
        SectionMesherTest.Stub stub = new SectionMesherTest.Stub();
        axisRow(stub, VARIANT_A, 1, 20);
        axisRow(stub, VARIANT_B, 1, 21);
        axisRow(stub, GLASSLIKE_A, 0, 22);
        axisRow(stub, GLASSLIKE_B, 0, 23);
        axisRow(stub, OTHER_BLOCK, 2, 24);
        return stub;
    }

    private static void axisRow(SectionMesherTest.Stub stub, int id, int group, int texture) {
        SectionMesherTest.Stub.Row row = stub.rows[id];
        row.occludes = false;
        row.cullsSame = true;
        row.sameBlockGroup = group;
        row.layer = CUTOUT;
        row.texture = texture;
    }

    /** One quad per facing, each carrying its facing as the cull face. */
    private static void sixFacings(SectionMesherTest.Stub.Row row) {
        float[] face = {0, 1, 0, 0, 1, 1, 1, 1, 1, 1, 1, 0};
        row.quads = new float[][]{face, face, face, face, face, face};
        row.quadCullFaces = new int[]{0, 1, 2, 3, 4, 5};
    }

    /** General-path rows: non-cubes whose baked quads carry their facings. */
    private static SectionMesherTest.Stub generalStub() {
        SectionMesherTest.Stub stub = new SectionMesherTest.Stub();
        generalRow(stub, VARIANT_A, 1);
        generalRow(stub, VARIANT_B, 1);
        generalRow(stub, OTHER_BLOCK, 2);
        return stub;
    }

    private static void generalRow(SectionMesherTest.Stub stub, int id, int group) {
        SectionMesherTest.Stub.Row row = stub.rows[id];
        row.fullCube = false;
        row.occludes = false;
        row.cullsSame = true;
        row.sameBlockGroup = group;
        row.layer = CUTOUT;
        sixFacings(row);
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

    /** Total face area (in unit faces) of one texture's axis quads - greedy-proof counting. */
    private static int faceArea(MeshBuffers out, int texture) {
        int area = 0;
        for (int i = 0; i < out.axisCount(CUTOUT); i++) {
            PackedAxisQuad quad = out.axisQuad(CUTOUT, i);
            if (quad.textureIndex() == texture) {
                area += quad.extentU() * quad.extentV();
            }
        }
        return area;
    }

    @Test
    void sameBlockVariantsCullTheirSharedFacesOnTheAxisPath() {
        WorldSectionSnapshot snap = snapshot();
        set(snap, 8, 8, 8, VARIANT_A);
        set(snap, 9, 8, 8, VARIANT_B);
        MeshBuffers out = mesh(snap, axisStub());
        assertEquals(5, faceArea(out, 20),
                "one block, two states: the first variant's face against the second is internal");
        assertEquals(5, faceArea(out, 21),
                "one block, two states: the second variant's face against the first is internal");
    }

    @Test
    void glassFamilyKeepsFacesAcrossStatesOnTheAxisPath() {
        WorldSectionSnapshot snap = snapshot();
        set(snap, 8, 8, 8, GLASSLIKE_A);
        set(snap, 9, 8, 8, GLASSLIKE_B);
        MeshBuffers out = mesh(snap, axisStub());
        assertEquals(6, faceArea(out, 22),
                "glass-family states carry no group: a different state keeps the shared face");
        assertEquals(6, faceArea(out, 23),
                "glass-family states carry no group: a different state keeps the shared face");
    }

    @Test
    void differentBlocksKeepFacesOnTheAxisPath() {
        WorldSectionSnapshot snap = snapshot();
        set(snap, 8, 8, 8, VARIANT_A);
        set(snap, 9, 8, 8, OTHER_BLOCK);
        MeshBuffers out = mesh(snap, axisStub());
        assertEquals(6, faceArea(out, 20),
                "different cull groups are different blocks: the shared face renders");
        assertEquals(6, faceArea(out, 24),
                "different cull groups are different blocks: the shared face renders");
    }

    @Test
    void sameBlockVariantsCullTheirSharedFacesOnTheGeneralPath() {
        WorldSectionSnapshot snap = snapshot();
        set(snap, 8, 8, 8, VARIANT_A);
        set(snap, 9, 8, 8, VARIANT_B);
        MeshBuffers out = mesh(snap, generalStub());
        assertEquals(10, out.generalCount(CUTOUT),
                "one block, two states: both internal faces drop on the general path too");
    }

    @Test
    void differentBlocksKeepFacesOnTheGeneralPath() {
        WorldSectionSnapshot snap = snapshot();
        set(snap, 8, 8, 8, VARIANT_A);
        set(snap, 9, 8, 8, OTHER_BLOCK);
        MeshBuffers out = mesh(snap, generalStub());
        assertEquals(12, out.generalCount(CUTOUT),
                "different cull groups are different blocks: the boundary faces render");
    }
}
