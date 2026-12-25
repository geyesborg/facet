package org.soutalab.facet.vulkan.terrain.lane4;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The tile key fields are already refused when they would alias another
 * tile; the payload must fit the descriptor table the same way. A mask
 * wider than 16 bits was masked onto other sub-chunks, and a short/null
 * word array, a negative count or out-of-domain Y bounds only threw
 * inside uploadTile after slab space was allocated, leaking it.
 */
class LodTileGeometryRawPayloadContractTest {

    private static LodTileGeometryRaw raw(int mask, int[] opaque, int opaqueCount,
                                          int[] translucent, int translucentCount,
                                          int minY, int maxY) {
        return new LodTileGeometryRaw(1, 0, 0, 0, 0, 0, mask,
                opaque, opaqueCount, translucent, translucentCount, minY, maxY);
    }

    @Test
    void inRangePayloadAndEmptyTileAreUnchanged() {
        LodTileGeometryRaw tile = raw(0xFFFF, new int[6], 2, new int[3], 1, 0, 255);
        assertEquals(0xFFFF, tile.nearOverlapMask16());
        assertEquals(36L, tile.totalBytes());
        assertFalse(tile.isEmpty());

        // Mesher empty shape and the store test's empty shape both stay legal.
        assertTrue(raw(0, new int[0], 0, new int[0], 0, 0, 0).isEmpty());
        assertTrue(raw(0, new int[0], 0, new int[0], 0, 0, 64).isEmpty());
        // A slack array longer than the count is consistent: count rules.
        assertEquals(12L, raw(0x0003, new int[9], 1, new int[0], 0, 10, 10).totalBytes());
        // Widest Y bounds the descriptor packs.
        assertEquals(0xFFFF, raw(0, new int[3], 1, new int[0], 0, 0, 0xFFFF).maxY());
    }

    @Test
    void maskWiderThanSixteenBitsIsRefusedNotAliased() {
        // 0x10003 would mask onto sub-chunks 0x0003 in packLodAndFlags.
        assertThrows(IllegalArgumentException.class,
                () -> raw(0x10003, new int[3], 1, new int[0], 0, 0, 64));
        assertThrows(IllegalArgumentException.class,
                () -> raw(-1, new int[3], 1, new int[0], 0, 0, 64));
    }

    @Test
    void wordArraysMustCoverTheirQuadCounts() {
        assertThrows(IllegalArgumentException.class,
                () -> raw(0, new int[5], 2, new int[0], 0, 0, 64));
        assertThrows(IllegalArgumentException.class,
                () -> raw(0, new int[0], 0, new int[2], 1, 0, 64));
        assertThrows(IllegalArgumentException.class,
                () -> raw(0, null, 0, new int[0], 0, 0, 64));
        assertThrows(IllegalArgumentException.class,
                () -> raw(0, new int[0], 0, null, 1, 0, 64));
        // A count no array could cover must not overflow past the check.
        assertThrows(IllegalArgumentException.class,
                () -> raw(0, new int[3], Integer.MAX_VALUE, new int[0], 0, 0, 64));
    }

    @Test
    void negativeCountsAreRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> raw(0, new int[0], -1, new int[0], 0, 0, 64));
        assertThrows(IllegalArgumentException.class,
                () -> raw(0, new int[3], 1, new int[0], -1, 0, 64));
    }

    @Test
    void yBoundsOutsideDescriptorDomainAreRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> raw(0, new int[3], 1, new int[0], 0, 65, 64));
        assertThrows(IllegalArgumentException.class,
                () -> raw(0, new int[3], 1, new int[0], 0, -1, 64));
        assertThrows(IllegalArgumentException.class,
                () -> raw(0, new int[3], 1, new int[0], 0, 0, 0x10000));
    }
}
