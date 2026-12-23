package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * A Unicode-digit atlas journal / poison value must not seat as canonical:
 * {@code Integer.parseInt} accepts Unicode digits through
 * {@code Character.digit}, so a fullwidth, Arabic-Indic or Devanagari GL id
 * armed the journal for the canonical texture and fullwidth poison coords
 * armed poison on the canonical cells, instead of refusing like a control-
 * or em-space-padded value. Canonical, ASCII-padded, plus-signed and
 * leading-zero spellings still parse.
 */
class AtlasWriteJournalUnicodeDigitContractTest {

    @Test
    void unicodeDigitArmedIdRefuses() {
        assertEquals(-1, AtlasWriteJournal.parseArmedId("\uff11\uff13"),
                "a fullwidth id must stay unarmed like a control-padded one");
        assertEquals(-1, AtlasWriteJournal.parseArmedId("\u0661\u0663"),
                "an Arabic-Indic id must stay unarmed like a control-padded one");
        assertEquals(-1, AtlasWriteJournal.parseArmedId("\u0967\u0969"),
                "a Devanagari id must stay unarmed like a control-padded one");
        assertEquals(-1, AtlasWriteJournal.parseArmedId("1\uff13"),
                "a mixed ASCII/fullwidth id must stay unarmed");
        assertEquals(-1, AtlasWriteJournal.parseArmedId("+\uff11\uff13"),
                "a plus sign must not rescue a fullwidth id");
        assertEquals(-1, AtlasWriteJournal.parseArmedId(" \uff11\uff13 "),
                "ASCII padding must not rescue a fullwidth id");
        assertEquals(-1, AtlasWriteJournal.parseArmedId("\uff10"),
                "a fullwidth zero must not arm texture 0");
    }

    @Test
    void unicodeDigitPoisonCellsArmNoPoison() {
        assertNull(AtlasWriteJournal.parsePoisonCells("\uff11\uff11,\uff16"),
                "fullwidth coords must arm no poison");
        assertNull(AtlasWriteJournal.parsePoisonCells("11,\u0666"),
                "an Arabic-Indic coord must arm no poison");
        assertNull(AtlasWriteJournal.parsePoisonCells("\u0967\u0967,6"),
                "Devanagari coords must arm no poison");
        assertNull(AtlasWriteJournal.parsePoisonCells("11,6:\uff12\uff16,\uff12\uff15"),
                "a fullwidth second cell must arm no poison");
        assertNull(AtlasWriteJournal.parsePoisonCells("1\uff11,6"),
                "a mixed ASCII/fullwidth coord must arm no poison");
        assertNull(AtlasWriteJournal.parsePoisonCells("+\uff11\uff11,6"),
                "a plus sign must not rescue a fullwidth coord");
    }

    @Test
    void canonicalAndAsciiPaddedValuesStillParse() {
        assertEquals(13, AtlasWriteJournal.parseArmedId("13"));
        assertEquals(13, AtlasWriteJournal.parseArmedId(" 13 "));
        assertEquals(13, AtlasWriteJournal.parseArmedId("\t13\r\n"));
        assertEquals(13, AtlasWriteJournal.parseArmedId("+13"));
        assertEquals(13, AtlasWriteJournal.parseArmedId("013"));
        assertEquals(0, AtlasWriteJournal.parseArmedId("0"));
        assertEquals(-5, AtlasWriteJournal.parseArmedId("-5"));
        assertEquals(-1, AtlasWriteJournal.parseArmedId(null));
        assertEquals(-1, AtlasWriteJournal.parseArmedId(""));
        assertEquals(-1, AtlasWriteJournal.parseArmedId("junk"));
        assertEquals(-1, AtlasWriteJournal.parseArmedId("\u001c13"),
                "a control-padded id still refuses");

        int[][] defaults = AtlasWriteJournal.parsePoisonCells("true");
        assertEquals(2, defaults.length);
        assertEquals(11, defaults[0][0]);
        assertEquals(26, defaults[1][0]);
        int[][] single = AtlasWriteJournal.parsePoisonCells("\u000b11 , 6\u000c");
        assertEquals(1, single.length);
        assertEquals(11, single[0][0]);
        assertEquals(6, single[0][1]);
        assertEquals(11, AtlasWriteJournal.parsePoisonCells("+11,+6")[0][0]);
        assertEquals(11, AtlasWriteJournal.parsePoisonCells("011,06")[0][0]);
        assertNull(AtlasWriteJournal.parsePoisonCells("junk"));
        assertNull(AtlasWriteJournal.parsePoisonCells("-1,2"));
        assertNull(AtlasWriteJournal.parsePoisonCells("\u001c11,6"),
                "control-padded coords still arm no poison");
        assertNull(AtlasWriteJournal.parsePoisonCells(null));
    }
}
