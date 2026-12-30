package org.soutalab.facet.vulkan.terrain.lane1;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.junit.jupiter.api.Test;

/**
 * #1822 allocation seat: the draw stage's retained int buffers (per-layer
 * emission lists, packed command buffer, cached translucent packed copy) grew
 * exact-fit while every neighbouring cache/order/plan array doubled, so
 * streaming into denser terrain reallocated and copied them on every
 * increment. They now share one geometric capacity rule; contents, counts and
 * emission order are untouched, only retained capacity differs.
 */
class TerrainDrawStageGeometricGrowthContractTest {

    private static final String DRAW_STAGE =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/TerrainDrawStage.java";

    @Test
    void growthDoublesInsteadOfExactFit() {
        assertEquals(16, TerrainDrawStage.grownCapacity(0, 1), "floor matches neighbours");
        assertEquals(16, TerrainDrawStage.grownCapacity(0, 16));
        assertEquals(2048, TerrainDrawStage.grownCapacity(1024, 1048),
                "a small increment doubles, it does not exact-fit");
        assertEquals(8192, TerrainDrawStage.grownCapacity(4096, 4192));
    }

    @Test
    void capacityNeverShrinksAndHugeJumpsStayExact() {
        assertEquals(4096, TerrainDrawStage.grownCapacity(4096, 4096), "steady state keeps capacity");
        assertEquals(4096, TerrainDrawStage.grownCapacity(4096, 24), "smaller need never shrinks");
        assertEquals(100_000, TerrainDrawStage.grownCapacity(1024, 100_000),
                "one jump past double allocates exactly the needed size, no overshoot");
        assertEquals(Integer.MAX_VALUE - 8,
                TerrainDrawStage.grownCapacity(Integer.MAX_VALUE - 16, Integer.MAX_VALUE - 8),
                "doubling saturates instead of overflowing");
    }

    @Test
    void streamingIncrementsReallocateLogarithmically() {
        int capacity = 1024;
        int reallocations = 0;
        for (int needed = 1048; needed <= 4096; needed += 24) {
            int grown = TerrainDrawStage.grownCapacity(capacity, needed);
            if (grown != capacity) {
                reallocations++;
                capacity = grown;
            }
            assertTrue(capacity >= needed, "capacity always covers the need");
        }
        assertEquals(2, reallocations,
                "128 streaming increments reallocate twice, not 128 times exact-fit");
    }

    @Test
    void everyExactFitRouteUsesTheSharedRule() throws IOException {
        String source = read(DRAW_STAGE);
        assertTrue(source.contains("grownCapacity(\n                                cacheLayerEmission[0]"),
                "emission lists grow geometrically");
        assertTrue(source.contains("grownCapacity(packed.length, needed * 4)"),
                "translucent packed buffer grows geometrically");
        assertTrue(source.contains("grownCapacity(packed.length, (generalBase + cacheCount) * 4)"),
                "opaque packed buffer grows geometrically");
        assertTrue(source.contains("grownCapacity(sort.cachedPacked.length, wordsNeeded)"),
                "cached translucent packed copy grows geometrically");
        assertFalse(source.contains("Arrays.copyOf(packed, needed * 4)"),
                "no exact-fit packed growth remains");
        assertFalse(source.contains("new int[Math.max(wordsNeeded, 16)]"),
                "no exact-fit cached-packed growth remains");
        assertTrue(source.contains("if (packed.length < capacity * 16)"),
                "cache-capacity growth never shrinks a larger packed buffer");
        assertFalse(source.contains("\n                packed = new int[capacity * 16];"),
                "no unconditional packed reset remains");
    }

    private static String read(String repoRelative) throws IOException {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return Files.readString(direct).replace("\r\n", "\n");
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return Files.readString(fromModule).replace("\r\n", "\n");
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from "
                + Paths.get("").toAbsolutePath());
    }
}
