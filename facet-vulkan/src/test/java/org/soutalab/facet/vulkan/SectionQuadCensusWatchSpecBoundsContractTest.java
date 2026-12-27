package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The watch spec is read from separator bounds in the raw value instead
 * of regex splits plus trim copies. Split's trailing empty segments
 * still drop, a fourth or missing coordinate still skips its entry,
 * and the in-place parse keeps the ASCII trim/digit rules and
 * {@code Integer.parseInt}'s overflow edges.
 */
class SectionQuadCensusWatchSpecBoundsContractTest {

    @Test
    void trailingSeparatorsDropLikeSplit() {
        assertEquals(List.of(SectionQuadCensus.key(14, 3, 12)),
                SectionQuadCensus.parseWatched("14,3,12;"));
        assertEquals(List.of(SectionQuadCensus.key(14, 3, 12)),
                SectionQuadCensus.parseWatched("14,3,12;;"));
        assertEquals(List.of(SectionQuadCensus.key(14, 3, 12)),
                SectionQuadCensus.parseWatched(";14,3,12"));
        assertEquals(List.of(SectionQuadCensus.key(14, 3, 12)),
                SectionQuadCensus.parseWatched("14,3,12,"));
        assertEquals(List.of(SectionQuadCensus.key(14, 3, 12)),
                SectionQuadCensus.parseWatched("14,3,12,,;"));
    }

    @Test
    void wrongCoordinateCountsStillSkip() {
        assertTrue(SectionQuadCensus.parseWatched("14,3").isEmpty());
        assertTrue(SectionQuadCensus.parseWatched("14,3,").isEmpty());
        assertTrue(SectionQuadCensus.parseWatched("14,3,12,13").isEmpty());
        assertTrue(SectionQuadCensus.parseWatched("14,,12").isEmpty());
        assertTrue(SectionQuadCensus.parseWatched(",,").isEmpty());
        assertTrue(SectionQuadCensus.parseWatched(",").isEmpty());
        assertEquals(List.of(SectionQuadCensus.key(14, 3, 12)),
                SectionQuadCensus.parseWatched("14,3,12, "));
    }

    @Test
    void malformedEntryDoesNotBlockTheRestOfTheList() {
        assertEquals(List.of(SectionQuadCensus.key(14, 3, 12),
                        SectionQuadCensus.key(13, 2, 13)),
                SectionQuadCensus.parseWatched("14,3,12;junk;13,2,13"));
        assertEquals(List.of(SectionQuadCensus.key(14, 3, 12),
                        SectionQuadCensus.key(13, 2, 13)),
                SectionQuadCensus.parseWatched(" 14, 3, 12 ;\t13,2,13\n"));
    }

    @Test
    void overflowEdgesMatchParseInt() {
        assertEquals(List.of(SectionQuadCensus.key(Integer.MIN_VALUE, 3, 12)),
                SectionQuadCensus.parseWatched("-2147483648,3,12"));
        assertEquals(List.of(SectionQuadCensus.key(Integer.MAX_VALUE, 3, 12)),
                SectionQuadCensus.parseWatched("2147483647,3,12"));
        assertTrue(SectionQuadCensus.parseWatched("2147483648,3,12").isEmpty());
        assertTrue(SectionQuadCensus.parseWatched("-2147483649,3,12").isEmpty());
        assertTrue(SectionQuadCensus.parseWatched("9999999999,3,12").isEmpty());
    }

    @Test
    void asciiRulesAreUnchanged() {
        assertEquals(List.of(SectionQuadCensus.key(14, 3, 12)),
                SectionQuadCensus.parseWatched("+14,03,+12"));
        assertTrue(SectionQuadCensus.parseWatched("\u001c14,3,12").isEmpty());
        assertTrue(SectionQuadCensus.parseWatched("\uff11\uff14,3,12").isEmpty());
        assertTrue(SectionQuadCensus.parseWatched("").isEmpty());
        assertTrue(SectionQuadCensus.parseWatched(null).isEmpty());
    }
}
