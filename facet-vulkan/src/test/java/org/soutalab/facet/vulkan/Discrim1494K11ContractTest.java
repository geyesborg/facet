package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract test for the #1494 K11 instrument (facet-1494k11-1218, PREREG in
 * facet-1494nextseat2-1218/RESULT.md): the per-CB recorded-draw attribution
 * in {@link DrawCounters} (the record-time side of the K11 table), the
 * submission classification of a target CB's batch against the fold batch,
 * and the pre-registered verdict bands. Pure production decisions, no
 * device required.
 */
class Discrim1494K11ContractTest {

    @Test
    void cbAttributionCreditsOnlyTheNamedCb() {
        long cbA = 0xA110L;
        long cbB = 0xB220L;
        long baseA = DrawCounters.recordedDrawsForCb(cbA);
        long baseB = DrawCounters.recordedDrawsForCb(cbB);
        DrawCounters.noteLane1Draw(cbA);
        DrawCounters.noteLane2Draw(cbA);
        DrawCounters.notePackDraw(cbB);
        assertEquals(baseA + 2, DrawCounters.recordedDrawsForCb(cbA));
        assertEquals(baseB + 1, DrawCounters.recordedDrawsForCb(cbB));
        // A CB that was never credited reads zero, and a zero handle never matches.
        assertEquals(0L, DrawCounters.recordedDrawsForCb(0xC330L));
        assertEquals(0L, DrawCounters.recordedDrawsForCb(0L));
    }

    @Test
    void cbAttributionKeepsTheGlobalRecordedTotal() {
        long before = DrawCounters.recordedDraws();
        DrawCounters.noteLane1Draw(0xD440L);
        DrawCounters.noteLane2Draw();
        assertEquals(before + 2, DrawCounters.recordedDraws());
    }

    @Test
    void classifyK11BatchSplitsSubmittedNeverAndLate() {
        // Submitted in the fold batch or an earlier one.
        assertEquals(0, Discrim1494PresentProbe.classifyK11Batch(469L, 469L));
        assertEquals(0, Discrim1494PresentProbe.classifyK11Batch(460L, 469L));
        // No fold recorded yet: any real submission counts as submitted.
        assertEquals(0, Discrim1494PresentProbe.classifyK11Batch(12L, 0L));
        // Never submitted.
        assertEquals(1, Discrim1494PresentProbe.classifyK11Batch(0L, 469L));
        assertEquals(1, Discrim1494PresentProbe.classifyK11Batch(-1L, 469L));
        // Submitted only after the fold batch.
        assertEquals(2, Discrim1494PresentProbe.classifyK11Batch(470L, 469L));
    }

    @Test
    void k11BandFollowsThePreregisteredBands() {
        // All zero: the instrument saw nothing, the leg must not judge.
        assertEquals("INSTRUMENT_FAIL", Discrim1494PresentProbe.k11Band(0, 0, 0, 0, 0));
        assertEquals("INSTRUMENT_FAIL", Discrim1494PresentProbe.k11Band(0, 0, 0, 0, 5));
        // Submitted target draws with no uncounted writer: the gap is rejected.
        assertEquals("RESIDUAL_REJECTED", Discrim1494PresentProbe.k11Band(3, 0, 0, 0, 0));
        assertEquals("RESIDUAL_REJECTED", Discrim1494PresentProbe.k11Band(3, 2, 1, 1, 0));
        // Submitted, but an uncounted writer also fired: rejection is withheld.
        assertEquals("SUBMITTED_WITH_UNCOUNTED_WRITERS",
                Discrim1494PresentProbe.k11Band(3, 0, 0, 0, 1));
        // Nothing submitted: other-target only, submission-gap only, or mixed.
        assertEquals("OTHER_TARGET", Discrim1494PresentProbe.k11Band(0, 0, 4, 0, 0));
        assertEquals("NOT_SUBMITTED", Discrim1494PresentProbe.k11Band(0, 2, 0, 0, 0));
        assertEquals("NOT_SUBMITTED", Discrim1494PresentProbe.k11Band(0, 0, 0, 2, 0));
        assertEquals("MIXED_TARGET_AND_SUBMISSION_GAP",
                Discrim1494PresentProbe.k11Band(0, 1, 1, 0, 0));
    }
}
