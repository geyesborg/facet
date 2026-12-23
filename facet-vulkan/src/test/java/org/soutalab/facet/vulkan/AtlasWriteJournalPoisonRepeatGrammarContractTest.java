package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The poison-repeat opt-in resolves through the tree's one switch grammar
 * ({@code DebugProps}): {@code =1} and an ASCII-padded {@code " true "} arm
 * the periodic form, instead of reading as off through a raw
 * {@code Boolean.getBoolean} and silently leaving the one-fire default in
 * place. A control or Unicode pad is not switch whitespace and stays off,
 * matching the sibling parsers in {@link AtlasWriteJournal}.
 */
class AtlasWriteJournalPoisonRepeatGrammarContractTest {

    /** A serial no other test notes, so the gate's answer is the switch's alone. */
    private static final long SERIAL = 987654321L;

    private String saved;

    @BeforeEach
    void noteSerialAndSaveProperty() {
        saved = System.getProperty(AtlasWriteJournal.POISON_REPEAT_PROPERTY);
        AtlasWriteJournal.notePoisonFired(SERIAL);
    }

    @AfterEach
    void restoreProperty() {
        if (saved == null) {
            System.clearProperty(AtlasWriteJournal.POISON_REPEAT_PROPERTY);
        } else {
            System.setProperty(AtlasWriteJournal.POISON_REPEAT_PROPERTY, saved);
        }
    }

    private boolean availableWith(String value) {
        if (value == null) {
            System.clearProperty(AtlasWriteJournal.POISON_REPEAT_PROPERTY);
        } else {
            System.setProperty(AtlasWriteJournal.POISON_REPEAT_PROPERTY, value);
        }
        return AtlasWriteJournal.poisonFireAvailable(SERIAL);
    }

    @Test
    void oneAndPaddedSpellingsArmTheRepeat() {
        assertTrue(availableWith("1"));
        assertTrue(availableWith(" 1 "));
        assertTrue(availableWith("\t1\n"));
        assertTrue(availableWith(" true "));
        assertTrue(availableWith("\u000bTRUE\f"));
        assertTrue(availableWith("true"));
        assertTrue(availableWith("TrUe"));
    }

    @Test
    void offSpellingsKeepTheOneFireDefault() {
        assertFalse(availableWith(null));
        assertFalse(availableWith(""));
        assertFalse(availableWith("0"));
        assertFalse(availableWith(" 0 "));
        assertFalse(availableWith("false"));
        assertFalse(availableWith(" FALSE "));
        assertFalse(availableWith("yes"));
        assertFalse(availableWith("2"));
        assertFalse(availableWith("01"));
        assertFalse(availableWith("junk"));
    }

    @Test
    void controlAndUnicodePadsStayOff() {
        assertFalse(availableWith("\u001c1"));
        assertFalse(availableWith("1\u001d"));
        assertFalse(availableWith("\u2003true"));
        assertFalse(availableWith("true\u2003"));
        assertFalse(availableWith("\u00a01"));
        assertFalse(availableWith("fal\u017fe"));
    }

    @Test
    void aFreshSerialIsAvailableRegardlessOfTheSwitch() {
        System.clearProperty(AtlasWriteJournal.POISON_REPEAT_PROPERTY);
        assertTrue(AtlasWriteJournal.poisonFireAvailable(SERIAL + 1));
    }
}
