package org.soutalab.facet.core.lod;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The frozen 48-byte {@link LodTileDesc} layout names only bits 0..19 of {@code lodAndFlags}
 * (level, active, near-overlap mask) and a {@code reserved} word no reader consumes: the CPU
 * accessors mask those fields out and the Lane 4 shader masks level and overlap the same way.
 * A descriptor carrying unnamed bits 20..31 or a nonzero {@code reserved} therefore renders
 * identically to the clean descriptor while hashing, comparing and writing to the GPU buffer
 * as a different one. The compact constructor refuses that shape beside the slab-offset and
 * quad-count guards it already carries; {@code readFrom} goes through the same constructor, so
 * a corrupted descriptor image cannot resurrect it either.
 */
class LodTileDescReservedBitsContractTest {

    private static LodTileDesc desc(int lodAndFlags, int reserved) {
        return new LodTileDesc(-512, 0, 1024, lodAndFlags,
                4096L, 8192L, 350, 42, LodTileDesc.packYBounds(12, 198), reserved);
    }

    @Test
    void packedFlagsAndZeroReservedAreAccepted() {
        LodTileDesc desc = desc(LodTileDesc.packLodAndFlags(7, true, 0xFFFF), 0);
        assertEquals(7, desc.lodLevel());
        assertTrue(desc.active());
        assertEquals(0xFFFF, desc.nearOverlapMask16());
        assertEquals(0, desc.reserved());
        // Inactive level zero with an empty overlap mask is the all-zero word.
        assertEquals(0, desc(0, 0).lodAndFlags());
    }

    @Test
    void firstUnnamedFlagBitIsRefused() {
        int packed = LodTileDesc.packLodAndFlags(2, true, 0xA55A);
        assertThrows(IllegalArgumentException.class, () -> desc(packed | (1 << 20), 0));
    }

    @Test
    void highUnnamedFlagBitsAreRefused() {
        int packed = LodTileDesc.packLodAndFlags(2, true, 0xA55A);
        assertThrows(IllegalArgumentException.class, () -> desc(packed | (1 << 31), 0));
        assertThrows(IllegalArgumentException.class, () -> desc(-1, 0));
    }

    @Test
    void nonzeroReservedWordIsRefused() {
        int packed = LodTileDesc.packLodAndFlags(2, true, 0xA55A);
        assertThrows(IllegalArgumentException.class, () -> desc(packed, 1));
        assertThrows(IllegalArgumentException.class, () -> desc(packed, -1));
    }
}
