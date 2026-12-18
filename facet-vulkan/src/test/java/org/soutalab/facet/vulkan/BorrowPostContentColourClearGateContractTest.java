package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The borrow clear gate's decision table (#1494 seat G'). The leg2180 discrimination leg
 * (single run, no re-roll) measured the pause-open pure-black frame's interval carrying two
 * post-begin {@code vkCmdClearColorImage} recordings against the borrowed image from
 * {@code GllessFrameTarget.applyGameClears}, and no other interval in the run carrying that
 * signature. The gate is the production form of that finding: with a present borrow live, a
 * game colour clear that lands after the borrow's own initial clear - or after content passes
 * began recording into the borrowed image - is dropped, because recording it erases the frame's
 * content out of the image the present serves. The decision is a pure function of the four
 * facts the seat reads, so the whole table is contract-tested here without a device.
 */
class BorrowPostContentColourClearGateContractTest {

    @Test
    void theInitialisationClearIsNeverSuppressed() {
        // First clear of an image that was never cleared: it initialises an undefined
        // image, it does not erase content - exempt whatever the other facts say.
        assertFalse(GllessFrameTarget.facet$suppressBorrowPostContentColourClear(
                true, true, true, true));
        assertFalse(GllessFrameTarget.facet$suppressBorrowPostContentColourClear(
                true, true, false, false));
    }

    @Test
    void noBorrowLiveMeansNoSuppression() {
        // The owned image's clears are the game's own business; the gate exists only
        // for the borrowed image the present serves.
        assertFalse(GllessFrameTarget.facet$suppressBorrowPostContentColourClear(
                false, false, true, true));
        assertFalse(GllessFrameTarget.facet$suppressBorrowPostContentColourClear(
                false, false, false, false));
    }

    @Test
    void theBorrowsOwnInitialClearProceeds() {
        // Borrow live, but neither its initial clear recorded nor any content begun:
        // this clear is the borrow's initial clear, the frame's legitimate wipe.
        assertFalse(GllessFrameTarget.facet$suppressBorrowPostContentColourClear(
                false, true, false, false));
    }

    @Test
    void aSecondClearAfterTheInitialOneIsSuppressed() {
        // The leg2180 shape: the borrow's initial clear already recorded, and a later
        // game colour clear lands in the same borrow.
        assertTrue(GllessFrameTarget.facet$suppressBorrowPostContentColourClear(
                false, true, true, false));
        assertTrue(GllessFrameTarget.facet$suppressBorrowPostContentColourClear(
                false, true, true, true));
    }

    @Test
    void aClearAfterContentBeganWithoutAClearIsSuppressed() {
        // A frame that drew into the borrow without clearing first (the
        // frames-without-clear shape) is protected the same way: the content is
        // already in the image, so a late clear would erase it.
        assertTrue(GllessFrameTarget.facet$suppressBorrowPostContentColourClear(
                false, true, false, true));
    }
}
