/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * Token whitespace is ASCII: a control-padded immediate-fog distance
 * misses like an em-space pad already does, instead of landing as
 * canonical because {@code String.trim} removed the pad.
 */
class ImmediateFogDistanceControlPaddedContractTest {

    @Test
    void controlPaddedDistancesMiss() {
        assertNotEquals("planar", ImmediateFogState.parseDistance("\u001cplanar"));
        assertNotEquals("auto", ImmediateFogState.parseDistance("auto\u001d"));
        assertNotEquals("planar", ImmediateFogState.parseDistance("\u0001planar\u0001"));
        assertNotEquals("auto", ImmediateFogState.parseDistance(" \u001cAUTO "));
    }

    @Test
    void unicodePaddedDistancesStillMiss() {
        assertNotEquals("planar", ImmediateFogState.parseDistance("\u2003planar"));
        assertNotEquals("auto", ImmediateFogState.parseDistance("auto\u2003"));
    }

    @Test
    void canonicalAsciiPaddedAndUnknownAreUnchanged() {
        assertEquals("radial", ImmediateFogState.parseDistance("radial"));
        assertEquals("planar", ImmediateFogState.parseDistance(" planar "));
        assertEquals("auto", ImmediateFogState.parseDistance("\t\n\u000bAUTO\f\r"));
        assertEquals("unknown", ImmediateFogState.parseDistance("unknown"));
        assertEquals("", ImmediateFogState.parseDistance(""));
        assertEquals("", ImmediateFogState.parseDistance("   "));
    }
}
