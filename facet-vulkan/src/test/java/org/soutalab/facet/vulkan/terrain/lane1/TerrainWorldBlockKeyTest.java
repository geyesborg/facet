package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * CS-7: the block-entity registry key covers the whole world. The 22-bit
 * x/z packing this replaces wrapped at 2,097,152 blocks, so block entities
 * that far apart (a routine distance on a travelled world) collided into
 * one entry - one of them vanished from the shadow gather, the other was
 * removed by the first's removal. The 26 / 12 / 26 layout matches
 * {@code BlockPos.toLong()} and covers the +-30,000,000 world border.
 */
class TerrainWorldBlockKeyTest {

    @Test
    void theOldWrapDistanceNoLongerCollides() {
        assertTrue(TerrainWorld.blockKey(0, 64, 0) != TerrainWorld.blockKey(2_097_152, 64, 0),
                "x = 2^21 wrapped onto x = 0 under the 22-bit packing");
        assertTrue(TerrainWorld.blockKey(0, 64, 0) != TerrainWorld.blockKey(0, 64, 2_097_152),
                "z = 2^21 wrapped onto z = 0 under the 22-bit packing");
        assertTrue(TerrainWorld.blockKey(0, 64, 0) != TerrainWorld.blockKey(-2_097_152, 64, 0),
                "x = -2^21 wrapped onto x = 0 under the 22-bit packing");
    }

    @Test
    void worldBorderCoordinatesAreAllDistinct() {
        Set<Long> keys = new HashSet<>();
        int[] extremes = {-30_000_000, -2_097_152, -1, 0, 1, 2_097_152, 30_000_000};
        int[] heights = {0, 255};
        for (int x : extremes) {
            for (int z : extremes) {
                for (int y : heights) {
                    assertTrue(keys.add(TerrainWorld.blockKey(x, y, z)),
                            "key collision at (" + x + ", " + y + ", " + z + ")");
                }
            }
        }
    }

    @Test
    void registryEntriesStayIndependentAcrossTheOldWrap() {
        TerrainWorld world = new TerrainWorld(null);
        world.putBlockEntity(0, 64, 0, 1);
        world.putBlockEntity(2_097_152, 64, 0, 2);
        assertEquals(2, world.blockEntityCount(),
                "the wrapped entry overwrote the first instead of registering beside it");
        assertTrue(world.removeBlockEntity(0, 64, 0));
        assertEquals(1, world.blockEntityCount());
        assertFalse(world.removeBlockEntity(0, 64, 0), "the first entry is already gone");
        assertTrue(world.removeBlockEntity(2_097_152, 64, 0),
                "the wrapped entry survives the first entry's removal");
        assertEquals(0, world.blockEntityCount());
    }
}
