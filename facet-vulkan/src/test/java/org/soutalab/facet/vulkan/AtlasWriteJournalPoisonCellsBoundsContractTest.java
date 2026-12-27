package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * The poison spec is read from bounds in the raw value instead of regex
 * splits plus trim copies; the grammar is unchanged, including split's
 * trailing empty segments dropping.
 */
class AtlasWriteJournalPoisonCellsBoundsContractTest {

    @Test
    void armingSpellingsStillArmTheDefaultPair() {
        assertArrayEquals(new int[][]{{11, 6}, {26, 25}},
                AtlasWriteJournal.parsePoisonCells("true"));
        assertArrayEquals(new int[][]{{11, 6}, {26, 25}},
                AtlasWriteJournal.parsePoisonCells(" TRUE "));
        assertArrayEquals(new int[][]{{11, 6}, {26, 25}},
                AtlasWriteJournal.parsePoisonCells("\t1\n"));
        assertNull(AtlasWriteJournal.parsePoisonCells("tru"));
        assertNull(AtlasWriteJournal.parsePoisonCells("truex"));
        assertNull(AtlasWriteJournal.parsePoisonCells("11"));
    }

    @Test
    void oneAndTwoCellsParseInPlace() {
        assertArrayEquals(new int[][]{{11, 6}},
                AtlasWriteJournal.parsePoisonCells("11,6"));
        assertArrayEquals(new int[][]{{11, 6}, {26, 25}},
                AtlasWriteJournal.parsePoisonCells(" 11 , 6 : 26 , 25 "));
        assertArrayEquals(new int[][]{{0, 0}, {7, 8}},
                AtlasWriteJournal.parsePoisonCells("+0,-0:007,+8"));
    }

    @Test
    void trailingEmptySegmentsDropLikeSplit() {
        assertArrayEquals(new int[][]{{11, 6}},
                AtlasWriteJournal.parsePoisonCells("11,6:"));
        assertArrayEquals(new int[][]{{11, 6}},
                AtlasWriteJournal.parsePoisonCells("11,6::"));
        assertArrayEquals(new int[][]{{11, 6}},
                AtlasWriteJournal.parsePoisonCells("11,6,"));
        assertArrayEquals(new int[][]{{11, 6}, {26, 25}},
                AtlasWriteJournal.parsePoisonCells("11,6,:26,25,:"));
    }

    @Test
    void wrongCountsAndMalformedValuesArmNothing() {
        assertNull(AtlasWriteJournal.parsePoisonCells(null));
        assertNull(AtlasWriteJournal.parsePoisonCells(""));
        assertNull(AtlasWriteJournal.parsePoisonCells("  "));
        assertNull(AtlasWriteJournal.parsePoisonCells(":"));
        assertNull(AtlasWriteJournal.parsePoisonCells(","));
        assertNull(AtlasWriteJournal.parsePoisonCells("11"));
        assertNull(AtlasWriteJournal.parsePoisonCells("11,"));
        assertNull(AtlasWriteJournal.parsePoisonCells(",6"));
        assertNull(AtlasWriteJournal.parsePoisonCells("11,,6"));
        assertNull(AtlasWriteJournal.parsePoisonCells("11,6,7"));
        assertNull(AtlasWriteJournal.parsePoisonCells(":11,6"));
        assertNull(AtlasWriteJournal.parsePoisonCells("11,6::26,25"));
        assertNull(AtlasWriteJournal.parsePoisonCells("11,6:26,25:1,2"));
        assertNull(AtlasWriteJournal.parsePoisonCells("11,6: :26,25"));
        assertNull(AtlasWriteJournal.parsePoisonCells("11, :26,25"));
        assertNull(AtlasWriteJournal.parsePoisonCells("-1,6"));
        assertNull(AtlasWriteJournal.parsePoisonCells("11,-6"));
        assertNull(AtlasWriteJournal.parsePoisonCells("junk"));
    }

    @Test
    void overflowEdgesKeepParseIntSemantics() {
        assertArrayEquals(new int[][]{{Integer.MAX_VALUE, 6}},
                AtlasWriteJournal.parsePoisonCells("2147483647,6"));
        assertNull(AtlasWriteJournal.parsePoisonCells("2147483648,6"));
        assertNull(AtlasWriteJournal.parsePoisonCells("-2147483648,6"));
        assertNull(AtlasWriteJournal.parsePoisonCells("99999999999999999999,6"));
        assertEquals(Integer.MIN_VALUE, AtlasWriteJournal.parseArmedId("-2147483648"));
        assertEquals(Integer.MAX_VALUE, AtlasWriteJournal.parseArmedId(" 2147483647 "));
        assertEquals(-1, AtlasWriteJournal.parseArmedId("2147483648"));
        assertEquals(-1, AtlasWriteJournal.parseArmedId("-2147483649"));
        assertEquals(13, AtlasWriteJournal.parseArmedId("\t+13\n"));
        assertEquals(-1, AtlasWriteJournal.parseArmedId(""));
        assertEquals(-1, AtlasWriteJournal.parseArmedId(null));
    }
}
