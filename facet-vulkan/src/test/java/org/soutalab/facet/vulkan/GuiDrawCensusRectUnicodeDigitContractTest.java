/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

/**
 * Coordinate digits are ASCII: a Unicode-digit gui-draw census rect
 * falls back to the default rect like a control-padded coordinate
 * already does, instead of landing as the canonical rect because
 * {@code Integer.parseInt} accepts Unicode digits through
 * {@code Character.digit}.
 */
class GuiDrawCensusRectUnicodeDigitContractTest {

    private static final int[] DEFAULT = {520, 5, 585, 205};
    private static final int[] FULL = {0, 0, 3840, 2160};

    @Test
    void unicodeDigitRectFallsBackToDefault() {
        // Fullwidth 0x0x3840x2160.
        assertArrayEquals(DEFAULT, GuiDrawCensus.parseRect(
                "\uff10x\uff10x\uff13\uff18\uff14\uff10x\uff12\uff11\uff16\uff10"));
        // Arabic-Indic 0x0x3840x2160.
        assertArrayEquals(DEFAULT, GuiDrawCensus.parseRect(
                "\u0660x\u0660x\u0663\u0668\u0664\u0660x\u0662\u0661\u0666\u0660"));
        // Devanagari 0x0x3840x2160.
        assertArrayEquals(DEFAULT, GuiDrawCensus.parseRect(
                "\u0966x\u0966x\u0969\u096e\u096a\u0966x\u0968\u0967\u096c\u0966"));
        // One mixed coordinate is enough.
        assertArrayEquals(DEFAULT, GuiDrawCensus.parseRect("0x0x384\uff10x2160"));
        assertArrayEquals(DEFAULT, GuiDrawCensus.parseRect("0x0x3840x216\uff10"));
        // A Unicode digit behind an ASCII sign or ASCII padding still falls back.
        assertArrayEquals(DEFAULT, GuiDrawCensus.parseRect("+\uff10x0x3840x2160"));
        assertArrayEquals(DEFAULT, GuiDrawCensus.parseRect(" \uff10 x 0 x 3840 x 2160 "));
    }

    @Test
    void canonicalAsciiPaddedAndMalformedAreUnchanged() {
        assertArrayEquals(FULL, GuiDrawCensus.parseRect("0x0x3840x2160"));
        assertArrayEquals(FULL, GuiDrawCensus.parseRect(" 0 x 0 x 3840 x 2160 "));
        assertArrayEquals(FULL, GuiDrawCensus.parseRect("\t\n\u000b0x0x3840x2160\f\r"));
        assertArrayEquals(FULL, GuiDrawCensus.parseRect("+0x+0x+3840x+2160"));
        assertArrayEquals(FULL, GuiDrawCensus.parseRect("00x00x03840x02160"));
        assertArrayEquals(FULL, GuiDrawCensus.parseRect("3840,2160,0,0"));
        assertArrayEquals(new int[]{-10, -20, 30, 40},
                GuiDrawCensus.parseRect("-10x-20x30x40"));
        assertArrayEquals(DEFAULT, GuiDrawCensus.parseRect(null));
        assertArrayEquals(DEFAULT, GuiDrawCensus.parseRect(""));
        assertArrayEquals(DEFAULT, GuiDrawCensus.parseRect("0x0x3840"));
        assertArrayEquals(DEFAULT, GuiDrawCensus.parseRect("0x0x3840xnope"));
        assertArrayEquals(DEFAULT, GuiDrawCensus.parseRect("0x0x9999999999x2160"));
        assertArrayEquals(DEFAULT, GuiDrawCensus.parseRect("\u001c0x0x3840x2160"));
        assertArrayEquals(DEFAULT, GuiDrawCensus.parseRect("\u20030x0x3840x2160"));
    }
}
