package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * A hex colour written with Unicode digits used to land as a genuine
 * colour: {@code parseHex} guarded with
 * {@code Character.digit(c, 16)}, which accepts Unicode decimal and
 * fullwidth digits and fullwidth A-F, and
 * {@code Integer.parseInt(t, 16)} decodes them. The grammar writes
 * ASCII {@code RRGGBB}; signed, short and garbled forms already read
 * as garbled, so a Unicode-digit colour must too. Canonical upper,
 * lower and {@code #}-prefixed forms are unchanged.
 */
class CustomColorsUnicodeHexContractTest {

    @Test
    void unicodeDigitColoursReadAsGarbled() {
        // Arabic-Indic 123456, fullwidth 123456, fullwidth FF0000,
        // and a mixed ASCII/Unicode form.
        assertNull(CustomColors.parseHex("\u0661\u0662\u0663\u0664\u0665\u0666"));
        assertNull(CustomColors.parseHex("\uFF11\uFF12\uFF13\uFF14\uFF15\uFF16"));
        assertNull(CustomColors.parseHex("\uFF26\uFF26\uFF10\uFF10\uFF10\uFF10"));
        assertNull(CustomColors.parseHex("12\u0663\u0664\u0665\u0666"));
        assertNull(CustomColors.parseHex("#\uFF26\uFF26\uFF10\uFF10\uFF10\uFF10"));
    }

    @Test
    void unicodeDigitColourIsUnsupportedNotHonoured() {
        CustomColors colours = CustomColors.parse(McPatcherProperties.parse(
                "grass=\uFF26\uFF26\uFF10\uFF10\uFF10\uFF10\n"));
        assertEquals(0x112233, colours.resolve(
                CustomColors.Channel.GRASS, "plains", 0.5, 0.5, 0x112233));
        assertTrue(colours.unsupportedKeys().contains("grass"));
    }

    @Test
    void validNeighbourFormsAreUnchanged() {
        assertEquals(0xFF0000, CustomColors.parseHex("FF0000"));
        assertEquals(0xFF0000, CustomColors.parseHex("ff0000"));
        assertEquals(0xFF0000, CustomColors.parseHex("#Ff0000"));
        assertEquals(0x123456, CustomColors.parseHex(" 123456 "));
        assertEquals(0, CustomColors.parseHex("000000"));

        assertNull(CustomColors.parseHex("-12345"));
        assertNull(CustomColors.parseHex("+12345"));
        assertNull(CustomColors.parseHex("12345"));
        assertNull(CustomColors.parseHex("1234567"));
        assertNull(CustomColors.parseHex("GGGGGG"));
        assertNull(CustomColors.parseHex(null));
    }
}
