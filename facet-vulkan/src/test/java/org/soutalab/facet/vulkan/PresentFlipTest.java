package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The borrowed-present flip's arithmetic (Neon ruling P21, contract tests 1 and 5): the
 * shared helper every flip seat computes from, pinned at its boundary values - the full
 * rectangle (its own conversion), a partial rectangle, and an empty intersection - plus
 * the readback composition {@code TextureCopyService} performs for a borrowed source
 * (read at the flipped offset, then reverse the rows back to the GL contract).
 */
class PresentFlipTest {

    @Test
    void flipYCoversFullPartialAndEmptyRectangles() {
        // Full height: the whole image flips onto itself.
        assertEquals(0, PresentFlip.flipY(1080, 0, 1080));
        // Partial: rows 100..300 of 1080 land at 1080 - 300.
        assertEquals(780, PresentFlip.flipY(1080, 100, 200));
        // Empty at the top edge and at the bottom edge.
        assertEquals(0, PresentFlip.flipY(1080, 1080, 0));
        assertEquals(1080, PresentFlip.flipY(1080, 0, 0));
        // A one-row strip at the bottom is the top row of the borrowed image.
        assertEquals(1079, PresentFlip.flipY(1080, 0, 1));
    }

    @Test
    void frontFaceInvertsOnlyWhenFlipped() {
        int cw = org.lwjgl.vulkan.VK10.VK_FRONT_FACE_CLOCKWISE;
        int ccw = org.lwjgl.vulkan.VK10.VK_FRONT_FACE_COUNTER_CLOCKWISE;
        assertEquals(cw, PresentFlip.frontFace(cw, false));
        assertEquals(ccw, PresentFlip.frontFace(ccw, false));
        assertEquals(ccw, PresentFlip.frontFace(cw, true));
        assertEquals(cw, PresentFlip.frontFace(ccw, true));
    }

    @Test
    void fragCoordPairIsIdentityOwnedAndMirroredBorrowed() {
        assertEquals(1f, PresentFlip.fragCoordScale(false));
        assertEquals(0f, PresentFlip.fragCoordBias(false, 1080));
        assertEquals(-1f, PresentFlip.fragCoordScale(true));
        assertEquals(1080f, PresentFlip.fragCoordBias(true, 1080));
    }

    @Test
    void flipBlitAxisMirrorsBothEndpoints() {
        assertArrayEquals(new int[] {0, 1080}, PresentFlip.flipBlitAxis(1080, 0, 1080));
        assertArrayEquals(new int[] {780, 980}, PresentFlip.flipBlitAxis(1080, 100, 300));
        // An inverted GL region (y0 > y1, a GL blit that itself flips) stays inverted.
        assertArrayEquals(new int[] {980, 780}, PresentFlip.flipBlitAxis(1080, 300, 100));
    }

    @Test
    void reverseRowsSwapsRowOrderInPlace() {
        int[] pixels = {1, 2, 3, 4, 5, 6};
        PresentFlip.reverseRows(pixels, 2, 3);
        assertArrayEquals(new int[] {5, 6, 3, 4, 1, 2}, pixels);
        // One row and no rows are their own reversal.
        int[] one = {7, 8};
        PresentFlip.reverseRows(one, 2, 1);
        assertArrayEquals(new int[] {7, 8}, one);
        PresentFlip.reverseRows(new int[0], 0, 0);
    }

    /**
     * The borrowed readback composition, end to end on paper rows: the image holds
     * display-order rows (row 0 = the picture's top); a GL rectangle read must come back
     * in GL order (row 0 = the picture's bottom) - read at {@code flipY} and reverse.
     */
    @Test
    void borrowedReadbackCompositionReturnsGlOrder() {
        int height = 4;
        // Display-order image rows: top row first. Each row one pixel wide, value = GL row.
        int[] imageRows = {3, 2, 1, 0};
        // GL rectangle y=1, h=2 covers GL rows 1 and 2.
        int readY = PresentFlip.flipY(height, 1, 2);
        int[] read = {imageRows[readY], imageRows[readY + 1]};
        PresentFlip.reverseRows(read, 1, 2);
        assertArrayEquals(new int[] {1, 2}, read);
    }
}
