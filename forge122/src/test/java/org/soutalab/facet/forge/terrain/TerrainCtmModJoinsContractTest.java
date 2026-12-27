package org.soutalab.facet.forge.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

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
        return ctm(joins, connectInsideSetting, false);
    }

    private static TerrainCtm ctm(ModCtmTexture.Joins joins, boolean connectInsideSetting, boolean disabled) {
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
                return disabled;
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
        return horizontal(false);
    }

    private static TerrainCtm horizontal(boolean disabled) {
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
                i -> 0, i -> null, Map.of(), mods, Map.of(), tiles::get, new TerrainCtm.ModSettings() {
                    @Override
                    public boolean disabled() {
                        return disabled;
                    }

                    @Override
                    public boolean connectInside() {
                        return false;
                    }
                });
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


    /** A pillar texture on {@link #SPRITE}: cap is tile 400, sheet quarters 401-404. */
    private static TerrainCtm pillar(boolean disabled) {
        var tiles = new HashMap<TileRef, TerrainCtm.Tile>();
        var refs = new ArrayList<TileRef>();
        for (int tile = 0; tile < 5; tile++) {
            var ref = TileRef.sprite("assets/facet/ctm_mod/mod3/" + tile + ".png");
            refs.add(ref);
            tiles.put(ref, new TerrainCtm.Tile(400 + tile, tile));
        }
        var texture = new ModCtmTexture(ModCtmTexture.Type.PILLAR,
                "chisel:blocks/marblepillar/wideplain-top", 1, 1, refs);
        var mods = Map.of(SPRITE, new TerrainCtm.ModTexture(texture, refs, null, null));
        var settings = new TerrainCtm.ModSettings() {
            @Override
            public boolean disabled() {
                return disabled;
            }

            @Override
            public boolean connectInside() {
                return false;
            }
        };
        return new TerrainCtm(new McPatcherPackIndex(List.of(), List.of(), List.of()),
                i -> i == SPRITE ? "chisel:blocks/marblepillar/wideplain-top" : "minecraft:blocks/stone",
                i -> i == FACTORY ? "chisel:marblepillar" : "minecraft:stone",
                i -> 0, i -> null, Map.of(), mods, Map.of(), tiles::get, settings);
    }

    /** The middle cell with the given recorded pillar mask; neighbours get mask 0 unless set after. */
    private static WorldSectionSnapshot pillarCell(int mask) {
        WorldSectionSnapshot snap = row(STONE, FACTORY, STONE);
        snap.setPillarMask(MIDDLE, mask);
        return snap;
    }

    @Test
    void pillarDrawsFromTheRecordedMaskWithItsRotation() {
        TerrainCtm ctm = pillar(false);
        assertTrue(ctm.hasPillars);
        assertTrue(ctm.isPillarSprite(SPRITE));
        assertFalse(ctm.isPillarSprite(SPRITE + 1));
        assertFalse(horizontal().hasPillars);
        var data = new FakeBlockData();
        int down = 1 << TerrainDirs.DOWN;
        int up = 1 << TerrainDirs.UP;
        int west = 1 << TerrainDirs.WEST;
        int east = 1 << TerrainDirs.EAST;
        // Isolated: sheet top-left on the side, cap on top.
        assertEquals(new TerrainCtm.Tile(401, 1), ctm.replacement(pillarCell(0), data, MIDDLE, SOUTH, SPRITE));
        assertEquals(new TerrainCtm.Tile(400, 0),
                ctm.replacement(pillarCell(0), data, MIDDLE, TerrainDirs.UP, SPRITE));
        // Vertical middle: bottom-left quarter on the side, cap on top.
        assertEquals(new TerrainCtm.Tile(403, 3),
                ctm.replacement(pillarCell(up | down), data, MIDDLE, SOUTH, SPRITE));
        assertEquals(new TerrainCtm.Tile(400, 0),
                ctm.replacement(pillarCell(up | down), data, MIDDLE, TerrainDirs.UP, SPRITE));
        // East-west middle: the quarter turns to lie along x. South rotation 1 is
        // SWAP|FLIP_V, north rotation 3 is SWAP|FLIP_U, the east cap rotation 2 is
        // FLIP_U|FLIP_V, and the west cap is unrotated.
        WorldSectionSnapshot ew = pillarCell(east | west);
        TerrainCtm.Tile rotated = ctm.replacement(ew, data, MIDDLE, SOUTH, SPRITE);
        assertEquals(new TerrainCtm.Tile(403, 3, 6), rotated);
        assertSame(rotated, ctm.replacement(ew, data, MIDDLE, SOUTH, SPRITE),
                "an oriented pillar tile is cached, not allocated per face");
        assertEquals(new TerrainCtm.Tile(403, 3, 5),
                ctm.replacement(ew, data, MIDDLE, TerrainDirs.NORTH, SPRITE));
        assertEquals(new TerrainCtm.Tile(400, 0, 3),
                ctm.replacement(ew, data, MIDDLE, TerrainDirs.EAST, SPRITE));
        assertEquals(new TerrainCtm.Tile(400, 0, 0),
                ctm.replacement(ew, data, MIDDLE, TerrainDirs.WEST, SPRITE));
    }

    @Test
    void pillarNeighboursMaskCountsOnlyWhereTheBlockJoinsIt() {
        TerrainCtm ctm = pillar(false);
        var data = new FakeBlockData();
        int east = 1 << TerrainDirs.EAST;
        int west = 1 << TerrainDirs.WEST;
        int vertical = (1 << TerrainDirs.UP) | (1 << TerrainDirs.DOWN);
        // Joined east and west, but the east neighbour itself joins vertically, so the
        // east join drops and the south face is the east end's top-right quarter.
        WorldSectionSnapshot snap = pillarCell(east | west);
        snap.setPillarMask(WorldSectionSnapshot.index(7, 6, 6), vertical);
        snap.setPillarMask(WorldSectionSnapshot.index(5, 6, 6), east | west);
        assertEquals(new TerrainCtm.Tile(402, 2, 6), ctm.replacement(snap, data, MIDDLE, SOUTH, SPRITE));
        // No mask recorded for the cell: the face keeps its base sprite.
        assertNull(ctm.replacement(row(STONE, FACTORY, STONE), data, MIDDLE, SOUTH, SPRITE));
    }

    @Test
    void disableCtmStillDrawsPillarsAndQuarteredTextures() {
        // Only TextureCTM reads disableCTM; TextureCTMV, TextureCTMH and Chisel's sctm do not.
        var data = new FakeBlockData();
        assertEquals(new TerrainCtm.Tile(401, 1),
                pillar(true).replacement(pillarCell(0), data, MIDDLE, SOUTH, SPRITE));
        assertEquals(new TerrainCtm.Tile(300, 0),
                horizontal(true).replacement(row(STONE, FACTORY, STONE), data, MIDDLE, SOUTH, SPRITE));
        assertNull(south(ctm(ModCtmTexture.Joins.DEFAULT, false, true), row(FACTORY, FACTORY, FACTORY)));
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
