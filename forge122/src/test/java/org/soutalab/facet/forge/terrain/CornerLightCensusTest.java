package org.soutalab.facet.forge.terrain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

/**
 * The corner-light census classification (q-facet-v040-0884): a field is
 * {@code skySum | blockSum << 6 | ao << 12}, two fields per light word, two
 * words per quad. AO-only fields (light sums zero, AO set) are the signature
 * of a section meshed before its snapshot light arrived.
 */
class CornerLightCensusTest {

    private static int field(int sky, int block, int ao) {
        return sky | (block << 6) | (ao << 12);
    }

    @Test
    void classifiesFieldsAndIgnoresWordsPastTheLiveCounts() {
        // One axis quad: word0 = [dark corner, lit corner], word1 = [ao-only, sky-lit].
        int[] axisRun = {
                0 | (field(15, 15, 15) << 16),
                field(0, 0, 9) | (field(15, 0, 0) << 16),
                // Past the live count (growable backing storage): must not be read.
                field(15, 15, 15) | (field(15, 15, 15) << 16)};
        long[] sums = CornerLightCensus.aggregate(
                new int[][]{axisRun, new int[0], new int[0]},
                new int[][]{new int[0], new int[0], new int[0]},
                new int[]{1, 0, 0},
                new int[]{0, 0, 0});
        // 4 fields: 1 zero, 2 with light bits, 1 ao-only.
        assertArrayEquals(new long[]{4, 3, 1, 2}, sums);
    }

    @Test
    void absentColumnAggregatesToZero() {
        long[] sums = CornerLightCensus.aggregate(
                new int[][]{null, null, null},
                new int[][]{new int[0], new int[0], new int[0]},
                new int[]{0, 0, 0},
                new int[]{0, 0, 0});
        assertArrayEquals(new long[]{0, 0, 0, 0}, sums);
    }
}
