package org.soutalab.facet.forge.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.mcpatcher.McPatcherPackIndex;
import org.soutalab.facet.core.mcpatcher.McPatcherPackScanner;
import org.soutalab.facet.core.mcpatcher.PackResourceSource;
import org.soutalab.facet.core.mcpatcher.TileRef;

/**
 * {@code connectBlocks}/{@code connectTiles} (#5757) on the production
 * overlay route: a dirt face whose overlay connects toward grass
 * paints the edge tile toward the grass neighbour, not toward more
 * dirt (the old default {@code connect=block} test did the opposite).
 * Slot {@code n} is texture {@code 100 + n}; a lone east edge is slot
 * 7, a lone west edge slot 9, no connected edge no tile.
 */
class TerrainCtmConnectListsContractTest {
    private static final int DIRT = 1;
    private static final int GRASS = 2;
    private static final int STONE = 3;
    private static final int SPRITE = 7;
    private static final int SOUTH = 3;
    private static final int MIDDLE = WorldSectionSnapshot.index(6, 6, 6);

    private static TerrainCtm pack(String properties) throws IOException {
        var files = Map.of("assets/minecraft/mcpatcher/ctm/rule.properties",
                properties.getBytes(StandardCharsets.UTF_8));
        McPatcherPackIndex index = McPatcherPackScanner.scan(PackResourceSource.ofMap(files)).index();
        var tiles = new HashMap<TileRef, TerrainCtm.Tile>();
        for (var rule : index.ctmRules()) {
            for (int slot = 0; slot < rule.tiles().size(); slot++) {
                tiles.putIfAbsent(rule.tiles().get(slot), new TerrainCtm.Tile(100 + slot, slot));
            }
        }
        return new TerrainCtm(index,
                texture -> switch (texture) {
                    case 20 -> "minecraft:blocks/grass_top";
                    case 21 -> "minecraft:blocks/stone";
                    default -> "minecraft:blocks/dirt";
                },
                state -> switch (state) {
                    case GRASS -> "minecraft:grass_block";
                    case STONE -> "minecraft:stone";
                    default -> "minecraft:dirt";
                },
                state -> 0, state -> null, tiles, Map.of(), Map.of(),
                ref -> null, TerrainCtm.ModSettings.DEFAULT);
    }

    private static WorldSectionSnapshot row(int west, int east) {
        WorldSectionSnapshot snap = new WorldSectionSnapshot();
        snap.fill(0, 0, 0);
        snap.states()[WorldSectionSnapshot.index(5, 6, 6)] = west;
        snap.states()[MIDDLE] = DIRT;
        snap.states()[WorldSectionSnapshot.index(7, 6, 6)] = east;
        return snap;
    }

    @Test
    void connectBlocksConnectsTowardTheNamedBlockOnly() throws IOException {
        TerrainCtm ctm = pack("method=overlay\ntiles=0-16\nmatchBlocks=dirt\n"
                + "connectBlocks=grass_block\n");
        // Grass east, dirt west: only the east edge connects.
        assertEquals(new TerrainCtm.Tile(107, 7),
                ctm.overlay(row(DIRT, GRASS), new FakeBlockData(), MIDDLE, SOUTH, SPRITE));
        // Swapped: only the west edge.
        assertEquals(new TerrainCtm.Tile(109, 9),
                ctm.overlay(row(GRASS, DIRT), new FakeBlockData(), MIDDLE, SOUTH, SPRITE));
        // No grass neighbour: no overlay, even though dirt continues.
        assertNull(ctm.overlay(row(DIRT, DIRT), new FakeBlockData(), MIDDLE, SOUTH, SPRITE));
    }

    @Test
    void connectTilesConnectsTowardTheNamedTileOnly() throws IOException {
        TerrainCtm ctm = pack("method=overlay\ntiles=0-16\nmatchBlocks=dirt\n"
                + "connectTiles=grass_top\n");
        assertEquals(new TerrainCtm.Tile(107, 7),
                ctm.overlay(row(STONE, GRASS), new FakeBlockData(), MIDDLE, SOUTH, SPRITE));
        assertNull(ctm.overlay(row(STONE, DIRT), new FakeBlockData(), MIDDLE, SOUTH, SPRITE));
    }

    @Test
    void eitherListNamingTheNeighbourConnectsIt() throws IOException {
        TerrainCtm ctm = pack("method=overlay\ntiles=0-16\nmatchBlocks=dirt\n"
                + "connectBlocks=stone\nconnectTiles=grass_top\n");
        // Stone west by block, grass east by tile: both edges, the
        // opposite-pair primary is the west tile (slot 9).
        assertEquals(new TerrainCtm.Tile(109, 9),
                ctm.overlay(row(STONE, GRASS), new FakeBlockData(), MIDDLE, SOUTH, SPRITE));
    }

    @Test
    void listsAreIgnoredOnMethodsThatConnectByConnectEquals() throws IOException {
        // method=ctm connects by connect=state; connectBlocks=stone is
        // warned-and-ignored there, so the tile must match the same
        // rule written without the list, whatever the neighbours are.
        TerrainCtm plain = pack("method=ctm\ntiles=0-46\nmatchBlocks=dirt\nconnect=state\n");
        TerrainCtm listed = pack("method=ctm\ntiles=0-46\nmatchBlocks=dirt\n"
                + "connect=state\nconnectBlocks=stone\n");
        for (int[] neighbours : new int[][] {{DIRT, DIRT}, {STONE, STONE}, {DIRT, STONE}}) {
            assertEquals(
                    plain.replacement(row(neighbours[0], neighbours[1]), new FakeBlockData(), MIDDLE, SOUTH, SPRITE),
                    listed.replacement(row(neighbours[0], neighbours[1]), new FakeBlockData(), MIDDLE, SOUTH, SPRITE));
        }
    }

    /** Full opaque cubes; the face sprite follows the state. */
    private static final class FakeBlockData implements BlockFaceData {
        @Override public boolean isAir(int state) { return state == 0; }
        @Override public boolean isFullCube(int state) { return state != 0; }
        @Override public boolean occludes(int state, int dir) { return state != 0; }
        @Override public boolean cullsSameState(int state) { return false; }
        @Override public int sameBlockCullGroup(int state) { return 0; }
        @Override public int liquidMaterialGroup(int state) { return 0; }
        @Override public int layer(int state) { return 0; }
        @Override public int faceTexture(int state, int dir) {
            return state == GRASS ? 20 : state == STONE ? 21 : 22;
        }
        @Override public int faceCell(int state, int dir) { return 0; }
        @Override public void spriteRect(int textureIndex, float[] out) {
            out[0] = 0; out[1] = 0; out[2] = 1; out[3] = 1;
        }
        @Override public int faceTintIndex(int state, int dir) { return -1; }
        @Override public boolean faceEscapesToGeneral(int state, int dir) { return false; }
        @Override public boolean isLeaves(int state) { return false; }
        @Override public boolean isLiquid(int state) { return false; }
        @Override public boolean isSideSolid(int state, int dir) { return state != 0; }
        @Override public boolean noGreedyWhenPack(int state) { return false; }
        @Override public short mcEntityId(int state) { return 0; }
        @Override public int lightValue(int state) { return 0; }
        @Override public float aoLightValue(int state) { return 1.0f; }
        @Override public boolean isTranslucent(int state) { return false; }
        @Override public int generalQuadCount(int state) { return 0; }
        @Override public void readGeneralQuad(int state, int quadIndex, ModelQuadView out) { }
    }
}
