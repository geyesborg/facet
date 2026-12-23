package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract test for the CPU-sink staging pass fold (easy-speedup #4a):
 * when a run stages in full, {@code sinkDraw} no longer walks the run's
 * commands once to accumulate the peak indexCount / vertex sum and again
 * to stage indirect records - {@code compactIndirectStage}'s totals
 * overload accumulates both in the staging pass. The totals must be
 * exactly what the deleted scan loop produced
 * ({@code peak = max(peak, indexCount)}, {@code sum += indexCount} over
 * every command in the range, zero-vertex commands included), and the
 * staged records must be identical to the totals-free overload, which
 * the direct-remainder shape still uses after its wider scan.
 */
class SinkStageTotalsFoldContractTest {

    /** Packed command layout: indexCount, firstQuad, slot, stream. */
    private static int[] packed(int... words) {
        return words;
    }

    /** The deleted scan loop, as the reference totals. */
    private static long[] scanTotals(int[] packed, int index, int count,
                                     long peak, long sum) {
        for (int i = 0; i < count; i++) {
            int indexCount = packed[(index + i) * 4];
            peak = Math.max(peak, indexCount);
            sum += indexCount;
        }
        return new long[]{peak, sum};
    }

    private static void assertFoldMatchesScan(int[] packed, int index, int count,
                                              long presetPeak, long presetSum) {
        int[] stageWithTotals = new int[Math.max(1, count * 5)];
        int[] stageWithout = new int[Math.max(1, count * 5)];
        long[] totals = {presetPeak, presetSum};
        int stagedWith = Lane1TerrainFrontend.compactIndirectStage(
                packed, index, count, stageWithTotals, totals);
        int stagedWithout = Lane1TerrainFrontend.compactIndirectStage(
                packed, index, count, stageWithout);
        assertEquals(stagedWithout, stagedWith,
                "totals accumulation must not change how many records stage");
        assertArrayEquals(stageWithout, stageWithTotals,
                "staged records must be identical with and without totals");
        assertArrayEquals(scanTotals(packed, index, count, presetPeak, presetSum), totals,
                "folded peak/vertex-sum must equal the separate scan's totals");
    }

    @Test
    void emptyRangeLeavesTotalsUntouched() {
        assertFoldMatchesScan(packed(12, 3, 5, 0), 0, 0, 0L, 0L);
        assertFoldMatchesScan(packed(12, 3, 5, 0), 1, 0, 36L, 1_000L);
    }

    @Test
    void singleCommand() {
        assertFoldMatchesScan(packed(12, 3, 5, 0), 0, 1, 0L, 0L);
        assertFoldMatchesScan(packed(0, 3, 5, 1), 0, 1, 0L, 0L);
    }

    @Test
    void mixedStreamFlagsAndZeroVertexCommands() {
        // Stream word (general/axis) varies; zero-vertex commands add 0
        // to the sum and never raise the peak, exactly as the scan read.
        int[] packed = packed(
                99, 0, 0, 0,
                12, 3, 5, 0,
                0, 9, 6, 1,
                6, 1, 7, 1,
                24, 2, 8, 0,
                0, 4, 9, 0);
        assertFoldMatchesScan(packed, 1, 5, 0L, 0L);
        // Running totals from earlier runs carry through the fold.
        assertFoldMatchesScan(packed, 1, 5, 36L, 10_000L);
        assertFoldMatchesScan(packed, 1, 5, 6L, -5L);
    }

    @Test
    void zeroVertexOnlyRunKeepsPeakAndSum() {
        assertFoldMatchesScan(packed(0, 4, 2, 0, 0, 5, 3, 1), 0, 2, 0L, 0L);
    }

    @Test
    void largeCountsSumInLongWithoutWrapping() {
        int[] packed = packed(
                Integer.MAX_VALUE, 0, 1, 0,
                Integer.MAX_VALUE, 1, 2, 1,
                6, 2, 3, 0);
        assertFoldMatchesScan(packed, 0, 3, 0L, 0L);
        long[] totals = {0L, 0L};
        Lane1TerrainFrontend.compactIndirectStage(packed, 0, 3, new int[15], totals);
        assertEquals(Integer.MAX_VALUE, totals[0]);
        assertEquals(2L * Integer.MAX_VALUE + 6L, totals[1]);
    }

    @Test
    void negativeIndexCountsMatchScanSemantics() {
        // Not a production shape, but the fold must not quietly change
        // the scan's arithmetic: negatives lower the sum, never raise a
        // non-negative peak, and still stage (only == 0 compacts out).
        int[] packed = packed(-6, 0, 1, 0, 12, 1, 2, 1, -1, 2, 3, 0);
        assertFoldMatchesScan(packed, 0, 3, 0L, 0L);
        assertFoldMatchesScan(packed, 0, 3, -3L, 100L);
    }
}
