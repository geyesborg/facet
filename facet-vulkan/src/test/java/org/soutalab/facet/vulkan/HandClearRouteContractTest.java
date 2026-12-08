package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The refusal-reason classification behind the hand-bracket clear census (q-facet-v040-0773).
 * <p>
 * The census names why the queue did not carry the renderHand bracket's depth clear from the
 * per-reason refusal counters' deltas around the carry call. One carry call increments at most
 * one refusal counter, so exactly one positive delta must name that guard - and a leg that reads
 * "noGroup" has to be able to trust that no other guard fired on the same call. All-zero deltas
 * are the fall-through seat (no counted refusal), reported as "none" rather than guessed.
 */
class HandClearRouteContractTest {

    @Test
    void noGroupDeltaNamesNoGroup() {
        assertEquals("noGroup", Lane2ImmediateRecorder.facet$handClearRefusalReason(0, 0, 0, 0, 0, 0, 1));
    }

    @Test
    void foreignDeltaNamesForeign() {
        assertEquals("foreign", Lane2ImmediateRecorder.facet$handClearRefusalReason(0, 0, 1, 0, 0, 0, 0));
    }

    @Test
    void eachGuardNamesItself() {
        assertEquals("noMask", Lane2ImmediateRecorder.facet$handClearRefusalReason(1, 0, 0, 0, 0, 0, 0));
        assertEquals("busy", Lane2ImmediateRecorder.facet$handClearRefusalReason(0, 1, 0, 0, 0, 0, 0));
        assertEquals("scissor", Lane2ImmediateRecorder.facet$handClearRefusalReason(0, 0, 0, 1, 0, 0, 0));
        assertEquals("noTarget", Lane2ImmediateRecorder.facet$handClearRefusalReason(0, 0, 0, 0, 1, 0, 0));
        assertEquals("rawWrites", Lane2ImmediateRecorder.facet$handClearRefusalReason(0, 0, 0, 0, 0, 1, 0));
    }

    @Test
    void allZeroDeltasAreTheFallThrough() {
        assertEquals("none", Lane2ImmediateRecorder.facet$handClearRefusalReason(0, 0, 0, 0, 0, 0, 0));
    }

    /*
     * Item 29 (a): an uncarried depth-only main clear to a nonzero depth (the first-person
     * hand's depth reset) must keep its position via the deferral onto the next main group -
     * the latch would apply it at the next pass begin, behind the hand draws it was issued
     * to protect, and the hand sinks into a close wall (leg leg773; the ordering-flush form
     * was measured insufficient on leg773-acc-a, a window boundary is not a position inside
     * the pass). The 0.0 plane clear (item 20-\u7d992) takes the same deferral: leg
     * run-jm0777e proved the latch never delivers it to the bracket window the mask, tile
     * and grid draws flush into (pending applied0=0, the bracket plane uniformly 1.0), so
     * the premise that the depth-plane machinery owns its route does not hold.
     */
    @Test
    void nonzeroDepthOnlyMainClearForcesOrderingFlush() {
        assertTrue(Lane2ImmediateRecorder.facet$depthClearForcesOrderingFlush(true, 1.0D));
    }

    @Test
    void zeroDepthPlaneClearAlsoDefers() {
        assertTrue(Lane2ImmediateRecorder.facet$depthClearForcesOrderingFlush(true, 0.0D));
    }

    @Test
    void nonMainOrNonDepthClearKeepsTheLatch() {
        assertFalse(Lane2ImmediateRecorder.facet$depthClearForcesOrderingFlush(false, 1.0D));
    }
}
