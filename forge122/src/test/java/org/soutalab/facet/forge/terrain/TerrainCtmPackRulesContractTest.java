package org.soutalab.facet.forge.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.mcpatcher.McPatcherPackIndex;
import org.soutalab.facet.core.mcpatcher.ModCtmTexture;
import org.soutalab.facet.core.mcpatcher.McPatcherPackScanner;
import org.soutalab.facet.core.mcpatcher.PackResourceSource;
import org.soutalab.facet.core.mcpatcher.TileRef;

/**
 * Pack-rule seats of {@link TerrainCtm#replacement} that the CTM audit of
 * 2026-12-18 found silently wrong, run through the production scanner,
 * resolver and neighbour test on the south face of the middle block of a
 * row of three. Tile slot {@code n} of a pack rule is texture {@code 100 + n}.
 */
class TerrainCtmPackRulesContractTest {
    private static final int WOOL_WHITE = 1;
    private static final int WOOL_RED = 2;
    private static final int GLASS = 3;
    private static final int SPRITE = 7;
    private static final int SOUTH = 3;
    private static final int MIDDLE = WorldSectionSnapshot.index(6, 6, 6);

    private static TerrainCtm pack(String properties) throws IOException {
        return pack(properties, Map.of(), Map.of());
    }

    private static TerrainCtm pack(String properties, Map<Integer, TerrainCtm.ModTexture> mods,
                                   Map<TileRef, TerrainCtm.Tile> modTiles) throws IOException {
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
                i -> i == SPRITE ? "minecraft:blocks/wool_colored_white" : "minecraft:blocks/stone",
                i -> switch (i) {
                    case WOOL_WHITE, WOOL_RED -> "minecraft:wool";
                    case GLASS -> "minecraft:stained_glass";
                    default -> "minecraft:stone";
                },
                i -> i == WOOL_RED ? 14 : 0, i -> null, tiles, mods, Map.of(),
                modTiles::get, TerrainCtm.ModSettings.DEFAULT);
    }

    private static WorldSectionSnapshot row(int west, int middle, int east) {
        WorldSectionSnapshot snap = new WorldSectionSnapshot();
        snap.fill(0, 0, 0);
        snap.states()[WorldSectionSnapshot.index(5, 6, 6)] = west;
        snap.states()[MIDDLE] = middle;
        snap.states()[WorldSectionSnapshot.index(7, 6, 6)] = east;
        return snap;
    }

    private static TerrainCtm.Tile south(TerrainCtm ctm, WorldSectionSnapshot snap) {
        return ctm.replacement(snap, new FakeBlockData(), MIDDLE, SOUTH, SPRITE);
    }

    @Test
    void connectBlockJoinsVariantsOfOneBlock() throws IOException {
        // connect=block compares the block name alone, so red wool joins white
        // wool on both sides: horizontal slot 1 (both neighbours), not slot 3.
        TerrainCtm ctm = pack("method=horizontal\ntiles=0-3\nmatchBlocks=wool\nconnect=block\n");
        assertEquals(new TerrainCtm.Tile(101, 1), south(ctm, row(WOOL_RED, WOOL_WHITE, WOOL_RED)));
        // A different block does not join, whatever its metadata.
        assertEquals(new TerrainCtm.Tile(103, 3), south(ctm, row(GLASS, WOOL_WHITE, GLASS)));
    }

    @Test
    void connectStateStillComparesMetadata() throws IOException {
        TerrainCtm ctm = pack("method=horizontal\ntiles=0-3\nmatchBlocks=wool\nconnect=state\n");
        assertEquals(new TerrainCtm.Tile(103, 3), south(ctm, row(WOOL_RED, WOOL_WHITE, WOOL_RED)));
        assertEquals(new TerrainCtm.Tile(101, 1), south(ctm, row(WOOL_WHITE, WOOL_WHITE, WOOL_WHITE)));
    }

    /** A CTM mod grid texture on {@link #SPRITE} whose one cell is tile 200. */
    private static TerrainCtm withModTexture(String properties) throws IOException {
        var ref = TileRef.sprite("assets/facet/ctm_mod/mod9/0.png");
        var texture = new ModCtmTexture(ModCtmTexture.Type.PATTERN,
                "minecraft:blocks/wool_colored_white", 1, 1, java.util.List.of(ref));
        return pack(properties, Map.of(SPRITE, new TerrainCtm.ModTexture(texture,
                java.util.List.of(ref), null, null)), Map.of(ref, new TerrainCtm.Tile(200, 0)));
    }

    @Test
    void defaultSlotWinsOverTheCtmModTexture() throws IOException {
        // <default> keeps the face's own texture: the pack rule wins, so the
        // CTM mod texture under it does not draw.
        assertNull(south(withModTexture("method=fixed\ntiles=<default>\nmatchBlocks=wool\n"),
                row(WOOL_WHITE, WOOL_WHITE, WOOL_WHITE)));
        // <skip> does not win: the walk falls through to the mod texture.
        assertEquals(new TerrainCtm.Tile(200, 0),
                south(withModTexture("method=fixed\ntiles=<skip>\nmatchBlocks=wool\n"),
                        row(WOOL_WHITE, WOOL_WHITE, WOOL_WHITE)));
        // A real pack tile still wins over the mod texture.
        assertEquals(new TerrainCtm.Tile(100, 0),
                south(withModTexture("method=fixed\ntiles=0\nmatchBlocks=wool\n"),
                        row(WOOL_WHITE, WOOL_WHITE, WOOL_WHITE)));
    }

    /** Full opaque cubes everywhere but air (state 0). */
    private static final class FakeBlockData implements BlockFaceData {
        @Override public boolean isAir(int state) { return state == 0; }
        @Override public boolean isFullCube(int state) { return state != 0; }
        @Override public boolean occludes(int state, int dir) { return state != 0; }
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
