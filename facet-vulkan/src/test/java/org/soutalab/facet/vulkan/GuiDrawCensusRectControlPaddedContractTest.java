/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

/**
 * Token whitespace is ASCII: a control-padded gui-draw census rect
 * coordinate falls back to the default rect like an em-space pad
 * already does, instead of landing as canonical because
 * {@code String.trim} removed the pad.
 */
class GuiDrawCensusRectControlPaddedContractTest {

    private static final int[] DEFAULT = {520, 5, 585, 205};
    private static final int[] FULL = {0, 0, 3840, 2160};

    @Test
    void controlPaddedRectFallsBackToDefault() {
        assertArrayEquals(DEFAULT, GuiDrawCensus.parseRect("\u001c0x0x3840x2160"));
        assertArrayEquals(DEFAULT, GuiDrawCensus.parseRect("0x0x3840x2160\u001d"));
        assertArrayEquals(DEFAULT, GuiDrawCensus.parseRect("0x\u00010x3840x2160"));
        assertArrayEquals(DEFAULT, GuiDrawCensus.parseRect(" \u001c0 x 0 x 3840 x 2160 "));
    }

    @Test
    void unicodePaddedRectStillFallsBackToDefault() {
        assertArrayEquals(DEFAULT, GuiDrawCensus.parseRect("\u20030x0x3840x2160"));
        assertArrayEquals(DEFAULT, GuiDrawCensus.parseRect("0x0x3840x2160\u2003"));
    }

    @Test
    void canonicalAsciiPaddedAndMalformedAreUnchanged() {
        assertArrayEquals(FULL, GuiDrawCensus.parseRect("0x0x3840x2160"));
        assertArrayEquals(FULL, GuiDrawCensus.parseRect(" 0 x 0 x 3840 x 2160 "));
        assertArrayEquals(FULL, GuiDrawCensus.parseRect("\t\n\u000b0x0x3840x2160\f\r"));
        assertArrayEquals(new int[]{0, 0, 3840, 2160},
                GuiDrawCensus.parseRect("3840,2160,0,0"));
        assertArrayEquals(DEFAULT, GuiDrawCensus.parseRect(null));
        assertArrayEquals(DEFAULT, GuiDrawCensus.parseRect(""));
        assertArrayEquals(DEFAULT, GuiDrawCensus.parseRect("0x0x3840"));
        assertArrayEquals(DEFAULT, GuiDrawCensus.parseRect("0x0x3840xnope"));
    }
}
