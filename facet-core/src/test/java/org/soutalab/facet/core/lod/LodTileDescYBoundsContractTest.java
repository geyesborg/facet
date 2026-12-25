package org.soutalab.facet.core.lod;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * {@link LodTileDesc#packedYBounds()} is the tile's vertical extent for the cull stage's
 * AABB ({@code minY .. maxY + 1}), packed as two unsigned 16-bit halves. The only
 * production producer packs the mesher's bounds, which are never inverted and stay
 * inside the world height. The descriptor must refuse the shapes no producer makes:
 * a hand-packed inverted pair, which would hand the cull stage an upside-down box,
 * and {@code packYBounds} inputs outside the 16-bit halves, which the old masking
 * silently wrapped (a negative {@code minY} became 65535, a {@code maxY} of 70000
 * became 4464).
 */
class LodTileDescYBoundsContractTest {

    private static LodTileDesc withYBounds(int packedYBounds) {
        return new LodTileDesc(0, 0, 0,
                LodTileDesc.packLodAndFlags(1, true, 0),
                0L, 0L, 1, 0, packedYBounds, 0);
    }

    @Test
    void producerYBoundsAreAccepted() {
        LodTileDesc desc = withYBounds(LodTileDesc.packYBounds(12, 198));
        assertEquals(12, desc.minY());
        assertEquals(198, desc.maxY());
        // The empty-tile and full-height shapes producers and tests use stay accepted.
        assertEquals(0, withYBounds(LodTileDesc.packYBounds(0, 0)).maxY());
        assertEquals(256, withYBounds(LodTileDesc.packYBounds(0, 256)).maxY());
        // Equal bounds are a one-block extent, not an inversion.
        assertEquals(64, withYBounds(LodTileDesc.packYBounds(64, 64)).minY());
        // The full unsigned 16-bit range still packs and round-trips.
        LodTileDesc full = withYBounds(LodTileDesc.packYBounds(0, 0xFFFF));
        assertEquals(0, full.minY());
        assertEquals(0xFFFF, full.maxY());
    }

    @Test
    void invertedPackedYBoundsAreRefused() {
        int inverted = 198 | (12 << 16);
        assertThrows(IllegalArgumentException.class, () -> withYBounds(inverted));
    }

    @Test
    void packedYBoundsInvertedByOneAreRefused() {
        int inverted = 65 | (64 << 16);
        assertThrows(IllegalArgumentException.class, () -> withYBounds(inverted));
    }

    @Test
    void packYBoundsRefusesInvertedInputs() {
        assertThrows(IllegalArgumentException.class, () -> LodTileDesc.packYBounds(198, 12));
    }

    @Test
    void packYBoundsRefusesInputsOutsideThe16BitHalves() {
        assertThrows(IllegalArgumentException.class, () -> LodTileDesc.packYBounds(-1, 64));
        assertThrows(IllegalArgumentException.class, () -> LodTileDesc.packYBounds(0, 70000));
        assertThrows(IllegalArgumentException.class, () -> LodTileDesc.packYBounds(65536, 65536));
    }
}
