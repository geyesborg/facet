package org.soutalab.facet.core.geometry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The visibility pair table has exactly 15 entries, for the unordered pairs of the six
 * faces 0..5. The pair formula on its own maps anything else onto a real entry: an equal
 * pair such as (1, 1) lands on pair (1, 2)'s bit, (0, 6) also lands on (1, 2), and (5, 6)
 * / (0, 16) land on bit 15, {@code FLAG_VISIBILITY_BAKED} itself. Baking or reading
 * through such a face would silently use another pair's visibility, so both entry points
 * refuse faces outside the table instead of aliasing.
 */
class SectionDescVisibilityPairContractTest {

    @Test
    void inRangePairsKeepTheirBits() {
        assertEquals(0, SectionDesc.visibilityPairBit(0, 1));
        assertEquals(4, SectionDesc.visibilityPairBit(0, 5));
        assertEquals(5, SectionDesc.visibilityPairBit(1, 2));
        assertEquals(14, SectionDesc.visibilityPairBit(4, 5));
        int seen = 0;
        for (int a = 0; a < 5; a++) {
            for (int b = a + 1; b < 6; b++) {
                int bit = SectionDesc.visibilityPairBit(a, b);
                assertEquals(bit, SectionDesc.visibilityPairBit(b, a));
                assertEquals(0, seen & (1 << bit));
                seen |= (1 << bit);
            }
        }
        assertEquals(SectionDesc.VIS_PAIR_MASK, seen);
    }

    @Test
    void equalFacesAreRefusedInsteadOfAliasingAPair() {
        for (int face = 0; face < 6; face++) {
            int f = face;
            assertThrows(IllegalArgumentException.class,
                    () -> SectionDesc.visibilityPairBit(f, f));
        }
    }

    @Test
    void outOfRangeFacesAreRefusedInsteadOfAliasingAPairOrFlag() {
        // (0, 6) would read pair (1, 2); (5, 6) and (0, 16) would read the baked flag.
        assertThrows(IllegalArgumentException.class,
                () -> SectionDesc.visibilityPairBit(0, 6));
        assertThrows(IllegalArgumentException.class,
                () -> SectionDesc.visibilityPairBit(6, 5));
        assertThrows(IllegalArgumentException.class,
                () -> SectionDesc.visibilityPairBit(0, 16));
        assertThrows(IllegalArgumentException.class,
                () -> SectionDesc.visibilityPairBit(-1, 0));
        assertThrows(IllegalArgumentException.class,
                () -> SectionDesc.visibilityPairBit(0, -1));
        assertThrows(IllegalArgumentException.class,
                () -> SectionDesc.visibilityPairBit(0, Integer.MAX_VALUE));
    }

    @Test
    void canSeeThroughKeepsItsValidFaceBehaviour() {
        int bakedPair01 = SectionDesc.FLAG_VISIBILITY_BAKED
                | (1 << SectionDesc.visibilityPairBit(0, 1));
        assertTrue(SectionDesc.canSeeThrough(bakedPair01, 0, 1));
        assertTrue(SectionDesc.canSeeThrough(bakedPair01, 1, 0));
        assertFalse(SectionDesc.canSeeThrough(bakedPair01, 0, 2));
        // Unbaked flags and same-face entry/exit stay conservatively visible.
        assertTrue(SectionDesc.canSeeThrough(0, 0, 5));
        assertTrue(SectionDesc.canSeeThrough(SectionDesc.FLAG_VISIBILITY_BAKED, 3, 3));
    }

    @Test
    void canSeeThroughRefusesFacesOutsideTheTable() {
        int baked = SectionDesc.FLAG_VISIBILITY_BAKED;
        // A BFS root sentinel (6) is not a face: (6, 5) would read the baked bit itself
        // and (0, 6) another pair, so neither may fall through to a table read.
        assertThrows(IllegalArgumentException.class,
                () -> SectionDesc.canSeeThrough(baked, 6, 5));
        assertThrows(IllegalArgumentException.class,
                () -> SectionDesc.canSeeThrough(baked, 0, 6));
        assertThrows(IllegalArgumentException.class,
                () -> SectionDesc.canSeeThrough(baked, -1, 0));
        // The refusal comes before the unbaked / same-face shortcuts.
        assertThrows(IllegalArgumentException.class,
                () -> SectionDesc.canSeeThrough(0, 0, 6));
        assertThrows(IllegalArgumentException.class,
                () -> SectionDesc.canSeeThrough(baked, 6, 6));
    }
}
