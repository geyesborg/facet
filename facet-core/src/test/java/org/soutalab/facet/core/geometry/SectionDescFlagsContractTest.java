package org.soutalab.facet.core.geometry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * {@link SectionDesc#flags()} names bits 0..25 only (the 15 visibility pairs, the baked and
 * sky-exposed bits, and the tight-Y fields), and {@link SectionDesc#packYBounds} never packs
 * {@code minY} above {@code maxY}. The constructor must refuse the shapes no producer makes:
 * unnamed bits 26..31, which every reader masks out while equality and {@code writeTo} carry
 * them, and a hand-packed inverted Y pair, which would hand the cull stages an upside-down
 * tight box.
 */
class SectionDescFlagsContractTest {

    private static SectionDesc withFlags(int flags) {
        return new SectionDesc(0, 0, 0, flags, 0L, 0L, 0, 0, 0,
                SectionDesc.NO_AUXILIARY, SectionDesc.NO_MID_TEXCOORD, SectionDesc.NO_MID_BLOCK);
    }

    @Test
    void namedFlagsAndPackedYBoundsAreAccepted() {
        int flags = SectionDesc.VIS_PAIR_MASK
                | SectionDesc.FLAG_VISIBILITY_BAKED
                | SectionDesc.FLAG_SKY_EXPOSED
                | SectionDesc.packYBounds(2, 9);
        SectionDesc desc = withFlags(flags);
        assertEquals(flags, desc.flags());
        assertEquals(2, SectionDesc.tightMinY(desc.flags()));
        assertEquals(10, SectionDesc.tightMaxY(desc.flags()));
        // The unbaked shapes existing producers and tests use stay accepted.
        assertEquals(0, withFlags(0).flags());
        assertEquals(3, withFlags(3).flags());
        // Equal bounds are a one-block tight box, not an inversion.
        assertEquals(SectionDesc.packYBounds(7, 7), withFlags(SectionDesc.packYBounds(7, 7)).flags());
    }

    @Test
    void unnamedBit26IsRefused() {
        assertThrows(IllegalArgumentException.class, () -> withFlags(1 << 26));
    }

    @Test
    void signBitAndAllBitsFlagsAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> withFlags(Integer.MIN_VALUE));
        assertThrows(IllegalArgumentException.class, () -> withFlags(-1));
    }

    @Test
    void invertedBakedYBoundsAreRefused() {
        int inverted = SectionDesc.FLAG_Y_BOUNDS_BAKED
                | (15 << SectionDesc.Y_MIN_SHIFT);
        assertThrows(IllegalArgumentException.class, () -> withFlags(inverted));
    }

    @Test
    void bakedYBoundsInvertedByOneAreRefused() {
        int inverted = SectionDesc.FLAG_Y_BOUNDS_BAKED
                | (9 << SectionDesc.Y_MIN_SHIFT)
                | (8 << SectionDesc.Y_MAX_SHIFT);
        assertThrows(IllegalArgumentException.class, () -> withFlags(inverted));
    }
}
