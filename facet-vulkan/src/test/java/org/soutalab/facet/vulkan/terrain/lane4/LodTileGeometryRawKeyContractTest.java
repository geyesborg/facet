package org.soutalab.facet.vulkan.terrain.lane4;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The tile key is the tile's identity in every resident/queued/dirty
 * table: 3 bits of level over two signed 28-bit tile coordinates. A
 * value the fields cannot hold must be refused where the key is
 * minted, never masked onto a different tile's key.
 */
class LodTileGeometryRawKeyContractTest {

    private static final int MIN_TILE = -(1 << 27);
    private static final int MAX_TILE = (1 << 27) - 1;

    private static LodTileGeometryRaw raw(int lodLevel, int tileX, int tileZ) {
        return new LodTileGeometryRaw(lodLevel, tileX, tileZ, 0, 0, 0, 0,
                new int[0], 0, new int[0], 0, 0, 0);
    }

    @Test
    void inRangeKeysAreUnchangedAndDistinct() {
        // Producer shapes: levels 1..3, small signed tile coordinates.
        assertEquals((1L << 56) | ((5L & 0xFFFFFFFL) << 28) | (-3L & 0xFFFFFFFL),
                LodTileGeometryRaw.tileKey(1, 5, -3));
        assertEquals(LodTileGeometryRaw.tileKey(3, -12, 40), raw(3, -12, 40).key());
        // The full documented level range and both signed 28-bit edges
        // stay keyable, and neighbouring tiles never share a key.
        assertNotEquals(LodTileGeometryRaw.tileKey(0, MIN_TILE, MAX_TILE),
                LodTileGeometryRaw.tileKey(7, MIN_TILE, MAX_TILE));
        assertNotEquals(LodTileGeometryRaw.tileKey(1, MAX_TILE, 0),
                LodTileGeometryRaw.tileKey(1, MIN_TILE, 0));
        assertNotEquals(LodTileGeometryRaw.tileKey(1, 0, MAX_TILE),
                LodTileGeometryRaw.tileKey(1, 0, MIN_TILE));
        assertEquals(LodTileGeometryRaw.tileKey(7, MAX_TILE, MIN_TILE),
                raw(7, MAX_TILE, MIN_TILE).key());
    }

    @Test
    void levelOutsideThreeBitsIsRefusedInsteadOfAliasing() {
        // 8 masked to level 0 and -1 masked to level 7 before this guard.
        assertThrows(IllegalArgumentException.class,
                () -> LodTileGeometryRaw.tileKey(8, 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> LodTileGeometryRaw.tileKey(-1, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> raw(8, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> raw(-1, 0, 0));
    }

    @Test
    void tileXOutsideSigned28BitsIsRefusedInsteadOfAliasing() {
        // MAX_TILE + 1 masked onto MIN_TILE's key before this guard.
        assertThrows(IllegalArgumentException.class,
                () -> LodTileGeometryRaw.tileKey(1, MAX_TILE + 1, 0));
        assertThrows(IllegalArgumentException.class,
                () -> LodTileGeometryRaw.tileKey(1, MIN_TILE - 1, 0));
        assertThrows(IllegalArgumentException.class, () -> raw(1, MAX_TILE + 1, 0));
        assertThrows(IllegalArgumentException.class, () -> raw(1, MIN_TILE - 1, 0));
    }

    @Test
    void tileZOutsideSigned28BitsIsRefusedInsteadOfAliasing() {
        assertThrows(IllegalArgumentException.class,
                () -> LodTileGeometryRaw.tileKey(1, 0, MAX_TILE + 1));
        assertThrows(IllegalArgumentException.class,
                () -> LodTileGeometryRaw.tileKey(1, 0, MIN_TILE - 1));
        assertThrows(IllegalArgumentException.class, () -> raw(1, 0, MAX_TILE + 1));
        assertThrows(IllegalArgumentException.class, () -> raw(1, 0, MIN_TILE - 1));
    }
}
