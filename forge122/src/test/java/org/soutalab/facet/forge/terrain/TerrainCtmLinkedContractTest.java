package org.soutalab.facet.forge.terrain;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.mcpatcher.McPatcherPackIndex;
import org.soutalab.facet.core.mcpatcher.TileRef;

/**
 * Contract tests for the CTM linked= crossed-squares column trace
 * (issue #429, q-facet-v040-1504). The render shape source is the baked
 * model quad table carried by BlockFaceData, exercised here through the
 * production TerrainCtm.linkedCoords path.
 */
class TerrainCtmLinkedContractTest {
    private static final int CROSS = 1;
    private static final int CUBE = 2;
    private static final int DOOR_LOWER = 3;
    private static final int DOOR_UPPER = 4;

    /** One vertical diagonal plane of a vanilla cross model, block-local. */
    private static final float[] CROSS_QUAD = {
            0, 0, 0, 0, 1, 1, 1, 1, 1, 1, 0, 0};
    /** One axis-planar face of a cube model, block-local. */
    private static final float[] CUBE_QUAD = {
            0, 1, 0, 0, 1, 1, 1, 1, 1, 1, 1, 0};

    private static final class FakeData implements BlockFaceData {
        @Override public boolean isAir(int state) { return state == 0; }
        @Override public boolean isFullCube(int state) { return state == CUBE; }
        @Override public boolean occludes(int state, int dir) { return state == CUBE; }
        @Override public boolean cullsSameState(int state) { return false; }
        @Override public int sameBlockCullGroup(int state) { return 0; }
        @Override public int liquidMaterialGroup(int state) { return 0; }
        @Override public int layer(int state) { return 0; }
        @Override public int faceTexture(int state, int dir) { return 0; }
        @Override public int faceCell(int state, int dir) { return 0; }
        @Override public void spriteRect(int textureIndex, float[] out) {
            out[0] = 0; out[1] = 0; out[2] = 1; out[3] = 1;
        }
        @Override public int faceTintIndex(int state, int dir) { return -1; }
        @Override public boolean faceEscapesToGeneral(int state, int dir) { return false; }
        @Override public boolean isLeaves(int state) { return false; }
        @Override public boolean isLiquid(int state) { return false; }
        @Override public boolean isSideSolid(int state, int dir) { return state == CUBE; }
        @Override public boolean noGreedyWhenPack(int state) { return false; }
        @Override public short mcEntityId(int state) { return 0; }
        @Override public int lightValue(int state) { return 0; }
        @Override public float aoLightValue(int state) { return 1.0f; }
        @Override public boolean isTranslucent(int state) { return false; }
        @Override public int generalQuadCount(int state) {
            return state == CROSS || state == CUBE ? 1 : 0;
        }
        @Override public void readGeneralQuad(int state, int quadIndex, ModelQuadView out) {
            float[] source = state == CROSS ? CROSS_QUAD : CUBE_QUAD;
            System.arraycopy(source, 0, out.positions, 0, 12);
            out.cullFace = -1;
        }
    }

    private static TerrainCtm ctm() {
        return new TerrainCtm(new McPatcherPackIndex(List.of(), List.of(), List.of()),
                i -> null,
                i -> i == CROSS ? "minecraft:tallgrass"
                        : i == DOOR_LOWER || i == DOOR_UPPER ? "minecraft:wooden_door"
                        : i == CUBE ? "minecraft:stone" : "minecraft:air",
                i -> i == DOOR_UPPER ? 8 : 0, i -> null, Map.<TileRef, TerrainCtm.Tile>of());
    }

    private static WorldSectionSnapshot snapshotWithColumn() {
        WorldSectionSnapshot snap = new WorldSectionSnapshot();
        snap.fill(0, 0, 0);
        // Cross column at local (5, 3..5, 5); a cube interrupts below at y=2.
        for (int y = 3; y <= 5; y++) {
            snap.states()[WorldSectionSnapshot.index(6, y + 1, 6)] = CROSS;
        }
        snap.states()[WorldSectionSnapshot.index(6, 3, 6)] = CUBE;
        return snap;
    }

    @Test
    void crossedQuadDetectionSeparatesDiagonalFromAxisPlanar() {
        assertTrue(TerrainCtm.isCrossedSquaresQuad(CROSS_QUAD));
        assertFalse(TerrainCtm.isCrossedSquaresQuad(CUBE_QUAD));
    }

    @Test
    void linkedCoordsTraceCrossedColumnToItsBase() {
        WorldSectionSnapshot snap = snapshotWithColumn();
        int topIndex = WorldSectionSnapshot.index(6, 6, 6);
        // World coords of the top cell: section (0,0,0), local (5,5,5) with apron shift.
        int[] linked = ctm().linkedCoords(snap, new FakeData(), topIndex, CROSS, 5, 5, 5);
        assertArrayEquals(new int[]{5, 3, 5}, linked);
    }

    @Test
    void linkedCoordsKeepOwnPositionForNonCrossedBlocks() {
        WorldSectionSnapshot snap = snapshotWithColumn();
        int cubeIndex = WorldSectionSnapshot.index(6, 3, 6);
        int[] linked = ctm().linkedCoords(snap, new FakeData(), cubeIndex, CUBE, 5, 2, 5);
        assertArrayEquals(new int[]{5, 2, 5}, linked);
    }

    @Test
    void linkedCoordsReadADoorsLowerHalf() {
        WorldSectionSnapshot snap = new WorldSectionSnapshot();
        snap.fill(0, 0, 0);
        int upper = WorldSectionSnapshot.index(6, 7, 6);
        snap.states()[WorldSectionSnapshot.index(6, 6, 6)] = DOOR_LOWER;
        snap.states()[upper] = DOOR_UPPER;
        // The upper half (metadata bit 8) reads the lower half's position;
        // the lower half keeps its own.
        assertArrayEquals(new int[]{5, 5, 5},
                ctm().linkedCoords(snap, new FakeData(), upper, DOOR_UPPER, 5, 6, 5));
        assertArrayEquals(new int[]{5, 5, 5},
                ctm().linkedCoords(snap, new FakeData(),
                        WorldSectionSnapshot.index(6, 6, 6), DOOR_LOWER, 5, 5, 5));
    }

    @Test
    void columnBaseStopsAtSnapshotFloor() {
        WorldSectionSnapshot snap = new WorldSectionSnapshot();
        snap.fill(0, 0, 0);
        for (int y = 0; y <= 4; y++) {
            snap.states()[WorldSectionSnapshot.index(3, y + 1, 3)] = CROSS;
        }
        int top = WorldSectionSnapshot.index(3, 5, 3);
        int base = TerrainCtm.columnBase(snap, top, s -> s == CROSS);
        assertEquals(WorldSectionSnapshot.index(3, 1, 3), base);
    }
}
