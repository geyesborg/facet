package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the two latent A-B-A reopen defects fixed together: #5110 (a
 * previous-park reopen moves the parked group forward past the intervening group,
 * which the offered-batch disjoint check alone does not justify) and #5111 (the
 * reopen skipped the per-draw state terms both merge predicates enforce). Executes
 * the production decision functions in {@link GuiAbaMergeGate} and judges by their
 * return values; no source scanning.
 */
final class GuiAbaReopenContractTest {

    // #5110: A1 = [0,0,100,100] background panel, B = [10,10,30,30] icon over it,
    // A2 offered at [200,200,300,300], disjoint from B. The offered batch is disjoint
    // from the intervening union, but the parked group's own rectangle is not, so the
    // previous-park disjoint branch must refuse.
    @Test
    void previousParkDisjointBranchNeedsTheParkedRectangleDisjointToo() {
        float[] parked = {0f, 0f, 100f, 100f};
        float[] intervening = {10f, 10f, 30f, 30f};
        float[] offered = {200f, 200f, 300f, 300f};
        boolean offeredDisjoint = GuiAbaMergeGate.rectsDisjoint(offered, intervening);
        boolean parkedDisjoint = GuiAbaMergeGate.rectsDisjoint(parked, intervening);
        assertTrue(offeredDisjoint);
        assertFalse(parkedDisjoint);
        assertFalse(GuiAbaMergeGate.canMergeIntoPreviousSlot(
                true, true, true, false, offeredDisjoint, parkedDisjoint));
        // The newest-park gate would have passed on these same terms: the two gates
        // are different contracts, and only the previous park moves A itself.
        assertTrue(GuiAbaMergeGate.canMergeIntoSecondSlot(
                true, true, true, false, offeredDisjoint));
    }

    @Test
    void previousParkDisjointBranchPassesWhenBothRectanglesAreDisjoint() {
        assertTrue(GuiAbaMergeGate.canMergeIntoPreviousSlot(true, true, true, false, true, true));
    }

    @Test
    void previousParkOrderFreeBranchDoesNotNeedDisjointness() {
        // A1 shares the offered batch's key/state, so the order freedom that covers
        // A2 covers A1's move past B as well.
        assertTrue(GuiAbaMergeGate.canMergeIntoPreviousSlot(true, true, true, true, false, false));
    }

    @Test
    void previousParkUnmeasuredRectangleNeverCountsAsDisjoint() {
        // The recorder passes parkedDisjoint=false for a park whose own rectangle was
        // never captured; the disjoint branch must refuse rather than guess.
        assertFalse(GuiAbaMergeGate.canMergeIntoPreviousSlot(true, true, true, false, true, false));
    }

    @Test
    void previousParkStillNeedsSectionSwitchAndKey() {
        assertFalse(GuiAbaMergeGate.canMergeIntoPreviousSlot(false, true, true, true, true, true));
        assertFalse(GuiAbaMergeGate.canMergeIntoPreviousSlot(true, false, true, true, true, true));
        assertFalse(GuiAbaMergeGate.canMergeIntoPreviousSlot(true, true, false, true, true, true));
    }

    // #5111: A1 parked with scissor [0,0,100,100]; the offer arrives under scissor
    // [200,200,300,300]. The parked capture must not match, or the restore would
    // clip the offered batch with A1's box.
    @Test
    void scissorMovedSinceTheParkDoesNotMatch() {
        int[] parkedBox = {0, 0, 100, 100};
        assertFalse(GuiAbaMergeGate.scissorMatches(true, parkedBox, true, 200, 200, 100, 100));
        assertTrue(GuiAbaMergeGate.scissorMatches(true, parkedBox, true, 0, 0, 100, 100));
    }

    @Test
    void scissorEnableToggleSinceTheParkDoesNotMatch() {
        int[] parkedBox = {0, 0, 100, 100};
        // Same numbers, but the live clip does not apply (test off or no box set).
        assertFalse(GuiAbaMergeGate.scissorMatches(true, parkedBox, false, 0, 0, 100, 100));
        // Parked with no applying clip, offered with one.
        assertFalse(GuiAbaMergeGate.scissorMatches(false, null, true, 0, 0, 100, 100));
        // Neither side applies: the box numbers are not state.
        assertTrue(GuiAbaMergeGate.scissorMatches(false, null, false, 9, 9, 9, 9));
    }

    @Test
    void colourMovedSinceTheParkDoesNotMatch() {
        float[] parked = {1f, 0.5f, 0.25f, 1f};
        assertTrue(GuiAbaMergeGate.colourMatches(parked, 1f, 0.5f, 0.25f, 1f));
        assertFalse(GuiAbaMergeGate.colourMatches(parked, 0f, 0.5f, 0.25f, 1f));
        // A null capture is a difference whenever a colour mirror exists, the merge
        // predicates' own rule.
        assertFalse(GuiAbaMergeGate.colourMatches(null, 1f, 1f, 1f, 1f));
    }

    @Test
    void textureAffineMovedSinceTheParkDoesNotMatch() {
        float[] parked = {1f, 0f, 0f, 1f, 0.5f, 0f};
        float[] same = {1f, 0f, 0f, 1f, 0.5f, 0f};
        float[] scrolled = {1f, 0f, 0f, 1f, 0.75f, 0f};
        assertTrue(GuiAbaMergeGate.affineMatches(true, same, parked));
        assertFalse(GuiAbaMergeGate.affineMatches(true, scrolled, parked));
        // To or from the identity is a move like any other.
        assertFalse(GuiAbaMergeGate.affineMatches(false, null, parked));
        assertFalse(GuiAbaMergeGate.affineMatches(true, same, null));
        assertTrue(GuiAbaMergeGate.affineMatches(false, null, null));
    }

    @Test
    void capturedRowsMovedSinceTheParkDoNotMatch() {
        // The texGen eye rows and the lightmap coordinate pair share this rule.
        float[] parked = {240f, 240f};
        assertTrue(GuiAbaMergeGate.capturedRowsMatch(new float[]{240f, 240f}, parked));
        assertFalse(GuiAbaMergeGate.capturedRowsMatch(new float[]{16f, 240f}, parked));
        assertFalse(GuiAbaMergeGate.capturedRowsMatch(null, parked));
        assertFalse(GuiAbaMergeGate.capturedRowsMatch(new float[]{240f, 240f}, null));
        assertTrue(GuiAbaMergeGate.capturedRowsMatch(null, null));
    }
}
