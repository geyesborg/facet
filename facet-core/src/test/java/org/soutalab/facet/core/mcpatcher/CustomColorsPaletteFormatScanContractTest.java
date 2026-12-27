package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

/**
 * {@code palette.format} parsing compares the ASCII-trimmed region in
 * place against the two era words and returns the canonical literal,
 * instead of an asciiTrim substring copy plus a toLowerCase copy per
 * call. Rulings are unchanged: ASCII whitespace trims, ASCII case
 * folds, and lookalike spellings (dotted capital I, fullwidth
 * letters, control/em-space padding) stay garbled.
 */
class CustomColorsPaletteFormatScanContractTest {

    @Test
    void canonicalLiteralReturnedWithoutCopies() {
        assertSame("vanilla", CustomColors.parsePaletteFormat("vanilla"));
        assertSame("vanilla", CustomColors.parsePaletteFormat("  VANILLA\t"));
        assertSame("grid", CustomColors.parsePaletteFormat("\r\nGrid\f"));
        assertSame("grid", CustomColors.parsePaletteFormat("GRID"));
    }

    @Test
    void garbledValuesStayNull() {
        assertNull(CustomColors.parsePaletteFormat(null));
        assertNull(CustomColors.parsePaletteFormat(""));
        assertNull(CustomColors.parsePaletteFormat("   "));
        assertNull(CustomColors.parsePaletteFormat("diagonal"));
        assertNull(CustomColors.parsePaletteFormat("vanilla2"));
        assertNull(CustomColors.parsePaletteFormat("vanill"));
        assertNull(CustomColors.parsePaletteFormat("gri d"));
        assertNull(CustomColors.parsePaletteFormat("van illa"));
    }

    @Test
    void lookalikeSpellingsStayGarbled() {
        // Dotted capital I folds to i + combining dot, never plain i.
        assertNull(CustomColors.parsePaletteFormat("VAN\u0130LLA"));
        assertNull(CustomColors.parsePaletteFormat("GR\u0130D"));
        // Fullwidth letters lower-case to fullwidth, not ASCII.
        assertNull(CustomColors.parsePaletteFormat("\uFF56anilla"));
        assertNull(CustomColors.parsePaletteFormat("\uFF47rid"));
        // Control and em-space padding is not ASCII whitespace.
        assertNull(CustomColors.parsePaletteFormat("\u0001vanilla"));
        assertNull(CustomColors.parsePaletteFormat("vanilla\u2003"));
        assertNull(CustomColors.parsePaletteFormat("\u00A0grid"));
    }

    @Test
    void parsePathStillRecordsFormat() {
        CustomColors colors = CustomColors.parse(
                McPatcherProperties.parse("palette.format= Vanilla \n"));
        assertEquals("vanilla", colors.paletteFormat());
    }

    @Test
    void sameLengthNearMissesStillMiss() {
        assertNull(CustomColors.parsePaletteFormat("vanillx"));
        assertNull(CustomColors.parsePaletteFormat("grix"));
        assertNull(CustomColors.parsePaletteFormat("  VANILLX  "));
        assertSame("grid", CustomColors.parsePaletteFormat(" grid "));
    }

}
