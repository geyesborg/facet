package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Property whitespace is ASCII: a control-padded terrain shadow darkness
 * value is malformed and keeps the 0.45 default, instead of
 * {@code String.trim} / {@code Float.parseFloat} canonicalising it onto a
 * real darkness. Drives the production {@code facet$shadowDarkness} seat.
 */
class TerrainShadowDarknessControlPaddedContractTest {

    @Test
    void controlPaddedValuesKeepDefault() {
        assertEquals(0.45f, Lane2ImmediateRecorder.facet$shadowDarkness("\u001C0.2"));
        assertEquals(0.45f, Lane2ImmediateRecorder.facet$shadowDarkness("0.2\u001F"));
        assertEquals(0.45f, Lane2ImmediateRecorder.facet$shadowDarkness(" \u00000.2"));
        assertEquals(0.45f, Lane2ImmediateRecorder.facet$shadowDarkness("\u001C"));
    }

    @Test
    void asciiPaddedAndOtherValuesAreUnchanged() {
        assertEquals(0.2f, Lane2ImmediateRecorder.facet$shadowDarkness(" \t0.2\r\n"));
        assertEquals(0.75f, Lane2ImmediateRecorder.facet$shadowDarkness("0.75"));
        assertEquals(0.45f, Lane2ImmediateRecorder.facet$shadowDarkness(null));
        assertEquals(0.45f, Lane2ImmediateRecorder.facet$shadowDarkness("  "));
        assertEquals(0.45f, Lane2ImmediateRecorder.facet$shadowDarkness("dark"));
        assertEquals(0.45f, Lane2ImmediateRecorder.facet$shadowDarkness("NaN"));
        assertEquals(1.0f, Lane2ImmediateRecorder.facet$shadowDarkness("2"));
        assertEquals(0.0f, Lane2ImmediateRecorder.facet$shadowDarkness("-1"));
    }
}
