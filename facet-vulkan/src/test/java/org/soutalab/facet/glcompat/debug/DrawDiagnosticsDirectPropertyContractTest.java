package org.soutalab.facet.glcompat.debug;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Draw-diagnostics direct-property route: {@code facet.debug.drawDiagnostics}
 * is registered as a direct property but was read only as a
 * {@code facet.debug.probes} token, so {@code -Dfacet.debug.drawDiagnostics=true}
 * never enabled the bounded draw logs and {@code =false} could not override
 * a legacy-on. A non-blank direct value now wins, an ASCII-blank direct
 * value falls through to the probe token, and probe-only and legacy
 * configurations resolve exactly as before. A control or Unicode pad is
 * not switch whitespace: such a direct value still wins over the probe
 * token and stays unrecognised, resolving to the legacy state.
 */
class DrawDiagnosticsDirectPropertyContractTest {

    @Test
    void directTrueEnablesAndDirectFalseOverridesLegacyAndProbeOn() {
        assertTrue(DrawDiagnostics.resolveEnabled("true", null, false, false));
        assertTrue(DrawDiagnostics.resolveEnabled("1", "false", false, false));
        assertTrue(DrawDiagnostics.resolveEnabled(" true ", null, false, false));
        assertFalse(DrawDiagnostics.resolveEnabled("false", null, true, true));
        assertFalse(DrawDiagnostics.resolveEnabled("0", "true", true, false));
        assertFalse(DrawDiagnostics.resolveEnabled(" false ", "1", false, true));
    }

    @Test
    void unsetOrAsciiBlankDirectFallsThroughToProbeThenLegacy() {
        assertTrue(DrawDiagnostics.resolveEnabled(null, "true", false, false));
        assertFalse(DrawDiagnostics.resolveEnabled(null, "false", true, true));
        assertTrue(DrawDiagnostics.resolveEnabled("", "1", false, false));
        assertTrue(DrawDiagnostics.resolveEnabled("  \t\r\n", "true", false, false));
        assertTrue(DrawDiagnostics.resolveEnabled(null, null, true, false));
        assertFalse(DrawDiagnostics.resolveEnabled("   ", null, false, false));
        assertTrue(DrawDiagnostics.resolveEnabled("", "garbage", false, true));
    }

    @Test
    void unrecognisedDirectWinsOverProbeAndResolvesToLegacy() {
        assertTrue(DrawDiagnostics.resolveEnabled("garbage", "false", true, false));
        assertFalse(DrawDiagnostics.resolveEnabled("yes", "true", false, false));
        assertFalse(DrawDiagnostics.resolveEnabled("\u001ctrue", "true", false, false));
        assertTrue(DrawDiagnostics.resolveEnabled("true\u00a0", "false", false, true));
        assertTrue(DrawDiagnostics.resolveEnabled("fal\u017fe", "false", true, false));
    }

    @Test
    void probeOnlyResolutionMatchesTheSingleTokenSeam() {
        String[] probes = {null, "", "true", "1", " false ", "garbage", "\u2003true"};
        for (String probe : probes) {
            for (boolean legacyVerbose : new boolean[] {false, true}) {
                for (boolean legacyDebug : new boolean[] {false, true}) {
                    assertEquals(
                        DrawDiagnostics.resolveEnabled(probe, legacyVerbose, legacyDebug),
                        DrawDiagnostics.resolveEnabled(null, probe, legacyVerbose, legacyDebug));
                    assertEquals(
                        DrawDiagnostics.resolveEnabled(probe, legacyVerbose, legacyDebug),
                        DrawDiagnostics.resolveEnabled("  ", probe, legacyVerbose, legacyDebug));
                }
            }
        }
    }
}
