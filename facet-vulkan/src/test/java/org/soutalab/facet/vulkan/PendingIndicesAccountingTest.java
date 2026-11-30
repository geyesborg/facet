package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The accept path's flush bound, checked without a device.
 * <p>
 * {@code pendingImmediateIndices} is incremented by the index count of every counted batch and read against
 * {@code IMMEDIATE_FLUSH_INDICES} to bound how much geometry a window holds before it is drawn. The draw side
 * subtracted every drawn group's index count, including the model-run groups whose indices the accept path never
 * added - the baseline verify line carries {@code pendingImmediateIndices=-3168} beside {@code modelDraws=88}. A
 * negative counter can never reach the threshold, so the bound was dead rather than tight, and the pending geometry
 * was unbounded until the next ordering flush. Flight A1 put a second family on the never-counted side - a
 * retained group accepted under {@code -Dfacet.vulkan.retainedIndexFlushExempt} - and it goes through the same
 * parameter, so the same one-sided mistake is available to it; the cases below cover both families.
 * <p>
 * What these tests can prove: the arithmetic of the two cases. They prove nothing about a frame - a green test here
 * is not evidence that any window was bounded.
 */
class PendingIndicesAccountingTest {

    @Test
    void aCountedGroupIsSubtracted() {
        assertEquals(900, Lane2ImmediateRecorder.facet$pendingIndicesAfterDraw(1000, false, 100),
                "a group the accept path counted gives its indices back when it is drawn");
    }

    @Test
    void aModelRunIsNotSubtracted() {
        // The defect: the replay's indices were never added, so subtracting them drove the counter negative.
        assertEquals(1000, Lane2ImmediateRecorder.facet$pendingIndicesAfterDraw(1000, true, 100),
                "a model-run group was never counted, so drawing it must leave the counter alone");
    }

    @Test
    void aModelRunCannotDriveTheCounterNegative() {
        int pending = 0;
        for (int i = 0; i < 32; i++) {
            pending = Lane2ImmediateRecorder.facet$pendingIndicesAfterDraw(pending, true, 99);
        }
        assertEquals(0, pending, "32 model runs on an empty queue leave the bound where it was");
        assertTrue(pending >= 0, "and never below zero, which is what made the threshold unreachable");
    }

    @Test
    void anExemptRetainedGroupIsNotSubtracted() {
        // Flight A1: the accept path skipped this group's indices under the exemption, so the draw side must
        // skip them too - the same never-counted case as a model run, reached through the group's stamp.
        assertEquals(1000, Lane2ImmediateRecorder.facet$pendingIndicesAfterDraw(1000, true, 100),
                "an exempt retained group was never counted, so drawing it must leave the counter alone");
    }

    @Test
    void countedAndNeverCountedDrawsInterleavedDrainExactly() {
        int pending = 0;
        pending += 100; // a counted transient batch is accepted
        // an exempt retained batch is accepted: the accept path adds nothing for it
        pending = Lane2ImmediateRecorder.facet$pendingIndicesAfterDraw(pending, true, 20_736);
        assertEquals(100, pending, "the exempt draw leaves the counted remainder untouched");
        pending = Lane2ImmediateRecorder.facet$pendingIndicesAfterDraw(pending, false, 100);
        assertEquals(0, pending, "the counted draw then drains the counter exactly");
        assertTrue(pending >= 0, "and the interleaving never drove it negative");
    }

    @Test
    void theCountedPathStillReachesZero() {
        int pending = 8192;
        while (pending > 0) {
            pending = Lane2ImmediateRecorder.facet$pendingIndicesAfterDraw(pending, false, 64);
        }
        assertEquals(0, pending, "a queue of counted groups drains exactly");
    }
}
