package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The final-poison grammar writes ASCII hex digits: a Unicode decimal or
 * fullwidth digit, or a fullwidth A-F, is a malformed value and therefore
 * no poison at all, exactly like any other non-hex character.
 */
class PackFinalPoisonUnicodeDigitContractTest {

    @Test
    void unicodeDigitColoursDisableThePoison() {
        // Fullwidth FFFF00FF, Arabic-Indic 12345678, mixed ASCII/fullwidth,
        // and fullwidth lowercase ffff00ff.
        for (String bad : new String[]{
                "\uFF26\uFF26\uFF26\uFF26\uFF10\uFF10\uFF26\uFF26",
                "\u0661\u0662\u0663\u0664\u0665\u0666\u0667\u0668",
                "FFFF00F\uFF26",
                "\uFF46\uFF46\uFF46\uFF46\uFF10\uFF10\uFF46\uFF46"}) {
            assertFalse(PackFinalPoison.parse(bad).enabled(),
                    "Unicode-digit colour must disable the poison");
        }
    }

    @Test
    void canonicalColoursAreUnchanged() {
        assertTrue(PackFinalPoison.parse("FFFF00FF").enabled());
        assertEquals(0xFFFF00FF, PackFinalPoison.parse("FFFF00FF").argb());
        assertEquals(0xFFFF00FF, PackFinalPoison.parse("ffff00ff").argb());
        assertEquals(0x80112233, PackFinalPoison.parse("  80112233  ").argb());
    }

    @Test
    void malformedColoursStillDisable() {
        for (String bad : new String[]{"FF00FF", "GGGGGGGG", "-FFF00FF", "0xFFFF00"}) {
            assertFalse(PackFinalPoison.parse(bad).enabled(), bad);
        }
        assertFalse(PackFinalPoison.parse(null).enabled());
    }
}
