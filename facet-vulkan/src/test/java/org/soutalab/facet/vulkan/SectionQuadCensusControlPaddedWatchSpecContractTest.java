package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Property whitespace is ASCII: a control-padded
 * {@code facet.debug.quadCensusSections} entry or coordinate is malformed
 * and skipped like an em-space pad already is, instead of landing as the
 * canonical section because {@code String.trim} removed the pad.
 */
class SectionQuadCensusControlPaddedWatchSpecContractTest {

    @Test
    void controlPaddedEntriesAreSkipped() {
        assertTrue(SectionQuadCensus.parseWatched("\u001c14,3,12").isEmpty());
        assertTrue(SectionQuadCensus.parseWatched("14,3,12\u001d").isEmpty());
        assertTrue(SectionQuadCensus.parseWatched("\u000114,3,12").isEmpty());
    }

    @Test
    void controlPaddedCoordinatesAreSkipped() {
        assertTrue(SectionQuadCensus.parseWatched("14,\u001d3,12").isEmpty());
        assertTrue(SectionQuadCensus.parseWatched("14,3,12\u001c").isEmpty());
        assertTrue(SectionQuadCensus.parseWatched("14,3,\u000112").isEmpty());
    }

    @Test
    void controlPaddedEntryDoesNotBlockTheRestOfTheList() {
        assertEquals(List.of(SectionQuadCensus.key(13, 2, 13)),
                SectionQuadCensus.parseWatched("\u001c14,3,12;13,2,13"));
    }

    @Test
    void unicodePaddedEntriesStillSkip() {
        assertTrue(SectionQuadCensus.parseWatched("\u200314,3,12").isEmpty());
        assertTrue(SectionQuadCensus.parseWatched("14,3,12\u2003").isEmpty());
    }

    @Test
    void canonicalAsciiPaddedNegativeAndMalformedAreUnchanged() {
        assertEquals(List.of(SectionQuadCensus.key(14, 3, 12)),
                SectionQuadCensus.parseWatched("14,3,12"));
        assertEquals(List.of(SectionQuadCensus.key(14, 3, 12), SectionQuadCensus.key(13, 2, 13)),
                SectionQuadCensus.parseWatched(" 14, 3, 12 ;\t13,2,13\n"));
        assertEquals(List.of(SectionQuadCensus.key(-14, 3, -12)),
                SectionQuadCensus.parseWatched("-14,3,-12"));
        assertEquals(List.of(SectionQuadCensus.key(14, 3, 12)),
                SectionQuadCensus.parseWatched("\u000b14,3,12\u000c"));
        assertTrue(SectionQuadCensus.parseWatched("junk").isEmpty());
        assertTrue(SectionQuadCensus.parseWatched("1,2").isEmpty());
        assertTrue(SectionQuadCensus.parseWatched("").isEmpty());
        assertTrue(SectionQuadCensus.parseWatched(null).isEmpty());
    }
}
