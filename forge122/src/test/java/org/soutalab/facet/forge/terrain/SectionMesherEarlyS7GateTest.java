package org.soutalab.facet.forge.terrain;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.geometry.GeneralQuad;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * earlyS7 rank 6 gates: {@code emitGeneralQuads} walks the {@code generalCells}
 * bitboard instead of all 4,096 inner cells, and {@code emitFluids} consults the
 * snapshot's {@code fluidsWritten} flag instead of scanning the fluids array. Both
 * gates must be exact: every cell the ungated forms reached is still reached, in
 * the same order, and no cell they skipped is newly reached. Uses
 * {@link SectionMesherTest}'s stub table: STONE (1) is a full cube with no general
 * quads, MODEL (6) carries one general quad, FLUID (8) is the logged-fluid state.
 */
class SectionMesherEarlyS7GateTest {

    private static final int STONE = 1;
    private static final int MODEL = 6;
    private static final int FLUID = 8;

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

    private static MeshBuffers mesh(WorldSectionSnapshot snap, BlockFaceData data) {
        MeshBuffers out = new MeshBuffers();
        new SectionMesher().mesh(snap, data, MesherOptions.PACK_OFF, out);
        return out;
    }

    @Test
    void generalGateEmitsEveryModelCellInAscendingIndexOrder() {
        WorldSectionSnapshot snap = snapshot();
        set(snap, 3, 4, 5, MODEL);
        set(snap, 3, 4, 4, MODEL);
        set(snap, 12, 2, 3, MODEL);
        set(snap, 8, 8, 8, STONE);
        MeshBuffers out = mesh(snap, new SectionMesherTest.Stub());
        int solid = TerrainLayer.SOLID.ordinal();
        assertEquals(3, out.generalCount(solid), "all three model cells emit, the cube does not");
        // Ascending snapshot index = ascending (y, z, x) of the snapshot cell:
        // (12,2,3) has the lowest y, then (3,4,4) beats (3,4,5) on z. The stub quad's
        // corner 0 lands on (x, y + 1, z) of its cell.
        GeneralQuad first = out.generalQuad(solid, 0);
        assertEquals(12.0f, first.cornerX(0));
        assertEquals(3.0f, first.cornerZ(0));
        GeneralQuad second = out.generalQuad(solid, 1);
        assertEquals(3.0f, second.cornerX(0));
        assertEquals(4.0f, second.cornerZ(0));
        GeneralQuad third = out.generalQuad(solid, 2);
        assertEquals(3.0f, third.cornerX(0));
        assertEquals(5.0f, third.cornerZ(0));
    }

    @Test
    void generalGateSkipsApronCells() {
        WorldSectionSnapshot snap = snapshot();
        // An apron cell (snapshot coordinates, x = 0 face) carrying a model state:
        // the ungated loop never visited it (its loops were inner-only), and the
        // board walk must not start visiting it either.
        snap.states()[WorldSectionSnapshot.index(0, 5, 5)] = MODEL;
        snap.states()[WorldSectionSnapshot.index(17, 5, 5)] = MODEL;
        MeshBuffers out = mesh(snap, new SectionMesherTest.Stub());
        assertEquals(0, out.generalTotal());
    }

    @Test
    void fluidsFlagIsExactAcrossFillCycles() {
        WorldSectionSnapshot snap = new WorldSectionSnapshot();
        snap.fill(0, 0, 0);
        assertFalse(snap.hasFluids(), "a fresh fill logged no fluid");
        snap.setFluid(WorldSectionSnapshot.index(9, 9, 9), FLUID, WorldSectionSnapshot.NO_TINT);
        assertTrue(snap.hasFluids(), "a non-zero logged fluid raises the flag");
        snap.fill(0, 0, 0);
        assertFalse(snap.hasFluids(), "the next fill clears array and flag together");
        snap.setFluid(WorldSectionSnapshot.index(9, 9, 9), 0, WorldSectionSnapshot.NO_TINT);
        assertFalse(snap.hasFluids(), "writing a zero fluid does not raise the flag");
    }

    @Test
    void fluidsGateStillEmitsLoggedFluidFaces() {
        WorldSectionSnapshot snap = snapshot();
        set(snap, 8, 8, 8, STONE);
        snap.setFluid(WorldSectionSnapshot.index(9, 9, 9), FLUID, WorldSectionSnapshot.NO_TINT);
        MeshBuffers out = mesh(snap, new SectionMesherTest.Stub());
        assertEquals(6, out.generalCount(TerrainLayer.TRANSLUCENT.ordinal()),
                "one logged fluid cell emits its six faces through the flag gate");
    }
}
