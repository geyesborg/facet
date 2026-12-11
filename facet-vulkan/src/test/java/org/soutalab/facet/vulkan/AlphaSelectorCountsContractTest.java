package org.soutalab.facet.vulkan;

import it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The alpha-selector histogram counts a closed domain (0 = disabled, 512..519 = the GL alpha
 * functions) in a flat array instead of a hash probe per drawn group; out-of-domain selectors
 * keep their counts in the overflow map so the BH-03 census summary loses nothing.
 */
class AlphaSelectorCountsContractTest {

    @Test
    void closedDomainMapsToArrayIndices() {
        assertEquals(0, Lane2ImmediateRecorder.alphaSelectorIndex(0));
        for (int selector = 512; selector <= 519; selector++) {
            assertEquals(selector - 511, Lane2ImmediateRecorder.alphaSelectorIndex(selector));
        }
    }

    @Test
    void outOfDomainSelectorsAreRejectedFromTheArray() {
        assertEquals(-1, Lane2ImmediateRecorder.alphaSelectorIndex(511));
        assertEquals(-1, Lane2ImmediateRecorder.alphaSelectorIndex(520));
        assertEquals(-1, Lane2ImmediateRecorder.alphaSelectorIndex(-1));
        assertEquals(-1, Lane2ImmediateRecorder.alphaSelectorIndex(Integer.MAX_VALUE));
    }

    @Test
    void summaryKeepsTheCensusFormatAndOverflowCounts() {
        long[] counts = new long[9];
        counts[Lane2ImmediateRecorder.alphaSelectorIndex(0)] = 7L;
        counts[Lane2ImmediateRecorder.alphaSelectorIndex(516)] = 4536L;
        Int2LongOpenHashMap overflow = new Int2LongOpenHashMap();
        overflow.addTo(999, 2L);
        assertEquals("[0x0:7 0x204:4536 0x3e7:2]",
                Lane2ImmediateRecorder.alphaSelectorSummary(counts, overflow));
    }

    @Test
    void emptyHistogramReadsNone() {
        assertEquals("none", Lane2ImmediateRecorder.alphaSelectorSummary(
                new long[9], new Int2LongOpenHashMap()));
    }
}
