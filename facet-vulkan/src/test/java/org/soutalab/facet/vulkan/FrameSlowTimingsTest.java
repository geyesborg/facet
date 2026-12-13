package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The contract of {@code FACET_FRAME_SLOW}, checked without a GPU.
 * <p>
 * What these tests can and cannot prove: they prove the trigger fires strictly above the threshold
 * and stays silent at and below it, that a fired line transcribes one frame's wall / CPU / off-CPU /
 * GC parts and the budget's spans in the units the discrimination table reads, that an unmeasured
 * clock files -1.0 rather than faking either an on-CPU or a blocked reading, and that the line
 * budget prints a bounded number of lines and counts the rest. They prove nothing about a measured
 * frame - the parts are read from the renderer, and a green test here is not evidence about any
 * driver or any seat.
 */
class FrameSlowTimingsTest {

    /** The discrimination run's spike shape: 562 ms of which the named spans claimed about 7 ms. */
    private static FrameSlowTimings.Frame spikeFrame() {
        FrameSlowTimings.Frame frame = new FrameSlowTimings.Frame();
        frame.frameIndex = 411L;
        frame.tickIndex = 411L;
        frame.wallNanos = 562_000_000L;
        frame.cpuNanos = 7_200_000L;
        frame.dGcCount = 0L;
        frame.dGcMs = 0L;
        frame.recordNanos = 3_500_000L;
        frame.batchNanos = 500_000L;
        frame.submitNanos = 0L;
        frame.fenceNanos = 0L;
        frame.slotNanos = 0L;
        frame.presentNanos = 100_000L;
        frame.acquireNanos = 0L;
        frame.packRecordNanos = 0L;
        frame.winHeadWorstNanos = 100_000L;
        frame.otherNanos = 557_800_000L;
        frame.outsideNanos = 225_000_000L;
        frame.outsidePacingNanos = 0L;
        frame.outsideEventsNanos = 1_000_000L;
        frame.outsideDisplayNanos = 0L;
        frame.outsideRestNanos = 224_000_000L;
        frame.lastTickNanos = 1_140_000L;
        return frame;
    }

    @Test
    void theInstrumentIsOffUnlessArmed() {
        // The test JVM sets neither the arm token nor the frame budget: the shipping configuration.
        // This is the only assertion that catches the default being flipped.
        assertFalse(FrameSlowTimings.armed(), "the instrument must stay opt-in");
    }

    @Test
    void theTriggerFiresStrictlyAboveTheThreshold() {
        long threshold = FrameSlowTimings.THRESHOLD_NANOS;
        assertFalse(FrameSlowTimings.overThreshold(threshold - 1L), "below the threshold stays silent");
        assertFalse(FrameSlowTimings.overThreshold(threshold), "at the threshold stays silent");
        assertTrue(FrameSlowTimings.overThreshold(threshold + 1L), "above the threshold fires");
    }

    @Test
    void aFrameUnderTheThresholdProducesNoLine() {
        FrameSlowTimings.Frame frame = spikeFrame();
        frame.wallNanos = FrameSlowTimings.THRESHOLD_NANOS;
        String line = FrameSlowTimings.evaluate(frame, new FrameSlowTimings.LineBudget());
        assertNull(line, "a frame at the threshold must not print");
    }

    @Test
    void aSlowFrameLineTranscribesWallCpuGcSpansAndOutside() {
        String line = FrameSlowTimings.evaluate(spikeFrame(), new FrameSlowTimings.LineBudget());
        assertNotNull(line, "a 562 ms frame must print");
        assertTrue(line.contains("FACET_FRAME_SLOW frame=411"), line);
        assertTrue(line.contains("tick=411"), line);
        assertTrue(line.contains("wallMs=562.0"), line);
        assertTrue(line.contains("cpuMs=7.2"), line);
        assertTrue(line.contains("offCpuMs=554.8"), line);
        assertTrue(line.contains("dGc=0/0"), line);
        assertTrue(line.contains("record=3.5"), line);
        assertTrue(line.contains("winHeadWorst=0.1"), line);
        assertTrue(line.contains("otherMs=557.8"), line);
        assertTrue(line.contains("total=225.0"), line);
        assertTrue(line.contains("rest=224.0"), line);
        assertTrue(line.contains("lastTickMs=1.1"), line);
    }

    @Test
    void theOffCpuRemainderIsTheWallMinusTheCpuClock() {
        assertEquals(554_800_000L, FrameSlowTimings.offCpuNanos(562_000_000L, 7_200_000L));
        assertEquals(0L, FrameSlowTimings.offCpuNanos(7_200_000L, 562_000_000L),
                "a CPU reading above the wall (a clock step) floors at zero, never negative");
    }

    @Test
    void anUnmeasuredCpuClockFilesMinusOneRatherThanFakingAReading() {
        assertEquals(-1L, FrameSlowTimings.offCpuNanos(562_000_000L, -1L));
        FrameSlowTimings.Frame frame = spikeFrame();
        frame.cpuNanos = -1L;
        frame.dGcCount = -1L;
        frame.dGcMs = -1L;
        frame.outsideNanos = -1L;
        frame.outsidePacingNanos = -1L;
        frame.outsideEventsNanos = -1L;
        frame.outsideDisplayNanos = -1L;
        frame.outsideRestNanos = -1L;
        frame.lastTickNanos = -1L;
        String line = FrameSlowTimings.formatLine(frame);
        assertTrue(line.contains("cpuMs=-1.0"), line);
        assertTrue(line.contains("offCpuMs=-1.0"), line);
        assertTrue(line.contains("dGc=-1/-1"), line);
        assertTrue(line.contains("total=-1.0"), line);
        assertTrue(line.contains("lastTickMs=-1.0"), line);
    }

    @Test
    void preTickSlowFramesDoNotConsumeTheWarmLineBudget() {
        // The 2026-12-13 tail leg (issue #1654): every printed line was a tick=0 startup frame
        // and no warm frame ever printed, because startup alone exhausted the shared budget.
        FrameSlowTimings.LineBudget budget = new FrameSlowTimings.LineBudget();
        FrameSlowTimings.Frame startup = spikeFrame();
        startup.tickIndex = 0L;
        for (int i = 0; i < FrameSlowTimings.MAX_LINES + 8; i++) {
            FrameSlowTimings.evaluate(startup, budget);
        }
        // printed() sums both budgets, and no ticked frame has been evaluated yet in this test.
        assertEquals(FrameSlowTimings.MAX_PRE_TICK_LINES, budget.printed(),
                "pre-tick frames print only up to their own budget");
        assertNotNull(FrameSlowTimings.evaluate(spikeFrame(), budget),
                "a warm slow frame must still print after a flood of slow startup frames");
    }

    @Test
    void theFiledTickIndexIsTheFrameTailInstrumentsOwnCounter() {
        // The frameTail defect's sibling (issue #1654): the filing path in FrameBudgetTimings
        // sourced this instrument's tick index from TickTimings.currentTickIndex(), which stays
        // 0 while TickTimings' own switches are off - and this instrument arms on its own probe
        // alone, so a frameSlow-only run printed tick=0 on every line and, because the line
        // budget splits on tickIndex > 0, filed every warm frame against the small pre-tick
        // budget. The supply is now FrameTailTimings' own counter: it advances on a world
        // tick's head hook even on this unarmed test JVM, so frames filed with it draw on the
        // warm budget past the pre-tick budget's size.
        FrameTailTimings.tickStarted(true);
        long tickIndex = FrameTailTimings.currentTickIndex();
        assertTrue(tickIndex > 0L, "a world tick must advance the supply counter even unarmed");
        FrameSlowTimings.LineBudget budget = new FrameSlowTimings.LineBudget();
        FrameSlowTimings.Frame frame = spikeFrame();
        frame.tickIndex = tickIndex;
        for (int i = 0; i < FrameSlowTimings.MAX_PRE_TICK_LINES + 1; i++) {
            assertNotNull(FrameSlowTimings.evaluate(frame, budget),
                    "warm frame " + i + " must draw on the warm budget, not the pre-tick one");
        }
        String line = FrameSlowTimings.formatLine(frame);
        assertTrue(line.contains("tick=" + tickIndex), line);
    }

    @Test
    void theLineBudgetPrintsABoundedNumberAndCountsTheRest() {
        FrameSlowTimings.LineBudget budget = new FrameSlowTimings.LineBudget();
        for (int i = 0; i < FrameSlowTimings.MAX_LINES; i++) {
            assertNotNull(FrameSlowTimings.evaluate(spikeFrame(), budget),
                    "slow frame " + i + " is inside the budget");
        }
        assertNull(FrameSlowTimings.evaluate(spikeFrame(), budget),
                "a slow frame past the budget is counted, not printed");
        assertEquals(FrameSlowTimings.MAX_LINES, budget.printed());
        assertEquals(1, budget.suppressed());
    }
}
