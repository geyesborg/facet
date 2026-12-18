package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * The CTM mod texture subset Facet draws itself ({@link ModCtmTexture}).
 * The expected tiles are worked by hand from CTM 1.0.2.31's
 * {@code TextureContextGrid.Patterned} / {@code .Random} and
 * {@code CTMLogic} (the mod's own tile choice), so Facet must pick the tile
 * the mod would draw.
 */
class ModCtmTextureContractTest {
    private static final int DOWN = 0;
    private static final int UP = 1;
    private static final int NORTH = 2;
    private static final int SOUTH = 3;
    private static final int WEST = 4;
    private static final int EAST = 5;

    @Test
    void onlyTheSupportedSubsetIsDrawnByFacet() {
        assertEquals(ModCtmTexture.Type.CTM, ModCtmTexture.supportedType("ctm", 1, Set.of(), false));
        assertEquals(ModCtmTexture.Type.CTM, ModCtmTexture.supportedType("CTM", 1, Set.of(), false));
        assertEquals(ModCtmTexture.Type.PATTERN,
                ModCtmTexture.supportedType("pattern", 0, Set.of("size"), false));
        assertEquals(ModCtmTexture.Type.RANDOM,
                ModCtmTexture.supportedType("random", 0, Set.of("width", "height"), false));
        assertEquals(ModCtmTexture.Type.PLAIN, ModCtmTexture.supportedType(null, 0, Set.of(), true));
        assertEquals(ModCtmTexture.Type.PLAIN, ModCtmTexture.supportedType("normal", 0, Set.of(), false));

        // CTM's other names for its grids, and Chisel's alternating random.
        assertEquals(ModCtmTexture.Type.RANDOM, ModCtmTexture.supportedType("r", 0, Set.of("size"), false));
        assertEquals(ModCtmTexture.Type.PATTERN, ModCtmTexture.supportedType("V", 0, Set.of("size"), false));
        assertEquals(ModCtmTexture.Type.ALTERNATE, ModCtmTexture.supportedType("ar", 0, Set.of(), false));

        // Glow, connect_to, offsets, animation on a grid or sheet, and other types stay with the mod.
        assertNull(ModCtmTexture.supportedType("ctm", 1, Set.of(), true));
        assertNull(ModCtmTexture.supportedType("pattern", 0, Set.of("size", "x_offset"), false));
        assertNull(ModCtmTexture.supportedType("random", 0, Set.of("size"), true));
        assertNull(ModCtmTexture.supportedType("ar", 0, Set.of(), true));
        for (String other : List.of("ctmv", "pillar", "edges", "edges_full", "eldritch", "map")) {
            assertNull(ModCtmTexture.supportedType(other, 0, Set.of(), false), other);
        }
    }

    @Test
    void lightAndTheJoinOptionsAreCarried() {
        // Every type the mod lights takes a light level; only a ctm texture takes the join options.
        assertEquals(ModCtmTexture.Type.PLAIN, ModCtmTexture.supportedType("normal", 0, Set.of("light"), false));
        assertEquals(ModCtmTexture.Type.PLAIN, ModCtmTexture.supportedType(null, 0, Set.of("light"), true));
        assertEquals(ModCtmTexture.Type.PATTERN,
                ModCtmTexture.supportedType("pattern", 0, Set.of("size", "light"), false));
        assertEquals(ModCtmTexture.Type.ALTERNATE, ModCtmTexture.supportedType("ar", 0, Set.of("light"), false));
        assertEquals(ModCtmTexture.Type.CTM, ModCtmTexture.supportedType("ctm", 1,
                Set.of("light", "ignore_states", "connect_inside", "connect_to", "use_actual_state"), false));
        assertNull(ModCtmTexture.supportedType("normal", 0, Set.of("connect_to"), false));
        assertNull(ModCtmTexture.supportedType("random", 0, Set.of("size", "ignore_states"), false));
        assertNull(ModCtmTexture.supportedType("ctm", 1, Set.of("light", "offset"), false));
    }

    @Test
    void aTexturesConnectInsideOverridesTheModsSetting() {
        assertTrue(ModCtmTexture.Joins.DEFAULT.connectsInside(true));
        assertFalse(ModCtmTexture.Joins.DEFAULT.connectsInside(false));
        assertTrue(new ModCtmTexture.Joins(false, true, java.util.List.of()).connectsInside(false));
        assertFalse(new ModCtmTexture.Joins(false, false, java.util.List.of()).connectsInside(true));
    }

    @Test
    void ctmhAndSctmAreQuarteredJoinedTextures() {
        assertEquals(ModCtmTexture.Type.HORIZONTAL, ModCtmTexture.supportedType("ctmh", 0, Set.of(), false));
        assertEquals(ModCtmTexture.Type.HORIZONTAL,
                ModCtmTexture.supportedType("ctm_horizontal", 0, Set.of("ignore_states"), false));
        assertEquals(ModCtmTexture.Type.SIMPLE,
                ModCtmTexture.supportedType("sctm", 0, Set.of("connect_to", "light"), false));
        assertNull(ModCtmTexture.supportedType("sctm", 0, Set.of("light"), true));
        assertNull(ModCtmTexture.supportedType("ctmh", 1, Set.of(), false));
        assertNull(ModCtmTexture.supportedType("ctmv", 1, Set.of(), false));
    }

    @Test
    void ctmhPicksItsQuarterFromTheLeftAndRightNeighbours() {
        var h = ModCtmTexture.Type.HORIZONTAL;
        int n = CtmNeighbourhood.N;
        int e = CtmNeighbourhood.E;
        int s = CtmNeighbourhood.S;
        int w = CtmNeighbourhood.W;
        // TextureCTMH.getQuad: alone X2[0][0], both sides X2[0][1], left X2[1][1], right X2[1][0].
        assertEquals(0, ModCtmTexture.quarter(h, 0));
        assertEquals(0, ModCtmTexture.quarter(h, n | s));
        assertEquals(1, ModCtmTexture.quarter(h, w | e));
        assertEquals(1, ModCtmTexture.quarter(h, 0xFF));
        assertEquals(3, ModCtmTexture.quarter(h, w | n));
        assertEquals(2, ModCtmTexture.quarter(h, e));
    }

    @Test
    void sctmPicksItsQuarterAsChiselDoes() {
        var simple = ModCtmTexture.Type.SIMPLE;
        int n = CtmNeighbourhood.N;
        int e = CtmNeighbourhood.E;
        int s = CtmNeighbourhood.S;
        int w = CtmNeighbourhood.W;
        // ChiselTextureSimpleCTM.getQuad, in its order of tests.
        assertEquals(0, ModCtmTexture.quarter(simple, CtmNeighbourhood.NE));
        assertEquals(3, ModCtmTexture.quarter(simple, 0xFF));
        assertEquals(0, ModCtmTexture.quarter(simple, n | e | s | w));
        assertEquals(1, ModCtmTexture.quarter(simple, w | e));
        assertEquals(1, ModCtmTexture.quarter(simple, w | e | n));
        assertEquals(2, ModCtmTexture.quarter(simple, n | s));
        assertEquals(2, ModCtmTexture.quarter(simple, n | s | e));
        assertEquals(0, ModCtmTexture.quarter(simple, n | e));
    }

    @Test
    void aQuarteredTextureNamesAQuarterForEverySlot() {
        var quarters = java.util.List.of(TileRef.sprite("tl.png"), TileRef.sprite("tr.png"),
                TileRef.sprite("bl.png"), TileRef.sprite("br.png"));
        var texture = new ModCtmTexture(ModCtmTexture.Type.HORIZONTAL, "chisel:blocks/b", 2, 2, quarters);
        var slots = texture.slotTiles();
        assertEquals(CtmNeighbourhood.distinctTiles(), slots.size());
        for (int mask = 0; mask < 256; mask++) {
            assertEquals(quarters.get(ModCtmTexture.quarter(ModCtmTexture.Type.HORIZONTAL, mask)),
                    slots.get(CtmNeighbourhood.tileIndex47(mask)), "mask " + mask);
        }
        assertTrue(texture.isJoined());
        assertEquals(CtmRule.Method.CTM_COMPACT, texture.rule(slots).rule().method());
    }

    @Test
    void patternFollowsTheModsGridOnEveryFace() {
        // Side faces read x (or z + 1 on the x axis) across and -y down; north and east mirror.
        assertEquals(0, ModCtmTexture.patternTile(SOUTH, 0, 0, 0, 2, 2));
        assertEquals(1, ModCtmTexture.patternTile(SOUTH, 1, 0, 0, 2, 2));
        assertEquals(2, ModCtmTexture.patternTile(SOUTH, 0, 1, 0, 2, 2));
        assertEquals(1, ModCtmTexture.patternTile(SOUTH, -1, 0, 0, 2, 2));
        assertEquals(1, ModCtmTexture.patternTile(NORTH, 0, 0, 0, 2, 2));
        assertEquals(1, ModCtmTexture.patternTile(WEST, 0, 0, 0, 2, 2));
        assertEquals(0, ModCtmTexture.patternTile(WEST, 0, 0, 1, 2, 2));
        assertEquals(0, ModCtmTexture.patternTile(EAST, 0, 0, 0, 2, 2));
        // Top reads z + 1 down the grid, bottom 1 - z.
        assertEquals(2, ModCtmTexture.patternTile(UP, 0, 0, 0, 2, 2));
        assertEquals(0, ModCtmTexture.patternTile(UP, 0, 0, 1, 2, 2));
        assertEquals(2, ModCtmTexture.patternTile(DOWN, 0, 0, 0, 2, 2));
        assertEquals(0, ModCtmTexture.patternTile(DOWN, 0, 0, 1, 2, 2));
        // A 3x3 grid wraps every three blocks: x = 5 is column 2, y = 4 is row (-4 mod 3) = 2.
        assertEquals(8, ModCtmTexture.patternTile(SOUTH, 5, 4, 0, 3, 3));
    }

    @Test
    void alternateFollowsChiselsRandomRowAndParityColumn() {
        long position = 0x0F0F_1234_5678L;
        Random random = new Random(position);
        random.nextBoolean();
        int row = random.nextInt(2);
        // The column is the parity of how many of x, y and z are odd: none or two odd -> 1.
        assertEquals(row * 2 + 1, ModCtmTexture.alternateTile(position, 0, 0, 0));
        assertEquals(row * 2, ModCtmTexture.alternateTile(position, 1, 0, 0));
        assertEquals(row * 2 + 1, ModCtmTexture.alternateTile(position, 1, 1, 0));
        assertEquals(row * 2, ModCtmTexture.alternateTile(position, 1, 1, 1));
        // Java's remainder keeps the sign, so -1 counts as odd and -2 as even, as in Chisel.
        assertEquals(row * 2, ModCtmTexture.alternateTile(position, -1, 0, 0));
        assertEquals(row * 2 + 1, ModCtmTexture.alternateTile(position, -2, 0, 0));
        var texture = new ModCtmTexture(ModCtmTexture.Type.ALTERNATE, "chisel:blocks/a", 2, 2, List.of());
        for (int face = 0; face < 6; face++) {
            assertEquals(row * 2 + 1, texture.gridTile(face, 0, 0, 0, position), "the same quarter on every face");
        }
    }

    @Test
    void randomSeedsTheModsRandomWithThePositionAndFace() {
        long position = 0x1234_5678_9ABCL;
        for (int face = 0; face < 6; face++) {
            Random random = new Random(position + face);
            random.nextBoolean();
            int column = random.nextInt(4);
            int row = random.nextInt(4);
            assertEquals(row * 4 + column, ModCtmTexture.randomTile(position, face, 4, 4));
        }
    }

    @Test
    void aCtmTextureJoinsEqualStatesAndStopsAtACoveredFace() {
        var composed = new ArrayList<TileRef>();
        for (int slot = 0; slot < CtmNeighbourhood.distinctTiles(); slot++) {
            composed.add(TileRef.sprite("assets/facet/ctm_generated/mod0/" + slot + ".png"));
        }
        var texture = new ModCtmTexture(ModCtmTexture.Type.CTM, "chisel:blocks/factory/dots", 1, 1, List.of());
        ScannedCtmRule rule = texture.rule(composed);
        assertEquals(CtmRule.Method.CTM_COMPACT, rule.rule().method());
        assertEquals(CtmRule.Connect.STATE, rule.rule().connect());
        assertTrue(rule.rule().innerSeams(), "the mod's default obscured-face check");
        assertFalse(texture.rule(composed, true).rule().innerSeams(), "connectInsideCTM skips that check");
        assertTrue(rule.matchesTile("chisel:blocks/factory/dots"));

        var resolver = new CtmResolver(new McPatcherPackIndex(List.of(rule), List.of(), List.of()));
        int eastAndWest = (1 << 2) | (1 << 6);
        var resolved = resolver.resolve(new CtmResolver.FaceQuery("chisel:blocks/factory/dots",
                "chisel:factory", "south", null, 64, eastAndWest, 0, 64, 0, SOUTH, 0L, 0, 0));
        assertEquals(composed.get(CtmNeighbourhood.tileIndex47(eastAndWest)), resolved.orElseThrow().tile());
    }

    @Test
    void aGridCarriesItsTilesInRowMajorOrder() {
        var tiles = List.of(TileRef.sprite("a.png"), TileRef.sprite("b.png"),
                TileRef.sprite("c.png"), TileRef.sprite("d.png"));
        var texture = new ModCtmTexture(ModCtmTexture.Type.PATTERN, "chisel:blocks/x", 2, 2, tiles);
        ScannedCtmRule rule = texture.rule(tiles);
        assertEquals(tiles, rule.tiles());
        assertEquals(2, rule.repeatWidth());
        assertEquals(2, rule.repeatHeight());
        assertEquals(3, texture.gridTile(SOUTH, 1, 1, 0, 0L));
        assertEquals(-1, new ModCtmTexture(ModCtmTexture.Type.CTM, "chisel:blocks/x", 1, 1, List.of())
                .gridTile(SOUTH, 0, 0, 0, 0L));
    }
}
