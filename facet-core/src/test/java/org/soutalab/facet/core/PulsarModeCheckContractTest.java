package org.soutalab.facet.core;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.PulsarModeCheck.Verdict;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract tests for Pulsar mode detection (#5700 slice 1): the
 * {@code lightingMode} grammar pinned in the claim, and the one
 * startup line per verdict. Before this slice Facet never checked
 * Pulsar at all, so a default RGB install degraded to scalar light
 * silently.
 */
class PulsarModeCheckContractTest {

    @Test
    void forgeAndPlainFormsBothParse() {
        assertEquals(Verdict.RGB, PulsarModeCheck.verdict(
                "# Configuration file\n\ngeneral {\n    S:lightingMode=RGB\n}\n"));
        assertEquals(Verdict.SCALAR, PulsarModeCheck.verdict(
                "general {\n    S:lightingMode=SCALAR\n}\n"));
        assertEquals(Verdict.RGB, PulsarModeCheck.verdict("lightingMode=RGB\n"));
        assertEquals(Verdict.SCALAR, PulsarModeCheck.verdict("lightingMode = SCALAR \r\n"));
        assertEquals(Verdict.SCALAR, PulsarModeCheck.verdict("\tS:lightingMode=SCALAR"));
    }

    @Test
    void absentAndKeylessConfigsAreUnknownNotAssertedRgb() {
        assertEquals(Verdict.UNKNOWN, PulsarModeCheck.verdict(null));
        assertEquals(Verdict.UNKNOWN, PulsarModeCheck.verdict(""));
        assertEquals(Verdict.UNKNOWN, PulsarModeCheck.verdict(
                "general {\n    S:rgbGameplayLight=RGB_MAX\n}\n"));
    }

    @Test
    void commentedAndLookalikeKeysDeclareNothing() {
        assertEquals(Verdict.UNKNOWN, PulsarModeCheck.verdict("# S:lightingMode=SCALAR\n"));
        assertEquals(Verdict.UNKNOWN, PulsarModeCheck.verdict("#lightingMode=SCALAR\n"));
        assertEquals(Verdict.UNKNOWN, PulsarModeCheck.verdict("lightingModeExtra=SCALAR\n"));
        assertEquals(Verdict.UNKNOWN, PulsarModeCheck.verdict("xlightingMode=SCALAR\n"));
        assertEquals(Verdict.UNKNOWN, PulsarModeCheck.verdict("S:lightingMode\n"));
        // A commented SCALAR must not hide a real RGB below it.
        assertEquals(Verdict.RGB, PulsarModeCheck.verdict(
                "# S:lightingMode=SCALAR\nS:lightingMode=RGB\n"));
    }

    @Test
    void onlyExactUppercaseValuesAreRecognised() {
        assertEquals(Verdict.UNKNOWN, PulsarModeCheck.verdict("lightingMode=scalar\n"));
        assertEquals(Verdict.UNKNOWN, PulsarModeCheck.verdict("lightingMode=rgb\n"));
        assertEquals(Verdict.UNKNOWN, PulsarModeCheck.verdict("lightingMode=\"SCALAR\"\n"));
        assertEquals(Verdict.UNKNOWN, PulsarModeCheck.verdict("lightingMode=SCALAR # comment\n"));
        assertEquals(Verdict.UNKNOWN, PulsarModeCheck.verdict("lightingMode=\n"));
        assertEquals(Verdict.UNKNOWN, PulsarModeCheck.verdict("lightingMode=CHROMA\n"));
    }

    @Test
    void lastOccurrenceWinsBothOrders() {
        assertEquals(Verdict.SCALAR, PulsarModeCheck.verdict(
                "lightingMode=RGB\nlightingMode=SCALAR\n"));
        assertEquals(Verdict.RGB, PulsarModeCheck.verdict(
                "lightingMode=SCALAR\nlightingMode=RGB\n"));
        // A later unrecognised value revokes an earlier SCALAR.
        assertEquals(Verdict.UNKNOWN, PulsarModeCheck.verdict(
                "lightingMode=SCALAR\nlightingMode=scalar\n"));
    }

    @Test
    void startupLinePerVerdict() {
        assertNull(PulsarModeCheck.startupLine(false, "0.8.1", Verdict.RGB));
        assertEquals(
                "Pulsar Lighting Engine 0.8.1 detected with lightingMode=SCALAR,"
                        + " the mode Facet supports.",
                PulsarModeCheck.startupLine(true, "0.8.1", Verdict.SCALAR));
        String rgb = PulsarModeCheck.startupLine(true, "0.8.1", Verdict.RGB);
        assertTrue(rgb.contains("lightingMode=RGB"), rgb);
        assertTrue(rgb.contains("scalar light only"), rgb);
        assertTrue(rgb.contains("lightingMode=SCALAR in config/pulsar.cfg"), rgb);
        String unknown = PulsarModeCheck.startupLine(true, null, Verdict.UNKNOWN);
        assertTrue(unknown.startsWith("Pulsar Lighting Engine detected,"), unknown);
        assertTrue(unknown.contains("no lightingMode=SCALAR was found"), unknown);
        assertTrue(unknown.contains("lightingMode=SCALAR in config/pulsar.cfg"), unknown);
    }
}
