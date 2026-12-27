package org.soutalab.facet.forge.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * {@code occupied} reads three tables by an extent-derived index: the
 * axis tables hold exactly {@code 2 * extent + 2} entries and the
 * covered grid positions are {@code -extent - 1 .. extent}. An extent
 * from a different build than the tables used to die unnamed or, when
 * the tables were the longer pair, silently sample the wrong mask
 * cell. The desync is refused where the tables are read; a build
 * shaped as documented samples exactly as before, overhang included.
 */
class CloudCellOccupiedShapeContractTest {

    private static boolean[] mask() {
        boolean[] mask = new boolean[16];
        mask[5] = true;
        mask[10] = true;
        return mask;
    }

    @Test
    void aDocumentedBuildSamplesExactlyAsBefore() {
        // extent 1: tables of 4, covered positions -2..1 on each axis.
        int[] columns = {0, 1, 2, 3};
        int[] rowBases = {0, 4, 8, 12};
        assertEquals(true, CloudCellIndex.occupied(mask(), columns, rowBases, 1, -1, -1));
        assertEquals(true, CloudCellIndex.occupied(mask(), columns, rowBases, 1, 0, 0));
        assertEquals(false, CloudCellIndex.occupied(mask(), columns, rowBases, 1, -2, -2));
        assertEquals(false, CloudCellIndex.occupied(mask(), columns, rowBases, 1, 1, 1));
    }

    @Test
    void tablesFromAnotherExtentAreRefusedInsteadOfSamplingTheWrongCell() {
        // Tables built for extent 1 read with extent 0: every index is
        // in bounds, so the old form silently sampled a shifted cell.
        int[] columns = {0, 1, 2, 3};
        int[] rowBases = {0, 4, 8, 12};
        assertThrows(IllegalArgumentException.class,
                () -> CloudCellIndex.occupied(mask(), columns, rowBases, 0, 0, 0));
        // Tables shorter than the extent, and a negative extent.
        assertThrows(IllegalArgumentException.class,
                () -> CloudCellIndex.occupied(mask(), columns, rowBases, 2, 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> CloudCellIndex.occupied(mask(), columns, rowBases, -1, 0, 0));
        // One axis table disagreeing with the other.
        assertThrows(IllegalArgumentException.class,
                () -> CloudCellIndex.occupied(mask(), columns, new int[] {0, 4}, 1, 0, 0));
    }

    @Test
    void positionsOutsideTheCoveredOverhangAreRefusedByName() {
        int[] columns = {0, 1, 2, 3};
        int[] rowBases = {0, 4, 8, 12};
        assertThrows(IllegalArgumentException.class,
                () -> CloudCellIndex.occupied(mask(), columns, rowBases, 1, 2, 0));
        assertThrows(IllegalArgumentException.class,
                () -> CloudCellIndex.occupied(mask(), columns, rowBases, 1, 0, -3));
    }

    @Test
    void nullTablesAndOutOfMaskEntriesAreRefusedByName() {
        int[] columns = {0, 1, 2, 3};
        int[] rowBases = {0, 4, 8, 12};
        assertThrows(IllegalArgumentException.class,
                () -> CloudCellIndex.occupied(null, columns, rowBases, 1, 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> CloudCellIndex.occupied(mask(), null, rowBases, 1, 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> CloudCellIndex.occupied(mask(), columns, null, 1, 0, 0));
        // A row base past the mask, and a negative column entry.
        assertThrows(IllegalArgumentException.class,
                () -> CloudCellIndex.occupied(mask(), columns, new int[] {0, 4, 8, 16}, 1, 0, 1));
        assertThrows(IllegalArgumentException.class,
                () -> CloudCellIndex.occupied(mask(), new int[] {-1, 1, 2, 3}, rowBases, 1, -2, -2));
    }
}
