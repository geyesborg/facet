package org.soutalab.facet.forge.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.mcpatcher.CtmNeighbourhood;
import org.soutalab.facet.core.mcpatcher.CtmResolver;
import org.soutalab.facet.core.mcpatcher.McPatcherPackIndex;
import org.soutalab.facet.core.mcpatcher.ModCtmTexture;
import org.soutalab.facet.core.mcpatcher.TileRef;

/**
 * The join options of a CTM mod {@code ctm} texture, as CTM 1.0.2.31 applies them
 * ({@code TextureCTM.connectTo}, {@code StateComparisonCallback.DEFAULT}, {@code CTMLogic}):
 * {@code ignore_states} joins any state of the same block, {@code connect_to} replaces the state
 * comparison with its list of blocks and property values, and {@code connect_inside} decides the
 * covered-face check for that texture over the mod's setting. Runs the production
 * {@link TerrainCtm#replacement} on the south face of the middle block of a row of three.
 */
class TerrainCtmModJoinsContractTest {
    private static final int FACTORY = 1;
    private static final int STONE = 2;
    /** Another state of the same block as {@link #FACTORY}: variation 1. */
    private static final int FACTORY_OTHER = 3;
    private static final int DOOR = 4;
    private static final int SPRITE = 7;
    private static final int SOUTH = 3;
    /** South face bits of {@link TerrainCtm}'s neighbour mask: the east and west neighbours. */
    private static final int EAST = 1 << 2;
    private static final int WEST = 1 << 6;
    private static final int MIDDLE = WorldSectionSnapshot.index(6, 6, 6);

    private static TerrainCtm ctm(ModCtmTexture.Joins joins, boolean connectInsideSetting) {
        var tiles = new HashMap<TileRef, TerrainCtm.Tile>();
        var composed = new ArrayList<TileRef>();
        for (int slot = 0; slot < CtmNeighbourhood.distinctTiles(); slot++) {
            var ref = TileRef.sprite("assets/facet/ctm_generated/mod0/" + slot + ".png");
            composed.add(ref);
            tiles.put(ref, new TerrainCtm.Tile(100 + slot, slot));
        }
        var joined = new ModCtmTexture(ModCtmTexture.Type.CTM, "twilightforest:blocks/castle_rune", 1, 1, List.of(),
                joins);
        var mods = Map.of(SPRITE, new TerrainCtm.ModTexture(joined, composed,
                new CtmResolver(new McPatcherPackIndex(List.of(joined.rule(composed)), List.of(), List.of())),
                new CtmResolver(new McPatcherPackIndex(List.of(joined.rule(composed, true)), List.of(), List.of()))));
        var settings = new TerrainCtm.ModSettings() {
            @Override
            public boolean disabled() {
                return false;
            }

            @Override
            public boolean connectInside() {
                return connectInsideSetting;
            }
        };
        return new TerrainCtm(new McPatcherPackIndex(List.of(), List.of(), List.of()),
                i -> i == SPRITE ? "twilightforest:blocks/castle_rune" : "minecraft:blocks/stone",
                i -> switch (i) {
                    case FACTORY, FACTORY_OTHER -> "chisel:factory";
                    case DOOR -> "twilightforest:castle_door";
                    default -> "minecraft:stone";
                },
                i -> i == FACTORY_OTHER ? 1 : 0, i -> null, Map.of(), mods, Map.of(), tiles::get, settings,
                (state, property) -> "variation".equals(property) && (state == FACTORY || state == FACTORY_OTHER)
                        ? (state == FACTORY ? "0" : "1") : null);
    }

    /** A ctmh texture on {@link #SPRITE}: quarter q is tile 300 + q. */
    private static TerrainCtm horizontal() {
        var tiles = new HashMap<TileRef, TerrainCtm.Tile>();
        var quarters = new ArrayList<TileRef>();
        for (int quarter = 0; quarter < 4; quarter++) {
            var ref = TileRef.sprite("assets/facet/ctm_mod/mod2/" + quarter + ".png");
            quarters.add(ref);
            tiles.put(ref, new TerrainCtm.Tile(300 + quarter, quarter));
        }
        var texture = new ModCtmTexture(ModCtmTexture.Type.HORIZONTAL, "chisel:blocks/bookshelf/redtomes", 2, 2,
                quarters);
        var slots = texture.slotTiles();
        var mods = Map.of(SPRITE, new TerrainCtm.ModTexture(texture, slots,
                new CtmResolver(new McPatcherPackIndex(List.of(texture.rule(slots)), List.of(), List.of())),
                new CtmResolver(new McPatcherPackIndex(List.of(texture.rule(slots, true)), List.of(), List.of()))));
        return new TerrainCtm(new McPatcherPackIndex(List.of(), List.of(), List.of()),
                i -> i == SPRITE ? "chisel:blocks/bookshelf/redtomes" : "minecraft:blocks/stone",
                i -> i == FACTORY ? "chisel:bookshelf" : "minecraft:stone",
                i -> 0, i -> null, Map.of(), mods, Map.of(), tiles::get, TerrainCtm.ModSettings.DEFAULT);
    }

    @Test
    void ctmhDrawsTheQuarterOfItsLeftAndRightNeighbours() {
        TerrainCtm ctm = horizontal();
        WorldSectionSnapshot row = row(FACTORY, FACTORY, FACTORY);
        var data = new FakeBlockData();
        // On the south face, the face's left is west.
        assertEquals(new TerrainCtm.Tile(301, 1), ctm.replacement(row, data, MIDDLE, SOUTH, SPRITE));
        assertEquals(new TerrainCtm.Tile(302, 2),
                ctm.replacement(row, data, WorldSectionSnapshot.index(5, 6, 6), SOUTH, SPRITE));
        assertEquals(new TerrainCtm.Tile(303, 3),
                ctm.replacement(row, data, WorldSectionSnapshot.index(7, 6, 6), SOUTH, SPRITE));
        assertEquals(new TerrainCtm.Tile(300, 0),
                ctm.replacement(row(STONE, FACTORY, STONE), data, MIDDLE, SOUTH, SPRITE));
    }

    /** A row of three along x with the given west, middle and east states. */
    private static WorldSectionSnapshot row(int west, int middle, int east) {
        WorldSectionSnapshot snap = new WorldSectionSnapshot();
        snap.fill(0, 0, 0);
        snap.states()[WorldSectionSnapshot.index(5, 6, 6)] = west;
        snap.states()[MIDDLE] = middle;
        snap.states()[WorldSectionSnapshot.index(7, 6, 6)] = east;
        return snap;
    }

    private static TerrainCtm.Tile tile(int mask) {
        int slot = CtmNeighbourhood.tileIndex47(mask);
        return new TerrainCtm.Tile(100 + slot, slot);
    }

    private static TerrainCtm.Tile south(TerrainCtm ctm, WorldSectionSnapshot snap) {
        return ctm.replacement(snap, new FakeBlockData(), MIDDLE, SOUTH, SPRITE);
    }

    @Test
    void byDefaultOnlyAnEqualStateJoins() {
        assertEquals(tile(EAST), south(ctm(ModCtmTexture.Joins.DEFAULT, false), row(FACTORY_OTHER, FACTORY, FACTORY)));
    }

    @Test
    void ignoreStatesJoinsAnyStateOfTheSameBlock() {
        var joins = new ModCtmTexture.Joins(true, null, List.of());
        assertEquals(tile(EAST | WEST), south(ctm(joins, false), row(FACTORY_OTHER, FACTORY, FACTORY)));
        assertEquals(tile(EAST), south(ctm(joins, false), row(STONE, FACTORY, FACTORY_OTHER)));
    }

    @Test
    void connectToReplacesTheStateComparison() {
        var joins = new ModCtmTexture.Joins(false, null,
                List.of(new ModCtmTexture.ConnectTo("twilightforest:castle_door", Map.of())));
        // The door joins; an equal state does not, because the list replaces the comparison.
        assertEquals(tile(EAST), south(ctm(joins, false), row(FACTORY, FACTORY, DOOR)));
    }

    @Test
    void connectToMatchesTheListedPropertyValues() {
        var joins = new ModCtmTexture.Joins(false, null,
                List.of(new ModCtmTexture.ConnectTo("chisel:factory", Map.of("variation", Set.of("1")))));
        assertEquals(tile(WEST), south(ctm(joins, false), row(FACTORY_OTHER, FACTORY, FACTORY)));
    }

    @Test
    void aTexturesConnectInsideWinsOverTheModsSetting() {
        // The east neighbour's south face is covered by another block of the same state.
        WorldSectionSnapshot covered = row(STONE, FACTORY, FACTORY);
        covered.states()[WorldSectionSnapshot.index(7, 6, 7)] = FACTORY;
        assertEquals(tile(EAST), south(ctm(new ModCtmTexture.Joins(false, true, List.of()), false), covered));
        assertEquals(tile(0), south(ctm(new ModCtmTexture.Joins(false, false, List.of()), true), covered));
        assertEquals(tile(EAST), south(ctm(ModCtmTexture.Joins.DEFAULT, true), covered));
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
