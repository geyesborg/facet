package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The census key packs x and z into 22 bits and y into 20, and
 * {@code decode} sign-extended x and z back but not y: a watched
 * section below y=0 was gated and recorded under its packed key
 * correctly, yet the summary and the watched list named it as a
 * section near y=1048575. The decode now sign-extends all three
 * axes, so every coordinate the key can hold round-trips.
 */
class SectionQuadCensusNegativeYDecodeContractTest {

    @Test
    void negativeYDecodesBackToItself() {
        SectionQuadCensus.setWatchedForTest("14,-1,12;-3,-524288,-7");
        try {
            // The gate always matched the negative sections; only the
            // decoded reading was wrong.
            assertTrue(SectionQuadCensus.isWatched(14, -1, 12));
            assertTrue(SectionQuadCensus.isWatched(-3, -524288, -7));
            List<int[]> sections = SectionQuadCensus.watchedSections();
            assertEquals(2, sections.size());
            assertTrue(sections.stream()
                    .anyMatch(c -> c[0] == 14 && c[1] == -1 && c[2] == 12));
            assertTrue(sections.stream()
                    .anyMatch(c -> c[0] == -3 && c[1] == -524288 && c[2] == -7));
            String summary = SectionQuadCensus.summary();
            assertTrue(summary.contains("sectionCensus[14,-1,12]="), summary);
            assertTrue(summary.contains("sectionCensus[-3,-524288,-7]="), summary);
        } finally {
            SectionQuadCensus.resetWatchedForTest();
        }
    }

    @Test
    void boundaryAndPositiveYStayValid() {
        // 524287 is the largest y the 20-bit field holds; 0 and the
        // ordinary positive sections decode exactly as before.
        SectionQuadCensus.setWatchedForTest("14,524287,12;13,0,13;14,3,12");
        try {
            List<int[]> sections = SectionQuadCensus.watchedSections();
            assertEquals(3, sections.size());
            assertTrue(sections.stream()
                    .anyMatch(c -> c[0] == 14 && c[1] == 524287 && c[2] == 12));
            assertTrue(sections.stream()
                    .anyMatch(c -> c[0] == 13 && c[1] == 0 && c[2] == 13));
            assertTrue(sections.stream()
                    .anyMatch(c -> c[0] == 14 && c[1] == 3 && c[2] == 12));
            String summary = SectionQuadCensus.summary();
            assertTrue(summary.contains("sectionCensus[14,524287,12]="), summary);
            assertTrue(summary.contains("sectionCensus[14,3,12]="), summary);
        } finally {
            SectionQuadCensus.resetWatchedForTest();
        }
    }
}
