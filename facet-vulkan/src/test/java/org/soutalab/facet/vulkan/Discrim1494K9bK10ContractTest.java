package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract test for the #1494 K9b/K10 instruments (facet-1494k9bk10-1218,
 * PREREG in facet-1494vis-1218/RESULT.md): the per-CB window lookup K9b uses
 * to keep every borrow begin's draw snapshot separate, the batch
 * serial-to-timeline lookup and the present-return completion lookup K10
 * joins against the fold batch, and the begin-CB cross-check difference that
 * names content CBs submitted outside the K7 registry's view. Pure
 * production decisions, no device required.
 */
class Discrim1494K9bK10ContractTest {

    @Test
    void windowIndexOfFindsOnlyTheMatchingCb() {
        long[] cbs = {0x10L, 0x20L, 0x30L};
        assertEquals(0, Discrim1494PresentProbe.windowIndexOf(cbs, 3, 0x10L));
        assertEquals(2, Discrim1494PresentProbe.windowIndexOf(cbs, 3, 0x30L));
        assertEquals(-1, Discrim1494PresentProbe.windowIndexOf(cbs, 3, 0x40L));
        // Entries past the live count are not windows, and a zero handle never opens one.
        assertEquals(-1, Discrim1494PresentProbe.windowIndexOf(cbs, 2, 0x30L));
        assertEquals(-1, Discrim1494PresentProbe.windowIndexOf(cbs, 3, 0L));
    }

    @Test
    void timelineValueForSerialReturnsTheRegisteredValue() {
        long[] serials = {469L, 470L};
        long[] values = {1024L, 1025L};
        assertEquals(1024L, Discrim1494PresentProbe.timelineValueForSerial(serials, values, 2, 469L));
        assertEquals(1025L, Discrim1494PresentProbe.timelineValueForSerial(serials, values, 2, 470L));
    }

    @Test
    void timelineValueForSerialReturnsZeroForUnknownOrInvalidSerials() {
        long[] serials = {469L};
        long[] values = {1024L};
        assertEquals(0L, Discrim1494PresentProbe.timelineValueForSerial(serials, values, 1, 999L));
        assertEquals(0L, Discrim1494PresentProbe.timelineValueForSerial(serials, values, 1, 0L));
        assertEquals(0L, Discrim1494PresentProbe.timelineValueForSerial(serials, values, 0, 469L));
    }

    @Test
    void presentCompletedForSerialSeparatesIncompleteFromComplete() {
        // K10 verdict: completed below the fold batch's timeline value means
        // the fold batch had not completed when its present returned (seat V6).
        long[] serials = {469L};
        long[] values = {1023L};
        assertEquals(1023L, Discrim1494PresentProbe.presentCompletedForSerial(serials, values, 1, 469L));
        assertEquals(-1L, Discrim1494PresentProbe.presentCompletedForSerial(serials, values, 1, 470L));
        assertEquals(-1L, Discrim1494PresentProbe.presentCompletedForSerial(serials, values, 1, 0L));
    }

    @Test
    void crossCheckDiffCountsRegistryInvisibleBeginCbs() {
        assertEquals(0, Discrim1494PresentProbe.crossCheckDiff(2, 2));
        assertEquals(1, Discrim1494PresentProbe.crossCheckDiff(3, 2));
        // A matched count above the registered count cannot make the diff negative.
        assertEquals(0, Discrim1494PresentProbe.crossCheckDiff(2, 3));
        assertEquals(0, Discrim1494PresentProbe.crossCheckDiff(0, 0));
    }

    @Test
    void recordedDrawsSumTheThreeIssuanceSeats() {
        // The K9b snapshot source is the sum of the three per-seat counters;
        // the deltas a leg reads are differences of this total, so the sum
        // itself is the contract.
        long before = DrawCounters.recordedDraws();
        DrawCounters.noteLane1Draw();
        DrawCounters.noteLane2Draw();
        DrawCounters.notePackDraw();
        assertEquals(before + 3L, DrawCounters.recordedDraws());
    }
}
