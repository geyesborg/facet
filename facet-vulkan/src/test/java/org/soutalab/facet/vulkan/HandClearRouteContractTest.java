package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
}
