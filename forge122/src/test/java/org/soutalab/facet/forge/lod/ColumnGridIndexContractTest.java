package org.soutalab.facet.forge.lod;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ColumnGrid.columnIndex is how a caller names a column in the frozen
 * offsets/lengths table. An x/z outside the grid must be refused there:
 * unchecked, x == width silently aliases the first column of the next
 * row (and x == -1 the last column of the previous row), so a caller
 * with a desynced coordinate reads another column's spans with no
 * signal. ColumnGrid.empty must likewise refuse widths whose
 * width*width table cannot exist instead of overflowing int into an
 * unnamed NegativeArraySizeException before the constructor runs.
 */
class ColumnGridIndexContractTest {

    @Test
    void inRangeIndexUnchanged() {
        ColumnarSpan.ColumnGrid grid = ColumnarSpan.ColumnGrid.empty(8);
        assertEquals(0, grid.columnIndex(0, 0));
        assertEquals(7, grid.columnIndex(7, 0));
        assertEquals(8, grid.columnIndex(0, 1));
        assertEquals(63, grid.columnIndex(7, 7));
        ColumnarSpan.ColumnGrid one = ColumnarSpan.ColumnGrid.empty(1);
        assertEquals(0, one.columnIndex(0, 0));
    }

    @Test
    void outOfRangeColumnRefusedInsteadOfAliasing() {
        ColumnarSpan.ColumnGrid grid = ColumnarSpan.ColumnGrid.empty(8);
        // x == width used to return columnIndex(0, 1); x == -1, z == 1
        // used to return columnIndex(7, 0).
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> grid.columnIndex(8, 0));
        assertTrue(e.getMessage().contains("x=8"), e.getMessage());
        assertThrows(IllegalArgumentException.class, () -> grid.columnIndex(-1, 1));
        assertThrows(IllegalArgumentException.class, () -> grid.columnIndex(0, 8));
        assertThrows(IllegalArgumentException.class, () -> grid.columnIndex(0, -1));
        assertThrows(IllegalArgumentException.class,
                () -> grid.columnIndex(Integer.MAX_VALUE, Integer.MAX_VALUE));
    }

    @Test
    void emptyRefusesWidthWhoseTableOverflows() {
        // 46341^2 overflows int negative; empty() used to throw an unnamed
        // NegativeArraySizeException allocating the table before the
        // constructor's own width/shape checks could name the problem.
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> ColumnarSpan.ColumnGrid.empty(46341));
        assertTrue(e.getMessage().contains("width"), e.getMessage());
        assertThrows(IllegalArgumentException.class,
                () -> ColumnarSpan.ColumnGrid.empty(65535));
        assertThrows(IllegalArgumentException.class,
                () -> ColumnarSpan.ColumnGrid.empty(0));
        assertThrows(IllegalArgumentException.class,
                () -> ColumnarSpan.ColumnGrid.empty(-8));
    }
}
