package org.soutalab.facet.forge.terrain;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.mcpatcher.McPatcherPackIndex;
import org.soutalab.facet.core.mcpatcher.McPatcherPackScanner;
import org.soutalab.facet.core.mcpatcher.PackResourceSource;
import org.soutalab.facet.core.mcpatcher.TileRef;

/**
 * The mesh-pool resolve path reuses one thread-confined query/rule-probe
 * scratch (arrays, FaceQuery view, Resolution and ModelQuadView) instead of
 * allocating per face, keeps the resolution semantics of the old path, and
 * keeps the crossed-squares cache allocation-free and thread-safe.
 */
class TerrainCtmResolveAllocationContractTest {
    private static final int STONE = 1;
    private static final int WOOL_WHITE = 2;
    private static final int CROSS = 3;
    private static final int SPRITE = 7;
    private static final int SOUTH = 3;
    private static final int UP = 1;
    private static final int MIDDLE = WorldSectionSnapshot.index(6, 6, 6);
    private static final int TOP_CROSS = WorldSectionSnapshot.index(6, 6, 6);

    /** One vertical diagonal plane of a vanilla cross model, block-local. */
    private static final float[] CROSS_QUAD = {
            0, 0, 0, 0, 1, 1, 1, 1, 1, 1, 0, 0};

    private static TerrainCtm ctm(Map<String, String> rules, TerrainCtm.StateProperties properties)
            throws IOException {
        var pack = new HashMap<String, byte[]>();
        rules.forEach((name, body) -> pack.put(
                "assets/minecraft/mcpatcher/ctm/" + name, body.getBytes(StandardCharsets.UTF_8)));
        McPatcherPackIndex index = McPatcherPackScanner.scan(PackResourceSource.ofMap(pack)).index();
        var tiles = new HashMap<TileRef, TerrainCtm.Tile>();
        for (int r = 0; r < index.ctmRules().size(); r++) {
            var rule = index.ctmRules().get(r);
            for (int slot = 0; slot < rule.tiles().size(); slot++) {
                tiles.putIfAbsent(rule.tiles().get(slot),
                        new TerrainCtm.Tile(100 + 10 * r + slot, slot));
            }
        }
        return new TerrainCtm(index,
                i -> i == SPRITE ? "minecraft:blocks/stone" : "minecraft:blocks/air",
                i -> switch (i) {
                    case STONE -> "minecraft:stone";
                    case WOOL_WHITE -> "minecraft:wool";
                    case CROSS -> "minecraft:tallgrass";
                    default -> "minecraft:air";
                },
                i -> 0, i -> null, tiles, Map.of(), Map.of(), ref -> null,
                TerrainCtm.ModSettings.DEFAULT, properties, Map.of());
    }

    private static WorldSectionSnapshot stoneSnapshot() {
        WorldSectionSnapshot snap = new WorldSectionSnapshot();
        snap.fill(0, 0, 0);
        snap.states()[MIDDLE] = STONE;
        return snap;
    }

    private static WorldSectionSnapshot woolSnapshot() {
        WorldSectionSnapshot snap = new WorldSectionSnapshot();
        snap.fill(0, 0, 0);
        snap.states()[MIDDLE] = WOOL_WHITE;
        return snap;
    }

    private static WorldSectionSnapshot crossSnapshot() {
        WorldSectionSnapshot snap = new WorldSectionSnapshot();
        snap.fill(0, 0, 0);
        // Cross column at local (5, 3..5, 5), air below it.
        for (int y = 3; y <= 5; y++) {
            snap.states()[WorldSectionSnapshot.index(6, y + 1, 6)] = CROSS;
        }
        return snap;
    }

    @Test
    void resolveReusesThreadScratchArraysAndQueryViewAcrossFaces() throws IOException {
        TerrainCtm ctm = ctm(Map.of("a.properties",
                "method=fixed\ntiles=0\nmatchBlocks=minecraft:stone\n"),
                TerrainCtm.StateProperties.NONE);
        TerrainCtm.FaceScratch scratch = ctm.resolveScratch();
        int[] pattern = scratch.pattern;
        int[] patternOpposite = scratch.patternOpposite;
        int[] linked = scratch.linked;
        BlockFaceData.ModelQuadView quad = scratch.quad;
        var resolution = scratch.resolution;
        assertFalse(scratch.inUse());

        TerrainCtm.Tile south = ctm.replacement(stoneSnapshot(), new FakeBlockData(),
                MIDDLE, SOUTH, SPRITE);
        assertEquals(new TerrainCtm.Tile(100, 0), south);
        assertSame(scratch, ctm.resolveScratch());
        assertSame(pattern, scratch.pattern);
        assertSame(patternOpposite, scratch.patternOpposite);
        assertSame(linked, scratch.linked);
        assertSame(quad, scratch.quad);
        assertSame(resolution, scratch.resolution);
        assertEquals(5, scratch.patternU());
        assertEquals(-5, scratch.patternV());
        assertEquals(-6, scratch.patternUOpposite());
        assertEquals(-5, scratch.patternVOpposite());
        assertEquals(5, scratch.linkedX());
        assertEquals(5, scratch.linkedY());
        assertEquals(5, scratch.linkedZ());
        assertFalse(scratch.inUse(), "references and the resolution are cleared after a call");

        TerrainCtm.Tile up = ctm.replacement(stoneSnapshot(), new FakeBlockData(),
                MIDDLE, UP, SPRITE);
        assertEquals(new TerrainCtm.Tile(100, 0), up);
        assertSame(pattern, scratch.pattern);
        assertSame(patternOpposite, scratch.patternOpposite);
        assertSame(linked, scratch.linked);
        assertSame(quad, scratch.quad);
        assertSame(resolution, scratch.resolution);
        assertEquals(5, scratch.patternU());
        assertEquals(5, scratch.patternV());
        assertEquals(5, scratch.patternUOpposite());
        assertEquals(-6, scratch.patternVOpposite());
        assertFalse(scratch.inUse());
    }

    @Test
    void propertyRestrictedRulesUseStatePropertiesThroughTheScratchLookup() throws IOException {
        AtomicReference<String> color = new AtomicReference<>("white");
        TerrainCtm ctm = ctm(Map.of("a.properties",
                "method=fixed\ntiles=0\nmatchBlocks=minecraft:wool:color=white\n"),
                (state, property) -> state == WOOL_WHITE && "color".equals(property)
                        ? color.get() : null);
        WorldSectionSnapshot snap = woolSnapshot();
        FakeBlockData data = new FakeBlockData();
        assertEquals(new TerrainCtm.Tile(100, 0),
                ctm.replacement(snap, data, MIDDLE, SOUTH, SPRITE));
        color.set("blue");
        assertNull(ctm.replacement(snap, data, MIDDLE, SOUTH, SPRITE));
        assertFalse(ctm.resolveScratch().inUse());
    }

    @Test
    void concurrentMeshWorkersKeepScratchAndCrossedCacheIsolated() throws Exception {
        TerrainCtm ctm = ctm(Map.of("a.properties",
                "method=fixed\ntiles=0\nmatchBlocks=minecraft:stone\n"),
                TerrainCtm.StateProperties.NONE);
        BlockFaceData data = new FakeBlockData();
        int threads = 4;
        int iterations = 80;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        Set<TerrainCtm.FaceScratch> scratches = ConcurrentHashMap.newKeySet();
        List<Future<?>> futures = new ArrayList<>();
        try {
            for (int t = 0; t < threads; t++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    WorldSectionSnapshot stone = stoneSnapshot();
                    WorldSectionSnapshot cross = crossSnapshot();
                    for (int k = 0; k < iterations; k++) {
                        assertEquals(new TerrainCtm.Tile(100, 0),
                                ctm.replacement(stone, data, MIDDLE, SOUTH, SPRITE));
                        assertArrayEquals(new int[]{5, 3, 5},
                                ctm.linkedCoords(cross, data, TOP_CROSS, CROSS, 5, 5, 5));
                        TerrainCtm.FaceScratch scratch = ctm.resolveScratch();
                        assertFalse(scratch.inUse());
                        scratches.add(scratch);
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
        assertEquals(threads, scratches.size(),
                "each mesh thread owns a distinct reusable scratch");
    }

    private static final class FakeBlockData implements BlockFaceData {
        @Override public boolean isAir(int state) { return state == 0; }
        @Override public boolean isFullCube(int state) { return state != 0 && state != CROSS; }
        @Override public boolean occludes(int state, int dir) { return state != 0 && state != CROSS; }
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
        @Override public int generalQuadCount(int state) { return state == CROSS ? 1 : 0; }
        @Override public void readGeneralQuad(int state, int quadIndex, ModelQuadView out) {
            System.arraycopy(CROSS_QUAD, 0, out.positions, 0, CROSS_QUAD.length);
            out.cullFace = -1;
        }
    }
}
