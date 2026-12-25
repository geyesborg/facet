package org.soutalab.facet.forge.lod;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ColumnGrid is a frozen table: every consumer indexes
 * offsets/lengths[z * width + x] and reads spans[offset .. offset+length)
 * without re-checking. The constructor must refuse a table that does not
 * fit that shape instead of letting a later consumer alias another
 * column's spans or throw far from the producer.
 */
class ColumnGridShapeContractTest {

    private static long span(int materialId) {
        return ColumnarSpan.pack(0, 10, materialId, ColumnarSpan.TINT_WHITE_RGB15, 15, 0, 0);
    }

    @Test
    void producerShapesStayLegal() {
        // Slack spans past the last column (disk reader: cursor <= spanCount)
        // and an empty trailing column at offset == spans.length (stitchers
        // and ingester leave empty columns at the cursor) stay legal.
        ColumnarSpan.ColumnGrid slack = new ColumnarSpan.ColumnGrid(2,
                new long[]{span(1), span(2), span(3)},
                new int[]{0, 1, 2, 3},
                new int[]{1, 1, 0, 0});
        assertEquals(3, slack.spanCount());

        // Columns sharing one span range stay legal.
        ColumnarSpan.ColumnGrid shared = new ColumnarSpan.ColumnGrid(2,
                new long[]{span(1)},
                new int[]{0, 0, 0, 0},
                new int[]{1, 1, 1, 1});
        assertEquals(1, shared.spanCount());

        ColumnarSpan.ColumnGrid empty = ColumnarSpan.ColumnGrid.empty(8);
        assertEquals(8, empty.width);
        assertEquals(0, empty.spanCount());

        // Even-width downsample still works and lands on a 1x1 grid.
        ColumnarSpan.ColumnGrid two = new ColumnarSpan.ColumnGrid(2,
                new long[]{span(1), span(1), span(1), span(1)},
                new int[]{0, 1, 2, 3},
                new int[]{1, 1, 1, 1});
        ColumnarSpan.ColumnGrid one = two.downsample(1, new ColumnarSpan.DownsampleScratch());
        assertEquals(1, one.width);
        assertEquals(1, one.lengths[0]);
    }

    @Test
    void nonPositiveWidthRefused() {
        // empty(-8) used to build a 64-column grid whose width was -8.
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> ColumnarSpan.ColumnGrid.empty(-8));
        assertTrue(e.getMessage().contains("width"), e.getMessage());
        assertThrows(IllegalArgumentException.class,
                () -> new ColumnarSpan.ColumnGrid(0, new long[0], new int[0], new int[0]));
    }

    @Test
    void nullArraysRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> new ColumnarSpan.ColumnGrid(1, null, new int[1], new int[1]));
        assertThrows(IllegalArgumentException.class,
                () -> new ColumnarSpan.ColumnGrid(1, new long[0], null, new int[1]));
        assertThrows(IllegalArgumentException.class,
                () -> new ColumnarSpan.ColumnGrid(1, new long[0], new int[1], null));
    }

    @Test
    void tableLengthMismatchRefused() {
        // Short offsets: consumers index up to width*width-1.
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new ColumnarSpan.ColumnGrid(2, new long[0], new int[3], new int[4]));
        assertTrue(e.getMessage().contains("offsets"), e.getMessage());
        // Long lengths: extra columns no consumer can address.
        assertThrows(IllegalArgumentException.class,
                () -> new ColumnarSpan.ColumnGrid(2, new long[0], new int[4], new int[5]));
        // width*width must not overflow int into a matching zero-length table.
        assertThrows(IllegalArgumentException.class,
                () -> new ColumnarSpan.ColumnGrid(65536, new long[0], new int[0], new int[0]));
    }

    @Test
    void columnRangeOutsideSpansRefused() {
        long[] spans = {span(1), span(2)};
        // Negative offset / length.
        assertThrows(IllegalArgumentException.class,
                () -> new ColumnarSpan.ColumnGrid(1, spans, new int[]{-1}, new int[]{1}));
        assertThrows(IllegalArgumentException.class,
                () -> new ColumnarSpan.ColumnGrid(1, spans, new int[]{0}, new int[]{-1}));
        // Range running past the end aliases whatever follows in a consumer.
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new ColumnarSpan.ColumnGrid(1, spans, new int[]{1}, new int[]{2}));
        assertTrue(e.getMessage().contains("column 0"), e.getMessage());
        // Even an empty column may not point past the end.
        assertThrows(IllegalArgumentException.class,
                () -> new ColumnarSpan.ColumnGrid(1, spans, new int[]{3}, new int[]{0}));
    }

    @Test
    void downsampleOddOrUnitWidthRefused() {
        // Odd width used to drop the last row/column silently; width 1
        // produced a width-0 grid.
        ColumnarSpan.ColumnGrid three = ColumnarSpan.ColumnGrid.empty(3);
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> three.downsample(1, new ColumnarSpan.DownsampleScratch()));
        assertTrue(e.getMessage().contains("width"), e.getMessage());
        ColumnarSpan.ColumnGrid one = ColumnarSpan.ColumnGrid.empty(1);
        assertThrows(IllegalArgumentException.class,
                () -> one.downsample(1, new ColumnarSpan.DownsampleScratch()));
    }
}
