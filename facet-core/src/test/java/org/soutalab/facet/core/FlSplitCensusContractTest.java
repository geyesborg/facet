package org.soutalab.facet.core;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the #1735 flSplit instrument (issue #1735, comment 7721445648):
 * the A/B/C split inside one Fairy Lights Fastener drive. Executes
 * {@link FlSplitCensus} directly: notes count only inside an open window, the
 * path-C residual is the drive total minus the two inclusive inner times
 * (clamped at zero), a nested open does not reset the outer window, and the
 * cumulative totals are the sum of the closed windows.
 */
final class FlSplitCensusContractTest {

    @BeforeEach
    void reset() {
        FlSplitCensus.reset();
    }

    @AfterEach
    void resetAfter() {
        FlSplitCensus.reset();
    }

    @Test
    void notesOutsideAWindowAreIgnored() {
        FlSplitCensus.noteCallList(1_000_000L);
        FlSplitCensus.noteImmediateVerts(42, 2_000_000L);
        assertFalse(FlSplitCensus.windowOpen());
        assertArrayEquals(new long[6], FlSplitCensus.totals());
        // Closing with no window open is a no-op, not a phantom window.
        assertArrayEquals(new long[5], FlSplitCensus.endWindow(9_000_000L));
        assertArrayEquals(new long[6], FlSplitCensus.totals());
    }

    @Test
    void windowSplitIsDriveTotalMinusTheTwoInnerTimes() {
        FlSplitCensus.beginWindow();
        assertTrue(FlSplitCensus.windowOpen());
        FlSplitCensus.noteCallList(1_000_000L);
        FlSplitCensus.noteCallList(500_000L);
        FlSplitCensus.noteImmediateVerts(120, 2_000_000L);
        long[] split = FlSplitCensus.endWindow(10_000_000L);
        assertFalse(FlSplitCensus.windowOpen());
        // A: 2 reaches, 1.5 ms. B: 120 verts, 2 ms. C: 10 - 1.5 - 2 = 6.5 ms.
        assertArrayEquals(new long[]{2L, 1_500_000L, 120L, 2_000_000L, 6_500_000L}, split);
        assertArrayEquals(new long[]{1L, 2L, 1_500_000L, 120L, 2_000_000L, 6_500_000L},
                FlSplitCensus.totals());
    }

    @Test
    void selfResidualClampsAtZeroWhenInnerTimesExceedTheDriveTotal() {
        FlSplitCensus.beginWindow();
        FlSplitCensus.noteCallList(8_000_000L);
        FlSplitCensus.noteImmediateVerts(7, 5_000_000L);
        long[] split = FlSplitCensus.endWindow(10_000_000L);
        assertEquals(0L, split[4], "inclusive inner spans may sum past the total; C never goes negative");
    }

    @Test
    void nestedOpenDoesNotResetTheOuterWindow() {
        FlSplitCensus.beginWindow();
        FlSplitCensus.noteCallList(1_000_000L);
        FlSplitCensus.beginWindow();
        FlSplitCensus.noteImmediateVerts(3, 1_000_000L);
        long[] split = FlSplitCensus.endWindow(4_000_000L);
        assertArrayEquals(new long[]{1L, 1_000_000L, 3L, 1_000_000L, 2_000_000L}, split);
    }

    @Test
    void totalsAccumulateAcrossWindows() {
        FlSplitCensus.beginWindow();
        FlSplitCensus.noteCallList(1_000_000L);
        FlSplitCensus.endWindow(3_000_000L);
        FlSplitCensus.beginWindow();
        FlSplitCensus.noteImmediateVerts(10, 1_000_000L);
        FlSplitCensus.endWindow(2_000_000L);
        assertArrayEquals(new long[]{2L, 1L, 1_000_000L, 10L, 1_000_000L, 3_000_000L},
                FlSplitCensus.totals());
    }
}
