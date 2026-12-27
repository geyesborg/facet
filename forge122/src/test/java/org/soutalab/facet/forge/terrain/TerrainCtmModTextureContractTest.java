package org.soutalab.facet.forge.terrain;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import net.minecraft.util.math.MathHelper;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.mcpatcher.CtmNeighbourhood;
import org.soutalab.facet.core.mcpatcher.CtmResolver;
import org.soutalab.facet.core.mcpatcher.McPatcherPackIndex;
import org.soutalab.facet.core.mcpatcher.ModCtmTexture;
import org.soutalab.facet.core.mcpatcher.TileRef;

/**
 * The mesher's half of the CTM mod textures Facet draws itself: the face's
 * original sprite index finds the texture directly, a {@code ctm} texture
 * joins equal neighbouring states in the face plane (not through a covered
 * neighbour), and a grid texture picks the cell the mod would for the
 * block's world position. The CTM mod's own settings apply as it applies them:
 * {@code disableCTM} draws a joined texture plain but keeps grids, and
 * {@code connectInsideCTM} joins through a covered neighbour. Runs the
 * production {@link TerrainCtm#replacement}.
 */
class TerrainCtmModTextureContractTest {
    private static final int CHISEL = 1;
    private static final int STONE = 2;
    private static final int JOINED_SPRITE = 7;
    private static final int PATTERN_SPRITE = 8;
    private static final int RANDOM_SPRITE = 9;
    private static final int ALTERNATE_SPRITE = 10;
    /** A plain sprite that a CTM model's override joins on one state only. */
    private static final int OVERRIDE_SPRITE = 11;
    private static final int ELDRITCH_SPRITE = 13;
    private static final String JOINED_PAIR = "chisel:blocks/base|chisel:blocks/base-ctm";
    private static final int SOUTH = 3;

    private static class FakeData implements BlockFaceData {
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

    private static TerrainCtm ctm() {
        return ctm(false, false);
    }

    private static TerrainCtm ctm(boolean disabled, boolean connectInside) {
        return ctm(disabled, connectInside, new ArrayList<>());
    }

    private static TerrainCtm ctm(boolean disabled, boolean connectInside, List<TileRef> numbered) {
        var tiles = new HashMap<TileRef, TerrainCtm.Tile>();
        var composed = new ArrayList<TileRef>();
        for (int slot = 0; slot < CtmNeighbourhood.distinctTiles(); slot++) {
            var ref = TileRef.sprite("assets/facet/ctm_generated/mod0/" + slot + ".png");
            composed.add(ref);
            tiles.put(ref, new TerrainCtm.Tile(100 + slot, slot));
        }
        var joined = new ModCtmTexture(ModCtmTexture.Type.CTM, "chisel:blocks/factory/dots", 1, 1, List.of());
        var rule = joined.rule(composed);
        var insideRule = joined.rule(composed, true);
        var cells = new ArrayList<TileRef>();
        for (int cell = 0; cell < 4; cell++) {
            var ref = TileRef.sprite("assets/facet/ctm_mod/mod1/" + cell + ".png");
            cells.add(ref);
            tiles.put(ref, new TerrainCtm.Tile(200 + cell, 60 + cell));
        }
        var pattern = new ModCtmTexture(ModCtmTexture.Type.PATTERN, "chisel:blocks/p", 2, 2, cells);
        var random = new ModCtmTexture(ModCtmTexture.Type.RANDOM, "chisel:blocks/r", 2, 2, cells);
        var alternate = new ModCtmTexture(ModCtmTexture.Type.ALTERNATE, "chisel:blocks/a", 2, 2, cells);
        var eldritchBase = TileRef.sprite("assets/facet/ctm_mod/eldritch/base.png");
        tiles.put(eldritchBase, new TerrainCtm.Tile(400, 0));
        var eldritch = new ModCtmTexture(ModCtmTexture.Type.ELDRITCH, "chisel:blocks/temple", 1, 1,
                List.of(eldritchBase));
        var mods = Map.of(
                JOINED_SPRITE, new TerrainCtm.ModTexture(joined, composed,
                        new CtmResolver(new McPatcherPackIndex(List.of(rule), List.of(), List.of())),
                        new CtmResolver(new McPatcherPackIndex(List.of(insideRule), List.of(), List.of()))),
                PATTERN_SPRITE, new TerrainCtm.ModTexture(pattern, cells, null, null),
                RANDOM_SPRITE, new TerrainCtm.ModTexture(random, cells, null, null),
                ALTERNATE_SPRITE, new TerrainCtm.ModTexture(alternate, cells, null, null),
                ELDRITCH_SPRITE, new TerrainCtm.ModTexture(eldritch, List.of(eldritchBase), null, null));
        var settings = new TerrainCtm.ModSettings() {
            @Override
            public boolean disabled() {
                return disabled;
            }

            @Override
            public boolean connectInside() {
                return connectInside;
            }
        };
        return new TerrainCtm(new McPatcherPackIndex(List.of(), List.of(), List.of()),
                i -> i == JOINED_SPRITE || i == OVERRIDE_SPRITE ? "chisel:blocks/factory/dots" : "minecraft:blocks/stone",
                i -> i == CHISEL ? "chisel:factory" : "minecraft:stone",
                i -> 0, i -> null, Map.of(), mods, Map.of(JOINED_PAIR, mods.get(JOINED_SPRITE)), ref -> {
                    numbered.add(ref);
                    return tiles.get(ref);
                }, settings);
    }

    /** A row of three CHISEL blocks along x at local (4..6, 5, 5); section (0, 0, 0). */
    private static WorldSectionSnapshot row() {
        WorldSectionSnapshot snap = new WorldSectionSnapshot();
        snap.fill(0, 0, 0);
        for (int x = 4; x <= 6; x++) {
            snap.states()[WorldSectionSnapshot.index(x + 1, 6, 6)] = CHISEL;
        }
        return snap;
    }

    @Test
    void aJoinedTextureJoinsTheEqualStatesBesideIt() {
        WorldSectionSnapshot snap = row();
        int middle = WorldSectionSnapshot.index(6, 6, 6);
        int eastAndWest = (1 << 2) | (1 << 6);
        assertEquals(new TerrainCtm.Tile(100 + CtmNeighbourhood.tileIndex47(eastAndWest),
                        CtmNeighbourhood.tileIndex47(eastAndWest)),
                ctm().replacement(snap, new FakeData(), middle, SOUTH, JOINED_SPRITE));
    }

    @Test
    void aJoinedTextureDoesNotJoinADifferentStateOrACoveredNeighbour() {
        WorldSectionSnapshot snap = row();
        int middle = WorldSectionSnapshot.index(6, 6, 6);
        // West neighbour becomes another block; the east neighbour's south face is covered.
        snap.states()[WorldSectionSnapshot.index(5, 6, 6)] = STONE;
        snap.states()[WorldSectionSnapshot.index(7, 6, 7)] = CHISEL;
        assertEquals(new TerrainCtm.Tile(100 + CtmNeighbourhood.tileIndex47(0), CtmNeighbourhood.tileIndex47(0)),
                ctm().replacement(snap, new FakeData(), middle, SOUTH, JOINED_SPRITE));
    }

    @Test
    void aPatternPicksTheCellOfTheBlocksWorldPosition() {
        WorldSectionSnapshot snap = row();
        // World (5, 5, 5), south face of a 2x2 pattern: column 5 mod 2 = 1, row -5 mod 2 = 1.
        assertEquals(new TerrainCtm.Tile(203, 63),
                ctm().replacement(snap, new FakeData(), WorldSectionSnapshot.index(6, 6, 6), SOUTH, PATTERN_SPRITE));
    }

    @Test
    void aRandomTextureSeedsTheModsRandomWithThePositionRandom() {
        WorldSectionSnapshot snap = row();
        Random random = new Random(MathHelper.getCoordinateRandom(5, 5, 5) + SOUTH);
        random.nextBoolean();
        int column = random.nextInt(2);
        int row = random.nextInt(2);
        int cell = row * 2 + column;
        assertEquals(new TerrainCtm.Tile(200 + cell, 60 + cell),
                ctm().replacement(snap, new FakeData(), WorldSectionSnapshot.index(6, 6, 6), SOUTH, RANDOM_SPRITE));
    }

    @Test
    void anAlternateTexturePicksChiselsQuarterForTheBlock() {
        int cell = ModCtmTexture.alternateTile(MathHelper.getCoordinateRandom(5, 5, 5), 5, 5, 5);
        for (int dir = 0; dir < 6; dir++) {
            assertEquals(new TerrainCtm.Tile(200 + cell, 60 + cell),
                    ctm().replacement(row(), new FakeData(), WorldSectionSnapshot.index(6, 6, 6), dir, ALTERNATE_SPRITE));
        }
    }

    @Test
    void randomTextureLayoutsStayFreshAcrossFacesAndRepeatedInterleavedAsks() {
        WorldSectionSnapshot snap = row();
        FakeData data = new FakeData();
        TerrainCtm ctm = ctm();
        int middle = WorldSectionSnapshot.index(6, 6, 6);
        int[] dirs = {5, 0, 3, 1, 2, 4};
        for (int round = 0; round < 3; round++) {
            for (int dir : dirs) {
                Random random = new Random(MathHelper.getCoordinateRandom(5, 5, 5) + dir);
                random.nextBoolean();
                int column = random.nextInt(2);
                int row = random.nextInt(2);
                int cell = row * 2 + column;
                assertEquals(new TerrainCtm.Tile(200 + cell, 60 + cell),
                        ctm.replacement(snap, data, middle, dir, RANDOM_SPRITE),
                        "round " + round + " dir " + dir);
                int alternate = ModCtmTexture.alternateTile(
                        MathHelper.getCoordinateRandom(5, 5, 5), 5, 5, 5);
                assertEquals(new TerrainCtm.Tile(200 + alternate, 60 + alternate),
                        ctm.replacement(snap, data, middle, dir, ALTERNATE_SPRITE));
                int pattern = ModCtmTexture.patternTile(dir, 5, 5, 5, 2, 2);
                assertEquals(new TerrainCtm.Tile(200 + pattern, 60 + pattern),
                        ctm.replacement(snap, data, middle, dir, PATTERN_SPRITE));
            }
        }
    }

    @Test
    void disableCtmDrawsAJoinedTexturePlainButKeepsGrids() {
        WorldSectionSnapshot snap = row();
        int middle = WorldSectionSnapshot.index(6, 6, 6);
        assertNull(ctm(true, false).replacement(snap, new FakeData(), middle, SOUTH, JOINED_SPRITE));
        assertEquals(new TerrainCtm.Tile(203, 63),
                ctm(true, false).replacement(snap, new FakeData(), middle, SOUTH, PATTERN_SPRITE));
    }

    @Test
    void connectInsideCtmJoinsThroughACoveredNeighbour() {
        WorldSectionSnapshot snap = row();
        int middle = WorldSectionSnapshot.index(6, 6, 6);
        snap.states()[WorldSectionSnapshot.index(5, 6, 6)] = STONE;
        snap.states()[WorldSectionSnapshot.index(7, 6, 7)] = CHISEL;
        int east = 1 << 2;
        assertEquals(new TerrainCtm.Tile(100 + CtmNeighbourhood.tileIndex47(east), CtmNeighbourhood.tileIndex47(east)),
                ctm(false, true).replacement(snap, new FakeData(), middle, SOUTH, JOINED_SPRITE));
    }

    @Test
    void preparingAStateNumbersOnlyTheTilesOfTheTexturesItShows() {
        var numbered = new ArrayList<TileRef>();
        TerrainCtm ctm = ctm(false, false, numbered);
        ctm.prepareModTiles(3);
        assertEquals(List.of(), numbered, "a plain sprite numbers nothing");
        ctm.prepareModTiles(PATTERN_SPRITE);
        assertEquals(4, numbered.size(), "the pattern's four cells");
        ctm.prepareModTiles(JOINED_SPRITE);
        assertEquals(4 + CtmNeighbourhood.distinctTiles(), numbered.size(), "and the joined texture's tiles");
    }

    @Test
    void anOverrideJoinsOnlyTheStateItIsBoundTo() {
        WorldSectionSnapshot snap = row();
        int middle = WorldSectionSnapshot.index(6, 6, 6);
        TerrainCtm ctm = ctm();
        assertNull(ctm.replacement(snap, new FakeData(), middle, SOUTH, OVERRIDE_SPRITE), "unbound: plain");
        assertEquals(false, ctm.bindStatePair(CHISEL, OVERRIDE_SPRITE, "unknown|pair"));
        ctm.bindStatePairs(CHISEL, OVERRIDE_SPRITE, Map.of("minecraft:blocks/stone", JOINED_PAIR));
        assertNull(ctm.replacement(snap, new FakeData(), middle, SOUTH, OVERRIDE_SPRITE), "another sprite's pair");
        ctm.bindStatePairs(CHISEL, OVERRIDE_SPRITE, Map.of("chisel:blocks/factory/dots", JOINED_PAIR));
        int eastAndWest = (1 << 2) | (1 << 6);
        assertEquals(new TerrainCtm.Tile(100 + CtmNeighbourhood.tileIndex47(eastAndWest),
                        CtmNeighbourhood.tileIndex47(eastAndWest)),
                ctm.replacement(snap, new FakeData(), middle, SOUTH, OVERRIDE_SPRITE));
        snap.states()[middle] = STONE;
        assertNull(ctm.replacement(snap, new FakeData(), middle, SOUTH, OVERRIDE_SPRITE), "another state: plain");
    }

    @Test
    void stateBoundPairsKeyLargeStatesAndSpritesIndependentlyAndRebindingWins() {
        var tiles = new HashMap<TileRef, TerrainCtm.Tile>();
        var pairs = new HashMap<String, TerrainCtm.ModTexture>();
        for (int i = 0; i < 3; i++) {
            var ref = TileRef.sprite("assets/facet/ctm_mod/statepair/" + i + ".png");
            tiles.put(ref, new TerrainCtm.Tile(600 + i, i));
            var texture = new ModCtmTexture(ModCtmTexture.Type.PATTERN,
                    "chisel:blocks/statepair" + i, 1, 1, List.of(ref));
            pairs.put("statepair:" + i, new TerrainCtm.ModTexture(texture, List.of(ref), null, null));
        }
        TerrainCtm ctm = stateModCtm(pairs, tiles);
        var data = new FakeData();
        WorldSectionSnapshot snap = new WorldSectionSnapshot();
        snap.fill(0, 0, 0);
        int middle = WorldSectionSnapshot.index(6, 6, 6);
        int sprite = 50_001;
        int otherSprite = 50_002;
        int state = 0x123456;
        int otherState = 0x7FFF_FEDC;

        snap.states()[middle] = state;
        assertNull(ctm.replacement(snap, data, middle, SOUTH, sprite));
        assertTrue(ctm.bindStatePair(state, sprite, "statepair:0"));
        assertEquals(new TerrainCtm.Tile(600, 0), ctm.replacement(snap, data, middle, SOUTH, sprite));
        assertNull(ctm.replacement(snap, data, middle, SOUTH, otherSprite),
                "the sprite is part of the key");

        assertTrue(ctm.bindStatePair(state, otherSprite, "statepair:1"));
        assertEquals(new TerrainCtm.Tile(601, 1), ctm.replacement(snap, data, middle, SOUTH, otherSprite));

        snap.states()[middle] = otherState;
        assertNull(ctm.replacement(snap, data, middle, SOUTH, sprite),
                "another state does not see the binding");
        assertTrue(ctm.bindStatePair(otherState, sprite, "statepair:2"));
        assertEquals(new TerrainCtm.Tile(602, 2), ctm.replacement(snap, data, middle, SOUTH, sprite));

        int negativeState = -0x123456;
        snap.states()[middle] = negativeState;
        assertNull(ctm.replacement(snap, data, middle, SOUTH, sprite),
                "negative state unbound");
        assertTrue(ctm.bindStatePair(negativeState, sprite, "statepair:0"));
        assertEquals(new TerrainCtm.Tile(600, 0), ctm.replacement(snap, data, middle, SOUTH, sprite));
        assertNull(ctm.replacement(snap, data, middle, SOUTH, otherSprite),
                "negative state keys another sprite apart too");

        // Rebind an existing (state, sprite) pair: the latest binding wins.
        assertTrue(ctm.bindStatePair(state, sprite, "statepair:1"));
        snap.states()[middle] = state;
        assertEquals(new TerrainCtm.Tile(601, 1), ctm.replacement(snap, data, middle, SOUTH, sprite));

        int[] states = new int[64];
        for (int i = 0; i < states.length; i++) {
            states[i] = 0x1000_0000 + i * 7919;
            assertTrue(ctm.bindStatePair(states[i], sprite, "statepair:" + (i % 2)));
        }
        for (int i = 0; i < states.length; i++) {
            snap.states()[middle] = states[i];
            int pair = i % 2;
            assertEquals(new TerrainCtm.Tile(600 + pair, pair),
                    ctm.replacement(snap, data, middle, SOUTH, sprite), "state " + states[i]);
        }
    }

    @Test
    void stateModBindingsPublishSafelyToConcurrentMeshReaders() throws Exception {
        var ref = TileRef.sprite("assets/facet/ctm_mod/stateconcurrent/0.png");
        var tiles = new HashMap<TileRef, TerrainCtm.Tile>();
        tiles.put(ref, new TerrainCtm.Tile(700, 0));
        var texture = new ModCtmTexture(ModCtmTexture.Type.PATTERN,
                "chisel:blocks/stateconcurrent", 1, 1, List.of(ref));
        var pairs = Map.of("stateconcurrent", new TerrainCtm.ModTexture(texture, List.of(ref), null, null));
        TerrainCtm ctm = stateModCtm(pairs, tiles);
        TerrainCtm.Tile bound = new TerrainCtm.Tile(700, 0);
        int writers = 4;
        int readers = 4;
        int states = 128;
        int sprite = 60_001;
        int stateBase = 0x2000_0000;
        int unboundState = 0x3000_0000;
        int middle = WorldSectionSnapshot.index(6, 6, 6);
        ExecutorService pool = Executors.newFixedThreadPool(writers + readers);
        CountDownLatch ready = new CountDownLatch(writers + readers);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch readersRunning = new CountDownLatch(readers);
        CountDownLatch writersDone = new CountDownLatch(writers);
        List<Future<?>> futures = new ArrayList<>();
        try {
            for (int t = 0; t < writers; t++) {
                int offset = t;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    try {
                        assertTrue(readersRunning.await(10, TimeUnit.SECONDS), "readers started");
                        for (int i = offset; i < states; i += writers) {
                            assertTrue(ctm.bindStatePair(stateBase + i, sprite, "stateconcurrent"));
                        }
                    } finally {
                        writersDone.countDown();
                    }
                    return null;
                }));
            }
            for (int t = 0; t < readers; t++) {
                int offset = t;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    WorldSectionSnapshot snap = new WorldSectionSnapshot();
                    snap.fill(0, 0, 0);
                    FakeData data = new FakeData();
                    boolean signalled = false;
                    while (writersDone.getCount() != 0 && !Thread.currentThread().isInterrupted()) {
                        for (int i = offset; i < states; i += readers) {
                            snap.states()[middle] = stateBase + i;
                            TerrainCtm.Tile tile = ctm.replacement(snap, data, middle, SOUTH, sprite);
                            assertTrue(tile == null || tile.equals(bound),
                                    "state " + i + " published " + tile);
                        }
                        snap.states()[middle] = unboundState;
                        assertNull(ctm.replacement(snap, data, middle, SOUTH, sprite),
                                "unbound state stayed plain");
                        if (!signalled) {
                            signalled = true;
                            readersRunning.countDown();
                        }
                    }
                    assertTrue(writersDone.await(10, TimeUnit.SECONDS), "writers finished");
                    assertFalse(Thread.currentThread().isInterrupted(), "reader interrupted");
                    for (int i = 0; i < states; i++) {
                        snap.states()[middle] = stateBase + i;
                        assertEquals(bound, ctm.replacement(snap, data, middle, SOUTH, sprite),
                                "state " + i);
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
            pool.awaitTermination(10, TimeUnit.SECONDS);
        }
        WorldSectionSnapshot snap = new WorldSectionSnapshot();
        snap.fill(0, 0, 0);
        for (int i = 0; i < states; i++) {
            snap.states()[middle] = stateBase + i;
            assertEquals(bound, ctm.replacement(snap, new FakeData(), middle, SOUTH, sprite),
                    "state " + i);
        }
    }

    private static TerrainCtm stateModCtm(Map<String, TerrainCtm.ModTexture> pairs,
                                          Map<TileRef, TerrainCtm.Tile> tiles) {
        return new TerrainCtm(new McPatcherPackIndex(List.of(), List.of(), List.of()),
                i -> null, i -> "minecraft:stone", i -> 0, i -> null, tiles, Map.of(), pairs,
                tiles::get, TerrainCtm.ModSettings.DEFAULT);
    }

    @Test
    void aStateTheCtmModDrawsKeepsTheModsTiles() {
        // A state left on the dynamic route is drawn from the CTM mod's own quads; its faces
        // that show the plain sprite are tiles the mod chose, so Facet must not retile them.
        BlockFaceData dynamic = new FakeData() {
            @Override public boolean isDynamicModel(int state) { return state == CHISEL; }
        };
        WorldSectionSnapshot snap = row();
        int middle = WorldSectionSnapshot.index(6, 6, 6);
        for (int sprite : new int[]{JOINED_SPRITE, PATTERN_SPRITE, RANDOM_SPRITE, ALTERNATE_SPRITE}) {
            assertNull(ctm().replacement(snap, dynamic, middle, SOUTH, sprite), "sprite " + sprite);
        }
    }

    @Test
    void anEdgesTextureComposesLikeAJoinedOneAndDrawsItsObscuredTileWhenCovered() {
        int edgesSprite = 12;
        var tiles = new HashMap<TileRef, TerrainCtm.Tile>();
        var composed = new ArrayList<TileRef>();
        for (int slot = 0; slot < CtmNeighbourhood.distinctTiles(); slot++) {
            var ref = TileRef.sprite("assets/facet/ctm_generated/edges/" + slot + ".png");
            composed.add(ref);
            tiles.put(ref, new TerrainCtm.Tile(300 + slot, slot));
        }
        var obscured = TileRef.sprite("assets/facet/ctm_mod/edges/obscured.png");
        composed.add(obscured);
        tiles.put(obscured, new TerrainCtm.Tile(399, 47));
        var edges = new ModCtmTexture(ModCtmTexture.Type.EDGES, "chisel:blocks/edges", 1, 1, composed);
        var rule = edges.rule(composed);
        var insideRule = edges.rule(composed, true);
        var mods = Map.of(edgesSprite, new TerrainCtm.ModTexture(edges, composed,
                new CtmResolver(new McPatcherPackIndex(List.of(rule), List.of(), List.of())),
                new CtmResolver(new McPatcherPackIndex(List.of(insideRule), List.of(), List.of()))));
        var ctm = new TerrainCtm(new McPatcherPackIndex(List.of(), List.of(), List.of()),
                i -> i == edgesSprite ? "chisel:blocks/edges" : "minecraft:blocks/stone",
                i -> i == CHISEL ? "chisel:factory" : "minecraft:stone",
                i -> 0, i -> null, Map.of(), mods, Map.of(), tiles::get,
                TerrainCtm.ModSettings.DEFAULT);
        WorldSectionSnapshot snap = row();
        int middle = WorldSectionSnapshot.index(6, 6, 6);
        // No facing neighbour: the composed tile for the face's mask (the row
        // joins east and west, as for a joined texture).
        int eastAndWest = (1 << 2) | (1 << 6);
        assertEquals(new TerrainCtm.Tile(300 + CtmNeighbourhood.tileIndex47(eastAndWest),
                        CtmNeighbourhood.tileIndex47(eastAndWest)),
                ctm.replacement(snap, new FakeData(), middle, SOUTH, edgesSprite));
        // A joining block in front of the face: fully obscured, third sprite whole.
        snap.states()[WorldSectionSnapshot.index(6, 6, 7)] = CHISEL;
        assertEquals(new TerrainCtm.Tile(399, 47),
                ctm.replacement(snap, new FakeData(), middle, SOUTH, edgesSprite));
    }

    @Test
    void anEldritchFaceDrawsItsBaseTileAndReportsTheWarpOfItsWrappedPosition() {
        WorldSectionSnapshot snap = row();
        int middle = WorldSectionSnapshot.index(6, 6, 6);
        // The face still draws the base sprite whole (the warp's subdivision
        // seat is #2114 part 3, not yet landed); the accessor only reports it.
        assertEquals(new TerrainCtm.Tile(400, 0),
                ctm().replacement(snap, new FakeData(), middle, SOUTH, ELDRITCH_SPRITE));
        // World (5, 5, 5) wraps to itself; the seed is the wrapped position
        // random, never gridTile's unwrapped coordinate random.
        long seed = MathHelper.getPositionRandom(new net.minecraft.util.math.BlockPos(5, 5, 5));
        float[] expected = new float[2];
        float[] warp = new float[2];
        for (int dir = 0; dir < 6; dir++) {
            ModCtmTexture.eldritchCentreOffset(seed, dir, expected);
            assertTrue(ctm().eldritchWarp(snap, new FakeData(), middle, dir, ELDRITCH_SPRITE, warp),
                    "dir " + dir);
            assertArrayEquals(expected, warp, 0.0f, "dir " + dir);
        }
    }

    @Test
    void theEldritchWarpRepeatsEveryEightBlocks() {
        int middle = WorldSectionSnapshot.index(6, 6, 6);
        float[] base = new float[2];
        float[] actual = new float[2];
        assertTrue(ctm().eldritchWarp(row(), new FakeData(), middle, SOUTH, ELDRITCH_SPRITE, base));
        // The same local cell one section over on x, and one section up:
        // world positions differing by 8 (here 16) on an axis wrap to the
        // same seed, so the warp is identical.
        WorldSectionSnapshot east = new WorldSectionSnapshot();
        east.fill(1, 0, 0);
        east.states()[middle] = CHISEL;
        assertTrue(ctm().eldritchWarp(east, new FakeData(), middle, SOUTH, ELDRITCH_SPRITE, actual));
        assertArrayEquals(base, actual, 0.0f);
        WorldSectionSnapshot up = new WorldSectionSnapshot();
        up.fill(0, 1, 0);
        up.states()[middle] = CHISEL;
        assertTrue(ctm().eldritchWarp(up, new FakeData(), middle, SOUTH, ELDRITCH_SPRITE, actual));
        assertArrayEquals(base, actual, 0.0f);
        // A different in-cube position is a different seed: (6, 5, 5) wraps
        // differently from (5, 5, 5), and the accessor follows the seed of
        // the cell it is asked about.
        WorldSectionSnapshot shifted = row();
        int other = WorldSectionSnapshot.index(7, 6, 6);
        long otherSeed = MathHelper.getPositionRandom(new net.minecraft.util.math.BlockPos(6, 5, 5));
        float[] expected = new float[2];
        ModCtmTexture.eldritchCentreOffset(otherSeed, SOUTH, expected);
        assertTrue(ctm().eldritchWarp(shifted, new FakeData(), other, SOUTH, ELDRITCH_SPRITE, actual));
        assertArrayEquals(expected, actual, 0.0f);
    }

    @Test
    void onlyEldritchFacesReportAWarp() {
        WorldSectionSnapshot snap = row();
        int middle = WorldSectionSnapshot.index(6, 6, 6);
        float[] out = new float[2];
        assertFalse(ctm().eldritchWarp(snap, new FakeData(), middle, SOUTH, JOINED_SPRITE, out));
        assertFalse(ctm().eldritchWarp(snap, new FakeData(), middle, SOUTH, PATTERN_SPRITE, out));
        assertFalse(ctm().eldritchWarp(snap, new FakeData(), middle, SOUTH, 3, out), "no mod texture");
        assertFalse(ctm().eldritchWarp(snap, new FakeData(), middle, -1, ELDRITCH_SPRITE, out));
        assertFalse(ctm().eldritchWarp(snap, new FakeData(), middle, 6, ELDRITCH_SPRITE, out));
        BlockFaceData dynamic = new FakeData() {
            @Override public boolean isDynamicModel(int state) { return state == CHISEL; }
        };
        assertFalse(ctm().eldritchWarp(snap, dynamic, middle, SOUTH, ELDRITCH_SPRITE, out),
                "a state the CTM mod draws itself keeps the mod's own warp");
    }

    @Test
    void aSpriteWithoutAModTextureIsLeftAlone() {
        assertNull(ctm().replacement(row(), new FakeData(), WorldSectionSnapshot.index(6, 6, 6), SOUTH, 3));
    }

    @Test
    void proxySectionsNameOneTargetAndNothingElse() {
        var parse = new com.google.gson.JsonParser();
        assertEquals("mekanism:blocks/ctm/thermal_evaporation_block",
                CtmAtlas.proxyTarget(parse.parse(
                        "{\"ctm\":{\"ctm_version\":1,\"proxy\":\"mekanism:blocks/ctm/thermal_evaporation_block\"}}")
                        .getAsJsonObject()));
        // Anything beside ctm_version, or a non-string target, is not a proxy
        // section Facet draws: the sprite stays with the CTM mod.
        assertNull(CtmAtlas.proxyTarget(parse.parse(
                "{\"ctm\":{\"proxy\":\"a:b\",\"type\":\"ctm\"}}").getAsJsonObject()));
        assertNull(CtmAtlas.proxyTarget(parse.parse(
                "{\"ctm\":{\"proxy\":\"a:b\",\"layer\":\"CUTOUT\"}}").getAsJsonObject()));
        assertNull(CtmAtlas.proxyTarget(parse.parse(
                "{\"ctm\":{\"proxy\":7}}").getAsJsonObject()));
    }

    @Test
    void aProxyTextureDrawsItsSwappedTile() {
        var ref = TileRef.sprite("assets/mekanism/textures/blocks/ctm/side.png");
        var texture = new ModCtmTexture(ModCtmTexture.Type.PROXY,
                "mekanism:blocks/side", 1, 1, List.of(ref));
        var mods = Map.of(JOINED_SPRITE, new TerrainCtm.ModTexture(texture, List.of(ref), null, null));
        var ctm = new TerrainCtm(new McPatcherPackIndex(List.of(), List.of(), List.of()),
                i -> "mekanism:blocks/side", i -> "mekanism:thermal_evaporation",
                i -> 0, i -> null, Map.of(), mods, Map.of(),
                tile -> new TerrainCtm.Tile(500, 0), TerrainCtm.ModSettings.DEFAULT);
        assertEquals(new TerrainCtm.Tile(500, 0),
                ctm.replacement(row(), new FakeData(), WorldSectionSnapshot.index(6, 6, 6),
                        SOUTH, JOINED_SPRITE));
    }
}
