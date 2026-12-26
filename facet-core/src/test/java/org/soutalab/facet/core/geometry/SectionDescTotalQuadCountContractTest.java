package org.soutalab.facet.core.geometry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * {@link SectionDesc#totalQuadCount()} sums the axis and general quad counts in {@code int}
 * arithmetic, and its readers compare the total against {@code int} array lengths
 * (TerrainSectionStore's mc_Entity, mid-texcoord and mid-block column gates). The compact
 * constructor already refuses negative counts, but two individually legal counts could still
 * sum past {@link Integer#MAX_VALUE} and wrap to a negative or small-positive total, desyncing
 * those gates from the per-stream counts written to the GPU. The constructor now refuses a
 * pair whose sum overflows; {@code readFrom} goes through the same constructor, so a corrupted
 * descriptor image cannot resurrect the shape either.
 */
class SectionDescTotalQuadCountContractTest {

    private static SectionDesc desc(int axisQuadCount, int generalQuadCount) {
        return new SectionDesc(1, 2, 3, 0, 0L, 0L, axisQuadCount, generalQuadCount, 0,
                SectionDesc.NO_AUXILIARY, SectionDesc.NO_MID_TEXCOORD, SectionDesc.NO_MID_BLOCK);
    }

    @Test
    void ordinaryAndBoundaryTotalsAreAccepted() {
        assertEquals(0, desc(0, 0).totalQuadCount());
        assertEquals(125, desc(100, 25).totalQuadCount());
        assertEquals(Integer.MAX_VALUE, desc(Integer.MAX_VALUE, 0).totalQuadCount());
        assertEquals(Integer.MAX_VALUE, desc(0, Integer.MAX_VALUE).totalQuadCount());
        assertEquals(Integer.MAX_VALUE,
                desc(Integer.MAX_VALUE - 1, 1).totalQuadCount());
    }

    @Test
    void countPairsWhoseSumOverflowsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> desc(Integer.MAX_VALUE, 1));
        assertThrows(IllegalArgumentException.class, () -> desc(1, Integer.MAX_VALUE));
        assertThrows(IllegalArgumentException.class,
                () -> desc(Integer.MAX_VALUE, Integer.MAX_VALUE));
    }
}
