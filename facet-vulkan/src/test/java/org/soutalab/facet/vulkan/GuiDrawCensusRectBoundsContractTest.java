/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

/**
 * The rect spec is read from bounds in the raw value instead of a regex
 * split plus a trimmed copy per coordinate. Every spelling the split
 * accepted or refused keeps its answer, including trailing separators
 * (split dropped the trailing empty segments), mixed separators, empty
 * segments, and the overflow edges of the coordinate parse.
 */
class GuiDrawCensusRectBoundsContractTest {

    private static final int[] DEFAULT = {520, 5, 585, 205};
    private static final int[] FULL = {0, 0, 3840, 2160};

    @Test
    void canonicalAndMixedSeparatorsLand() {
        assertArrayEquals(FULL, GuiDrawCensus.parseRect("0x0x3840x2160"));
        assertArrayEquals(FULL, GuiDrawCensus.parseRect("0,0,3840,2160"));
        assertArrayEquals(FULL, GuiDrawCensus.parseRect("0x0,3840x2160"));
        assertArrayEquals(FULL, GuiDrawCensus.parseRect(" 0 x 0 , 3840 x 2160 "));
        assertArrayEquals(new int[]{-10, -20, 30, 40},
                GuiDrawCensus.parseRect("-10x-20x30x40"));
        assertArrayEquals(FULL, GuiDrawCensus.parseRect("+0x+0x+3840x+2160"));
    }

    @Test
    void trailingSeparatorsDropLikeSplit() {
        assertArrayEquals(FULL, GuiDrawCensus.parseRect("0x0x3840x2160x"));
        assertArrayEquals(FULL, GuiDrawCensus.parseRect("0,0,3840,2160,,"));
        assertArrayEquals(FULL, GuiDrawCensus.parseRect("0x0x3840x2160x,x"));
        // A trailing segment with content is a fifth coordinate, not dropped.
        assertArrayEquals(DEFAULT, GuiDrawCensus.parseRect("0x0x3840x2160x "));
        assertArrayEquals(DEFAULT, GuiDrawCensus.parseRect("0x0x3840x2160x0"));
    }

    @Test
    void wrongCountAndEmptySegmentsFallBack() {
        assertArrayEquals(DEFAULT, GuiDrawCensus.parseRect(null));
        assertArrayEquals(DEFAULT, GuiDrawCensus.parseRect(""));
        assertArrayEquals(DEFAULT, GuiDrawCensus.parseRect("x"));
        assertArrayEquals(DEFAULT, GuiDrawCensus.parseRect("xxxx"));
        assertArrayEquals(DEFAULT, GuiDrawCensus.parseRect("0x0x3840"));
        assertArrayEquals(DEFAULT, GuiDrawCensus.parseRect("0x0x3840x"));
        assertArrayEquals(DEFAULT, GuiDrawCensus.parseRect("x0x0x3840"));
        assertArrayEquals(DEFAULT, GuiDrawCensus.parseRect("0xx3840x2160"));
        assertArrayEquals(DEFAULT, GuiDrawCensus.parseRect("0x x3840x2160"));
        assertArrayEquals(DEFAULT, GuiDrawCensus.parseRect("0x0x3840xnope"));
    }

    @Test
    void coordinateOverflowEdgesAreUnchanged() {
        assertArrayEquals(new int[]{0, 0, Integer.MAX_VALUE, 2160},
                GuiDrawCensus.parseRect("0x0x2147483647x2160"));
        assertArrayEquals(new int[]{Integer.MIN_VALUE, 0, 3840, 2160},
                GuiDrawCensus.parseRect("-2147483648x0x3840x2160"));
        assertArrayEquals(DEFAULT, GuiDrawCensus.parseRect("0x0x2147483648x2160"));
        assertArrayEquals(DEFAULT, GuiDrawCensus.parseRect("-2147483649x0x3840x2160"));
        assertArrayEquals(DEFAULT, GuiDrawCensus.parseRect("0x0x9999999999x2160"));
        assertArrayEquals(DEFAULT, GuiDrawCensus.parseRect("0x0x3840x-"));
    }
}
