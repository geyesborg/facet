package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * A colormap files a frozen snapshot of its pixels. The constructor
 * retained the caller's {@code int[]} exactly as handed in, so a
 * producer keeping the array it passed in could move an installed
 * palette by writing into it after the fact, and an oversized
 * backing array stayed alive whole even though {@code colorAt} can
 * only sample the {@code width * height} prefix. Sampling, alpha
 * dropping, clamping and validation are unchanged.
 */
class ColormapFrozenPixelsContractTest {

    // 2x2, row-major: top-left, top-right, bottom-left, bottom-right.
    private static int[] pixels() {
        return new int[] {0xFF112233, 0xFF445566, 0xFF778899, 0xFFAABBCC};
    }

    @Test
    void producerWritesAfterConstructionDoNotMoveThePalette() {
        int[] argb = pixels();
        Colormap map = new Colormap(argb, 2, 2);
        argb[0] = 0xFF000001;
        argb[2] = 0xFF000002;
        argb[3] = 0xFF000003;
        // temp 1, rain 1 samples top-left; temp 1, rain 0 bottom-left;
        // temp 0 scales rain to 0 and samples bottom-right.
        assertEquals(0x112233, map.colorAt(1.0, 1.0));
        assertEquals(0x778899, map.colorAt(1.0, 0.0));
        assertEquals(0xAABBCC, map.colorAt(0.0, 1.0));
    }

    @Test
    void oversizedBackingArrayIsSnapshottedByItsSampledPrefix() {
        int[] argb = new int[] {0xFF112233, 0xFF445566, 0xFF778899, 0xFFAABBCC,
                0xFF010203, 0xFF040506};
        Colormap map = new Colormap(argb, 2, 2);
        argb[0] = 0xFF000001;
        argb[4] = 0xFF000004;
        assertEquals(2, map.width());
        assertEquals(2, map.height());
        assertEquals(0x112233, map.colorAt(1.0, 1.0));
        assertEquals(0xAABBCC, map.colorAt(0.0, 0.0));
    }

    @Test
    void samplingAlphaAndClampingAreUnchanged() {
        Colormap map = new Colormap(pixels(), 2, 2);
        assertEquals(0x112233, map.colorAt(2.0, 2.0));
        assertEquals(0xAABBCC, map.colorAt(-1.0, -1.0));
        assertEquals(0xAABBCC, map.colorAt(Double.NaN, Double.NaN));
    }

    @Test
    void validationIsUnchanged() {
        assertThrows(IllegalArgumentException.class, () -> new Colormap(null, 2, 2));
        assertThrows(IllegalArgumentException.class, () -> new Colormap(pixels(), 0, 2));
        assertThrows(IllegalArgumentException.class, () -> new Colormap(pixels(), 2, -1));
        assertThrows(IllegalArgumentException.class,
                () -> new Colormap(new int[3], 2, 2));
    }
}
