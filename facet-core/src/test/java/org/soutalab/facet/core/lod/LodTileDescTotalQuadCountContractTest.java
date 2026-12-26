package org.soutalab.facet.core.lod;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * {@link LodTileDesc#totalQuadCount()} feeds {@code LodTileStore}'s long
 * resident-quad census. Each stream count is only refused when negative, so
 * a descriptor read back with two large counts (or built directly) summed
 * past {@link Integer#MAX_VALUE} in int arithmetic and the census moved
 * backwards by a wrapped negative total. The total must widen before adding,
 * the same shape {@code LodTileGeometryRaw.totalBytes} already uses.
 */
class LodTileDescTotalQuadCountContractTest {

    private static LodTileDesc withCounts(int opaque, int translucent) {
        return new LodTileDesc(0, 0, 0,
                LodTileDesc.packLodAndFlags(1, true, 0),
                0L, 0L, opaque, translucent, LodTileDesc.packYBounds(0, 64), 0);
    }

    @Test
    void ordinaryTotalsAreUnchanged() {
        assertEquals(0L, withCounts(0, 0).totalQuadCount());
        assertEquals(392L, withCounts(350, 42).totalQuadCount());
        assertEquals(Integer.MAX_VALUE, withCounts(Integer.MAX_VALUE, 0).totalQuadCount());
    }

    @Test
    void totalPastIntMaxDoesNotWrapNegative() {
        assertEquals((long) Integer.MAX_VALUE + 1L,
                withCounts(Integer.MAX_VALUE, 1).totalQuadCount());
        assertEquals((long) Integer.MAX_VALUE + Integer.MAX_VALUE,
                withCounts(Integer.MAX_VALUE, Integer.MAX_VALUE).totalQuadCount());
    }
}
