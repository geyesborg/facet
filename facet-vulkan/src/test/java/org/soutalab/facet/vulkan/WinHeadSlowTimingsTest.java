package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The contract of {@code FACET_WINHEAD_SLOW}, checked without a GPU.
 * <p>
 * What these tests can and cannot prove: they prove the trigger fires strictly above the threshold and
 * stays silent at and below it, that a fired line transcribes the window's segments and first-use flags
 * in the units the discrimination table reads, that the line budget prints a bounded number of lines and
 * counts the rest, and that the pair-generation delta the R-1 flag stands on cannot go negative. They
 * prove nothing about a measured window - the segments are read from the renderer, and a green test
 * here is not evidence about any driver or any seat.
 */
class WinHeadSlowTimingsTest {

    private static WinHeadSlowTimings.Window window() {
        WinHeadSlowTimings.Window window = new WinHeadSlowTimings.Window();
        window.frameId = 415L;
        window.tick = 415L;
        window.identity = 0x2aL;
        window.chain = true;
        window.hudBack = false;
        window.routeNanos = 300_000L;
        window.pairNanos = 90_000_000L;
        window.syncNanos = 1_000_000L;
        window.transNanos = 2_000_000L;
        window.clearNanos = 500_000L;
        window.fbNanos = 700_000L;
        window.publishNanos = 4_000_000L;
        window.hudNanos = 0L;
        window.pairGenDelta = 2L;
        window.extrasAdded = 1L;
        window.sharedDepthCreated = true;
        window.offTargetCreated = false;
        window.publishedNew = 3L;
        window.groups = 7;
        return window;
    }

    @Test
    void theInstrumentIsOffUnlessArmed() {
        // The test JVM sets neither the arm property nor a frame instrument: the shipping configuration.
        // This is the only assertion that catches the default being flipped.
        assertFalse(WinHeadSlowTimings.armed(), "the instrument must stay opt-in");
    }

    @Test
    void theTriggerFiresStrictlyAboveTheThreshold() {
        long threshold = WinHeadSlowTimings.THRESHOLD_NANOS;
        assertFalse(WinHeadSlowTimings.overThreshold(threshold - 1L), "below the threshold stays silent");
        assertFalse(WinHeadSlowTimings.overThreshold(threshold), "at the threshold stays silent");
        assertTrue(WinHeadSlowTimings.overThreshold(threshold + 1L), "above the threshold fires");
    }

    @Test
    void aWindowUnderTheThresholdProducesNoLine() {
        WinHeadSlowTimings.Capture capture = WinHeadSlowTimings.openCapture();
        capture.noteCounters(10L, 4L);
        String line = WinHeadSlowTimings.evaluate(capture, window(),
                WinHeadSlowTimings.THRESHOLD_NANOS, 10L, 4L);
        assertNull(line, "a window at the threshold must not print");
    }

    @Test
    void aSlowWindowLineTranscribesSegmentsFlagsAndDeltas() {
        WinHeadSlowTimings.Capture capture = WinHeadSlowTimings.openCapture();
        capture.noteCounters(10L, 4L);
        capture.noteTarget(5L, 1, 11);
        String line = WinHeadSlowTimings.evaluate(capture, window(), 104_800_000L, 13L, 6L);
        assertNotNull(line, "a 104.8 ms window head must print");
        assertTrue(line.contains("FACET_WINHEAD_SLOW frame=415"), line);
        assertTrue(line.contains("tick=415"), line);
        assertTrue(line.contains("windowMs=104.8"), line);
        assertTrue(line.contains("identity=0x2a"), line);
        assertTrue(line.contains("chain=1"), line);
        assertTrue(line.contains("hudBack=0"), line);
        // Segments print in microseconds: 90 ms of pair time is 90000, not 90.
        assertTrue(line.contains("route=300"), line);
        assertTrue(line.contains("pair=90000"), line);
        assertTrue(line.contains("sync=1000"), line);
        assertTrue(line.contains("trans=2000"), line);
        assertTrue(line.contains("clear=500"), line);
        assertTrue(line.contains("fb=700"), line);
        assertTrue(line.contains("publish=4000"), line);
        assertTrue(line.contains("hud=0"), line);
        assertTrue(line.contains("flags[pairGenDelta=2 extrasAdded=1 sharedDepthCreated=1"
                + " offTargetCreated=0 publishedNew=3]"), line);
        assertTrue(line.contains("dPipe=3"), line);
        assertTrue(line.contains("dSlab=2"), line);
        assertTrue(line.contains("dGc="), line);
        assertTrue(line.contains("groups=7"), line);
    }

    @Test
    void theWindowTickIsTheFrameTailInstrumentsOwnCounter() {
        // The frameTail/frameSlow defect's last sibling (issue #1654): the recorder sourced
        // this window's tick from TickTimings.currentTickIndex(), which stays 0 while
        // TickTimings' own switches are off - and this instrument arms on its own probe plus
        // a frame instrument alone, independently of those switches, so a winheadSlow-only
        // run printed tick=0 on every line. The supply is now FrameTailTimings' own counter:
        // it advances on a world tick's head hook even on this unarmed test JVM, and a window
        // filed with it prints that value as its tick=.
        long before = FrameTailTimings.currentTickIndex();
        FrameTailTimings.tickStarted(true);
        long tickIndex = FrameTailTimings.currentTickIndex();
        assertEquals(before + 1L, tickIndex,
                "a world tick must advance the supply counter even unarmed");
        WinHeadSlowTimings.Window window = window();
        window.tick = tickIndex;
        String line = WinHeadSlowTimings.formatLine(window, 104_800_000L, 90_000_000L, 0L, 0L, 0L, 0L);
        assertTrue(line.contains("tick=" + tickIndex), line);
    }

    @Test
    void theLineBudgetPrintsBoundedLinesAndCountsTheRest() {
        WinHeadSlowTimings.LineBudget budget = new WinHeadSlowTimings.LineBudget();
        for (int i = 0; i < WinHeadSlowTimings.MAX_LINES; i++) {
            assertTrue(budget.claim(), "line " + i + " is inside the budget");
        }
        assertFalse(budget.claim(), "the first window past the budget is counted, not printed");
        assertFalse(budget.claim(), "and so is every later one");
        assertEquals(WinHeadSlowTimings.MAX_LINES, budget.printed());
        assertEquals(2, budget.suppressed());
    }

    @Test
    void thePairGenerationDeltaNeverGoesNegative() {
        // The steady window's invariant (audit contract (d)): a window whose pair was already steady
        // leaves the generation where it found it, so the delta the R-1 flag prints is 0 - and a read
        // taken across a retirement that already advanced the caller's snapshot must floor at 0 rather
        // than print a negative creation count.
        assertEquals(0L, WinHeadSlowTimings.pairGenerationDelta(7L, 7L),
                "a steady window advances the generation by nothing");
        assertEquals(3L, WinHeadSlowTimings.pairGenerationDelta(7L, 10L),
                "creations and retirements inside the window are the delta");
        assertEquals(0L, WinHeadSlowTimings.pairGenerationDelta(10L, 7L),
                "a backwards read floors at zero");
    }

    @Test
    void gcTotalsAreReadableAndMonotonic() {
        long[] first = WinHeadSlowTimings.gcTotals();
        long[] second = WinHeadSlowTimings.gcTotals();
        assertEquals(2, first.length, "count and time, in that order");
        assertTrue(first[0] >= 0L && first[1] >= 0L, "bean sums are never negative");
        assertTrue(second[0] >= first[0] && second[1] >= first[1],
                "collection totals only ever grow, so a window delta can be taken by subtraction");
    }
}
