package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Stage kill-switch padding: {@code facet.vulkan.stage.<id>} reads {@code off} /
 * {@code false} with surrounding ASCII whitespace ignored, like
 * {@code PatchLedger.isOffValue} and {@code DebugProps}, so a padded value from
 * a launcher or config still kills the stage support named. A control or
 * Unicode pad is not switch whitespace and stays unrecognised (stage on).
 */
class StageGateOffValuePadContractTest {

    @Test
    void anAsciiPaddedOffValueStillSwitchesTheStageOff() {
        assertTrue(StageGate.isOffValue(" off "));
        assertTrue(StageGate.isOffValue("\tOFF\r\n"));
        assertTrue(StageGate.isOffValue(" false "));
        assertTrue(StageGate.isOffValue("\u000bFaLsE\f"));
        assertTrue(StageGate.isOffValue("  off"));
        assertTrue(StageGate.isOffValue("false  "));
    }

    @Test
    void canonicalAndUnrecognisedValuesAreUnchanged() {
        assertTrue(StageGate.isOffValue("off"));
        assertTrue(StageGate.isOffValue("OFF"));
        assertTrue(StageGate.isOffValue("false"));
        assertTrue(StageGate.isOffValue("FaLsE"));
        assertFalse(StageGate.isOffValue("on"));
        assertFalse(StageGate.isOffValue("true"));
        assertFalse(StageGate.isOffValue(""));
        assertFalse(StageGate.isOffValue("   "));
        assertFalse(StageGate.isOffValue(null));
        assertFalse(StageGate.isOffValue("0"));
        assertFalse(StageGate.isOffValue("disabled"));
        assertFalse(StageGate.isOffValue("fal\u017fe"));
    }

    @Test
    void aControlOrUnicodePadStaysUnrecognised() {
        assertFalse(StageGate.isOffValue("\u001coff"));
        assertFalse(StageGate.isOffValue("off\u001c"));
        assertFalse(StageGate.isOffValue("\u2003off"));
        assertFalse(StageGate.isOffValue("off\u2003"));
        assertFalse(StageGate.isOffValue("\u00a0false"));
        assertFalse(StageGate.isOffValue(" \u001coff "));
    }
}
