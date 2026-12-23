package org.soutalab.facet.glcompat.debug;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Draw-diagnostics override grammar: the explicit
 * {@code facet.debug.drawDiagnostics} probe token resolves through the
 * {@code DebugProps} switch grammar - {@code 1}/{@code true} on,
 * {@code 0}/{@code false} off (explicit false still wins over a legacy-on),
 * surrounding ASCII whitespace ignored, an unrecognised value resolving to
 * the legacy state ({@code facet.glsm.verboseDrawLogs} /
 * {@code facet.glDebug}) instead of forcing diagnostics off. A control or
 * Unicode pad is not switch whitespace and stays unrecognised.
 */
class DrawDiagnosticsOverrideContractTest {

    @Test
    void oneAndAsciiPaddedTrueSwitchDiagnosticsOn() {
        assertTrue(DrawDiagnostics.resolveEnabled("1", false, false));
        assertTrue(DrawDiagnostics.resolveEnabled(" 1 ", false, false));
        assertTrue(DrawDiagnostics.resolveEnabled(" true ", false, false));
        assertTrue(DrawDiagnostics.resolveEnabled("\tTRUE\r\n", false, false));
        assertTrue(DrawDiagnostics.resolveEnabled("true", false, false));
        assertTrue(DrawDiagnostics.resolveEnabled("TRUE", false, false));
    }

    @Test
    void zeroAndAsciiPaddedFalseSwitchDiagnosticsOffOverLegacyOn() {
        assertFalse(DrawDiagnostics.resolveEnabled("0", true, true));
        assertFalse(DrawDiagnostics.resolveEnabled(" 0 ", false, true));
        assertFalse(DrawDiagnostics.resolveEnabled(" false ", true, true));
        assertFalse(DrawDiagnostics.resolveEnabled("\u000bFaLsE\u000c", true, false));
        assertFalse(DrawDiagnostics.resolveEnabled("false", true, true));
        assertFalse(DrawDiagnostics.resolveEnabled("FaLsE", true, false));
    }

    @Test
    void unsetOrUnrecognisedResolvesToTheLegacyState() {
        assertFalse(DrawDiagnostics.resolveEnabled(null, false, false));
        assertTrue(DrawDiagnostics.resolveEnabled(null, true, false));
        assertTrue(DrawDiagnostics.resolveEnabled(null, false, true));
        assertTrue(DrawDiagnostics.resolveEnabled("garbage", true, false));
        assertFalse(DrawDiagnostics.resolveEnabled("garbage", false, false));
        assertTrue(DrawDiagnostics.resolveEnabled("", false, true));
        assertFalse(DrawDiagnostics.resolveEnabled("   ", false, false));
        assertTrue(DrawDiagnostics.resolveEnabled("yes", true, false));
        assertFalse(DrawDiagnostics.resolveEnabled("on", false, false));
    }

    @Test
    void aControlOrUnicodePadStaysUnrecognised() {
        assertFalse(DrawDiagnostics.resolveEnabled("\u001ctrue", false, false));
        assertTrue(DrawDiagnostics.resolveEnabled("true\u001c", true, false));
        assertFalse(DrawDiagnostics.resolveEnabled("\u2003true", false, false));
        assertTrue(DrawDiagnostics.resolveEnabled("true\u00a0", false, true));
        assertTrue(DrawDiagnostics.resolveEnabled("fal\u017fe", true, false));
        assertFalse(DrawDiagnostics.resolveEnabled(" \u001ctrue ", false, false));
    }
}
