package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract test for the #1494 discrimination instruments added to
 * {@link Discrim1494PresentProbe} (facet-1494instr-1218): the folded-signal entry
 * naming and the window clear colour naming a discrimination leg reads to separate
 * candidate C1 (attach declaration + black clear passing the untouched gate) from
 * C2 (folded signal attached to an entry that is not the content entry).
 * Pure production decisions, no device required.
 */
class Discrim1494InstrProbeContractTest {

    @Test
    void entryKindNamesFrameSlotEntriesFirst() {
        assertEquals("FRAME_SLOT", Discrim1494PresentProbe.entryKind(true, false, false));
        assertEquals("FRAME_SLOT", Discrim1494PresentProbe.entryKind(true, true, true));
    }

    @Test
    void entryKindNamesExternalTransitionEntries() {
        assertEquals("EXTERNAL", Discrim1494PresentProbe.entryKind(false, true, false));
    }

    @Test
    void entryKindNamesDeferredBatchEntries() {
        assertEquals("DEFERRED_BATCH", Discrim1494PresentProbe.entryKind(false, false, true));
    }

    @Test
    void entryKindNamesPlainEntries() {
        assertEquals("PLAIN", Discrim1494PresentProbe.entryKind(false, false, false));
    }

    @Test
    void seatNameNamesTheK2DeclareAndBeginSeats() {
        assertEquals("LANE1", Discrim1494PresentProbe.seatName(Discrim1494PresentProbe.SEAT_LANE1));
        assertEquals("LANE2", Discrim1494PresentProbe.seatName(Discrim1494PresentProbe.SEAT_LANE2));
        assertEquals("PACK", Discrim1494PresentProbe.seatName(Discrim1494PresentProbe.SEAT_PACK));
        assertEquals("OTHER", Discrim1494PresentProbe.seatName(Discrim1494PresentProbe.SEAT_OTHER));
        assertEquals("OTHER", Discrim1494PresentProbe.seatName(-1));
        assertEquals("OTHER", Discrim1494PresentProbe.seatName(99));
    }

    @Test
    void slotsMatchRequiresBothSlotsKnownAndEqual() {
        // K1 verdict: a folded signal on the presented frame's own slot rejects seat B.
        assertEquals(true, Discrim1494PresentProbe.slotsMatch(2, 2));
        assertEquals(false, Discrim1494PresentProbe.slotsMatch(1, 2));
        assertEquals(false, Discrim1494PresentProbe.slotsMatch(-1, 2));
        assertEquals(false, Discrim1494PresentProbe.slotsMatch(2, -1));
    }

    @Test
    void generationMatchRequiresBothGenerationsKnownAndEqual() {
        // K4 verdict: a folded entry from a previous generation on the same slot
        // (seat C') is named by the mismatch slotsMatch cannot see.
        assertEquals(true, Discrim1494PresentProbe.generationMatch(102L, 102L));
        assertEquals(false, Discrim1494PresentProbe.generationMatch(98L, 102L));
        assertEquals(false, Discrim1494PresentProbe.generationMatch(-1L, 102L));
        assertEquals(false, Discrim1494PresentProbe.generationMatch(102L, -1L));
    }

    @Test
    void beginsAllInGenerationAcquitsOnlyACompleteSingleGenerationSet() {
        // K5 verdict: begins carried over an invalid present (seat E') name a
        // foreign acquire serial; an empty or overflowed set cannot acquit.
        assertEquals(true, Discrim1494PresentProbe.beginsAllInGeneration(
                new long[] {7L}, 1, false, 7L));
        assertEquals(false, Discrim1494PresentProbe.beginsAllInGeneration(
                new long[] {6L, 7L}, 2, false, 7L));
        assertEquals(false, Discrim1494PresentProbe.beginsAllInGeneration(
                new long[] {7L}, 0, false, 7L));
        assertEquals(false, Discrim1494PresentProbe.beginsAllInGeneration(
                new long[] {7L}, 1, true, 7L));
        assertEquals(false, Discrim1494PresentProbe.beginsAllInGeneration(
                new long[] {0L}, 1, false, 0L));
    }

    @Test
    void clearColorTextNamesTheFixedBlackClear() {
        // The C1 hazard shape: a clear-only pass on the borrowed image writes (0,0,0,0).
        assertEquals("(0,0,0,0)", Discrim1494PresentProbe.clearColorText(true));
    }

    @Test
    void clearColorTextNamesLoadAsNoClear() {
        assertEquals("none(load)", Discrim1494PresentProbe.clearColorText(false));
    }

    @Test
    void submittedBatchForReturnsTheLatestSubmissionOfACb() {
        // K7 verdict: a begin CB's submission fact is the LAST batch that
        // submitted its handle; a handle never submitted reads 0 (seat F').
        long[] handles = {10L, 20L, 10L};
        long[] batches = {100L, 101L, 102L};
        assertEquals(102L, Discrim1494PresentProbe.submittedBatchFor(handles, batches, 3, 10L));
        assertEquals(101L, Discrim1494PresentProbe.submittedBatchFor(handles, batches, 3, 20L));
        assertEquals(0L, Discrim1494PresentProbe.submittedBatchFor(handles, batches, 3, 30L));
        assertEquals(0L, Discrim1494PresentProbe.submittedBatchFor(handles, batches, 3, 0L));
    }

    @Test
    void allBeginsSubmittedByAcquitsOnlyACompleteSetAtOrBeforeTheFold() {
        // K7 verdict: seat F' is rejected only when every begin CB is known
        // submitted in a batch at or before the folded batch.
        assertEquals(true, Discrim1494PresentProbe.allBeginsSubmittedBy(
                new long[] {100L, 102L}, 2, false, 102L));
        assertEquals(false, Discrim1494PresentProbe.allBeginsSubmittedBy(
                new long[] {100L, 103L}, 2, false, 102L));
        assertEquals(false, Discrim1494PresentProbe.allBeginsSubmittedBy(
                new long[] {100L, 0L}, 2, false, 102L));
        assertEquals(false, Discrim1494PresentProbe.allBeginsSubmittedBy(
                new long[] {100L}, 1, true, 102L));
        assertEquals(false, Discrim1494PresentProbe.allBeginsSubmittedBy(
                new long[] {}, 0, false, 102L));
    }

    @Test
    void clearKindNameNamesTheK8CensusKinds() {
        assertEquals("ClearColorImage", Discrim1494PresentProbe.clearKindName(
                Discrim1494PresentProbe.CLEAR_COLOR_IMAGE));
        assertEquals("ClearAttachments", Discrim1494PresentProbe.clearKindName(
                Discrim1494PresentProbe.CLEAR_ATTACHMENTS));
        assertEquals("UndefinedBarrier", Discrim1494PresentProbe.clearKindName(
                Discrim1494PresentProbe.UNDEFINED_BARRIER));
    }
}
