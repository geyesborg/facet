package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The staged-upload copy merge: one copy per column may replace the per-run
 * copies only when the recorded run offsets prove the runs sit back-to-back
 * and sum to the column's allocated bytes, so the merged range covers exactly
 * the source and destination bytes the per-run copies moved. Anything else
 * keeps the per-run copies.
 */
class StagedColumnCopyMergeContractTest {

    private static long merged(long[] offsets, int[] first, int[] second,
                               long bytesPerQuad, long expectedBytes) {
        return TerrainSectionStore.contiguousStagedColumnBytes(
                offsets, first, second, bytesPerQuad, expectedBytes);
    }

    /**
     * The per-run copies as [srcStart, srcEnd) intervals, in destination order:
     * destination intervals are the same lengths laid from the column offset, so
     * source contiguity plus equal lengths is destination contiguity.
     */
    private static List<long[]> perRunIntervals(long[] offsets, int[] counts, long bytesPerQuad) {
        List<long[]> intervals = new ArrayList<>();
        for (int run = 0; run < counts.length; run++) {
            if (counts[run] > 0) {
                intervals.add(new long[]{offsets[run], offsets[run] + counts[run] * bytesPerQuad});
            }
        }
        return intervals;
    }

    private static void assertMergedCoversExactly(long[] offsets, int[] counts, long bytesPerQuad) {
        long total = 0L;
        for (int count : counts) {
            total += (long) count * bytesPerQuad;
        }
        assertEquals(total, merged(offsets, counts, null, bytesPerQuad, total));
        long cursor = offsets[0];
        for (long[] interval : perRunIntervals(offsets, counts, bytesPerQuad)) {
            assertEquals(cursor, interval[0], "per-run intervals tile the merged range");
            cursor = interval[1];
        }
        assertEquals(offsets[0] + total, cursor);
    }

    @Test
    void axisColumnWithZeroCountLayerMerges() {
        // 5 solid + 0 cutout + 3 translucent axis quads at 16 B, back-to-back.
        assertMergedCoversExactly(new long[]{1000L, 1080L, 1080L}, new int[]{5, 0, 3}, 16L);
    }

    @Test
    void generalColumnWithLeadingZeroLayersMerges() {
        assertMergedCoversExactly(new long[]{500L, 500L, 668L}, new int[]{0, 2, 0}, 84L);
    }

    @Test
    void singleNonZeroRunMergesToItself() {
        assertMergedCoversExactly(new long[]{64L, 64L, 64L}, new int[]{0, 0, 9}, 16L);
        assertMergedCoversExactly(new long[]{64L, 176L, 176L}, new int[]{7, 0, 0}, 16L);
    }

    @Test
    void lightColumnMergesAcrossAxisAndGeneralHalves() {
        // Axis counts 4/0/1 then general 2/0/3 at 8 B per quad: 10 quads, 80 B.
        long[] offsets = {2000L, 2032L, 2032L, 2040L, 2056L, 2056L};
        assertEquals(80L, merged(offsets, new int[]{4, 0, 1}, new int[]{2, 0, 3}, 8L, 80L));
    }

    @Test
    void emptyColumnMergesToNothing() {
        assertEquals(0L, merged(new long[]{4096L, 4096L, 4096L}, new int[]{0, 0, 0}, null, 16L, 0L));
        assertEquals(0L, merged(new long[]{4096L, 4096L, 4096L, 4096L, 4096L, 4096L},
                new int[]{0, 0, 0}, new int[]{0, 0, 0}, 8L, 0L));
    }

    @Test
    void paddedOrReorderedRunsKeepPerRunCopies() {
        // A 4-byte pad between runs, an overlap, and a backwards offset all refuse.
        assertEquals(-1L, merged(new long[]{1000L, 1084L, 1084L}, new int[]{5, 0, 3}, null, 16L, 128L));
        assertEquals(-1L, merged(new long[]{1000L, 1072L, 1080L}, new int[]{5, 0, 3}, null, 16L, 128L));
        assertEquals(-1L, merged(new long[]{1000L, 1080L, 1024L}, new int[]{5, 0, 3}, null, 16L, 128L));
        // A zero-count run recorded away from the cursor also refuses: the merge
        // never guesses where an empty run was meant to sit.
        assertEquals(-1L, merged(new long[]{1000L, 0L, 1080L}, new int[]{5, 0, 3}, null, 16L, 128L));
    }

    @Test
    void inconsistentColumnsKeepPerRunCopies() {
        // Run lengths not summing to the allocated column bytes.
        assertEquals(-1L, merged(new long[]{1000L, 1080L, 1080L}, new int[]{5, 0, 3}, null, 16L, 144L));
        assertEquals(-1L, merged(new long[]{1000L, 1080L, 1080L}, new int[]{5, 0, 3}, null, 16L, 0L));
        // Negative counts and a run-offset table of the wrong shape.
        assertEquals(-1L, merged(new long[]{1000L, 1080L, 1080L}, new int[]{5, -1, 3}, null, 16L, 112L));
        assertEquals(-1L, merged(new long[]{1000L, 1080L}, new int[]{5, 0, 3}, null, 16L, 128L));
    }

    @Test
    void randomisedLayoutsTileExactly() {
        Random random = new Random(0x5EEDL);
        long[] quadSizes = {8L, 16L, 84L};
        for (int trial = 0; trial < 500; trial++) {
            int runs = 1 + random.nextInt(6);
            int[] counts = new int[runs];
            long[] offsets = new long[runs];
            long bytesPerQuad = quadSizes[random.nextInt(quadSizes.length)];
            long cursor = random.nextInt(1 << 20);
            for (int run = 0; run < runs; run++) {
                counts[run] = random.nextInt(4) == 0 ? 0 : random.nextInt(600);
                offsets[run] = cursor;
                cursor += (long) counts[run] * bytesPerQuad;
            }
            assertMergedCoversExactly(offsets, counts, bytesPerQuad);
        }
    }
}
