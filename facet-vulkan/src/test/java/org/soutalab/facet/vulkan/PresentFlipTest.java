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

    /**
     * The negative-height viewport origin: under the Vulkan viewport transform
     * {@code yf = (height / 2) * yd + (y + height / 2)}, a height of {@code -H}
     * maps NDC {@code yd} onto the framebuffer rows {@code [y - H, y]}. The
     * origin must therefore be the GL rectangle's far edge in display order -
     * for the full frame that is the frame height itself, and the covered band
     * is exactly the {@code flipY} band {@code [flipY, flipY + H]}.
     */
    @Test
    void flipViewportYCoversTheFlipYBandFromTheFarEdge() {
        // Full frame (the title-screen / world case): y=0, H=720 -> origin 720,
        // height -720 covers rows [0, 720]. flipY would give 0 and cover [-720, 0].
        assertEquals(720, PresentFlip.flipViewportY(720, 0));
        assertEquals(0, PresentFlip.flipY(720, 0, 720));
        // Partial rectangle: rows 100..300 of 1080 start at flipY 780 and the
        // negative-height viewport covering them originates at 780 + 200 = 980.
        assertEquals(980, PresentFlip.flipViewportY(1080, 100));
        assertEquals(PresentFlip.flipY(1080, 100, 200) + 200,
                PresentFlip.flipViewportY(1080, 100));
        // The band identity holds at the edges too: a one-row strip at the GL
        // bottom (y=0, H=1) is the borrowed image's top row, origin 1080.
        assertEquals(1080, PresentFlip.flipViewportY(1080, 0));
        assertEquals(PresentFlip.flipY(1080, 0, 1) + 1,
                PresentFlip.flipViewportY(1080, 0));
        // An empty rectangle at the GL top edge (y=1080, H=0): both conversions agree.
        assertEquals(0, PresentFlip.flipViewportY(1080, 1080));
        assertEquals(PresentFlip.flipY(1080, 1080, 0),
                PresentFlip.flipViewportY(1080, 1080));
    }

    @Test
    void flipViewportYMapsNdcOntoTheFrameRows() {
        // The Vulkan viewport transform with the issued values, full frame:
        // origin 720, height -720 sends yd=-1 to row 720 and yd=+1 to row 0 -
        // the whole frame, flipped. The old origin (flipY = 0) sent both
        // endpoints to rows <= 0, off the image entirely.
        assertEquals(720f, viewportTransformY(720, -720, -1f));
        assertEquals(0f, viewportTransformY(720, -720, 1f));
        assertEquals(0f, viewportTransformY(0, -720, -1f));
        assertEquals(-720f, viewportTransformY(0, -720, 1f));
        // Partial: GL rows 100..300 of 1080, origin 980, height -200 covers
        // exactly the band [780, 980] (endpoints swap because the height is negative).
        assertEquals(980f, viewportTransformY(980, -200, -1f));
        assertEquals(780f, viewportTransformY(980, -200, 1f));
    }

    @Test
    void flipViewportYFloatFormMatchesForScaledRectangles() {
        assertEquals(720f, PresentFlip.flipViewportY(720f, 0f));
        assertEquals(979.5f, PresentFlip.flipViewportY(1080f, 100.5f));
        assertEquals(PresentFlip.flipViewportY(1080, 100),
                PresentFlip.flipViewportY(1080f, 100f));
    }

    /** The Vulkan spec's viewport transform for the Y axis (Vulkan 1.3, "Viewport Transform"). */
    private static float viewportTransformY(float originY, float height, float yd) {
        return (height / 2f) * yd + (originY + height / 2f);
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
