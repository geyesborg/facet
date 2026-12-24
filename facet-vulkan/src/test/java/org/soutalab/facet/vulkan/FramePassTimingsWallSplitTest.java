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
 * interFrameWall(i)}, and the plain summary reports the plain population's p50 beside its
 * p95 for every bracket column. They prove nothing about a measured frame: the rows here
 * are synthetic, and a green test is not evidence about any seat.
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
        // Means: frameWall 2500 us, interFrameWall 1000 us, frameIntervalWall 2500 us. The
        // interval mean trails frameWall+inter by exactly the last frame's share of the mean
        // (4000/4 = 1000 us; the identity shifts frameWall by one frame), which is the
        // one-frame closure the format documents.
        assertTrue(body.contains("wallMean[frameWall=2500 interFrameWall=1000 frameIntervalWall=2500]"), body);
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
        rows[0][FramePassTimings.WALL_COLUMN_INTERVAL] = 15_000_000L;
        rows[1][FramePassTimings.WALL_COLUMN_INTERVAL] = 25_000_000L;
        // Plain frames: frameWall 1/2/3/4 ms, interFrameWall 1 ms (the acquire wait).
        for (int i = 2; i < 6; i++) {
            rows[i][FramePassTimings.WALL_COLUMN_FRAME] = (long) (i - 1) * 1_000_000L;
            rows[i][FramePassTimings.WALL_COLUMN_INTER] = 1_000_000L;
            rows[i][FramePassTimings.WALL_COLUMN_INTERVAL] = (long) (i - 1) * 1_000_000L;
        }
        String body = FramePassTimings.wallClassSummaryBody(rows, isTick, 6);
        // Tick class: 2 frames, frameWall p50 rank 1 -> 20 ms, interFrameWall flat 5 ms.
        assertTrue(body.startsWith("tick frames=2 (us; warm wall split, tick frames)"), body);
        assertTrue(body.contains("frameWall[p50=20000 p95=20000 worst=20000]"), body);
        assertTrue(body.contains("interFrameWall[p50=5000 p95=5000 worst=5000]"), body);
        // Plain class: 4 frames, frameWall 1/2/3/4 ms -> p50 3 ms, interFrameWall flat 1 ms.
        assertTrue(body.contains("| plain frames=4 (us; warm wall split, plain frames)"), body);
        assertTrue(body.contains("frameWall[p50=3000 p95=4000 worst=4000]"), body);
        assertTrue(body.contains("interFrameWall[p50=1000 p95=1000 worst=1000]"), body);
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
