package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * {@code =1} is the arming spelling every {@code facet.*} instrument
 * accepts through {@code DebugProps}, and the companion
 * {@code facet.debug.atlasPoisonRepeat} opt-in accepts it too, so
 * {@code facet.debug.atlasPoisonCells=1} arms the default poison pair
 * exactly like {@code =true} instead of falling into the coordinate
 * parser and silently arming nothing.
 */
class AtlasWriteJournalPoisonArmingGrammarContractTest {

    @Test
    void oneArmsTheDefaultPairLikeTrue() {
        int[][] ones = AtlasWriteJournal.parsePoisonCells("1");
        assertEquals(2, ones.length);
        assertEquals(11, ones[0][0]);
        assertEquals(6, ones[0][1]);
        assertEquals(26, ones[1][0]);
        assertEquals(25, ones[1][1]);
        assertEquals(2, AtlasWriteJournal.parsePoisonCells(" 1 ").length);
        assertEquals(2, AtlasWriteJournal.parsePoisonCells("\t1\n").length);
        assertEquals(2, AtlasWriteJournal.parsePoisonCells("true").length);
        assertEquals(2, AtlasWriteJournal.parsePoisonCells(" TRUE ").length);
    }

    @Test
    void offAndMalformedValuesStillArmNothing() {
        assertNull(AtlasWriteJournal.parsePoisonCells(null));
        assertNull(AtlasWriteJournal.parsePoisonCells(""));
        assertNull(AtlasWriteJournal.parsePoisonCells("0"));
        assertNull(AtlasWriteJournal.parsePoisonCells("false"));
        assertNull(AtlasWriteJournal.parsePoisonCells("off"));
        assertNull(AtlasWriteJournal.parsePoisonCells("junk"));
        assertNull(AtlasWriteJournal.parsePoisonCells("01"));
        assertNull(AtlasWriteJournal.parsePoisonCells("+1"));
        assertNull(AtlasWriteJournal.parsePoisonCells("\u00011"));
        assertNull(AtlasWriteJournal.parsePoisonCells("1\u2003"));
        assertNull(AtlasWriteJournal.parsePoisonCells("1,2,3"));
        assertNull(AtlasWriteJournal.parsePoisonCells("-1,2"));
    }

    @Test
    void explicitCellsAreUnchanged() {
        int[][] explicit = AtlasWriteJournal.parsePoisonCells("3,4:5,6");
        assertEquals(2, explicit.length);
        assertEquals(3, explicit[0][0]);
        assertEquals(6, explicit[1][1]);
        int[][] single = AtlasWriteJournal.parsePoisonCells("7,8");
        assertEquals(1, single.length);
        assertEquals(7, single[0][0]);
        assertEquals(8, single[0][1]);
    }
}
