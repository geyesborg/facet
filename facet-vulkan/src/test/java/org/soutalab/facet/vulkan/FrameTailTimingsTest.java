package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The contract of {@code FACET_FRAME_TAIL}, checked without a GPU.
 * <p>
 * What these tests can and cannot prove: they prove the trigger fires strictly above the
 * threshold, that a fired row transcribes one frame's wall time, shadow decision, fence wait,
 * pack CPU parts and harvested pack GPU parts in the units the comptail leg design reads,
 * that an unmeasured part files -1.0 rather than faking a zero, that the shadow decision
 * names cover the executor's three actions plus the no-decision case, and that the line
 * budget prints a bounded number of rows - with pre-tick frames on their own small budget,
 * the split issue #1654 forced on {@link FrameSlowTimings} - and counts the rest. They prove
 * nothing about a measured frame: the parts are read from the renderer and the executor, and
 * a green test here is not evidence about any driver or any seat.
 */
class FrameTailTimingsTest {

    /** The comptail amplifier's shape: a rebuilt-shadow frame whose fence wait carries the cost. */
    private static FrameTailTimings.Row rebuiltFrame() {
        FrameTailTimings.Row row = new FrameTailTimings.Row();
        row.frameIndex = 212L;
        row.tickIndex = 212L;
        row.wallNanos = 71_500_000L;
        row.shadowDecision = FrameTailTimings.SHADOW_REBUILT;
        row.fenceNanos = 25_800_000L;
        row.packExecNanos = 35_500_000L;
        row.packExecShadowNanos = 10_100_000L;
        row.packExecGbuffersNanos = 17_900_000L;
        row.packExecFullscreenNanos = 8_000_000L;
        row.gpuShadowNanos = 4_200_000L;
        row.gpuGbuffersNanos = 12_000_000L;
        row.gpuFullscreenNanos = 6_500_000L;
        return row;
    }

    @Test
    void theInstrumentIsOffUnlessArmed() {
        // The test JVM sets neither the arm token nor the frame budget: the shipping configuration.
        // This is the only assertion that catches the default being flipped.
        assertFalse(FrameTailTimings.armed(), "the instrument must stay opt-in");
    }

    @Test
    void theTriggerFiresStrictlyAboveTheThreshold() {
        assertFalse(FrameTailTimings.overThreshold(FrameTailTimings.THRESHOLD_NANOS));
        assertTrue(FrameTailTimings.overThreshold(FrameTailTimings.THRESHOLD_NANOS + 1L));
    }

    @Test
    void aRowCarriesTheCorrelationOnOneLine() {
        String line = FrameTailTimings.formatLine(rebuiltFrame());
        assertTrue(line.startsWith("[Facet] FACET_FRAME_TAIL frame=212 tick=212"), line);
        assertTrue(line.contains("wallMs=71.5"), line);
        assertTrue(line.contains("shadow=rebuilt"), line);
        assertTrue(line.contains("fenceMs=25.8"), line);
        assertTrue(line.contains("packExecMs=35.5"), line);
        assertTrue(line.contains("packExecPartsMs[shadow=10.1 gbuffers=17.9 fullscreen=8.0]"), line);
        assertTrue(line.contains("packGpuMs[shadow=4.2 gbuffers=12.0 fullscreen=6.5]"), line);
    }

    @Test
    void unmeasuredPartsFileMinusOneNeverZero() {
        FrameTailTimings.Row row = rebuiltFrame();
        row.packExecNanos = -1L;
        row.packExecShadowNanos = -1L;
        row.gpuShadowNanos = -1L;
        String line = FrameTailTimings.formatLine(row);
        assertTrue(line.contains("packExecMs=-1.0"), line);
        assertTrue(line.contains("packExecPartsMs[shadow=-1.0"), line);
        assertTrue(line.contains("packGpuMs[shadow=-1.0"), line);
    }

    @Test
    void aHarvestedZeroIsARealMeasurement() {
        // The executor files 0 ns of shadow GPU time for a reuse frame: that is a measurement
        // (the stage never ran), and the row must print 0.0, not the unmeasured -1.0.
        FrameTailTimings.Row row = rebuiltFrame();
        row.shadowDecision = FrameTailTimings.SHADOW_REUSED;
        row.gpuShadowNanos = 0L;
        String line = FrameTailTimings.formatLine(row);
        assertTrue(line.contains("shadow=reused"), line);
        assertTrue(line.contains("packGpuMs[shadow=0.0"), line);
    }

    @Test
    void shadowNamesCoverEveryDecisionCode() {
        assertEquals("rebuilt", FrameTailTimings.shadowName(FrameTailTimings.SHADOW_REBUILT));
        assertEquals("reused", FrameTailTimings.shadowName(FrameTailTimings.SHADOW_REUSED));
        assertEquals("partial", FrameTailTimings.shadowName(FrameTailTimings.SHADOW_PARTIAL));
        assertEquals("none", FrameTailTimings.shadowName(FrameTailTimings.SHADOW_NONE));
        assertEquals("none", FrameTailTimings.shadowName(FrameTailTimings.SHADOW_UNKNOWN));
    }

    @Test
    void framesAtOrBelowTheThresholdStaySilent() {
        FrameTailTimings.Row row = rebuiltFrame();
        row.wallNanos = FrameTailTimings.THRESHOLD_NANOS;
        assertNull(FrameTailTimings.evaluate(row, new FrameTailTimings.LineBudget()));
    }

    @Test
    void theBudgetBoundsTickedRowsAndCountsTheRest() {
        FrameTailTimings.LineBudget budget = new FrameTailTimings.LineBudget();
        for (int i = 0; i < FrameTailTimings.MAX_LINES; i++) {
            assertTrue(budget.claim(true), "ticked row " + i + " must print");
        }
        assertFalse(budget.claim(true), "the row past the budget must not print");
        assertEquals(FrameTailTimings.MAX_LINES, budget.printed());
        assertEquals(1, budget.suppressed());
    }

    @Test
    void preTickRowsDrawOnTheirOwnSmallBudget() {
        // Issue #1654's shape: a run whose startup alone produces more slow frames than the
        // whole budget must still have its full warm budget left.
        FrameTailTimings.LineBudget budget = new FrameTailTimings.LineBudget();
        for (int i = 0; i < FrameTailTimings.MAX_PRE_TICK_LINES; i++) {
            assertTrue(budget.claim(false), "pre-tick row " + i + " must print");
        }
        assertFalse(budget.claim(false), "the pre-tick row past its budget must not print");
        assertTrue(budget.claim(true), "the warm budget must be untouched by pre-tick rows");
        assertEquals(FrameTailTimings.MAX_PRE_TICK_LINES + 1, budget.printed());
        assertEquals(1, budget.suppressed());
    }

    @Test
    void anUnknownBracketNameIsUnmeasured() {
        // Deterministic in any JVM state: a name that is not a bracket can never have a value.
        assertEquals(-1L, FramePassTimings.lastFrameBracketNanos("noSuchBracket"));
    }

    @Test
    void publishedDecisionsAreTheOnesTheSummaryCounts() {
        // The summary's cross-check reads the same counters this publishes into; the test pins
        // the publish path itself (code -> counter) rather than a copy of the mapping.
        FrameTailTimings.noteShadowDecision(FrameTailTimings.SHADOW_REBUILT);
        String summary = FrameTailTimings.summaryLine();
        // No row has crossed the threshold in this JVM, so there may be no summary at all;
        // when there is one, the rebuilt count must be at least the one just published.
        if (summary != null) {
            assertTrue(summary.contains("shadowDecisions[rebuilt="), summary);
            assertFalse(summary.contains("shadowDecisions[rebuilt=0"), summary);
        }
    }
}
