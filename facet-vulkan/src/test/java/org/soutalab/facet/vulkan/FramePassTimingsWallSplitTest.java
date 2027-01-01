package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The contract of the warm-window wall-clock split and the bracket p50 filing
 * ({@code frameIntervalWarmWallSummary} / {@code frameIntervalWarmPlainPassSummary} in
 * {@code facet-validation.json}).
 * <p>
 * What these tests prove: the wall body reads the row's wall columns (frameWall,
 * interFrameWall, frameIntervalWall) at their p50/p95/worst ranks and reports means that
 * close under the per-frame identity {@code interval(i) == frameWall(i-1) +
 * interFrameWall(i)} - against the predecessor frameWall each row files, including when a
 * class split's predecessors belong to the other class - and the plain summary reports
 * the plain population's p50 beside its p95 for every bracket column. They prove nothing
 * about a measured frame: the rows here are synthetic, and a green test is not evidence
 * about any seat.
 */
class FramePassTimingsWallSplitTest {

    /** Builds rows whose wall columns satisfy the identity exactly, frameWall=i ms, inter=1 ms. */
    private static long[][] wallRows(int frames) {
        long[][] rows = new long[frames][];
        for (int i = 0; i < frames; i++) {
            rows[i] = new long[256];
            long frameWall = (long) (i + 1) * 1_000_000L;
            long inter = 1_000_000L;
            rows[i][FramePassTimings.WALL_COLUMN_FRAME] = frameWall;
            rows[i][FramePassTimings.WALL_COLUMN_INTER] = inter;
            // interval(i) = frameWall(i-1) + interFrameWall(i); frame 0 has no predecessor.
            rows[i][FramePassTimings.WALL_COLUMN_INTERVAL] = (i == 0 ? inter : frameWall - 1_000_000L + inter);
            rows[i][FramePassTimings.WALL_COLUMN_PREV_FRAME] = i == 0 ? 0L : frameWall - 1_000_000L;
        }
        return rows;
    }

    @Test
    void wallSummaryReportsRanksAndClosingMeans() {
        String body = FramePassTimings.wallSummaryBody(wallRows(4), 4);
        assertTrue(body.startsWith("frames=4"), body);
        // frameWall values are 1/2/3/4 ms: p50 rank 4/2=2 -> 3 ms, p95 rank 3 -> 4 ms, worst 4 ms.
        assertTrue(body.contains("frameWall[p50=3000 p95=4000 worst=4000]"), body);
        assertTrue(body.contains("interFrameWall[p50=1000 p95=1000 worst=1000]"), body);
        // Means: frameWall 2500 us, interFrameWall 1000 us, frameIntervalWall 2500 us, and
        // the predecessor population's frameWall (0/1/2/3 ms) 1500 us. The interval mean
        // closes against inter + prevFrameWall exactly (1000 + 1500 = 2500), so the printed
        // closure delta is zero - against the population's own frameWall mean it would
        // trail by the last frame's share (1000 us), which is the shift the identity makes.
        assertTrue(body.contains(
                "wallMean[frameWall=2500 interFrameWall=1000 frameIntervalWall=2500 prevFrameWall=1500]"
                        + " closureDelta=0"), body);
    }

    @Test
    void wallSummaryOfEmptyPopulationIsUnmeasured() {
        assertEquals("frames=0 (us; warm wall split, all frames) unmeasured",
                FramePassTimings.wallSummaryBody(new long[0][], 0));
    }

    @Test
    void wallClassSummarySeparatesTickAndPlainPopulations() {
        boolean[] isTick = {true, true, false, false, false, false};
        long[][] rows = new long[6][];
        for (int i = 0; i < 6; i++) {
            rows[i] = new long[256];
        }
        // Tick frames: frameWall 10/20 ms, interFrameWall 5 ms (the tick rides inside it).
        rows[0][FramePassTimings.WALL_COLUMN_FRAME] = 10_000_000L;
        rows[1][FramePassTimings.WALL_COLUMN_FRAME] = 20_000_000L;
        rows[0][FramePassTimings.WALL_COLUMN_INTER] = 5_000_000L;
        rows[1][FramePassTimings.WALL_COLUMN_INTER] = 5_000_000L;
        // Plain frames: frameWall 1/2/3/4 ms, interFrameWall 1 ms (the acquire wait).
        for (int i = 2; i < 6; i++) {
            rows[i][FramePassTimings.WALL_COLUMN_FRAME] = (long) (i - 1) * 1_000_000L;
            rows[i][FramePassTimings.WALL_COLUMN_INTER] = 1_000_000L;
        }
        // The predecessor term and the interval it closes, per the identity: row 1's
        // predecessor is tick row 0, row 2's is tick row 1 (20 ms - the cross-class term
        // that used to read as a plain-class gap), the rest are the plain frame before.
        long[] prev = {0L, 10_000_000L, 20_000_000L, 1_000_000L, 2_000_000L, 3_000_000L};
        for (int i = 0; i < 6; i++) {
            rows[i][FramePassTimings.WALL_COLUMN_PREV_FRAME] = prev[i];
            rows[i][FramePassTimings.WALL_COLUMN_INTERVAL] =
                    prev[i] + rows[i][FramePassTimings.WALL_COLUMN_INTER];
        }
        String body = FramePassTimings.wallClassSummaryBody(rows, isTick, 6);
        // Tick class: 2 frames, frameWall p50 rank 1 -> 20 ms, interFrameWall flat 5 ms.
        assertTrue(body.startsWith("tick frames=2 (us; warm wall split, tick frames)"), body);
        assertTrue(body.contains("frameWall[p50=20000 p95=20000 worst=20000]"), body);
        assertTrue(body.contains("interFrameWall[p50=5000 p95=5000 worst=5000]"), body);
        // Tick means close against the predecessor term (0/10 ms -> 5000 us), not against
        // the class's own frameWall mean (15000 us): interval 10000 = inter 5000 + prev 5000.
        assertTrue(body.contains(
                "wallMean[frameWall=15000 interFrameWall=5000 frameIntervalWall=10000 prevFrameWall=5000]"
                        + " closureDelta=0"), body);
        // Plain class: 4 frames, frameWall 1/2/3/4 ms -> p50 3 ms, interFrameWall flat 1 ms.
        assertTrue(body.contains("| plain frames=4 (us; warm wall split, plain frames)"), body);
        assertTrue(body.contains("frameWall[p50=3000 p95=4000 worst=4000]"), body);
        assertTrue(body.contains("interFrameWall[p50=1000 p95=1000 worst=1000]"), body);
        // Plain means: interval 7500 = inter 1000 + prev 6500 (the 20 ms tick predecessor
        // of row 2 is inside the plain prev mean, where the identity puts it).
        assertTrue(body.contains(
                "wallMean[frameWall=2500 interFrameWall=1000 frameIntervalWall=7500 prevFrameWall=6500]"
                        + " closureDelta=0"), body);
    }

    @Test
    void wallClassSummaryClosesWhenTickPredecessorsAreTheSlowPlainFrames() {
        // The gate leg7 shape (2026-12-24): tick frames are each preceded by a plain frame
        // slower than the tick frames themselves, so the naive closure (the class's own
        // frameWall mean) shows a large positive gap for the tick class while no time is
        // lost. Plain 10 ms frames and tick 6 ms frames alternate in fours; every row's
        // interval satisfies the identity exactly.
        int frames = 8;
        boolean[] isTick = new boolean[frames];
        long[][] rows = new long[frames][];
        for (int i = 0; i < frames; i++) {
            rows[i] = new long[256];
            isTick[i] = i % 4 == 3;
            rows[i][FramePassTimings.WALL_COLUMN_FRAME] = isTick[i] ? 6_000_000L : 10_000_000L;
            rows[i][FramePassTimings.WALL_COLUMN_INTER] = isTick[i] ? 4_000_000L : 1_000_000L;
            long prevFrameWall = i == 0 ? 0L : rows[i - 1][FramePassTimings.WALL_COLUMN_FRAME];
            rows[i][FramePassTimings.WALL_COLUMN_PREV_FRAME] = prevFrameWall;
            rows[i][FramePassTimings.WALL_COLUMN_INTERVAL] =
                    prevFrameWall + rows[i][FramePassTimings.WALL_COLUMN_INTER];
        }
        String body = FramePassTimings.wallClassSummaryBody(rows, isTick, frames);
        // Tick class (rows 3 and 7): own frameWall mean 6000, inter 4000, but the interval
        // mean is 14000 - the naive gap is +4000 us, exactly the predecessor mean (10000)
        // minus the class's own (6000). Against prevFrameWall the closure is exact.
        assertTrue(body.contains(
                "wallMean[frameWall=6000 interFrameWall=4000 frameIntervalWall=14000 prevFrameWall=10000]"
                        + " closureDelta=0"), body);
        // Plain class (the other six): interval mean 8666 = inter 1000 + prev 7666, where
        // the prev mean mixes plain (10 ms) and tick (6 ms) predecessors and row 0's zero.
        assertTrue(body.contains(
                "wallMean[frameWall=10000 interFrameWall=1000 frameIntervalWall=8666 prevFrameWall=7666]"
                        + " closureDelta=0"), body);
    }

    @Test
    void wallClassSummaryOfAbsentClassIsUnmeasured() {
        boolean[] isTick = {true, true};
        long[][] rows = new long[2][];
        for (int i = 0; i < 2; i++) {
            rows[i] = new long[256];
            rows[i][FramePassTimings.WALL_COLUMN_FRAME] = 1_000_000L;
        }
        String body = FramePassTimings.wallClassSummaryBody(rows, isTick, 2);
        assertTrue(body.contains("plain frames=0 (us; warm wall split, plain frames) unmeasured"), body);
    }

    @Test
    void plainSummaryReportsP50BesideP95AndSkipsTickFrames() {
        boolean[] isTick = {true, false, false, false, false};
        long[][] rows = new long[5][];
        for (int i = 0; i < 5; i++) {
            rows[i] = new long[256];
        }
        rows[0][0] = 999_000_000L;
        for (int i = 1; i < 5; i++) {
            rows[i][0] = (long) i * 10_000_000L;
        }
        String body = FramePassTimings.plainPassSummaryBody(rows, isTick, 5);
        assertTrue(body.startsWith("plainFrames=4"), body);
        // Plain values are 10/20/30/40 ms: p50 rank 4/2=2 -> 30 ms, p95 rank 3 -> 40 ms.
        assertTrue(body.contains(" frame=30000/40000"), body);
        assertTrue(body.contains(" world=0/0"), body);
    }

    @Test
    void guiSplitSeparatesCaptureFramesAndReportsRatio() {
        // One tick frame (excluded), four plain frames: gui 1/2/3 ms non-capture
        // and one 9 ms capture frame (the Step B shape in miniature).
        boolean[] isTick = {true, false, false, false, false};
        boolean[] isCapture = {false, false, false, false, true};
        long[][] rows = new long[5][];
        for (int i = 0; i < 5; i++) {
            rows[i] = new long[256];
        }
        rows[0][5] = 999_000_000L;
        rows[1][5] = 1_000_000L;
        rows[2][5] = 2_000_000L;
        rows[3][5] = 3_000_000L;
        rows[4][5] = 9_000_000L;
        String body = FramePassTimings.plainPassGuiSplitBody(rows, isTick, isCapture, 5);
        assertTrue(body.startsWith("plainFrames=4 captureFrames=1"), body);
        assertTrue(body.contains("captureFrameRatio=0.2500"), body);
        // All: sorted 1/2/3/9 ms -> p50 rank 2 = 3 ms, p95 rank 3 = 9 ms.
        assertTrue(body.contains(" guiAll=3000/9000"), body);
        assertTrue(body.contains(" guiCapture=9000/9000"), body);
        // Non-capture: 1/2/3 ms -> p50 rank 1 = 2 ms, p95 rank 2 = 3 ms.
        assertTrue(body.contains(" guiNonCapture=2000/3000"), body);
    }

    @Test
    void guiSplitWithoutCaptureFramesIsUnmeasuredOnTheCaptureSeries() {
        boolean[] isTick = {false, false};
        boolean[] isCapture = {false, false};
        long[][] rows = new long[2][];
        for (int i = 0; i < 2; i++) {
            rows[i] = new long[256];
            rows[i][5] = 1_000_000L;
        }
        String body = FramePassTimings.plainPassGuiSplitBody(rows, isTick, isCapture, 2);
        assertTrue(body.contains("captureFrameRatio=0.0000"), body);
        assertTrue(body.contains(" guiCapture=unmeasured"), body);
        assertTrue(body.contains(" guiNonCapture=1000/1000"), body);
    }

    @Test
    void tickSummaryReportsP50BesideP95AndSkipsPlainFrames() {
        boolean[] isTick = {false, true, true, true, true};
        long[][] rows = new long[5][];
        for (int i = 0; i < 5; i++) {
            rows[i] = new long[256];
        }
        rows[0][0] = 999_000_000L;
        for (int i = 1; i < 5; i++) {
            rows[i][0] = (long) i * 10_000_000L;
        }
        String body = FramePassTimings.tickPassSummaryBody(rows, isTick, 5);
        assertTrue(body.startsWith("tickFrames=4"), body);
        // Tick values are 10/20/30/40 ms: p50 rank 4/2=2 -> 30 ms, p95 rank 3 -> 40 ms.
        assertTrue(body.contains(" frame=30000/40000"), body);
        assertTrue(body.contains(" world=0/0"), body);
        String p95 = FramePassTimings.tickP95Body(rows, isTick, 5);
        assertTrue(p95.startsWith("tickFrames=4"), p95);
        assertTrue(p95.contains(" frame=40000"), p95);
    }

    @Test
    void tickSummaryOfEmptyPopulationIsUnmeasured() {
        boolean[] isTick = {false, false};
        long[][] rows = new long[2][];
        for (int i = 0; i < 2; i++) {
            rows[i] = new long[256];
        }
        assertEquals("tickFrames=0 (us; tick p50/p95, all brackets) unmeasured",
                FramePassTimings.tickPassSummaryBody(rows, isTick, 2));
    }

    @Test
    void interFrameBreakdownSplitsIntervalAndClosesMeans() {
        boolean[] isTick = {true, true, false, false};
        long[][] rows = new long[4][];
        for (int i = 0; i < 4; i++) {
            rows[i] = new long[256];
        }
        // Tick frames: inter 6 ms = tick 4 ms + present 1 ms + residual 1 ms.
        for (int i = 0; i < 2; i++) {
            rows[i][FramePassTimings.WALL_COLUMN_INTER] = 6_000_000L;
            rows[i][FramePassTimings.WALL_COLUMN_INTER_TICK] = 4_000_000L;
            rows[i][FramePassTimings.WALL_COLUMN_INTER_PRESENT] = 1_000_000L;
        }
        // Plain frames: inter 2 ms = present 1.5 ms + residual 0.5 ms, no tick.
        for (int i = 2; i < 4; i++) {
            rows[i][FramePassTimings.WALL_COLUMN_INTER] = 2_000_000L;
            rows[i][FramePassTimings.WALL_COLUMN_INTER_PRESENT] = 1_500_000L;
        }
        String body = FramePassTimings.interFrameBreakdownSummaryBody(rows, isTick, 4);
        // All frames: means inter 4000 = tick 2000 + present 1250 + residual 750.
        assertTrue(body.contains(
                "breakdownMean[interFrameWall=4000 tickExec=2000 presentWait=1250 residual=750]"), body);
        // Tick class closes on its own: 6000 = 4000 + 1000 + 1000.
        assertTrue(body.contains(
                "breakdownMean[interFrameWall=6000 tickExec=4000 presentWait=1000 residual=1000]"), body);
        // Plain class: 2000 = 0 + 1500 + 500.
        assertTrue(body.contains(
                "breakdownMean[interFrameWall=2000 tickExec=0 presentWait=1500 residual=500]"), body);
        assertTrue(body.contains("tickExec[p50=4000 p95=4000]"), body);
    }

    @Test
    void interFrameBreakdownOfEmptyClassIsUnmeasured() {
        boolean[] isTick = {true, true};
        long[][] rows = new long[2][];
        for (int i = 0; i < 2; i++) {
            rows[i] = new long[256];
        }
        String body = FramePassTimings.interFrameBreakdownSummaryBody(rows, isTick, 2);
        assertTrue(body.contains("plain frames=0 (us; inter-frame breakdown, plain frames) unmeasured"), body);
    }

    @Test
    void plainSummaryOfEmptyPopulationIsUnmeasured() {
        boolean[] isTick = {true, true};
        long[][] rows = new long[2][];
        for (int i = 0; i < 2; i++) {
            rows[i] = new long[256];
        }
        assertEquals("plainFrames=0 (us; plain p50/p95, all brackets) unmeasured",
                FramePassTimings.plainPassSummaryBody(rows, isTick, 2));
    }
}
