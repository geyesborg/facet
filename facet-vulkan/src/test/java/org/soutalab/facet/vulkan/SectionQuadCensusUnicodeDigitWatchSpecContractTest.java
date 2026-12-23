package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A Unicode-digit watch-spec coordinate must not watch the canonical
 * section: {@code Integer.parseInt} accepts Unicode digits through
 * {@code Character.digit}, so a fullwidth, Arabic-Indic or Devanagari
 * {@code facet.debug.quadCensusSections} entry armed the census on the
 * section it canonicalised to, instead of being skipped like a
 * control- or em-space-padded entry. Canonical, ASCII-padded,
 * plus-signed, leading-zero and negative spellings still parse.
 */
class SectionQuadCensusUnicodeDigitWatchSpecContractTest {

    @Test
    void unicodeDigitEntriesAreSkipped() {
        assertTrue(SectionQuadCensus.parseWatched(
                "\\uff11\\uff14,\\uff13,\\uff11\\uff12").isEmpty(),
                "a fullwidth entry must skip like a control-padded one");
        assertTrue(SectionQuadCensus.parseWatched(
                "\\u0661\\u0664,\\u0663,\\u0661\\u0662").isEmpty(),
                "an Arabic-Indic entry must skip like a control-padded one");
        assertTrue(SectionQuadCensus.parseWatched(
                "\\u0967\\u096a,\\u0969,\\u0967\\u0968").isEmpty(),
                "a Devanagari entry must skip like a control-padded one");
        assertTrue(SectionQuadCensus.parseWatched("1\\uff14,3,12").isEmpty(),
                "a mixed ASCII/fullwidth coordinate must skip");
        assertTrue(SectionQuadCensus.parseWatched("14,3,\\uff11\\uff12").isEmpty(),
                "a fullwidth z coordinate must skip");
        assertTrue(SectionQuadCensus.parseWatched("+\\uff11\\uff14,3,12").isEmpty(),
                "a plus sign must not rescue a fullwidth coordinate");
        assertTrue(SectionQuadCensus.parseWatched("-\\uff11\\uff14,3,12").isEmpty(),
                "a minus sign must not rescue a fullwidth coordinate");
        assertTrue(SectionQuadCensus.parseWatched(
                " \\uff11\\uff14 , 3 , 12 ").isEmpty(),
                "ASCII padding must not rescue a fullwidth coordinate");
    }

    @Test
    void unicodeDigitEntryDoesNotBlockTheRestOfTheList() {
        assertEquals(List.of(SectionQuadCensus.key(13, 2, 13)),
                SectionQuadCensus.parseWatched("\\uff11\\uff14,3,12;13,2,13"));
    }

    @Test
    void canonicalAndAsciiSpellingsStillParse() {
        assertEquals(List.of(SectionQuadCensus.key(14, 3, 12)),
                SectionQuadCensus.parseWatched("14,3,12"));
        assertEquals(List.of(SectionQuadCensus.key(14, 3, 12),
                        SectionQuadCensus.key(13, 2, 13)),
                SectionQuadCensus.parseWatched(" 14, 3, 12 ;\\t13,2,13\\n"));
        assertEquals(List.of(SectionQuadCensus.key(14, 3, 12)),
                SectionQuadCensus.parseWatched("+14,3,+12"));
        assertEquals(List.of(SectionQuadCensus.key(14, 3, 12)),
                SectionQuadCensus.parseWatched("014,03,012"));
        assertEquals(List.of(SectionQuadCensus.key(-14, 3, -12)),
                SectionQuadCensus.parseWatched("-14,3,-12"));
        assertTrue(SectionQuadCensus.parseWatched("9999999999,3,12").isEmpty());
        assertTrue(SectionQuadCensus.parseWatched("\\u001c14,3,12").isEmpty(),
                "a control-padded entry still skips");
        assertTrue(SectionQuadCensus.parseWatched("\\u200314,3,12").isEmpty(),
                "an em-space-padded entry still skips");
        assertTrue(SectionQuadCensus.parseWatched("junk").isEmpty());
        assertTrue(SectionQuadCensus.parseWatched("1,2").isEmpty());
        assertTrue(SectionQuadCensus.parseWatched("").isEmpty());
        assertTrue(SectionQuadCensus.parseWatched(null).isEmpty());
    }
}
