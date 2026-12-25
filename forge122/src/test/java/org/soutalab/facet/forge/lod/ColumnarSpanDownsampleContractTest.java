package org.soutalab.facet.forge.lod;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * downsample2x2 already refuses bad child slices, a null scratch/output
 * and a bad outOffset by name. Two arguments were still unguarded: a
 * minThickness below the documented 1/2/4 silently meant 1, and an
 * output table too short for the merged column surfaced only as
 * arraycopy's unnamed IndexOutOfBoundsException after the merge ran.
 */
class ColumnarSpanDownsampleContractTest {

    private static long span(int yMin, int yMax, int materialId) {
        return ColumnarSpan.pack(yMin, yMax, materialId,
                ColumnarSpan.TINT_WHITE_RGB15, 15, 0, 0);
    }

    private static int downsample(long[] c0, long[] c1, int minThickness,
                                  long[] out, int outOffset) {
        return ColumnarSpan.downsample2x2(
                c0, 0, c0.length, c1, 0, c1.length,
                new long[0], 0, 0, new long[0], 0, 0,
                minThickness, new ColumnarSpan.DownsampleScratch(), out, outOffset);
    }

    @Test
    void minThicknessBelowOneIsRefusedByName() {
        long[] child = {span(0, 50, 1)};
        assertThrows(IllegalArgumentException.class,
                () -> downsample(child, child, 0, new long[4], 0));
        assertThrows(IllegalArgumentException.class,
                () -> downsample(child, child, -3, new long[4], 0));
        // The documented thicknesses stay legal.
        assertEquals(1, downsample(child, child, 1, new long[4], 0));
        assertEquals(1, downsample(child, child, 2, new long[4], 0));
        assertEquals(1, downsample(child, child, 4, new long[4], 0));
    }

    @Test
    void shortOutputTableIsRefusedByNameInsteadOfArraycopy() {
        // Two disjoint opaque spans in both children merge to two spans.
        long[] child = {span(0, 10, 1), span(20, 30, 2)};
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> downsample(child, child, 1, new long[1], 0));
        assertTrue(e.getMessage().contains("outSpans"), e.getMessage());
        // Same on the minThickness filtering path (neither span is thin).
        assertThrows(IllegalArgumentException.class,
                () -> downsample(child, child, 2, new long[1], 0));
        // Capacity counts from outOffset, not from the array start.
        assertThrows(IllegalArgumentException.class,
                () -> downsample(child, child, 1, new long[2], 1));
    }

    @Test
    void exactFitAndEmptyOutputStayLegal() {
        long[] child = {span(0, 10, 1), span(20, 30, 2)};
        long[] out = new long[3];
        assertEquals(2, downsample(child, child, 1, out, 1));
        assertEquals(1, ColumnarSpan.materialId(out[1]));
        assertEquals(2, ColumnarSpan.materialId(out[2]));
        // No children, no spans: a zero-length output at its end is fine.
        assertEquals(0, downsample(new long[0], new long[0], 1, new long[0], 0));
    }
}
