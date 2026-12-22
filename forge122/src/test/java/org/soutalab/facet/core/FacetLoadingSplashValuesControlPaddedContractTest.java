/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Control pads on the numeric {@code config/splash.properties} values: token
 * whitespace is ASCII, so the pad is kept and the value falls back like an
 * em-space pad, instead of landing as canonical because {@code String.trim}
 * removed the pad.
 */
class FacetLoadingSplashValuesControlPaddedContractTest {

    @Test
    void controlPaddedValuesFallBack() {
        assertEquals(0, FacetLoadingProgress.logoOffsetValue("\u000112"));
        assertEquals(0, FacetLoadingProgress.logoOffsetValue("12\u001c"));
        assertEquals(0, FacetLoadingProgress.logoOffsetValue("\u0001-3\u001d"));
        assertEquals(0x112233, FacetLoadingProgress.hexValue("\u001c0xCB3D35", 0x112233));
        assertEquals(0x112233, FacetLoadingProgress.hexValue("0xCB3D35\u001d", 0x112233));
    }

    @Test
    void asciiPaddedValuesStillLandAsCanonical() {
        assertEquals(12, FacetLoadingProgress.logoOffsetValue(" 12 "));
        assertEquals(-3, FacetLoadingProgress.logoOffsetValue("\t-3\r\n"));
        assertEquals(7, FacetLoadingProgress.logoOffsetValue("\u000b7\f"));
        assertEquals(0xCB3D35, FacetLoadingProgress.hexValue(" 0xCB3D35 ", 0x112233));
        assertEquals(0xCB3D35, FacetLoadingProgress.hexValue("\t0xCB3D35\r\n", 0x112233));
    }

    @Test
    void canonicalUnicodePaddedAndMalformedAreUnchanged() {
        assertEquals(12, FacetLoadingProgress.logoOffsetValue("12"));
        assertEquals(0, FacetLoadingProgress.logoOffsetValue("\u200312"));
        assertEquals(0, FacetLoadingProgress.logoOffsetValue("\u00a012"));
        assertEquals(0, FacetLoadingProgress.logoOffsetValue(""));
        assertEquals(0, FacetLoadingProgress.logoOffsetValue("abc"));
        assertEquals(0xCB3D35, FacetLoadingProgress.hexValue("0xCB3D35", 0x112233));
        assertEquals(0x112233, FacetLoadingProgress.hexValue("\u20030xCB3D35", 0x112233));
        assertEquals(0xFFFFFF, FacetLoadingProgress.hexValue("0x1FFFFFF", 0x112233));
        assertEquals(0x112233, FacetLoadingProgress.hexValue("not-a-colour", 0x112233));
    }
}
