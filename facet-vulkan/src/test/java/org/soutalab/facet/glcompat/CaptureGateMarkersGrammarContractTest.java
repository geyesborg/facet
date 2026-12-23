package org.soutalab.facet.glcompat;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code angelica.debug.markers} resolves through the tree's switch grammar:
 * {@code =1} and a padded {@code " true "} force instrumentation markers as
 * asked instead of raw {@code Boolean.getBoolean} silently reading them as
 * off. {@code org.lwjgl.util.Debug} keeps LWJGL's exact grammar, so a padded
 * or {@code 1} value there still reads off, matching LWJGL itself. Drives the
 * pure production seam; unset/unrecognised values stay off.
 */
class CaptureGateMarkersGrammarContractTest {

    @Test
    void markersAcceptsOneAndAsciiPaddedTrue() {
        assertTrue(CaptureGate.forcedValue("1", null));
        assertTrue(CaptureGate.forcedValue(" true ", null));
        assertTrue(CaptureGate.forcedValue("\tTRUE\r\n", null));
        assertTrue(CaptureGate.forcedValue("true", null));
        assertTrue(CaptureGate.forcedValue("TrUe", null));
    }

    @Test
    void markersOffSpellingsAndUnrecognisedStayOff() {
        assertFalse(CaptureGate.forcedValue(null, null));
        assertFalse(CaptureGate.forcedValue("", null));
        assertFalse(CaptureGate.forcedValue("0", null));
        assertFalse(CaptureGate.forcedValue(" false ", null));
        assertFalse(CaptureGate.forcedValue("garbage", null));
        assertFalse(CaptureGate.forcedValue("\u2003true", null));
        assertFalse(CaptureGate.forcedValue("true\u001c", null));
    }

    @Test
    void lwjglDebugKeepsLwjglExactGrammar() {
        assertTrue(CaptureGate.forcedValue(null, "true"));
        assertTrue(CaptureGate.forcedValue(null, "TRUE"));
        assertFalse(CaptureGate.forcedValue(null, "1"));
        assertFalse(CaptureGate.forcedValue(null, " true "));
        assertFalse(CaptureGate.forcedValue(null, "false"));
        assertFalse(CaptureGate.forcedValue(null, "garbage"));
    }
}
