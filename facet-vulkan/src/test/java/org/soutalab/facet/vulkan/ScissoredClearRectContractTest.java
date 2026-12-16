package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1822: GL clips {@code glClear} by the scissor test, so an off-target clear issued under an
 * applying scissor must erase the box's texels and no others.
 * <p>
 * What these tests prove: the clear carries the scissor it was issued under
 * ({@link QueuedClear#issued}, the capture the off-target clear route builds its queued and
 * in-pass clears through), and the rect the in-pass replay records - for both the native
 * {@code vkCmdClearAttachments} and the masked draw - is the issue-time box clipped to the
 * attachment ({@link QueuedClear#clearRectInto}), with the borrowed-present flip applied the way
 * the group scissor issuance applies it. Before the fix every replay used {@code 0, 0, w, h},
 * so each scissored case below would have answered the full extent. They prove nothing about a
 * recorded frame.
 */
class ScissoredClearRectContractTest {

    private static final int W = 640;
    private static final int H = 480;

    private static int[] rect(QueuedClear clear, int width, int height, boolean flipped) {
        return clear.clearRectInto(width, height, flipped, new int[4]);
    }

    private static QueuedClear scissored(int x, int y, int w, int h) {
        return new QueuedClear(0x4100, new float[4], 1.0D, 0xF, 0, true, x, y, w, h);
    }

    private static final int[] EMPTY = {0, 0, 0, 0};

    // ------------------------------------------------------------ unscissored

    @Test
    void anUnscissoredClearCoversTheWholeExtent() {
        QueuedClear clear = new QueuedClear(0x4100, new float[4], 1.0D, 0xF);
        assertFalse(clear.scissorEnabled, "the existing constructors build an unclipped clear");
        assertArrayEquals(new int[] {0, 0, W, H}, rect(clear, W, H, false));
        assertArrayEquals(new int[] {0, 0, W, H}, rect(clear, W, H, true),
                "the full rect is its own flip");
    }

    @Test
    void aDisabledScissorIgnoresTheBoxItCarries() {
        QueuedClear clear = new QueuedClear(0x4000, new float[4], 1.0D, 0xF, 0, false, 10, 20, 30, 40);
        assertArrayEquals(new int[] {0, 0, W, H}, rect(clear, W, H, false),
                "a box set while the test is off does not clip the clear");
    }

    // ------------------------------------------------------------ scissored, GL order

    @Test
    void aBoxInsideTheExtentIsTheRect() {
        assertArrayEquals(new int[] {100, 50, 200, 120}, rect(scissored(100, 50, 200, 120), W, H, false));
    }

    @Test
    void aBoxCoveringTheWholeExtentIsTheExtent() {
        assertArrayEquals(new int[] {0, 0, W, H}, rect(scissored(0, 0, W, H), W, H, false));
        assertArrayEquals(new int[] {0, 0, W, H}, rect(scissored(-5, -5, W + 10, H + 10), W, H, false),
                "a box larger than the attachment clips to it");
    }

    @Test
    void aBoxPastTheLeftEdgeIsClipped() {
        assertArrayEquals(new int[] {0, 50, 90, 100}, rect(scissored(-10, 50, 100, 100), W, H, false));
    }

    @Test
    void aBoxPastTheBottomEdgeIsClipped() {
        assertArrayEquals(new int[] {50, 0, 100, 70}, rect(scissored(50, -30, 100, 100), W, H, false));
    }

    @Test
    void aBoxPastTheRightEdgeIsClipped() {
        assertArrayEquals(new int[] {600, 50, 40, 100}, rect(scissored(600, 50, 100, 100), W, H, false));
    }

    @Test
    void aBoxPastTheTopEdgeIsClipped() {
        assertArrayEquals(new int[] {50, 400, 100, 80}, rect(scissored(50, 400, 100, 100), W, H, false));
    }

    @Test
    void aNegativeOriginOnBothAxesIsClippedToTheCorner() {
        assertArrayEquals(new int[] {0, 0, 15, 25}, rect(scissored(-20, -10, 35, 35), W, H, false));
    }

    @Test
    void aBoxWhollyOutsideClearsNothing() {
        assertArrayEquals(EMPTY, rect(scissored(W, 0, 10, 10), W, H, false), "right of the extent");
        assertArrayEquals(EMPTY, rect(scissored(0, H, 10, 10), W, H, false), "above the extent");
        assertArrayEquals(EMPTY, rect(scissored(-50, 10, 50, 10), W, H, false), "left, touching edge");
        assertArrayEquals(EMPTY, rect(scissored(10, -50, 10, 50), W, H, false), "below, touching edge");
        assertArrayEquals(EMPTY, rect(scissored(W, 0, 10, 10), W, H, true), "flip keeps empty empty");
    }

    @Test
    void aZeroSizeBoxClearsNothing() {
        assertArrayEquals(EMPTY, rect(scissored(10, 10, 0, 50), W, H, false), "zero width");
        assertArrayEquals(EMPTY, rect(scissored(10, 10, 50, 0), W, H, false), "zero height");
        assertArrayEquals(EMPTY, rect(scissored(10, 10, 0, 0), W, H, false), "zero both");
    }

    @Test
    void anOverflowingBoxDoesNotWrap() {
        assertArrayEquals(new int[] {10, 20, W - 10, H - 20},
                rect(scissored(10, 20, Integer.MAX_VALUE, Integer.MAX_VALUE), W, H, false),
                "x + width past Integer.MAX_VALUE still clips to the extent");
    }

    @Test
    void anEmptyExtentClearsNothing() {
        assertArrayEquals(EMPTY, rect(scissored(0, 0, 10, 10), 0, H, false));
        assertArrayEquals(EMPTY, rect(new QueuedClear(0x4000, new float[4], 1.0D), W, 0, false));
    }

    // ------------------------------------------------------------ flip (borrowed present image)

    @Test
    void aFlippedTargetTakesTheBoxInDisplayRows() {
        // The same conversion facet$issueViewportScissor gives a scissored draw: GL rows
        // y..y+h of a display-order image are display rows H-(y+h)..H-y.
        assertArrayEquals(new int[] {100, H - (50 + 120), 200, 120},
                rect(scissored(100, 50, 200, 120), W, H, true));
        assertEquals(PresentFlip.flipY(H, 50, 120), rect(scissored(100, 50, 200, 120), W, H, true)[1]);
    }

    @Test
    void aFlippedTargetFlipsTheClippedBoxNotTheRawOne() {
        // Clipped to GL rows 0..70 first, then flipped: display rows 410..480.
        assertArrayEquals(new int[] {50, H - 70, 100, 70}, rect(scissored(50, -30, 100, 100), W, H, true));
        // Clipped to GL rows 400..480, then flipped: display rows 0..80.
        assertArrayEquals(new int[] {50, 0, 100, 80}, rect(scissored(50, 400, 100, 100), W, H, true));
    }

    @Test
    void theRectIsWrittenIntoTheCallersArray() {
        int[] out = new int[4];
        assertSame(out, scissored(1, 2, 3, 4).clearRectInto(W, H, false, out));
    }

    // ------------------------------------------------------------ issue-time capture

    @Test
    void theIssuedClearCarriesTheLiveScissorVerbatim() {
        NativeRasterState raster = NativeRasterState.current();
        boolean savedTest = raster.scissorTest();
        int sx = raster.scissorX();
        int sy = raster.scissorY();
        int sw = raster.scissorWidth();
        int sh = raster.scissorHeight();
        try {
            raster.scissor(-7, 33, 120, 0);
            raster.scissorTest(true);
            float[] rgba = {0.25F, 0.5F, 0.75F, 1F};
            QueuedClear clear = QueuedClear.issued(0x4100, rgba, 0.5D, 0x3, raster);
            assertTrue(clear.scissorEnabled, "an enabled test with a set box applies");
            assertEquals(-7, clear.scissorX);
            assertEquals(33, clear.scissorY);
            assertEquals(120, clear.scissorWidth);
            assertEquals(0, clear.scissorHeight, "the box is carried as issued, not pre-clipped");
            assertEquals(0x4100, clear.mask);
            assertSame(rgba, clear.rgba);
            assertEquals(0.5D, clear.depth);
            assertEquals(0x3, clear.channelMask);

            // The game moves the scissor on after the clear: the queued clear keeps its own.
            raster.scissor(0, 0, 1, 1);
            raster.scissorTest(false);
            assertEquals(-7, clear.scissorX);
            assertTrue(clear.scissorEnabled);

            QueuedClear unclipped = QueuedClear.issued(0x4000, new float[4], 1.0D, 0xF, raster);
            assertFalse(unclipped.scissorEnabled, "a disabled test does not clip the clear");
            assertArrayEquals(new int[] {0, 0, W, H}, rect(unclipped, W, H, false));
        } finally {
            raster.scissor(sx, sy, sw, sh);
            raster.scissorTest(savedTest);
        }
    }
}
