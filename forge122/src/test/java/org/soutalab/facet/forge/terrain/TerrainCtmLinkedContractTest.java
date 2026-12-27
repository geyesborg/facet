package org.soutalab.facet.forge.terrain;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import it.unimi.dsi.fastutil.bytes.ByteArrayList;
import it.unimi.dsi.fastutil.floats.FloatArrayList;
import it.unimi.dsi.fastutil.ints.IntArrayList;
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
    private static final int DYNAMIC = 5;

    /** One vertical diagonal plane of a vanilla cross model, block-local. */
    private static final float[] CROSS_QUAD = {
            0, 0, 0, 0, 1, 1, 1, 1, 1, 1, 0, 0};
    /** One axis-planar face of a cube model, block-local. */
    private static final float[] CUBE_QUAD = {
            0, 1, 0, 0, 1, 1, 1, 1, 1, 1, 1, 0};

    private static class FakeData implements BlockFaceData {
        int generalQuadReads;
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
            generalQuadReads++;
            float[] source = state == CROSS ? CROSS_QUAD : CUBE_QUAD;
            System.arraycopy(source, 0, out.positions, 0, 12);
            out.cullFace = -1;
        }
    }

    private static BlockFaceData dynamicData() {
        return new FakeData() {
            @Override public boolean isDynamicModel(int state) { return state == DYNAMIC; }

            @Override public int generalQuadCount(int state) {
                if (state == DYNAMIC) {
                    throw new AssertionError("dynamic model quads come from the snapshot");
                }
                return super.generalQuadCount(state);
            }

            @Override public void readGeneralQuad(int state, int quadIndex, BlockFaceData.ModelQuadView out) {
                if (state == DYNAMIC) {
                    throw new AssertionError("dynamic model quads come from the snapshot");
                }
                super.readGeneralQuad(state, quadIndex, out);
            }
        };
    }

    private static TerrainCtm ctm() {
        return new TerrainCtm(new McPatcherPackIndex(List.of(), List.of(), List.of()),
                i -> null,
                i -> i == CROSS ? "minecraft:tallgrass"
                        : i == DOOR_LOWER || i == DOOR_UPPER ? "minecraft:wooden_door"
                        : i == DYNAMIC ? "minecraft:dynamic"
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

    /**
     * One dynamic state at local (5, 2..4, 5): the top cell is crossed, the two
     * below are axis-planar. The same state id gets different shapes per cell.
     */
    private static WorldSectionSnapshot snapshotWithDynamicColumn() {
        WorldSectionSnapshot snap = new WorldSectionSnapshot();
        snap.fill(0, 0, 0);
        int bottom = WorldSectionSnapshot.index(6, 3, 6);
        int middle = WorldSectionSnapshot.index(6, 4, 6);
        int top = WorldSectionSnapshot.index(6, 5, 6);
        snap.states()[bottom] = DYNAMIC;
        snap.states()[middle] = DYNAMIC;
        snap.states()[top] = DYNAMIC;
        setDynamicQuad(snap, bottom, CUBE_QUAD);
        setDynamicQuad(snap, middle, CUBE_QUAD);
        setDynamicQuad(snap, top, CROSS_QUAD);
        return snap;
    }

    private static void setDynamicQuad(WorldSectionSnapshot snap, int index, float[] positions) {
        var p = new FloatArrayList(positions.length);
        for (float v : positions) {
            p.add(v);
        }
        var meta = new IntArrayList(4);
        var uvs = new IntArrayList(4);
        for (int k = 0; k < 4; k++) {
            meta.add(0);
            uvs.add(0);
        }
        var cull = new ByteArrayList(1);
        cull.add((byte) -1);
        var layer = new ByteArrayList(1);
        layer.add((byte) -1);
        snap.setDynamicCellQuads(index, p, meta, uvs, cull, layer);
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
    void dynamicCellsOfOneStateReadTheirOwnSnapshotShape() {
        WorldSectionSnapshot snap = snapshotWithDynamicColumn();
        BlockFaceData data = dynamicData();
        int middle = WorldSectionSnapshot.index(6, 4, 6);
        int top = WorldSectionSnapshot.index(6, 5, 6);
        // Non-crossed cell first: its false answer must not cache for the
        // crossed cell of the same state.
        TerrainCtm ctm = ctm();
        assertArrayEquals(new int[]{5, 3, 5},
                ctm.linkedCoords(snap, data, middle, DYNAMIC, 5, 3, 5));
        assertArrayEquals(new int[]{5, 2, 5},
                ctm.linkedCoords(snap, data, top, DYNAMIC, 5, 4, 5));
        // Crossed cell first: its true answer must not cache for the
        // non-crossed cell, which keeps its own position.
        ctm = ctm();
        assertArrayEquals(new int[]{5, 2, 5},
                ctm.linkedCoords(snap, data, top, DYNAMIC, 5, 4, 5));
        assertArrayEquals(new int[]{5, 3, 5},
                ctm.linkedCoords(snap, data, middle, DYNAMIC, 5, 3, 5));
    }

    @Test
    void staticCrossedSquaresStateRemainsCachedByState() {
        WorldSectionSnapshot snap = snapshotWithColumn();
        FakeData data = new FakeData();
        TerrainCtm ctm = ctm();
        assertArrayEquals(new int[]{5, 3, 5},
                ctm.linkedCoords(snap, data, WorldSectionSnapshot.index(6, 4, 6), CROSS, 5, 3, 5));
        assertArrayEquals(new int[]{5, 3, 5},
                ctm.linkedCoords(snap, data, WorldSectionSnapshot.index(6, 6, 6), CROSS, 5, 5, 5));
        assertEquals(1, data.generalQuadReads,
                "a static model's quads are read once per state");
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
