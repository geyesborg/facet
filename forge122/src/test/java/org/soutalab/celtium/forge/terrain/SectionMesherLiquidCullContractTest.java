package org.soutalab.celtium.forge.terrain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The C-3 contract for same-material thinning in the general emitter: a liquid's
 * per-facing quads are dropped against the same liquid material (vanilla
 * {@code BlockLiquid.shouldSideBeRendered} compares materials, so still/flowing and
 * level variants of one liquid thin each other), a liquid's up face survives even
 * under an opaque block, faces between different liquids survive, and non-liquid
 * same-state culling (glass and the like that escaped the axis path) applies here
 * too - but only between identical states.
 */
class SectionMesherLiquidCullContractTest {

    private static final int STONE = 1;
    private static final int WATER = 10;
    private static final int WATER_FLOWING = 11;
    private static final int LAVA = 12;
    private static final int GLASS_GENERAL = 13;
    private static final int GLASS_GENERAL_2 = 14;
    private static final int TRANSLUCENT = TerrainLayer.TRANSLUCENT.ordinal();
    private static final int CUTOUT = TerrainLayer.CUTOUT.ordinal();

    /** One quad per facing, each carrying its facing as the cull face. */
    private static void sixFacings(SectionMesherTest.Stub.Row row) {
        float[] face = {0, 1, 0, 0, 1, 1, 1, 1, 1, 1, 1, 0};
        row.quads = new float[][]{face, face, face, face, face, face};
        row.quadCullFaces = new int[]{0, 1, 2, 3, 4, 5};
    }

    private static SectionMesherTest.Stub stub() {
        SectionMesherTest.Stub stub = new SectionMesherTest.Stub();
        for (int id : new int[]{WATER, WATER_FLOWING}) {
            SectionMesherTest.Stub.Row row = stub.rows[id];
            row.fullCube = false;
            row.occludes = false;
            row.cullsSame = true;
            row.liquidGroup = 1;
            row.layer = TRANSLUCENT;
            sixFacings(row);
        }
        SectionMesherTest.Stub.Row lava = stub.rows[LAVA];
        lava.fullCube = false;
        lava.occludes = false;
        lava.cullsSame = true;
        lava.liquidGroup = 2;
        lava.layer = TRANSLUCENT;
        sixFacings(lava);
        for (int id : new int[]{GLASS_GENERAL, GLASS_GENERAL_2}) {
            SectionMesherTest.Stub.Row row = stub.rows[id];
            row.fullCube = false;
            row.occludes = false;
            row.cullsSame = true;
            row.layer = CUTOUT;
            sixFacings(row);
        }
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
    void waterAgainstWaterDropsBothInternalFaces() {
        WorldSectionSnapshot snap = snapshot();
        set(snap, 8, 8, 8, WATER);
        set(snap, 9, 8, 8, WATER);
        MeshBuffers out = mesh(snap, stub());
        assertEquals(10, out.generalCount(TRANSLUCENT),
                "the two faces between the water cells are internal and never render");
    }

    @Test
    void waterAgainstWaterVerticallyDropsBothInternalFaces() {
        WorldSectionSnapshot snap = snapshot();
        set(snap, 8, 8, 8, WATER);
        set(snap, 8, 9, 8, WATER);
        MeshBuffers out = mesh(snap, stub());
        assertEquals(10, out.generalCount(TRANSLUCENT),
                "same material above: the lower cell's up face is internal too");
    }

    @Test
    void flowingVariantThinsByMaterialNotState() {
        WorldSectionSnapshot snap = snapshot();
        set(snap, 8, 8, 8, WATER);
        set(snap, 9, 8, 8, WATER_FLOWING);
        MeshBuffers out = mesh(snap, stub());
        assertEquals(10, out.generalCount(TRANSLUCENT),
                "still and flowing water are different states of one material: faces thin");
    }

    @Test
    void waterUpFaceSurvivesAnOpaqueBlockAbove() {
        WorldSectionSnapshot snap = snapshot();
        set(snap, 8, 8, 8, WATER);
        set(snap, 8, 9, 8, STONE);
        MeshBuffers out = mesh(snap, stub());
        assertEquals(6, out.generalCount(TRANSLUCENT),
                "the surface sits below the cell top and stays visible under a block");
    }

    @Test
    void waterSideFaceAgainstOpaqueBlockIsStillCulled() {
        WorldSectionSnapshot snap = snapshot();
        set(snap, 8, 8, 8, WATER);
        set(snap, 9, 8, 8, STONE);
        MeshBuffers out = mesh(snap, stub());
        assertEquals(5, out.generalCount(TRANSLUCENT),
                "only the up face has the exception: the east face falls to occlusion");
    }

    @Test
    void differentLiquidsDoNotThinEachOther() {
        WorldSectionSnapshot snap = snapshot();
        set(snap, 8, 8, 8, WATER);
        set(snap, 9, 8, 8, LAVA);
        MeshBuffers out = mesh(snap, stub());
        assertEquals(12, out.generalCount(TRANSLUCENT),
                "water and lava are different materials: the boundary faces render");
    }

    @Test
    void glassOnTheGeneralPathThinsAgainstItself() {
        WorldSectionSnapshot snap = snapshot();
        set(snap, 8, 8, 8, GLASS_GENERAL);
        set(snap, 9, 8, 8, GLASS_GENERAL);
        MeshBuffers out = mesh(snap, stub());
        assertEquals(10, out.generalCount(CUTOUT),
                "same-state culling reaches the general path, not only the axis mask");
    }

    @Test
    void glassOnTheGeneralPathKeepsFacesAgainstADifferentState() {
        WorldSectionSnapshot snap = snapshot();
        set(snap, 8, 8, 8, GLASS_GENERAL);
        set(snap, 9, 8, 8, GLASS_GENERAL_2);
        MeshBuffers out = mesh(snap, stub());
        assertEquals(12, out.generalCount(CUTOUT),
                "same-state culling compares state identity: a different breakable renders");
    }
}
