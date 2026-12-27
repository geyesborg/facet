package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Stage kill-switch values are read from the trimmed bounds in place instead
 * of materialising the trim substring and a lower-cased copy. These
 * assertions describe the pre-change ruling: {@code off} / {@code false} any
 * case with surrounding ASCII whitespace ignored switch the stage off; a
 * control or Unicode pad, a non-ASCII spelling, and every other value stay
 * unrecognised (stage on), and null stays on.
 */
class StageGateOffValueInPlaceContractTest {

    @Test
    void offAndFalseSpellingsSwitchTheStageOff() {
        assertTrue(StageGate.isOffValue("off"));
        assertTrue(StageGate.isOffValue("OFF"));
        assertTrue(StageGate.isOffValue("Off"));
        assertTrue(StageGate.isOffValue("false"));
        assertTrue(StageGate.isOffValue("FALSE"));
        assertTrue(StageGate.isOffValue("FaLsE"));
        assertTrue(StageGate.isOffValue(" off "));
        assertTrue(StageGate.isOffValue("\tOFF\r\n"));
        assertTrue(StageGate.isOffValue(" false "));
        assertTrue(StageGate.isOffValue("\u000bFaLsE\u000c"));
    }

    @Test
    void otherValuesStayUnrecognised() {
        assertFalse(StageGate.isOffValue(null));
        assertFalse(StageGate.isOffValue(""));
        assertFalse(StageGate.isOffValue("   "));
        assertFalse(StageGate.isOffValue("on"));
        assertFalse(StageGate.isOffValue("true"));
        assertFalse(StageGate.isOffValue("0"));
        assertFalse(StageGate.isOffValue("of"));
        assertFalse(StageGate.isOffValue("offf"));
        assertFalse(StageGate.isOffValue("fals"));
        assertFalse(StageGate.isOffValue("falsee"));
        assertFalse(StageGate.isOffValue("o f f"));
        assertFalse(StageGate.isOffValue("disabled"));
    }

    @Test
    void nonAsciiSpellingsAndPadsKeepTheOriginalRuling() {
        // Long s and fullwidth spellings never folded into the ASCII
        // spellings under toLowerCase(Locale.ROOT), and still do not.
        assertFalse(StageGate.isOffValue("fal\u017fe"));
        assertFalse(StageGate.isOffValue("\uff2f\uff26\uff26"));
        assertFalse(StageGate.isOffValue("\uff26\uff21\uff2c\uff33\uff25"));
        assertFalse(StageGate.isOffValue("off\u017f"));
        // A control or Unicode pad is not switch whitespace.
        assertFalse(StageGate.isOffValue("\u001coff"));
        assertFalse(StageGate.isOffValue("off\u001c"));
        assertFalse(StageGate.isOffValue("\u2003off"));
        assertFalse(StageGate.isOffValue("\u00a0false"));
        assertFalse(StageGate.isOffValue(" \u001coff "));
    }
}
