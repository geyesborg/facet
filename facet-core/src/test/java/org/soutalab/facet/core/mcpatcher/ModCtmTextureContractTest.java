package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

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
        assertEquals(ModCtmTexture.Type.CTM, ModCtmTexture.supportedType("ctm", 1, Set.of()));
        assertEquals(ModCtmTexture.Type.CTM, ModCtmTexture.supportedType("CTM", 1, Set.of()));
        assertEquals(ModCtmTexture.Type.PATTERN,
                ModCtmTexture.supportedType("pattern", 0, Set.of("size")));
        assertEquals(ModCtmTexture.Type.RANDOM,
                ModCtmTexture.supportedType("random", 0, Set.of("width", "height")));
        assertEquals(ModCtmTexture.Type.PLAIN, ModCtmTexture.supportedType(null, 0, Set.of()));
        assertEquals(ModCtmTexture.Type.PLAIN, ModCtmTexture.supportedType("normal", 0, Set.of()));

        // CTM's other names for its grids, and Chisel's alternating random.
        assertEquals(ModCtmTexture.Type.RANDOM, ModCtmTexture.supportedType("r", 0, Set.of("size")));
        assertEquals(ModCtmTexture.Type.PATTERN, ModCtmTexture.supportedType("V", 0, Set.of("size")));
        assertEquals(ModCtmTexture.Type.ALTERNATE, ModCtmTexture.supportedType("ar", 0, Set.of()));

        // Offsets and other types stay with the mod. An animated picture is no bar for any
        // supported type, ctmh/sctm/ctmv included: its tiles are composed per frame and
        // registered as animated sprites (CtmAtlas), which refuses only what it cannot compose.
        assertNull(ModCtmTexture.supportedType("pattern", 0, Set.of("size", "x_offset")));
        // "map" names no type CTM registers (TextureTypeMap registers only
        // "r"/"random" and "v"/"pattern"), so it stays with the mod, as does
        // an edges_full section missing its one extra texture.
        for (String other : List.of("edges_full", "map")) {
            assertNull(ModCtmTexture.supportedType(other, 0, Set.of()), other);
        }
        // edges needs exactly its two extra textures (sheet + obscured).
        assertNull(ModCtmTexture.supportedType("edges", 0, Set.of()));
        assertNull(ModCtmTexture.supportedType("edges", 1, Set.of()));
        assertNull(ModCtmTexture.supportedType("edges", 3, Set.of()));
    }

    @Test
    void eldritchIsSupportedWithNoTexturesAndLightOnly() {
        assertEquals(ModCtmTexture.Type.ELDRITCH,
                ModCtmTexture.supportedType("eldritch", 0, Set.of()));
        assertEquals(ModCtmTexture.Type.ELDRITCH,
                ModCtmTexture.supportedType("eldritch", 0, Set.of("light")));
        assertNull(ModCtmTexture.supportedType("eldritch", 1, Set.of()));
        assertNull(ModCtmTexture.supportedType("eldritch", 0, Set.of("offset")));
        assertNull(ModCtmTexture.supportedType("eldritch", 0, Set.of("connect_to")));
        // The face draws the base sprite whole (tile 0) on every face.
        var texture = new ModCtmTexture(ModCtmTexture.Type.ELDRITCH, "chisel:blocks/temple", 1, 1,
                List.of(TileRef.sprite("assets/chisel/textures/blocks/temple.png")));
        for (int face = 0; face < 6; face++) {
            assertEquals(0, texture.gridTile(face, 3, 64, 3, 0L));
        }
        assertFalse(texture.isJoined());
    }

    @Test
    void eldritchCentreOffsetFollowsTextureEldritch() {
        // TextureEldritch: seed = position random of the wrapped position +
        // facing ordinal; two gaussian draws, each scaled by 0.08, u then v.
        float[] offset = new float[2];
        for (long positionRandom : new long[]{0L, 0x1234_5678L, -987_654_321L}) {
            for (int face = 0; face < 6; face++) {
                Random random = new Random(positionRandom + face);
                float expectedU = (float) random.nextGaussian() * 0.08f;
                float expectedV = (float) random.nextGaussian() * 0.08f;
                ModCtmTexture.eldritchCentreOffset(positionRandom, face, offset);
                assertEquals(expectedU, offset[0], 0.0f, "u face " + face);
                assertEquals(expectedV, offset[1], 0.0f, "v face " + face);
                // The warp is a perturbation, never a shift by a full texel row:
                // |gaussian| stays well under 12.5 sigma in these fixed seeds.
                assertTrue(Math.abs(offset[0]) < 1.0f && Math.abs(offset[1]) < 1.0f);
            }
        }
        // Different faces of the same block draw different offsets.
        float[] north = new float[2];
        float[] south = new float[2];
        ModCtmTexture.eldritchCentreOffset(42L, NORTH, north);
        ModCtmTexture.eldritchCentreOffset(42L, SOUTH, south);
        assertTrue(north[0] != south[0] || north[1] != south[1]);
    }

    @Test
    void reusedRandomScratchMatchesFreshRandomWhenCallsInterleave() {
        float[] offset = new float[2];
        long[] seeds = {0L, 0x1234_5678_9ABCL, -0x1234_5678_9ABCL, 42L};
        for (int round = 0; round < 3; round++) {
            for (long seed : seeds) {
                Random expected = new Random(seed);
                expected.nextBoolean();
                int column = expected.nextInt(5);
                int row = expected.nextInt(3);
                assertEquals(row * 5 + column, ModCtmTexture.randomTile(seed, 0, 5, 3),
                        "random tile seed " + seed);
                ModCtmTexture.eldritchCentreOffset(seed, SOUTH, offset);
                Random expectedGaussian = new Random(seed + SOUTH);
                assertEquals((float) expectedGaussian.nextGaussian() * 0.08f, offset[0], 0.0f);
                assertEquals((float) expectedGaussian.nextGaussian() * 0.08f, offset[1], 0.0f);

                Random expectedAlternate = new Random(seed);
                expectedAlternate.nextBoolean();
                int alternateRow = expectedAlternate.nextInt(2);
                assertEquals(alternateRow * 2 + 1, ModCtmTexture.alternateTile(seed, 0, 0, 0),
                        "alternate tile seed " + seed);
            }
        }
    }

    @Test
    void randomScratchIsThreadConfinedAcrossMeshWorkers() throws Exception {
        int threads = 4;
        int iterations = 100;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> futures = new ArrayList<>();
        try {
            for (int t = 0; t < threads; t++) {
                int worker = t;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    float[] offset = new float[2];
                    for (int i = 0; i < iterations; i++) {
                        long seed = 0x5EED_0000L * (worker + 1) + i * 7919L;
                        Random expected = new Random(seed);
                        expected.nextBoolean();
                        int column = expected.nextInt(4);
                        int row = expected.nextInt(4);
                        assertEquals(row * 4 + column, ModCtmTexture.randomTile(seed, 0, 4, 4));
                        ModCtmTexture.eldritchCentreOffset(seed, SOUTH, offset);
                        Random expectedGaussian = new Random(seed + SOUTH);
                        assertEquals((float) expectedGaussian.nextGaussian() * 0.08f, offset[0], 0.0f);
                        assertEquals((float) expectedGaussian.nextGaussian() * 0.08f, offset[1], 0.0f);
                        Random expectedAlternate = new Random(seed);
                        expectedAlternate.nextBoolean();
                        assertEquals(expectedAlternate.nextInt(2) * 2 + 1,
                                ModCtmTexture.alternateTile(seed, 0, 0, 0));
                    }
                    return null;
                }));
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            for (Future<?> future : futures) {
                future.get(10, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void edgesIsSupportedWithItsTwoTexturesAndJoinOptions() {
        assertEquals(ModCtmTexture.Type.EDGES, ModCtmTexture.supportedType("edges", 2, Set.of()));
        assertEquals(ModCtmTexture.Type.EDGES, ModCtmTexture.supportedType("edges", 2,
                Set.of("light", "ignore_states", "connect_inside", "connect_to")));
        assertNull(ModCtmTexture.supportedType("edges", 2, Set.of("offset")));
    }

    @Test
    void edgesSubmapsFollowCtmLogicEdges() {
        int n = CtmNeighbourhood.N;
        int e = CtmNeighbourhood.E;
        int s = CtmNeighbourhood.S;
        int w = CtmNeighbourhood.W;
        int ne = CtmNeighbourhood.NE;
        int sw = CtmNeighbourhood.SW;
        // Quadrant order is CTMLogic's: 0 BL, 1 BR, 2 TR, 3 TL.
        // Unconnected quadrants keep their base-sprite quadrants (18, 19, 17, 16).
        assertEquals(18, ModCtmTexture.edgesSubmap(0, 0));
        assertEquals(19, ModCtmTexture.edgesSubmap(1, 0));
        assertEquals(17, ModCtmTexture.edgesSubmap(2, 0));
        assertEquals(16, ModCtmTexture.edgesSubmap(3, 0));
        // Fully connected quadrants use their offset cells (4, 5, 1, 0).
        assertEquals(4, ModCtmTexture.edgesSubmap(0, s | w | sw));
        assertEquals(1, ModCtmTexture.edgesSubmap(2, n | e | ne));
        // One edge only: offset + 2 for the first edge, + 8 for the second.
        assertEquals(4 + 2, ModCtmTexture.edgesSubmap(0, s));
        assertEquals(4 + 8, ModCtmTexture.edgesSubmap(0, w));
        // Both edges without the diagonal: offset + 2 + 8.
        assertEquals(4 + 10, ModCtmTexture.edgesSubmap(0, s | w));
        // The edges special case: diagonal alone uses the offset cell.
        assertEquals(4, ModCtmTexture.edgesSubmap(0, sw));
        // Facet quadrant order (TL, TR, BL, BR) for an empty mask is the base.
        org.junit.jupiter.api.Assertions.assertArrayEquals(new int[]{16, 17, 18, 19},
                ModCtmTexture.edgesQuadrants(0));
    }

    @Test
    void edgesFullIsSupportedWithItsOneTextureAndJoinOptions() {
        assertEquals(ModCtmTexture.Type.EDGES_FULL,
                ModCtmTexture.supportedType("edges_full", 1, Set.of()));
        assertEquals(ModCtmTexture.Type.EDGES_FULL, ModCtmTexture.supportedType("edges_full", 1,
                Set.of("light", "ignore_states", "connect_inside", "connect_to")));
        assertNull(ModCtmTexture.supportedType("edges_full", 0, Set.of()));
        assertNull(ModCtmTexture.supportedType("edges_full", 2, Set.of()));
        assertNull(ModCtmTexture.supportedType("edges_full", 1, Set.of("offset")));
    }

    @Test
    void edgesFullCellsFollowTextureEdgesFull() {
        int n = CtmNeighbourhood.N;
        int ne = CtmNeighbourhood.NE;
        int e = CtmNeighbourhood.E;
        int se = CtmNeighbourhood.SE;
        int s = CtmNeighbourhood.S;
        int sw = CtmNeighbourhood.SW;
        int w = CtmNeighbourhood.W;
        int nw = CtmNeighbourhood.NW;
        // No connections: the base sprite whole; obscured takes the centre cell.
        assertEquals(-1, ModCtmTexture.edgesFullCell(0, false));
        assertEquals(9, ModCtmTexture.edgesFullCell(0, true));
        // Ringed on either axis: the centre cell X4[2][1] = 9.
        assertEquals(9, ModCtmTexture.edgesFullCell(n | s, false));
        assertEquals(9, ModCtmTexture.edgesFullCell(e | w, false));
        // Diagonal pairs alone (no derived edge): X4[0][1] and X4[0][2].
        assertEquals(1, ModCtmTexture.edgesFullCell(nw | se, false));
        assertEquals(2, ModCtmTexture.edgesFullCell(ne | sw, false));
        // Corners: X4[0][3], X4[1][3], X4[2][3], X4[3][3].
        assertEquals(3, ModCtmTexture.edgesFullCell(n | w, false));
        assertEquals(7, ModCtmTexture.edgesFullCell(n | e, false));
        assertEquals(11, ModCtmTexture.edgesFullCell(s | e, false));
        assertEquals(15, ModCtmTexture.edgesFullCell(s | w, false));
        // Single edges: bottom X4[1][1], right X4[2][0], left X4[2][2], top X4[3][1].
        assertEquals(5, ModCtmTexture.edgesFullCell(s, false));
        assertEquals(8, ModCtmTexture.edgesFullCell(e, false));
        assertEquals(10, ModCtmTexture.edgesFullCell(w, false));
        assertEquals(13, ModCtmTexture.edgesFullCell(n, false));
        // Both top diagonals derive the top edge.
        assertEquals(13, ModCtmTexture.edgesFullCell(nw | ne, false));
        // Single diagonals: BL X4[1][2], BR X4[1][0], TR X4[3][0], TL X4[3][2].
        assertEquals(6, ModCtmTexture.edgesFullCell(sw, false));
        assertEquals(4, ModCtmTexture.edgesFullCell(se, false));
        assertEquals(12, ModCtmTexture.edgesFullCell(ne, false));
        assertEquals(14, ModCtmTexture.edgesFullCell(nw, false));
        // Every raw mask lands on a defined outcome.
        for (int mask = 0; mask < 256; mask++) {
            int cell = ModCtmTexture.edgesFullCell(mask, false);
            assertTrue(cell == -1 || (cell >= 0 && cell <= 16), "mask " + mask);
            assertEquals(9, ModCtmTexture.edgesFullCell(mask, true), "obscured " + mask);
        }
    }

    @Test
    void anEdgesFullTextureRulesOverItsStretchedCells() {
        var tiles = new ArrayList<TileRef>();
        for (int slot = 0; slot < CtmNeighbourhood.distinctTiles(); slot++) {
            tiles.add(TileRef.sprite("assets/facet/ctm_generated/mod0/full" + slot + ".png"));
        }
        tiles.add(TileRef.sprite("assets/facet/ctm_generated/mod0/full9.png"));
        var texture = new ModCtmTexture(ModCtmTexture.Type.EDGES_FULL, "chisel:blocks/x", 1, 1, tiles);
        assertTrue(texture.isJoined());
        ScannedCtmRule rule = texture.rule(tiles);
        assertEquals(CtmRule.Method.CTM_COMPACT, rule.rule().method());
        assertEquals(47, rule.tiles().size());
        assertEquals(tiles.get(47), texture.edgesObscuredTile());
        // Slot 0 has no connections: its tile is the one the atlas composed for it.
        assertEquals(ModCtmTexture.edgesFullCell(0, false), -1);
        assertEquals(ModCtmTexture.edgesFullSlotCell(0), -1);
    }

    @Test
    void lightAndTheJoinOptionsAreCarried() {
        // Every type the mod lights takes a light level; only a ctm texture takes the join options.
        assertEquals(ModCtmTexture.Type.PLAIN, ModCtmTexture.supportedType("normal", 0, Set.of("light")));
        assertEquals(ModCtmTexture.Type.PLAIN, ModCtmTexture.supportedType(null, 0, Set.of("light")));
        assertEquals(ModCtmTexture.Type.PATTERN,
                ModCtmTexture.supportedType("pattern", 0, Set.of("size", "light")));
        assertEquals(ModCtmTexture.Type.ALTERNATE, ModCtmTexture.supportedType("ar", 0, Set.of("light")));
        assertEquals(ModCtmTexture.Type.CTM, ModCtmTexture.supportedType("ctm", 1,
                Set.of("light", "ignore_states", "connect_inside", "connect_to", "use_actual_state")));
        assertNull(ModCtmTexture.supportedType("normal", 0, Set.of("connect_to")));
        assertNull(ModCtmTexture.supportedType("random", 0, Set.of("size", "ignore_states")));
        assertNull(ModCtmTexture.supportedType("ctm", 1, Set.of("light", "offset")));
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
        assertEquals(ModCtmTexture.Type.HORIZONTAL, ModCtmTexture.supportedType("ctmh", 0, Set.of()));
        assertEquals(ModCtmTexture.Type.HORIZONTAL,
                ModCtmTexture.supportedType("ctm_horizontal", 0, Set.of("ignore_states")));
        assertEquals(ModCtmTexture.Type.SIMPLE,
                ModCtmTexture.supportedType("sctm", 0, Set.of("connect_to", "light")));
        assertNull(ModCtmTexture.supportedType("ctmh", 1, Set.of()));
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


    // Connection-mask bits, 1 << facing, as Connections.forPos builds them.
    private static final int M_DOWN = 1 << DOWN;
    private static final int M_UP = 1 << UP;
    private static final int M_NORTH = 1 << NORTH;
    private static final int M_SOUTH = 1 << SOUTH;
    private static final int M_WEST = 1 << WEST;
    private static final int M_EAST = 1 << EAST;

    private static long neighbour(int dir, int mask) {
        return (long) mask << (dir * 6);
    }

    private static void assertPillar(int tile, int rotation, int face, int mask) {
        assertPillar(tile, rotation, face, mask, 0L);
    }

    private static void assertPillar(int tile, int rotation, int face, int mask, long neighbourMasks) {
        assertEquals(new ModCtmTexture.PillarFace(tile, rotation),
                ModCtmTexture.pillarFace(face, mask, neighbourMasks),
                "face " + face + " mask " + mask + " neighbours " + neighbourMasks);
    }

    @Test
    void pillarFacesAreSharedValueRecords() {
        for (int face = 0; face < 6; face++) {
            for (int mask = 0; mask < 64; mask++) {
                ModCtmTexture.PillarFace first = ModCtmTexture.pillarFace(face, mask, 0L);
                ModCtmTexture.PillarFace second = ModCtmTexture.pillarFace(face, mask, 0L);
                assertSame(first, second, "face " + face + " mask " + mask);
                assertEquals(first, new ModCtmTexture.PillarFace(first.tile(), first.rotation()));
            }
        }
    }

    @Test
    void pillarIsSupportedOnlyWithItsSheetAndLight() {
        assertEquals(ModCtmTexture.Type.PILLAR, ModCtmTexture.supportedType("ctmv", 1, Set.of()));
        assertEquals(ModCtmTexture.Type.PILLAR,
                ModCtmTexture.supportedType("pillar", 1, Set.of("light")));
        // Anything TextureCTMV does not read, or a missing or second sheet, keeps the
        // texture with the CTM mod. An animated cap or sheet does not: both compose per
        // frame on their shared timeline (CtmAtlas).
        assertNull(ModCtmTexture.supportedType("ctmv", 0, Set.of()));
        assertNull(ModCtmTexture.supportedType("ctmv", 2, Set.of()));
        for (String key : List.of("connect_to", "ignore_states", "connect_inside",
                "use_actual_state", "offset", "size")) {
            assertNull(ModCtmTexture.supportedType("pillar", 1, Set.of(key)), key);
        }
        var tiles = List.of(TileRef.sprite("cap.png"), TileRef.sprite("tl.png"),
                TileRef.sprite("tr.png"), TileRef.sprite("bl.png"), TileRef.sprite("br.png"));
        var texture = new ModCtmTexture(ModCtmTexture.Type.PILLAR, "chisel:blocks/marblepillar/top", 1, 1, tiles);
        ScannedCtmRule rule = texture.rule(tiles);
        assertEquals(CtmRule.Method.FIXED, rule.rule().method());
        assertEquals(tiles, rule.tiles());
        assertEquals(0, rule.repeatWidth());
        assertEquals(0, rule.repeatHeight());
        assertFalse(texture.isJoined());
    }

    @Test
    void anIsolatedPillarShowsItsCapAboveAndBelowAndTheSheetSide() {
        // TextureCTMV.getQuad with no connections: cap up/down, top-left quarter (tile 1) sides.
        assertPillar(0, 0, DOWN, 0);
        assertPillar(0, 0, UP, 0);
        for (int face : List.of(NORTH, SOUTH, WEST, EAST)) {
            assertPillar(1, 0, face, 0);
        }
    }

    @Test
    void aVerticalPillarTakesTheQuarterForItsEnds() {
        int middle = M_UP | M_DOWN;
        // Both ends: bottom-left quarter (tile 3) on every side, caps above and below.
        for (int face : List.of(NORTH, SOUTH, WEST, EAST)) {
            assertPillar(3, 0, face, middle);
        }
        assertPillar(0, 0, UP, middle);
        assertPillar(0, 0, DOWN, middle);
        // Bottom end (joined above only): bottom-right quarter, cap below; the covered
        // top face still takes the sheet's top-left quarter, as the mod draws it.
        assertPillar(4, 0, NORTH, M_UP);
        assertPillar(0, 0, DOWN, M_UP);
        assertPillar(1, 0, UP, M_UP);
        // Top end (joined below only): top-right quarter, cap above.
        assertPillar(2, 0, SOUTH, M_DOWN);
        assertPillar(0, 0, UP, M_DOWN);
        assertPillar(1, 0, DOWN, M_DOWN);
    }

    @Test
    void anEastWestPillarRotatesItsSidesAndCaps() {
        int middle = M_EAST | M_WEST;
        // The sheet turns one quarter to lie along x, then each face adds its own turn:
        // north 3, south 1; the end caps keep theirs (east 2, west 0).
        assertPillar(3, 3, NORTH, middle);
        assertPillar(3, 1, SOUTH, middle);
        assertPillar(0, 2, EAST, middle);
        assertPillar(0, 0, WEST, middle);
        assertPillar(1, 0, UP, middle);
        assertPillar(1, 0, DOWN, middle);
        // West end (joined east only): bottom-right quarter on the sides.
        assertPillar(0, 0, WEST, M_EAST);
        assertPillar(4, 2, EAST, M_EAST);
        assertPillar(4, 3, NORTH, M_EAST);
        assertPillar(4, 1, SOUTH, M_EAST);
        // East end (joined west only): top-right quarter on the sides.
        assertPillar(0, 2, EAST, M_WEST);
        assertPillar(2, 0, WEST, M_WEST);
        assertPillar(2, 3, NORTH, M_WEST);
        assertPillar(2, 1, SOUTH, M_WEST);
    }

    @Test
    void aNorthSouthPillarRotatesItsSidesAndCaps() {
        int middle = M_NORTH | M_SOUTH;
        assertPillar(0, 2, NORTH, middle);
        assertPillar(0, 0, SOUTH, middle);
        assertPillar(3, 1, EAST, middle);
        assertPillar(3, 3, WEST, middle);
        assertPillar(1, 0, UP, middle);
        assertPillar(1, 0, DOWN, middle);
        // South end (joined north only): bottom-right quarter on the sides.
        assertPillar(0, 0, SOUTH, M_NORTH);
        assertPillar(4, 2, NORTH, M_NORTH);
        assertPillar(4, 1, EAST, M_NORTH);
        assertPillar(4, 3, WEST, M_NORTH);
        // North end (joined south only): top-right quarter on the sides.
        assertPillar(0, 2, NORTH, M_SOUTH);
        assertPillar(2, 0, SOUTH, M_SOUTH);
        assertPillar(2, 1, EAST, M_SOUTH);
        assertPillar(2, 3, WEST, M_SOUTH);
    }

    @Test
    void thePillarAxisSettlesVerticalThenEastWest() {
        // Joined every way, the vertical axis wins and the side faces are sheet, not caps.
        int all = M_UP | M_DOWN | M_NORTH | M_SOUTH | M_WEST | M_EAST;
        assertPillar(3, 0, EAST, all);
        assertPillar(3, 0, NORTH, all);
        assertPillar(0, 0, UP, all);
        // Without a vertical join, east-west drops the north-south connections.
        assertPillar(3, 3, NORTH, M_EAST | M_WEST | M_NORTH | M_SOUTH);
        assertPillar(0, 2, EAST, M_EAST | M_WEST | M_NORTH | M_SOUTH);
    }

    @Test
    void aNeighboursOwnAxisCanDropASidewaysJoin() {
        // blockConnectionZ: an east-west side whose neighbour itself joins vertically
        // is dropped, leaving the other end's pillar.
        long eastVertical = neighbour(EAST, M_UP | M_DOWN);
        assertPillar(0, 2, EAST, M_EAST | M_WEST, eastVertical);
        assertPillar(2, 0, WEST, M_EAST | M_WEST, eastVertical);
        long westVertical = neighbour(WEST, M_DOWN);
        assertPillar(0, 0, WEST, M_EAST | M_WEST, westVertical);
        assertPillar(4, 2, EAST, M_EAST | M_WEST, westVertical);
        // A neighbour joining along the same east-west axis drops nothing.
        assertPillar(3, 3, NORTH, M_EAST | M_WEST, neighbour(EAST, M_EAST | M_WEST));
        // blockConnectionY: a north-south side whose neighbour joins east-west or
        // vertically is dropped.
        long northEastWest = neighbour(NORTH, M_EAST | M_WEST);
        assertPillar(0, 2, NORTH, M_NORTH | M_SOUTH, northEastWest);
        assertPillar(2, 0, SOUTH, M_NORTH | M_SOUTH, northEastWest);
        long southVertical = neighbour(SOUTH, M_UP);
        assertPillar(0, 0, SOUTH, M_NORTH | M_SOUTH, southVertical);
        assertPillar(4, 2, NORTH, M_NORTH | M_SOUTH, southVertical);
        // A neighbour joining north-south, the same axis, drops nothing.
        assertPillar(4, 2, NORTH, M_NORTH, neighbour(NORTH, M_NORTH | M_SOUTH));
        assertPillar(0, 0, SOUTH, M_NORTH, neighbour(NORTH, M_NORTH | M_SOUTH));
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

    @Test
    void proxySectionsAndResolution() {
        // A proxy section is the proxy key and nothing else beside ctm_version.
        assertTrue(ModCtmTexture.proxySection(Set.of("ctm_version", "proxy")));
        assertTrue(ModCtmTexture.proxySection(Set.of("proxy")));
        assertFalse(ModCtmTexture.proxySection(Set.of("proxy", "type")));
        assertFalse(ModCtmTexture.proxySection(Set.of("proxy", "layer")));
        assertFalse(ModCtmTexture.proxySection(Set.of("type")));
        assertNull(ModCtmTexture.supportedType("proxy", 0, Set.of()), "proxy is a key, not a type");

        var proxies = Map.of(
                "mekanism:blocks/side", "mekanism:blocks/ctm/side",
                "a:chain", "mekanism:blocks/side",
                "a:plain", "a:plain_target",
                "a:to_plain_section", "a:normal",
                "a:to_refused", "a:edges",
                "a:cycle1", "a:cycle2",
                "a:cycle2", "a:cycle1",
                "a:self", "a:self");
        var drawn = Set.of("mekanism:blocks/ctm/side");
        var known = Map.of("mekanism:blocks/ctm/side", true, "a:normal", true, "a:edges", false);

        // Drawn target, also through a chain: the alias reuses its tiles.
        assertEquals(new ModCtmTexture.ProxyResolution(
                        ModCtmTexture.ProxyOutcome.DRAWN, "mekanism:blocks/ctm/side"),
                ModCtmTexture.resolveProxy("mekanism:blocks/side", proxies, drawn, known));
        assertEquals(ModCtmTexture.ProxyOutcome.DRAWN,
                ModCtmTexture.resolveProxy("a:chain", proxies, drawn, known).outcome());
        // No ctm section, or a plain one: swap the sprite in.
        assertEquals(ModCtmTexture.ProxyOutcome.PLAIN,
                ModCtmTexture.resolveProxy("a:plain", proxies, drawn, known).outcome());
        assertEquals(ModCtmTexture.ProxyOutcome.PLAIN,
                ModCtmTexture.resolveProxy("a:to_plain_section", proxies, drawn, known).outcome());
        // A target left with the mod, and cycles, stay with the mod.
        assertEquals(ModCtmTexture.ProxyOutcome.REFUSED,
                ModCtmTexture.resolveProxy("a:to_refused", proxies, drawn, known).outcome());
        assertEquals(ModCtmTexture.ProxyOutcome.REFUSED,
                ModCtmTexture.resolveProxy("a:cycle1", proxies, drawn, known).outcome());
        assertEquals(ModCtmTexture.ProxyOutcome.REFUSED,
                ModCtmTexture.resolveProxy("a:self", proxies, drawn, known).outcome());

        // The swapped sprite is the proxy texture's one tile, on every face.
        var proxy = new ModCtmTexture(ModCtmTexture.Type.PROXY, "a:plain", 1, 1,
                List.of(TileRef.sprite("assets/a/textures/plain_target.png")));
        for (int face = 0; face < 6; face++) {
            assertEquals(0, proxy.gridTile(face, 3, 64, 3, 0L));
        }
        assertFalse(proxy.isJoined());
    }
}
