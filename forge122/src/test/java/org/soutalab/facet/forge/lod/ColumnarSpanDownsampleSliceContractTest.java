package org.soutalab.facet.forge.lod;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Each downsample2x2 child is a slice (array, offset, length) of a span
 * table. A slice that does not fit its array must be refused up front:
 * a negative length otherwise drops that whole child column from the
 * merge silently, and an over-long slice throws inside the sweep
 * without naming the bad table.
 */
class ColumnarSpanDownsampleSliceContractTest {

    private static long span(int materialId) {
        return ColumnarSpan.pack(0, 50, materialId, ColumnarSpan.TINT_WHITE_RGB15, 15, 0, 0);
    }

    private static int downsample(long[] c0, int off0, int len0,
                                  long[] c1, int off1, int len1,
                                  ColumnarSpan.DownsampleScratch scratch,
                                  long[] out, int outOffset) {
        return ColumnarSpan.downsample2x2(
                c0, off0, len0, c1, off1, len1,
                new long[0], 0, 0, new long[0], 0, 0,
                1, scratch, out, outOffset);
    }

    @Test
    void validOffsetSlicesAndEmptySliceAtArrayEndStillMerge() {
        long[] table = {span(9), span(7), span(9)};
        long[] out = new long[4];
        int n = downsample(table, 1, 1, new long[]{span(7)}, 0, 1,
                new ColumnarSpan.DownsampleScratch(), out, 2);
        assertEquals(1, n);
        assertEquals(7, ColumnarSpan.materialId(out[2]));
        assertEquals(50, ColumnarSpan.yMax(out[2]));

        // Empty slices, including one at the very end of its array, are legal.
        assertEquals(0, downsample(table, table.length, 0, table, 0, 0,
                new ColumnarSpan.DownsampleScratch(), out, out.length));
    }

    @Test
    void slicesThatDoNotFitTheirArrayAreRefused() {
        long[] c0 = {span(7)};
        long[] c1 = {span(7)};
        long[] out = new long[4];
        ColumnarSpan.DownsampleScratch scratch = new ColumnarSpan.DownsampleScratch();

        // Negative length used to drop the child column silently.
        assertThrows(IllegalArgumentException.class,
                () -> downsample(c0, 0, 1, c1, 0, -1, scratch, out, 0));
        assertThrows(IllegalArgumentException.class,
                () -> downsample(c0, -1, 1, c1, 0, 1, scratch, out, 0));
        // Slice running past the end of its array.
        assertThrows(IllegalArgumentException.class,
                () -> downsample(c0, 0, 2, c1, 0, 1, scratch, out, 0));
        assertThrows(IllegalArgumentException.class,
                () -> downsample(c0, 1, 1, c1, 0, 1, scratch, out, 0));
        // Offset past the end even with an empty slice.
        assertThrows(IllegalArgumentException.class,
                () -> downsample(c0, 2, 0, c1, 0, 1, scratch, out, 0));
        assertThrows(IllegalArgumentException.class,
                () -> downsample(null, 0, 0, c1, 0, 1, scratch, out, 0));
    }

    @Test
    void nullScratchOrOutAndBadOutOffsetAreRefused() {
        long[] c0 = {span(7)};
        long[] c1 = {span(7)};
        long[] out = new long[4];
        ColumnarSpan.DownsampleScratch scratch = new ColumnarSpan.DownsampleScratch();

        assertThrows(IllegalArgumentException.class,
                () -> downsample(c0, 0, 1, c1, 0, 1, null, out, 0));
        assertThrows(IllegalArgumentException.class,
                () -> downsample(c0, 0, 1, c1, 0, 1, scratch, null, 0));
        assertThrows(IllegalArgumentException.class,
                () -> downsample(c0, 0, 1, c1, 0, 1, scratch, out, -1));
        assertThrows(IllegalArgumentException.class,
                () -> downsample(c0, 0, 1, c1, 0, 1, scratch, out, out.length + 1));
    }
}
