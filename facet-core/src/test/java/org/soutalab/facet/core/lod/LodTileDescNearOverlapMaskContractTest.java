package org.soutalab.facet.core.lod;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * {@code nearOverlapMask16} names exactly bits 4..19 of {@code lodAndFlags}: the fragment
 * discard and the CPU cull read those 16 bits and nothing else. {@code packLodAndFlags}
 * already refuses an out-of-range {@code lodLevel} and {@code packYBounds} an out-of-range
 * Y bound, but the mask was silently truncated to 16 bits, so {@code 0x1_0000} packed as
 * "no sub-chunk covered" and {@code -1} as "every sub-chunk covered" — the two opposite
 * cull decisions aliasing onto valid masks. {@code withNearOverlapMask16} truncated the
 * same way. Both now refuse a mask outside {@code 0..65535}; every production producer
 * (the driver's near-overlap and inner-coverage computations) builds bits 0..15 only.
 */
class LodTileDescNearOverlapMaskContractTest {

    private static LodTileDesc desc(int nearOverlapMask16) {
        return new LodTileDesc(-512, 0, 1024,
                LodTileDesc.packLodAndFlags(2, true, nearOverlapMask16),
                4096L, 8192L, 350, 42, LodTileDesc.packYBounds(12, 198), 0);
    }

    @Test
    void boundaryMasksPackExactly() {
        assertEquals(0, desc(0).nearOverlapMask16());
        assertEquals(0xFFFF, desc(0xFFFF).nearOverlapMask16());
        assertEquals(0xA55A, desc(0xA55A).nearOverlapMask16());
        assertEquals(0xFFFF, desc(0).withNearOverlapMask16(0xFFFF).nearOverlapMask16());
        assertEquals(0, desc(0xFFFF).withNearOverlapMask16(0).nearOverlapMask16());
    }

    @Test
    void maskAboveSixteenBitsIsRefusedInsteadOfAliasingToEmpty() {
        assertThrows(IllegalArgumentException.class,
                () -> LodTileDesc.packLodAndFlags(2, true, 0x1_0000));
        assertThrows(IllegalArgumentException.class,
                () -> LodTileDesc.packLodAndFlags(2, true, 0x1_A55A));
        assertThrows(IllegalArgumentException.class,
                () -> desc(0).withNearOverlapMask16(0x1_0000));
    }

    @Test
    void negativeMaskIsRefusedInsteadOfAliasingToFull() {
        assertThrows(IllegalArgumentException.class,
                () -> LodTileDesc.packLodAndFlags(2, true, -1));
        assertThrows(IllegalArgumentException.class,
                () -> desc(0).withNearOverlapMask16(-1));
    }
}
