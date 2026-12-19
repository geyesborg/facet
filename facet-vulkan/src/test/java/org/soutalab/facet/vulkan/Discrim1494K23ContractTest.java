package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract test for the #1494 K23 downstream-split instruments (PREREG-K23
 * on issue #1494). Executes the probe's pure decision helpers and pins:
 * (1) the post-content Lane 3 sum attributes Lane 3 (DirectGL) draws -
 * which the recorded-draw census cannot see - to the windows after the
 * content window only; (2) the content window's depth declaration text
 * names its loadOp and clear depth, with the NONE form when the window
 * recorded no depth attachment; (3) a tagged occlusion poll replaces the
 * standing tuple, so a value polled one frame late still names the batch
 * it measured.
 */
class Discrim1494K23ContractTest {

    @Test
    void postContentLane3SumsOnlyWindowsAfterContent() {
        long presented = 0x2cfL;
        long[] draws = {0L, 2L, 0L, 0L};
        long[] images = {presented, presented, presented, presented};
        long[] lane3Snaps = {100L, 130L, 160L, 190L};
        // Content window is index 1 (last with draws >= 1 on the presented
        // image). Post-content spans: [160-130) for window 2 up to the next
        // begin, then [now-190) for the last window: 30 + 40 = 70. The
        // content window's own span (130-100) is not post-content.
        assertEquals(70L, Discrim1494PresentProbe.k23PostContentLane3(
                draws, images, lane3Snaps, 4, presented, 230L));
    }

    @Test
    void postContentLane3IsMinusOneWithoutContentWindow() {
        long[] draws = {0L, 0L};
        long[] images = {0x1L, 0x1L};
        long[] lane3Snaps = {5L, 9L};
        assertEquals(-1L, Discrim1494PresentProbe.k23PostContentLane3(
                draws, images, lane3Snaps, 2, 0x1L, 12L));
    }

    @Test
    void postContentLane3IgnoresContentOnAnotherImage() {
        long presented = 0x2cfL;
        long[] draws = {3L, 0L};
        long[] images = {0x999L, presented};
        long[] lane3Snaps = {10L, 20L};
        // The only drawn window targets a different image, so there is no
        // content window on the presented image and no post-content sum.
        assertEquals(-1L, Discrim1494PresentProbe.k23PostContentLane3(
                draws, images, lane3Snaps, 2, presented, 25L));
    }

    @Test
    void contentDepthTextNamesLoadOpAndClearDepth() {
        assertEquals("CLEAR/1.0", Discrim1494PresentProbe.k23DepthText(
                Discrim1494PresentProbe.LOADOP_CLEAR, 1000));
        assertEquals("LOAD/-1", Discrim1494PresentProbe.k23DepthText(
                Discrim1494PresentProbe.LOADOP_LOAD, -1));
        assertEquals("NONE/-1", Discrim1494PresentProbe.k23DepthText(-1, -1));
    }

    @Test
    void taggedOcclusionReplacesStandingTuple() {
        Discrim1494PresentProbe.applyK23Occlusion(84L, 1074L, 278L, 0L);
        assertEquals("(84,1074,278,0)", Discrim1494PresentProbe.k23OccTupleText());
        Discrim1494PresentProbe.applyK23Occlusion(85L, 900L, 12L, 12345L);
        assertEquals("(85,900,12,12345)", Discrim1494PresentProbe.k23OccTupleText());
        // Restore the unrecorded form for any later test in this JVM.
        Discrim1494PresentProbe.applyK23Occlusion(-1L, -1L, -1L, -1L);
    }
}
