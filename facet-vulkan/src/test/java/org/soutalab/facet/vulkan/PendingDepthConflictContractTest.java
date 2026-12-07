package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The pending-depth conflict table behind the carry refusal (q-facet-v040-0769 fix).
 * <p>
 * A depth clear the queue refused lives in the stub's single pending record (one mask, one
 * last-issue depth snapshot) until the next window acquire. A later main clear that names
 * depth with a different value must not be carried: its recording would refresh the snapshot
 * and its reservation would consume the whole pending mask, annihilating the earlier clear
 * whose draws are still queued between the two - measured on leg jm0769 as JourneyMap's 0.0
 * minimap plane clear issuing 663 times (JM-attributable) and being applied at 0.0 zero times.
 * Each row of the table is one term of the conjunction.
 */
class PendingDepthConflictContractTest {

    /** The measured seat: a main 0.0 depth clear pending, the frame-start 0x4100 at 1.0 arrives. */
    @Test
    void conflictsWhenPendingDepthDiffers() {
        assertTrue(Lane2ImmediateRecorder.facet$pendingDepthConflicts(
                0x0100, true, 0.0D, 1.0D, 0x4100));
    }

    /** Same value: the incoming clear may carry; the pending bit is its own value anyway. */
    @Test
    void noConflictWhenValuesAgree() {
        assertFalse(Lane2ImmediateRecorder.facet$pendingDepthConflicts(
                0x0100, true, 1.0D, 1.0D, 0x4100));
        assertFalse(Lane2ImmediateRecorder.facet$pendingDepthConflicts(
                0x0100, true, 0.0D, 0.0D, 0x0100));
    }

    /** Nothing pending: nothing to annihilate. */
    @Test
    void noConflictWhenNothingPending() {
        assertFalse(Lane2ImmediateRecorder.facet$pendingDepthConflicts(
                0, true, 0.0D, 1.0D, 0x4100));
    }

    /** A pending colour-only clear has no depth value to lose. */
    @Test
    void noConflictWhenPendingNamesNoDepth() {
        assertFalse(Lane2ImmediateRecorder.facet$pendingDepthConflicts(
                0x4000, true, 0.0D, 1.0D, 0x4100));
    }

    /** An incoming colour-only clear never touches the depth snapshot. */
    @Test
    void noConflictWhenIncomingNamesNoDepth() {
        assertFalse(Lane2ImmediateRecorder.facet$pendingDepthConflicts(
                0x0100, true, 0.0D, 1.0D, 0x4000));
    }

    /** A foreign pending clear belongs to another image; the main route must not order it. */
    @Test
    void noConflictWhenPendingIsForeign() {
        assertFalse(Lane2ImmediateRecorder.facet$pendingDepthConflicts(
                0x0100, false, 0.0D, 1.0D, 0x4100));
    }
}
