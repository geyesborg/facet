package org.soutalab.celtium.forge.terrain;

import org.junit.jupiter.api.Test;
import org.soutalab.celtium.core.geometry.GeneralQuad;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The L-1a contract (Neon culling review, 2026-11-29; ledger R-116): light
 * sampling in the general emitter follows the vanilla BlockModelRenderer
 * rule - a quad baked for a facing takes the light of the cell that facing
 * points into, and an internal quad (cullFace -1: cross plants, flowers, the
 * null-facing pool) takes its own cell's light. The pre-fix form derived the
 * cell from the quad normal's dominant axis, so a cross quad on a slope read
 * the (sky=0, block=0) interior of the hill its diagonal normal pointed into
 * and rendered pitch black (the black grass of the streamfix frames).
 */
class SectionMesherGeneralLightContractTest {

    private static final int PLANT = 10;
    private static final int SOLID_LAYER = TerrainLayer.SOLID.ordinal();
    private static final float[] QUAD = {0, 1, 0, 0, 1, 1, 1, 1, 1, 1, 1, 0};

    /** One internal/facing quad of the given cull facing and packed normal. */
    private static SectionMesherTest.Stub stub(int cullFace, int normalPacked) {
        SectionMesherTest.Stub stub = new SectionMesherTest.Stub();
        SectionMesherTest.Stub.Row row = stub.rows[PLANT];
        row.fullCube = false;
        row.occludes = false;
        row.quads = new float[][]{QUAD};
        row.quadCullFaces = new int[]{cullFace};
        row.quadNormals = new int[]{normalPacked};
        return stub;
    }

    /** All light zero except where a test writes it. */
    private static WorldSectionSnapshot snapshot() {
        WorldSectionSnapshot snap = new WorldSectionSnapshot();
        snap.fill(0, 0, 0);
        java.util.Arrays.fill(snap.skyLight(), (byte) 0);
        java.util.Arrays.fill(snap.blockLight(), (byte) 0);
        return snap;
    }

    private static void set(WorldSectionSnapshot snap, int x, int y, int z, int state) {
        snap.states()[WorldSectionSnapshot.index(x + 1, y + 1, z + 1)] = state;
    }

    private static void light(WorldSectionSnapshot snap, int x, int y, int z, int sky, int block) {
        int index = WorldSectionSnapshot.index(x + 1, y + 1, z + 1);
        snap.skyLight()[index] = (byte) sky;
        snap.blockLight()[index] = (byte) block;
    }

    private static int meshLightWord(WorldSectionSnapshot snap, BlockFaceData data) {
        MeshBuffers out = new MeshBuffers();
        new SectionMesher().mesh(snap, data, MesherOptions.PACK_OFF, out);
        assertEquals(1, out.generalCount(SOLID_LAYER), "exactly the one quad emits");
        return out.generalQuad(SOLID_LAYER, 0).lightWord();
    }

    private static int lightWord(int sky, int block) {
        return (sky * 17) | ((block * 17) << 8);
    }

    @Test
    void internalQuadTakesOwnCellLightWhenDominantNeighbourIsDark() {
        // The reported shape: a cross quad whose diagonal normal's dominant
        // axis (X wins the |nx| == |nz| tie) points east, into a dark cell.
        WorldSectionSnapshot snap = snapshot();
        set(snap, 8, 8, 8, PLANT);
        light(snap, 8, 8, 8, 15, 3);
        light(snap, 9, 8, 8, 0, 0);
        int word = meshLightWord(snap, stub(-1, GeneralQuad.packNormal(0.7071f, 0, 0.7071f)));
        assertEquals(lightWord(15, 3), word,
                "an internal quad takes its own cell's light, not the dark neighbour's");
    }

    @Test
    void internalQuadTakesOwnCellLightEvenWhenNeighbourIsBright() {
        // The rule is own-cell, not brightest: a dim cell's plant stays dim
        // even with a bright cell on its normal's dominant axis.
        WorldSectionSnapshot snap = snapshot();
        set(snap, 8, 8, 8, PLANT);
        light(snap, 8, 8, 8, 2, 1);
        light(snap, 9, 8, 8, 15, 15);
        int word = meshLightWord(snap, stub(-1, GeneralQuad.packNormal(0.7071f, 0, 0.7071f)));
        assertEquals(lightWord(2, 1), word,
                "an internal quad takes its own cell's light even when a neighbour is brighter");
    }

    private static MeshBuffers meshOut(WorldSectionSnapshot snap, BlockFaceData data) {
        MeshBuffers out = new MeshBuffers();
        new SectionMesher().mesh(snap, data, MesherOptions.PACK_OFF, out);
        assertEquals(1, out.generalCount(SOLID_LAYER), "exactly the one quad emits");
        return out;
    }

    private static int cornerField(MeshBuffers out, int corner) {
        int word = out.generalCornerLight(SOLID_LAYER, 0, corner >> 1);
        return (word >> ((corner & 1) * 16)) & 0xFFFF;
    }

    private static int skySum(int field) {
        return field & 63;
    }

    private static int blockSum(int field) {
        return (field >> 6) & 63;
    }

    private static int aoStep(int field) {
        return (field >> 12) & 15;
    }

    @Test
    void internalQuadCornerFieldsAreFlatOwnCellWithUnoccludedAo() {
        // Synthesis ruling section 4-1: an internal (cross) quad's corner
        // fields are the flat own-cell form - light sums of four times the
        // own cell's light and an AO step of 15 (unoccluded) - however dark
        // or occluding the neighbours below and on the slope are.
        WorldSectionSnapshot snap = snapshot();
        set(snap, 8, 8, 8, PLANT);
        light(snap, 8, 8, 8, 15, 3);
        SectionMesherTest.Stub stub = stub(-1, GeneralQuad.packNormal(0.7071f, 0, 0.7071f));
        int stone = 1;
        stub.rows[stone].fullCube = true;
        stub.rows[stone].occludes = true;
        stub.rows[stone].ao = 0.2f;
        set(snap, 8, 7, 8, stone);
        set(snap, 9, 8, 8, stone);
        set(snap, 8, 8, 9, stone);
        set(snap, 9, 7, 8, stone);
        MeshBuffers out = meshOut(snap, stub);
        for (int c = 0; c < 4; c++) {
            int field = cornerField(out, c);
            assertEquals(60, skySum(field), "corner " + c + " sky sum is four times the own cell");
            assertEquals(12, blockSum(field), "corner " + c + " block sum is four times the own cell");
            assertEquals(15, aoStep(field), "corner " + c + " AO step is unoccluded");
        }
    }

    @Test
    void internalQuadOfOpaqueEmissiveCubeDoesNotSelfDarken() {
        // Synthesis ruling section 4-2: the flat form's AO step is 15 even
        // when the quad's own block is an opaque full cube whose aoLightValue
        // is 0.2 - that value is the occlusion the block casts on its
        // neighbours, never a factor on the block's own faces.
        WorldSectionSnapshot snap = snapshot();
        int lamp = 11;
        SectionMesherTest.Stub stub = new SectionMesherTest.Stub();
        SectionMesherTest.Stub.Row row = stub.rows[lamp];
        row.fullCube = true;
        row.occludes = true;
        row.ao = 0.2f;
        row.emission = 15;
        row.quads = new float[][]{QUAD};
        row.quadCullFaces = new int[]{-1};
        row.quadNormals = new int[]{GeneralQuad.packNormal(0, 1, 0)};
        set(snap, 8, 8, 8, lamp);
        MeshBuffers out = meshOut(snap, stub);
        for (int c = 0; c < 4; c++) {
            int field = cornerField(out, c);
            assertEquals(60, blockSum(field), "corner " + c + " block sum is four times the emission");
            assertEquals(15, aoStep(field), "corner " + c + " AO step is unoccluded, not the cube's 0.2");
        }
    }

    @Test
    void facingQuadCornerFieldsFollowCullFaceNotNormal() {
        // Synthesis ruling section 4-3: a facing quad's corner fields sample
        // around the cull facing's cell (EAST here), never around the
        // normal's cell (UP here). The scene is uniformly lit except the UP
        // cell (dark) and the EAST face cell's upper tangent-plane edge and
        // both upper diagonals (dimmer): every corner must read the EAST
        // form - centre 15, the dimmed edge 7, the dimmed diagonal 7 - and
        // ignore the dark UP cell entirely.
        WorldSectionSnapshot snap = snapshot();
        java.util.Arrays.fill(snap.skyLight(), (byte) 15);
        set(snap, 8, 8, 8, PLANT);
        light(snap, 8, 9, 8, 0, 0);
        light(snap, 9, 9, 8, 7, 0);
        light(snap, 9, 9, 9, 7, 0);
        light(snap, 9, 9, 7, 7, 0);
        MeshBuffers out = meshOut(snap,
                stub(TerrainDirs.EAST, GeneralQuad.packNormal(0, 1, 0)));
        for (int c = 0; c < 4; c++) {
            int field = cornerField(out, c);
            assertEquals(44, skySum(field),
                    "corner " + c + " reads the EAST face cell's tangent plane");
            assertEquals(15, aoStep(field), "corner " + c + " AO step");
        }
    }

    @Test
    void facingQuadTakesCullFaceCellLightNotNormalCellLight() {
        // An EAST-baked quad whose normal points up: the light comes from the
        // east cell (the facing's cell), not from the bright cell above that
        // the normal-dominant form read, and not from the quad's own cell.
        WorldSectionSnapshot snap = snapshot();
        set(snap, 8, 8, 8, PLANT);
        light(snap, 8, 8, 8, 1, 0);
        light(snap, 8, 9, 8, 15, 15);
        light(snap, 9, 8, 8, 7, 2);
        int word = meshLightWord(snap,
                stub(TerrainDirs.EAST, GeneralQuad.packNormal(0, 1, 0)));
        assertEquals(lightWord(7, 2), word,
                "a facing quad takes the light of the cell its cull facing points into");
    }
}
