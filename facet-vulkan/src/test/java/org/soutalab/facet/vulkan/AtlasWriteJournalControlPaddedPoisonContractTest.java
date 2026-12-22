package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Property whitespace is ASCII: a control-padded
 * {@code facet.debug.atlasPoisonCells} value is malformed and arms no
 * poison like an em-space pad already does, instead of arming as
 * canonical because {@code String.trim} removed the pad.
 */
class AtlasWriteJournalControlPaddedPoisonContractTest {

    @Test
    void controlPaddedValuesArmNoPoison() {
        assertNull(AtlasWriteJournal.parsePoisonCells("\u001ctrue"));
        assertNull(AtlasWriteJournal.parsePoisonCells("true\u001d"));
        assertNull(AtlasWriteJournal.parsePoisonCells("\u001c11,6"));
        assertNull(AtlasWriteJournal.parsePoisonCells("11,6\u001d"));
        assertNull(AtlasWriteJournal.parsePoisonCells("11,\u00016"));
        assertNull(AtlasWriteJournal.parsePoisonCells("11,6:\u001c26,25"));
        assertNull(AtlasWriteJournal.parsePoisonCells(" \u001c11,6 "));
    }

    @Test
    void unicodePaddedValuesStillArmNoPoison() {
        assertNull(AtlasWriteJournal.parsePoisonCells("\u2003true"));
        assertNull(AtlasWriteJournal.parsePoisonCells("\u200311,6"));
        assertNull(AtlasWriteJournal.parsePoisonCells("11,6\u2003"));
    }

    @Test
    void canonicalAsciiPaddedAndMalformedAreUnchanged() {
        int[][] defaults = AtlasWriteJournal.parsePoisonCells("true");
        assertEquals(2, defaults.length);
        assertEquals(11, defaults[0][0]);
        assertEquals(26, defaults[1][0]);
        assertEquals(2, AtlasWriteJournal.parsePoisonCells(" TRUE ").length);
        assertEquals(2, AtlasWriteJournal.parsePoisonCells("\t11,6:26,25\n").length);
        int[][] single = AtlasWriteJournal.parsePoisonCells("\u000b11 , 6\u000c");
        assertEquals(1, single.length);
        assertEquals(11, single[0][0]);
        assertEquals(6, single[0][1]);
        assertNull(AtlasWriteJournal.parsePoisonCells("junk"));
        assertNull(AtlasWriteJournal.parsePoisonCells("-1,2"));
        assertNull(AtlasWriteJournal.parsePoisonCells("1,2:3,4:5,6"));
        assertNull(AtlasWriteJournal.parsePoisonCells(""));
        assertNull(AtlasWriteJournal.parsePoisonCells(null));
    }
}
